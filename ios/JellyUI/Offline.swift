import CryptoKit
import Foundation
import Network
import SwiftUI

// MARK: - Whether the server can be reached

/// Online means the phone has a network AND the server answered the last time it was asked.
/// Read on the main thread (the views and the player both are).
@Observable
final class Net {
    static let shared = Net()

    private(set) var hasNetwork = true
    private(set) var serverDown = false
    var online: Bool { hasNetwork && !serverDown }

    @ObservationIgnored private let monitor = NWPathMonitor()
    @ObservationIgnored private var probing = false

    private init() {
        monitor.pathUpdateHandler = { p in
            let ok = p.status == .satisfied
            DispatchQueue.main.async {
                let s = Net.shared
                let was = s.online
                s.hasNetwork = ok
                // back on a network: ask the server straight away rather than waiting for the next page load
                if ok && s.serverDown { s.probe() }
                if !was && s.online { s.cameBack() }
            }
        }
        monitor.start(queue: DispatchQueue(label: "net.path"))
    }

    /// A request failed for want of a connection (not an answer from the server, which is still online).
    static func requestFailed(_ e: Error) {
        let code = (e as? URLError)?.code
        let down: Set<URLError.Code> = [.notConnectedToInternet, .cannotConnectToHost, .cannotFindHost, .timedOut, .networkConnectionLost,
                                        .dnsLookupFailed, .internationalRoamingOff, .dataNotAllowed, .secureConnectionFailed]
        guard let code, down.contains(code) else { return }
        DispatchQueue.main.async {
            let s = Net.shared
            if !s.serverDown { s.serverDown = true; s.scheduleProbe() }
        }
    }

    static func requestWorked() {
        DispatchQueue.main.async {
            let s = Net.shared
            if s.serverDown { s.serverDown = false; s.cameBack() }
        }
    }

    private func cameBack() {
        Task { await VideoDownloads.shared.sync() }
    }

    /// While the server is down it is asked again every 15 s, so the app notices when it is back.
    private func scheduleProbe() {
        DispatchQueue.main.asyncAfter(deadline: .now() + 15) { [weak self] in
            guard let self, self.serverDown else { return }
            self.probe()
            self.scheduleProbe()
        }
    }

    func probe() {
        guard !probing, Session.shared.isSignedIn else { return }
        probing = true
        Task {
            _ = try? await Api.request("/System/Info/Public", quiet: true)
            await MainActor.run { self.probing = false }
        }
    }

    /// whether a song can play right now: anything when online, only songs saved on the phone when not
    static func playable(_ it: Item) -> Bool { shared.online || SongCache.shared.isSaved(it.id) }
}

// MARK: - The page shown with no connection

/// Home and Libraries become this with no connection: the films and episodes downloaded, and the songs saved on the phone.
struct OfflineScreen: View {
    @Environment(Nav.self) private var nav
    @Environment(PlayerModel.self) private var pm
    private let store = VideoDownloads.shared
    @State private var songs: [Item] = []

    var body: some View {
        let films = store.all.filter(\.done)
        Page(refresh: { Net.shared.probe(); songs = SongCache.shared.savedItems() }) {
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 10) {
                    Image(systemName: "wifi.slash").font(.system(size: 22, weight: .semibold)).foregroundStyle(Color.pink)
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
        .onAppear { songs = SongCache.shared.savedItems() }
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
