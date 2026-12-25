import SwiftUI
import UIKit

extension Api {
    static func suggestions(_ kind: String, limit: Int = 8) async -> [Item] {
        ((try? await get("/Items/Suggestions", ["userId": uid, "type": kind, "limit": limit, "enableTotalRecordCount": false]) as ItemsResult)?.items) ?? []
    }
}

/// The page title the web shows: 36 pink, left, under the search bar, with a shadow.
/// On the Libraries tab a library's title is the native menu that switches library.
/// A quiet link to the downloads page from a library's own page.
struct DownloadsLink: View {
    @Environment(Nav.self) private var nav
    var body: some View {
        Button { nav.go(.library(.downloads)) } label: {
            HStack(spacing: 7) {
                Sym("arrow.down.circle", 15)
                Text("Downloads").font(.q(15))
                Sym("chevron.right", 11).opacity(0.6)
            }
            .foregroundStyle(Color.pink).padding(.horizontal, 14).frame(height: 34)
            .background(Color.surface, in: Capsule())
        }
        .buttonStyle(PressStyle())
    }
}

struct PageTitle: View {
    let text: String
    /// a page that shares its name with a library (Settings › Music) but isn't one
    var plain = false
    var top: CGFloat = 90 // the web: about 45 between the search bar and the title's letters
    @Environment(Nav.self) private var nav
    @Environment(\.rootPage) private var rootPage
    var body: some View {
        // a library's own page: its name and switcher are in the top bar instead
        if !plain, Lib.titled(text) != nil {
            Color.clear.frame(height: rootPage ? 6 : 32) // a pushed page starts higher, under the back button's row
        } else {
            Text(text).font(.qb(36)).foregroundStyle(Color.pink).heavy(1.1)
                .shadow(color: .black, radius: 4, y: 1)
                .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 28).padding(.top, max(16, top - 50))
        }
    }
}

/// The web's numbered pages: Previous, 1 … n … last, Next.
struct Pager: View {
    let cur: Int
    let total: Int
    var onPage: (Int) -> Void

    var body: some View {
        if total > 1 {
            let n = Self.numbers(cur: cur, total: total, width: UIScreen.main.bounds.width)
            HStack(spacing: 6) {
                btn("‹", cur - 1, on: false, disabled: cur == 1)
                ForEach(Array(n.enumerated()), id: \.offset) { i, v in
                    if i > 0 && v - n[i - 1] > 1 { Text("…").font(.q(15)).foregroundStyle(Color.dimText) }
                    btn(String(v), v, on: v == cur, disabled: false)
                }
                btn("›", cur + 1, on: false, disabled: cur == total)
            }
            .padding(.horizontal, 16).padding(.top, 12)
        }
    }

    static func numbers(cur: Int, total: Int, width: CGFloat) -> [Int] {
        let N = max(5, Int(floor((width - 32 + 6) / 46)) - 2)
        var nums: [Int] = []
        func add(_ n: Int) { if n >= 1 && n <= total && !nums.contains(n) { nums.append(n) } }
        if total <= N { for a in 1...total { add(a) } }
        else if N < 7 {
            let l0 = min(max(1, cur - N / 2), total - N + 1)
            for k in l0..<(l0 + N) { add(k) }
        } else {
            add(1); add(total)
            let mid = N - 4
            let lo = min(max(2, cur - mid / 2), total - 1 - mid)
            for k in lo..<(lo + mid) { add(k) }
            add(cur)
            nums.sort()
        }
        return nums
    }

    private func btn(_ label: String, _ p: Int, on: Bool, disabled: Bool) -> some View {
        Button { onPage(p) } label: {
            Text(label).font(.q(15)).foregroundStyle(on ? Color.bg : Color(hex: 0xd4d4d4))
                .frame(maxWidth: .infinity).frame(height: 38)
                .background(on ? Color.pink : Color.surfaceHi, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
        }
        .buttonStyle(.plain).disabled(disabled).opacity(disabled ? 0.3 : 1)
    }
}

enum LibKind { case movies, shows
    var type: String { self == .movies ? "Movie" : "Series" }
    var title: String { self == .movies ? "Movies" : "TV Shows" }
}

/// The web's phone grid: three across, 28 pt at the sides, 12 between (--pw).
private func browseCell() -> CGFloat { floor((UIScreen.main.bounds.width - 56 - 24) / 3) }

/// A section heading at the web's phone insets: 20 pt pink, 28 pt in.
private struct SectionHead: View {
    let text: String
    let top: CGFloat
    var body: some View {
        Text(text).font(.q(20)).foregroundStyle(Color.pink)
            .shadow(color: .black, radius: 4, y: 1)
            .padding(.leading, 28).padding(.top, top)
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// The web's empty line: 18 pt grey, centred, 30 pt below the heading above it.
private func browseEmpty(_ t: String) -> some View {
    Text(t).font(.q(18)).foregroundStyle(Color.dimText).multilineTextAlignment(.center)
        .frame(maxWidth: .infinity).padding(.top, 30)
}

/// A row of posters (the web's .row on a phone): starts 28 pt in, 12 apart, 6 pt above and below.
private struct PosterRow<Content: View>: View {
    @ViewBuilder var content: () -> Content
    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            LazyHStack(alignment: .top, spacing: 12) { content() }.padding(6)
        }
        .frame(height: 327)
        .padding(.leading, 22).padding(.top, 6)
    }
}

/// Posters three across at the web's phone insets (28 pt at the sides, 12 between).
private func posterGrid<Content: View>(width w: CGFloat, @ViewBuilder _ content: () -> Content) -> some View {
    LazyVGrid(columns: Array(repeating: GridItem(.fixed(w), spacing: 12), count: 3), spacing: 12) { content() }
        .padding(.horizontal, 28)
}

/// A poster with the web's 12 pt corners; the type badge shows only in the All view.
private struct BrowsePoster: View {
    @Environment(\.zoomRow) private var zoomRow
    let card: Card
    let width: CGFloat
    var badge = false
    @Environment(Nav.self) private var nav
    var body: some View {
        Button { nav.open(card.route, title: card.title, img: card.img, row: zoomRow) } label: {
            ZStack(alignment: .topTrailing) {
                if card.img != nil { Pic_(card.img, radius: 12) } else { placeholder }
                if badge { TypeBadge(t: card.t) }
            }
            .frame(width: width, height: width * 1.5)
            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            .zoomSource(card.route)
        }
        .buttonStyle(PressStyle())
        .offline(Local.has(route: card.route))
    }
    private var placeholder: some View {
        ZStack {
            LinearGradient(colors: [Color(hex: 0x1d1d20), Color(hex: 0x111113)], startPoint: .top, endPoint: .bottom)
            VStack(spacing: 6) {
                Text(String(card.title.trimmingCharacters(in: .whitespaces).prefix(1)).uppercased()).font(.q(42)).foregroundStyle(Color.pink)
                Text(card.title).font(.q(12)).foregroundStyle(Color(hex: 0xd4d4d4)).multilineTextAlignment(.center).lineLimit(3)
            }.padding(8)
        }
    }
}

/// Movies / TV Shows: title, Recommended, Recently Added, then a row for each category, and the way to every title by name.
struct LibraryListScreen: View {
    let kind: LibKind
    @State private var rec: [Item]
    @State private var recent: [Item]
    @State private var lib: [Item]
    @State private var loaded: Bool

    init(kind: LibKind) {
        self.kind = kind
        // what this page showed last time (kept on the phone), while it asks again
        let k = kind.type
        let r: [Item] = Mem.stale("rec\(k)") ?? [], n: [Item] = Mem.stale("recent\(k)") ?? [], l: [Item] = Mem.stale("libg\(k)") ?? []
        _rec = State(initialValue: r); _recent = State(initialValue: n); _lib = State(initialValue: l)
        _loaded = State(initialValue: !l.isEmpty)
    }
    @State private var failed = false
    @State private var shelves: [Shelf] = []
    /// the categories last made, so a page opened again has them at once
    @MainActor static var made: [String: [Shelf]] = [:]
    @Environment(Nav.self) private var nav

    var body: some View {
        Page(refresh: { await load(force: true) }) {
            PageTitle(text: kind.title)
            // this library's downloads (they are no longer a library of their own in the switcher)
            if !VideoDownloads.shared.all.isEmpty {
                DownloadsLink().padding(.horizontal, 28).padding(.top, 6)
            }
            if lib.isEmpty && (!loaded || failed) {
                LoadGate(failed: failed, retry: { await load(force: true) }) {
                    VStack(alignment: .leading, spacing: 0) {
                        SectionHead(text: "Recommended", top: 36)
                        cardRow([], loading: true, skeletons: 8)
                        SectionHead(text: "Recently Added", top: 34)
                        cardRow([], loading: true, skeletons: 8)
                    }
                }
            } else {
            SectionHead(text: "Recommended", top: 36)
            cardRow(rec, loading: !loaded, skeletons: 5)
            SectionHead(text: "Recently Added", top: 34)
            cardRow(recent, loading: !loaded, skeletons: 8)

            LazyVStack(alignment: .leading, spacing: 0) {
                ForEach(shelves) { s in
                    ShelfHead(text: s.title) { nav.go(.shelf(kind, s.id)) }
                    cardRow(Array(s.items.prefix(Shelf.row)), loading: false, skeletons: 0)
                }
            }
            if !lib.isEmpty { EverythingButton(count: lib.count) { nav.go(.shelf(kind, Shelf.all)) } }
            }
        }
        .task { await load(force: false) }
    }

    // the small posters of Search's "Recent movies & TV", with their names under them
    @ViewBuilder private func cardRow(_ items: [Item], loading: Bool, skeletons: Int) -> some View {
        let w = HomeTile.small
        if items.isEmpty && loading { HomeRow(height: HomeTile.rowH(w), gap: 10) { ForEach(0..<skeletons, id: \.self) { _ in Skeleton(width: w, height: w * 1.5, radius: 9) } } }
        else if items.isEmpty { browseEmpty("Nothing here yet") }
        else { HomeRow(height: HomeTile.rowH(w), gap: 10) { ForEach(items.map { $0.card }) { HomeTile(card: $0, width: w) } } }
    }

    private func load(force: Bool) async {
        let k = kind.type
        if shelves.isEmpty { shelves = Self.made[k] ?? []; if shelves.isEmpty { await sort() } }
        if !force, let r: [Item] = Mem.get("rec\(k)", ttl: 300), let n: [Item] = Mem.get("recent\(k)", ttl: 120), let l: [Item] = Mem.get("libg\(k)", ttl: 600) {
            rec = r; recent = n; lib = l; loaded = true; await sort(); return
        }
        failed = false
        async let s = Api.suggestions(k, limit: 8)
        async let n = try? Api.recent(k, limit: 24)
        async let l = try? Api.library(k)
        var r = await s
        if r.isEmpty { r = (try? await Api.recent(k, limit: 8)) ?? [] }
        rec = Array(r.prefix(8)); Mem.set("rec\(k)", rec)
        let gotRecent = await n, gotLib = await l
        if let n = gotRecent { recent = n; Mem.set("recent\(k)", n) }
        if let l = gotLib { lib = l; Mem.set("libg\(k)", l); await sort() }
        // no connection, or the server answered with an error: not "nothing here"
        failed = gotRecent == nil || gotLib == nil
        loaded = true
    }

    private func sort() async {
        guard !lib.isEmpty else { return }
        let l = lib, m = kind == .movies
        shelves = await Task.detached(priority: .userInitiated) { Shelf.sort(l, movies: m, day: Shelf.today) }.value
        Self.made[kind.type] = shelves
    }
}

/// One category's titles, or the whole library by name: a grid, a hundred to a page.
struct ShelfScreen: View {
    let kind: LibKind
    let id: String
    @State private var items: [Item] = []
    @State private var title = ""
    @State private var loaded = false
    @State private var failed = false
    @State private var pageNo = 1
    private let PAGE = 100

    init(kind: LibKind, id: String) {
        self.kind = kind; self.id = id
        if id == Shelf.all {
            let l: [Item] = Mem.stale("libg\(kind.type)") ?? []
            _items = State(initialValue: l); _loaded = State(initialValue: !l.isEmpty)
            _title = State(initialValue: "All " + kind.title)
        } else {
            let s = LibraryListScreen.made[kind.type]?.first { $0.id == id }
            _items = State(initialValue: s?.items ?? []); _loaded = State(initialValue: s != nil)
            _title = State(initialValue: s?.title ?? (id.hasPrefix("g:") ? String(id.dropFirst(2)) : ""))
        }
    }

    var body: some View {
        let pages = max(1, Int(ceil(Double(items.count) / Double(PAGE))))
        let cur = min(pageNo, pages)
        let w = browseCell()
        Page(refresh: { await load(force: true) }) {
            PageTitle(text: title)
            Pager(cur: cur, total: pages) { pageNo = $0 }
            Color.clear.frame(height: 20)
            if !loaded {
                LoadGate(failed: failed, retry: { await load(force: true) }) {
                    posterGrid(width: w) { ForEach(0..<6, id: \.self) { _ in Skeleton(width: w, height: w * 1.5, radius: 12) } }
                }
            } else if items.isEmpty { browseEmpty("Nothing here yet") }
            else {
                posterGrid(width: w) { ForEach(items.dropFirst((cur - 1) * PAGE).prefix(PAGE).map { $0.card }) { BrowsePoster(card: $0, width: w) } }
            }
        }
        .task { await load(force: false) }
    }

    private func load(force: Bool) async {
        let key = "libg\(kind.type)"
        if !force, loaded, (Mem.get(key, ttl: 600) as [Item]?) != nil { return }
        failed = false
        var lib: [Item] = Mem.stale(key) ?? []
        if let l = try? await Api.library(kind.type) { lib = l; Mem.set(key, l) }
        guard !lib.isEmpty else { failed = !loaded; return }
        if id == Shelf.all { items = lib } else {
            let l = lib, m = kind == .movies
            let made = await Task.detached(priority: .userInitiated) { Shelf.sort(l, movies: m, day: Shelf.today) }.value
            LibraryListScreen.made[kind.type] = made
            let s = made.first { $0.id == id }
            items = s?.items ?? []
            if let s { title = s.title }
        }
        loaded = true
    }
}

struct FlowLetters: View {
    let letters: [String]
    let current: String
    var onTap: (String) -> Void
    var body: some View {
        WordFlowGrid(spacing: 6) {
            ForEach(letters, id: \.self) { l in
                Button { onTap(l) } label: {
                    Text(l).font(.q(20)).foregroundStyle(current == l ? Color.bg : Color(hex: 0xd4d4d4))
                        .frame(width: 34, height: 34)
                        .background(current == l ? Color.pink : Color(hex: 0x191919), in: RoundedRectangle(cornerRadius: 6, style: .continuous))
                }.buttonStyle(.plain)
            }
        }
        .padding(.top, 12).padding(.leading, 28).padding(.trailing, 28)
    }
}

/// A wrapping row of equal items.
struct WordFlowGrid: Layout {
    var spacing: CGFloat = 6
    var rowSpacing: CGFloat? = nil
    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let maxW = proposal.width ?? 300
        var x: CGFloat = 0, y: CGFloat = 0, rowH: CGFloat = 0
        for s in subviews {
            let sz = s.sizeThatFits(.unspecified)
            if x > 0 && x + sz.width > maxW { x = 0; y += rowH + (rowSpacing ?? spacing); rowH = 0 }
            x += sz.width + spacing; rowH = max(rowH, sz.height)
        }
        return CGSize(width: maxW, height: y + rowH)
    }
    func placeSubviews(in b: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var x = b.minX, y = b.minY, rowH: CGFloat = 0
        for s in subviews {
            let sz = s.sizeThatFits(.unspecified)
            if x > b.minX && x + sz.width > b.maxX { x = b.minX; y += rowH + (rowSpacing ?? spacing); rowH = 0 }
            s.place(at: CGPoint(x: x, y: y), anchor: .topLeading, proposal: ProposedViewSize(sz))
            x += sz.width + spacing; rowH = max(rowH, sz.height)
        }
    }
}

// MARK: - Genre / service collection

/// A genre's colour washing down from the top of the screen (the page and its header draw the same one)
struct PageTint: View {
    let color: Color
    var body: some View {
        LinearGradient(colors: [color.opacity(0.75), color.opacity(0.3), .clear], startPoint: .top, endPoint: .bottom)
            .frame(height: UIScreen.main.bounds.height * 0.75)
            .frame(maxHeight: .infinity, alignment: .top)
    }
}

struct CollectionScreen: View {
    @Environment(Nav.self) private var nav
    let id: String
    let service: Bool
    /// what the Home tile already showed for a genre (name, picture, colour): the page opens with them at once, the same picture
    /// the tile loaded (already in memory), instead of waiting for the page's own answer and a sharper copy
    @MainActor static var seeds: [String: HomeGenre] = [:]
    init(id: String, service: Bool) {
        self.id = id; self.service = service
        if !service, let g = Self.seeds[id] {
            _name = State(initialValue: g.name); _backdrop = State(initialValue: g.backdrop); _tint = State(initialValue: g.tint)
        }
    }
    @State private var name = ""
    @State private var logo: String?
    @State private var logoKind: String?
    @State private var backdrop: String?
    @State private var tint: String?
    @State private var tiles: [SeerrTile] = []
    @State private var mode = "all"
    @State private var loading = true
    @State private var finished = false
    @State private var errorText: String?
    @State private var nextPage = 2
    @State private var busy = false

    var body: some View {
        let w = browseCell()
        let sel = tiles.filter { mode == "all" || $0.t == mode }
        let counts = (all: tiles.count, s: tiles.filter { $0.t == "s" }.count, m: tiles.filter { $0.t == "m" }.count)
        let n = mode == "all" ? counts.all : (mode == "s" ? counts.s : counts.m)
        let logoURL = Pic.tmdb(logo, logoKind == "provider" ? "w154" : "w300")

        Page(bg: .clear) {
            // a genre with a picture: a wide banner with its name and count on it
            if let b = Pic.tmdb(backdrop, "w780"), logoURL == nil {
                ZStack(alignment: .bottomLeading) {
                    Pic_(b, radius: 0)
                    let t = Color(hexString: tint) ?? .black
                    LinearGradient(colors: [t.opacity(0.9), t.opacity(0.5), t.opacity(0.05)], startPoint: .bottomLeading, endPoint: .topTrailing)
                    Text(name).font(.qb(30)).foregroundStyle(.white).heavy(0.9).lineLimit(2)
                        .padding(16)
                }
                .frame(maxWidth: .infinity).frame(height: 170)
                .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                .padding(.horizontal, 28).padding(.top, 66)
            } else {
            HStack(alignment: logoURL == nil ? .firstTextBaseline : .center, spacing: 14) {
                if let logoURL {
                    Pic_(logoURL, radius: 12, fit: logoKind == "provider" ? .fill : .fit).padding(logoKind == "provider" ? 0 : 8).frame(width: logoKind == "provider" ? 64 : 110, height: 64)
                        .background(Color.surface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                } else {
                    Text(name).font(.q(28)).foregroundStyle(Color.pink).lineLimit(2).shadow(color: .black, radius: 4, y: 1)
                }
                Text("\(n) \(n == 1 ? "title" : "titles")\(finished ? "" : "+")").font(.q(14)).foregroundStyle(Color.dimText)
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 28).padding(.top, 66)
            }
            SegmentedBar(options: [("all", "All", counts.all), ("s", "Shows", counts.s), ("m", "Movies", counts.m)], value: $mode, top: 18)
                .padding(.leading, 12)
            Color.clear.frame(height: 12)
            if tiles.isEmpty && (loading || errorText != nil) {
                LoadGate(failed: errorText != nil, retry: { await load() }) {
                    posterGrid(width: w) { ForEach(0..<10, id: \.self) { _ in Skeleton(width: w, height: w * 1.5, radius: 12) } }
                }
            } else if sel.isEmpty {
                browseEmpty("Nothing here")
            } else {
                posterGrid(width: w) {
                    ForEach(sel) { t in
                        BrowsePoster(card: t.card, width: w, badge: mode == "all")
                            .onAppear { if t.id == sel.last?.id { Task { await more() } } }
                    }
                }
                if !finished { Text("Loading more…").font(.q(15)).foregroundStyle(Color.dimText).padding(.top, 12).padding(.horizontal, 28) }
            }
        }
        // the genre's colour washes down from the top of the page behind everything
        .background {
            ZStack(alignment: .top) {
                Color.bg
                if let t = Color(hexString: tint), !service { PageTint(color: t) }
            }
            .ignoresSafeArea()
            .animation(.easeOut(duration: 0.3), value: tint)
        }
        .task { if tiles.isEmpty { await load() } }
        // the header takes on the genre's colour too
        .onChange(of: tint, initial: true) { _, t in
            if !service, let c = Color(hexString: t) { nav.tints[.genre(id)] = c }
        }
    }

    private func load() async {
        loading = true
        errorText = nil
        defer { loading = false }
        do {
            let r: Collection = try await (service ? Plugin.service(id) : Plugin.genre(id))
            name = r.name ?? ""
            if let l = r.logo { logo = l; logoKind = r.kind }
            if backdrop == nil { backdrop = r.backdrop } // keep the tile's picture (a change would load and flash a new one)
            if tint == nil { tint = r.tint }
            var seen = Set<String>()
            tiles = (r.items ?? []).filter { seen.insert($0.id).inserted }
            nextPage = (r.pages ?? 1) + 1
            finished = false
        } catch let e as ApiError {
            errorText = e.status == 404 ? "Not found (the Seerr data may still be downloading)" : e.message
        } catch { errorText = error.localizedDescription }
    }

    private func more() async {
        if busy || finished || tiles.isEmpty { return }
        busy = true
        defer { busy = false }
        guard let r = await Plugin.more(service ? "service" : "genre", id, page: nextPage) else { finished = true; return }
        nextPage += 1
        let have = Set(tiles.map { $0.id })
        tiles += (r.items ?? []).filter { !have.contains($0.id) }
        if r.done == true || (r.items ?? []).isEmpty { finished = true }
    }
}
