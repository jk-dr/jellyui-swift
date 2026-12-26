#if DEBUG
import SwiftUI

/// CI-only: signs in from launch environment and opens one screen, so the Simulator job can screenshot it.
/// `xcrun simctl launch` passes SIMCTL_CHILD_JUI_* as JUI_*. Never compiled into Release.
enum Tour {
    static let env = ProcessInfo.processInfo.environment
    static var route: String? { env["JUI_ROUTE"] }

    @MainActor static func signIn() async {
        guard !Session.shared.isSignedIn,
              let s = env["JUI_SERVER"], let u = env["JUI_USER"], let p = env["JUI_PASS"], !s.isEmpty else { return }
        try? await Api.login(base: Session.normalise(s), name: u, pw: p)
    }

    private static func first(_ kind: String) async -> Item? {
        try? await Api.items(["IncludeItemTypes": kind, "Recursive": true, "SortBy": "Random", "Limit": 1, "HasPrimaryImage": true]).first
    }

    @MainActor static func apply(nav: Nav, player: PlayerModel) async {
        guard let r = route else { return }
        try? await Task.sleep(for: .seconds(1))
        switch r {
        case "home": nav.tab = .home
        case "movies": nav.root(.movies)
        case "shows": nav.root(.shows)
        case "music": nav.root(.music)
        case "live": nav.root(.live)
        case "settings": nav.tab = .settings
        case let x where x.hasPrefix("settings-"): // one of its pages
            nav.tab = .settings
            if let p = SettingsPage(rawValue: String(x.dropFirst(9))) { nav.go(.settingsPage(p)) }
        case "search": nav.tab = .search
        case "movie": if let i = await first("Movie") { nav.go(.movie(i.id)) }
        case "video": if let i = await first("Movie") { nav.play = PlayRequest(itemId: i.id) }
        case "show": if let i = await first("Series") { nav.go(.show(i.id)) }
        case "album": if let i = await first("MusicAlbum") { nav.go(.album(i.id)) }
        case "artist": if let i = await first("MusicArtist") { nav.go(.artist(i.id)) }
        case "playlist": if let i = await first("Playlist") { nav.go(.playlist(i.id)) }
        case "mini", "nowplaying", "lyrics", "queue":
            // a song that has lyrics if the server knows one, else any song
            let song = (try? await Api.items(["IncludeItemTypes": "Audio", "Recursive": true, "SortBy": "Random", "Limit": 1, "HasLyrics": true]).first) ?? nil
            var fallback: Item? = nil
            if song == nil { fallback = await first("Audio") }
            guard let s = song ?? fallback else { return }
            let more = (try? await Api.items(["IncludeItemTypes": "Audio", "Recursive": true, "SortBy": "Random", "Limit": 8])) ?? []
            player.play([s] + more.filter { $0.id != s.id })
            if r != "mini" { try? await Task.sleep(for: .seconds(1)); player.showFull = true }
            if r == "queue" { try? await Task.sleep(for: .seconds(2)); NotificationCenter.default.post(name: .tourQueue, object: nil) }
        case "songs": await songs(player)
        default: break
        }
    }

    /// Plays chosen songs (JUI_SONGS: ids) from a place (JUI_SEEK) and says where it is; JUI_ACT "second:what" does things on the way
    /// (seconds since the start; pause, play, next, back, seek=S, drop: the queue behind the song is cleared). For joins between songs.
    @MainActor private static func songs(_ player: PlayerModel) async {
        let ids = (env["JUI_SONGS"] ?? "").split(separator: ",").map(String.init)
        guard let got = try? await Api.items(["Ids": ids.joined(separator: ","), "Fields": "AlbumArtist,RunTimeTicks"]) else { return }
        player.play(ids.compactMap { i in got.first { $0.id == i } })
        try? await Task.sleep(for: .seconds(2))
        if let t = env["JUI_SEEK"].flatMap(Double.init) { player.seek(to: t) }
        var acts = (env["JUI_ACT"] ?? "").split(separator: ",").compactMap { x -> (Double, String)? in let p = x.split(separator: ":"); return p.count == 2 ? (Double(p[0]) ?? 0, String(p[1])) : nil }
        let t0 = Date()
        while !Task.isCancelled {
            let t = Date().timeIntervalSince(t0)
            if let a = acts.first, t >= a.0 {
                acts.removeFirst()
                DebugLog.log("act", a.1)
                switch a.1 {
                case "pause": player.pause()
                case "play": player.play()
                case "next": player.nextSong()
                case "back": player.previous()
                case "full": player.showFull = true
                case "drop": player.clearUpcoming()
                default: if a.1.hasPrefix("seek=") { player.seek(to: Double(a.1.dropFirst(5)) ?? 0) }
                }
            }
            DebugLog.log("at", String(format: "%d %.2f of %.1f %@", player.index, player.now, player.duration, player.isPlaying ? "" : "still"))
            try? await Task.sleep(for: .milliseconds(250))
        }
    }
}

extension Notification.Name { static let tourQueue = Notification.Name("tourQueue") }
#endif
