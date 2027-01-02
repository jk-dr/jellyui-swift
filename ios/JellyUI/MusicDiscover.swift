import SwiftUI

// Search › Discover › Music: music the server doesn't have yet, picked from what the person plays.
// The server chooses the rows (GET /Monarth/Discover/Music/Sections): songs, artists to try and full albums,
// each row paged on its own. Kept apart from the library.

/// what a tile knew when it was tapped, so the page it opens has a title and picture at once
@MainActor
enum DiscoverCache {
    static var artists: [Int: Plugin.DiscoverArtist] = [:]
    static var albums: [Int: Plugin.DiscoverAlbum] = [:]
    /// how long to wait before asking again for songs still being looked up (the server says up to 60 s; a page asks sooner)
    static func wait(_ r: Double?) -> UInt64 { UInt64(min(max(r ?? 7, 3), 20) * 1_000_000_000) }

    /// Plays songs from a Discover list: the tapped one, then the rest of its row in order (the server pre-fetches the next 3 of
    /// the row). The note about the wait shows only when the song isn't ready on the server yet.
    static func play(_ s: Plugin.DiscoverMusic.Song, in row: [Plugin.DiscoverMusic.Song], pm: PlayerModel, say: (String) -> Void) -> Bool {
        let queue = row.compactMap(\.item)
        guard let it = s.item, let at = queue.firstIndex(where: { $0.id == it.id }) else { return false }
        pm.markDiscover(row.filter { $0.inLibrary != true }.compactMap(\.id))
        pm.play(queue, at: at)
        if !s.instant { say("Finding it online: the first play can take up to a minute") }
        return true
    }
}

/// Collects the songs that come into view and asks the server to download them first: one call every 4 s at most, up to 60 songs.
/// Songs already ready are left out.
@MainActor
final class DiscoverWarm {
    static let shared = DiscoverWarm()
    private var keys: [String] = []
    private var sent: Set<String> = []
    private var scheduled = false

    func saw(_ s: Plugin.DiscoverMusic.Song) {
        guard !s.instant, s.status != "notfound", !sent.contains(s.key), !keys.contains(s.key) else { return }
        keys.append(s.key)
        schedule()
    }

    private func schedule() {
        guard !scheduled, !keys.isEmpty else { return }
        scheduled = true
        Task {
            try? await Task.sleep(nanoseconds: 4_000_000_000)
            let batch = Array(keys.prefix(60))
            keys.removeFirst(batch.count)
            sent.formUnion(batch)
            scheduled = false
            schedule() // anything past the first 60 goes in the next round
            await Plugin.warmDiscover(batch)
        }
    }
}

struct MusicDiscoverScreen: View {
    @Environment(PlayerModel.self) private var pm
    @State private var sections: [Plugin.DiscoverSection] = Mem.stale("m.discSec") ?? Plugin.savedSections()?.sections ?? []
    @State private var building = false
    @State private var failed = false
    @State private var asked = false
    @State private var paging: Set<String> = []
    @State private var preview = DiscoverPreview()
    @State private var toast = ""

    var body: some View {
        Page(refresh: { await load(refresh: true) }) {
            PageTitle(text: "Music Discovery")
            if !toast.isEmpty { Text(toast).font(.q(13)).foregroundStyle(Color.dimText).padding(.horizontal, 28).padding(.top, 8) }
            if sections.isEmpty {
                if failed {
                    LoadGate(failed: true, retry: { await load() }) { EmptyView() }
                } else if asked && !building {
                    Note("Nothing to suggest yet.").padding(.horizontal, 12).padding(.top, 20)
                } else {
                    // the first build for a person takes a couple of minutes (the server reads every artist's releases)
                    if building { Note("Finding music for you. The first time takes a couple of minutes.").padding(.horizontal, 12).padding(.top, 14) }
                    VStack(alignment: .leading, spacing: 0) {
                        ForEach(0..<3, id: \.self) { _ in
                            Skeleton(width: 170, height: 24, radius: 8).padding(.leading, 28).padding(.top, 34)
                            HRowSkeleton(height: 150, width: 150, pad: 28).frame(height: MusicTile.height() + 6, alignment: .top).padding(.top, 14)
                        }
                    }
                }
            } else {
                ForEach(Array(sections.enumerated()), id: \.element.id) { i, sec in
                    H2(sec.title).padding(.top, i == 0 ? 0 : -6)
                    row(sec)
                }
            }
            Color.clear.frame(height: 140)
        }
        .task { await load() }
        .onDisappear { preview.stop() }
    }

    /// rows shown as a list of songs in pages (like You'll Enjoy); the rest as big tiles (like Recent Albums)
    private static func listed(_ id: String) -> Bool {
        id == "sounds-like" || id == "more-from" || id == "popular-now" || id.hasPrefix("genre-") || id.hasPrefix("top-")
    }

    @ViewBuilder private func row(_ sec: Plugin.DiscoverSection) -> some View {
        if case .songs(let songs) = sec.items, Self.listed(sec.id) {
            DiscoverColumns(songs: songs, more: sec.count < sec.total, previewKey: preview.key,
                            play: { play($0, in: songs) },
                            togglePreview: { preview.toggle($0, pm: pm) },
                            dismiss: { dismiss($0.key) },
                            loadMore: { Task { await more(sec.id) } })
                .padding(.top, 20) // the same gap under the title as You'll Enjoy on Music
        } else {
            tiles(sec).padding(.top, 19)
        }
    }

    @ViewBuilder private func tiles(_ sec: Plugin.DiscoverSection) -> some View {
        HRow(height: MusicTile.height(), pad: 28) {
            switch sec.items {
            case .songs(let songs):
                ForEach(songs, id: \.key) { s in
                    DiscoverTile(song: s, previewing: preview.key == s.key,
                                 play: { play(s, in: songs) },
                                 togglePreview: { preview.toggle(s, pm: pm) },
                                 dismiss: { dismiss(s.key) })
                }
            case .artists(let artists):
                ForEach(artists, id: \.key) { a in DiscoverArtistTile(artist: a, dismiss: { dismiss(a.key) }) }
            case .albums(let albums):
                ForEach(albums, id: \.key) { a in DiscoverAlbumTile(album: a, dismiss: { dismiss(a.key) }) }
            }
            // the row's next page loads as it comes into view
            if sec.count < sec.total {
                Skeleton(width: 150, height: 150, radius: sec.kind == "artists" ? 75 : 12)
                    .frame(height: MusicTile.height(), alignment: .top)
                    .onAppear { Task { await more(sec.id) } }
            }
        }
    }

    /// The rows, asked again while the server says to (building, looking songs up, or downloading ahead); the songs' state is
    /// updated in place. A pull rebuilds the list (the server keeps it 6 hours otherwise).
    private func load(refresh: Bool = false) async {
        failed = false
        var ask = refresh
        for _ in 0..<40 {
            guard let r = await Plugin.discoverSections(refresh: ask) else {
                if sections.isEmpty { failed = true }
                return
            }
            ask = false
            asked = true
            building = r.building == true
            // a list being rebuilt has no rows yet: the old ones stay up until the new ones come
            if let fresh = r.sections, !fresh.isEmpty {
                let old = Dictionary(sections.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
                withAnimation(.easeOut(duration: 0.2)) { sections = fresh.map { old[$0.id]?.refreshed($0) ?? $0 } }
                Mem.set("m.discSec", sections)
            }
            // the server sends retryAfter while it is building, looking songs up, or downloading ahead
            guard building || (r.pending ?? 0) > 0 || r.retryAfter != nil else { return }
            try? await Task.sleep(nanoseconds: DiscoverCache.wait(r.retryAfter))
            if Task.isCancelled { return }
        }
    }

    private func more(_ id: String) async {
        guard !paging.contains(id), let sec = sections.first(where: { $0.id == id }) else { return }
        paging.insert(id)
        defer { paging.remove(id) }
        let got = await Plugin.discoverSection(id, offset: sec.count)
        guard let i = sections.firstIndex(where: { $0.id == id }) else { return }
        if let got, got.count > 0 {
            sections[i] = sections[i].adding(got)
        } else {
            sections[i].total = sections[i].count // nothing more came: stop asking
        }
    }

    private func play(_ s: Plugin.DiscoverMusic.Song, in row: [Plugin.DiscoverMusic.Song]) {
        preview.stop()
        _ = DiscoverCache.play(s, in: row, pm: pm, say: say)
    }

    private func dismiss(_ key: String) {
        if preview.key == key { preview.stop() }
        withAnimation(.easeOut(duration: 0.25)) { sections = sections.map { $0.removing(key) } }
        Mem.set("m.discSec", sections)
        Task { await Plugin.dismissDiscover(key) }
        say(key.hasPrefix("artist:") ? "You won’t see that artist again" : key.hasPrefix("album:") ? "You won’t see that album again" : "You won’t see that song again")
    }

    private func say(_ t: String) {
        toast = t
        Task { try? await Task.sleep(nanoseconds: 3_000_000_000); if toast == t { toast = "" } }
    }
}

// MARK: - Tiles

/// Songs in columns of five, paged by swiping (the look of You'll Enjoy and Quick Play on Music). A column of
/// placeholders at the end loads the row's next page as it comes into view.
struct DiscoverColumns: View {
    let songs: [Plugin.DiscoverMusic.Song]
    let more: Bool
    let previewKey: String?
    let play: (Plugin.DiscoverMusic.Song) -> Void
    let togglePreview: (Plugin.DiscoverMusic.Song) -> Void
    let dismiss: (Plugin.DiscoverMusic.Song) -> Void
    let loadMore: () -> Void

    var body: some View {
        let colW = UIScreen.main.bounds.width - 56
        let cols = (songs.count + 4) / 5
        ScrollView(.horizontal, showsIndicators: false) {
            LazyHStack(alignment: .top, spacing: 12) {
                ForEach(0..<cols, id: \.self) { c in
                    VStack(spacing: 8) {
                        ForEach(c * 5..<min(c * 5 + 5, songs.count), id: \.self) { i in
                            DiscoverListRow(song: songs[i], width: colW, previewing: previewKey == songs[i].key,
                                            play: { play(songs[i]) }, togglePreview: { togglePreview(songs[i]) }, dismiss: { dismiss(songs[i]) })
                        }
                        // the last column part-filled while more are coming: its empty places are skeletons too
                        if more && c == cols - 1 && songs.count % 5 != 0 {
                            ForEach(0..<(5 - songs.count % 5), id: \.self) { _ in skeletonRow }
                                .onAppear(perform: loadMore)
                        }
                    }
                    .frame(width: colW, alignment: .top)
                }
                if more {
                    VStack(spacing: 8) { ForEach(0..<5, id: \.self) { _ in skeletonRow } }
                        .frame(width: colW, alignment: .top)
                        .onAppear(perform: loadMore)
                }
            }
            .scrollTargetLayout()
        }
        .contentMargins(.horizontal, 28, for: .scrollContent)
        .scrollTargetBehavior(.viewAligned)
    }

    private var skeletonRow: some View {
        HStack(spacing: 14) {
            Skeleton(width: 56, height: 56, radius: 8)
            VStack(alignment: .leading, spacing: 8) { Skeleton(width: 150, height: 13, radius: 4); Skeleton(width: 100, height: 11, radius: 4) }
            Spacer()
        }
        .padding(.vertical, 6)
    }
}

/// Under a Discover song's title: its artist, and how often it is played. A long artist is cut, never the count.
struct DiscoverLine: View {
    let song: Plugin.DiscoverMusic.Song
    let size: CGFloat
    let color: Color
    var body: some View {
        HStack(spacing: 0) {
            Text(song.artist ?? "").lineLimit(1)
            if let p = song.playsText, !p.isEmpty { Text((song.artist ?? "").isEmpty ? p : " • \(p)").lineLimit(1).fixedSize() }
        }
        .font(.q(size)).foregroundStyle(color)
    }
}

/// On a Discover song's cover while the server downloads it.
struct FetchMark: View {
    var body: some View {
        Sym("arrow.down.to.line", 10).foregroundStyle(.white).frame(width: 22, height: 22).background(Color.black.opacity(0.6), in: Circle())
            .padding(5).accessibilityLabel("Downloading")
    }
}

/// One song in a Discover list: its cover, name and artist, and a menu (Preview, Play, Not interested).
struct DiscoverListRow: View {
    let song: Plugin.DiscoverMusic.Song
    let width: CGFloat
    let previewing: Bool
    let play: () -> Void
    let togglePreview: () -> Void
    let dismiss: () -> Void

    var body: some View {
        let ready = song.playable
        HStack(spacing: 0) {
            Button { if ready { play() } } label: {
                HStack(spacing: 14) {
                    ZStack {
                        Color.surfaceHi
                        if let u = song.art { Pic_(u, radius: 0) } else { Icon(name: "music", size: 26, color: Color(hex: 0x2c2c30)) }
                        if previewing { Color.black.opacity(0.45); Sym("speaker.wave.2.fill", 16).foregroundStyle(.white) }
                    }
                    .frame(width: 56, height: 56)
                    .overlay(alignment: .bottomTrailing) { if song.fetching { FetchMark().scaleEffect(0.9, anchor: .bottomTrailing) } }
                    .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                    VStack(alignment: .leading, spacing: 4) {
                        HStack(spacing: 5) {
                            if song.explicit == true {
                                Text("E").font(.system(size: 9, weight: .bold)).foregroundStyle(Color(hex: 0x0e0e0e))
                                    .frame(width: 13, height: 13).background(Color(hex: 0x9a9aa0), in: RoundedRectangle(cornerRadius: 3))
                            }
                            Text(song.title ?? "").font(.q(16)).foregroundStyle(Color(hex: 0xd4d4d4)).lineLimit(1)
                        }
                        DiscoverLine(song: song, size: 14, color: .dimText)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(.vertical, 6)
                .contentShape(Rectangle())
                .opacity(ready ? 1 : 0.5)
            }
            .buttonStyle(PressStyle())
            .heldMenu { items }
            if ready {
                Menu { items } label: {
                    Icon(name: "moreV", size: 22, color: Color(hex: 0xbdbdc2)).frame(width: 40, height: 40).contentShape(Rectangle())
                }
            } else {
                ProgressView().controlSize(.small).tint(Color.dimText).frame(width: 40, height: 40)
            }
        }
        .frame(width: width)
        .onAppear { DiscoverWarm.shared.saw(song) }
    }

    @ViewBuilder private var items: some View {
        if let r = song.reason { Text(r) }
        if song.preview != nil {
            Button { togglePreview() } label: { Label(previewing ? "Stop preview" : "Preview", sym: previewing ? "stop.fill" : "play.circle") }
        }
        if song.playable { Button { play() } label: { Label("Play", sym: "play.fill") } }
        Button(role: .destructive) { dismiss() } label: { Label("Not interested", sym: "hand.thumbsdown") }
    }
}

/// An artist to try: a round picture, their name and why.
struct DiscoverArtistTile: View {
    let artist: Plugin.DiscoverArtist
    let dismiss: () -> Void
    var size: CGFloat = 150
    @Environment(Nav.self) private var nav
    @Environment(\.zoomRow) private var zoomRow

    var body: some View {
        Button {
            DiscoverCache.artists[artist.deezerId] = artist
            nav.open(.discoverArtist(artist.deezerId), title: artist.artist, img: artist.picture.flatMap { URL(string: $0) }, row: zoomRow)
        } label: {
            VStack(spacing: 0) {
                ZStack {
                    Color(hex: 0x181818)
                    if let u = artist.picture.flatMap({ URL(string: $0) }) { Pic_(u, radius: 0) }
                    else { Icon(name: "music", size: size * 0.34, color: Color(hex: 0x2c2c30)) }
                }
                .frame(width: size, height: size).clipShape(Circle())
                .zoomSource(.discoverArtist(artist.deezerId))
                VStack(spacing: 2) {
                    Text(artist.artist ?? "").font(.q(13)).foregroundStyle(Color(hex: 0xe6e6e6)).lineLimit(1)
                    if let r = artist.reason { Text(r).font(.q(11)).foregroundStyle(Color(hex: 0x9a9aa0)).lineLimit(1) }
                }
                .padding(.top, 10).padding(.horizontal, 2).frame(width: size)
            }
        }
        .buttonStyle(PressStyle())
        .heldMenu {
            Button(role: .destructive) { dismiss() } label: { Label("Not interested", sym: "hand.thumbsdown") }
        }
    }
}

/// An album or EP the server lacks: its cover, title, and artist with the year and kind.
struct DiscoverAlbumTile: View {
    let album: Plugin.DiscoverAlbum
    let dismiss: () -> Void
    var size: CGFloat = 150
    @Environment(Nav.self) private var nav
    @Environment(\.zoomRow) private var zoomRow

    var body: some View {
        Button {
            DiscoverCache.albums[album.deezerId] = album
            // grows out of its cover, like a library album
            nav.open(.discoverAlbum(album.deezerId), title: album.title, img: album.artwork.flatMap { URL(string: $0) }, row: zoomRow)
        } label: {
            VStack(alignment: .leading, spacing: 0) {
                ZStack {
                    Color(hex: 0x181818)
                    if let u = album.artwork.flatMap({ URL(string: $0) }) { Pic_(u, radius: 0) }
                    else { Icon(name: "music", size: size * 0.34, color: Color(hex: 0x2c2c30)) }
                }
                .frame(width: size, height: size)
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                .zoomSource(.discoverAlbum(album.deezerId))
                VStack(alignment: .leading, spacing: 2) {
                    Text(album.title ?? "").font(.q(13)).foregroundStyle(Color(hex: 0xe6e6e6)).lineLimit(1)
                    Text(albumLine(album)).font(.q(11)).foregroundStyle(Color(hex: 0x9a9aa0)).lineLimit(1)
                }
                .padding(.top, 10).padding(.horizontal, 2).frame(width: size, alignment: .leading)
            }
        }
        .buttonStyle(PressStyle())
        .heldMenu {
            if let r = album.reason { Text(r) }
            Button(role: .destructive) { dismiss() } label: { Label("Not interested", sym: "hand.thumbsdown") }
        }
    }
}

/// "fakemink · 2023 · EP"
private func albumLine(_ a: Plugin.DiscoverAlbum) -> String {
    var parts: [String] = []
    if let x = a.artist, !x.isEmpty { parts.append(x) }
    if let y = a.year { parts.append(String(y)) }
    switch a.recordType { case "ep": parts.append("EP"); case "single": parts.append("Single"); default: break }
    return parts.joined(separator: " · ")
}

/// One song in an artist's or album's list: art (or the track number), name, and a spinner while it is looked up.
struct DiscoverSongRow: View {
    let song: Plugin.DiscoverMusic.Song
    var number: Int?
    let previewing: Bool
    let play: () -> Void
    let togglePreview: () -> Void

    var body: some View {
        let ready = song.playable
        HStack(spacing: 14) {
            if let number {
                Text("\(number)").font(.q(14)).foregroundStyle(Color.dimText).frame(width: 26)
            } else {
                ZStack {
                    Color(hex: 0x181818)
                    if let u = song.art { Pic_(u, radius: 0) }
                    if previewing { Color.black.opacity(0.45); Sym("speaker.wave.2.fill", 14).foregroundStyle(.white) }
                }
                .frame(width: 48, height: 48).clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))
            }
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 5) {
                    if song.explicit == true {
                        Text("E").font(.system(size: 9, weight: .bold)).foregroundStyle(Color(hex: 0x0e0e0e))
                            .frame(width: 13, height: 13).background(Color(hex: 0x9a9aa0), in: RoundedRectangle(cornerRadius: 3))
                    }
                    Text(song.title ?? "").font(.q(15)).foregroundStyle(Color(hex: 0xe6e6e6)).lineLimit(1)
                }
                Text(sub).font(.q(12)).foregroundStyle(Color.dimText).lineLimit(1)
            }
            Spacer(minLength: 8)
            if song.inLibrary == true {
                Text("In library").font(.q(11)).foregroundStyle(Color.dimText)
            } else if !ready {
                // still being found: a spinner on the row (it is not dimmed)
                ProgressView().controlSize(.small).tint(Color.pink)
            } else if song.fetching {
                Sym("arrow.down.to.line", 13).foregroundStyle(Color.dimText).accessibilityLabel("Downloading")
            } else if previewing, number != nil {
                Sym("speaker.wave.2.fill", 13).foregroundStyle(Color.pink)
            }
        }
        .padding(.horizontal, 28).frame(height: 62)
        .onAppear { DiscoverWarm.shared.saw(song) }
        .contentShape(Rectangle())
        .onTapGesture { if ready { play() } }
        .heldMenu {
            if song.preview != nil {
                Button { togglePreview() } label: { Label(previewing ? "Stop preview" : "Preview", sym: previewing ? "stop.fill" : "play.circle") }
            }
            if ready { Button { play() } label: { Label("Play", sym: "play.fill") } }
        }
    }

    private var sub: String {
        var parts: [String] = []
        if number == nil, let a = song.album, !a.isEmpty { parts.append(a) } else if let a = song.artist { parts.append(a) }
        if let p = song.playsText, !p.isEmpty { parts.append(p) }
        if let s = song.seconds, s > 0 { parts.append(String(format: "%d:%02d", s / 60, s % 60)) }
        return parts.joined(separator: " · ")
    }
}

// MARK: - Artist and album pages

/// The header and song list both pages share: a picture, a title, a line under it, Play, and the songs.
private struct DiscoverListPage: View {
    let picture: URL?
    let round: Bool
    let title: String
    let line: String
    let songs: [Plugin.DiscoverMusic.Song]
    let numbered: Bool
    let loading: Bool
    let failed: Bool
    let retry: () async -> Void
    @Environment(PlayerModel.self) private var pm
    @State private var preview = DiscoverPreview()
    @State private var toast = ""

    var body: some View {
        let ready = songs.compactMap(\.item)
        let width = UIScreen.main.bounds.width
        let artW = round ? min(220, width - 32) : width * 0.7
        // the same page as a library artist or album: the picture, the name on the left, a wide Play
        Page(refresh: { await retry() }) {
            VStack(alignment: .leading, spacing: 0) {
                ZStack {
                    Color(hex: 0x181818)
                    if let picture { Pic_(picture, radius: 0) }
                }
                .frame(width: artW, height: artW)
                .clipShape(RoundedRectangle(cornerRadius: round ? artW / 2 : 12, style: .continuous))
                .frame(maxWidth: .infinity)
                Text(title).font(.q(28)).foregroundStyle(Color.pink).shadow(color: .black, radius: 4, y: 1).lineLimit(3)
                    .frame(maxWidth: .infinity, alignment: .leading).padding(.top, 14)
                if !line.isEmpty { Text(line).font(.q(13)).foregroundStyle(Color.dimText).padding(.top, 4) }
                Button {
                    guard let first = songs.first(where: \.playable) else { return }
                    preview.stop()
                    _ = DiscoverCache.play(first, in: songs, pm: pm, say: say)
                } label: {
                    HStack(spacing: 8) { Icon(name: "play", size: 20, color: .bg); Text("Play").font(.q(16)).foregroundStyle(Color.bg) }
                        .frame(maxWidth: .infinity).frame(height: 44).background(Color.pink, in: Capsule())
                }
                .buttonStyle(PressStyle()).disabled(ready.isEmpty).opacity(ready.isEmpty ? 0.55 : 1)
                .padding(.top, 12)
                if !toast.isEmpty { Text(toast).font(.q(12)).foregroundStyle(Color.dimText).padding(.top, 10) }
            }
            .padding(.horizontal, 16).padding(.top, 82)
            Color.clear.frame(height: 16)

            if songs.isEmpty {
                if failed { LoadGate(failed: true, retry: retry) { EmptyView() } }
                else if loading { SongColumnSkeleton().padding(.top, 14) }
                else { Note("No songs found.").padding(.horizontal, 12).padding(.top, 14) }
            } else {
                VStack(spacing: 0) {
                    ForEach(Array(songs.enumerated()), id: \.element.key) { i, s in
                        DiscoverSongRow(song: s, number: numbered ? i + 1 : nil, previewing: preview.key == s.key,
                                        play: {
                                            preview.stop()
                                            _ = DiscoverCache.play(s, in: songs, pm: pm, say: say)
                                        },
                                        togglePreview: { preview.toggle(s, pm: pm) })
                    }
                }
                .padding(.top, 14)
            }
            Color.clear.frame(height: 140)
        }
        .onDisappear { preview.stop() }
    }

    private func say(_ t: String) {
        toast = t
        Task { try? await Task.sleep(nanoseconds: 3_000_000_000); if toast == t { toast = "" } }
    }
}

/// An artist not in the library: their songs (GET /Monarth/Discover/Music/Artist/{deezerId}), each playable once found.
struct DiscoverArtistScreen: View {
    let id: Int
    @State private var name = ""
    @State private var picture: URL?
    @State private var reason = ""
    @State private var songs: [Plugin.DiscoverMusic.Song] = []
    @State private var loading = true
    @State private var failed = false

    var body: some View {
        DiscoverListPage(picture: picture, round: true, title: name, line: reason, songs: songs, numbered: false,
                         loading: loading, failed: failed, retry: { await load() })
            .task {
                if let a = DiscoverCache.artists[id] {
                    name = a.artist ?? ""; reason = a.reason ?? ""; picture = a.picture.flatMap { URL(string: $0) }
                    if songs.isEmpty { songs = (a.topSongs ?? []).filter { $0.status != "notfound" } }
                }
                await load()
            }
    }

    private func load() async {
        failed = false
        for _ in 0..<24 {
            guard let r = await Plugin.discoverArtist(id) else { failed = songs.isEmpty; loading = false; return }
            if let n = r.artist, !n.isEmpty { name = n }
            withAnimation(.easeOut(duration: 0.2)) { songs = (r.items ?? []).filter { $0.status != "notfound" } }
            loading = false
            guard (r.pending ?? 0) > 0 || r.retryAfter != nil else { return }
            try? await Task.sleep(nanoseconds: DiscoverCache.wait(r.retryAfter))
            if Task.isCancelled { return }
        }
    }
}

/// An album or EP not in the library: its whole track list (GET /Monarth/Discover/Music/Album/{deezerId}).
struct DiscoverAlbumScreen: View {
    let id: Int
    @State private var album: Plugin.DiscoverAlbum?
    @State private var loading = true
    @State private var failed = false

    var body: some View {
        let a = album ?? DiscoverCache.albums[id]
        let tracks = (a?.tracks ?? []).filter { $0.status != "notfound" }
        var line = a.map(albumLine) ?? ""
        let _ = { if let n = a?.trackCount, n > 0 { line += (line.isEmpty ? "" : " · ") + "\(n) song" + (n == 1 ? "" : "s") } }()
        DiscoverListPage(picture: a?.artwork.flatMap { URL(string: $0) }, round: false, title: a?.title ?? "", line: line,
                         songs: tracks, numbered: true, loading: loading, failed: failed, retry: { await load() })
            .task { await load() }
    }

    private func load() async {
        failed = false
        for _ in 0..<24 {
            guard let r = await Plugin.discoverAlbum(id) else { failed = album == nil; loading = false; return }
            withAnimation(.easeOut(duration: 0.2)) { album = r }
            loading = false
            guard (r.pending ?? 0) > 0 || r.retryAfter != nil else { return }
            try? await Task.sleep(nanoseconds: DiscoverCache.wait(r.retryAfter))
            if Task.isCancelled { return }
        }
    }
}
