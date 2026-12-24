import SwiftUI
import UIKit

// The photo library: every photo by date, the videos, the folders and the favourites, and the full-screen viewer.

func isVideoItem(_ it: Item) -> Bool { it.type == "Video" || it.mediaType == "Video" }
private func isMedia(_ it: Item) -> Bool { it.type == "Photo" || it.mediaType == "Photo" || isVideoItem(it) }
private func thumb(_ it: Item, _ h: Int = 320) -> URL? {
    guard let t = it.imageTag("Primary") else { return nil }
    return Api.url("/Items/\(it.id)/Images/Primary", ["maxHeight": h, "quality": 75, "tag": t])
}
private func full(_ it: Item, _ h: Int) -> URL? {
    Api.url("/Items/\(it.id)/Images/Primary", ["maxHeight": h, "maxWidth": h, "quality": 90, "tag": it.imageTag("Primary")])
}

// MARK: - A list of pictures, fetched as it is scrolled

@MainActor @Observable
final class PhotoFeed {
    enum Kind: Hashable { case timeline, videos, favourites, folder, random }
    struct Section: Identifiable { var id: String; var title: String; var items: [Item] }

    private(set) var items: [Item] = []
    private(set) var sections: [Section] = []
    private(set) var total: Int?
    private(set) var loading = false
    private(set) var failed = false
    private(set) var done = false
    @ObservationIgnored let kind: Kind
    @ObservationIgnored private let parent: String
    @ObservationIgnored private var order: PhotoOrder
    /// where in the server's list the next page starts, and how many wrongly dated ones (from the future) lead that list: they are
    /// left for the very end
    @ObservationIgnored private var at = 0
    @ObservationIgnored private var future = 0
    @ObservationIgnored private var wrapped = false
    @ObservationIgnored private var year: Int?
    @ObservationIgnored private var run = 0
    @ObservationIgnored private var have = Set<String>()
    static let page = 200

    init(_ kind: Kind, parent: String, order: PhotoOrder = .oldest, year: Int? = nil) { self.kind = kind; self.parent = parent; self.order = order; self.year = year }

    private var query: [String: Any?] {
        var q: [String: Any?] = ["ParentId": parent, "Recursive": kind != .folder, "IncludeItemTypes": kind == .timeline || kind == .random ? "Photo" : kind == .videos ? "Video" : "Photo,Video",
                                 "Fields": "DateCreated,PremiereDate", "EnableImageTypes": "Primary", "ImageTypeLimit": 1]
        switch kind {
        case .timeline: q["SortBy"] = "PremiereDate,SortName"; q["SortOrder"] = "Descending"
        case .videos: q["SortBy"] = "DateCreated,SortName"; q["SortOrder"] = "Descending"
        case .favourites: q["Filters"] = "IsFavorite"; q["SortBy"] = "SortName"
        case .random: q["SortBy"] = "Random"
        case .folder:
            q["SortBy"] = order == .name ? "SortName" : "PremiereDate,SortName"
            q["SortOrder"] = order == .newest ? "Descending" : "Ascending"
        }
        return q
    }

    private static func iso(_ d: Date) -> String { ISO8601DateFormatter().string(from: d) }
    private func count(after d: Date) async throws -> Int {
        var q = query
        q["MinPremiereDate"] = Self.iso(d); q["Limit"] = 1; q["userId"] = Api.uid
        let r: ItemsResult = try await Api.get("/Items", q)
        return r.totalRecordCount ?? 0
    }

    func reload() async {
        run += 1
        items = []; sections = []; have = []; total = nil; done = false; failed = false; loading = false; at = 0; future = 0; wrapped = false
        await more()
    }

    func more() async {
        guard !loading, !done else { return }
        loading = true; failed = false
        let mine = run
        do {
            if kind == .timeline, total == nil {
                future = try await count(after: Date().addingTimeInterval(86400))
                if mine != run { return }
                at = future
                if let year, let end = Calendar.current.date(from: DateComponents(year: year + 1, month: 1, day: 1)) { at = max(future, try await count(after: end)) }
                if mine != run { return }
            }
            var q = query
            let room = wrapped ? future - at : Self.page
            q["StartIndex"] = at; q["Limit"] = min(Self.page, room); q["userId"] = Api.uid
            let r: ItemsResult = try await Api.get("/Items", q)
            if mine != run { return }
            if total == nil { total = r.totalRecordCount }
            at += r.items.count
            add(r.items)
            if wrapped { done = at >= future || r.items.isEmpty }
            else if r.items.count < Self.page || at >= (total ?? 0) {
                if kind == .timeline, future > 0 { wrapped = true; at = 0 } else { done = true }
            }
            if kind == .random { done = true } // each page would be shuffled afresh and repeat itself
        } catch { if mine == run { failed = true } }
        if mine == run { loading = false }
    }

    private func add(_ new: [Item]) {
        let new = new.filter { have.insert($0.id).inserted }
        items += new
        guard kind == .timeline || kind == .videos else { return }
        for it in new {
            // "2014-12-24T…": the month is its first seven letters
            let d = kind == .videos ? it.dateCreated : it.premiereDate
            let key = wrapped ? "future" : d.map { String($0.prefix(7)) } ?? "none"
            if sections.last?.id == key { sections[sections.count - 1].items.append(it) }
            else if let i = sections.firstIndex(where: { $0.id == key }) { sections[i].items.append(it) }
            else { sections.append(Section(id: key, title: Self.month(key), items: [it])) }
        }
    }
    private static func month(_ k: String) -> String {
        if k == "none" { return "No date" }
        if k == "future" { return "Dates that look wrong" }
        let p = k.split(separator: "-").compactMap { Int($0) }
        guard p.count == 2, (1...12).contains(p[1]) else { return k }
        return "\(Calendar.current.standaloneMonthSymbols[p[1] - 1]) \(p[0])"
    }

    func favourite(_ id: String, _ on: Bool) {
        func set(_ it: inout Item) { if it.userData == nil { it.userData = UserData() }; it.userData?.isFavorite = on }
        if let i = items.firstIndex(where: { $0.id == id }) { set(&items[i]) }
        for s in sections.indices { if let i = sections[s].items.firstIndex(where: { $0.id == id }) { set(&sections[s].items[i]) } }
    }
}

enum PhotoOrder: String, CaseIterable { case oldest = "Oldest first", newest = "Newest first", name = "By name" }

/// What the viewer shows: a list, where in it, and whether it moves on by itself.
struct PhotoShow: Identifiable {
    let id = UUID()
    var feed: PhotoFeed
    var index: Int
    var auto = false
}

// MARK: - Grid

private struct PhotoCell: View {
    let it: Item
    let side: CGFloat
    var open: () -> Void
    var body: some View {
        Button(action: open) {
            ZStack(alignment: .bottomTrailing) {
                Color(hex: 0x18181c)
                if let u = thumb(it) { Pic_(u, radius: 0) }
                else { Image(systemName: isVideoItem(it) ? "video" : "photo").font(.system(size: 22)).foregroundStyle(Color(hex: 0x6a6a70)).frame(maxWidth: .infinity, maxHeight: .infinity) }
                if isVideoItem(it) {
                    HStack(spacing: 3) {
                        Image(systemName: "play.fill").font(.system(size: 9))
                        if it.seconds > 0 { Text(formatTime(it.seconds)).font(.system(size: 11, weight: .semibold)).monospacedDigit() }
                    }
                    .foregroundStyle(.white).shadow(color: .black, radius: 2).padding(5)
                }
                if it.isFavourite { Image(systemName: "heart.fill").font(.system(size: 11)).foregroundStyle(.white).shadow(color: .black, radius: 2).padding(6).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomLeading) }
            }
            .frame(width: side, height: side).clipped().contentShape(Rectangle())
        }
        .buttonStyle(PressStyle()).accessibilityLabel(it.title)
    }
}

private struct FolderTile: View {
    let it: Item
    let w: CGFloat
    var open: () -> Void
    var body: some View {
        Button(action: open) {
            VStack(alignment: .leading, spacing: 6) {
                Group {
                    if let u = thumb(it, 480) { Pic_(u, radius: 14) }
                    else { Color.surfaceHi.overlay(Image(systemName: "folder.fill").font(.system(size: 34)).foregroundStyle(Color(hex: 0x5a5a62))).clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous)) }
                }
                .frame(width: w, height: w * 0.78)
                Text(it.title).font(.q(15)).foregroundStyle(Color(hex: 0xe6e6e6)).lineLimit(1).frame(width: w, alignment: .leading)
            }
        }
        .buttonStyle(PressStyle())
    }
}

/// The squares themselves, and the next page asked for near the end.
private struct PhotoGrid: View {
    let feed: PhotoFeed
    let columns: Int
    var open: (Item) -> Void
    private let gap: CGFloat = 2
    var body: some View {
        let side = ((UIScreen.main.bounds.width - gap * CGFloat(columns - 1)) / CGFloat(columns)).rounded(.down)
        let cols = Array(repeating: GridItem(.fixed(side), spacing: gap), count: columns)
        if feed.items.isEmpty {
            if feed.loading || feed.failed || feed.total == nil {
                LoadGate(failed: feed.failed, retry: { await feed.reload() }) {
                    LazyVGrid(columns: cols, spacing: gap) { ForEach(0..<(columns * 5), id: \.self) { _ in Skeleton(width: side, height: side, radius: 0) } }
                }
            } else {
                Note(feed.kind == .favourites ? "Tap the heart on a photo to keep it here" : feed.kind == .videos ? "No videos here" : "No photos here")
            }
        } else {
            LazyVGrid(columns: cols, alignment: .leading, spacing: gap) {
                if feed.sections.isEmpty { cells(feed.items, side) }
                else {
                    ForEach(feed.sections) { s in
                        Section { cells(s.items, side) } header: {
                            Text(s.title).font(.qb(19)).foregroundStyle(Color.pink).heavy(0.4).frame(maxWidth: .infinity, alignment: .leading).padding(.leading, 20).padding(.top, 18).padding(.bottom, 8)
                        }
                    }
                }
            }
            if !feed.done {
                Group {
                    if feed.failed { Btn(label: "Load more") { Task { await feed.more() } }.frame(maxWidth: 200) } else { ProgressView().tint(Color.pink) }
                }
                .frame(maxWidth: .infinity).padding(.vertical, 24)
            }
        }
    }
    private func cells(_ list: [Item], _ side: CGFloat) -> some View {
        ForEach(list) { it in
            PhotoCell(it: it, side: side) { open(it) }
                .onAppear { if !feed.failed, let i = feed.items.suffix(60).first, it.id == i.id || it.id == feed.items.last?.id { Task { await feed.more() } } }
        }
    }
}

// MARK: - The library and its folders

/// A library with no section of its own, or a folder in one: books, or photos and home videos.
struct OtherLibrary: View {
    let id: String
    @State private var kind: String?
    init(id: String) {
        self.id = id
        _kind = State(initialValue: LibrarySwitcher.others().first { $0.id == id }?.collectionType)
    }
    var body: some View {
        if kind == "books" { BooksScreen(id: id) }
        else { PhotosScreen(id: id, root: kind == "homevideos" || kind == "photos") }
    }
}

struct PhotosScreen: View {
    let id: String
    /// the library's own page, not a folder in it
    let root: Bool
    enum Mode: Hashable { case photos, videos, folders, favourites }
    @Environment(Nav.self) private var nav
    @AppStorage("photoColumns") private var columns = 3
    @AppStorage("photoOrder") private var order = PhotoOrder.oldest
    @State private var mode: Mode
    @State private var feeds: [Mode: PhotoFeed] = [:]
    @State private var folders: [Item] = []
    @State private var foldersLoaded = false
    @State private var foldersFailed = false
    @State private var title = ""
    @State private var year: Int?
    @State private var years: [Int] = []
    @State private var pinched = false
    @State private var busy = false

    init(id: String, root: Bool) {
        self.id = id; self.root = root
        _mode = State(initialValue: root ? .photos : .folders)
    }

    var body: some View {
        Page(refresh: { await refresh() }) {
            if root {
                SegmentedBar(options: [(.photos, "Photos", nil), (.videos, "Videos", nil), (.folders, "Folders", nil), (.favourites, "Favourites", nil)], value: $mode, top: 30)
            } else {
                Text(title.isEmpty ? " " : title).font(.qb(28)).foregroundStyle(Color.pink).heavy(0.8).lineLimit(2).padding(.horizontal, 20).padding(.top, 66)
            }
            tools
            if mode == .folders { folderGrid }
            if mode != .folders || !root, let f = feeds[mode] {
                // a folder with only folders in it has nothing more to say
                if root || !f.items.isEmpty || folders.isEmpty { PhotoGrid(feed: f, columns: columns) { it in show(it, f) } }
            }
        }
        // two fingers: more or fewer photos across
        .simultaneousGesture(MagnifyGesture().onChanged { g in
            guard !pinched, g.magnification > 1.25 || g.magnification < 0.8 else { return }
            pinched = true
            let n = max(2, min(6, columns + (g.magnification > 1 ? -1 : 1)))
            if n != columns { UISelectionFeedbackGenerator().selectionChanged(); withAnimation(.easeInOut(duration: 0.25)) { columns = n } }
        }.onEnded { _ in pinched = false })
        .task(id: mode) { await load() }
        .task { if root { await loadYears() } else if let it = try? await Api.item(id) { title = it.title } }
        .onChange(of: order) { if !root { feeds[.folders] = nil; Task { await load() } } }
    }

    private var tools: some View {
        HStack(spacing: 8) {
            if root, mode == .photos, !years.isEmpty {
                Menu {
                    Button("Newest") { go(nil) }
                    ForEach(years, id: \.self) { y in Button(String(y)) { go(y) } }
                } label: { chip("calendar", year.map(String.init) ?? "Year") }
            }
            if !root, !(feeds[.folders]?.items.isEmpty ?? true) {
                Menu { Picker("Order", selection: $order) { ForEach(PhotoOrder.allCases, id: \.self) { Text($0.rawValue).tag($0) } } } label: { chip("arrow.up.arrow.down", order.rawValue) }
            }
            if mode != .videos && mode != .favourites {
                Button { Task { await shuffle() } } label: { chip("shuffle", "Shuffle") }.disabled(busy)
            }
            Spacer(minLength: 0)
            if mode != .folders, let n = feeds[mode]?.total, n > 0 { Text(n.formatted()).font(.q(14)).foregroundStyle(Color.dimText) }
        }
        .buttonStyle(PressStyle()).padding(.horizontal, 16).padding(.top, 12).padding(.bottom, 10)
    }
    private func chip(_ sf: String, _ t: String) -> some View {
        HStack(spacing: 7) { Image(systemName: sf).font(.system(size: 13, weight: .semibold)); Text(t).font(.q(15)) }
            .foregroundStyle(Color.pink).padding(.horizontal, 14).frame(height: 36).background(Color.surfaceHi, in: Capsule())
    }

    @ViewBuilder private var folderGrid: some View {
        let w = (UIScreen.main.bounds.width - 32 - 12) / 2
        if folders.isEmpty {
            if !foldersLoaded || foldersFailed {
                LoadGate(failed: foldersFailed, retry: { await loadFolders() }) { HStack(spacing: 12) { ForEach(0..<2, id: \.self) { _ in Skeleton(width: w, height: w * 0.78, radius: 14) } }.padding(.horizontal, 16) }
            } else if root { Note("No folders here") }
        } else {
            LazyVGrid(columns: Array(repeating: GridItem(.fixed(w), spacing: 12), count: 2), spacing: 16) {
                ForEach(folders) { f in FolderTile(it: f, w: w) { nav.go(.photos(f.id)) } }
            }
            .padding(.horizontal, 16).padding(.bottom, 18)
        }
    }

    private func refresh() async { feeds[mode] = nil; await load(); if mode == .folders { await loadFolders() } }

    private func load() async {
        if mode == .folders, !foldersLoaded { await loadFolders() }
        if mode == .folders && root { return }
        guard feeds[mode] == nil else { return }
        let f = PhotoFeed(mode == .photos ? .timeline : mode == .videos ? .videos : mode == .favourites ? .favourites : .folder, parent: id, order: order, year: year)
        let m = mode
        feeds[m] = f
        await f.more()
        // a library of home videos only
        if root, m == .photos, mode == .photos, f.total == 0 { mode = .videos }
    }

    private func loadFolders() async {
        foldersFailed = false
        let got = try? await Api.items(["ParentId": id, "IncludeItemTypes": "Folder,PhotoAlbum", "SortBy": "SortName", "SortOrder": "Ascending", "Limit": 2000, "EnableImageTypes": "Primary", "ImageTypeLimit": 1])
        if let got { folders = got }
        foldersFailed = got == nil
        foldersLoaded = true
    }

    /// the first and last years with photos (the server can't list them all quickly; an empty one lands on the year before it)
    private func loadYears() async {
        func edge(_ o: String) async -> Int? {
            let r = try? await Api.items(["ParentId": id, "Recursive": true, "IncludeItemTypes": "Photo", "SortBy": "PremiereDate", "SortOrder": o, "Limit": 1, "Fields": "PremiereDate",
                                          "MinPremiereDate": "1950-01-01T00:00:00Z", "MaxPremiereDate": ISO8601DateFormatter().string(from: Date().addingTimeInterval(86400))])
            return (r?.first?.premiereDate?.prefix(4)).flatMap { Int($0) }
        }
        guard let a = await edge("Ascending"), let b = await edge("Descending"), a < b else { return }
        years = Array((a...b).reversed())
    }
    private func go(_ y: Int?) {
        year = y
        feeds[.photos] = nil
        Task { await load() }
    }

    private func show(_ it: Item, _ f: PhotoFeed) {
        nav.photos = PhotoShow(feed: f, index: f.items.firstIndex { $0.id == it.id } ?? 0)
    }

    private func shuffle() async {
        busy = true
        defer { busy = false }
        let f = PhotoFeed(.random, parent: id)
        await f.more()
        if !f.items.isEmpty { nav.photos = PhotoShow(feed: f, index: 0, auto: true) }
    }
}

// MARK: - The viewer

/// One picture that can be zoomed. Shared by the photo viewer and by comics.
struct PagerSource {
    var count: Int
    /// what is on the phone already, shown at once
    var low: (Int) -> UIImage?
    /// the picture; `big`: sharper, once it is zoomed into
    var load: (Int, _ big: Bool) async -> UIImage?
    var video: (Int) -> Bool = { _ in false }
}

private final class ZoomPage: UIViewController, UIScrollViewDelegate {
    let index: Int
    let src: PagerSource
    let scroll = UIScrollView()
    let pic = UIImageView()
    private let spin = UIActivityIndicatorView(style: .medium)
    private var big = false
    var onPlay: () -> Void = {}
    private var job: Task<Void, Never>?

    init(_ i: Int, _ s: PagerSource) { index = i; src = s; super.init(nibName: nil, bundle: nil) }
    required init?(coder: NSCoder) { nil }
    deinit { job?.cancel() }

    override func viewDidLoad() {
        super.viewDidLoad()
        scroll.delegate = self
        scroll.minimumZoomScale = 1; scroll.maximumZoomScale = src.video(index) ? 1 : 6
        scroll.showsHorizontalScrollIndicator = false; scroll.showsVerticalScrollIndicator = false
        scroll.contentInsetAdjustmentBehavior = .never; scroll.decelerationRate = .fast
        view.addSubview(scroll); scroll.addSubview(pic)
        spin.color = .white; spin.hidesWhenStopped = true; view.addSubview(spin)
        pic.image = src.low(index)
        if src.video(index) {
            var c = UIButton.Configuration.plain()
            c.image = UIImage(systemName: "play.fill", withConfiguration: UIImage.SymbolConfiguration(pointSize: 46)); c.baseForegroundColor = .white
            let b = UIButton(configuration: c, primaryAction: UIAction { [weak self] _ in self?.onPlay() })
            b.accessibilityLabel = "Play"; b.layer.shadowOpacity = 0.6; b.layer.shadowRadius = 8; b.layer.shadowOffset = .zero
            b.translatesAutoresizingMaskIntoConstraints = false
            view.addSubview(b)
            NSLayoutConstraint.activate([b.centerXAnchor.constraint(equalTo: view.centerXAnchor), b.centerYAnchor.constraint(equalTo: view.centerYAnchor),
                                         b.widthAnchor.constraint(equalToConstant: 100), b.heightAnchor.constraint(equalToConstant: 100)])
        }
        if pic.image == nil { spin.startAnimating() }
        let i = index, s = src
        job = Task { [weak self] in
            let img = await s.load(i, false)
            guard let self, !Task.isCancelled else { return }
            self.spin.stopAnimating()
            if let img { self.put(img) }
        }
    }
    private func put(_ i: UIImage) {
        let first = pic.image == nil, shape = pic.image.map { $0.size.width / max(1, $0.size.height) }
        pic.image = i
        // only a change of shape needs a new layout (it would undo a zoom)
        if first || abs((shape ?? 0) - i.size.width / max(1, i.size.height)) > 0.02 { laid = .zero; view.setNeedsLayout() }
    }
    private var laid = CGSize.zero
    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        spin.center = CGPoint(x: view.bounds.midX, y: view.bounds.midY)
        guard laid != view.bounds.size else { return }
        laid = view.bounds.size
        scroll.zoomScale = 1
        scroll.frame = view.bounds
        guard let s = pic.image?.size, s.width > 0, s.height > 0 else { return }
        let k = min(laid.width / s.width, laid.height / s.height)
        pic.frame = CGRect(x: 0, y: 0, width: s.width * k, height: s.height * k)
        scroll.contentSize = pic.frame.size
        centre()
    }
    private func centre() {
        let x = max(0, (scroll.bounds.width - scroll.contentSize.width) / 2), y = max(0, (scroll.bounds.height - scroll.contentSize.height) / 2)
        scroll.contentInset = UIEdgeInsets(top: y, left: x, bottom: y, right: x)
    }
    func viewForZooming(in scrollView: UIScrollView) -> UIView? { pic }
    func scrollViewDidZoom(_ scrollView: UIScrollView) {
        centre()
        guard scroll.zoomScale > 1.3, !big else { return }
        big = true
        let i = index, s = src
        Task { [weak self] in if let img = await s.load(i, true) { self?.pic.image = img } }
    }
    func toggle(at p: CGPoint) {
        guard scroll.maximumZoomScale > 1 else { return }
        if scroll.zoomScale > 1.05 { scroll.setZoomScale(1, animated: true); return }
        let q = view.convert(p, to: pic), w = scroll.bounds.width / 2.6, h = scroll.bounds.height / 2.6
        scroll.zoom(to: CGRect(x: q.x - w / 2, y: q.y - h / 2, width: w, height: h), animated: true)
    }
    var zoomed: Bool { scroll.zoomScale > 1.02 }
}

/// Swiping between pictures, only the ones either side kept in memory (the library has tens of thousands).
struct PhotoPager: UIViewControllerRepresentable {
    let src: PagerSource
    @Binding var index: Int
    var onTap: (CGFloat) -> Void // where across the screen, 0 to 1
    var onPull: ((CGFloat, _ ended: Bool, _ speed: CGFloat) -> Void)?
    var onPlay: (Int) -> Void = { _ in }

    func makeCoordinator() -> C { C(self) }
    func makeUIViewController(context: Context) -> UIPageViewController {
        let v = UIPageViewController(transitionStyle: .scroll, navigationOrientation: .horizontal, options: [.interPageSpacing: 16])
        let c = context.coordinator
        v.dataSource = c; v.delegate = c; v.view.backgroundColor = .clear
        c.host = v
        v.setViewControllers([c.page(index)], direction: .forward, animated: false)
        let two = UITapGestureRecognizer(target: c, action: #selector(C.double(_:))); two.numberOfTapsRequired = 2
        let one = UITapGestureRecognizer(target: c, action: #selector(C.single(_:))); one.require(toFail: two)
        let pull = UIPanGestureRecognizer(target: c, action: #selector(C.pull(_:))); pull.delegate = c; pull.maximumNumberOfTouches = 1
        [two, one, pull].forEach { v.view.addGestureRecognizer($0) }
        return v
    }
    func updateUIViewController(_ v: UIPageViewController, context: Context) {
        let c = context.coordinator
        c.p = self
        guard let cur = v.viewControllers?.first as? ZoomPage, cur.index != index, !c.moving else { return }
        c.moving = true
        v.setViewControllers([c.page(index)], direction: index > cur.index ? .forward : .reverse, animated: true) { _ in c.moving = false }
    }

    final class C: NSObject, UIPageViewControllerDataSource, UIPageViewControllerDelegate, UIGestureRecognizerDelegate {
        var p: PhotoPager
        weak var host: UIPageViewController?
        var moving = false
        init(_ p: PhotoPager) { self.p = p }
        private var now: ZoomPage? { host?.viewControllers?.first as? ZoomPage }
        fileprivate func page(_ i: Int) -> ZoomPage { let z = ZoomPage(i, p.src); z.onPlay = { [weak self] in self?.p.onPlay(i) }; return z }
        func pageViewController(_ v: UIPageViewController, viewControllerBefore c: UIViewController) -> UIViewController? {
            guard let i = (c as? ZoomPage)?.index, i > 0 else { return nil }
            return page(i - 1)
        }
        func pageViewController(_ v: UIPageViewController, viewControllerAfter c: UIViewController) -> UIViewController? {
            guard let i = (c as? ZoomPage)?.index, i + 1 < p.src.count else { return nil }
            return page(i + 1)
        }
        func pageViewController(_ v: UIPageViewController, didFinishAnimating f: Bool, previousViewControllers: [UIViewController], transitionCompleted ok: Bool) {
            if ok, let i = now?.index { p.index = i }
        }
        @objc func single(_ g: UITapGestureRecognizer) { p.onTap(g.location(in: g.view).x / max(1, g.view?.bounds.width ?? 1)) }
        @objc func double(_ g: UITapGestureRecognizer) { now?.toggle(at: g.location(in: now?.view)) }
        @objc func pull(_ g: UIPanGestureRecognizer) {
            let y = g.translation(in: g.view?.superview).y, v = g.velocity(in: g.view?.superview).y
            switch g.state {
            case .changed: p.onPull?(y, false, v)
            case .ended: p.onPull?(y, true, v)
            case .cancelled, .failed: p.onPull?(0, true, 0)
            default: break
            }
        }
        func gestureRecognizerShouldBegin(_ g: UIGestureRecognizer) -> Bool {
            guard let g = g as? UIPanGestureRecognizer, p.onPull != nil, now?.zoomed != true else { return false }
            let v = g.velocity(in: g.view)
            return v.y > 0 && v.y > abs(v.x) * 1.3
        }
    }
}

struct PhotoViewer: View {
    let show: PhotoShow
    var close: () -> Void
    @Environment(Nav.self) private var nav
    private let settings = Settings.shared
    @State private var index: Int
    @State private var slide: Bool
    @State private var chrome: Bool
    @State private var pull: CGFloat = 0
    @State private var leaving = false
    @State private var info: [(String, String)]?
    @State private var sharing = false

    init(show: PhotoShow, close: @escaping () -> Void) {
        self.show = show; self.close = close
        _index = State(initialValue: show.index); _slide = State(initialValue: show.auto); _chrome = State(initialValue: !show.auto)
    }

    var body: some View {
        let list = show.feed.items
        let cur = list.indices.contains(index) ? list[index] : nil
        GeometryReader { geo in
            let wide = geo.size.width > geo.size.height
            ZStack {
                Color.black.opacity(leaving ? 0 : 1 - min(0.7, pull / 500))
                PhotoPager(src: source(list), index: $index, onTap: { _ in tapped() }, onPull: pulled, onPlay: { i in nav.play = PlayRequest(itemId: list[i].id) })
                    .scaleEffect(1 - min(0.25, pull / 1600)).offset(y: pull).opacity(leaving ? 0 : 1)
                VStack(spacing: 0) {
                    HStack(spacing: 10) {
                        disc("chevron.down", "Close", close)
                        VStack(spacing: 1) {
                            Text(Self.day(cur)).font(.q(16)).foregroundStyle(Color(hex: 0xf2f2f2)).lineLimit(1)
                            Text(slide ? "\(settings.slideDelay) s each" : cur?.title ?? "").font(.q(12)).foregroundStyle(Color(hex: 0xc4c4c4)).lineLimit(1)
                        }
                        .frame(maxWidth: .infinity).shadow(color: .black.opacity(0.7), radius: 4)
                        Color.clear.frame(width: 44, height: 44)
                    }
                    Spacer(minLength: 0)
                    if let info { panel(info).padding(.bottom, 10) }
                    HStack(spacing: 0) {
                        tool(sharing ? "ellipsis" : "square.and.arrow.up", "Share") { if let cur { Task { await share(cur) } } }
                        tool(cur?.isFavourite == true ? "heart.fill" : "heart", "Favourite", on: cur?.isFavourite == true) { if let cur { heart(cur) } }
                        tool(slide ? "pause.fill" : "play.rectangle.on.rectangle", slide ? "Pause" : "Slideshow", on: slide) { slide.toggle(); if slide { withAnimation(.easeOut(duration: 0.2)) { chrome = false; info = nil } } }
                        tool("info.circle", "Info", on: info != nil) { if info != nil { withAnimation(.easeOut(duration: 0.2)) { info = nil } } else if let cur { Task { await details(cur) } } }
                    }
                    .padding(.horizontal, 8)
                    .background { Color.clear.glassEffect(.regular.tint(Color.bg.opacity(0.45)), in: RoundedRectangle(cornerRadius: 26, style: .continuous)).allowsHitTesting(false) }
                }
                .padding(.horizontal, wide ? 60 : 16).padding(.top, wide ? 16 : Insets.top + 4).padding(.bottom, wide ? 14 : Insets.bottom + 8)
                .opacity(chrome && pull == 0 && !leaving ? 1 : 0).allowsHitTesting(chrome && pull == 0)
                .animation(.easeOut(duration: 0.15), value: pull == 0)
            }
        }
        .ignoresSafeArea()
        .persistentSystemOverlays(chrome ? .automatic : .hidden).statusBarHidden(!chrome)
        .onAppear { Orient.set(.allButUpsideDown); UIApplication.shared.isIdleTimerDisabled = slide }
        .onDisappear { UIApplication.shared.isIdleTimerDisabled = false; if nav.play == nil { Orient.set(.portrait) } }
        .onChange(of: nav.play == nil) { _, back in if back { Task { try? await Task.sleep(for: .milliseconds(400)); if nav.photos != nil { Orient.set(.allButUpsideDown) } } } }
        .onChange(of: slide) { _, on in UIApplication.shared.isIdleTimerDisabled = on }
        .onChange(of: index) { _, i in info = nil; if i > list.count - 20 { Task { await show.feed.more() } } }
        .task(id: "\(slide)|\(index)|\(settings.slideDelay)|\(nav.play == nil)") {
            guard slide, nav.play == nil else { return }
            try? await Task.sleep(for: .seconds(max(2, min(60, settings.slideDelay))))
            if !Task.isCancelled { index = index + 1 < show.feed.items.count ? index + 1 : 0 }
        }
    }

    private func source(_ list: [Item]) -> PagerSource {
        PagerSource(count: list.count, low: { i in thumb(list[i]).flatMap { ImageStore.shared.cached($0) } },
                    load: { i, big in
                        // with no connection, or for a video, the small one is better than nothing
                        if let u = full(list[i], big ? 4400 : 2000), let p = await ImageStore.shared.load(u) { return p }
                        guard let t = thumb(list[i]) else { return nil }
                        return await ImageStore.shared.load(t)
                    }, video: { isVideoItem(list[$0]) })
    }

    private func tapped() {
        if info != nil { withAnimation(.easeOut(duration: 0.2)) { info = nil }; return }
        withAnimation(.easeOut(duration: 0.2)) { chrome.toggle() }
    }
    private func pulled(_ y: CGFloat, _ ended: Bool, _ speed: CGFloat) {
        guard ended else { pull = max(0, y); return }
        if y > 130 || (y > 20 && speed > 900) { withAnimation(.easeOut(duration: 0.2)) { leaving = true; pull = max(pull, 300) }; close() }
        else { withAnimation(.spring(response: 0.32, dampingFraction: 0.8)) { pull = 0 } }
    }

    private static func day(_ it: Item?) -> String {
        guard let it, let s = it.premiereDate ?? it.dateCreated, let d = ISO8601DateFormatter.flexible(s) else { return it?.title ?? "" }
        return d.formatted(date: .long, time: .omitted)
    }

    private func heart(_ it: Item) {
        let on = !it.isFavourite
        show.feed.favourite(it.id, on)
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        Task { if await !Api.setFavourite(it.id, on) { show.feed.favourite(it.id, !on) } }
    }

    /// the original file, not the smaller copy on screen
    private func share(_ it: Item) async {
        guard !sharing, let u = Api.url("/Items/\(it.id)/Download") else { return }
        sharing = true
        defer { sharing = false }
        var r = URLRequest(url: u)
        r.setValue(Session.shared.authHeader(), forHTTPHeaderField: "Authorization")
        var file: URL?
        if let (tmp, resp) = try? await Api.pictures.download(for: r), let h = resp as? HTTPURLResponse, h.statusCode == 200 {
            let name = (h.suggestedFilename ?? it.title + ".jpg").replacingOccurrences(of: "/", with: "-")
            let to = FileManager.default.temporaryDirectory.appendingPathComponent(name)
            try? FileManager.default.removeItem(at: to)
            if (try? FileManager.default.moveItem(at: tmp, to: to)) != nil { file = to }
        }
        if file == nil, !isVideoItem(it), let u = full(it, 4400), let d = await ImageStore.shared.load(u)?.jpegData(compressionQuality: 0.95) {
            let to = FileManager.default.temporaryDirectory.appendingPathComponent("Photo.jpg")
            if (try? d.write(to: to)) != nil { file = to }
        }
        guard let file, var top = Insets.window?.rootViewController else { Confirm.shared.ask(Notice(title: "Couldn’t get the photo", message: "Check the connection and try again.")); return }
        while let p = top.presentedViewController { top = p }
        let a = UIActivityViewController(activityItems: [file], applicationActivities: nil)
        a.completionWithItemsHandler = { _, _, _, _ in try? FileManager.default.removeItem(at: file) }
        a.popoverPresentationController?.sourceView = top.view
        top.present(a, animated: true)
    }

    private func details(_ it: Item) async {
        let o = (try? await Api.request("/Items", query: ["userId": Api.uid, "Ids": it.id, "Fields": "Path,Width,Height,DateCreated,PremiereDate,Overview"]))
            .flatMap { (try? JSONSerialization.jsonObject(with: $0)) as? [String: Any] }.flatMap { ($0["Items"] as? [[String: Any]])?.first } ?? [:]
        var r: [(String, String)] = []
        if let s = it.premiereDate, let d = ISO8601DateFormatter.flexible(s) { r.append(("Taken", d.formatted(date: .long, time: .shortened))) }
        let cam = [o["CameraMake"], o["CameraModel"]].compactMap { $0 as? String }.joined(separator: " ")
        if !cam.isEmpty { r.append(("Camera", cam)) }
        var lens: [String] = []
        if let a = o["Aperture"] as? Double { lens.append("ƒ/" + a.formatted(.number.precision(.fractionLength(0...1)))) }
        if let e = o["ExposureTime"] as? Double, e > 0 { lens.append(e < 1 ? "1/\(Int((1 / e).rounded())) s" : "\(e.formatted()) s") }
        if let i = o["IsoSpeedRating"] as? Int { lens.append("ISO \(i)") }
        if let f = o["FocalLength"] as? Double { lens.append("\(Int(f.rounded())) mm") }
        if !lens.isEmpty { r.append(("Settings", lens.joined(separator: "  "))) }
        if let w = o["Width"] as? Int, let h = o["Height"] as? Int, w > 0 { r.append(("Size", "\(w) × \(h)")) }
        r.append(("Name", it.title))
        if let p = o["Path"] as? String { r.append(("Folder", p.replacingOccurrences(of: "\\", with: "/").split(separator: "/").dropLast().last.map(String.init) ?? "")) }
        withAnimation(.easeOut(duration: 0.2)) { info = r.filter { !$0.1.isEmpty } }
    }

    private func panel(_ rows: [(String, String)]) -> some View {
        VStack(alignment: .leading, spacing: 9) {
            ForEach(rows, id: \.0) { r in
                HStack(alignment: .firstTextBaseline, spacing: 12) {
                    Text(r.0).font(.q(14)).foregroundStyle(Color(hex: 0xb8b8b8)).frame(width: 66, alignment: .leading)
                    Text(r.1).font(.q(14)).foregroundStyle(Color(hex: 0xf2f2f2)).lineLimit(2)
                    Spacer(minLength: 0)
                }
            }
        }
        .padding(18).frame(maxWidth: 420)
        .background { Color.clear.glassEffect(.regular.tint(Color.bg.opacity(0.6)), in: RoundedRectangle(cornerRadius: 26, style: .continuous)).allowsHitTesting(false) }
        .transition(.opacity)
    }
    private func disc(_ sf: String, _ label: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: sf).font(.system(size: 17, weight: .semibold)).foregroundStyle(.white).frame(width: 44, height: 44)
                .background { Color.clear.glassEffect(.regular.tint(Color.bg.opacity(0.35)), in: Circle()).allowsHitTesting(false) }.contentShape(Circle())
        }
        .buttonStyle(PressStyle()).accessibilityLabel(label)
    }
    private func tool(_ sf: String, _ label: String, on: Bool = false, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 4) {
                Image(systemName: sf).font(.system(size: 18, weight: .medium)).frame(height: 22)
                Text(label).font(.q(12)).lineLimit(1).fixedSize()
            }
            .foregroundStyle(on ? Color.pink : Color(hex: 0xf2f2f2)).frame(width: 78, height: 54).contentShape(Rectangle())
        }
        .buttonStyle(PressStyle())
    }
}
