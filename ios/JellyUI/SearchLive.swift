import SwiftUI

// MARK: - Search

private struct SearchResults {
    var movies: [Item] = [], shows: [Item] = [], artists: [Item] = [], albums: [Item] = [], songs: [Item] = [], playlists: [Item] = [], books: [Item] = []
    var total: Int { movies.count + shows.count + artists.count + albums.count + songs.count + playlists.count + books.count }
    /// the kinds that found something, in their usual order
    var kinds: [String] {
        [("movies", movies), ("shows", shows), ("books", books), ("music", songs), ("artists", artists), ("albums", albums), ("playlists", playlists)].filter { !$0.1.isEmpty }.map(\.0)
    }
    /// these, in their places, with the others behind them
    func joined(_ o: SearchResults) -> SearchResults {
        func both(_ a: [Item], _ b: [Item]) -> [Item] { var seen = Set<String>(); return (a + b).filter { seen.insert($0.id).inserted } }
        return SearchResults(movies: both(movies, o.movies), shows: both(shows, o.shows), artists: both(artists, o.artists), albums: both(albums, o.albums),
                             songs: both(songs, o.songs), playlists: both(playlists, o.playlists), books: both(books, o.books))
    }
    /// every row in the web's order for `query`: the closest names first, songs this person listens to above ones they don't
    @MainActor func ranked(_ query: String, slips: [String: Double] = [:]) -> SearchResults {
        func r(_ l: [Item]) -> [Item] { Scores.shared.ranked(l, query, slips: slips) }
        return SearchResults(movies: r(movies), shows: r(shows), artists: r(artists), albums: r(albums), songs: r(songs), playlists: r(playlists), books: books)
    }
    /// the kinds that found something, the one with the closest name first (the web's order of its groups)
    @MainActor func best(_ query: String, slips: [String: Double] = [:]) -> [String] {
        func top(_ l: [Item]) -> Double { l.map { Scores.shared.points($0, query, slips: slips) }.max() ?? 0 }
        let at = ["movies": top(movies), "shows": top(shows), "books": top(books), "music": top(songs), "artists": top(artists), "albums": top(albums), "playlists": top(playlists)]
        return kinds.enumerated().sorted { (at[$0.element] ?? 0, -$0.offset) > (at[$1.element] ?? 0, -$1.offset) }.map(\.element)
    }
    func only(_ keep: (Item) -> Bool) -> SearchResults {
        SearchResults(movies: movies.filter(keep), shows: shows.filter(keep), artists: artists.filter(keep), albums: albums.filter(keep),
                      songs: songs.filter(keep), playlists: playlists.filter(keep), books: books.filter(keep))
    }
}


/// The web's search: the pill stays where the header's was and narrows to make room for Cancel; the results fade in.
struct SearchScreen: View {
    @Environment(Nav.self) private var nav
    @Environment(PlayerModel.self) private var pm
    @State private var q = ""
    @State private var res = SearchResults()
    /// the kinds with a row of finds, from the top
    @State private var order: [String] = []
    @State private var loading = false
    /// what the results on the page answer, once they are all in
    @State private var answered = ""
    @State private var error = ""
    @State private var dym = ""
    @State private var recent: [String] = UserDefaults.standard.stringArray(forKey: "recentSearches") ?? []
    @State private var recAll = false
    @State private var expanded: Set<String> = []
    /// what the cloud tiles found past the library, per kind
    @State private var dMovies = Disc<Card>()
    @State private var dShows = Disc<Card>()
    @State private var dMusic = Disc<Item>()
    @State private var open: CGFloat = 1
    @State private var hintN = 0
    @State private var recentItems: [Item] = SearchScreen.loadRecent()
    @State private var types: [String] = []
    private var hintTexts: [String] { hints.filter { $0.types.isEmpty || $0.types.contains { types.contains($0) } }.map(\.text) }
    private var hint: String { let t = hintTexts; return t.isEmpty ? hints[0].text : t[hintN % t.count] }
    private var editing: Bool { focused || !q.isEmpty }
    @State private var home: HomeData? = Mem.stale("home") ?? Api.saved("/JellyUI/Home")
    /// the three covers on the Music door
    @State private var covers: [URL] = Mem.stale("doors.music") ?? []
    @FocusState private var focused: Bool

    private var term: String { q.trimmingCharacters(in: .whitespaces) }
    /// how many of each group are listed before "Show N more" (the web: 2 on a phone, 4 on a larger screen)
    private var per: Int { UIScreen.main.bounds.width > 700 ? 4 : 2 }
    private var recentCap: Int { UIScreen.main.bounds.width > 700 ? 8 : 4 }

    var body: some View {
        ZStack(alignment: .top) {
            Color.bg.opacity(Double(open)).ignoresSafeArea()
            VStack(spacing: 0) {
                HStack(spacing: 0) {
                    ZStack {
                        Sym("magnifyingglass", 16).foregroundStyle(Color(hex: 0x8a5a5a))
                            .frame(maxWidth: .infinity, alignment: .leading).padding(.leading, 13)
                        // the words the header was showing when the search opened; what is typed starts at the left
                        // the line that changes every 5 s is drawn over the empty field, not as its placeholder: a placeholder
                        // can't animate, so each new line snapped in instead of fading
                        if q.isEmpty {
                            Text(hint).font(.q(16)).foregroundStyle(Color(hex: 0x8a5a5a)).lineLimit(1)
                                .frame(maxWidth: .infinity, alignment: focused ? .leading : .center) // with the cursor
                                .padding(.horizontal, 44).allowsHitTesting(false)
                                // the old line rises out of the top while the new one rises in from below
                                .id(hint).transition(.asymmetric(insertion: .offset(y: 22).combined(with: .opacity),
                                                                 removal: .offset(y: -22).combined(with: .opacity)))
                        }
                        TextField("", text: $q)
                            .font(.q(16)).foregroundStyle(focused ? Color(hex: 0xd4d4d4) : Color(hex: 0x6f6262)).multilineTextAlignment(q.isEmpty && !focused ? .center : .leading)
                            .textInputAutocapitalization(.never).autocorrectionDisabled().submitLabel(.search)
                            .focused($focused).padding(.horizontal, 44)
                            .onSubmit { remember(); focused = false }
                    }
                    .frame(height: 48)
                    .clipShape(Capsule()) // the sliding hint stays inside the box
                    .contentShape(Capsule())
                    .onTapGesture { focused = true } // the box's ends (past the text's inset) open the keyboard too
                    .background(Color(hex: 0x1a1a1c), in: Capsule())
                    .overlay(Capsule().stroke(focused ? Color(hex: 0xe6e6e6) : Color(hex: 0x2a2a2d), lineWidth: focused ? 2 : 1))
                    .padding(.trailing, editing ? 78 : 0)
                }
                .overlay(alignment: .trailing) {
                    Button { cancel() } label: { Text("Cancel").font(.q(16)).foregroundStyle(Color.pink).frame(width: 70, height: 48, alignment: .trailing) }
                        .buttonStyle(.plain).opacity(editing ? 1 : 0).offset(x: editing ? 0 : 28)
                        .allowsHitTesting(editing)
                }
                .animation(.timingCurve(0.22, 0.61, 0.36, 1, duration: 0.3), value: editing)
                // this column sits inside the safe area already: the field lands exactly where the header's search bar is
                .padding(.horizontal, 16).padding(.top, 8 + Insets.head).padding(.bottom, 4) // under the MONARTH bar

                ScrollView(showsIndicators: false) {
                    // full width: the carousels run to the screen's edges, the lists keep their own inset
                    VStack(alignment: .leading, spacing: 0) { results; PageEnd() }
                        .padding(.top, 6)
                    Color.clear.frame(height: 120)
                }
                .scrollDismissesKeyboard(.immediately)
                .opacity(Double(open))
            }
        }
        .task(id: q) { await runSearch() }
        #if DEBUG
        .task { if Tour.route == "search", q.isEmpty, answered.isEmpty, let w = Tour.env["JUI_ACT"], !w.isEmpty { try? await Task.sleep(for: .seconds(1.5)); q = w; focused = true } }
        #endif
        .task(id: focused) { if focused { await Scores.shared.loadScores() } } // there before the first letter is typed
        .task { if home == nil, let h = await Plugin.home() { home = h; Mem.set("home", h) } }
        .onChange(of: q) { _, _ in expanded = [] }
        // a song deleted from the server leaves the results and the recent rows at once
        .onReceive(NotificationCenter.default.publisher(for: .songDeleted)) { n in
            guard let id = n.object as? String else { return }
            res.songs.removeAll { $0.id == id }
            res.playlists.removeAll { $0.id == id } // (a deleted playlist says so the same way)
            if recentItems.contains(where: { $0.id == id }) { recentItems.removeAll { $0.id == id }; saveRecent() }
        }
        .onEdited { res.songs.replaceEdited($0) }
        .task { if let v = try? await Api.views() { types = v.compactMap { $0.collectionType } } }
        // the empty box's line changes every 5 s, but never while it is being typed in
        .task(id: hints.count) {
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 5_000_000_000)
                await Front.wait()
                if !focused && q.isEmpty && hintTexts.count > 1 { withAnimation(.timingCurve(0.22, 0.61, 0.36, 1, duration: 0.5)) { hintN += 1 } }
            }
        }
    }

    /// with no connection: only what is on this iPhone (no Discover, no looking online, no trending)
    private var offline: Bool { !Net.shared.online }

    @ViewBuilder private var results: some View {
        if term.isEmpty {
            if !offline { discover }
            // what was opened from a search, in two rows: music, then films, shows and books (offline, only what is saved here)
            let music: Set<String> = ["Audio", "MusicAlbum", "MusicArtist", "Playlist"]
            let rec = offline ? recentItems.filter { Local.has($0) } : recentItems
            carousel("Recent music", rec.filter { music.contains($0.type ?? "") }, sub: recentSub, tap: openRecent, clear: { recentItems = []; saveRecent() }, headTop: offline ? 8 : 30)
            carousel(rec.contains { $0.type == "Book" } ? "Recent movies, TV & books" : "Recent movies & TV", rec.filter { !music.contains($0.type ?? "") }, sub: recentSub, tap: openRecent, clear: { recentItems = []; saveRecent() }, headTop: 30)
            if !offline { trending }
        } else {
            resultsTyped
        }
    }

    @ViewBuilder private var resultsTyped: some View {
        Group {
            if loading && res.total == 0 { ProgressView().tint(Color.dimText).frame(maxWidth: .infinity).padding(24) }
            if !error.isEmpty { Text(error).font(.q(15)).foregroundStyle(Color.danger).frame(maxWidth: .infinity).padding(12) }
            if !loading && res.total == 0 && error.isEmpty && !dym.isEmpty { dymRow }
        }
        .padding(.horizontal, 14)
        // one row per kind; each of the first four ends in a cloud tile that looks past the library, 10 at a time
        // rows that found something come first, in their usual order; rows with nothing but a cloud tile follow them
        // (searching "mona lisa" put empty Movies and TV Shows rows above the songs it did find). Only the library's own finds count:
        // a row filled from its cloud tile stays where it was tapped
        let every = ["movies", "shows", "books", "music", "artists", "albums", "playlists"]
        ForEach(order + every.filter { !order.contains($0) }, id: \.self) { key in kindRow(key) }
    }

    @ViewBuilder private func kindRow(_ key: String) -> some View {
        switch key {
        case "movies":
            carousel("Movies", res.movies, .poster, cards: cur(dMovies).visible, cloud: cloud(dMovies, "movie")) { m in "Movie" + yr(m) } tap: { go(.movie($0.id)) }
        case "shows":
            carousel("TV Shows", res.shows, .poster, cards: cur(dShows).visible, cloud: cloud(dShows, "tv")) { m in "Show" + yr(m) } tap: { go(.show($0.id)) }
        case "music":
            carousel("Music", res.songs + cur(dMusic).visible, .square, cloud: cloud(dMusic, "music")) { $0.artistLine.isEmpty ? "Song" : $0.artistLine } tap: { it in
                focused = false; close {}; Scores.shared.markSearched(it.id); pm.playNow(it)
            }
        case "books": carousel("Books", res.books, .poster) { recentSub($0) } tap: { go(.book($0.id)) }
        case "artists": carousel("Artists", res.artists, .round) { _ in "Artist" } tap: { go(.artist($0.id)) }
        case "albums": carousel("Albums", res.albums, .square) { $0.albumArtist ?? "Album" } tap: { go(.album($0.id)) }
        default: carousel("Playlists", res.playlists, .square) { _ in "Playlist" } tap: { go(.playlist($0.id)) }
        }
    }

    private func yr(_ it: Item) -> String { it.productionYear.map { " · \($0)" } ?? "" }

    // MARK: Looking past the library (the cloud tiles)

    /// a kind's finds, if they are for the words in the box now (typing again starts over)
    private func cur<T>(_ d: Disc<T>) -> Disc<T> { d.term == term ? d : Disc<T>() }

    private func cloud<T>(_ d: Disc<T>, _ kind: String) -> Cloud? {
        if offline { return nil } // nothing past the library without a connection
        if loading && d.term != term { return nil } // not before the server has answered: it would be pushed along by what it finds
        let c = cur(d)
        return Cloud(busy: c.busy, done: c.done, soon: false) { tapCloud(kind) }
    }

    /// A tap on a cloud tile: shows 10 more of what was already fetched, or asks the server for the next page.
    private func tapCloud(_ kind: String) {
        focused = false
        remember()
        let t = term
        Task {
            switch kind {
            case "movie":
                dMovies = Self.begin(dMovies, t)
                if dMovies.busy { let r = await Self.step(dMovies, skip: Set(res.movies.map(\.id)), fetch: Self.fetchMovies); if t == term { dMovies = r } }
            case "tv":
                dShows = Self.begin(dShows, t)
                if dShows.busy { let r = await Self.step(dShows, skip: Set(res.shows.map(\.id)), fetch: Self.fetchShows); if t == term { dShows = r } }
            default:
                dMusic = Self.begin(dMusic, t)
                if dMusic.busy { let r = await Self.step(dMusic, skip: Set(res.songs.map(\.id)), fetch: Self.fetchMusic); if t == term { dMusic = r } }
            }
        }
    }

    /// shows the next 10 already fetched, or marks the kind busy so the next page is asked for
    private static func begin<T>(_ d0: Disc<T>, _ t: String) -> Disc<T> {
        var d = d0.term == t ? d0 : Disc<T>(term: t)
        guard !d.busy, !d.done else { return d }
        if d.pool.count > d.shown { d.shown = min(d.pool.count, d.shown + 10) } else { d.busy = true }
        return d
    }

    /// asks for the next page; what is new (not in the library's row, not found before) is added and 10 more are shown
    private static func step<T>(_ d0: Disc<T>, skip: Set<String>, fetch: (String, Int) async -> (items: [T], more: Bool?)) async -> Disc<T> {
        var d = d0
        let (got, more) = await fetch(d.term, d.page)
        var seen = Set(d.pool.map(\.id)).union(skip)
        let new = got.filter { seen.insert($0.id).inserted }
        d.pool += new
        d.page += 1
        d.busy = false
        d.shown = min(d.pool.count, d.shown + 10)
        // the server says when there is no more (shows); otherwise a page with nothing new is the end
        d.done = more.map { !$0 && d.shown == d.pool.count } ?? new.isEmpty
        return d
    }

    /// films Seerr knows that are not in the library (the On-Demand plugin adds them to the search with no length yet)
    private static func fetchMovies(_ t: String, _ page: Int) async -> (items: [Card], more: Bool?) {
        struct Hints: Decodable { var searchHints: [Item]? }
        let r: Hints? = try? await Api.get("/Search/Hints", ["userId": Api.uid, "searchTerm": t, "startIndex": page * 30, "limit": 30, "includeItemTypes": "Movie"])
        return (rank((r?.searchHints ?? []).filter { ($0.runTimeTicks ?? 0) == 0 }.map(\.card), t), nil)
    }

    /// the shows Seerr finds that are not in the library, 10 a page (the plugin's /JellyUI/Shows; `page` starts at 1)
    private static func fetchShows(_ t: String, _ page: Int) async -> (items: [Card], more: Bool?) {
        struct Shows: Decodable { var items: [SeerrTile]?; var more: Bool? }
        let r: Shows? = try? await Api.get("/JellyUI/Shows", ["q": t, "page": page + 1], quiet: true)
        return (rank((r?.items ?? []).map(\.card), t), r?.more)
    }

    /// songs from YouTube / SoundCloud (the YtSearch plugin answers Jellyfin's own search)
    private static func fetchMusic(_ t: String, _ page: Int) async -> (items: [Item], more: Bool?) {
        struct Hints: Decodable { var searchHints: [Item]? }
        let r: Hints? = try? await Api.get("/Search/Hints", ["userId": Api.uid, "searchTerm": t, "startIndex": page * 30, "limit": 30, "includeItemTypes": "Audio"])
        return ((r?.searchHints ?? []).filter { $0.type == "Audio" }, nil)
    }

    /// best match first: the exact name, then names starting with it, then names containing it
    private static func rank(_ cards: [Card], _ t: String) -> [Card] {
        let low = t.lowercased()
        func rel(_ c: Card) -> Int { let n = c.title.lowercased(); return n == low ? 3 : (n.hasPrefix(low) ? 2 : (n.contains(low) ? 1 : 0)) }
        return cards.enumerated().sorted { (rel($0.element), -$0.offset) > (rel($1.element), -$1.offset) }.map(\.element)
    }

    // MARK: Discover and carousels

    private enum TileShape { case poster, square, round }

    /// every word is in its name, its artist or its album (a book's: its author)
    private static func fits(_ it: Item, _ words: [String]) -> Bool {
        let hay = loose([it.title, it.artistLine, it.album ?? "", it.albumArtist ?? "", it.seriesName ?? "", it.type == "Book" ? author(it) ?? "" : ""].joined(separator: " "))
        return words.allSatisfy { hay.contains($0) }
    }

    /// lower case, without apostrophes or accents, every other mark a space: for comparing what was typed with names
    static func loose(_ t: String) -> String {
        let folded = t.folding(options: [.caseInsensitive, .diacriticInsensitive], locale: nil)
        var out = ""
        for ch in folded {
            if "'\u{2019}\u{2018}`".contains(ch) { continue }
            out.append(ch.isLetter || ch.isNumber ? ch : " ")
        }
        return out.split(separator: " ").joined(separator: " ")
    }

    /// One section of results as a row of tiles that scrolls sideways, titled like the Home page's rows.
    /// With no shape given, each tile takes its own kind's (the recent row mixes films, songs and artists).
    /// search tiles are drawn at 0.6 of the Home page's size; names and row titles keep their size
    private static let k: CGFloat = 0.72 // 0.6, then 1.2 times larger
    private static func size(_ s: TileShape) -> CGSize { s == .poster ? CGSize(width: 130 * k, height: 195 * k) : CGSize(width: 140 * k, height: 140 * k) }

    @ViewBuilder private func carousel(_ title: String, _ items: [Item], _ shape: TileShape? = nil, cards: [Card] = [], cloud: Cloud? = nil,
                                       sub: @escaping (Item) -> String, tap: @escaping (Item) -> Void, clear: (() -> Void)? = nil,
                                       headTop: CGFloat = 10) -> some View {
        if !items.isEmpty || !cards.isEmpty || cloud != nil {
            let shown = Array(items.prefix(60))
            let tall = shape == .poster || shown.contains { (shape ?? Self.shapeOf($0)) == .poster }
            // nothing in the library's row has the words typed in its name: look past the library first
            // a tile matches when every word typed is in its name or its artist ("mona lisa dominic fike" is Dominic Fike's Mona Lisa)
            // apostrophes don't count ("cant" finds "can't") and other marks are spaces ("sig.carl" finds "sig.carlito")
            let words = Self.loose(term).split(separator: " ").map(String.init)
            let hit = { (it: Item) -> Bool in Self.fits(it, words) }
            // with the cloud in the row: the results that have every word typed first, then the cloud (and what it found),
            // then the looser ones. Nothing close puts the cloud first; everything close puts it last. ("2023": "2023 Summer", then the cloud)
            let close = cloud == nil ? shown : shown.filter(hit)
            let loose = cloud == nil ? [] : shown.filter { !hit($0) }
            HomeHeader(title, top: headTop) // results rows close together; the page before typing keeps more room
            // a row with names under its tiles keeps room for them; a row with only the cloud tile doesn't, so every row ends the same distance above the next
            let named = !shown.isEmpty || !cards.isEmpty || cloud != nil // the cloud tile has its "External" line
            HomeRow(height: Self.size(tall ? .poster : .square).height + (named ? 38 : 4), gap: 10) { // room for the low parts of g, y, p
                ForEach(close) { it in resultTile(it, shape, tap: tap, sub: sub, clear: clear) }
                cardTiles(cards)
                if let cloud { cloudTile(cloud, shape) }
                ForEach(loose) { it in resultTile(it, shape, tap: tap, sub: sub, clear: clear) }
            }
        }
    }

    @ViewBuilder private func resultTile(_ it: Item, _ shape: TileShape?, tap: @escaping (Item) -> Void, sub: @escaping (Item) -> String,
                                         clear: (() -> Void)?) -> some View {
        let s = shape ?? Self.shapeOf(it)
        let z = Self.size(s)
        Button { remember(); if clear == nil { opened(it) }; tap(it) } label: { // the recent row keeps its order
            VStack(alignment: s == .round ? .center : .leading, spacing: 0) {
                ZStack {
                    Color(hex: 0x18181c)
                    if it.type == "Book" { BookCover(it: it, w: z.width, radius: 0) } // its own cover, or the one inside the file
                    else if let u = s == .poster ? Pic.poster(it, h: 240) : Pic.thumb(it, 170) { Pic_(u, radius: 0) }
                    else { Text(String(it.title.prefix(1))).font(.q(18)).foregroundStyle(Color.pink) }
                }
                .frame(width: z.width, height: z.height)
                .clipShape(RoundedRectangle(cornerRadius: s == .round ? z.width / 2 : 8, style: .continuous))
                .modifier(SavedEdgeIf(on: it.type == "Audio", id: it.id, radius: s == .round ? z.width / 2 : 8))
                mark(it.title, size: 14).padding(.top, 5)
                Text(sub(it)).font(.q(10.5)).foregroundStyle(Color.dimText).lineLimit(1).padding(.top, 1)
            }
            .frame(width: z.width, alignment: s == .round ? .center : .leading)
            .opacity(it.type == "Audio" && !Net.playable(it) ? 0.35 : 1)
        }
        .buttonStyle(PressStyle())
        .heldMenu {
            if it.type == "Audio" { SongMenuItems(it: it) }
            if it.type == "Playlist" { PlaylistMenuItems(it: it) }
            if clear != nil { Button(role: .destructive) { forget(it) } label: { Label("Remove from recent", sym: "xmark") } }
        }
        .onAppear { if it.type == "Playlist" { PlaylistRights.shared.ask(it) } }
    }

    /// films and shows found past the library (Seerr), each with a small cloud
    @ViewBuilder private func cardTiles(_ cards: [Card]) -> some View {
        let z = Self.size(.poster)
        ForEach(cards) { c in
            Button { remember(); go(c.route) } label: {
                VStack(alignment: .leading, spacing: 0) {
                    ZStack {
                        Color(hex: 0x18181c)
                        if let u = c.img { Pic_(u, radius: 0) } else { Text(String(c.title.prefix(1))).font(.q(18)).foregroundStyle(Color.pink) }
                    }
                    .frame(width: z.width, height: z.height)
                    .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                    .overlay(alignment: .topTrailing) { CloudBadge().padding(4) }
                    mark(c.title, size: 14).padding(.top, 5)
                    Text(c.sub).font(.q(10.5)).foregroundStyle(Color.dimText).lineLimit(1).padding(.top, 1)
                }
                .frame(width: z.width, alignment: .leading)
            }
            .buttonStyle(PressStyle())
        }
    }

    /// the cloud at the end (or start) of a row, or placeholders the size of the tiles while it looks
    @ViewBuilder private func cloudTile(_ cloud: Cloud, _ shape: TileShape?) -> some View {
        let z = Self.size(shape ?? .square)
        if cloud.busy {
            ForEach(0..<4, id: \.self) { _ in
                VStack(alignment: .leading, spacing: 0) {
                    Skeleton(width: z.width, height: z.height, radius: 8)
                    Skeleton(width: z.width * 0.75, height: 12, radius: 5).padding(.top, 8)
                    Skeleton(width: z.width * 0.45, height: 9, radius: 4).padding(.top, 5)
                }
            }
        } else {
            // named like the tiles beside it, so its row lines up with the others
            VStack(alignment: .leading, spacing: 0) {
                CloudTile(w: z.width, h: z.height, done: cloud.done, soon: cloud.soon, action: cloud.tap)
                HStack(spacing: 5) {
                    Sym("server.rack", 12)
                    Text("External").font(.q(14)) // the size of the names beside it
                }
                .foregroundStyle(Color.pink).lineLimit(1).padding(.top, 5)
                .frame(maxWidth: .infinity) // centred under the tile
            }
            .frame(width: z.width, alignment: .leading)
        }
    }

    private static func shapeOf(_ it: Item) -> TileShape {
        switch it.type {
        case "Movie", "Series", "Book": return .poster
        case "MusicArtist": return .round
        default: return .square
        }
    }

    // MARK: Recent searches (what was opened from a search, newest first)

    private static let recentKey = "recentSearchItems"
    private static func loadRecent() -> [Item] {
        guard let d = UserDefaults.standard.data(forKey: recentKey), let l = try? JSONDecoder().decode([Item].self, from: d) else { return [] }
        return l
    }
    private func saveRecent() { if let d = try? JSONEncoder().encode(recentItems) { UserDefaults.standard.set(d, forKey: Self.recentKey) } }
    private func opened(_ it: Item) { recentItems = Array(([it] + recentItems.filter { $0.id != it.id }).prefix(20)); saveRecent() }
    private func forget(_ it: Item) { recentItems.removeAll { $0.id == it.id }; saveRecent() }

    private func recentSub(_ it: Item) -> String {
        switch it.type {
        case "Movie": return "Movie" + yr(it)
        case "Series": return "Show" + yr(it)
        case "MusicArtist": return "Artist"
        case "MusicAlbum": return it.albumArtist ?? "Album"
        case "Playlist": return "Playlist"
        case "Book": return Self.author(it) ?? "Book"
        default: return it.artistLine.isEmpty ? "Song" : it.artistLine
        }
    }

    private func openRecent(_ it: Item) {
        if it.type == "Audio" { focused = false; Scores.shared.markSearched(it.id); pm.playNow(it) }
        else { go(it.route) }
    }

    /// The three doors at the top of an empty search, each with what is behind it: posters of what is trending, covers of music
    /// picked for the person.
    private var discover: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("Discover").font(.q(20)).foregroundStyle(Color.pink).padding(.top, 8).padding(.bottom, 12)
            HStack(spacing: 10) {
                door("Movies", "film", 0xe0507a, 0x5a1c42, posters("m")) { focused = false; nav.go(.discover("movie")) }
                door("TV", "tv", 0x4f7be0, 0x1c2a62, posters("s")) { focused = false; nav.go(.discover("tv")) }
                door("Music", "music.note", 0x3fb58a, 0x124638, covers, square: true) { focused = false; nav.go(.discover("music")) }
            }
        }
        .padding(.horizontal, 28).padding(.bottom, 14) // the same inset as the rows' titles and tiles below
        .task { await findCovers() }
    }

    private func posters(_ t: String) -> [URL] {
        guard home?.ready == true, let secs = home?.sections else { return [] }
        var out: [URL] = []
        for s in secs { for x in s.items where x.t == t { if let u = Pic.tmdb(x.poster, "w154"), !out.contains(u) { out.append(u); if out.count == 3 { return out } } } }
        return out
    }

    private func findCovers() async {
        var l = await Task.detached(priority: .utility) { () -> [URL] in
            var out: [URL] = []
            for s in Plugin.savedSections()?.sections ?? [] {
                let found: [URL?] = switch s.items {
                case .songs(let x): x.map { $0.art }
                case .albums(let x): x.map { $0.artwork.flatMap { URL(string: $0) } }
                case .artists: []
                }
                for u in found { if let u, !out.contains(u) { out.append(u); if out.count == 3 { return out } } }
            }
            return out
        }.value
        if l.count < 3 { // Discover not opened yet: the newest albums
            var u: [URL] = []
            for a in (try? await Api.recent("MusicAlbum", limit: 6)) ?? [] { if let p = Pic.poster(a), !u.contains(p) { u.append(p) } }
            l = Array(u.prefix(3))
        }
        if l.count == 3, l != covers { covers = l; Mem.set("doors.music", l) }
    }

    /// Three pictures held like a hand of cards over the door's colour, its icon and name under them. Without pictures its icon stands there.
    private func door(_ name: String, _ icon: String, _ a: UInt32, _ b: UInt32, _ art: [URL], square: Bool = false, _ tap: @escaping () -> Void) -> some View {
        Button(action: tap) {
            ZStack(alignment: .bottomLeading) {
                LinearGradient(colors: [Color(hex: a), Color(hex: b)], startPoint: .topLeading, endPoint: .bottomTrailing)
                ZStack {
                    if art.count < 3 { Sym(icon, 36).foregroundStyle(.white.opacity(0.9)) }
                    else {
                        ForEach([1, 2, 0], id: \.self) { k in // the first in front, one leaning out on each side
                            let w: CGFloat = square ? (k == 0 ? 58 : 46) : (k == 0 ? 48 : 40)
                            let side: CGFloat = k == 1 ? -1 : k == 2 ? 1 : 0
                            Pic_(art[k], radius: 7)
                                .overlay(Color.black.opacity(k == 0 ? 0 : 0.22))
                                .frame(width: w, height: square ? w : w * 1.5)
                                .clipShape(RoundedRectangle(cornerRadius: 7, style: .continuous))
                                .shadow(color: .black.opacity(0.35), radius: 5, y: 2)
                                .rotationEffect(.degrees(11 * side)).offset(x: 27 * side, y: k == 0 ? 4 : 6)
                        }
                    }
                }
                .frame(maxWidth: .infinity).frame(height: 94).frame(maxHeight: .infinity, alignment: .top)
                // the colour comes up behind the name
                LinearGradient(stops: [.init(color: Color(hex: b).opacity(0), location: 0), .init(color: Color(hex: b).opacity(0.92), location: 0.55), .init(color: Color(hex: b), location: 1)],
                               startPoint: .top, endPoint: .bottom).frame(height: 62)
                HStack(spacing: 6) {
                    Sym(icon, 13)
                    Text(name).font(.q(16)).lineLimit(1)
                }
                .foregroundStyle(.white).padding(.leading, 11).padding(.trailing, 6).padding(.bottom, 10)
            }
            .frame(height: 136).clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
        }
        .buttonStyle(PressStyle()).accessibilityLabel("Discover " + name)
    }

    /// Under an empty search: the trending and popular rows (from the Home page's data)
    @ViewBuilder private var trending: some View {
        if let secs = home?.sections, home?.ready == true {
            ForEach(Array(secs.enumerated()), id: \.offset) { _, sec in
                let cards = sec.items.map { $0.card }
                if !cards.isEmpty {
                    HomeHeader(sec.title, top: 32)
                    HomeRow(height: HomeTile.rowH(HomeTile.small), gap: 10) { ForEach(cards) { c in HomeTile(card: c, width: HomeTile.small).simultaneousGesture(TapGesture().onEnded { focused = false }) } }
                }
            }
        }
    }

    private func h3(_ t: String) -> some View {
        Text(t.uppercased()).font(.q(11)).tracking(1.54).foregroundStyle(Color.dimText).padding(.top, 8).padding(.horizontal, 10).padding(.bottom, 4)
    }

    @ViewBuilder private func group<V: View>(_ title: String, _ items: [Item], _ build: @escaping (Item) -> V) -> some View {
        if !items.isEmpty {
            let n = expanded.contains(title) ? min(items.count, 40) : min(items.count, per)
            h3(title)
            ForEach(items.prefix(n)) { build($0) }
            if items.count > n { moreRow("Show \(items.count - n) more") { _ = expanded.insert(title) } }
        }
    }

    @ViewBuilder private var songGroup: some View {
        if !res.songs.isEmpty {
            let n = expanded.contains("Songs") ? min(res.songs.count, 40) : min(res.songs.count, per)
            h3("Songs")
            // the web's compact search rows (cover, title, artist) with a round dots button; held or dotted, the full song menu
            ForEach(0..<n, id: \.self) { i in
                let it = res.songs[i]
                HStack(spacing: 4) {
                    row(it, it.artistLine.isEmpty ? "Song" : it.artistLine) { remember(); focused = false; close {}; Scores.shared.markSearched(it.id); pm.playNow(it) }
                        .heldMenu { SongMenuItems(it: it) }
                    SongMenu(it: it) {
                        Icon(name: "moreV", size: 18, color: Color(hex: 0xcfcfcf)).frame(width: 34, height: 34).background(Color.surfaceHi, in: Circle())
                    }
                    .padding(.trailing, 6)
                }
            }
            if res.songs.count > n { moreRow("Show \(res.songs.count - n) more") { _ = expanded.insert("Songs") } }
        }
    }

    /// the web's "Show N more" row: full width, dark, pink words
    private func moreRow(_ t: String, _ tap: @escaping () -> Void) -> some View {
        Button(action: tap) {
            Text(t).font(.q(13)).foregroundStyle(Color.pink).frame(maxWidth: .infinity, alignment: .leading)
                .padding(.vertical, 7).padding(.horizontal, 14)
                .background(Color.surfaceHi, in: RoundedRectangle(cornerRadius: 10))
                .padding(.vertical, 4).contentShape(Rectangle())
        }.buttonStyle(PressStyle())
    }

    /// "Did you mean": the library name closest to what was typed
    private var dymRow: some View {
        Button { q = dym } label: {
            HStack(spacing: 12) {
                Text("?").font(.q(16)).foregroundStyle(Color.bg).frame(width: 38, height: 38).background(Color.pink, in: RoundedRectangle(cornerRadius: 8))
                Text("Did you mean “\(dym)”?").font(.q(16)).foregroundStyle(Color.pink).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.vertical, 6).padding(.horizontal, 8)
            .background(Color.surfaceHi, in: RoundedRectangle(cornerRadius: 12))
            .contentShape(Rectangle())
        }.buttonStyle(PressStyle())
    }

    /// one prediction row: a small picture (round for an artist), the name with what was typed picked out, and a line under it
    private func row(_ it: Item, _ sub: String, round: Bool = false, _ tap: @escaping () -> Void) -> some View {
        Button { remember(); tap() } label: {
            HStack(spacing: 12) {
                Group {
                    if let u = Pic.poster(it, h: 100) { Pic_(u, radius: round ? 19 : 8) } else { Color.surfaceHi.overlay(Text(String(it.title.prefix(1))).font(.q(16)).foregroundStyle(Color.pink)) }
                }
                .frame(width: 38, height: 38).clipShape(RoundedRectangle(cornerRadius: round ? 19 : 8, style: .continuous))
                VStack(alignment: .leading, spacing: 0) {
                    mark(it.title)
                    Text(sub).font(.q(12)).foregroundStyle(Color.dimText).lineLimit(1)
                }.frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.vertical, 6).padding(.horizontal, 8).contentShape(Rectangle())
        }.buttonStyle(PressStyle())
    }

    @ViewBuilder private func mark(_ name: String, size: CGFloat = 16) -> some View {
        if !term.isEmpty, let r = name.range(of: term, options: .caseInsensitive) {
            (Text(String(name[..<r.lowerBound])).foregroundStyle(Color(hex: 0xd4d4d4)) + Text(String(name[r])).foregroundStyle(Color.pink) + Text(String(name[r.upperBound...])).foregroundStyle(Color(hex: 0xd4d4d4))).font(.q(size)).lineLimit(1)
        } else {
            Text(name).font(.q(size)).foregroundStyle(Color(hex: 0xd4d4d4)).lineLimit(1)
        }
    }

    private func go(_ r: Route) { focused = false; nav.go(r) }

    private func cancel() {
        focused = false
        q = ""
    }

    /// leaves the box (search is a tab now: nothing to close), then does what was asked
    private func close(_ then: @escaping () -> Void) {
        focused = false
        then()
    }

    private func remember() {
        guard !term.isEmpty else { return }
        recent = Array(([term] + recent.filter { $0.lowercased() != term.lowercased() }).prefix(8))
        UserDefaults.standard.set(recent, forKey: "recentSearches")
    }

    /// One search per change of the box. The query is read once, so a slow answer for an old query cannot be
    /// shown for a new one: a cancelled run (the box changed again) stops before it writes anything.
    private func runSearch() async {
        let query = term
        guard !query.isEmpty else { res = SearchResults(); loading = false; dym = ""; answered = ""; return }
        if query == answered, !offline { return } // back from a page opened from here: everything stays where it was
        answered = ""
        // what is saved on this iPhone shows at once, before the server answers (on slow Wi-Fi that can take a while)
        // with what the last words found that still fits: typing on doesn't empty the page and fill it again
        let words = Self.loose(query).split(separator: " ").map(String.init)
        let mine = offline ? Self.localHits(query) : Self.localHits(query).joined(res.only { Self.fits($0, words) }).ranked(query)
        res = mine; error = ""; dym = ""
        order = mine.best(query)
        if offline { loading = false; return } // offline: only what is here
        loading = true
        try? await Task.sleep(nanoseconds: 250_000_000)
        if Task.isCancelled { return }
        defer { if !Task.isCancelled { loading = false } }
        do {
            // the library's own movies, shows, artists, albums, songs and playlists, searched on the server with nothing online (the web's /JellyUI/Find).
            // Jellyfin's own search is what the YouTube / SoundCloud plugin hooks into: it went online on every search. Those come only from the Discover › Music tile.
            struct Found: Decodable { var items: [Item]?; var fz: [String: Double]? }
            var q: [String: Any?] = ["q": query, "limit": 80]
            let plain = String(query.filter { !"\u{2019}\u{2018}'`".contains($0) })
            if plain != query { q["alt"] = plain } // "don't" also as "dont", as the web asks
            async let shelf = Self.findBooks(query)
            let f: Found? = try? await Api.get("/JellyUI/Find", q)
            let books = await shelf
            if Task.isCancelled { return }
            if f == nil, books.isEmpty { _ = try await Api.get("/JellyUI/Find", q) as Found } // says what went wrong
            let r = (f?.items ?? []).filter { !$0.isVirtual }
            if Task.isCancelled { return }
            func by(_ t: String) -> [Item] { r.filter { $0.type == t } }
            // what is showing stays exactly where it is: the server's other finds go in behind it, and rows it adds go under the ones there
            // (its finds in the web's order: the closest names, and the songs listened to)
            Task { await Scores.shared.loadScores() } // never waited for: the ones there now order these
            let slips = f?.fz ?? [:]
            let finds = SearchResults(movies: by("Movie"), shows: by("Series"), artists: by("MusicArtist"), albums: by("MusicAlbum"),
                                                songs: by("Audio"), playlists: by("Playlist"), books: books).ranked(query, slips: slips)
            let all = mine.joined(finds)
            order += finds.best(query, slips: slips).filter { !order.contains($0) }
            res = all
            error = ""; dym = ""
            if f != nil, all.total > 0 { answered = query }
            if res.total == 0 {
                struct Sug: Decodable { var suggestion: String? }
                let s: Sug? = try? await Api.get("/JellyUI/Suggest", ["q": query], quiet: true)
                if Task.isCancelled { return }
                dym = s?.suggestion ?? ""
            }
        } catch { if !Task.isCancelled && res.total == 0 { self.error = error.localizedDescription } }
    }

    /// Saved songs and downloaded films whose name (or a song's artist or album) holds every word typed.
    private static func localHits(_ query: String) -> SearchResults {
        let words = loose(query).split(separator: " ").map(String.init)
        guard !words.isEmpty else { return SearchResults() }
        func hit(_ text: String) -> Bool { let t = loose(text); return words.allSatisfy { t.contains($0) } }
        let songs = SongCache.shared.savedItems().filter { $0.type == "Audio" && hit([$0.title, $0.artistLine, $0.album ?? ""].joined(separator: " ")) }
        let films = VideoDownloads.shared.all.filter { $0.state == .done && $0.kind == "Movie" && hit($0.title) }
            .map { d -> Item in var it = Item(id: d.id, type: "Movie"); it.name = d.title; it.productionYear = d.year; return it }
        let books = BookStore.shared.books.values.filter { hit([$0.title, $0.author ?? ""].joined(separator: " ")) }.sorted { $0.title < $1.title }.map { Item(id: $0.id, name: $0.title, type: "Book") }
        return SearchResults(movies: films, songs: Array(Scores.shared.ranked(songs, query).prefix(30)), books: books)
    }

    // MARK: Books

    private static func author(_ it: Item) -> String? { BookStore.shared.books[it.id]?.author ?? it.people?.first { $0.type == "Author" }?.name }

    /// every book on the server, asked for at most every five minutes (the server's own search looks at titles only, and goes online)
    private static var shelf: (at: Date, all: [Item])?
    private static func findBooks(_ query: String) async -> [Item] {
        if shelf.map({ Date().timeIntervalSince($0.at) > 300 }) ?? true,
           let all = try? await Api.items(["Recursive": true, "IncludeItemTypes": "Book", "SortBy": "SortName", "Limit": 5000, "Fields": "Path,People", "EnableImageTypes": "Primary", "ImageTypeLimit": 1]) { shelf = (Date(), all.filter { $0.type == "Book" }) }
        let whole = loose(query), words = whole.split(separator: " ").map(String.init)
        guard !words.isEmpty else { return [] }
        func rel(_ it: Item) -> Int { let t = loose(it.title); return t == whole ? 3 : t.hasPrefix(whole) ? 2 : t.contains(whole) ? 1 : 0 }
        let found = (shelf?.all ?? []).filter { it in let t = loose([it.title, author(it) ?? ""].joined(separator: " ")); return words.allSatisfy { t.contains($0) } }
        return Array(found.enumerated().sorted { (rel($0.element), -$0.offset) > (rel($1.element), -$1.offset) }.map(\.element).prefix(60))
    }
}

// MARK: - Live TV

private func clock(_ d: String?) -> String {
    guard let d, let date = ISO8601DateFormatter.flexible(d) else { return "" }
    let f = DateFormatter(); f.timeStyle = .short; f.dateStyle = .none
    return f.string(from: date)
}

private let heartPath = "M12 20.2C5.6 15.7 3 12.5 3 8.9A4.9 4.9 0 0 1 12 6.2A4.9 4.9 0 0 1 21 8.9C21 12.5 18.4 15.7 12 20.2z"

/// A channel card (the web's .chc): its number large on a dark panel with a LIVE tag, then name, what is on, the times and a progress bar.
struct ChannelCard: View {
    let c: Item
    let fav: Bool
    var onFav: (Item) -> Void
    var onOpen: (Item) -> Void

    var body: some View {
        var pct: Double = 0
        var np = "No guide data"
        var range = ""
        if let cp = c.currentProgram, let s = ISO8601DateFormatter.flexible(cp.startDate ?? ""), let e = ISO8601DateFormatter.flexible(cp.endDate ?? ""), e > s {
            pct = max(0, min(100, Date().timeIntervalSince(s) / e.timeIntervalSince(s) * 100))
            np = cp.name ?? ""
            range = "\(clock(cp.startDate)) – \(clock(cp.endDate))"
        }
        return ZStack(alignment: .topTrailing) {
            Button { onOpen(c) } label: {
                VStack(spacing: 0) {
                    ZStack(alignment: .topLeading) {
                        LinearGradient(colors: [Color(hex: 0x222228), Color(hex: 0x121216)], startPoint: .topLeading, endPoint: .bottomTrailing)
                        Text(c.number ?? "").font(.q(46)).foregroundStyle(Color(hex: 0x31313a)).frame(maxWidth: .infinity, maxHeight: .infinity)
                        Text("LIVE").font(.q(10)).tracking(1.2).foregroundStyle(.white).padding(.horizontal, 6).frame(height: 15)
                            .background(Color(hex: 0xe0344a), in: RoundedRectangle(cornerRadius: 6)).padding(8)
                    }.frame(height: 106)
                    VStack(alignment: .leading, spacing: 0) {
                        Text(c.title).font(.q(15)).foregroundStyle(Color(hex: 0xf2f2f2))
                        Text(np).font(.q(13)).foregroundStyle(Color.midText).lineLimit(1)
                        if !range.isEmpty { Text(range).font(.q(11)).foregroundStyle(Color.dimText) }
                        ZStack(alignment: .leading) {
                            Capsule().fill(Color.white.opacity(0.15))
                            Rectangle().fill(Color.pink).scaleEffect(x: max(pct / 100, 0.001), anchor: .leading)
                        }
                        .frame(height: 6).clipShape(Capsule()).padding(.top, 10)
                    }
                    .padding(.top, 10).padding(.horizontal, 12).padding(.bottom, 12).frame(maxWidth: .infinity, alignment: .leading)
                }
                .frame(width: 220).background(Color(hex: 0x16161a)).clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            }.buttonStyle(PressStyle())
            Button { onFav(c) } label: {
                SVGPath(d: heartPath).fill(fav ? Color.pink : .clear)
                    .overlay(SVGPath(d: heartPath).stroke(fav ? Color.pink : Color(hex: 0xf2f2f2), style: StrokeStyle(lineWidth: 2, lineJoin: .round)))
                    .frame(width: 18, height: 18).frame(width: 32, height: 32).background(Color.black.opacity(0.55), in: Circle())
            }.buttonStyle(.plain).padding(6)
        }
        .frame(width: 220)
    }
}

extension Api {
    static func channels(withProgram: Bool) async -> [Item] {
        ((try? await get("/LiveTv/Channels", ["userId": uid, "addCurrentProgram": withProgram ? true : nil, "enableUserData": true, "SortBy": "SortName", "Limit": 5000]) as ItemsResult)?.items) ?? []
    }
}

struct LiveScreen: View {
    @Environment(Nav.self) private var nav
    @State private var chans: [Item] = []
    @State private var loaded = false
    @State private var filter = ""
    @State private var pageNo = 1
    @State private var favs: [String: Bool] = [:]
    @State private var recents: [String] = UserDefaults.standard.stringArray(forKey: "recents") ?? []

    private let LPAGE = 48

    private func isFav(_ c: Item) -> Bool { favs[c.id] ?? (c.userData?.isFavorite ?? false) }
    /// the searchable words of each channel, made once when the list loads (not per keystroke)
    @State private var wordsById: [String: String] = [:]
    private static func searchWords(_ c: Item) -> String {
        ((c.title + " " + (c.number ?? "")).lowercased()).replacingOccurrences(of: "[^a-z0-9]+", with: " ", options: .regularExpression).trimmingCharacters(in: .whitespaces)
    }
    private func words(_ c: Item) -> String { wordsById[c.id] ?? LiveScreen.searchWords(c) }
    private func setChannels(_ list: [Item]) {
        chans = list
        wordsById = Dictionary(list.map { ($0.id, LiveScreen.searchWords($0)) }, uniquingKeysWith: { a, _ in a })
    }

    var body: some View {
        let toks = filter.lowercased().replacingOccurrences(of: "[^a-z0-9]+", with: " ", options: .regularExpression).split(separator: " ").map(String.init)
        let list = toks.isEmpty ? chans : chans.filter { c in let w = " " + words(c); return toks.allSatisfy { w.contains(" " + $0) || w.contains($0) } }
        let pages = max(1, Int(ceil(Double(list.count) / Double(LPAGE))))
        let cur = min(pageNo, pages)
        let page = Array(list.dropFirst((cur - 1) * LPAGE).prefix(LPAGE))
        let favList = chans.filter(isFav)
        let byId = Dictionary(chans.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        let recList = recents.compactMap { byId[$0] }

        Page(refresh: { await load() }) {
            PageTitle(text: "Live TV")
            TextField("", text: $filter, prompt: Text("Filter channels (e.g. uk bbc)").foregroundStyle(Color(hex: 0x6f6262)))
                .font(.q(16)).foregroundStyle(Color.pink).textInputAutocapitalization(.never).autocorrectionDisabled()
                .padding(.horizontal, 18).frame(height: 42).background(Color.surfaceHi, in: Capsule())
                .padding(.horizontal, 16).padding(.top, 10)
                .onChange(of: filter) { _, _ in pageNo = 1 }
            if chans.isEmpty {
                if !loaded { ProgressView().tint(Color.dimText).frame(maxWidth: .infinity).padding(24) }
                else { Note("No channels found. Add a tuner or an M3U playlist under Dashboard → Live TV, then come back.") }
            } else {
                if toks.isEmpty {
                    H2("Favorited channels")
                    if favList.isEmpty { Text("No favorited channels yet. Tap the heart on any channel to add it here.").font(.q(14)).foregroundStyle(Color.dimText).padding(.horizontal, 16).padding(.top, 12) }
                    else { chRow(favList) }
                    if !recList.isEmpty { H2("Recently watched channels").padding(.top, -2); chRow(recList) }
                }
                H2(toks.isEmpty ? "All channels · \(chans.count)" : "Channels · \(list.count)").padding(.top, -2)
                Pager(cur: cur, total: pages) { pageNo = $0 }
                FlowWrap(spacing: 12) {
                    ForEach(page) { c in ChannelCard(c: c, fav: isFav(c), onFav: toggle, onOpen: open) }
                }.padding(.horizontal, 16).padding(.top, 12)
                if page.isEmpty { Text("No channels match").font(.q(16)).foregroundStyle(Color.dimText).padding(.top, 30).frame(maxWidth: .infinity) }
            }
        }
        .task { await load() }
    }

    private func chRow(_ items: [Item]) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            LazyHStack(spacing: 12) { ForEach(items) { c in ChannelCard(c: c, fav: isFav(c), onFav: toggle, onOpen: open) } }
                .padding(.horizontal, 11).padding(.vertical, 6)
        }.padding(.top, 6)
    }

    private func toggle(_ c: Item) {
        let on = !isFav(c)
        favs[c.id] = on
        Task { if await !Api.setFavourite(c.id, on), favs[c.id] == on { favs[c.id] = !on } }
    }

    private func open(_ c: Item) {
        recents = Array(([c.id] + recents.filter { $0 != c.id }).prefix(12))
        UserDefaults.standard.set(recents, forKey: "recents")
        nav.play = PlayRequest(itemId: c.id, live: true)
    }

    private func load() async {
        setChannels(await Api.channels(withProgram: false))
        loaded = true
        let withProg = await Api.channels(withProgram: true)
        if !withProg.isEmpty { setChannels(withProg) }
    }
}


/// the blue saved edge, on song tiles only
private struct SavedEdgeIf: ViewModifier {
    let on: Bool
    let id: String
    var radius: CGFloat = 8 // the tile's own corners
    func body(content: Content) -> some View {
        if on { content.savedEdge(id, radius: radius) } else { content }
    }
}

// MARK: - Discover: one kind

/// Discover › Movies or TV: the server's rows for that kind only (GET /JellyUI/Discover/{movie|tv}). Nearing the end of a
/// row asks for the next page, which holds the next 20 of every row. An older server: Home's mixed rows, sorted out here.
struct DiscoverScreen: View {
    let kind: String
    private struct Row: Identifiable { var id: String; var title: String; var cards: [Card] }
    @State private var rows: [Row]?
    @State private var failed = false
    @State private var page = 1
    @State private var loadingMore = false
    @State private var ended = false
    private var path: String { kind == "tv" ? "tv" : "movie" }

    init(kind: String) {
        self.kind = kind
        // what the server said last time, shown at once while it is asked again
        let old: [HomeSection]? = Mem.stale("disc." + kind) ?? (Api.saved("/JellyUI/Discover/" + (kind == "tv" ? "tv" : "movie"), ["page": 1]) as DiscoverData?)?.sections
        let r = Self.rows(old, kind)
        _rows = State(initialValue: r.isEmpty ? nil : r)
    }

    var body: some View {
        Page(refresh: { await load() }) {
            PageTitle(text: kind == "tv" ? "TV Discovery" : "Movie Discovery")
            if let rows {
                if rows.isEmpty {
                    Note(kind == "tv" ? "No shows to discover right now." : "No films to discover right now.").padding(.horizontal, 12).padding(.top, 20)
                }
                ForEach(rows) { r in
                    HomeHeader(r.title)
                    HomeRow(height: HomeTile.rowH(HomeTile.small), gap: 10) {
                        ForEach(r.cards) { c in
                            HomeTile(card: c, width: HomeTile.small)
                                .onAppear { if c.id == r.cards.suffix(6).first?.id { Task { await more() } } }
                        }
                    }
                }
            } else {
                LoadGate(failed: failed, retry: { await load() }) {
                    VStack(alignment: .leading, spacing: 0) {
                        ForEach(0..<3, id: \.self) { _ in
                            Skeleton(width: 160, height: 26, radius: 8).padding(.leading, 28).padding(.top, 36)
                            HRowSkeleton(height: Tile.rowH, width: 150, pad: 28).padding(.vertical, 6)
                        }
                    }
                }
            }
            Color.clear.frame(height: 140)
        }
        .task { await load() }
    }

    private static func rows(_ sections: [HomeSection]?, _ kind: String) -> [Row] {
        let t: Character = kind == "tv" ? "s" : "m"
        return (sections ?? []).compactMap { s in
            var seen = Set<String>()
            let cards = s.items.map(\.card).filter { $0.t == t && seen.insert($0.id).inserted }
            return cards.isEmpty ? nil : Row(id: s.id ?? s.title, title: s.title, cards: cards)
        }
    }

    private func load() async {
        failed = false
        do {
            let d = try await Plugin.discover(path)
            let fresh = Self.rows(d.sections, kind)
            if !fresh.isEmpty { Mem.set("disc." + kind, d.sections ?? []) }
            // coming back to the page keeps the further pages already loaded, unless the first page changed
            let same = rows.map { old in old.count == fresh.count && zip(old, fresh).allSatisfy { $0.id == $1.id && $0.cards.map(\.id).starts(with: $1.cards.map(\.id)) } } ?? false
            if !same { rows = fresh; page = 1 }
            ended = d.ready == false
        } catch let e as ApiError where e.status == 404 {
            guard let h = await Plugin.home() else { failed = rows == nil; return }
            rows = Self.rows(h.sections, kind); ended = true
        } catch { if !Task.isCancelled { failed = rows == nil } }
    }

    /// The next 20 of every row, added to each row's end.
    private func more() async {
        guard !loadingMore, !ended, page < 50, Net.shared.online, let start = rows else { return }
        loadingMore = true
        defer { loadingMore = false }
        guard let d = try? await Plugin.discover(path, page: page + 1) else { return }
        guard var now = rows, now.map(\.id) == start.map(\.id) else { return } // refreshed meanwhile
        var added = false
        for n in Self.rows(d.sections, kind) {
            guard let i = now.firstIndex(where: { $0.id == n.id }) else { continue }
            let have = Set(now[i].cards.map(\.id))
            let new = n.cards.filter { !have.contains($0.id) }
            if !new.isEmpty { now[i].cards += new; added = true }
        }
        page += 1
        if added { rows = now } else { ended = true }
    }
}

/// One kind's finds past the library: all fetched so far, how many are shown (10 more per tap), the next page to ask for.
private struct Disc<T: Identifiable> where T.ID == String {
    var term = ""
    var pool: [T] = []
    var shown = 0
    var page = 0
    var busy = false
    var done = false
    var visible: [T] { Array(pool.prefix(shown)) }
}

private struct Cloud {
    var busy: Bool
    var done: Bool
    var soon: Bool
    var tap: () -> Void
}

/// The tile at the end of a row that looks past the library: a cloud, the size of the row's tiles.
private struct CloudTile: View {
    let w: CGFloat
    let h: CGFloat
    let done: Bool
    let soon: Bool
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            VStack(alignment: .leading, spacing: 0) {
                ZStack {
                    RoundedRectangle(cornerRadius: 8, style: .continuous).fill(Color(hex: 0x16161a))
                    RoundedRectangle(cornerRadius: 8, style: .continuous).strokeBorder(Color.white.opacity(0.09), style: StrokeStyle(lineWidth: 1.5, dash: [5, 4]))
                    // the cloud, with a plus inside it while there is more to ask for
                    let ink = done || soon ? Color.dimText : Color.pink
                    ZStack {
                        SVGPath(d: CLOUD_D).stroke(ink, style: StrokeStyle(lineWidth: 1.5, lineCap: .round, lineJoin: .round))
                        if !done && !soon { SVGPath(d: "M12 10.4v4.4M9.8 12.6h4.4").stroke(ink, style: StrokeStyle(lineWidth: 1.5, lineCap: .round)) }
                    }
                    .frame(width: min(w, h) * 0.55, height: min(w, h) * 0.55)
                }
                .frame(width: w, height: h)
                // no caption: only a finished or not-yet-working tile says so, inside it
                .overlay(alignment: .bottom) {
                    if done || soon { Text(soon ? "Coming soon" : "Nothing more").font(.q(10)).foregroundStyle(Color.dimText).padding(.bottom, 6) }
                }
            }
            .frame(width: w, alignment: .leading)
        }
        .buttonStyle(PressStyle()).disabled(done || soon)
    }
}

/// the little cloud on a tile that is not in the library yet
private struct CloudBadge: View {
    var body: some View {
        SVGPath(d: CLOUD_D).stroke(.white, style: StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))
            .frame(width: 10, height: 10).padding(3)
            .background(Color.black.opacity(0.55), in: Circle())
    }
}

/// a rounded cloud, drawn as a line (24 x 24)
private let CLOUD_D = "M7 18.5h10.5a4 4 0 0 0 .6-7.95A5.5 5.5 0 0 0 7.4 9.1 4.75 4.75 0 0 0 7 18.5z"
