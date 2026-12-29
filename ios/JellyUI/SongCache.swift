import Foundation
import Network
import UIKit
import AVFoundation
import UniformTypeIdentifiers

/// A small log kept on the phone: Settings > About > Share log sends it (AirDrop, Messages, Notes...).
enum DebugLog {
    private static var lines: [String] = []
    private static let t0 = Date()
    private static var prev = ""
    private static var started = false
    private static let url = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("debug.log")
    private static let queue = DispatchQueue(label: "debuglog")

    static func start() {
        guard !started else { return }
        started = true
        prev = (try? String(contentsOf: url, encoding: .utf8)) ?? ""
        log("app", "start")
        // (the frame counter and the 10-a-second stall check were debugging aids: they kept the screen at its top refresh
        // rate and woke the phone all day, background included, so they are off)
        NotificationCenter.default.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { _ in log("app", "background"); flush() }
        NotificationCenter.default.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { _ in log("app", "active") }
    }

    static func log(_ tag: String, _ msg: String = "") {
        queue.async {
            lines.append(String(format: "%7.2f [%@] %@", Date().timeIntervalSince(t0), tag, msg))
            #if DEBUG
            if ["songs", "playlist-check", "mixcheck"].contains(Tour.route ?? "") { print(lines.last ?? ""); fflush(stdout) }
            #endif
            if lines.count > 1500 { lines.removeFirst(lines.count - 1500) }
        }
    }

    static func flush() {
        queue.async { try? lines.joined(separator: "\n").write(to: url, atomically: true, encoding: .utf8) }
    }

    static func text() -> String {
        queue.sync {
            [prev.isEmpty ? "" : "---- the run before this one ----\n" + prev.split(separator: "\n").suffix(500).joined(separator: "\n"), "---- this run ----", lines.suffix(900).joined(separator: "\n")]
                .filter { !$0.isEmpty }.joined(separator: "\n\n")
        }
    }

    static func clear() { queue.async { lines.removeAll(); prev = "" }; flush() }
}

/// Saved songs: each song is downloaded once, kept in the app's own storage and played from that copy. The songs next
/// to the one playing are fetched ahead of time. The oldest-used songs go first when the size limit is reached.
final class SongCache {
    static let shared = SongCache()
    /// `held`: a song the library lacks, fetched to be mixed and not heard yet: it isn't listed with the saved songs, and is gone at the next launch
    private struct Entry: Codable { var size: Int; var at: Double; var held: Bool? }
    private var manifest: [String: Entry]
    private let dir: URL
    private let lock = NSLock()
    private var busy = Set<String>()
    /// songs coming in through the player right now (StreamTee): not downloaded a second time
    private var teeing = Set<String>()
    private let monitor = NWPathMonitor()
    private var onWifi = true
    var wifiNow: Bool {
        #if DEBUG
        if ProcessInfo.processInfo.environment["JUI_DATA"] != nil { return false }
        #endif
        lock.lock(); defer { lock.unlock() }; return onWifi
    }

    init() {
        let base = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        dir = base.appendingPathComponent("songs", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        // songs can be fetched again: they are left out of iCloud and computer backups
        var rv = URLResourceValues(); rv.isExcludedFromBackup = true
        var d0 = dir; try? d0.setResourceValues(rv)
        if let d = UserDefaults.standard.data(forKey: "songcache"), let m = try? JSONDecoder().decode([String: Entry].self, from: d) { manifest = m.filter { $0.value.held != true } } else { manifest = [:] }
        // the manifest and the folder agree: a file with no entry (the app quit before the save) is removed, an entry with no file is dropped
        let onDisk = (try? FileManager.default.contentsOfDirectory(atPath: dir.path)) ?? []
        let ids = Set(onDisk.map { ($0 as NSString).deletingPathExtension })
        // (not the songs' details, kept in the same folder: they were deleted here at every launch, so a launch with no
        // connection listed no saved songs)
        for f in onDisk where f != Self.metaName && !manifest.keys.contains((f as NSString).deletingPathExtension) {
            try? FileManager.default.removeItem(at: dir.appendingPathComponent(f))
        }
        manifest = manifest.filter { ids.contains($0.key) }
        monitor.pathUpdateHandler = { [weak self] p in
            guard let self else { return }
            var wifi = !p.isExpensive && !p.usesInterfaceType(.cellular)
            #if DEBUG
            if ProcessInfo.processInfo.environment["JUI_CELL"] != nil { wifi = false }
            #endif
            let up = p.status == .satisfied
            self.lock.lock()
            self.onWifi = wifi
            // downloads cut by a lost connection are asked for again
            if up { self.keepList += self.cut.filter { !self.keepList.contains($0) }; self.cut = [] }
            self.lock.unlock()
            if up { self.pump() } // back on Wi-Fi: what was left waiting carries on
        }
        monitor.start(queue: DispatchQueue(label: "net"))
    }

    // MARK: the songs' details (name, artist, cover), kept with them so the saved songs can be listed with no connection

    private static let metaName = "songs.json"
    private lazy var metaFile = dir.appendingPathComponent(Self.metaName)
    private lazy var metas: [String: Item] = {
        guard let d = try? Data(contentsOf: metaFile), let m = try? JSONDecoder().decode([String: Item].self, from: d) else { return [:] }
        return m
    }()
    private var metaDirty = false

    /// Keeps the details of songs that are saved, or about to be.
    func remember(_ items: [Item]) {
        lock.lock()
        for it in items where metas[it.id] == nil { metas[it.id] = it; metaDirty = true }
        let write = metaDirty
        lock.unlock()
        if write { saveMetas() }
    }

    /// Newer details for songs already kept (a song the server filed after it was saved): replaced, and written out.
    func update(_ items: [Item], newPicture: Bool = false) {
        lock.lock()
        var hit = false
        for it in items {
            guard let old = metas[it.id] else { continue }
            var it = it
            if it.cover == nil, !newPicture { it.cover = old.cover } // a Discover song's catalogue cover stays
            if it != old { metas[it.id] = it; hit = true }
        }
        if hit { metaDirty = true }
        lock.unlock()
        if hit { saveMetas() }
    }

    private func saveMetas() {
        lock.lock()
        // only the saved ones are written (a song that never finished saving is not listed). The ones in memory are all
        // kept: dropping them here lost the details of a song that was about to be saved (the one playing, or one the
        // player had just streamed), so it was on the phone but missing from the saved songs.
        let keep = metas.filter { manifest[$0.key] != nil || busy.contains($0.key) || waiting.contains($0.key) || teeing.contains($0.key) || keepList.contains($0.key) }
        metaDirty = false
        lock.unlock()
        if let d = try? JSONEncoder().encode(keep) { try? d.write(to: metaFile, options: .atomic) }
    }

    /// saved songs whose details were lost (an older version dropped them): fetched again from the server, once a launch
    private var repairing = false
    func repairMissing() async {
        guard Net.shared.online else { return }
        let missing = takeMissing()
        if missing.isEmpty { await refreshDetails(); return }
        for chunk in stride(from: 0, to: missing.count, by: 100).map({ Array(missing[$0..<min(missing.count, $0 + 100)]) }) {
            guard let got = try? await Api.items(["Ids": chunk.joined(separator: ","), "Fields": "AlbumArtist,RunTimeTicks,PrimaryImageAspectRatio,Genres", "EnableUserData": true]) else { continue }
            remember(got)
        }
        DebugLog.log("songcache", "repaired \(missing.count) saved songs' details")
    }

    /// Once a day: the saved songs' details as the server has them now (a new cover or a corrected name shows up).
    private func refreshDetails() async {
        let ud = UserDefaults.standard
        guard Date().timeIntervalSince1970 - ud.double(forKey: "songsRefreshed") > 86_400 else { return }
        let ids = savedItems().map(\.id)
        for i in stride(from: 0, to: ids.count, by: 100) {
            guard let got = try? await Api.items(["Ids": ids[i..<min(ids.count, i + 100)].joined(separator: ","), "Fields": "AlbumArtist,RunTimeTicks,PrimaryImageAspectRatio,Genres", "EnableUserData": true]) else { return }
            await PlayerModel.shared.applyFresh(got)
        }
        ud.set(Date().timeIntervalSince1970, forKey: "songsRefreshed")
    }

    private func takeMissing() -> [String] {
        lock.lock(); defer { lock.unlock() }
        let m = repairing ? [] : manifest.keys.filter { metas[$0] == nil }
        repairing = true
        return m
    }

    /// The songs on this device, the most recently played first (the ones whose details are known).
    func savedItems() -> [Item] {
        lock.lock(); defer { lock.unlock() }
        return manifest.filter { $0.value.held != true }.sorted { $0.value.at > $1.value.at }.compactMap { metas[$0.key] }
    }

    private var exts: [String: String] = Dictionary(uniqueKeysWithValues: (UserDefaults.standard.dictionary(forKey: "songexts") as? [String: String] ?? [:]).map { ($0.key, $0.value) })
    private func file(_ id: String) -> URL { dir.appendingPathComponent(id + "." + (exts[id] ?? "mp3")) }
    private static func ext(for mime: String?, url: URL?) -> String {
        let m = (mime ?? "").lowercased()
        if m.contains("flac") { return "flac" }
        if m.contains("mp4") || m.contains("m4a") || m.contains("aac") { return "m4a" }
        if m.contains("wav") { return "wav" }
        if m.contains("ogg") || m.contains("opus") { return "ogg" }
        return "mp3"
    }
    /// whether songs are saved on the phone at all (the setting)
    var enabled: Bool { Settings.shared.songCache }

    /// being downloaded by the cache right now
    func isBusy(_ id: String) -> Bool { lock.lock(); defer { lock.unlock() }; return busy.contains(id) || teeing.contains(id) }

    func teeStarted(_ id: String) { lock.lock(); teeing.insert(id); lock.unlock() }
    func teeEnded(_ id: String) { lock.lock(); teeing.remove(id); lock.unlock() }

    /// A song the player streamed in full (StreamTee): its file becomes the saved copy, with its details and cover,
    /// so it is never fetched again.
    func adopt(_ it: Item, file tmp: URL, mime: String?) {
        let limit = Settings.shared.songCacheMb * 1_048_576
        lock.lock()
        teeing.remove(it.id)
        guard manifest[it.id] == nil else { lock.unlock(); try? FileManager.default.removeItem(at: tmp); return }
        exts[it.id] = SongCache.ext(for: mime, url: nil)
        UserDefaults.standard.set(exts, forKey: "songexts")
        let dest = file(it.id)
        lock.unlock()
        try? FileManager.default.removeItem(at: dest)
        do { try FileManager.default.moveItem(at: tmp, to: dest) } catch { return }
        let size = (try? FileManager.default.attributesOfItem(atPath: dest.path)[.size] as? Int) ?? 0
        remember([it])
        lock.lock()
        manifest[it.id] = Entry(size: size, at: Date().timeIntervalSince1970)
        trim(limit: limit)
        save()
        lock.unlock()
        saveMetas()
        DebugLog.log("tee", "saved \(it.id) \(size / 1024) KB")
        NotificationCenter.default.post(name: .songSaved, object: it.id)
        let meta = it
        Task.detached(priority: .utility) {
            for px in [120, 132, 160, 600, 700] { if let u = Pic.square(meta, px) { _ = await ImageStore.shared.load(u) } }
        }
    }

    /// a copy that would not play: forget it
    /// `unplayable`: the file is one the phone can't play, so it isn't saved again
    func drop(_ id: String, unplayable: Bool = false) {
        lock.lock(); defer { lock.unlock() }
        if unplayable { bad.insert(id); UserDefaults.standard.set(Array(bad), forKey: "songsUnplayable") }
        try? FileManager.default.removeItem(at: file(id))
        manifest[id] = nil
        save()
    }
    private func save() { if let d = try? JSONEncoder().encode(manifest) { UserDefaults.standard.set(d, forKey: "songcache") } }

    /// The saved copy of a song (a file address), or nil. Using it marks the song as recently used.
    func cached(_ id: String) -> URL? {
        lock.lock(); defer { lock.unlock() }
        guard manifest[id] != nil, FileManager.default.fileExists(atPath: file(id).path) else { return nil }
        manifest[id]?.at = Date().timeIntervalSince1970
        return file(id)
    }

    /// whether a song is kept on this device (no use mark: only for drawing)
    func isSaved(_ id: String) -> Bool {
        lock.lock(); defer { lock.unlock() }
        return manifest[id] != nil
    }

    func stats() -> (count: Int, bytes: Int) {
        lock.lock(); defer { lock.unlock() }
        return (manifest.count, manifest.values.reduce(0) { $0 + $1.size })
    }

    func clear() {
        lock.lock(); defer { lock.unlock() }
        try? FileManager.default.removeItem(at: dir)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        manifest = [:]
        metas = [:]
        waiting = []; keepList = []; cut = []; bad = []
        UserDefaults.standard.removeObject(forKey: "songsUnplayable")
        exts = [:]
        UserDefaults.standard.removeObject(forKey: "songexts")
        save()
    }

    private var waiting: [String] = []
    /// whole playlists being saved for offline: fetched after the songs the player needs next
    private var keepList: [String] = []
    /// downloads that lost their connection part way
    private var cut: [String] = []
    private var bad = Set(UserDefaults.standard.stringArray(forKey: "songsUnplayable") ?? [])
    private var running = 0

    /// Saves every song of a playlist, so it plays with no connection (with the same setting and Wi-Fi rule as the rest).
    func keep(_ items: [Item]) {
        guard Settings.shared.songCache else { return } // (off Wi-Fi they wait in the list: see pump)
        let songs = items.filter { $0.type == "Audio" && !$0.isVirtual }
        lock.lock()
        let have = Set(keepList)
        let add = songs.map(\.id).filter { manifest[$0] == nil && !busy.contains($0) && !teeing.contains($0) && !have.contains($0) }
        keepList += add
        lock.unlock()
        guard !add.isEmpty else { return }
        remember(songs)
        pump()
    }
    private var currentTimer: DispatchWorkItem?

    /// Saves the songs that will play next, and (a few seconds in, so it does not slow the start) the one playing:
    /// when the setting is on, and on Wi-Fi if it says so. Two downloads at a time; songs that left the window are not fetched.
    /// Only songs that are files on the server: not online-only ones (YouTube / SoundCloud / catalogue) and not Discover songs
    /// not yet filed (`notOnServer`), which a download would make the server fetch.
    /// Listening together: only a saved song can be put at an exact place, so the one that plays and the next are saved over mobile data
    /// too (instead of streamed, so about the same data).
    var together: Bool { get { lock.lock(); defer { lock.unlock() }; return exact } set { lock.lock(); exact = newValue; lock.unlock() } }
    private var exact = false

    func precache(_ queue: [Item], from i: Int, notOnServer: Set<String> = []) {
        let s = Settings.shared
        lock.lock(); let wifi = onWifi || !s.songCacheWifi, exact = exact; lock.unlock()
        guard s.songCache, wifi || exact, queue.indices.contains(i) else { return }
        let count = exact ? (wifi ? max(1, s.songAhead) : 1) : max(0, s.songAhead)
        func local(_ it: Item) -> Bool { isFile(it) && !notOnServer.contains(it.id) }
        let next = queue[(i + 1)..<min(queue.count, i + 1 + count)].filter(local)
        var ahead = next.map(\.id)
        if wifi, i > 0, local(queue[i - 1]) { ahead.append(queue[i - 1].id) } // the one before too: Previous plays at once
        // their lyrics are kept on the phone with them, so a saved song shows its lyrics offline too
        let lyricItems = Array(next)
        Task { for it in lyricItems { _ = await LyricsStore.shared.load(it) } }
        lock.lock()
        waiting = ahead.filter { manifest[$0] == nil && !busy.contains($0) }
        lock.unlock()
        remember(Array(queue[max(0, i - 1)..<min(queue.count, i + 1 + count)]))
        pump()
        currentTimer?.cancel()
        guard local(queue[i]) else { return }
        let cur = queue[i].id
        let w = DispatchWorkItem { [weak self] in
            guard let self else { return }
            self.lock.lock()
            if self.manifest[cur] == nil && !self.busy.contains(cur) && !self.teeing.contains(cur) && !self.waiting.contains(cur) { self.waiting.insert(cur, at: 0) }
            self.lock.unlock()
            self.pump()
        }
        currentTimer = w
        DispatchQueue.main.asyncAfter(deadline: .now() + 6, execute: w)
    }

    /// the song that plays, at once: it streams, and can't be put at an exact place (listening together)
    /// online songs the server has filed since: files like any other now, whatever the details kept here still say
    private var filed: Set<String> = []
    func nowFiled(_ id: String) {
        lock.lock(); filed.insert(id); bad.remove(id); held[id] = nil
        if manifest[id]?.held != nil { manifest[id]?.held = nil; save() }
        lock.unlock()
    }
    /// where the server keeps songs the library lacks, and how large they are
    private var held: [String: (path: String, size: Int64)] = [:]
    /// A song the library lacks, which the server has fetched to mix: saved from where it is kept, so that nothing is filed.
    func hold(_ it: Item, _ path: String, size: Int64?) {
        let s = Settings.shared
        guard s.songCache, path.hasPrefix("/Monarth/"), let size else { return }
        remember([it])
        lock.lock()
        // (thrown away and fetched again by the server it can be another file)
        let same = manifest[it.id].map { $0.held != true || Int64($0.size) == size } ?? false
        guard onWifi || !s.songCacheWifi, !filed.contains(it.id), !busy.contains(it.id), !bad.contains(it.id), !same else { lock.unlock(); return }
        held[it.id] = (path, size)
        running += 1
        lock.unlock()
        DebugLog.log("songcache", "an outside song is fetched, not filed")
        download(it.id)
    }
    private func isFile(_ it: Item) -> Bool { lock.lock(); defer { lock.unlock() }; return !it.isVirtual || filed.contains(it.id) }

    func fetch(_ it: Item) {
        guard Settings.shared.songCache, isFile(it) else { return }
        remember([it])
        lock.lock()
        guard exact, manifest[it.id] == nil, !busy.contains(it.id), !bad.contains(it.id) else { lock.unlock(); return }
        running += 1
        lock.unlock()
        download(it.id)
    }

    private var renewed = Set<String>()
    /// The saved copy isn't the file the server has now: fetched again (once a launch), and the old copy plays until it is in.
    /// False: not now.
    func renew(_ id: String) -> Bool {
        let s = Settings.shared
        lock.lock()
        guard s.songCache, onWifi || !s.songCacheWifi, manifest[id] != nil, !busy.contains(id), !bad.contains(id), renewed.insert(id).inserted else { lock.unlock(); return false }
        running += 1
        lock.unlock()
        download(id)
        return true
    }

    private func pump() {
        let s = Settings.shared
        lock.lock()
        // looked at before every song, not only when a playlist is opened: leaving Wi-Fi half way used to carry on over mobile data
        let wifi = onWifi || !s.songCacheWifi
        guard s.songCache, wifi || exact else { lock.unlock(); return }
        var start: [String] = []
        while running < 2, !waiting.isEmpty || wifi && !keepList.isEmpty {
            let id = waiting.isEmpty ? keepList.removeFirst() : waiting.removeFirst()
            if manifest[id] != nil || busy.contains(id) || teeing.contains(id) || bad.contains(id) { continue }
            running += 1
            start.append(id)
        }
        lock.unlock()
        for id in start { download(id) }
    }

    private func download(_ id: String) {
        // a copy kept for later, not a play: the request says so, so the server doesn't file a Discover song for it;
        // `lib=1`: the library copy (tags, cover), never the bytes a just-saved online song was streamed as
        lock.lock(); let kept = held[id]; lock.unlock()
        guard let url = kept.map({ Api.keyed($0.path, [:]) }) ?? Api.keyed("/Audio/\(id)/stream", ["static": true, "lib": 1, "deviceId": Session.shared.deviceId, "prefetch": 1]) else { return }
        // read on the caller's thread (the main thread), not on the download's
        let limit = Settings.shared.songCacheMb * 1_048_576
        lock.lock()
        busy.insert(id)
        lock.unlock()
        var req = URLRequest(url: url)
        let exact = together
        if !exact { req.networkServiceType = .background } // the stream that is playing goes first
        if Settings.shared.songCacheWifi, !exact { req.allowsCellularAccess = false; req.allowsExpensiveNetworkAccess = false }
        URLSession.shared.downloadTask(with: req) { [weak self] tmp, resp, err in
            guard let self else { return }
            defer {
                self.lock.lock(); self.busy.remove(id); self.running = max(0, self.running - 1); self.lock.unlock()
                self.pump()
            }
            if err != nil { self.lock.lock(); if !self.cut.contains(id) { self.cut.append(id) }; self.lock.unlock() }
            guard let tmp, let http = resp as? HTTPURLResponse, http.statusCode == 200 else { return }
            self.lock.lock()
            self.exts[id] = SongCache.ext(for: http.value(forHTTPHeaderField: "Content-Type"), url: nil)
            UserDefaults.standard.set(self.exts, forKey: "songexts")
            let dest = self.file(id) // read under the lock: exts is changed by the other downloads
            self.lock.unlock()
            try? FileManager.default.removeItem(at: dest)
            do { try FileManager.default.moveItem(at: tmp, to: dest) } catch { return }
            let size = (try? FileManager.default.attributesOfItem(atPath: dest.path)[.size] as? Int) ?? 0
            self.lock.lock()
            self.manifest[id] = Entry(size: size, at: Date().timeIntervalSince1970, held: kept != nil && !self.filed.contains(id) ? true : nil)
            self.trim(limit: limit)
            self.save()
            let meta = self.metas[id]
            self.lock.unlock()
            self.saveMetas()
            NotificationCenter.default.post(name: .songSaved, object: id)
            // its cover too, at the sizes the lists, the queue and the full-screen player ask for, so a saved song has art offline
            if let meta {
                Task.detached(priority: .utility) {
                    for px in [120, 132, 160, 600, 700] { if let u = Pic.square(meta, px) { _ = await ImageStore.shared.load(u) } }
                }
            }
        }.resume()
    }

    /// the oldest-used songs go first when the size limit is reached (the caller holds the lock)
    private func trim(limit: Int) {
        var total = manifest.values.reduce(0) { $0 + $1.size }
        for (id, e) in manifest.sorted(by: { $0.value.at < $1.value.at }) where total > limit {
            try? FileManager.default.removeItem(at: file(id))
            manifest[id] = nil
            total -= e.size
        }
    }
}


/// a song was just saved on the phone (its id)
extension Notification.Name { static let songSaved = Notification.Name("songSavedOnPhone") }

// MARK: - Streaming that keeps the bytes

/// Plays a song through the app instead of straight from the server: one download at full speed into a temporary file,
/// which the player reads from as the bytes arrive. A seek past what is in starts a second download from there, into the same
/// file, so it plays in a moment; the first one stops where the second began, and nothing is fetched twice. When the last byte
/// is in, the file becomes the song's saved copy, so it isn't fetched again. Dropped (a skip) before then, the download stops
/// and the partial file is thrown away.
final class StreamTee: NSObject, AVAssetResourceLoaderDelegate, URLSessionDataDelegate {
    let item: Item
    private let real: URL
    private let q = DispatchQueue(label: "tee")
    private lazy var session: URLSession = {
        let oq = OperationQueue(); oq.underlyingQueue = q; oq.maxConcurrentOperationCount = 1
        return URLSession(configuration: .default, delegate: self, delegateQueue: oq)
    }()
    private var task: URLSessionDataTask?
    private let tmp: URL
    private var writer: FileHandle?
    private var reader: FileHandle?
    private var have = 0 // bytes in, from the start
    private var at = 0 // where the first download writes next
    /// the part fetched ahead for a seek: where it starts and how far it has come
    private var far: (from: Int, to: Int)?
    private var ahead: URLSessionDataTask?
    /// bytes in so far (a stalled song waits while this grows)
    var received: Int { q.sync { have + (far.map { $0.to - $0.from } ?? 0) } }
    private var total = -1
    private var mime: String?
    private var pending: [AVAssetResourceLoadingRequest] = []
    private var failed: Error?
    private var finished = false
    private var cancelled = false
    /// the server is converting this song as it sends it, so its length isn't known: the player can't read it through here
    private(set) var noLength = false
    var onNoLength: (() -> Void)?
    /// its download ended before the song was all in
    var isBroken: Bool { q.sync { failed != nil && !finished } }

    /// the asset for the player: the song's address with a scheme only this delegate answers
    let asset: AVURLAsset

    init?(_ it: Item, url: URL) {
        guard var c = URLComponents(url: url, resolvingAgainstBaseURL: false) else { return nil }
        c.scheme = "jtee"
        guard let fake = c.url else { return nil }
        item = it
        real = url
        tmp = FileManager.default.temporaryDirectory.appendingPathComponent("tee-\(UUID().uuidString)")
        asset = AVURLAsset(url: fake)
        super.init()
        asset.resourceLoader.setDelegate(self, queue: q)
    }

    /// stops the download and throws the partial file away (nothing happens once it is saved)
    func cancel() {
        q.async {
            guard !self.finished, !self.cancelled else { return }
            self.cancelled = true
            self.task?.cancel()
            self.session.invalidateAndCancel()
            self.cleanup()
            SongCache.shared.teeEnded(self.item.id)
            for r in self.pending { r.finishLoading(with: URLError(.cancelled)) }
            self.pending = []
        }
    }

    private func cleanup() {
        try? writer?.close(); writer = nil
        try? reader?.close(); reader = nil
        if !finished { try? FileManager.default.removeItem(at: tmp) }
    }

    private func start() {
        guard task == nil, !cancelled else { return }
        FileManager.default.createFile(atPath: tmp.path, contents: nil)
        writer = try? FileHandle(forWritingTo: tmp)
        reader = try? FileHandle(forReadingFrom: tmp)
        SongCache.shared.teeStarted(item.id)
        var r = URLRequest(url: real)
        r.networkServiceType = .avStreaming
        task = session.dataTask(with: r)
        task?.resume()
    }

    // MARK: the player asks

    func resourceLoader(_ loader: AVAssetResourceLoader, shouldWaitForLoadingOfRequestedResource r: AVAssetResourceLoadingRequest) -> Bool {
        if cancelled { return false }
        start()
        pending.append(r)
        serve()
        reach()
        return true
    }

    func resourceLoader(_ loader: AVAssetResourceLoader, didCancel r: AVAssetResourceLoadingRequest) {
        pending.removeAll { $0 === r }
    }

    /// The player's latest request is well past what is in: its bytes are fetched on their own.
    private func reach() {
        guard total > 0, failed == nil, !finished, !cancelled, let d = pending.last?.dataRequest else { return }
        let want = Int(d.currentOffset), near = 262_144
        if want <= have + near || want >= total { return }
        if let f = far, want >= f.from, want <= f.to + near { return }
        ahead?.cancel()
        far = (want, want)
        var r = URLRequest(url: real)
        r.networkServiceType = .avStreaming
        r.setValue("bytes=\(want)-", forHTTPHeaderField: "Range")
        ahead = session.dataTask(with: r)
        ahead?.resume()
    }

    // MARK: the server sends

    func urlSession(_ s: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse, completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        let h = response as? HTTPURLResponse
        if dataTask !== task {
            // only a server that really starts at the asked place is of use; otherwise the first download is waited for
            let ok = dataTask === ahead && h?.statusCode == 206 && (h?.value(forHTTPHeaderField: "Content-Range") ?? "").hasPrefix("bytes \(far?.from ?? -1)-")
            if !ok, dataTask === ahead { ahead = nil; far = nil }
            completionHandler(ok ? .allow : .cancel)
            return
        }
        guard let h, h.statusCode == 200, response.expectedContentLength > 0 else {
            failed = URLError(.badServerResponse, userInfo: ["status": h?.statusCode ?? 0])
            if h?.statusCode == 200 { noLength = true; onNoLength?() }
            completionHandler(.cancel)
            serve()
            return
        }
        total = Int(response.expectedContentLength)
        mime = h.value(forHTTPHeaderField: "Content-Type")
        completionHandler(.allow)
        serve()
        reach()
    }

    func urlSession(_ s: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        guard let w = writer else { return }
        let first = dataTask === task
        guard first || (dataTask === ahead && far != nil) else { return }
        do {
            try w.seek(toOffset: UInt64(first ? at : far!.to))
            try w.write(contentsOf: data)
        } catch { failed = error; task?.cancel(); ahead?.cancel(); serve(); return }
        if first { at += data.count; have = max(have, at) } else { far!.to += data.count }
        // the first download has come to where the second began: it stops, and the second one is now the only one
        if let f = far, have >= f.from {
            have = max(have, f.to)
            if let a = ahead { let old = task; task = a; at = f.to; ahead = nil; far = nil; old?.cancel() }
            else if have == total { let old = task; task = nil; far = nil; old?.cancel(); done(s) }
            else { far = nil } // (the second one was cut: the first carries on over what it left)
        }
        serve()
    }

    func urlSession(_ s: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        if cancelled || finished { return }
        if task === ahead { ahead = nil; serve(); return } // what it brought stays
        guard task === self.task else { return } // one that was replaced
        if error == nil && total > 0 && have == total { done(s); return }
        failed = failed ?? error ?? URLError(.networkConnectionLost)
        s.invalidateAndCancel()
        serve()
        SongCache.shared.teeEnded(item.id)
    }

    /// Part-downloaded songs left behind when the app was closed mid-song: nothing reads them again. Called at launch, before any
    /// song plays (the list is taken at once, so a download that starts now is never in it).
    static func sweep() {
        let fm = FileManager.default, dir = fm.temporaryDirectory
        let old = ((try? fm.contentsOfDirectory(atPath: dir.path)) ?? []).filter { $0.hasPrefix("tee-") }
        guard !old.isEmpty else { return }
        DispatchQueue.global(qos: .utility).async { for n in old { try? fm.removeItem(at: dir.appendingPathComponent(n)) }; DebugLog.log("cache", "removed \(old.count) part-downloaded songs") }
    }

    /// Every byte is in.
    private func done(_ s: URLSession) {
        s.finishTasksAndInvalidate()
        finished = true
        try? writer?.close(); writer = nil
        serve()
        do {
            // the bytes stay where the player reads them until it lets go; the saved copy is a copy of them
            let copy = tmp.deletingLastPathComponent().appendingPathComponent("tee-done-\(UUID().uuidString)")
            if (try? FileManager.default.copyItem(at: tmp, to: copy)) != nil, SongCache.shared.enabled {
                SongCache.shared.adopt(item, file: copy, mime: mime)
            } else {
                try? FileManager.default.removeItem(at: copy)
                SongCache.shared.teeEnded(item.id)
            }
        }
    }

    // MARK: answering the player from the file

    private var uti: String {
        let m = (mime ?? "").split(separator: ";").first.map { String($0).lowercased() } ?? ""
        switch m {
        case "audio/mpeg", "audio/mp3": return UTType.mp3.identifier
        case "audio/mp4", "audio/m4a", "audio/x-m4a", "audio/aac": return UTType.mpeg4Audio.identifier
        default: return UTType(mimeType: m)?.identifier ?? UTType.mpeg4Audio.identifier
        }
    }

    private func serve() {
        guard !pending.isEmpty else { return }
        var left: [AVAssetResourceLoadingRequest] = []
        for r in pending {
            if r.isCancelled { continue }
            if total > 0, let info = r.contentInformationRequest {
                info.contentType = uti
                info.contentLength = Int64(total)
                info.isByteRangeAccessSupported = true
            }
            guard let d = r.dataRequest else {
                if total > 0 { r.finishLoading() } else if let f = failed { r.finishLoading(with: f) } else { left.append(r) }
                continue
            }
            if total <= 0 { if let f = failed { r.finishLoading(with: f) } else { left.append(r) }; continue }
            let end = d.requestsAllDataToEndOfResource ? total : min(total, Int(d.requestedOffset) + d.requestedLength)
            var at = Int(d.currentOffset)
            // what is in: up to 512 KB a go
            while let rd = reader {
                let upTo = at < have ? have : far.map { at >= $0.from ? $0.to : 0 } ?? 0
                let n = min(min(end, upTo) - at, 524_288)
                if n <= 0 { break }
                guard (try? rd.seek(toOffset: UInt64(at))) != nil, let chunk = try? rd.read(upToCount: n), !chunk.isEmpty else { break }
                d.respond(with: chunk)
                at += chunk.count
            }
            if at >= end { r.finishLoading() }
            else if let f = failed { r.finishLoading(with: f) }
            else { left.append(r) }
        }
        pending = left
    }

    deinit {
        task?.cancel()
        try? FileManager.default.removeItem(at: tmp) // the saved copy is a copy: these are the bytes the player read
    }
}
