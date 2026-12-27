import CryptoKit
import Foundation
import Network
import SwiftUI

// MARK: - Whether the app is on screen

/// Music keeps the app running in the background, so loops that only serve what is on screen wait here until it is back.
/// The app isn't on the screen. Everything that moves by itself stops then: with music playing the app goes on running out of sight,
/// SwiftUI went on drawing there as fast as it could, and iOS closes an app that keeps the processor that busy (it did: "cpu_resource_fatal").
@Observable final class Away {
    static let shared = Away()
    fileprivate(set) var on = false
    /// it is out of sight and still kept the processor busy: the player's screens are taken down until it is back
    fileprivate(set) var bare = false
    /// when they were put back: the full screen is simply there again, as it was left (it slid up anew, with its queue closed)
    @ObservationIgnored fileprivate(set) var restored = Date.distantPast
    /// how far the full screen's queue is open: 0 closed, 1 small, 2 full (and whether its button opened it)
    @ObservationIgnored var queue: (level: CGFloat, byButton: Bool) = (0, false)
    /// when the lyrics were last put up afresh because the app came back
    @ObservationIgnored var back = Date.distantPast
}

/// An endless movement: started when the view comes, taken away with the app out of sight, started afresh when it is back.
struct Endless: ViewModifier {
    let movement: Animation, move: (Bool) -> Void
    func body(content: Content) -> some View {
        content.id(Away.shared.on).transition(.identity).onChange(of: Away.shared.on, initial: true) { _, away in
            var t = Transaction(); t.disablesAnimations = true
            withTransaction(t) { move(false) }
            if !away { withAnimation(movement) { move(true) } }
        }
    }
}
extension View { func endless(_ a: Animation, _ move: @escaping (Bool) -> Void) -> some View { modifier(Endless(movement: a, move: move)) } }

@MainActor enum Front {
    nonisolated(unsafe) private(set) static var away = false // (set and read on the main thread)
    /// called once at launch, before the app can go to the background
    static func start() {
        let nc = NotificationCenter.default
        nc.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { _ in away = true; Away.shared.on = true; watch() }
        nc.addObserver(forName: UIApplication.willEnterForegroundNotification, object: nil, queue: .main) { _ in away = false; Away.shared.on = false; if Away.shared.bare { Away.shared.restored = Date(); Away.shared.bare = false } }
    }
    /// The log says so when the app is busy out of sight. iOS closes an app that is at 80 % for 48 seconds, so well before that
    /// whatever is being drawn is taken down.
    nonisolated private static func watch() {
        func used() -> Double { var u = rusage(); getrusage(RUSAGE_SELF, &u); return Double(u.ru_utime.tv_sec + u.ru_stime.tv_sec) + Double(u.ru_utime.tv_usec + u.ru_stime.tv_usec) / 1e6 }
        var most = 0.6
        #if DEBUG
        if ProcessInfo.processInfo.environment["JUI_BUSY"] != nil { most = -1 } // (a test: always too busy)
        #endif
        func look(_ was: Double, _ at: Date, _ n: Int) {
            DispatchQueue.main.asyncAfter(deadline: .now() + (n < 4 ? 5 : 15)) {
                guard away else { return }
                let u = used(), s = Date().timeIntervalSince(at)
                if s > 1, (u - was) / s > most, !Away.shared.bare { DebugLog.log("app", "too busy: the player's screens are taken down"); Away.shared.bare = true }
                if s > 1, (u - was) / s > 0.3 { DebugLog.log("app", "busy in the background: \(Int((u - was) / s * 100))% over \(Int(s)) s") }
                look(u, Date(), n + 1)
            }
        }
        look(used(), Date(), 0)
    }
    static func wait() async {
        guard away else { return }
        for await _ in NotificationCenter.default.notifications(named: UIApplication.willEnterForegroundNotification) { return }
    }
}

// MARK: - Whether the server can be reached

/// Online means the phone has a network AND the server answered the last time it was asked.
/// Read on the main thread (the views and the player both are).
@Observable
final class Net {
    static let shared = Net()

    private(set) var hasNetwork = true
    /// on mobile data, or a phone's hotspot
    private(set) var metered = false
    private(set) var serverDown = false
    var online: Bool { hasNetwork && !serverDown }

    @ObservationIgnored private let monitor = NWPathMonitor()
    @ObservationIgnored private var probing = false

    private init() {
        monitor.pathUpdateHandler = { p in
            let ok = p.status == .satisfied, paid = p.isExpensive || p.usesInterfaceType(.cellular)
            DispatchQueue.main.async {
                let s = Net.shared
                if ok, s.metered != paid { s.metered = paid }
                let was = s.online
                s.hasNetwork = ok
                // back on a network: ask the server straight away rather than waiting for the next page load
                if ok && s.serverDown { s.probe() }
                if !was && s.online { s.cameBack() }
            }
        }
        monitor.start(queue: DispatchQueue(label: "net.path"))
        // back in front with the server down: asked at once, and every 5 s again
        NotificationCenter.default.addObserver(forName: UIApplication.willEnterForegroundNotification, object: nil, queue: .main) { _ in
            DispatchQueue.main.async { let s = Net.shared; if s.serverDown { s.probe(); s.scheduleProbe() } } // (after Front has noticed)
        }
        // a small request every 30 s while the app is open: a network can be "up" with the server out of reach (a captive Wi-Fi,
        // a dead tunnel), and only a real answer tells
        Timer.scheduledTimer(withTimeInterval: 30, repeats: true) { _ in
            DispatchQueue.main.async {
                guard UIApplication.shared.applicationState == .active else { return }
                Net.shared.probe()
            }
        }
    }

    /// A request failed for want of a connection (not an answer from the server, which is still online).
    static func requestFailed(_ e: Error) {
        let code = (e as? URLError)?.code
        let down: Set<URLError.Code> = [.notConnectedToInternet, .cannotConnectToHost, .cannotFindHost, .timedOut, .networkConnectionLost,
                                        .dnsLookupFailed, .internationalRoamingOff, .dataNotAllowed, .secureConnectionFailed]
        guard let code, down.contains(code) else { return }
        DispatchQueue.main.async { Net.shared.verify() }
    }

    static func requestWorked() {
        DispatchQueue.main.async {
            let s = Net.shared
            if s.serverDown { s.serverDown = false; s.cameBack() }
        }
    }

    /// One request failed: the server is asked before the app counts as offline. (A single slow page, or a connection dropped
    /// while the phone slept, used to grey everything out for up to 15 s.)
    func verify() { if !serverDown { probe() } }

    private func cameBack() {
        Task { await VideoDownloads.shared.sync() }
        // a song that stopped when the connection dropped starts again where it stopped
        Task { @MainActor in PlayerModel.shared.recover(always: true) }
        // the plays made offline: the server's play counts and scores catch up
        Task { @MainActor in ReportOutbox.shared.flush(); ScoreOutbox.shared.flush() }
    }

    /// While the server is down it is asked again every 5 s, so the app notices when it is back; every 60 s in the background (saved
    /// songs playing), where only a song waiting to carry on needs it. One chain at a time: a new one ends the last.
    @ObservationIgnored private var chain = 0
    private func scheduleProbe() {
        chain += 1
        let mine = chain
        DispatchQueue.main.asyncAfter(deadline: .now() + (Front.away ? 60 : 5)) { [weak self] in
            guard let self, self.serverDown, self.chain == mine else { return }
            self.probe()
            self.scheduleProbe()
        }
    }

    func probe() {
        guard !probing, Session.shared.isSignedIn else { return }
        probing = true
        Task {
            var up = await Self.answers()
            // asked twice before the app goes offline: one lost answer is not a server that is down
            if !up, !serverDown { try? await Task.sleep(nanoseconds: 700_000_000); up = await Self.answers() }
            let ok = up
            await MainActor.run {
                self.probing = false
                if ok { Self.requestWorked() } else if !self.serverDown { self.serverDown = true; self.scheduleProbe() }
            }
        }
    }

    /// Whether the server says anything at all within 5 s.
    private static func answers() async -> Bool {
        guard let u = Api.url("/System/Info/Public") else { return false }
        var r = URLRequest(url: u, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 5)
        r.setValue("application/json", forHTTPHeaderField: "Accept")
        return (try? await URLSession.shared.data(for: r)) != nil
    }

    /// whether a song can play right now: anything when online, only songs saved on the phone when not
    static func playable(_ it: Item) -> Bool { shared.online || SongCache.shared.isSaved(it.id) }

    /// whether a film, show, album or library has anything that works offline (always true when online)
    @MainActor static func usable(_ it: Item) -> Bool {
        if shared.online { return true }
        return Local.has(it)
    }
}

/// Playlists opened on this phone: their songs are saved, so they play offline.
@MainActor enum KeptPlaylists {
    static var ids: [String] { UserDefaults.standard.stringArray(forKey: "keptPlaylists") ?? [] }
    static func add(_ id: String) {
        var a = ids.filter { $0 != id }
        a.insert(id, at: 0)
        UserDefaults.standard.set(Array(a.prefix(60)), forKey: "keptPlaylists")
    }
    static func drop(_ id: String) { UserDefaults.standard.set(ids.filter { $0 != id }, forKey: "keptPlaylists") }
    /// the playlist's songs that are on the phone, from its last copy
    static func songs(_ id: String) -> [Item] {
        let all = (Api.saved("/Playlists/\(id)/Items", ["userId": Api.uid, "Fields": "RunTimeTicks,AlbumArtist"]) as ItemsResult?)?.items ?? []
        return all.filter { SongCache.shared.isSaved($0.id) }
    }
    /// kept playlists with something to play, with their details
    static func available() -> [Item] {
        ids.compactMap { id in songs(id).isEmpty ? nil : (Api.savedItem(id) ?? Item(id: id, type: "Playlist")) }
    }
}

/// What is on the phone, for the offline pages: downloaded films and episodes, saved songs.
@MainActor enum Local {
    /// a title (film, series, album, artist) with something on the phone
    static func has(_ it: Item) -> Bool {
        let id = it.id, n = Scores.norm(id)
        switch it.type {
        case "Movie", "Episode", "Video": return VideoDownloads.shared.all.contains { $0.done && Scores.norm($0.id) == n }
        case "Series": return VideoDownloads.shared.all.contains { $0.done && $0.seriesId.map(Scores.norm) == n }
        case "MusicAlbum": return SongCache.shared.savedItems().contains { $0.albumId.map(Scores.norm) == n }
        case "MusicArtist": return SongCache.shared.savedItems().contains { ($0.artists ?? []).contains(it.title) || $0.albumArtist == it.title }
        case "Audio": return SongCache.shared.isSaved(id)
        case "Book": return BookStore.shared.has(id)
        default: return false
        }
    }
    /// what a tile opens, when there is no connection: only a film or show with something downloaded
    static func has(route r: Route) -> Bool {
        switch r {
        case .movie(let id): return has(Item(id: id, type: "Movie"))
        case .show(let id): return has(Item(id: id, type: "Series"))
        case .album(let id): return has(Item(id: id, type: "MusicAlbum"))
        case .playlist(let id): return !KeptPlaylists.songs(id).isEmpty
        case .book(let id): return MainActor.assumeIsolated { BookStore.shared.has(id) }
        default: return false
        }
    }
    /// a library (by its kind) with anything on the phone
    static func hasLibrary(_ collectionType: String?) -> Bool {
        switch collectionType {
        case "movies": return VideoDownloads.shared.all.contains { $0.done && !$0.isEpisode }
        case "tvshows": return VideoDownloads.shared.all.contains { $0.done && $0.isEpisode }
        case "music": return !SongCache.shared.savedItems().isEmpty
        case "books": return MainActor.assumeIsolated { !BookStore.shared.books.isEmpty }
        default: return false
        }
    }

    /// how often each song was played on this phone (kept for the offline rows, which have no server to rank them)
    static func countPlay(_ id: String) {
        var c = UserDefaults.standard.dictionary(forKey: "localPlays") as? [String: Int] ?? [:]
        c[Scores.norm(id), default: 0] += 1
        UserDefaults.standard.set(c, forKey: "localPlays")
    }
    /// the saved songs in the server's last ranking (kept from You'll Enjoy), then the ones played most here, then the most recent
    static func enjoyed(_ n: Int = 25) -> [Item] {
        let c = UserDefaults.standard.dictionary(forKey: "localPlays") as? [String: Int] ?? [:]
        let ranked = UserDefaults.standard.stringArray(forKey: "shortScoreIds") ?? []
        let rank = Dictionary(ranked.enumerated().map { ($0.element, $0.offset) }, uniquingKeysWith: { a, _ in a })
        let saved = SongCache.shared.savedItems()
        return Array(saved.enumerated().sorted { a, b in
            let ka = Scores.norm(a.element.id), kb = Scores.norm(b.element.id)
            let ra = rank[ka] ?? Int.max, rb = rank[kb] ?? Int.max
            if ra != rb { return ra < rb }
            let x = c[ka] ?? 0, y = c[kb] ?? 0
            return x != y ? x > y : a.offset < b.offset
        }.map(\.element).prefix(n))
    }
}

/// Greys out (and turns off) what can't be used with no connection.
struct OfflineDim: ViewModifier {
    let ok: Bool
    func body(content: Content) -> some View {
        content.grayscale(ok ? 0 : 1).opacity(ok ? 1 : 0.35).allowsHitTesting(ok)
    }
}
extension View {
    /// greyed out and untappable when offline, unless `ok` (something on the phone)
    func offline(_ ok: @autoclosure () -> Bool) -> some View { modifier(OfflineDim(ok: Net.shared.online || ok())) }
}

/// Play reports made with no connection (a song or film finished, where it was left): kept, and sent when the server answers again.
@MainActor final class ReportOutbox {
    static let shared = ReportOutbox()
    private let key = "reportOutbox"
    private var sending = false
    func add(_ path: String, _ body: [String: Any]) {
        guard let d = try? JSONSerialization.data(withJSONObject: ["path": path, "body": body]) else { return }
        var list = UserDefaults.standard.array(forKey: key) as? [Data] ?? []
        list.append(d)
        UserDefaults.standard.set(Array(list.suffix(500)), forKey: key)
    }
    func flush() {
        guard !sending, Net.shared.online else { return }
        let list = UserDefaults.standard.array(forKey: key) as? [Data] ?? []
        guard !list.isEmpty else { return }
        sending = true
        Task {
            var left: [Data] = []
            for d in list {
                guard let o = (try? JSONSerialization.jsonObject(with: d)) as? [String: Any], let p = o["path"] as? String,
                      let b = o["body"] as? [String: Any] else { continue }
                if (try? await Api.request(p, method: "POST", body: b, quiet: true)) == nil { left.append(d) }
            }
            // anything added while sending stays too
            let now = UserDefaults.standard.array(forKey: key) as? [Data] ?? []
            UserDefaults.standard.set(left + now.dropFirst(list.count), forKey: key)
            sending = false
        }
    }
}

// MARK: - The page shown with no connection

/// Home and Libraries become this with no connection: the films and episodes downloaded, and the songs saved on the phone.
struct OfflineScreen: View {
    @Environment(Nav.self) private var nav
    @Environment(PlayerModel.self) private var pm
    private let store = VideoDownloads.shared
    @State private var songs: [Item] = []
    @State private var lists: [Item] = []

    var body: some View {
        let films = store.all.filter(\.done)
        Page(refresh: { Net.shared.probe(); songs = SongCache.shared.savedItems() }) {
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 10) {
                    Sym("wifi.slash", 22).foregroundStyle(Color.pink)
                    Text("You're offline").font(.q(32)).foregroundStyle(Color.pink)
                }
                Text("Your downloads and the songs saved on this iPhone still play. Everything else comes back when the server can be reached.")
                    .font(.q(14)).foregroundStyle(Color.dimText).fixedSize(horizontal: false, vertical: true)
            }
            .padding(.horizontal, 28).padding(.top, 90)

            head("Downloads", more: films.isEmpty ? nil : { nav.root(.downloads) })
            if films.isEmpty {
                Text("Nothing downloaded. Tap the download button on a film or an episode when you're back online.")
                    .font(.q(14)).foregroundStyle(Color.dimText).padding(.horizontal, 28)
            } else {
                HRow(height: 225 + 46, pad: 28) {
                    ForEach(films) { e in
                        Button { nav.play = PlayRequest(itemId: e.id) } label: {
                            VStack(alignment: .leading, spacing: 6) {
                                ZStack {
                                    Color(hex: 0x18181c)
                                    if let p = e.seriesPoster ?? e.poster { Pic_(VideoDownloads.abs(p), radius: 0) }
                                }
                                .frame(width: 150, height: 225).clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                                Text(e.isEpisode ? (e.seriesName ?? e.title) : e.title).font(.q(14)).foregroundStyle(Color(hex: 0xe6e6e6)).lineLimit(1)
                                Text(e.isEpisode ? "\(e.code) · \(e.title)" : (e.year.map(String.init) ?? "Film")).font(.q(12)).foregroundStyle(Color.dimText).lineLimit(1)
                            }
                            .frame(width: 150, alignment: .leading)
                        }
                        .buttonStyle(PressStyle())
                    }
                }
            }

            if !lists.isEmpty {
                head("Playlists", more: nil)
                HRow(height: 150 + 40, pad: 28) {
                    ForEach(lists) { p in
                        Button { nav.open(.playlist(p.id), title: p.title, img: Pic.square(p, 300)) } label: {
                            VStack(alignment: .leading, spacing: 6) {
                                ZStack {
                                    Color(hex: 0x18181c)
                                    if let u = Pic.square(p, 300) { Pic_(u, radius: 0) }
                                }
                                .frame(width: 150, height: 150).clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                                Text(p.title).font(.q(14)).foregroundStyle(Color(hex: 0xe6e6e6)).lineLimit(1)
                            }
                            .frame(width: 150, alignment: .leading)
                        }
                        .buttonStyle(PressStyle())
                    }
                }
            }

            head("Saved songs", more: nil)
            if songs.isEmpty {
                Text("No songs saved yet. Songs are saved as you play them (Settings › Music).")
                    .font(.q(14)).foregroundStyle(Color.dimText).padding(.horizontal, 28)
            } else {
                HStack(spacing: 10) {
                    Btn(label: "Play", icon: "play", kind: .primary) { pm.play(songs) }
                    Btn(label: "Shuffle", icon: "shuffle", kind: .alt) { pm.shuffle(songs) }
                }
                .padding(.horizontal, 28).padding(.bottom, 10)
                ForEach(Array(songs.enumerated()), id: \.element.id) { i, s in
                    SongRow(it: s, index: i, showArt: true, showIndex: false) { pm.play(songs, at: $0) }
                }
            }
            Color.clear.frame(height: 160)
        }
        .onAppear { songs = SongCache.shared.savedItems(); lists = KeptPlaylists.available() }
    }

    private func head(_ t: String, more: (() -> Void)?) -> some View {
        HStack {
            Text(t).font(.q(20)).foregroundStyle(Color.pink)
            Spacer()
            if let more { Button("See all", action: more).font(.q(14)).foregroundStyle(Color.midText) }
        }
        .padding(.horizontal, 28).padding(.top, 28).padding(.bottom, 10)
    }
}


/// Files kept on the phone between launches: the server's answers (so a page opens with what it showed last time, and still
/// opens with no connection) and pictures (so art shows instantly and offline). Writes happen off the main thread.
enum Disk {
    private static let root = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
    static let answers = make("Answers")
    static let pics = make("Pictures")
    private static let queue = DispatchQueue(label: "disk.cache", qos: .utility)

    private static func make(_ name: String) -> URL {
        let u = root.appendingPathComponent(name, isDirectory: true)
        try? FileManager.default.createDirectory(at: u, withIntermediateDirectories: true)
        return u
    }

    /// how much a folder holds, and emptying it (Settings › Storage)
    static func size(_ dir: URL) -> Int64 {
        let k: Set<URLResourceKey> = [.fileSizeKey]
        guard let e = FileManager.default.enumerator(at: dir, includingPropertiesForKeys: Array(k)) else { return 0 }
        var n: Int64 = 0
        for case let u as URL in e { n += Int64((try? u.resourceValues(forKeys: k))?.fileSize ?? 0) }
        return n
    }
    static func empty(_ dir: URL) {
        for u in (try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil)) ?? [] { try? FileManager.default.removeItem(at: u) }
    }

    /// a file name for an address: the sign-in key is left out, so signing in again keeps what was saved
    static func name(_ url: URL) -> String {
        var s = url.absoluteString
        if var c = URLComponents(url: url, resolvingAgainstBaseURL: false) {
            c.queryItems = c.queryItems?.filter { $0.name.lowercased() != "api_key" }
            if c.queryItems?.isEmpty == true { c.queryItems = nil }
            s = c.string ?? s
        }
        return SHA256.hash(data: Data(s.utf8)).map { String(format: "%02x", $0) }.joined()
    }

    static func read(_ dir: URL, _ url: URL) -> Data? { try? Data(contentsOf: dir.appendingPathComponent(name(url))) }

    static func write(_ dir: URL, _ url: URL, _ data: Data) {
        let f = dir.appendingPathComponent(name(url))
        queue.async { try? data.write(to: f, options: .atomic) }
    }

    /// values the pages keep (Mem), by key
    static func readKey(_ key: String) -> Data? { try? Data(contentsOf: answers.appendingPathComponent("mem-" + key)) }
    static func writeKey(_ key: String, _ data: Data) {
        let f = answers.appendingPathComponent("mem-" + key)
        queue.async { try? data.write(to: f, options: .atomic) }
    }

    /// Keeps the pictures under 600 MB and the answers under 150 MB, dropping the oldest first. Run once per launch.
    static func trim() {
        queue.async {
            for (dir, cap) in [(pics, 600_000_000), (answers, 150_000_000)] {
                let keys: [URLResourceKey] = [.fileSizeKey, .contentModificationDateKey]
                guard let files = try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: keys) else { continue }
                var list = files.compactMap { f -> (URL, Int, Date)? in
                    guard let v = try? f.resourceValues(forKeys: Set(keys)) else { return nil }
                    return (f, v.fileSize ?? 0, v.contentModificationDate ?? .distantPast)
                }
                var total = list.reduce(0) { $0 + $1.1 }
                guard total > cap else { continue }
                list.sort { $0.2 < $1.2 }
                for (f, size, _) in list where total > cap * 3 / 4 {
                    try? FileManager.default.removeItem(at: f); total -= size
                }
            }
        }
    }

    /// a picture shown again counts as new, so trimming keeps the ones in use
    static func touch(_ dir: URL, _ url: URL) {
        let f = dir.appendingPathComponent(name(url))
        queue.async { try? FileManager.default.setAttributes([.modificationDate: Date()], ofItemAtPath: f.path) }
    }
}
