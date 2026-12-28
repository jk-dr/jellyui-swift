import SwiftUI
import UIKit

// MARK: - Insets

enum Insets {
    static var window: UIWindow? {
        UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.windows.first(where: { $0.isKeyWindow }) }.first
    }
    /// the upright phone's margins (status bar, home indicator), measured by the root view. They were read from the window
    /// while a page was being laid out, which made the system lay the page out again inside itself ("cycle detected").
    /// The last measured ones are kept, so the first page of a launch is right at once.
    @Observable final class Margins {
        static let shared = Margins()
        var top: CGFloat = 62
        var bottom: CGFloat = 34
        private init() {
            if let v = UserDefaults.standard.array(forKey: "margins") as? [Double], v.count == 2 { top = v[0]; bottom = v[1] }
        }
        /// sideways (a film) or with the keyboard up the numbers mean something else: they are left as they were
        func measured(_ e: EdgeInsets) {
            guard e.top > 15, e.bottom < 60, e.top != top || e.bottom != bottom else { return }
            top = e.top; bottom = e.bottom
            UserDefaults.standard.set([Double(top), Double(bottom)], forKey: "margins")
        }
    }
    static var top: CGFloat { Margins.shared.top }
    /// the MONARTH bar under the status bar, on every page
    static let head: CGFloat = 50
    static var bottom: CGFloat {
        let s = UIScreen.main.bounds.size
        return s.width > s.height ? 21 : Margins.shared.bottom // sideways the home indicator takes 21
    }
    static let mini: CGFloat = 88 // the floating player bar (one row, no progress) and its gap
    /// the native tab bar's height above the home indicator (iOS 26 floating glass bar)
    static let bar: CGFloat = 56
}

// MARK: - Navigation

enum Route: Hashable {
    case movie(String)
    case show(String)
    case album(String)
    case playlist(String)
    case artist(String)
    case genre(String)
    case service(String)
    case shelf(LibKind, String) // one category of the films or shows library (Shelves.swift), or all of it by name
    case photos(String) // a library with no section of its own (books, photos), or a folder in one
    case book(String)
    case settings
    case settingsPage(SettingsPage) // one of its pages
    case server(ServerPage) // the server's dashboard, for administrators
    case discoverArtist(Int) // Discover › Music: an artist not in the library, by Deezer id
    case discoverAlbum(Int) // Discover › Music: an album not in the library, by Deezer id
    case discover(String) // "movie" or "tv": the trending and popular rows for one kind; "music": songs not in the library yet
    case library(Lib) // a library's page opened from Home (slides in like any page)
}

/// What to play in the video player: a library item, or an on-demand title by its TMDB id.
struct PlayRequest: Identifiable, Hashable {
    var itemId: String?
    var tmdb: String?
    var live = false
    var id: String { itemId ?? ("tmdb-" + (tmdb ?? "")) }
}

/// The three native tabs. The web's "Libraries" menu becomes one tab whose page title switches library.
enum RootTab: Hashable { case home, libraries, search, settings }

enum Lib: String, CaseIterable, Hashable {
    case shows, movies, music, live, downloads
    var title: String {
        switch self { case .shows: "TV Shows"; case .movies: "Movies"; case .music: "Music"; case .live: "Live TV"; case .downloads: "Downloads" }
    }
    var icon: String {
        switch self { case .shows: "play.rectangle"; case .movies: "film"; case .music: "music.note"; case .live: "tv"; case .downloads: "arrow.down.circle" }
    }
    static func titled(_ s: String) -> Lib? { allCases.first { $0.title == s } }
}

@Observable
final class Nav {
    var tab: RootTab = .home
    var lib: Lib = Lib(rawValue: UserDefaults.standard.string(forKey: "nav.lib") ?? "") ?? .music {
        didSet { UserDefaults.standard.set(lib.rawValue, forKey: "nav.lib") }
    }
    /// the library open in the Libraries tab when it is one with no section of its own (books, home videos…), by id: it is the
    /// tab's first page like any other library, so tapping Libraries again stays in it
    var other: String? = UserDefaults.standard.string(forKey: "nav.other") {
        didSet { UserDefaults.standard.set(other, forKey: "nav.other") }
    }
    var paths: [RootTab: [Route]] = [.home: [], .libraries: [], .search: [], .settings: []]
    var play: PlayRequest?
    /// the photo viewer, and the book being read: both over everything, like a film
    var photos: PhotoShow?
    var reading: SavedBook?

    /// the open tab's stack
    var path: [Route] {
        get { paths[tab] ?? [] }
        set { paths[tab] = newValue }
    }

    /// pages opened from a tile: they grow out of it (and shrink back into it on a swipe down) instead of sliding in
    var zoomed: Set<Route> = []
    /// which tile each page was opened from (a title can be in two rows at once): the page grows out of that one
    var zoomFrom: [Route: String] = [:]
    /// what the tile already showed (its name and picture): the page's loading state draws them instead of grey blocks
    struct Seed { var title: String; var img: URL? }
    @ObservationIgnored var seeds: [Route: Seed] = [:]
    /// a page's own colour (a genre's), which the header takes on while that page is on top
    var tints: [Route: Color] = [:]
    func open(_ r: Route, title: String? = nil, img: URL? = nil, row: String = "") {
        switch r { case .movie, .show, .album, .playlist, .discoverAlbum, .discoverArtist, .genre: zoomed.insert(r); zoomFrom[r] = "\(r)|\(row)"; default: break }
        if let title { seeds[r] = Seed(title: title, img: img) }
        // a second tap while the first page is still opening is dropped: its page waited for the first to finish, then tried to
        // grow out of a tile that was no longer on screen, which crashed the app
        guard Date().timeIntervalSince(openedAt) > 0.6 else { return }
        openedAt = Date()
        go(r)
    }
    @ObservationIgnored private var openedAt = Date.distantPast
    /// Waits out a page that is just opening from its tile, so new data doesn't replace the tile under it.
    @MainActor func settled() async {
        while true {
            let left = 0.7 - Date().timeIntervalSince(openedAt)
            if left <= 0 { return }
            try? await Task.sleep(nanoseconds: UInt64(left * 1e9))
        }
    }

    func go(_ r: Route) {
        FrameMonitor.event("go", String(describing: r))
        if r == .settings { tab = .settings; paths[.settings] = []; return }
        if path.last == r { return } // already on it
        path.append(r)
    }
    /// open a library in the Libraries tab, at its root
    func root(_ l: Lib) { FrameMonitor.event("lib", l.rawValue); lib = l; other = nil; paths[.libraries] = []; tab = .libraries }
    /// the same for a library with no section of its own
    func root(other id: String) { FrameMonitor.event("lib", "other"); other = id; paths[.libraries] = []; tab = .libraries }
    func back() { if !path.isEmpty { path.removeLast() } }
}

extension Item {
    var route: Route {
        switch type {
        case "Movie": return .movie(id)
        case "Series": return .show(id)
        case "Episode": return .show(seriesId ?? id)
        case "MusicAlbum": return .album(id)
        case "Playlist": return .playlist(id)
        case "Audio": return .album(albumId ?? id)
        case "MusicArtist": return .artist(id)
        case "Book": return .book(id)
        default: return .photos(id)
        }
    }
}

// MARK: - The shell: native glass tab bar, header, back, player bar

struct RootView: View {
    @Environment(PlayerModel.self) private var player
    @State private var nav = Nav()
    @State private var net = Net.shared

    var body: some View {
        @Bindable var p = player
        @Bindable var n = nav
        ZStack {
            Color.bg.ignoresSafeArea()
            Color.clear.ignoresSafeArea(.keyboard).onGeometryChange(for: EdgeInsets.self) { $0.safeAreaInsets } action: { Insets.Margins.shared.measured($0) }
                .allowsHitTesting(false).accessibilityHidden(true)
            // coming back to Home from another tab keeps the page left open there (a genre, a film…); tapping Home while
            // already on it goes back to the Home page itself
            TabView(selection: Binding(get: { n.tab }, set: { t in
                if t == .home && n.tab == .home { n.paths[.home] = [] }
                if t == .settings && n.tab == .settings { n.paths[.settings] = [] } // Settings again: back to its first page
                n.tab = t
            })) {
                Tab("Home", image: "ic.home", value: RootTab.home) {
                    TabStack(tab: .home) { HomeScreen() } // offline: the same pages, with what isn't on the phone greyed out
                }
                Tab("Libraries", image: "ic.libraries", value: RootTab.libraries) {
                    // offline, a library that needs the server shows the offline page (Downloads still opens from its menu)
                    TabStack(tab: .libraries) { LibraryRoot() }
                }
                Tab("Search", image: "ic.search", value: RootTab.search) {
                    TabStack(tab: .search) { SearchScreen() }
                }
                Tab("Settings", image: "ic.settings", value: RootTab.settings) {
                    TabStack(tab: .settings) { SettingsScreen() }
                }
            }
            .tint(Color.pink)
            // under the full screen its moving parts stop, and VoiceOver leaves it alone. (It isn't hidden: its glass bars then had
            // to be built again as the full screen closed, and the slide stuttered.)
            .environment(\.still, p.covered)
            .accessibilityHidden(p.covered)
        }
        // the lyrics' font, drawn once (unseen) at launch, so the first full-screen open isn't the one that loads it
        .background { Text("Aa").font(.lato(30)).opacity(0.01).frame(width: 1, height: 1).allowsHitTesting(false).accessibilityHidden(true) }
        .overlay { if p.showFull, !Away.shared.bare { NowPlaying().ignoresSafeArea() } }
        .overlay { NotificationsLayer() }
        .overlay {
            ZStack {
                if let s = n.photos { PhotoViewer(show: s) { n.photos = nil }.id(s.id).transition(.opacity) }
                if let b = n.reading { BookReader(saved: b) { n.reading = nil }.id(b.id).transition(.opacity) }
            }
            .ignoresSafeArea().animation(.easeInOut(duration: 0.22), value: n.photos?.id).animation(.easeInOut(duration: 0.22), value: n.reading?.id)
        }
        // the film or episode: over everything, faded in (not slid up from the bottom), and the screen turns sideways at once,
        // so opening and leaving it is one movement instead of a slide followed by a rotation
        .overlay {
            if let r = n.play {
                VideoScreen(request: r).id(r.id).ignoresSafeArea().transition(.opacity).zIndex(20)
            }
        }
        .animation(.easeInOut(duration: 0.25), value: n.play?.id)
        .environment(nav)
        .modifier(ConfirmHost())
        .overlay { ZStack { ToastLayer(); InviteNote() } }
        .sheet(item: Binding(get: { PlaylistEditor.shared.target }, set: { PlaylistEditor.shared.target = $0 })) { PlaylistSheet(target: $0) }
        .sheet(item: Binding(get: { SongEq.shared.song }, set: { SongEq.shared.song = $0 })) { SongEqSheet(it: $0).environment(player).environment(nav) }
        .modifier(JoinHost())
        .sheet(isPresented: Binding(get: { Invite.shared.open }, set: { Invite.shared.open = $0 })) { InviteSheet() }
        .sheet(item: Binding(get: { Editor.shared.target }, set: { Editor.shared.target = $0 })) { EditScreen(id: $0.id) }
        .task { PlayerModel.shared.restore() } // the player bar as it was left
        .task(id: net.online) { if net.online { EqSync.shared.sync(); await Mixes.look(); await Invite.shared.look(); await SongCache.shared.repairMissing() } }
        #if DEBUG
        .task { await Tour.apply(nav: nav, player: player) }
        #endif
    }
}


/// One tab: its own navigation stack, the header and Back pill over it, and the player bar above the tab bar.
private struct TabStack<Root: View>: View {
    let tab: RootTab
    @ViewBuilder var root: () -> Root
    @Environment(Nav.self) private var nav
    @Namespace private var zoomNS

    var body: some View {
        let path = Binding<[Route]>(get: { nav.paths[tab] ?? [] }, set: { nav.paths[tab] = $0 })
        NavigationStack(path: path) {
            root()
                .environment(\.rootPage, true)
                .toolbar(.hidden, for: .navigationBar)
                .navigationDestination(for: Route.self) { r in
                    if nav.zoomed.contains(r) {
                        Destination(route: r).toolbar(.hidden, for: .navigationBar)
                            .environment(\.closeOnPull, CloseAction { nav.back() })
                            .navigationTransition(.zoom(sourceID: nav.zoomFrom[r] ?? "\(r)|", in: zoomNS))
                    } else {
                        Destination(route: r).toolbar(.hidden, for: .navigationBar)
                    }
                }
        }
        .environment(\.zoomNS, zoomNS)
        .overlay(alignment: .top) { TabHeader(tab: tab) }
        .overlay(alignment: .bottom) { MiniSlot() } // pages make their own room for it (PageEnd)
    }
}

/// The Back pill of one tab (search is its own tab now, so there is no bar along the top).
/// Only this reads the tab's stack, so a push does not redraw the tab's page.
private struct TabHeader: View {
    let tab: RootTab
    @Environment(Nav.self) private var nav
    /// on Home: the library a page was opened from (the last library page in the stack), else Home
    /// the Libraries tab: one of its own sections, or another library (home videos, books…) opened as a page
    private var libPlace: LibrarySwitcher.Place {
        if let id = nav.other { return .other(id, LibrarySwitcher.others().first { $0.id == id }?.title ?? "Library") }
        return .lib(nav.lib)
    }
    private var homePlace: LibrarySwitcher.Place {
        for r in (nav.paths[.home] ?? []).reversed() { if case .library(let l) = r { return .lib(l) } }
        return .home
    }
    var body: some View {
        // a library's own page (Movies, Music…) is a place, not a step: no back button (the switcher and the Home tab lead out)
        let path = nav.paths[tab] ?? []
        let pushed: Bool = {
            guard let last = path.last else { return false }
            if case .library = last { return false }
            return true
        }()
        // fixed over every page: the status bar's band, then MONARTH (with the back button before it on a pushed page),
        // the library switcher in the middle on a library's own page, and the notifications bell on the right
        VStack(spacing: 0) {
            HStack(spacing: 6) {
                if pushed {
                    Button { nav.back() } label: {
                        Icon(name: "back", size: 18, color: .pink).frame(width: 36, height: 36)
                            .background(Color(hex: 0x1a1a1c), in: Circle()).overlay(Circle().stroke(Color(hex: 0x2a2a2d), lineWidth: 1))
                    }
                    .buttonStyle(.plain).accessibilityLabel("Back")
                    .transition(.move(edge: .leading).combined(with: .opacity))
                }
                // the Monarth logo on every page, after the back button on a pushed one
                MonarthLogo().frame(width: 32, height: 32).padding(.leading, pushed ? 4 : 0)
                    .accessibilityLabel("Monarth").accessibilityAddTraits(.isHeader)
                Spacer(minLength: 0)
                BellButton()
            }
            .overlay {
                // where you are, on every page of Home and of the Libraries tab (a film, an album... opened from a library keeps its name)
                Group {
                    if tab == .libraries { LibrarySwitcher(place: libPlace, size: 19) }
                    else if tab == .home { LibrarySwitcher(place: homePlace, size: 19) }
                }
                .padding(.horizontal, pushed ? 80 : 40) // a long library name stops short of the logo
            }
            .padding(.leading, pushed ? 12 : 20).padding(.trailing, 12)
            .frame(height: Insets.head)
            .background {
                if let t = (nav.paths[tab] ?? []).last.flatMap({ nav.tints[$0] }) {
                    // the page's colour wash, drawn exactly as the page draws it, so the two meet without a line; the
                    // plain background fades into it from the top, so the logo and buttons stay readable
                    // (sized by the plain backing, the header's own size: the wash is taller and is cut to it. In a ZStack the
                    // wash made the backing three quarters of the screen tall, a black block over the page)
                    Color.bg
                        .overlay(alignment: .top) { PageTint(color: t).frame(height: UIScreen.main.bounds.height * 0.75).allowsHitTesting(false) }
                        .overlay { LinearGradient(colors: [Color.bg, Color.bg.opacity(0)], startPoint: .top, endPoint: .bottom) }
                        .clipped()
                        // clipping hides the taller wash but doesn't stop it catching touches: only the header itself takes them
                        .contentShape(Rectangle())
                        .ignoresSafeArea(edges: .top)
                } else {
                    Color.bg.ignoresSafeArea(edges: .top)
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .top)
        .animation(.easeOut(duration: 0.2), value: pushed)
    }
}

/// The Monarth mark (the app's logo), loaded once.
struct MonarthLogo: View {
    private static let img = UIImage(contentsOfFile: Bundle.main.path(forResource: "logo", ofType: "png") ?? "")
    var body: some View {
        if let i = Self.img { Image(uiImage: i).resizable().interpolation(.high).scaledToFit() }
        else { Text("MONARTH").font(.custom("MuktaMahee-Bold", size: 15)).foregroundStyle(Color.pink) }
    }
}

/// The room after a page's last row: more while the player bar floats over the bottom, so the last rows can be scrolled clear of it.
struct PageEnd: View {
    @Environment(PlayerModel.self) private var player
    var body: some View { Color.clear.frame(height: player.current != nil ? 16 + Insets.mini : 16) }
}

/// The player bar. Its own view, so a song change does not redraw the tab's page.
private struct MiniSlot: View {
    @Environment(PlayerModel.self) private var player
    var body: some View {
        if player.current != nil, !Away.shared.bare { MiniPlayer().padding(.bottom, 6) }
    }
}

private struct Destination: View {
    let route: Route
    var body: some View {
        switch route {
        case .movie(let id): DetailScreen(id: id, show: false)
        case .show(let id): DetailScreen(id: id, show: true)
        case .album(let id): ListScreen(id: id, kind: .album)
        case .playlist(let id): ListScreen(id: id, kind: .playlist)
        case .artist(let id): ArtistScreen(id: id)
        case .genre(let id): CollectionScreen(id: id, service: false)
        case .service(let id): CollectionScreen(id: id, service: true)
        case .shelf(let k, let id): ShelfScreen(kind: k, id: id)
        case .photos(let id): OtherLibrary(id: id).id(id) // one library swapped for another in the switcher is a new page
        case .book(let id): BookScreen(id: id).id(id)
        case .settings: SettingsScreen()
        case .settingsPage(let p): SettingsPageScreen(page: p)
        case .server(let p): ServerScreen(page: p)
        case .discoverArtist(let id): DiscoverArtistScreen(id: id)
        case .discoverAlbum(let id): DiscoverAlbumScreen(id: id)
        case .discover(let k): if k == "music" { MusicDiscoverScreen() } else { DiscoverScreen(kind: k) }
        case .library(let l): LibraryRoot.page(l)
        }
    }
}

/// The Libraries tab: the library last chosen (its title is a native menu to switch).
/// Every library stays mounted once visited, so switching back is instant and keeps its scroll.
struct LibraryRoot: View {
    @Environment(Nav.self) private var nav
    @State private var visited: Set<Lib> = []
    @State private var lastOther: String? // the last one with no section of its own: kept too

    var body: some View {
        let open: Lib? = nav.other == nil ? nav.lib : nil
        ZStack {
            ForEach(Lib.allCases, id: \.self) { l in
                if visited.contains(l) || open == l {
                    Self.page(l).opacity(open == l ? 1 : 0).allowsHitTesting(open == l).accessibilityHidden(open != l).zIndex(open == l ? 1 : 0)
                }
            }
            if let id = nav.other ?? lastOther {
                let on = nav.other != nil
                // (these pages bring their own room at the top)
                OtherLibrary(id: id).id(id).environment(\.rootPage, false)
                    .opacity(on ? 1 : 0).allowsHitTesting(on).accessibilityHidden(!on).zIndex(on ? 1 : 0)
            }
        }
        .onAppear {
            // the library left open last time may be gone, or belong to another account
            let all = LibrarySwitcher.others()
            if let o = nav.other, !all.isEmpty, !all.contains(where: { $0.id == o }) { nav.other = nil }
            if let o = nav.other { lastOther = o } else { visited.insert(nav.lib) }
        }
        .onChange(of: open) { _, l in if let l { visited.insert(l) } }
        .onChange(of: nav.other) { _, o in if let o { lastOther = o } }
    }

    @ViewBuilder static func page(_ l: Lib) -> some View {
        switch l {
        case .movies: LibraryListScreen(kind: .movies)
        case .shows: LibraryListScreen(kind: .shows)
        case .music: MusicScreen()
        case .live: LiveScreen()
        case .downloads: DownloadsScreen()
        }
    }
}

// MARK: Header

let hints: [(text: String, types: [String])] = [
    ("What do you want to watch?", []),
    ("What do you want to listen to?", ["music"]),
    ("What do you want to read?", ["books"]),
    ("What do you want to stream?", ["livetv"]),
    ("What do you want to reminisce on?", ["homevideos", "photos"]),
]

// MARK: Back button

/// The web's round back button: a 44 pt circle left of the search bar on pushed pages.
struct BackPill: View {
    @Environment(Nav.self) private var nav
    var body: some View {
        Button { nav.back() } label: {
            Icon(name: "back", size: 20, color: .pink)
                .frame(width: 44, height: 44)
                .background(Color(hex: 0x1a1a1c), in: Circle())
                .overlay(Circle().stroke(Color(hex: 0x2a2a2d), lineWidth: 1))
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Back")
        .padding(.leading, 16).padding(.top, 10 + Insets.top)
        .ignoresSafeArea(edges: .top)
    }
}

// MARK: - Page scaffolding

/// A scrolling page that starts under the header. The bottom follows the safe area (tab bar and player bar).
struct Page<Content: View>: View {
    var refresh: (() async -> Void)?
    var bg: Color = .bg
    @ViewBuilder var content: () -> Content
    @Environment(\.rootPage) private var rootPage
    @Environment(\.closeOnPull) private var closeOnPull
    @State private var closing = false
    @State private var touching = false // a finger is on the page (a flick that bounces past the top doesn't close it)
    /// how far the page is pulled past its top, and whether a refresh is running: they drive the spinner under the
    /// MONARTH bar (the system's own spinner sits at the very top of the screen, hidden behind the bar)
    @State private var pull: CGFloat = 0
    @State private var refreshing = false
    /// how far to pull before letting go reloads the page
    static var line: CGFloat { 72 }

    var body: some View {
        let scroll = ScrollView(showsIndicators: false) {
            VStack(alignment: .leading, spacing: 0) {
                // a tab's first page has no back button above it: it moves up into the room the search bar used to have
                // under the fixed MONARTH bar (a pushed page already left room for its back button)
                // (a pushed page brings its own room at the top)
                Color.clear.frame(height: Insets.top + Insets.head + (rootPage ? 4 : -22))
                // while the page reloads, room for the spinner above the first row (it no longer sits over the page's buttons)
                Color.clear.frame(height: refreshing ? 38 : 0)
                content()
                PageEnd()
            }
        }
        // pull to refresh, the app's own: let go past the line and the page reloads. (The system's version was hidden behind
        // the MONARTH bar, needed a longer pull than its mark showed, and was cancelled when the page redrew mid-pull.)
        scroll
            .onScrollGeometryChange(for: CGFloat.self) { g in max(0, -(g.contentOffset.y + g.contentInsets.top)) } action: { old, v in
                pull = v
                // a page that grew out of a tile: pulling down from its top always shrinks it back into the tile
                // (the system's own swipe often lost to the scroll view, which only bounced)
                if let c = closeOnPull, touching, !closing, old < 56, v >= 56 {
                    closing = true
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    c.run()
                    return
                }
                if refresh != nil, !refreshing, old < Self.line, v >= Self.line { UIImpactFeedbackGenerator(style: .light).impactOccurred() }
            }
            .onScrollPhaseChange { old, new in
                touching = new == .interacting
                guard closeOnPull == nil, let refresh, !refreshing, old == .interacting, new != .interacting, pull >= Self.line else { return }
                UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                withAnimation(.easeOut(duration: 0.25)) { refreshing = true }
                // its own task, so a redraw of the page can't cancel the reload half way
                Task { @MainActor in
                    let started = Date()
                    await refresh()
                    // long enough to be seen, even when the answer is instant
                    let left = 0.6 - Date().timeIntervalSince(started)
                    if left > 0 { try? await Task.sleep(nanoseconds: UInt64(left * 1e9)) }
                    UIImpactFeedbackGenerator(style: .soft).impactOccurred()
                    withAnimation(.easeOut(duration: 0.3)) { refreshing = false }
                }
            }
        .overlay(alignment: .top) {
            if refresh != nil && closeOnPull == nil && (refreshing || pull > 6) {
                PullSpinner(progress: refreshing ? 1 : min(1, pull / Self.line), spinning: refreshing)
                    .padding(.top, Insets.top + Insets.head + 10)
                    .transition(.opacity)
                    .allowsHitTesting(false)
            }
        }
        .ignoresSafeArea(edges: .top)
        .background(bg.ignoresSafeArea())
    }
}

/// The library page title. On the Libraries tab it is a native menu that switches library.
struct LibrarySwitcher: View {
    enum Place: Hashable { case home, lib(Lib), other(String, String) }
    let place: Place
    var size: CGFloat = 36
    @Environment(Nav.self) private var nav
    @State private var extra: [Item] = LibrarySwitcher.others()
    private var title: String {
        switch place { case .lib(let l): l.title; case .other(let id, let n): extra.first { $0.id == id }?.title ?? n; case .home: "Home" }
    }
    /// the server's libraries the switcher has no section of its own for (home videos, books, photos…)
    static func others() -> [Item] {
        let all: [Item] = Mem.stale("views") ?? []
        return all.filter { !["movies", "tvshows", "music", "livetv", "playlists"].contains($0.collectionType ?? "") }
    }
    var body: some View {
        Menu {
            // Home, then the libraries (downloads live inside each library's own page, not here)
            Picker("Library", selection: Binding(get: { place }, set: { p in
                switch p {
                case .home: nav.paths[.home] = []; nav.tab = .home
                case .lib(let l): nav.root(l)
                // opened as a page in the Libraries tab, so the tab bar moves there too
                case .other(let id, _): nav.root(other: id)
                }
            })) {
                Label("Home", sym: "house").tag(Place.home)
                ForEach(Lib.allCases.filter { $0 != .downloads }, id: \.self) { l in Label(l.title, sym: l.icon).tag(Place.lib(l)) }
                ForEach(extra) { v in
                    Label(v.title, sym: LibraryTile.symbol(v.collectionType ?? "")).tag(Place.other(v.id, v.title))
                }
            }
        } label: {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Text(title).font(.qb(size)).foregroundStyle(Color.pink).heavy(size > 24 ? 1.1 : 0.6).lineLimit(1).minimumScaleFactor(0.7)
                Sym("chevron.down", size * 0.45).foregroundStyle(Color.pink.opacity(0.7))
            }
        }
        .buttonStyle(.plain)
        // the list of libraries, if Home hasn't fetched it yet
        .task {
            guard extra.isEmpty, let v = try? await Api.views() else { return }
            Mem.set("views", v)
            extra = LibrarySwitcher.others()
        }
    }
}

extension UINavigationController: @retroactive UIGestureRecognizerDelegate {
    override open func viewDidLoad() {
        super.viewDidLoad()
        interactivePopGestureRecognizer?.delegate = self
    }
    public func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool { viewControllers.count > 1 }
}

private struct StillKey: EnvironmentKey { static let defaultValue = false }
private struct ZoomNSKey: EnvironmentKey { static let defaultValue: Namespace.ID? = nil }
private struct RootPageKey: EnvironmentKey { static let defaultValue = false }
extension EnvironmentValues {
    /// true where nothing can be seen (under the full screen, in the closed queue): endless animations stop
    var still: Bool { get { self[StillKey.self] } set { self[StillKey.self] = newValue } }
    /// true on a tab's first page (no back button above it)
    var rootPage: Bool { get { self[RootPageKey.self] } set { self[RootPageKey.self] = newValue } }
    /// the open tab's namespace for pages that grow out of their tile
    var zoomNS: Namespace.ID? { get { self[ZoomNSKey.self] } set { self[ZoomNSKey.self] = newValue } }
    /// set on a page that grew out of a tile: a pull down from its top closes it
    var closeOnPull: CloseAction? { get { self[CloseOnPullKey.self] } set { self[CloseOnPullKey.self] = newValue } }
}

/// Marks a tile's picture as the place its page grows out of.
/// A tile's id is its title and its row, so the same title in two rows grows from the one that was tapped.
private struct ZoomSource: ViewModifier {
    let route: Route
    @Environment(\.zoomNS) private var ns
    @Environment(\.zoomRow) private var row
    func body(content: Content) -> some View {
        if let ns { content.matchedTransitionSource(id: "\(route)|\(row)", in: ns) } else { content }
    }
}
private struct ZoomRowKey: EnvironmentKey { static let defaultValue = "" }
/// goes up by one when a page is refreshed: its sideways rows scroll back to their first column
private struct RowsResetKey: EnvironmentKey { static let defaultValue = 0 }
struct CloseAction { let run: () -> Void }
private struct CloseOnPullKey: EnvironmentKey { static let defaultValue: CloseAction? = nil }
extension EnvironmentValues {
    /// the sideways row a tile is in (empty in a grid)
    var zoomRow: String { get { self[ZoomRowKey.self] } set { self[ZoomRowKey.self] = newValue } }
    var rowsReset: Int { get { self[RowsResetKey.self] } set { self[RowsResetKey.self] = newValue } }
}
extension View {
    func zoomSource(_ r: Route) -> some View { modifier(ZoomSource(route: r)) }
}

/// The pull-to-refresh mark: an arc that grows as the page is pulled, then turns while the page reloads.
struct PullSpinner: View {
    let progress: CGFloat
    let spinning: Bool
    @State private var turn = 0.0
    var body: some View {
        // quiet: a thin grey arc, no backing; it draws itself as the page is pulled, then turns while the page reloads
        Circle()
            .trim(from: 0, to: spinning ? 0.7 : max(0.02, progress * 0.8))
            .stroke(Color.white.opacity(progress >= 1 || spinning ? 0.55 : 0.3), style: StrokeStyle(lineWidth: 1.8, lineCap: .round))
            .frame(width: 18, height: 18)
            .rotationEffect(.degrees(spinning ? turn : -90))
            .opacity(spinning ? 1 : Double(min(1, progress * 1.5)))
            .onChange(of: spinning && !Away.shared.on, initial: true) { _, on in
                guard on else { return }
                turn = -90
                withAnimation(.linear(duration: 0.9).repeatForever(autoreverses: false)) { turn = 270 }
            }
            .accessibilityLabel(spinning ? "Refreshing" : "Pull to refresh")
    }
}

/// The page to join an invitation, and the link that opens it: monarth://join?secret=…
/// It is always asked of the person's own server, whatever the link names, and only joined once they say so.
private struct JoinHost: ViewModifier {
    @State private var tog = Together.shared
    func body(content: Content) -> some View {
        content.sheet(isPresented: $tog.open) { JoinSheet() }.onOpenURL { u in
            guard u.scheme == "monarth", u.host() == "join" else { return }
            let q = URLComponents(url: u, resolvingAgainstBaseURL: false)?.queryItems
            guard let s = q?.first(where: { $0.name == "secret" })?.value, !s.isEmpty, s.count < 200 else { return }
            tog.open = true
            tog.find(["secret": s])
        }
    }
}
