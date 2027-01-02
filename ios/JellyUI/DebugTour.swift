import AVFoundation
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
        case "discover-music": nav.go(.discover("music"))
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
        case "mixcheck": await mixCheck()
        case "songs": if env["JUI_FRAMES"] != nil { FrameMonitor.shared.start() }; await songs(player)
        case "playlist-new": nav.root(.music); PlaylistEditor.shared.open(PlaylistTarget(songs: Array(((try? await Api.songs(["Limit": env["JUI_ACT"] == "many" ? 60 : 2]))?.items) ?? [])))
        case "playlist-edit", "playlist-add":
            for p in await Api.playlists() where !isFavouritesList(p) {
                nav.go(.playlist(p.id)); try? await Task.sleep(for: .seconds(2))
                if r != "playlist-edit" || env["JUI_ACT"] == "sheet" { PlaylistEditor.shared.open(PlaylistTarget(playlist: p, adding: r == "playlist-add")) }
                break
            }
        case "playlist-check": await playlistCheck()
        default: break
        }
    }

    /// Makes a playlist and changes it in many ways, each time comparing what the server then has with what was asked for (pretend server only).
    @MainActor private static func playlistCheck() async {
        func log(_ s: String) { DebugLog.log("list", s) }
        for (now, want) in [("abcdef", "fabcde"), ("abcdef", "fedcba"), ("abcdef", "abcdef"), ("a", "a"), ("", ""), ("abcdef", "bcdefa"), ("abcdef", "acebdf")] {
            var c = now.map(String.init); let m = Playlists.moves(c, want.map(String.init))
            for x in m { c.remove(at: c.firstIndex(of: x.id)!); c.insert(x.id, at: x.to) }
            log("moves \(now)>\(want) \(m.count) \(c.joined() == want ? "ok" : "WRONG \(c.joined())")")
        }
        do {
            let all = try await Api.songs(["Limit": 90, "SortBy": "SortName"]).items
            struct Made: Decodable { var id: String }
            let id = try jellyDecoder.decode(Made.self, from: try await Api.request("/Playlists", method: "POST", body: ["Name": "Check", "Ids": all.prefix(10).map(\.id), "UserId": Api.uid, "MediaType": "Audio", "IsPublic": false])).id
            log("open \(String(describing: await Playlists.isOpen(id))) mine \(await Playlists.canEdit(id))")
            for n in 1...12 {
                let had = try await Playlists.now(id)
                var rows = had.map { PlaylistRow(song: $0, entry: $0.playlistItemId) }
                rows.removeAll { _ in Int.random(in: 0..<4) == 0 }
                let on = Set(rows.map(\.song.id))
                for s in all.shuffled().prefix(n == 5 ? 80 : 4) where !on.contains(s.id) { rows.insert(PlaylistRow(song: s), at: Int.random(in: 0...rows.count)) }
                if n % 2 == 0 { rows.shuffle() } else if rows.count > 3 { rows.move(fromOffsets: [0], toOffset: 3) }
                if n == 12 { rows = [] }
                let want = rows.map(\.song.id)
                try await Playlists.apply(id, rows, had: Set(had.compactMap(\.playlistItemId)))
                let got = try await Playlists.now(id).map(\.id)
                log("change \(n): \(had.count) -> \(want.count) \(got == want ? "ok" : "WRONG, \(got.count)")")
            }
            // its picture: the made cover, then one of the user's own, which the made one doesn't take the place of
            func cover() async -> String { (await PlaylistCover.ask(id)).map { "\($0.look) \($0.isDefault)" } ?? "none" }
            await PlaylistCover.make(id, look: 7); log("cover made: \(await cover())")
            let i = UIGraphicsImageRenderer(size: CGSize(width: 60, height: 60)).image { c in UIColor.orange.setFill(); c.fill(CGRect(x: 0, y: 0, width: 60, height: 60)) }
            try await EditApi.uploadPlaylist(id, jpeg: i.jpegData(compressionQuality: 0.9)!); log("own picture: \(await cover())")
            await PlaylistCover.make(id, look: 3); log("still own: \(await cover())")
            _ = try await Api.request("/Items/\(id)", method: "DELETE"); log("done")
        } catch { log("FAILED \(error)") }
    }

    /// Plays a join made of a clip and a song on this Mac (JUI_CLIP, JUI_FILE, JUI_OFF: how much further into the song the clip is) with
    /// no sound, and writes down what its two parts give the player around the place where they meet (JUI_OUT)
    private final class Lines: @unchecked Sendable {
        private let lock = NSLock(); private var all = [String]()
        func add(_ s: String) { lock.lock(); all.append(s); lock.unlock() }
        var text: String { lock.lock(); defer { lock.unlock() }; return all.joined(separator: "\n") }
    }
    @MainActor private static func mixCheck() async {
        guard let c = env["JUI_CLIP"], let f = env["JUI_FILE"], let off = env["JUI_OFF"].flatMap(Double.init), let out = env["JUI_OUT"] else { return }
        let clip = URL(fileURLWithPath: c), file = URL(fileURLWithPath: f)
        let len = (try? await AVURLAsset(url: clip, options: [AVURLAssetPreferPreciseDurationAndTimingKey: true]).load(.duration).seconds) ?? 0, joinB = len - 0.6
        let own = await Mixes.shift(clip, at: [0.2, 0.5].map { joinB + $0 }, in: file, place: off, log: "check")
        DebugLog.log("check", String(format: "the app's own offset is %.3f ms from the true one", (own ?? 9) * 1000))
        if env["JUI_ONLY"] != nil { return }
        let eq = (env["JUI_EQ"] ?? "").split(separator: " ").compactMap { Double($0) }
        let plan: [String: Any] = ["status": "ready", "key": "check", "clip": "/x", "clipLen": len, "outA": 10.0, "joinB": joinB, "inB": joinB + off, "switchAt": joinB - 0.5, "sizeA": 1, "sizeB": 1]
        guard let d = try? JSONSerialization.data(withJSONObject: plan), let p = try? JSONDecoder().decode(MixPlan.self, from: d), let j = MixJoin(p),
              let m = await Mix(a: "a", b: Item(id: "b", name: "b", type: "Audio"), join: j, clip: clip, file: file, eqB: Eq.good(eq) ?? Eq.flat) else { DebugLog.log("check", "no join"); return }
        let lines = Lines()
        m.listen { @Sendable song, t, r, x in
            guard abs(t - joinB) < 1.2 else { return }
            lines.add("\(song ? "song" : "clip") \(t - joinB) \(r) " + x.map { String($0) }.joined(separator: " "))
        }
        while m.item.status == .unknown { try? await Task.sleep(for: .milliseconds(50)) }
        m.player.isMuted = true
        try? AVAudioSession.sharedInstance().setActive(true)
        _ = await m.player.preroll(atRate: 1)
        m.player.setRate(1, time: .zero, atHostTime: CMTimeAdd(CMClockGetTime(CMClockGetHostTimeClock()), CMTime(seconds: 0.5, preferredTimescale: 600)))
        while m.item.currentTime().seconds < joinB + 1.3 { try? await Task.sleep(for: .milliseconds(100)) }
        try? lines.text.write(toFile: out, atomically: true, encoding: .utf8)
        DebugLog.log("check", "written")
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
                case "tap": player.toggle()
                case "next": player.nextSong()
                case "back": player.previous()
                case "full": player.showFull = true
                case "nofull": player.showFull = false
                case "eq": SongEq.shared.song = player.current
                case "dj": if Together.shared.on { Together.shared.switchMixing() } else { Settings.shared.crossfade.toggle() }
                case "invite": Invite.shared.show()
                case "party": Task { await Invite.shared.start(hours: 4, rotate: 20, approval: "none", playback: "control", empty: true) }
                case "partyq": Task { await Invite.shared.start(hours: 4, rotate: 20, approval: "none", playback: "control") }
                case "lock": Task { // starts at a moment a second ahead, five times, and says how far off it is after
                    ServerClock.shared.start(); try? await Task.sleep(for: .seconds(2))
                    DebugLog.log("lock", String(format: "clock %.3f ms", ServerClock.shared.offset ?? -1))
                    for i in 0..<5 {
                        let t0 = ServerClock.host() + 1000, p0 = 5.0 + Double(i) * 7
                        let ok = await PlayerModel.shared.start(from: t0) { p0 + ($0 - t0) / 1000 }
                        for _ in 0..<3 {
                            try? await Task.sleep(for: .milliseconds(700))
                            let h = ServerClock.host()
                            DebugLog.log("lock", ok ? PlayerModel.shared.exact.map { String(format: "off by %.2f ms", ($0 - (p0 + (h - t0) / 1000)) * 1000) } ?? "still" : "no")
                        }
                    }
                    PlayerModel.shared.nudge(1.03); try? await Task.sleep(for: .seconds(2)); PlayerModel.shared.nudge(1); try? await Task.sleep(for: .milliseconds(300))
                    let t0 = 0.0; _ = t0
                    DebugLog.log("lock", "at \(PlayerModel.shared.exact ?? -1) host \(ServerClock.host())")
                }
                case "join": Together.shared.open = true
                case "code": Together.shared.join(code: Together.code(in: "https://example.com/i#k=abc&c=\(Together.shared.digits > 0 ? "0427" : "8hfvcg")") ?? "")
                case "host": Task { await Invite.shared.start(hours: 4, rotate: 20, approval: "none", playback: "control") }
                case "call": NotificationCenter.default.post(name: AVAudioSession.interruptionNotification, object: nil, userInfo: [AVAudioSessionInterruptionTypeKey: AVAudioSession.InterruptionType.began.rawValue])
                case "callover": NotificationCenter.default.post(name: AVAudioSession.interruptionNotification, object: nil, userInfo: [AVAudioSessionInterruptionTypeKey: AVAudioSession.InterruptionType.ended.rawValue, AVAudioSessionInterruptionOptionKey: AVAudioSession.InterruptionOptions.shouldResume.rawValue])
                case "slip": PlayerModel.shared.slip { _ in (PlayerModel.shared.exact ?? 0) + 0.24 } // (as a phone that landed beside its place)
                case "scan": if let c = Together.scanned("https://example.com/Monarth/Join#s3cret-s3cret-s3cret-s3cret-1234&c=0427") { DebugLog.log("together", "scanned \(c.keys.first ?? "")"); Together.shared.join(with: c) }
                case "link": Together.shared.open = true; Together.shared.find(["secret": "s3cret"])
                case "yes": Together.shared.join()
                case "leave": Together.shared.leave()
                case "watch": Task { // how far this device is from where the server's time says it should be, several times a second
                    while !Task.isCancelled {
                        try? await Task.sleep(for: .milliseconds(400))
                        let t = Together.shared
                        DebugLog.log("watch", t.said)
                    }
                }
                case "strict": Invite.shared.change(["approval": "all"]); Invite.shared.change(["askGuests": false])
                case "noinvite": Invite.shared.open = false
                case "noeq": SongEq.shared.song = nil
                case "flick", "over": for k in 1...(a.1 == "over" ? 14 : 7) { NotificationCenter.default.post(name: .tourQueue, object: 100 + k * 10); try? await Task.sleep(for: .milliseconds(16)) }; NotificationCenter.default.post(name: .tourQueue, object: 3) // (a finger's quick pull)
                case "mini", "nomini": NotificationCenter.default.post(name: .tourQueue, object: a.1 == "mini" ? 1 : 0)
                case "fullq", "down": NotificationCenter.default.post(name: .tourQueue, object: a.1 == "fullq" ? 2 : 3)
                case "drop": player.clearUpcoming()
                case "reset": NotificationCenter.default.post(name: AVAudioSession.mediaServicesWereResetNotification, object: nil)
                case "end": player.saysEnded()
                case "late": Mix.skew = 0.02
                default: if a.1.hasPrefix("seek=") { player.seek(to: Double(a.1.dropFirst(5)) ?? 0) }
                }
            }
            DebugLog.log("at", String(format: "%d %.2f of %.1f %@", player.index, player.now, player.duration, (player.isPlaying ? "" : "still ") + (player.lit ? "" : "DIM ") + player.sounding))
            try? await Task.sleep(for: .milliseconds(250))
        }
    }
}

extension Notification.Name { static let tourQueue = Notification.Name("tourQueue") }
#endif
