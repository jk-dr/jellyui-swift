import SwiftUI
import UIKit

// MARK: - Insets

enum Insets {
    static var window: UIWindow? {
        UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.windows.first(where: { $0.isKeyWindow }) }.first
    }
    /// every window of the app: a web view playing video (the trailer) can briefly become the key window, with no insets of
    /// its own, and the header must not jump up under the status bar when it does
    private static var windows: [UIWindow] {
        UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.flatMap { $0.windows }
    }
    static var top: CGFloat { let v = windows.map { $0.safeAreaInsets.top }.max() ?? 0; return v > 0 ? v : 62 }
    /// the MONARTH bar under the status bar, on every page
    static let head: CGFloat = 50
    static var bottom: CGFloat { let v = windows.map { $0.safeAreaInsets.bottom }.max() ?? 0; return v > 0 ? v : 34 }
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
    case photos(String)
    case settings
    case discover(String) // "movie" or "tv": the trending and popular rows for one kind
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
    var paths: [RootTab: [Route]] = [.home: [], .libraries: [], .search: [], .settings: []]
    var play: PlayRequest?

    /// the open tab's stack
    var path: [Route] {
        get { paths[tab] ?? [] }
        set { paths[tab] = newValue }
    }

    func go(_ r: Route) {
        FrameMonitor.event("go", String(describing: r))
        if r == .settings { tab = .settings; paths[.settings] = []; return }
        path.append(r)
    }
    /// open a library in the Libraries tab, at its root
    func root(_ l: Lib) { FrameMonitor.event("lib", l.rawValue); lib = l; paths[.libraries] = []; tab = .libraries }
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
            TabView(selection: $n.tab) {
                Tab("Home", systemImage: "house.fill", value: RootTab.home) {
                    TabStack(tab: .home) { if net.online { HomeScreen() } else { OfflineScreen() } }
                }
                Tab("Libraries", systemImage: "books.vertical.fill", value: RootTab.libraries) {
                    // offline, a library that needs the server shows the offline page (Downloads still opens from its menu)
                    TabStack(tab: .libraries) { if net.online || nav.lib == .downloads { LibraryRoot() } else { OfflineScreen() } }
                }
                Tab("Search", systemImage: "magnifyingglass", value: RootTab.search) {
                    TabStack(tab: .search) { SearchScreen() }
                }
                Tab("Settings", systemImage: "gearshape.fill", value: RootTab.settings) {
                    TabStack(tab: .settings) { SettingsScreen() }
                }
            }
            .tint(Color.pink)
        }
        .overlay { if p.showFull { NowPlaying().ignoresSafeArea() } }
        .overlay { NotificationsLayer() }
        .environment(nav)
        .modifier(ConfirmHost())
        .task { PlayerModel.shared.restore() } // the player bar as it was left
        // a full-screen cover does not inherit the environment: the film's screen read Nav and crashed
        .fullScreenCover(item: $n.play) { VideoScreen(request: $0).environment(nav).environment(player) }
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

    var body: some View {
        let path = Binding<[Route]>(get: { nav.paths[tab] ?? [] }, set: { nav.paths[tab] = $0 })
        NavigationStack(path: path) {
            root()
                .environment(\.rootPage, true)
                .toolbar(.hidden, for: .navigationBar)
                .navigationDestination(for: Route.self) { r in
                    Destination(route: r).toolbar(.hidden, for: .navigationBar)
                }
        }
        .overlay(alignment: .top) { TabHeader(tab: tab) }
        .overlay(alignment: .bottom) { MiniSlot() } // pages make their own room for it (PageEnd)
    }
}

/// The Back pill of one tab (search is its own tab now, so there is no bar along the top).
/// Only this reads the tab's stack, so a push does not redraw the tab's page.
private struct TabHeader: View {
    let tab: RootTab
    @Environment(Nav.self) private var nav
    var body: some View {
        let pushed = !(nav.paths[tab] ?? []).isEmpty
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
                // the wordmark: small pink letters on the app's deep red (the Favourites tile's)
                Text("MONARTH").font(.custom("MuktaMahee-Bold", size: 15)).tracking(1.8).foregroundStyle(Color.pink)
                    .padding(.top, 2) // the font sits high in its line
                    .padding(.horizontal, 10).frame(height: 28)
                    .background(Color(hex: 0x6b1f2e), in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                    .accessibilityAddTraits(.isHeader)
                Spacer(minLength: 0)
                BellButton()
            }
            .overlay {
                if tab == .libraries, !pushed { LibrarySwitcher(lib: nav.lib, size: 19) }
            }
            .padding(.leading, pushed ? 12 : 20).padding(.trailing, 12)
            .frame(height: Insets.head)
            .background(Color.bg.ignoresSafeArea(edges: .top))
            LinearGradient(colors: [Color.bg, Color.bg.opacity(0)], startPoint: .top, endPoint: .bottom).frame(height: 10).allowsHitTesting(false)
        }
        .frame(maxWidth: .infinity, alignment: .top)
        .animation(.easeOut(duration: 0.2), value: pushed)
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
        if player.current != nil { MiniPlayer().padding(.bottom, 6) }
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
        case .photos(let id): PhotosScreen(id: id)
        case .settings: SettingsScreen()
        case .discover(let k): DiscoverScreen(kind: k)
        }
    }
}

/// The Libraries tab: the library last chosen (its title is a native menu to switch).
/// Every library stays mounted once visited, so switching back is instant and keeps its scroll.
struct LibraryRoot: View {
    @Environment(Nav.self) private var nav
    @State private var visited: Set<Lib> = []

    var body: some View {
        ZStack {
            ForEach(Lib.allCases, id: \.self) { l in
                if visited.contains(l) || nav.lib == l {
                    page(l).opacity(nav.lib == l ? 1 : 0).allowsHitTesting(nav.lib == l).zIndex(nav.lib == l ? 1 : 0)
                }
            }
        }
        .onAppear { visited.insert(nav.lib) }
        .onChange(of: nav.lib) { _, l in visited.insert(l) }
    }

    @ViewBuilder private func page(_ l: Lib) -> some View {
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
                content()
                PageEnd()
            }
        }
        // pull to refresh, the app's own: let go past the line and the page reloads. (The system's version was hidden behind
        // the MONARTH bar, needed a longer pull than its mark showed, and was cancelled when the page redrew mid-pull.)
        scroll
            .onScrollGeometryChange(for: CGFloat.self) { g in max(0, -(g.contentOffset.y + g.contentInsets.top)) } action: { old, v in
                pull = v
                if refresh != nil, !refreshing, old < Self.line, v >= Self.line { UIImpactFeedbackGenerator(style: .light).impactOccurred() }
            }
            .onScrollPhaseChange { old, new in
                guard let refresh, !refreshing, old == .interacting, new != .interacting, pull >= Self.line else { return }
                withAnimation(.easeOut(duration: 0.15)) { refreshing = true }
                // its own task, so a redraw of the page can't cancel the reload half way
                Task { @MainActor in
                    let started = Date()
                    await refresh()
                    // long enough to be seen, even when the answer is instant
                    let left = 0.6 - Date().timeIntervalSince(started)
                    if left > 0 { try? await Task.sleep(nanoseconds: UInt64(left * 1e9)) }
                    withAnimation(.easeOut(duration: 0.3)) { refreshing = false }
                }
            }
        .overlay(alignment: .top) {
            if refresh != nil && (refreshing || pull > 6) {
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
    let lib: Lib
    var size: CGFloat = 36
    @Environment(Nav.self) private var nav
    var body: some View {
        Menu {
            Picker("Library", selection: Binding(get: { nav.lib }, set: { nav.root($0) })) {
                ForEach(Lib.allCases, id: \.self) { l in Label(l.title, systemImage: l.icon).tag(l) }
            }
        } label: {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Text(lib.title).font(.qb(size)).foregroundStyle(Color.pink).heavy(size > 24 ? 1.1 : 0.6)
                Image(systemName: "chevron.down").font(.system(size: size * 0.45, weight: .semibold)).foregroundStyle(Color.pink.opacity(0.7))
            }
        }
        .buttonStyle(.plain)
    }
}

extension UINavigationController: @retroactive UIGestureRecognizerDelegate {
    override open func viewDidLoad() {
        super.viewDidLoad()
        interactivePopGestureRecognizer?.delegate = self
    }
    public func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool { viewControllers.count > 1 }
}

private struct RootPageKey: EnvironmentKey { static let defaultValue = false }
extension EnvironmentValues {
    /// true on a tab's first page (no back button above it)
    var rootPage: Bool { get { self[RootPageKey.self] } set { self[RootPageKey.self] = newValue } }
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
            .onChange(of: spinning, initial: true) { _, on in
                guard on else { return }
                turn = -90
                withAnimation(.linear(duration: 0.9).repeatForever(autoreverses: false)) { turn = 270 }
            }
            .accessibilityLabel(spinning ? "Refreshing" : "Pull to refresh")
    }
}
