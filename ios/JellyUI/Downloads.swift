import Foundation
import SwiftUI
import UIKit

// MARK: - Films and episodes kept on the phone

/// A text subtitle saved with a download (WebVTT, read by the player's own subtitle drawing).
struct DLSub: Codable, Hashable {
    var index: Int
    var language: String?
    var title: String?
    var file: String // relative to the home folder
    var forced = false
    var isDefault = false
}

/// One film or episode on the phone (or on its way).
struct DLItem: Codable, Identifiable, Hashable {
    enum State: String, Codable { case queued, downloading, done, failed }
    var id: String
    var kind: String
    var title: String
    var seriesId: String?
    var seriesName: String?
    var season: Int?
    var episode: Int?
    var overview: String?
    var year: Int?
    var runtime: Double = 0
    /// the video, relative to the home folder (the app's folder moves between installs; the part inside it does not)
    var file: String?
    var state: State = .queued
    var progress: Double = 0
    var bytes: Int64 = 0
    var expected: Int64 = 0
    var added: Double = Date().timeIntervalSince1970
    /// where it was left, watched on the phone (sent to the server when there is a connection)
    var position: Double = 0
    var watched = false
    var needsSync = false
    var subs: [DLSub] = []
    var poster: String?
    var seriesPoster: String?
    var error: String?
    var bitrate: Int = 0
    var transcoded = false

    var isEpisode: Bool { kind == "Episode" }
    var done: Bool { state == .done && file != nil }
    /// "S1 · E3" for an episode
    var code: String { isEpisode ? "S\(season.map(String.init) ?? "?") · E\(episode.map(String.init) ?? "?")" : "" }
}

/// The quality a download is made at (bits per second; 0 keeps the file as it is when the phone can play it).
let DL_QUALITIES: [(value: Int, label: String)] = [
    (0, "Original"), (10_000_000, "High (10 Mbps)"), (6_000_000, "Good (6 Mbps)"), (4_000_000, "Medium (4 Mbps)"), (2_000_000, "Small (2 Mbps)"),
]

@MainActor
@Observable
final class VideoDownloads {
    static let shared = VideoDownloads()

    private(set) var items: [String: DLItem] = [:]

    @ObservationIgnored private var session: URLSession!
    @ObservationIgnored private var lastTick: [String: Date] = [:]
    /// handed over by the system when it woke the app for a background download that ended
    @ObservationIgnored var backgroundDone: (() -> Void)?

    // MARK: files

    static let dir: URL = {
        let d = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("Offline", isDirectory: true)
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        var u = d
        var v = URLResourceValues(); v.isExcludedFromBackup = true // large, and fetched again from the server
        try? u.setResourceValues(v)
        return d
    }()
    private static let home = URL(fileURLWithPath: NSHomeDirectory(), isDirectory: true)
    static func abs(_ rel: String) -> URL { home.appendingPathComponent(rel) }
    static func rel(_ u: URL) -> String {
        let h = home.standardizedFileURL.path, p = u.standardizedFileURL.path
        return p.hasPrefix(h) ? String(p.dropFirst(h.count)).trimmingCharacters(in: CharacterSet(charactersIn: "/")) : p
    }
    private static var listFile: URL { dir.appendingPathComponent("downloads.json") }

    private init() {
        if let d = try? Data(contentsOf: Self.listFile), let l = try? JSONDecoder().decode([DLItem].self, from: d) {
            items = Dictionary(l.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        }
        let c = URLSessionConfiguration.background(withIdentifier: "app.monarth.offline")
        c.sessionSendsLaunchEvents = true
        c.isDiscretionary = false
        c.httpMaximumConnectionsPerHost = 2 // a converted download keeps the server busy: two at a time
        c.timeoutIntervalForRequest = 300 // the server can take a while to start converting
        c.timeoutIntervalForResource = 3 * 86_400
        session = URLSession(configuration: c, delegate: DLDelegate.shared, delegateQueue: .main)
        // downloads still running from before (the app was closed): their tasks carry on; ones with no task are marked stopped
        session.getAllTasks { tasks in
            let ids = Set(tasks.compactMap(\.taskDescription))
            Task { @MainActor in
                let me = VideoDownloads.shared
                for (id, e) in me.items where (e.state == .downloading || e.state == .queued) && !ids.contains(id) {
                    me.items[id]?.state = .failed
                    me.items[id]?.error = "Stopped"
                }
                me.save()
            }
        }
    }

    func save() {
        if let d = try? JSONEncoder().encode(Array(items.values)) { try? d.write(to: Self.listFile, options: .atomic) }
    }

    // MARK: reading

    func entry(_ id: String) -> DLItem? { items[id] }
    /// a finished download whose file is still there
    func ready(_ id: String) -> DLItem? {
        guard let e = items[id], e.done, let f = e.file, FileManager.default.fileExists(atPath: Self.abs(f).path) else { return nil }
        return e
    }
    var all: [DLItem] { items.values.sorted { $0.added > $1.added } }
    var usedBytes: Int64 { items.values.filter(\.done).reduce(0) { $0 + $1.bytes } }
    static var freeBytes: Int64 {
        let v = try? URL(fileURLWithPath: NSHomeDirectory()).resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey])
        return v?.volumeAvailableCapacityForImportantUsage ?? 0
    }

    /// the downloaded episodes either side of `e` in the same show (the player's previous / next with no connection)
    func neighbours(_ e: DLItem) -> (prev: String?, next: String?) {
        guard e.isEpisode, let s = e.seriesId else { return (nil, nil) }
        let eps = items.values.filter { $0.seriesId == s && $0.done }
            .sorted { ($0.season ?? 0, $0.episode ?? 0) < ($1.season ?? 0, $1.episode ?? 0) }
        guard let i = eps.firstIndex(where: { $0.id == e.id }) else { return (nil, nil) }
        return (i > 0 ? eps[i - 1].id : nil, i + 1 < eps.count ? eps[i + 1].id : nil)
    }

    // MARK: starting and removing

    func start(_ id: String) {
        if let e = items[id], e.state != .failed { return }
        if resume(id) { return }
        items[id] = DLItem(id: id, kind: "", title: "", state: .queued, bitrate: Settings.shared.dlBitrate)
        save()
        Task { await begin(id) }
    }

    private static func resumeFile(_ id: String) -> URL { dir.appendingPathComponent("\(id).resume") }

    /// A download that was cut carries on from the part it already has (a file the server sends as it is; a converted one can't).
    private func resume(_ id: String) -> Bool {
        let f = Self.resumeFile(id)
        guard items[id] != nil, let d = try? Data(contentsOf: f) else { return false }
        try? FileManager.default.removeItem(at: f) // used once: if it isn't accepted, the next try starts again
        let t = session.downloadTask(withResumeData: d)
        t.taskDescription = id
        items[id]?.state = .downloading
        items[id]?.error = nil
        save()
        t.resume()
        return true
    }

    func start(_ ids: [String]) { for id in ids { start(id) } }

    private func begin(_ id: String) async {
        // this download's own mark: cancelled (or cancelled and started again) while the server was asked, it goes no further
        let mark = items[id]?.added
        do {
            let it = try await Api.item(id)
            guard var e = items[id], e.added == mark else { return } // removed while it was being looked up
            e.kind = it.type ?? "Movie"
            e.title = it.title
            e.seriesId = it.seriesId; e.seriesName = it.seriesName
            e.season = it.parentIndexNumber; e.episode = it.indexNumber
            e.overview = it.overview; e.year = it.productionYear
            e.runtime = Double(it.runTimeTicks ?? 0) / 1e7
            let ud = it.userData
            e.position = ud?.played == true ? 0 : Double(ud?.playbackPositionTicks ?? 0) / 1e7
            items[id] = e

            let br = e.bitrate
            let d = try await Api.request("/Items/\(id)/PlaybackInfo", query: ["userId": Api.uid, "maxStreamingBitrate": br > 0 ? br : 200_000_000],
                                          method: "POST", body: ["DeviceProfile": Self.profile(br)])
            guard items[id]?.added == mark else { return } // cancelled meanwhile: it used to come back and download anyway
            let pi = (try JSONSerialization.jsonObject(with: d) as? [String: Any]) ?? [:]
            guard let raw = (pi["MediaSources"] as? [[String: Any]])?.first, let ms = MSource(raw) else { throw ApiError(status: 0, message: "No file to download") }
            let session = pi["PlaySessionId"] as? String
            let url: URL?
            if ms.directPlay {
                // the phone plays the file as it is: the file itself, with its length known (the download can resume)
                url = Api.keyed("/Videos/\(id)/stream", ["static": true, "mediaSourceId": ms.id, "deviceId": Session.shared.deviceId, "Tag": ms.etag])
                e.expected = (raw["Size"] as? NSNumber)?.int64Value ?? 0
                e.transcoded = false
            } else {
                // converted by the server to an MP4 the phone plays, at the chosen quality. H.264 only: a copied HEVC picture comes
                // back labelled "hev1", which iPhones do not decode (sound, no picture); an H.264 picture is still copied as it is
                var q: [String: Any?] = ["mediaSourceId": ms.id, "deviceId": Session.shared.deviceId, "playSessionId": session,
                                         "videoCodec": "h264", "audioCodec": "aac", "audioBitRate": 192_000, "maxAudioChannels": 2,
                                         "audioStreamIndex": ms.defaultAudio, "static": false, "enableAutoStreamCopy": true]
                if br > 0 { q["videoBitRate"] = br; q["maxWidth"] = 1920 }
                url = Api.keyed("/Videos/\(id)/stream.mp4", q)
                let rate = br > 0 ? Double(br + 192_000) : ((raw["Bitrate"] as? NSNumber)?.doubleValue ?? 8_000_000)
                e.expected = Int64(rate / 8 * max(e.runtime, 1))
                e.transcoded = true
            }
            guard let url else { throw ApiError(status: 0, message: "Bad address") }
            var req = URLRequest(url: url)
            req.allowsCellularAccess = !Settings.shared.dlWifiOnly
            req.allowsExpensiveNetworkAccess = !Settings.shared.dlWifiOnly
            let t = self.session.downloadTask(with: req)
            t.taskDescription = id
            e.state = .downloading
            e.error = nil
            items[id] = e
            save()
            t.resume()
            // the small parts: artwork and text subtitles (a failure here leaves the film playable)
            await saveArt(it, id)
            await saveSubs(ms, id)
        } catch {
            guard items[id] != nil, items[id]?.added == mark else { return }
            items[id]?.state = .failed
            items[id]?.error = (error as? ApiError)?.message ?? error.localizedDescription
            save()
        }
    }

    private func saveArt(_ it: Item, _ id: String) async {
        let poster = it.type == "Episode" ? Pic.episodeThumb(it, h: 360) : Pic.poster(it, h: 450)
        if let u = poster, let f = await fetch(u, to: Self.dir.appendingPathComponent("\(id).jpg")) { items[id]?.poster = Self.rel(f) }
        if let s = it.seriesId {
            let dest = Self.dir.appendingPathComponent("series-\(s).jpg")
            if FileManager.default.fileExists(atPath: dest.path) { items[id]?.seriesPoster = Self.rel(dest) }
            else if let u = Api.url("/Items/\(s)/Images/Primary", ["maxHeight": 450, "quality": 85]), let f = await fetch(u, to: dest) { items[id]?.seriesPoster = Self.rel(f) }
        }
        save()
    }

    private func saveSubs(_ ms: MSource, _ id: String) async {
        var out: [DLSub] = []
        for s in ms.subs where s.isText == true && out.count < 8 {
            let path = s.deliveryUrl ?? "/Videos/\(id)/\(ms.id)/Subtitles/\(s.index)/0/Stream.vtt"
            guard let u = Api.keyed(path), let f = await fetch(u, to: Self.dir.appendingPathComponent("\(id).\(s.index).vtt")) else { continue }
            out.append(DLSub(index: s.index, language: s.language, title: s.displayTitle, file: Self.rel(f), forced: s.isForced, isDefault: s.isDefault))
        }
        guard items[id] != nil else { return }
        items[id]?.subs = out
        save()
    }

    private func fetch(_ u: URL, to dest: URL) async -> URL? {
        var r = URLRequest(url: u)
        r.setValue(Session.shared.authHeader(), forHTTPHeaderField: "Authorization")
        guard let (d, resp) = try? await URLSession.shared.data(for: r), (resp as? HTTPURLResponse)?.statusCode == 200, !d.isEmpty else { return nil }
        do { try d.write(to: dest, options: .atomic); return dest } catch { return nil }
    }

    /// Stops a download and deletes everything it saved.
    func remove(_ id: String) {
        session.getAllTasks { tasks in tasks.filter { $0.taskDescription == id }.forEach { $0.cancel() } }
        try? FileManager.default.removeItem(at: Self.resumeFile(id))
        guard let e = items[id] else { return }
        var files = [e.file, e.poster].compactMap { $0 } + e.subs.map(\.file)
        // the show's poster goes with its last episode
        if let sp = e.seriesPoster, !items.values.contains(where: { $0.id != id && $0.seriesPoster == sp }) { files.append(sp) }
        for f in files { try? FileManager.default.removeItem(at: Self.abs(f)) }
        items[id] = nil
        save()
    }

    func retry(_ id: String) {
        guard items[id]?.state == .failed else { return }
        start(id)
    }

    // MARK: the session's answers (on the main queue)

    fileprivate func progress(_ id: String, written: Int64, total: Int64) {
        guard var e = items[id] else { return }
        let now = Date()
        if let l = lastTick[id], now.timeIntervalSince(l) < 0.5 { return } // the page redraws twice a second at most
        lastTick[id] = now
        if total > 0 { e.expected = total }
        e.bytes = written
        e.state = .downloading
        e.progress = e.expected > 0 ? min(0.99, Double(written) / Double(e.expected)) : 0
        items[id] = e
    }

    /// The file is in (moved out of the system's temporary place before this returns).
    fileprivate func finished(_ id: String, at tmp: URL, status: Int) {
        guard items[id] != nil else { try? FileManager.default.removeItem(at: tmp); return }
        guard (200..<300).contains(status) else {
            items[id]?.state = .failed
            items[id]?.error = "The server answered \(status)"
            save()
            return
        }
        let dest = Self.dir.appendingPathComponent("\(id).mp4")
        try? FileManager.default.removeItem(at: dest)
        do { try FileManager.default.moveItem(at: tmp, to: dest) } catch {
            items[id]?.state = .failed; items[id]?.error = "Not enough space"; save(); return
        }
        let size = (try? FileManager.default.attributesOfItem(atPath: dest.path)[.size] as? NSNumber)?.int64Value ?? 0
        items[id]?.file = Self.rel(dest)
        items[id]?.bytes = size
        items[id]?.expected = size
        items[id]?.progress = 1
        items[id]?.state = .done
        items[id]?.error = nil
        save()
    }

    fileprivate func ended(_ id: String, error: Error?) {
        guard let e = items[id], e.state != .done else { return }
        guard let error else { return }
        if (error as NSError).code == NSURLErrorCancelled, items[id] == nil { return }
        items[id]?.state = .failed
        let ns = error as NSError
        // the part already here is kept, so trying again carries on from it
        if let d = ns.userInfo[NSURLSessionDownloadTaskResumeData] as? Data { try? d.write(to: Self.resumeFile(id), options: .atomic) }
        items[id]?.error = ns.code == NSURLErrorNotConnectedToInternet || ns.code == NSURLErrorNetworkConnectionLost ? "The connection was lost" : ns.localizedDescription
        save()
    }

    // MARK: the place watched, kept offline and sent later

    /// The player's position for a downloaded title. `final` (the player closed) saves it and sends it when it can.
    func record(_ id: String, position: Double, final: Bool) {
        guard var e = items[id], position.isFinite else { return }
        e.position = max(0, position)
        if e.runtime > 0 && position / e.runtime > 0.92 { e.watched = true; e.position = 0 }
        else if position > 30 { e.watched = false }
        e.needsSync = true
        items[id] = e
        save() // every 10 s: the place survives the app being closed mid-film
        if final { Task { await sync() } }
    }

    /// Sends the places watched without a connection to the server (each once it has gone through).
    func sync() async {
        for e in items.values where e.needsSync {
            let body: [String: Any] = ["PlaybackPositionTicks": Int64(e.position * 1e7), "Played": e.watched]
            do {
                _ = try await Api.request("/UserItems/\(e.id)/UserData", query: ["userId": Api.uid], method: "POST", body: body, quiet: true)
            } catch let x as ApiError where x.status == 404 || x.status == 405 {
                // an older server
                guard (try? await Api.request("/Users/\(Api.uid)/Items/\(e.id)/UserData", method: "POST", body: body, quiet: true)) != nil else { continue }
            } catch { continue }
            items[e.id]?.needsSync = false
        }
        save()
    }

    /// The item as the server has it now, if it answers within two seconds (so a download opened online starts where it was left
    /// on another device; offline it starts at once from the phone's own place).
    static func quickItem(_ id: String) async -> Item? {
        await withTaskGroup(of: Item?.self) { g in
            g.addTask { try? await Api.item(id, live: true) } // (an answer saved earlier has an old place)
            g.addTask { try? await Task.sleep(for: .seconds(2)); return nil }
            let first = await g.next() ?? nil
            g.cancelAll()
            return first
        }
    }

    // MARK: what the phone can play

    static func profile(_ br: Int) -> [String: Any] {
        let cap = br > 0 ? br : 200_000_000
        return [
            "Name": "Monarth iOS offline", "MaxStreamingBitrate": cap, "MaxStaticBitrate": cap,
            "DirectPlayProfiles": [["Container": "mp4,m4v,mov", "Type": "Video", "VideoCodec": "h264,hevc", "AudioCodec": "aac,mp3,ac3,eac3,alac,flac"]],
            "TranscodingProfiles": [],
            "ContainerProfiles": [],
            "CodecProfiles": [
                ["Type": "Video", "Codec": "h264", "Conditions": [
                    ["Condition": "LessThanEqual", "Property": "VideoLevel", "Value": "52", "IsRequired": false],
                    ["Condition": "Equals", "Property": "IsInterlaced", "Value": "false", "IsRequired": false]]],
                // HEVC only as it is when labelled "hvc1" (a "hev1" file plays with no picture on an iPhone)
                ["Type": "Video", "Codec": "hevc", "Conditions": [
                    ["Condition": "EqualsAny", "Property": "VideoCodecTag", "Value": "hvc1", "IsRequired": false]]],
            ],
            "SubtitleProfiles": [["Format": "vtt", "Method": "External"], ["Format": "srt", "Method": "External"]],
        ]
    }
}

/// The background session's delegate: it runs on the main queue and hands each answer to the store.
final class DLDelegate: NSObject, URLSessionDownloadDelegate {
    static let shared = DLDelegate()

    func urlSession(_ s: URLSession, downloadTask t: URLSessionDownloadTask, didWriteData _: Int64, totalBytesWritten w: Int64, totalBytesExpectedToWrite e: Int64) {
        guard let id = t.taskDescription else { return }
        MainActor.assumeIsolated { VideoDownloads.shared.progress(id, written: w, total: e) }
    }

    func urlSession(_ s: URLSession, downloadTask t: URLSessionDownloadTask, didFinishDownloadingTo location: URL) {
        guard let id = t.taskDescription else { return }
        let status = (t.response as? HTTPURLResponse)?.statusCode ?? 0
        MainActor.assumeIsolated { VideoDownloads.shared.finished(id, at: location, status: status) }
    }

    func urlSession(_ s: URLSession, task t: URLSessionTask, didCompleteWithError error: Error?) {
        guard let id = t.taskDescription else { return }
        MainActor.assumeIsolated { VideoDownloads.shared.ended(id, error: error) }
    }

    func urlSessionDidFinishEvents(forBackgroundURLSession s: URLSession) {
        MainActor.assumeIsolated {
            VideoDownloads.shared.backgroundDone?()
            VideoDownloads.shared.backgroundDone = nil
        }
    }
}

// MARK: - Download status in words

/// "Downloading 17% · 62 MB of about 366 MB" (or waiting / failed / saved), for the line under a film's buttons or an episode.
struct DownloadStatus: View {
    let id: String
    private let store = VideoDownloads.shared
    var body: some View {
        if let e = store.entry(id), let t = Self.text(e) {
            Text(t).font(.q(12)).foregroundStyle(e.state == .failed ? Color.danger : Color.pink)
                .lineLimit(1).monospacedDigit()
                .animation(nil, value: e.progress)
        }
    }
    static func text(_ e: DLItem) -> String? {
        let f = { (b: Int64) in ByteCountFormatter.string(fromByteCount: b, countStyle: .file) }
        switch e.state {
        case .queued: return "Preparing download…"
        case .downloading:
            let pct = Int((e.progress * 100).rounded(.down))
            if e.bytes == 0 { return e.transcoded ? "The server is preparing the file…" : "Starting download…" }
            return "Downloading \(pct)% · \(f(e.bytes)) of about \(f(e.expected))"
        case .failed: return "Download failed: " + (e.error ?? "tap to try again")
        case .done: return "Downloaded · \(f(e.bytes))"
        }
    }
}

// MARK: - The download button

/// A round button that downloads a film or episode, shows its progress, and removes it again.
struct DownloadButton: View {
    let id: String
    var size: CGFloat = 44
    private let store = VideoDownloads.shared
    @State private var ask = false

    var body: some View {
        let e = store.entry(id)
        Button {
            switch e?.state {
            case nil: store.start(id)
            case .failed: store.retry(id)
            default: ask = true
            }
        } label: {
            // white, no backing: an arrow; while it downloads, a bar under the arrow fills; a tick once it is on the phone
            VStack(spacing: size * 0.08) {
                switch e?.state {
                case nil:
                    Image(systemName: "arrow.down.to.line").font(.system(size: size * 0.42, weight: .semibold)).foregroundStyle(.white)
                case .failed:
                    Image(systemName: "arrow.clockwise").font(.system(size: size * 0.4, weight: .semibold)).foregroundStyle(Color.danger)
                case .done:
                    Image(systemName: "checkmark.circle").font(.system(size: size * 0.46, weight: .semibold)).foregroundStyle(.white)
                default:
                    Image(systemName: "arrow.down").font(.system(size: size * 0.38, weight: .semibold)).foregroundStyle(.white)
                    Capsule().fill(Color.white.opacity(0.22)).frame(width: size * 0.56, height: 3)
                        .overlay(alignment: .leading) {
                            Capsule().fill(Color.pink).frame(width: size * 0.56 * max(0.04, e?.progress ?? 0), height: 3)
                                .animation(.linear(duration: 0.5), value: e?.progress)
                        }
                }
            }
            .frame(width: size, height: size)
            .contentShape(Rectangle())
        }
        .buttonStyle(PressStyle())
        .accessibilityLabel(label(e))
        .confirmationDialog(e?.state == .done ? "Remove this download?" : "Stop this download?", isPresented: $ask, titleVisibility: .visible) {
            Button(e?.state == .done ? "Remove download" : "Stop download", role: .destructive) { store.remove(id) }
        }
    }

    private func label(_ e: DLItem?) -> String {
        switch e?.state {
        case nil: "Download"
        case .failed: "Download failed, try again"
        case .done: "Downloaded, remove"
        default: "Downloading \(Int((e?.progress ?? 0) * 100)) percent, stop"
        }
    }
}

// MARK: - The Downloads page

struct DownloadsScreen: View {
    @Environment(Nav.self) private var nav
    private let store = VideoDownloads.shared
    private let books = BookStore.shared
    @State private var bookBytes: Int64 = 0

    var body: some View {
        let all = store.all
        let going = all.filter { !$0.done }
        let films = all.filter { $0.done && !$0.isEpisode }.sorted { $0.title.localizedCaseInsensitiveCompare($1.title) == .orderedAscending }
        let eps = all.filter { $0.done && $0.isEpisode }
        let shows = Dictionary(grouping: eps) { $0.seriesId ?? $0.seriesName ?? "" }
            .map { (name: $0.value.first?.seriesName ?? "Show", eps: $0.value.sorted { ($0.season ?? 0, $0.episode ?? 0) < ($1.season ?? 0, $1.episode ?? 0) }) }
            .sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }

        Page(refresh: { await store.sync() }) {
            PageTitle(text: "Downloads")
            Text(summary(all)).font(.q(14)).foregroundStyle(Color.dimText).padding(.horizontal, 28).padding(.top, 8)
                .frame(maxWidth: .infinity, alignment: .leading)
            if all.isEmpty, books.books.isEmpty, books.fetching.isEmpty {
                VStack(spacing: 12) {
                    Image(systemName: "arrow.down.circle").font(.system(size: 34, weight: .light)).foregroundStyle(Color.dimText)
                    Text("Nothing downloaded yet").font(.q(18)).foregroundStyle(Color.midText)
                    Text("Tap the download button on a film, an episode or a book to have it without a connection.")
                        .font(.q(14)).foregroundStyle(Color.dimText).multilineTextAlignment(.center)
                }
                .padding(.horizontal, 40).padding(.top, 60).frame(maxWidth: .infinity)
            }
            if !going.isEmpty {
                head("Downloading")
                ForEach(going) { row($0) }
            }
            if !films.isEmpty {
                head("Movies")
                ForEach(films) { row($0) }
            }
            ForEach(shows, id: \.name) { s in
                head(s.name)
                ForEach(s.eps) { row($0) }
            }
            BookDownloads()
        }
        .task { await store.sync() }
        .task(id: books.books.count) { bookBytes = books.books.isEmpty ? 0 : books.bytes }
    }

    private func summary(_ all: [DLItem]) -> String {
        let n = all.filter(\.done).count
        let f = ByteCountFormatter.string(fromByteCount: store.usedBytes + bookBytes, countStyle: .file)
        let free = ByteCountFormatter.string(fromByteCount: VideoDownloads.freeBytes, countStyle: .file)
        let b = books.books.count
        let what = [n > 0 || b == 0 ? "\(n) \(n == 1 ? "title" : "titles")" : nil, b > 0 ? "\(b) \(b == 1 ? "book" : "books")" : nil].compactMap { $0 }.joined(separator: " · ")
        return "\(what) · \(f) · \(free) free"
    }

    private func head(_ t: String) -> some View {
        Text(t).font(.q(20)).foregroundStyle(Color.pink).shadow(color: .black, radius: 4, y: 1)
            .padding(.horizontal, 28).padding(.top, 28).padding(.bottom, 6).frame(maxWidth: .infinity, alignment: .leading)
    }

    private func row(_ e: DLItem) -> some View {
        HStack(spacing: 12) {
            Button {
                if e.done { nav.play = PlayRequest(itemId: e.id) }
            } label: {
                HStack(spacing: 12) {
                    ZStack {
                        Color(hex: 0x18181c)
                        if let p = e.poster { Pic_(VideoDownloads.abs(p), radius: 0) }
                        if e.done {
                            Icon(name: "play", size: 18, color: .white).frame(width: 30, height: 30).background(Color.black.opacity(0.55), in: Circle())
                        }
                    }
                    .frame(width: e.isEpisode ? 112 : 56, height: e.isEpisode ? 63 : 84)
                    .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                    VStack(alignment: .leading, spacing: 3) {
                        Text(e.isEpisode ? "\(e.episode.map { "\($0). " } ?? "")\(e.title)" : e.title)
                            .font(.q(15)).foregroundStyle(Color(hex: 0xe6e6e6)).lineLimit(2)
                        Text(detail(e)).font(.q(12)).foregroundStyle(e.state == .failed ? Color.danger : Color.dimText).lineLimit(1)
                        if e.state == .downloading || e.state == .queued {
                            ZStack(alignment: .leading) {
                                Capsule().fill(Color.white.opacity(0.18))
                                GeometryReader { g in Capsule().fill(Color.pink).frame(width: g.size.width * e.progress) }
                            }.frame(height: 3).padding(.top, 4)
                        } else if e.done && e.position > 0 && e.runtime > 0 {
                            ZStack(alignment: .leading) {
                                Capsule().fill(Color.white.opacity(0.18))
                                GeometryReader { g in Capsule().fill(Color.white.opacity(0.7)).frame(width: g.size.width * min(1, e.position / e.runtime)) }
                            }.frame(height: 3).padding(.top, 4)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(PressStyle())
            .disabled(!e.done)
            DownloadButton(id: e.id, size: 36)
        }
        .padding(.horizontal, 28).padding(.vertical, 6)
    }

    private func detail(_ e: DLItem) -> String {
        let size = ByteCountFormatter.string(fromByteCount: e.done ? e.bytes : e.expected, countStyle: .file)
        switch e.state {
        case .queued: return e.title.isEmpty ? "Starting…" : "Waiting…"
        case .failed: return "Failed: " + (e.error ?? "tap the button to try again")
        case .downloading:
            let got = ByteCountFormatter.string(fromByteCount: e.bytes, countStyle: .file)
            return "\(e.code.isEmpty ? "" : e.code + " · ")\(got) of about \(size)"
        case .done:
            var bits: [String] = []
            if !e.code.isEmpty { bits.append(e.code) }
            if e.watched { bits.append("Watched") } else if e.position > 0, e.runtime > 0 { bits.append("\(max(1, Int((e.runtime - e.position) / 60))) min left") }
            else if e.runtime > 0 { bits.append("\(Int(e.runtime / 60)) min") }
            bits.append(size)
            return bits.joined(separator: " · ")
        }
    }
}
