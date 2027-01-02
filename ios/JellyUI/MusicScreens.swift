import SwiftUI
import AVFoundation

private let SONG_FIELDS = "AlbumArtist,RunTimeTicks,CanDelete"

extension Api {
    static func songs(_ o: [String: Any?] = [:]) async throws -> ItemsResult {
        var q: [String: Any?] = ["userId": uid, "IncludeItemTypes": "Audio", "Recursive": true, "Fields": SONG_FIELDS]
        for (k, v) in o { q[k] = v }
        return try await get("/Items", q)
    }
    /// what the same songs request answered last time, kept on the phone (nil if never asked)
    static func savedSongs(_ o: [String: Any?]) -> [Item]? {
        var q: [String: Any?] = ["userId": uid, "IncludeItemTypes": "Audio", "Recursive": true, "Fields": SONG_FIELDS]
        for (k, v) in o { q[k] = v }
        return (saved("/Items", q) as ItemsResult?)?.items
    }
    static func randomSongs(_ n: Int) async -> [Item] { ((try? await songs(["Limit": n, "SortBy": "Random"]))?.items) ?? [] }
}

func shuffleList<T>(_ a: [T]) -> [T] { a.shuffled() }

func slug(_ n: String) -> String {
    let s = n.lowercased().replacingOccurrences(of: "[^a-z0-9]+", with: "-", options: .regularExpression)
    return s.trimmingCharacters(in: CharacterSet(charactersIn: "-"))
}

/// "Song (Live)" -> title + a LIVE tag, as the web UI showed it.
func songName(_ name: String) -> (t: String, live: Bool) {
    var live = false
    var t = name
    if let r = t.range(of: "\\s*[(\\[]\\s*live\\b([^)\\]]*)[)\\]]", options: [.regularExpression, .caseInsensitive]) {
        live = true
        let m = String(t[r])
        var rest = m.replacingOccurrences(of: "^\\s*[(\\[]\\s*live\\b", with: "", options: [.regularExpression, .caseInsensitive])
        rest = rest.replacingOccurrences(of: "[)\\]]\\s*$", with: "", options: .regularExpression).trimmingCharacters(in: .whitespaces)
        rest = rest.replacingOccurrences(of: "^(version|recording|performance)\\b\\s*", with: "", options: [.regularExpression, .caseInsensitive])
        t.replaceSubrange(r, with: rest.isEmpty ? "" : " (\(rest))")
    }
    t = t.trimmingCharacters(in: .whitespaces)
    return (t.isEmpty ? name : t, live)
}

func mmss(_ ticks: Int64?) -> String {
    guard let ticks, ticks > 0 else { return "" }
    let s = Int((Double(ticks) / 1e7).rounded())
    return String(format: "%d:%02d", s / 60, s % 60)
}

// MARK: - Menus

@Observable
final class PlaylistCache {
    static let shared = PlaylistCache()
    var list: [Item] = []
    private var at = Date.distantPast
    func load() {
        if Date().timeIntervalSince(at) < 60 { return }
        at = Date()
        Task { @MainActor in list = await Api.playlists() }
    }
    func reset() { at = .distantPast; load() }
    /// the ones songs are put on by hand (Favourites follows the hearts)
    var addable: [Item] { list.filter { !isFavouritesList($0) } }
    /// forget the last account's playlists (on sign out)
    func clear() { list = []; at = .distantPast }
}

struct AddToPlaylistMenu<Content: View>: View {
    let songs: [Item]
    @ViewBuilder var label: () -> Content
    private let pls = PlaylistCache.shared

    var body: some View {
        Menu {
            Button { PlaylistEditor.shared.open(PlaylistTarget(songs: songs)) } label: { Label("New playlist…", sym: "plus") }
            ForEach(pls.addable) { p in
                Button { Task { await add(p.id) } } label: { Label(p.title, sym: "music.note.list") }
            }
        } label: { label() }
        .onAppear { pls.load() }
    }

    private func add(_ pid: String) async {
        await Api.addToPlaylist(pid, songs.map(\.id))
    }
}

/// An album's or playlist's ⋮ menu: Add all to queue, Add all to playlist (a submenu, or a new playlist), and Favourite when `favOn` is given.
struct ListMenu: View {
    let songs: [Item]
    var favOn: Bool?
    var editId: String? // an album, for administrators
    var playlist: Item? // a playlist this account may change
    var onFav: () -> Void
    @Environment(PlayerModel.self) private var pm
    private let pls = PlaylistCache.shared

    var body: some View {
        let ids = songs.map { $0.id }
        Menu {
            if !songs.isEmpty {
            Button { songs.forEach { pm.enqueueLast($0) } } label: { Label("Add all to queue", sym: "text.badge.plus") }
            Menu {
                Button { PlaylistEditor.shared.open(PlaylistTarget(songs: songs)) } label: { Label("New playlist…", sym: "plus") }
                ForEach(pls.addable) { p in
                    Button { Task { await Api.addToPlaylist(p.id, ids) } } label: { Label(p.title, sym: "music.note.list") }
                }
            } label: { Label("Add all to playlist", sym: "music.note.list") }
            }
            if let favOn {
                Button(action: onFav) { Label(favOn ? "Remove from favourites" : "Add to favourites", sym: favOn ? "heart.slash" : "heart") }
            }
            if let editId, Session.shared.isAdmin, Net.shared.online {
                Button { Editor.shared.open(editId) } label: { Label("Edit album", sym: "pencil") }
            }
            if let playlist, Net.shared.online {
                Button { PlaylistEditor.shared.open(PlaylistTarget(playlist: playlist)) } label: { Label("Edit playlist", sym: "pencil") }
                if playlist.canDelete != false {
                    Button(role: .destructive) { Confirm.shared.ask(DeletePlaylist(it: playlist)) } label: { Label("Delete playlist", sym: "trash") }
                }
            }
        } label: {
            Icon(name: "moreV", size: 20, color: .pink).frame(width: 44, height: 44).background(Color.surfaceHi, in: Circle())
        }
        .menuOrder(.fixed)
        .disabled(songs.isEmpty && playlist == nil)
        .onAppear { pls.load() }
    }
}

/// A song's menu: Play next, Add to queue, Add to playlist (a submenu), Favourite, Go to album and artist, Edit, the deletes. In the player without
/// the first two, nor the two places (there the name itself opens them: SongPlaces).
struct SongMenu<Content: View>: View {
    let it: Item
    var player = false
    var takeOff: (() -> Void)? // on the page of a playlist this account may change
    @ViewBuilder var label: () -> Content
    private let pls = PlaylistCache.shared

    var body: some View {
        Menu {
            SongMenuItems(it: it, player: player, takeOff: takeOff)
        } label: { label() }
        .menuOrder(.fixed) // opening upwards, iOS would turn it over and put the deletes at the top
        .onAppear { pls.load() }
    }
}

/// The items of a song's menu, as a view of their own so they read the environment where they are shown
/// (inside the ⋮ menu, and in a row's long-press menu).
struct SongMenuItems: View {
    let it: Item
    var player = false
    var takeOff: (() -> Void)?
    @Environment(PlayerModel.self) private var pm
    @Environment(Nav.self) private var nav
    private let pls = PlaylistCache.shared

    var body: some View {
        if !player { // the full screen's song is the one playing
            Button { pm.enqueueNext(it) } label: { Label("Play next", sym: "text.insert") }
            Button { pm.enqueueLast(it) } label: { Label("Add to queue", sym: "text.badge.plus") }
        }
        Button { Task { await Plugin.startRadio(it) } } label: { Label("Start radio", sym: "dot.radiowaves.left.and.right") }
        Menu {
            Button { PlaylistEditor.shared.open(PlaylistTarget(songs: [it])) } label: { Label("New playlist…", sym: "plus") }
            ForEach(pls.addable) { p in
                Button { Task { await Api.addToPlaylist(p.id, [it.id]) } } label: { Label(p.title, sym: "music.note.list") }
            }
        } label: { Label("Add to playlist", sym: "music.note.list") }
        if let takeOff { Button(action: takeOff) { Label("Remove from this playlist", sym: "minus.circle") } }
        let fav = Favs.isFav(it)
        Button { Favs.toggle(it) } label: { Label(fav ? "Remove from favourites" : "Add to favourites", sym: fav ? "heart.slash" : "heart") }
        if player { Button { SongEq.shared.open(it) } label: { Label("Equaliser", sym: "slider.horizontal.3") } }
        if !player {
            if let a = it.albumId { Button { nav.go(.album(a)) } label: { Label("Go to album", sym: "square.stack") } }
            goToArtist
        }
        if Session.shared.isAdmin, Net.shared.online, !pm.isOnline(it) { // only a song that is in the library
            Button { Editor.shared.open(it.id) } label: { Label("Edit", sym: "pencil") }
        }
        // the deletes come last, the one that can't be undone at the very bottom
        if SongCache.shared.isSaved(it.id) {
            Button(role: .destructive) { SongCache.shared.drop(it.id) } label: { Label("Delete my download", sym: "arrow.down.circle") }
        }
        if it.canDelete == true { // only where the server lets this account delete it (the web's CanDelete)
            Button(role: .destructive) { Confirm.shared.ask(DeleteSong(it: it)) } label: { Label("Delete from storage", sym: "trash") }
        }
    }

    /// The artist's page; a song by several lists them to choose from.
    @ViewBuilder private var goToArtist: some View {
        let who = (it.artistItems ?? []).filter { $0.id != nil }
        if who.count > 1 {
            Menu {
                ForEach(who, id: \.self) { a in Button(a.name ?? "Artist") { open(a) } }
            } label: { Label("Go to artist", sym: "music.mic") }
        } else if let a = who.first {
            Button { open(a) } label: { Label("Go to artist", sym: "music.mic") }
        } else if !it.artistLine.isEmpty, Net.shared.online, !pm.isOnline(it) {
            // a list saved before artists were kept with their ids: asked for now
            Button { findArtist(it, open) } label: { Label("Go to artist", sym: "music.mic") }
        }
    }
    private func open(_ a: ArtistRef) {
        guard let id = a.id else { return }
        pm.showFull = false; nav.go(.artist(id))
    }
}

/// Asks the server who a song is by.
@MainActor private func findArtist(_ it: Item, _ open: @escaping (ArtistRef) -> Void) {
    Task { @MainActor in
        if let a = (try? await Api.item(it.id, live: true))?.artistItems?.first(where: { $0.id != nil }) { open(a) }
        else { Confirm.shared.ask(Notice(title: "Couldn\u{2019}t open the artist", message: "The server has no page for \(it.artistLine).")) }
    }
}

/// Where the name of the playing song leads: its album, and the page of each of its artists.
struct SongPlaces: View {
    let it: Item
    /// closes the little list, before the page opens
    let close: () -> Void
    @Environment(PlayerModel.self) private var pm
    @Environment(Nav.self) private var nav

    private static func artists(_ it: Item) -> [ArtistRef] { (it.artistItems ?? []).filter { $0.id != nil } }
    @MainActor private static func canAsk(_ it: Item) -> Bool { !it.artistLine.isEmpty && Net.shared.online && !PlayerModel.shared.isOnline(it) }
    /// a song that isn't in the library may have neither
    @MainActor static func any(_ it: Item) -> Bool { it.albumId != nil || !artists(it).isEmpty || canAsk(it) }

    var body: some View {
        let who = Self.artists(it)
        VStack(alignment: .leading, spacing: 0) {
            if let a = it.albumId { row("Go to album", "square.stack") { go(.album(a)) } }
            ForEach(who, id: \.self) { a in row(who.count == 1 ? "Go to artist" : "Go to \(a.name ?? "artist")", "music.mic") { open(a) } }
            if who.isEmpty, Self.canAsk(it) { row("Go to artist", "music.mic") { close(); findArtist(it, open) } }
        }
        .padding(.vertical, 8).frame(minWidth: 200, maxWidth: 300)
    }
    private func open(_ a: ArtistRef) { if let id = a.id { go(.artist(id)) } }
    private func go(_ r: Route) { close(); pm.showFull = false; nav.go(r) }
    private func row(_ t: String, _ sym: String, _ act: @escaping () -> Void) -> some View {
        Button(action: act) {
            HStack(spacing: 14) { Sym(sym, 18).frame(width: 24); Text(t).font(.q(16)).lineLimit(1); Spacer(minLength: 0) }
                .foregroundStyle(Color.white).padding(.horizontal, 18).frame(height: 46).contentShape(Rectangle())
        }.buttonStyle(PressStyle())
    }
}

// MARK: - Rows and tiles

struct EqBars: View {
    let playing: Bool
    var body: some View {
        HStack(alignment: .bottom, spacing: 2) {
            ForEach([0.55, 1.0, 0.7], id: \.self) { h in
                RoundedRectangle(cornerRadius: 1).fill(Color.pink).frame(width: 3, height: 14 * (playing ? h : 0.35))
            }
        }.frame(height: 14)
    }
}

/// A mix's picture (the web's .mixstrip): its songs' covers (104, 10 apart, round 10) drifting right to left, round and round,
/// faded at both ends; a cover plays its song. Placeholders drift while the songs load.
struct MixStrip: View {
    let songs: [Item]
    var onPlay: (Int) -> Void
    @State private var start = Date()
    @State private var seen = true
    @Environment(\.scenePhase) private var phase
    @Environment(\.still) private var still

    var body: some View {
        let all = Array(songs.enumerated().prefix(30))
        var row = all
        while !row.isEmpty && row.count < 10 { row += all }
        let n = max(1, row.count)
        let step: CGFloat = 114 // tile and gap
        let half = CGFloat(n) * step
        let period = Double(n) * 5 // the web's: 5 s a cover
        return Color.clear.frame(maxWidth: .infinity).frame(height: 104).overlay(alignment: .leading) {
            // 30 frames a second is smooth at this speed (under a point a frame); stopped off screen and in the background
            TimelineView(.animation(minimumInterval: 1.0 / 30.0, paused: Away.shared.on || still || !seen || phase != .active || ProcessInfo.processInfo.isLowPowerModeEnabled)) { tl in
            let t = tl.date.timeIntervalSince(start).truncatingRemainder(dividingBy: period)
            HStack(spacing: 10) {
                ForEach(0..<(row.isEmpty ? 40 : n * 2), id: \.self) { k in
                    if row.isEmpty {
                        RoundedRectangle(cornerRadius: 10, style: .continuous).fill(Color(hex: 0x18181c)).frame(width: 104, height: 104)
                    } else {
                        let e = row[k % n]
                        Pic_(Pic.thumb(e.element, 312), radius: 10).frame(width: 104, height: 104)
                            .contentShape(Rectangle()).onTapGesture { onPlay(e.offset) }
                    }
                }
            }
            .fixedSize()
            .offset(x: -CGFloat(t / period) * half)
        } }
        .frame(height: 104)
        .onScrollVisibilityChange(threshold: 0.05) { seen = $0 }
        .clipped()
        .mask(LinearGradient(stops: [.init(color: .clear, location: 0), .init(color: .black, location: 0.07), .init(color: .black, location: 0.93), .init(color: .clear, location: 1)], startPoint: .leading, endPoint: .trailing))
        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
    }
}

/// Deleting a song's file from the server (asked first: it cannot be undone).
extension Notification.Name {
    /// a song was deleted from the server's storage: `object` is its id
    static let songDeleted = Notification.Name("songDeleted")
}

struct DeleteSong: ConfirmRequest {
    let it: Item
    var title: String { "Delete \u{201C}\(it.title)\u{201D}?" }
    var message: String { "This deletes the song's file from the server's storage for everyone. It can't be undone." }
    var button: String { "Delete" }
    func run() async {
        do {
            _ = try await Api.request("/Items/\(it.id)", method: "DELETE")
            // the player and the screen are changed on the main thread (this runs after the request, off it: that crashed)
            let id = it.id
            await MainActor.run {
                SongCache.shared.drop(id)
                PlayerModel.shared.removeEverywhere(id)
                Mem.clear() // pages kept in memory would show it again
                NotificationCenter.default.post(name: .songDeleted, object: id) // the lists on screen drop it now
            }
        } catch {
            let msg = (error as? ApiError)?.message ?? error.localizedDescription
            await MainActor.run { Confirm.shared.ask(Notice(title: "Couldn’t delete it", message: msg)) }
        }
    }
}

/// The playlist the app keeps for favourite songs (named Favourites on the server)
func isFavouritesList(_ it: Item) -> Bool { it.type == "Playlist" && it.title.caseInsensitiveCompare("Favourites") == .orderedSame }

/// A song row, as the web draws it on a phone (.trk): cover, title over "artist • length", a heart when it is a favourite, and a ⋮ button.
struct SongRow: View {
    let it: Item
    let index: Int
    var showArt = true
    var showIndex = true
    var rowBg: Color? = nil // the Favourites page's red rows
    var takeOff: (() -> Void)?
    var onPlay: (Int) -> Void
    @Environment(PlayerModel.self) private var pm

    var body: some View {
        let now = pm.current?.id == it.id
        let playing = now && pm.isPlaying
        let fav = Favs.isFav(it)
        let n = songName(it.title)
        let who = it.artistLine
        let len = mmss(it.runTimeTicks)
        let can = Net.playable(it)
        HStack(spacing: 6) {
            Button { if can { onPlay(index) } } label: {
                HStack(spacing: 12) {
                    if showIndex {
                        Group {
                            if now { EqBars(playing: playing) } else { Text(String(it.indexNumber ?? index + 1)).font(.q(15)).foregroundStyle(Color.dimText).monospacedDigit() }
                        }.frame(width: 24, height: 20, alignment: .trailing)
                    }
                    if showArt { Pic_(Pic.thumb(it, 120), radius: 6).frame(width: 40, height: 40).savedEdge(it.id, radius: 6) }
                    VStack(alignment: .leading, spacing: 0) {
                        Text(n.t + (n.live ? " (Live)" : "")).font(.q(15)).foregroundStyle(now ? Color.pink : Color(hex: 0xd4d4d4)).lineLimit(1)
                        Text(who + (len.isEmpty ? "" : " • \(len)")).font(.q(12)).foregroundStyle(Color.dimText).lineLimit(1)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    if fav { Icon(name: "heart", size: 16, color: .pink) }
                }
                .padding(.vertical, 8).padding(.leading, 12) // the same size playing or not (it shifted by 2 pt)
                .contentShape(Rectangle())
            }
            .buttonStyle(PressStyle())
            .opacity(can ? 1 : 0.35) // offline and not saved on the phone: it can't play, and the queue skips it
            .heldMenu { SongMenuItems(it: it, takeOff: takeOff) }
            SongMenu(it: it, takeOff: takeOff) {
                Icon(name: "moreV", size: 20, color: Color(hex: 0xcfcfcf)).frame(width: 38, height: 38).contentShape(Rectangle())
            }
        }
        .padding(.trailing, 4)
        // the web's row box takes in the three dots too (full width, 12 round)
        .background(now ? Color(hex: 0x1d1618) : (rowBg ?? Color(hex: 0x121214)), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(now ? Color.pink.opacity(0.35) : .clear, lineWidth: 1.2))
        .padding(.horizontal, 16).padding(.bottom, 6)
    }
}

/// An album / playlist / artist tile (the web's .mc): a square cover with its name and line under it.
/// The last tile of the playlists: makes a new one.
struct CreateTile: View {
    var size: CGFloat = 150
    var body: some View {
        Button { PlaylistEditor.shared.open(PlaylistTarget()) } label: {
            VStack(alignment: .leading, spacing: 0) {
                Sym("plus", size * 0.3).foregroundStyle(Color.pink).frame(width: size, height: size)
                    .background(Color(hex: 0x18181b), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(Color.white.opacity(0.1), lineWidth: 1))
                Text("Create playlist").font(.q(13)).foregroundStyle(Color(hex: 0xe6e6e6)).lineLimit(1).padding(.top, 10).padding(.horizontal, 2)
            }
            .frame(width: size, alignment: .leading)
        }
        .buttonStyle(PressStyle())
    }
}

struct MusicTile: View {
    @Environment(\.zoomRow) private var zoomRow
    let it: Item
    var size: CGFloat = 150
    @Environment(Nav.self) private var nav

    private var subtitle: String {
        switch it.type {
        case "Audio": return it.artistLine
        case "MusicAlbum": return it.albumArtist ?? "Album"
        case "MusicArtist": return "Artist"
        default:
            return "" // a playlist: its name is enough
        }
    }

    var body: some View {
        if it.type == "Playlist" { tile.heldMenu { PlaylistMenuItems(it: it) }.onAppear { PlaylistRights.shared.ask(it) } } else { tile }
    }

    private var tile: some View {
        let artist = it.type == "MusicArtist"
        let sub = subtitle
        let fav = it.id == "favourites" || isFavouritesList(it)
        return Button { nav.open(it.route, title: it.title, img: Pic.poster(it, h: 320), row: zoomRow) } label: {
            VStack(alignment: artist ? .center : .leading, spacing: 0) {
                ZStack {
                    Color(hex: 0x181818)
                    if !fav, let u = Pic.poster(it, h: 320) { Pic_(u, radius: 0) }
                    else if fav {
                        Color(hex: 0x5c2231)
                        Icon(name: "heart", size: size * 0.42, color: Color(hex: 0xff8597))
                    } else { Icon(name: "music", size: size * 0.34, color: Color(hex: 0x2c2c30)) }
                }
                .frame(width: size, height: size)
                .clipShape(RoundedRectangle(cornerRadius: artist ? size / 2 : 12, style: .continuous))
                .zoomSource(it.route)
                // the name and line sit under the cover (the web's .mc:not(.mix) on a phone)
                VStack(alignment: artist ? .center : .leading, spacing: 2) {
                    Text(it.title).font(.q(13)).foregroundStyle(Color(hex: 0xe6e6e6)).lineLimit(1)
                    if !sub.isEmpty { Text(sub).font(.q(11)).foregroundStyle(Color(hex: 0x9a9aa0)).lineLimit(1) }
                }
                .padding(.top, 10).padding(.horizontal, 2)
                .frame(width: size, alignment: artist ? .center : .leading)
            }
        }
        .buttonStyle(PressStyle())
        .offline(fav ? false : Local.has(it))
    }

    /// the height of a tile: the cover and the two lines under it
    static func height(_ size: CGFloat = 150) -> CGFloat { size + 10 + 34 }
}

/// A genre mix (the web's .mc.mix): a 2 x 2 collage of the covers of its songs, tinted by a colour taken from its name.
struct MixTile: View {
    @Environment(\.zoomRow) private var zoomRow
    let name: String
    var count: Int?
    let covers: [URL]
    var size: CGFloat = 150
    @Environment(Nav.self) private var nav

    var body: some View {
        // each picture once (songs of one album share a cover); laid out by how many there are, as the web's .mxg n1-n4
        var seen = Set<URL>()
        let pics = Array(covers.filter { seen.insert($0).inserted }.prefix(4))
        let cap = name.prefix(1).uppercased() + name.dropFirst()
        let h = genreHue(name)
        let half = size / 2
        return Button { nav.open(.playlist("mix-" + slug(name)), title: cap, img: pics.first, row: zoomRow) } label: {
            ZStack(alignment: .bottomLeading) {
                Color(hex: 0x181818)
                switch pics.count {
                case 0: Icon(name: "music", size: size * 0.4, color: Color(hex: 0x2c2c30)).frame(maxWidth: .infinity, maxHeight: .infinity)
                case 1: Pic_(pics[0], radius: 0)
                case 2: HStack(spacing: 0) { Pic_(pics[0], radius: 0).frame(width: half); Pic_(pics[1], radius: 0).frame(width: half) }
                case 3:
                    HStack(spacing: 0) {
                        Pic_(pics[0], radius: 0).frame(width: half, height: size)
                        VStack(spacing: 0) { Pic_(pics[1], radius: 0).frame(width: half, height: half); Pic_(pics[2], radius: 0).frame(width: half, height: half) }
                    }
                default:
                    VStack(spacing: 0) {
                        HStack(spacing: 0) { Pic_(pics[0], radius: 0).frame(width: half, height: half); Pic_(pics[1], radius: 0).frame(width: half, height: half) }
                        HStack(spacing: 0) { Pic_(pics[2], radius: 0).frame(width: half, height: half); Pic_(pics[3], radius: 0).frame(width: half, height: half) }
                    }
                }
                // the web's .mxt: clear down to 30 %, then the genre's own colour (hsl h, 55 %, 22 %) at .92 at the bottom
                LinearGradient(stops: [.init(color: .clear, location: 0.3), .init(color: Color(h: h, s: 55, l: 22).opacity(0.92), location: 1)], startPoint: .top, endPoint: .bottom)
                VStack(alignment: .leading, spacing: 0) {
                    Text("\(cap) mix").font(.q(13)).foregroundStyle(Color(hex: 0xf2f2f2)).lineLimit(1)
                    Text("\(count ?? 0) songs").font(.q(11)).foregroundStyle(Color.white.opacity(0.7)).lineLimit(1)
                }
                .cardTextShadow()
                .padding(.horizontal, 8).padding(.bottom, 5)
            }
            .frame(width: size, height: size)
            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            .zoomSource(.playlist("mix-" + slug(name)))
        }
        .buttonStyle(PressStyle())
        .heldMenu { PlaylistMenuItems(it: Item(id: "mix-" + slug(name), name: name, type: "Playlist")) }
        .offline(false)
    }
}

extension View {
    /// the web's card text shadow: 0 1 2 black .95, 0 0 6 black .9, 0 2 14 black .85
    func cardTextShadow() -> some View {
        shadow(color: .black.opacity(0.95), radius: 1, y: 1)
            .shadow(color: .black.opacity(0.9), radius: 3)
            .shadow(color: .black.opacity(0.85), radius: 7, y: 2)
    }
}

/// One song of a Quick Play column (the web's .tk on a phone): a 56 pt cover, title over artist, and a ⋮ button at its right.
struct QuickRow: View {
    let it: Item
    let index: Int
    let width: CGFloat
    /// the line under the title; the artists when there is none
    var line: String?
    var onPlay: (Int) -> Void

    var body: some View {
        let n = songName(it.title)
        HStack(spacing: 0) {
            Button { onPlay(index) } label: {
                HStack(spacing: 14) {
                    Group {
                        if let u = Pic.poster(it, h: 200) { Pic_(u, radius: 0) }
                        else { Color.surfaceHi.overlay(Icon(name: "music", size: 26, color: Color(hex: 0x2c2c30))) }
                    }
                    .frame(width: 56, height: 56)
                    .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                    .savedEdge(it.id, radius: 8)
                    VStack(alignment: .leading, spacing: 4) {
                        Text(n.t).font(.q(16)).foregroundStyle(Color(hex: 0xd4d4d4)).lineLimit(1)
                        Text(line ?? it.artistLine).font(.q(14)).foregroundStyle(Color.dimText).lineLimit(1)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(.vertical, 6)
                .contentShape(Rectangle())
            }
            .buttonStyle(PressStyle())
            .heldMenu { SongMenuItems(it: it) }
            SongMenu(it: it) {
                Icon(name: "moreV", size: 22, color: Color(hex: 0xbdbdc2)).frame(width: 40, height: 40).contentShape(Rectangle())
            }
        }
        .frame(width: width)
    }
}

/// Songs in columns of four, side by side and paged by swiping (the web's Quick Play and Recently downloaded on a phone).
struct RowColumns: View {
    let songs: [Item]
    let colW: CGFloat
    /// the line under a song's title, when it isn't its artists
    var line: ((Item) -> String)?
    /// asks for the songs after these, when there are any: placeholders at the end call it as they come into view
    var loadMore: (() -> Void)?
    var onPlay: (Int) -> Void
    @State private var pos = ScrollPosition(edge: .leading)
    @Environment(\.rowsReset) private var reset

    var body: some View {
        let cols = (songs.count + 4) / 5
        ScrollView(.horizontal, showsIndicators: false) {
            LazyHStack(alignment: .top, spacing: 12) {
                ForEach(0..<cols, id: \.self) { c in
                    VStack(spacing: 8) {
                        ForEach(c * 5..<min(c * 5 + 5, songs.count), id: \.self) { i in
                            QuickRow(it: songs[i], index: i, width: colW, line: line?(songs[i]), onPlay: onPlay)
                        }
                        // the last column part-filled while more are coming: its empty places are placeholders too
                        if let loadMore, c == cols - 1, songs.count % 5 != 0 {
                            ForEach(0..<(5 - songs.count % 5), id: \.self) { _ in waiting }.onAppear(perform: loadMore)
                        }
                    }
                    .frame(width: colW, alignment: .top)
                }
                if let loadMore {
                    VStack(spacing: 8) { ForEach(0..<5, id: \.self) { _ in waiting } }
                        .frame(width: colW, alignment: .top)
                        .onAppear(perform: loadMore)
                        .id("after \(songs.count)") // new after each piece, so that it asks again if it is still in view
                }
            }
            .scrollTargetLayout()
        }
        .contentMargins(.horizontal, 28, for: .scrollContent)
        .scrollTargetBehavior(.viewAligned)
        // a refresh of the page brings the row back to its first column
        .scrollPosition($pos)
        .onChange(of: reset) { _, _ in withAnimation(.easeOut(duration: 0.35)) { pos.scrollTo(edge: .leading) } }
    }

    private var waiting: some View {
        HStack(spacing: 14) {
            Skeleton(width: 56, height: 56, radius: 8)
            VStack(alignment: .leading, spacing: 8) { Skeleton(width: 150, height: 13, radius: 4); Skeleton(width: 100, height: 11, radius: 4) }
            Spacer()
        }
        .padding(.vertical, 6)
    }
}

/// Wraps its children onto as many lines as they need. WordFlowGrid is a Layout, so it is used through an AnyLayout.
struct FlowWrap<Content: View>: View {
    var spacing: CGFloat = 12
    @ViewBuilder var content: () -> Content
    var body: some View {
        let layout = AnyLayout(WordFlowGrid(spacing: spacing))
        layout { content() }
    }
}

/// Wraps its tiles onto as many lines as they need (the web's .mrow.alb).
struct TileWrap<Content: View>: View {
    var gap: CGFloat = 12
    @ViewBuilder var content: () -> Content
    var body: some View {
        FlowWrap(spacing: gap) { content() }.padding(.vertical, 6).padding(.horizontal, 28).padding(.top, 6)
    }
}

// MARK: - Music page

struct MusicScreen: View {
    @Environment(PlayerModel.self) private var pm
    @State private var resetRows = 0
    @State private var playlists: [Item] = Mem.stale("m.pl") ?? []
    @State private var favCount: Int? = Mem.stale("m.favn")
    @State private var favAlbums: [Item] = Mem.stale("m.fa") ?? []
    @State private var recent: [Item] = Mem.stale("m.recent") ?? []
    @State private var mixes: Plugin.MixesData? = Mem.stale("m.mixes") ?? Plugin.savedMixes()
    @State private var quick: [Item] = []
    @State private var downloads: [Item] = []
    @State private var enjoy: [Item] = []
    @State private var toast = ""
    @State private var loadedOnce = false
    @State private var topFailed = false

    var body: some View {
        let width = UIScreen.main.bounds.width
        var fav = Item(id: "favourites", name: "Favourites", type: "Playlist")
        let _ = (fav.childCount = favCount) // "83 songs", as the web's tile says
        let pls = [fav] + playlists.filter { $0.id != "favourites" }
        let mixById = Dictionary((mixes?.items ?? []).map { ($0.id.replacingOccurrences(of: "-", with: "").lowercased(), $0) }, uniquingKeysWith: { _, b in b })

        Page(refresh: { await refresh() }) {
            PageTitle(text: "Music")
            // the web's #mshuf: one dark red chip per thing to shuffle, in a row that scrolls sideways
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    shufChip("Shuffle all", icon: .custom("shuffle")) { await shuffleAll() }
                    shufChip("Shuffle favourites", icon: .custom("heart")) { await shuffleSongs() }
                    shufChip("Shuffle downloads", icon: .system("arrow.down")) { await shuffleDownloads() }
                }
                .padding(.horizontal, 20).padding(.vertical, 3) // starts in line with the MONARTH badge above
            }
            .padding(.top, 11)
            if !toast.isEmpty { Text(toast).font(.q(13)).foregroundStyle(Color.dimText).padding(.horizontal, 28).padding(.top, 8) }

            H2("Playlists").padding(.top, -14)
            if playlists.isEmpty && (!loadedOnce || topFailed) {
                LoadGate(failed: topFailed, retry: { await loadTop() }) {
                    HRowSkeleton(height: 150, width: 150, pad: 28).frame(height: MusicTile.height() + 6, alignment: .top).padding(.top, 19)
                }
            }
            // the same room under the title as the song lists, whose first row has its own inner padding (the row's 6 + 19)
            else { HRow(height: MusicTile.height(), pad: 28) { ForEach(pls) { MusicTile(it: $0) }; if Net.shared.online { CreateTile() } }.padding(.top, 19) }

            if !favAlbums.isEmpty {
                H2("Favourite Albums").padding(.top, -6)
                HRow(height: MusicTile.height(), pad: 28) { ForEach(favAlbums) { MusicTile(it: $0) } }.padding(.top, 19)
            }

            H2("Quick Play").padding(.top, -6)
            if quick.isEmpty {
                if loadedOnce && !topFailed { Note("No songs yet.") } else if !topFailed { SongColumnSkeleton().padding(.top, 20) }
            } else {
                RowColumns(songs: quick, colW: width - 56) { idx in
                    Scores.shared.markDirect(quick[idx].id)
                    pm.play(Self.shuffledFrom(quick, idx), at: 0, more: QueueMore(.random(50)))
                }
                .padding(.top, 20)
            }

            H2("Recent Albums").padding(.top, -6)
            if recent.isEmpty {
                if loadedOnce && !topFailed { Note("Nothing here yet.") } else if !topFailed { HRowSkeleton(height: 150, width: 150, pad: 28).frame(height: MusicTile.height() + 6, alignment: .top).padding(.top, 19) }
            } else {
                HRow(height: MusicTile.height(), pad: 28) { ForEach(recent) { MusicTile(it: $0) } }.padding(.top, 19)
            }

            // the web's "You'll Enjoy": the songs played most lately (the server's short-term score), between Recent Albums and Mixes
            if !enjoy.isEmpty {
                H2("You’ll Enjoy").padding(.top, -6)
                RowColumns(songs: enjoy, colW: width - 56) { idx in
                    Scores.shared.markDirect(enjoy[idx].id)
                    pm.play(Self.shuffledFrom(enjoy, idx), at: 0, more: .enjoy(after: enjoy))
                }
                .padding(.top, 20)
            }

            if let ms = mixes?.mixes, !ms.isEmpty {
                H2("Mixes").padding(.top, -6)
                HRow(height: 150, pad: 28) {
                    ForEach(ms, id: \.name) { m in
                        MixTile(name: m.name, count: m.count, covers: (m.covers ?? []).compactMap { cid in
                            mixById[cid.replacingOccurrences(of: "-", with: "").lowercased()].flatMap { Pic.poster($0, h: 200) }
                        })
                    }
                }.padding(.top, 19)
            }

            H2("Recently downloaded").padding(.top, -6)
            if downloads.isEmpty {
                if loadedOnce { Note("Nothing downloaded yet.") } else { SongColumnSkeleton().padding(.top, 20) }
            } else {
                RowColumns(songs: downloads, colW: width - 56) { idx in
                    Scores.shared.markDirect(downloads[idx].id)
                    pm.play(downloads, at: idx, more: QueueMore(.downloads(downloads.count)))
                }
                .padding(.top, 20)
            }
        }
        .environment(\.rowsReset, resetRows)
        .task { await loadTop() }
        .onChange(of: Net.shared.online) { _, _ in Task { await loadTop() } }
        .onReceive(NotificationCenter.default.publisher(for: .playlistChanged)) { _ in Task { await freshPlaylists() } }
        .onReceive(NotificationCenter.default.publisher(for: .songDeleted)) { n in
            guard let id = n.object as? String else { return }
            withAnimation(.easeOut(duration: 0.2)) {
                quick.removeAll { $0.id == id }
                downloads.removeAll { $0.id == id }
                enjoy.removeAll { $0.id == id }
            }
            Task { await loadTop() } // and the rows asked again (an album left empty goes from Recent Albums)
        }
        .onEdited { it in
            quick.replaceEdited(it); downloads.replaceEdited(it); enjoy.replaceEdited(it)
            if it.type == "MusicAlbum" { Task { await loadTop() } }
        }
    }

    // MARK: data

    /// The songs with the highest short-term score, in the server's order (at most 25)
    /// a new queue: the tapped song first, then the rest of its row shuffled
    private static func shuffledFrom(_ songs: [Item], _ i: Int) -> [Item] {
        guard songs.indices.contains(i) else { return songs.shuffled() }
        var rest = songs; let first = rest.remove(at: i)
        return [first] + rest.shuffled()
    }

    private static func enjoyed() async -> [Item] {
        struct Scores: Decodable { struct E: Decodable { var id: String }; var items: [E]? }
        guard let r: Scores = try? await Api.get("/JellyUI/ShortScores", ["limit": 300], quiet: true) else { return [] }
        // the whole ranking is kept for offline, where it orders the saved songs
        UserDefaults.standard.set((r.items ?? []).map { JellyUI.Scores.norm($0.id) }, forKey: "shortScoreIds")
        let ids = Array((r.items ?? []).map(\.id).prefix(40))
        guard !ids.isEmpty, let got = try? await Api.items(["Ids": ids.joined(separator: ","), "Fields": "AlbumArtist,RunTimeTicks", "EnableUserData": true]) else { return [] }
        let norm = { (s: String) in s.replacingOccurrences(of: "-", with: "").lowercased() }
        var by: [String: Item] = [:]
        for t in got { by[norm(t.id)] = t }
        return Array(ids.compactMap { by[norm($0)] }.prefix(25))
    }

    private func loadTop() async {
        // no connection: the rows come from the songs saved on the phone (the server ranks them when it can be reached)
        if !Net.shared.online {
            let saved = SongCache.shared.savedItems()
            quick = Array(saved.shuffled().prefix(24))
            enjoy = Local.enjoyed()
            downloads = Array(saved.prefix(25))
            loadedOnce = true
            return
        }
        async let p = try? Api.items(["IncludeItemTypes": "Playlist", "Recursive": true, "SortBy": "SortName", "Limit": 30, "Fields": "ChildCount"])
        async let fa = try? Api.items(["IncludeItemTypes": "MusicAlbum", "Recursive": true, "Filters": "IsFavorite", "SortBy": "SortName", "Limit": 60])
        async let r = Api.recentAlbums()
        async let m = Plugin.mixes()
        async let qk = Api.randomSongs(24)
        async let en = Self.enjoyed()
        async let fc: ItemsResult? = try? Api.get("/Items", ["userId": Api.uid, "IncludeItemTypes": "Audio", "Recursive": true, "Filters": "IsFavorite", "Limit": 0])
        async let dl = try? Api.songs(["SortBy": "DateCreated", "SortOrder": "Descending", "Limit": 25])
        let gotP = await p
        if let p = gotP { playlists = p; Mem.set("m.pl", p) }
        // the playlists request failing means no connection or a server error (the others hide their failures)
        topFailed = gotP == nil
        if let fa = await fa { favAlbums = fa; Mem.set("m.fa", fa) }
        recent = await r; Mem.set("m.recent", recent)
        mixes = await m; if let mixes { Mem.set("m.mixes", mixes) }
        quick = await qk
        if let dl = await dl { downloads = dl.items }
        enjoy = await en
        if let n = await fc?.totalRecordCount { favCount = n; Mem.set("m.favn", n) }
        loadedOnce = true
    }

    private func freshPlaylists() async {
        guard let p = try? await Api.items(["IncludeItemTypes": "Playlist", "Recursive": true, "SortBy": "SortName", "Limit": 30, "Fields": "ChildCount"], live: true) else { return }
        withAnimation(.easeOut(duration: 0.2)) { playlists = p }; Mem.set("m.pl", p)
    }

    private func refresh() async {
        resetRows += 1 // every row back to its first column
        await loadTop()
    }

    enum ChipIcon { case custom(String), system(String) }

    private func shufChip(_ title: String, icon: ChipIcon, _ act: @escaping () async -> Void) -> some View {
        let red = Color(hex: 0xff5c6a) // a brighter, more saturated red for the words and icon
        return Button { Task { await act() } } label: {
            HStack(spacing: 8) {
                switch icon {
                case .custom(let n): Icon(name: n, size: 18, color: red)
                case .system(let n): Sym(n, 15).foregroundStyle(red).frame(width: 18, height: 18)
                }
                Text(title).font(.q(14)).foregroundStyle(red).lineLimit(1)
            }
            .padding(.horizontal, 16).frame(height: 40)
            .background(Color(hex: 0x1f1113), in: RoundedRectangle(cornerRadius: 7, style: .continuous)) // darker behind them
        }
        .buttonStyle(PressStyle())
    }

    private func say(_ t: String) {
        toast = t
        Task { try? await Task.sleep(nanoseconds: 2_500_000_000); if toast == t { toast = "" } }
    }

    private func shuffleAll() async {
        // five to start on, the rest behind them while the first plays
        let r = await Api.randomSongs(5)
        if r.isEmpty { return say("No songs found") }
        pm.shuffleQuick(first: r, rest: { await Api.randomSongs(300) }, more: QueueMore(.random(100)))
    }
    private func shuffleSongs() async {
        guard let r = try? await Api.songs(["Limit": 5, "Filters": "IsFavorite", "SortBy": "Random"]), !r.items.isEmpty else { return say("No favourite songs yet") }
        pm.shuffleQuick(first: r.items, rest: { ((try? await Api.songs(["Limit": 3000, "Filters": "IsFavorite"]))?.items) ?? [] })
    }
    private func shuffleAlbums() async {
        guard let r = try? await Api.items(["IncludeItemTypes": "MusicAlbum", "Recursive": true, "Filters": "IsFavorite", "Limit": 200]), !r.isEmpty else { return say("No favourite albums yet") }
        let albums = r.shuffled()
        guard let x = try? await Api.songs(["AlbumIds": albums.map { $0.id }.joined(separator: ","), "SortBy": "ParentIndexNumber,IndexNumber,SortName", "Limit": 3000]) else { return say("Could not start") }
        var by: [String: [Item]] = [:]
        for t in x.items { by[t.albumId ?? "", default: []].append(t) }
        let flat = albums.flatMap { (by[$0.id] ?? []).shuffled() }
        if flat.isEmpty { return say("No songs in your favourite albums") }
        pm.play(flat, shuffle: true)
    }
    private func shufflePlaylists() async {
        guard let r = try? await Api.items(["IncludeItemTypes": "Playlist", "Recursive": true, "Filters": "IsFavorite", "Limit": 100]), !r.isEmpty else { return say("No favourite playlists yet") }
        var seen = Set<String>(), flat: [Item] = []
        for p in r { for t in (try? await Api.playlistSongs(p.id)) ?? [] where seen.insert(t.id).inserted { flat.append(t) } }
        if flat.isEmpty { return say("Those playlists are empty") }
        pm.shuffle(flat)
    }
    private func shuffleDownloads() async {
        guard let d = try? await Api.request("/YtSearch/MyDownloads"), let o = (try? JSONSerialization.jsonObject(with: d)) as? [String: Any], let ids = o["ids"] as? [String], !ids.isEmpty else { return say("You have not downloaded any songs yet") }
        // five picked at random to start on; the others are fetched, 80 at a time, while they play
        let mixed = ids.shuffled()
        let first = (try? await Api.items(["Ids": mixed.prefix(5).joined(separator: ","), "Fields": SONG_FIELDS])) ?? []
        if first.isEmpty { return say("Your downloaded songs are no longer here") }
        let others = Array(mixed.dropFirst(5))
        pm.shuffleQuick(first: first, rest: {
            var flat: [Item] = []
            var i = 0
            while i < others.count {
                flat += (try? await Api.items(["Ids": others[i..<min(i + 80, others.count)].joined(separator: ","), "Fields": SONG_FIELDS])) ?? []
                i += 80
            }
            return flat
        })
    }
}

/// Where an endless queue gets its next songs from. Saved with the queue, so it still grows after the app was closed and opened again.
enum QueueSource: Codable {
    case random(Int) // this many at a time
    case enjoy([String]) // You'll Enjoy: the ranked songs still to come
    case downloads(Int) // Recently downloaded: how far down the list we are
    case radio(String, Int) // from this song or artist; how many it has given
    case artist(TopPlace) // an artist's top songs, from this place on
}

/// Gives a queue its next songs as it runs low. A Music row carries its own list on (You'll Enjoy down the server's ranking,
/// Recently downloaded back through older songs), and only after its end random songs.
/// With no connection, the songs saved on the phone in the same order.
@MainActor final class QueueMore {
    private(set) var source: QueueSource

    init(_ s: QueueSource) { source = s }

    static func enjoy(after shown: [Item]) -> QueueMore {
        let have = Set(shown.map { Scores.norm($0.id) })
        return QueueMore(.enjoy((UserDefaults.standard.stringArray(forKey: "shortScoreIds") ?? []).filter { !have.contains($0) }))
    }

    func next() async -> [Item] {
        switch source {
        case .random(let n): return await Api.randomSongs(n)
        case .radio(let seed, let served):
            let got = await Plugin.radio(seed, served: served, exclude: PlayerModel.shared.queue.map(\.id))
            source = .radio(seed, served + got.count)
            return got
        case .enjoy(var ids):
            guard Net.shared.online else { return Local.enjoyed(.max) }
            while !ids.isEmpty {
                let batch = Array(ids.prefix(25))
                guard let got = try? await Api.items(["Ids": batch.joined(separator: ","), "Fields": SONG_FIELDS, "EnableUserData": true]) else { return [] }
                ids.removeFirst(batch.count)
                source = .enjoy(ids)
                if !got.isEmpty { return got.shuffled() } // mixed like the row itself, 25 at a time so the best still come first
            }
        case .downloads(let at):
            guard Net.shared.online else { return SongCache.shared.savedItems() }
            guard let r = try? await Api.songs(["SortBy": "DateCreated", "SortOrder": "Descending", "StartIndex": at, "Limit": 50]) else { return [] }
            source = .downloads(at + r.items.count)
            if !r.items.isEmpty { return r.items }
        case .artist(var place):
            // down the list, and then it is over (as an album is): no random songs after an artist's own
            guard Net.shared.online else { return [] }
            let have = Set(PlayerModel.shared.queue.map(\.id))
            while place.more {
                guard let got = try? await place.next() else { return [] }
                source = .artist(place)
                let new = got.items.filter { !have.contains($0.id) }
                if !new.isEmpty { return new }
            }
            return []
        }
        return await Api.randomSongs(50)
    }
}

// MARK: - An artist's top songs

/// A piece of an artist's songs, most played first (GET /YtSearch/Artist/{id}/TopSongs): the whole catalogue, not only the library's.
struct TopPiece: Decodable {
    /// says which ordering a piece belongs to, so that the next ones carry on in the same one
    struct Turn: Decodable {
        var text: String
        init(from d: Decoder) throws {
            let c = try d.singleValueContainer()
            if let s = try? c.decode(String.self) { text = s } else { text = String(try c.decode(Int64.self)) }
        }
    }
    var items: [Item]
    var total: Int?
    var more: Bool?
    var complete: Bool?
    var turn: Turn?
}

/// How far down an artist's top songs someone is.
struct TopPlace: Codable {
    let artist: String
    var at = 0
    var turn: String?
    var more = true
    static let step = 30

    private var path: String { "/YtSearch/Artist/\(artist)/TopSongs" }
    private var query: [String: Any?] { ["offset": at, "limit": Self.step, "turn": turn] }

    /// what the first piece was last time, kept on the phone
    func saved() -> TopPiece? { Api.saved(path, query) }

    /// counted on by what was asked for, not by what came: a piece can be shorter
    mutating func passed(_ p: TopPiece) { at += Self.step; more = p.more ?? false; turn = p.turn?.text ?? turn }

    mutating func next() async throws -> TopPiece {
        // (only the first piece is kept on the phone: the others' addresses are never the same again)
        let d = try await Api.request(path, query: query, quiet: true, live: true, keep: at == 0)
        let p = try jellyDecoder.decode(TopPiece.self, from: d)
        passed(p)
        return p
    }
}

/// An artist's top songs as their page shows them: the first ones, and more as the row is scrolled.
@MainActor @Observable final class TopSongs {
    private(set) var songs: [Item] = []
    private(set) var total = 0
    private(set) var complete = true
    /// the server has answered, now or last time
    private(set) var known = false
    /// it couldn't: the library's own songs stand in
    private(set) var failed = false
    private var place: TopPlace
    private var fresh = false
    private var busy = false

    init(_ artist: String) {
        place = TopPlace(artist: artist)
        if let p = place.saved() { take(p); place.passed(p) }
    }

    var more: Bool { fresh && place.more }
    /// a queue started here carries on with the songs after these
    var rest: QueueMore? { place.more && known ? QueueMore(.artist(place)) : nil }
    /// "312+ songs" while the server is still counting
    var count: String { total < 1 ? "" : total == 1 && complete ? "1 song" : "\(total.formatted())\(complete ? "" : "+") songs" }

    private func take(_ p: TopPiece) {
        var have = Set(songs.map(\.id))
        songs += p.items.filter { have.insert($0.id).inserted }
        total = p.total ?? songs.count; complete = p.complete ?? true; known = true
    }

    func open() async {
        guard !fresh, !busy else { return }
        guard Net.shared.online else { songs = songs.filter { SongCache.shared.isSaved($0.id) }; failed = songs.isEmpty; return }
        busy = true; failed = false
        defer { busy = false }
        var first = TopPlace(artist: place.artist)
        do {
            let p = try await first.next()
            songs = []; take(p); place = first; fresh = true
        } catch { if !Task.isCancelled { failed = songs.isEmpty } }
    }

    func loadMore() {
        guard more, !busy else { return }
        busy = true
        Task {
            defer { busy = false }
            while place.more {
                var ahead = place
                guard let p = try? await ahead.next() else { return }
                let n = songs.count
                place = ahead
                take(p)
                if songs.count > n { return }
            }
        }
    }

    func drop(_ id: String) { songs.removeAll { $0.id == id } }
    func change(_ it: Item) { for i in songs.indices where songs[i].id == it.id { var new = it; new.playsText = songs[i].playsText; songs[i] = new } }

    /// "259M plays", and the artists after it when there are others than the one whose page it is
    static func line(_ it: Item, artist: Item?) -> String {
        let names = it.artists ?? []
        let alone = names.isEmpty || names.count == 1 && names[0].compare(artist?.title ?? "", options: [.caseInsensitive, .diacriticInsensitive]) == .orderedSame
        return [it.playsText, alone && it.playsText != nil ? nil : it.artistLine].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " • ")
    }
}

// MARK: - Album / playlist / artist

enum ListKind { case album, playlist, artist }

struct ListScreen: View {
    let id: String
    let kind: ListKind
    @Environment(PlayerModel.self) private var pm
    @Environment(Nav.self) private var nav
    @State private var head: Item?
    @State private var songs: [Item] = []
    @State private var albums: [Item] = []
    @State private var loading = true
    /// looking past the library (YouTube / SoundCloud) for an artist's or album's other songs, after the library's are shown
    @State private var lookingMore = false
    @State private var error: String?
    @State private var fav: Bool?
    @State private var mine = false // a playlist this account may change
    @State private var top: TopSongs? // an artist's most played songs; `songs` are then the library's, which stand in for them
    @Environment(\.dismiss) private var dismiss

    private static let albumQ = { (id: String) -> [String: Any?] in ["AlbumIds": id, "SortBy": "ParentIndexNumber,IndexNumber,SortName"] }
    // `local=1`: the library's songs only (the YouTube / SoundCloud plugin answers the plain request too, which is slower);
    // the rest are looked for once these are up (lookForMore)
    private static let artistSongsQ = { (id: String) -> [String: Any?] in ["ArtistIds": id, "SortBy": "PlayCount,SortName", "SortOrder": "Descending", "Limit": 200, "local": 1] }
    private static let artistAlbumsQ = { (id: String) -> [String: Any?] in ["userId": Api.uid, "ArtistIds": id, "IncludeItemTypes": "MusicAlbum", "Recursive": true, "SortBy": "ProductionYear,SortName", "SortOrder": "Descending"] }

    /// A mix's name, from the mixes list kept on the phone, else from its address.
    private static func mixName(_ id: String) -> String {
        let want = String(id.dropFirst(4))
        return Plugin.savedMixes()?.mixes?.first { slug($0.name) == want }?.name ?? want.replacingOccurrences(of: "-", with: " ")
    }

    init(id: String, kind: ListKind) {
        self.id = id; self.kind = kind
        // open filled in: a mix or Favourites has its title at once (no album skeleton first), and an album, artist or
        // playlist shows what it showed last time while it asks again
        var h: Item?, s: [Item] = [], a: [Item] = []
        if id == "favourites" { h = Item(id: id, name: "Favourites", type: "Playlist") }
        else if id.hasPrefix("mix-") { h = Item(id: id, name: Self.mixName(id), type: "Playlist") }
        else {
            h = Api.savedItem(id)
            switch kind {
            case .album: s = Api.savedSongs(Self.albumQ(id)) ?? []
            case .artist:
                s = Api.savedSongs(Self.artistSongsQ(id)) ?? []
                a = (Api.saved("/Items", Self.artistAlbumsQ(id)) as ItemsResult?)?.items ?? []
            case .playlist: s = (Api.saved("/Playlists/\(id)/Items", ["userId": Api.uid, "Fields": "RunTimeTicks,AlbumArtist"]) as ItemsResult?)?.items ?? []
            }
        }
        _top = State(initialValue: kind == .artist ? TopSongs(id) : nil)
        _head = State(initialValue: h); _songs = State(initialValue: s); _albums = State(initialValue: a)
    }

    var body: some View {
        let width = UIScreen.main.bounds.width
        let artW = kind == .artist ? min(220, width - 32) : width * 0.7
        let isFav = fav ?? (head?.userData?.isFavorite ?? false)
        let canFav = head != nil && id != "favourites" && !id.hasPrefix("mix-")

        let favPage = id == "favourites" || (head.map(isFavouritesList) ?? false)
        Page(bg: favPage ? Color(hex: 0x170b0f) : .bg) {
            // nothing in yet: the whole page as a skeleton (cover, title, buttons, songs), then the error box after 5 s or a failure
            if head == nil && (loading || error != nil) {
                LoadGate(failed: error != nil, retry: { await load() }) {
                    // the tile's cover and name, when it was opened from one, in their places; grey blocks for the rest
                    let seed = nav.seeds[kind == .album ? .album(id) : (kind == .playlist ? .playlist(id) : .artist(id))]
                    VStack(alignment: .leading, spacing: 0) {
                        if let u = seed?.img, !id.hasPrefix("mix-") {
                            Pic_(u, radius: 0).frame(width: artW, height: artW)
                                .clipShape(RoundedRectangle(cornerRadius: kind == .artist ? artW / 2 : 12, style: .continuous)).frame(maxWidth: .infinity)
                        } else {
                            Skeleton(width: artW, height: artW, radius: kind == .artist ? artW / 2 : 12).frame(maxWidth: .infinity)
                        }
                        if let t = seed?.title {
                            Text(t).font(.q(28)).foregroundStyle(Color.pink).shadow(color: .black, radius: 4, y: 1).lineLimit(3).padding(.top, 14)
                        } else {
                            Skeleton(width: 200, height: 26, radius: 8).padding(.top, 18)
                        }
                        Skeleton(width: 130, height: 14, radius: 5).padding(.top, 10)
                        HStack(spacing: 10) {
                            Skeleton(width: 120, height: 44, radius: 22)
                            Skeleton(width: 44, height: 44, radius: 22)
                            Skeleton(width: 44, height: 44, radius: 22)
                        }.padding(.top, 19)
                    }
                    .padding(.horizontal, 16).padding(.top, 82)
                    SongColumnSkeleton().padding(.top, 24)
                }
            }
            if let head {
                VStack(alignment: .leading, spacing: 0) {
                    if favPage {
                        EmptyView() // the web's Favourites page has no picture: the title comes first
                    } else if id.hasPrefix("mix-") {
                        MixStrip(songs: songs) { pm.play(songs, at: $0) }
                    } else {
                    Group {
                        // the Favourites playlist (made by the app) always has the red heart, never a cover from its songs
                        if id == "favourites" || isFavouritesList(head) {
                            LinearGradient(colors: [Color(hex: 0x6b1f2e), Color(hex: 0x2a0d14)], startPoint: .topLeading, endPoint: .bottomTrailing)
                                .overlay(Icon(name: "heart", size: artW * 0.3, color: Color(hex: 0xff8597)))
                        }
                        else if let u = Pic.poster(head, h: 700) { Pic_(u, radius: 0) }
                        else if id == "favourites" {
                            LinearGradient(colors: [Color(hex: 0x6b1f2e), Color(hex: 0x2a0d14)], startPoint: .topLeading, endPoint: .bottomTrailing)
                                .overlay(Icon(name: "heart", size: artW * 0.3, color: Color(hex: 0xff8597)))
                        } else {
                            Color.surfaceHi.overlay(Text(String(head.title.prefix(1)).uppercased()).font(.q(artW * 0.3)).foregroundStyle(Color(hex: 0x5a5a62)))
                        }
                    }
                    .frame(width: artW, height: artW)
                    .clipShape(RoundedRectangle(cornerRadius: kind == .artist ? artW / 2 : 12, style: .continuous))
                    .frame(maxWidth: .infinity)
                    }
                    Text(head.title).font(.q(28)).foregroundStyle(Color.pink).shadow(color: .black, radius: 4, y: 1).lineLimit(3)
                        .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading).padding(.top, 14)
                    if kind == .artist {
                        HStack(spacing: 10) {
                            playButton
                            roundButton("queueAdd", "Add all to queue") { pm.addToQueue(allSongs) }
                            AddToPlaylistMenu(songs: allSongs) {
                                Icon(name: "playlist", size: 20, color: .pink).frame(width: 44, height: 44).background(Color.surfaceHi, in: Circle())
                            }
                            .disabled(allSongs.isEmpty).accessibilityLabel("Add all to playlist")
                            Button { Task { await Plugin.startRadio(id) } } label: {
                                Sym("arrow.clockwise", 18).foregroundStyle(Color.pink)
                                    .frame(width: 44, height: 44).background(Color.surfaceHi, in: Circle())
                            }
                            .buttonStyle(PressStyle()).accessibilityLabel("Start radio")
                        }.padding(.top, 12)
                    } else {
                        HStack(spacing: 10) {
                            playButton
                            if kind == .playlist { roundButton("shuffle", "Shuffle") { pm.shuffle(songs) } }
                            if editable {
                                Button { PlaylistEditor.shared.open(PlaylistTarget(playlist: head)) } label: {
                                    Icon(name: "edit", size: 20, color: .pink).frame(width: 44, height: 44).background(Color.surfaceHi, in: Circle())
                                }
                                .buttonStyle(PressStyle()).accessibilityLabel("Edit playlist")
                            }
                            ListMenu(songs: songs, favOn: canFav && kind == .album ? isFav : nil, editId: kind == .album && head.type == "MusicAlbum" ? head.id : nil, playlist: editable ? head : nil, onFav: { toggleFav(head, isFav) })
                        }.padding(.top, 12)
                    }
                }
                .padding(.horizontal, 16).padding(.top, 82) // the picture sits 29 under the search bar, as on the web
            }
            if kind == .artist, head != nil {
                topRow(width - 56)
                if !albums.isEmpty {
                    H2("Albums").padding(.top, -6)
                    HRow(height: MusicTile.height(), pad: 28) { ForEach(albums) { MusicTile(it: $0) } }.padding(.top, 19) // a row that scrolls sideways, as on Music
                }
            }
            Color.clear.frame(height: 16)
            if kind == .artist { EmptyView() } // its songs are the row above
            else if songs.isEmpty {
                if head == nil { EmptyView() } // the page skeleton above stands for everything
                else if loading || error != nil {
                    LoadGate(failed: error != nil, retry: { await load() }) { SongColumnSkeleton().padding(.top, 8) }
                } else {
                    Note("Nothing here yet")
                    if editable, let head {
                        Button { PlaylistEditor.shared.open(PlaylistTarget(playlist: head, adding: true)) } label: {
                            HStack(spacing: 7) { Sym("plus", 14); Text("Add songs").font(.q(15)) }.foregroundStyle(Color.pink)
                                .padding(.horizontal, 18).frame(height: 40).background(Color.surfaceHi, in: Capsule())
                        }
                        .buttonStyle(PressStyle()).frame(maxWidth: .infinity)
                    }
                }
            } else {
                LazyVStack(spacing: 0) {
                    ForEach(Array(songs.enumerated()), id: \.offset) { i, s in
                        SongRow(it: s, index: i, showArt: true, showIndex: false, rowBg: favPage ? Color(hex: 0x2a1218) : nil, takeOff: editable ? { takeOff(s) } : nil) { pm.play(songs, at: $0) }
                    }
                }
            }
            // two placeholder rows under the library's songs while the rest are looked for online
            if lookingMore && !songs.isEmpty && kind != .artist {
                VStack(spacing: 0) {
                    ForEach(0..<2, id: \.self) { i in
                        HStack(spacing: 14) {
                            Skeleton(width: 48, height: 48, radius: 6)
                            VStack(alignment: .leading, spacing: 8) {
                                Skeleton(width: [160, 120][i], height: 14, radius: 5)
                                Skeleton(width: [100, 80][i], height: 11, radius: 5)
                            }
                            Spacer()
                        }
                        .padding(.horizontal, 16).padding(.vertical, 8)
                    }
                }
                .transition(.opacity)
            }
        }
        .task {
            async let ranked: Void? = top?.open()
            await load()
            _ = await ranked
            // an artist's songs that are only online are among the top songs already
            if top == nil || top?.failed == true { await lookForMore() }
        }
        .onReceive(NotificationCenter.default.publisher(for: .songDeleted)) { n in
            guard let id = n.object as? String else { return }
            withAnimation(.easeOut(duration: 0.2)) { songs.removeAll { $0.id == id }; top?.drop(id) }
        }
        .onReceive(NotificationCenter.default.publisher(for: .playlistChanged)) { n in
            guard kind == .playlist, n.object as? String == id else { return }
            if n.userInfo?["gone"] as? Bool == true { dismiss() } else { Task { await load() } }
        }
        .onEdited { it in
            songs.replaceEdited(it); albums.replaceEdited(it); top?.change(it)
            if it.id == head?.id { Task { await load() } }
        }
    }

    /// the songs shown: an artist's are the top ones once they are known, and the library's while the server can't say
    private var shown: [Item] { top.map { $0.songs.isEmpty ? songs : $0.songs } ?? songs }
    /// for adding all of them somewhere: the ones on the page, and the rest of the library's
    private var allSongs: [Item] {
        let have = Set(shown.map(\.id))
        return shown + songs.filter { !have.contains($0.id) }
    }

    private func playShown(_ i: Int) {
        pm.play(shown, at: i, more: (top?.songs.isEmpty ?? true) ? nil : top?.rest)
    }

    /// "Top Songs", in columns of five as You'll Enjoy is
    @ViewBuilder private func topRow(_ colW: CGFloat) -> some View {
        if let top {
            let waits = !top.known && !top.failed
            if waits || !shown.isEmpty || loading || lookingMore {
                H2("Top Songs").padding(.top, -6).overlay(alignment: Alignment(horizontal: .trailing, vertical: .lastTextBaseline)) {
                    if !top.songs.isEmpty { Text(top.count).font(.q(14)).foregroundStyle(Color.dimText).padding(.trailing, 28) }
                }
            }
            if waits || shown.isEmpty && (loading || lookingMore) { SongColumnSkeleton().padding(.top, 20) }
            else if !shown.isEmpty {
                RowColumns(songs: shown, colW: colW, line: { TopSongs.line($0, artist: head) }, loadMore: top.more ? { top.loadMore() } : nil) { i in
                    Scores.shared.markDirect(shown[i].id)
                    playShown(i)
                }
                .padding(.top, 20)
            } else if albums.isEmpty { Note("Nothing here yet") }
        }
    }

    /// a playlist of this account's own (not Favourites, which follows the hearts, nor a mix), with a connection to change it over
    private var editable: Bool { mine && kind == .playlist && Net.shared.online && !(head.map(isFavouritesList) ?? true) }

    private func takeOff(_ s: Item) {
        guard let head else { return }
        Task { if await Playlists.drop(s, from: head) { withAnimation(.easeOut(duration: 0.2)) { songs.removeAll { $0.playlistItemId == s.playlistItemId } } } }
    }

    private func roundButton(_ icon: String, _ label: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) { Icon(name: icon, size: 20, color: .pink).frame(width: 44, height: 44).background(Color.surfaceHi, in: Circle()) }
            .buttonStyle(PressStyle()).disabled(shown.isEmpty).accessibilityLabel(label)
    }

    private var playButton: some View {
        Button { playShown(0) } label: {
            HStack(spacing: 8) { Icon(name: "play", size: 20, color: .bg); Text("Play").font(.q(16)).foregroundStyle(Color.bg) }
                .frame(maxWidth: .infinity).frame(height: 44).background(Color.pink, in: Capsule())
        }
        .buttonStyle(PressStyle()).disabled(shown.isEmpty).opacity(shown.isEmpty ? 0.55 : 1)
    }

    private func toggleFav(_ h: Item, _ cur: Bool) {
        fav = !cur
        Task { if await !Api.setFavourite(h.id, !cur), fav == !cur { fav = cur } }
    }

    /// After the library's songs are up: the artist's or album's songs that are only online (the YouTube / SoundCloud plugin adds
    /// them to the plain request), added at the end (an album's in track order). The library's songs never wait for this.
    private func lookForMore() async {
        guard kind == .album || kind == .artist, error == nil, !lookingMore else { return }
        withAnimation(.easeOut(duration: 0.2)) { lookingMore = true }
        defer { withAnimation(.easeOut(duration: 0.2)) { lookingMore = false } }
        let got: [Item]
        if kind == .album {
            // the album's own children, not searched recursively: the plugin fills the album's gaps here (the web's albumGapsQ)
            let r: ItemsResult? = try? await Api.get("/Items", ["userId": Api.uid, "ParentId": id, "IncludeItemTypes": "Audio",
                                                                "SortBy": "ParentIndexNumber,IndexNumber,SortName", "Fields": SONG_FIELDS])
            got = r?.items ?? []
        } else {
            var q = Self.artistSongsQ(id)
            q["local"] = nil
            got = (try? await Api.songs(q))?.items ?? []
        }
        if Task.isCancelled { return }
        let have = Set(songs.map(\.id))
        let more = got.filter { !have.contains($0.id) }
        guard !more.isEmpty else { return }
        var all = songs + more
        if kind == .album {
            all.sort { (($0.parentIndexNumber ?? 1), ($0.indexNumber ?? 999)) < (($1.parentIndexNumber ?? 1), ($1.indexNumber ?? 999)) }
        }
        withAnimation(.easeOut(duration: 0.25)) { songs = all }
    }

    private func load() async {
        loading = true
        error = nil
        defer { loading = false }
        // no connection: what was shown last time, cut to the songs on the phone (a kept playlist plays whole)
        if !Net.shared.online && (head != nil || !songs.isEmpty) {
            songs = songs.filter { SongCache.shared.isSaved($0.id) }
            return
        }
        do {
            switch kind {
            case .album:
                async let h = Api.item(id)
                async let s = Api.songs(Self.albumQ(id))
                head = try await h
                songs = try await s.items
            case .artist:
                // each part shows as soon as it arrives: the header and albums don't wait for the 200 songs
                async let h = Api.item(id)
                async let a: ItemsResult = Api.get("/Items", Self.artistAlbumsQ(id))
                async let s = Api.songs(Self.artistSongsQ(id))
                head = try await h
                if let a = try? await a { albums = a.items }
                songs = try await s.items
            case .playlist:
                if id == "favourites" {
                    head = Item(id: id, name: "Favourites", type: "Playlist")
                    songs = await Api.favouriteSongs()
                } else if id.hasPrefix("mix-") {
                    // the title is already up (from the init); the name sent is the mixes list's, fetched if it wasn't kept
                    var name = head?.title ?? Self.mixName(id)
                    if Plugin.savedMixes() == nil {
                        let want = String(id.dropFirst(4))
                        if let n = await Plugin.mixes()?.mixes?.first(where: { slug($0.name) == want })?.name { name = n; head = Item(id: id, name: n, type: "Playlist") }
                    }
                    songs = await Plugin.genreMix(name, n: 100)
                } else {
                    async let h = Api.item(id)
                    async let s = Api.playlistSongs(id)
                    head = try await h
                    songs = try await s
                    // a playlist that was opened is kept on the phone: its songs are saved for offline
                    KeptPlaylists.add(id)
                    SongCache.shared.keep(songs)
                    mine = await Playlists.canEdit(id)
                }
            }
        } catch { self.error = error.localizedDescription }
    }
}

struct ArtistScreen: View {
    let id: String
    var body: some View { ListScreen(id: id, kind: .artist) }
}


/// A Quick Play column while it loads: five rows of a 56 pt cover and two lines, as the rows it stands in for.
struct SongColumnSkeleton: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            ForEach(0..<5, id: \.self) { i in
                HStack(spacing: 14) {
                    Skeleton(width: 56, height: 56, radius: 8)
                    VStack(alignment: .leading, spacing: 8) {
                        Skeleton(width: [170, 130, 190, 150, 120][i], height: 14, radius: 5)
                        Skeleton(width: [110, 90, 120, 80, 100][i], height: 11, radius: 5)
                    }
                }
                .padding(.vertical, 6)
            }
        }
        .padding(.horizontal, 28)
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}


// MARK: - Discover

/// A song the server doesn't have yet: its cover (from Deezer or Apple), name and artist.
/// A tap plays it (the server fetches it the first time); hold for a 30 s preview, the reason, or Not interested.
/// While the server is still looking it up it is dimmed and can't be played.
struct DiscoverTile: View {
    let song: Plugin.DiscoverMusic.Song
    let previewing: Bool
    let play: () -> Void
    let togglePreview: () -> Void
    let dismiss: () -> Void
    var size: CGFloat = 150

    var body: some View {
        let ready = song.playable
        Button { if ready { play() } } label: {
            VStack(alignment: .leading, spacing: 0) {
                ZStack {
                    Color(hex: 0x181818)
                    if let u = song.art { Pic_(u, radius: 0) } else { Icon(name: "music", size: size * 0.34, color: Color(hex: 0x2c2c30)) }
                    if previewing {
                        Color.black.opacity(0.45)
                        Sym("speaker.wave.2.fill", 30).foregroundStyle(.white)
                    }
                }
                .frame(width: size, height: size)
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                .overlay(alignment: .topTrailing) {
                    if !ready { ProgressView().controlSize(.small).tint(.white).padding(8) } else if song.fetching { FetchMark() }
                }
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 4) {
                        if song.explicit == true {
                            Text("E").font(.system(size: 9, weight: .bold)).foregroundStyle(Color(hex: 0x0e0e0e))
                                .frame(width: 13, height: 13).background(Color(hex: 0x9a9aa0), in: RoundedRectangle(cornerRadius: 3))
                        }
                        Text(song.title ?? "").font(.q(13)).foregroundStyle(Color(hex: 0xe6e6e6)).lineLimit(1)
                    }
                    DiscoverLine(song: song, size: 11, color: Color(hex: 0x9a9aa0))
                }
                .padding(.top, 10).padding(.horizontal, 2)
                .frame(width: size, alignment: .leading)
            }
            .opacity(ready ? 1 : 0.5)
        }
        .buttonStyle(PressStyle())
        .onAppear { DiscoverWarm.shared.saw(song) }
        .heldMenu {
            if let r = song.reason { Text(r) }
            if song.preview != nil {
                Button { togglePreview() } label: { Label(previewing ? "Stop preview" : "Preview", sym: previewing ? "stop.fill" : "play.circle") }
            }
            if ready { Button { play() } label: { Label("Play", sym: "play.fill") } }
            Button(role: .destructive) { dismiss() } label: { Label("Not interested", sym: "hand.thumbsdown") }
        }
    }
}

/// Plays a suggestion's 30 s clip straight from its address (nothing is saved on the server). The song playing
/// is paused while the clip plays.
@MainActor @Observable final class DiscoverPreview {
    private(set) var key: String?
    @ObservationIgnored private var player: AVPlayer?
    @ObservationIgnored private var ended: NSObjectProtocol?

    func toggle(_ s: Plugin.DiscoverMusic.Song, pm: PlayerModel) {
        if key == s.key { return stop() }
        guard let p = s.preview, let u = URL(string: p) else { return }
        stop()
        pm.pause()
        let item = AVPlayerItem(url: u)
        let player = AVPlayer(playerItem: item)
        self.player = player
        key = s.key
        ended = NotificationCenter.default.addObserver(forName: AVPlayerItem.didPlayToEndTimeNotification, object: item, queue: .main) { [weak self] _ in self?.stop() }
        player.play()
    }

    func stop() {
        player?.pause(); player = nil
        if let ended { NotificationCenter.default.removeObserver(ended) }
        ended = nil
        key = nil
    }
}
