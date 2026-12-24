import SwiftUI
import UIKit

// The book library, a book's own page, and the books kept on the phone.

// MARK: - Kept on the phone

/// A book opened once stays on the phone, so it opens at once and with no connection.
struct SavedBook: Codable {
    var id: String
    var title: String
    var author: String?
    var kind: String // epub, pdf, cbz
    /// how far through (0 to 1), and exactly where
    var place = 0.0
    var part = 0
    var partPlace = 0.0
    var pages: Int?
    var done = false
    var needsSync = false
    var opened: Date?
}

/// A bookmark, or a passage highlighted (`start`..<`end`: its characters within the part's text).
struct BookNote: Codable, Identifiable, Equatable {
    var id = UUID().uuidString
    var part: Int
    var partPlace: Double
    var place: Double
    var text: String
    var start: Int?
    var end: Int?
    var added = Date()
    var isLight: Bool { start != nil }
}

@MainActor @Observable
final class BookStore {
    static let shared = BookStore()
    private(set) var books: [String: SavedBook] = [:]
    /// being fetched: how far along
    private(set) var getting: [String: Double] = [:]
    @ObservationIgnored private var jobs: [String: Task<SavedBook, Error>] = [:]
    @ObservationIgnored private let root: URL
    @ObservationIgnored private var covers: [String: UIImage] = [:]

    private init() {
        var r = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("Books", isDirectory: true)
        try? FileManager.default.createDirectory(at: r, withIntermediateDirectories: true)
        var v = URLResourceValues(); v.isExcludedFromBackup = true // they can be fetched again
        try? r.setResourceValues(v)
        root = r
        if let d = try? Data(contentsOf: r.appendingPathComponent("books.json")), let b = try? JSONDecoder().decode([String: SavedBook].self, from: d) { books = b }
        if let d = try? Data(contentsOf: r.appendingPathComponent("notes.json")), let n = try? JSONDecoder().decode([String: [BookNote]].self, from: d) { notes = n }
        if let d = try? Data(contentsOf: r.appendingPathComponent("left.json")), let l = try? JSONDecoder().decode([String: SavedBook].self, from: d) { left = l }
    }
    /// Bookmarks and highlights, kept on this phone. Removing the book leaves them, for when it is downloaded again.
    private(set) var notes: [String: [BookNote]] = [:]
    func add(_ n: BookNote, to id: String) { notes[id, default: []].append(n); notes[id]!.sort { ($0.part, $0.start ?? 0, $0.partPlace) < ($1.part, $1.start ?? 0, $1.partPlace) }; saveNotes() }
    func drop(_ ids: Set<String>, from id: String) { notes[id]?.removeAll { ids.contains($0.id) }; saveNotes() }
    private func saveNotes() { if let d = try? JSONEncoder().encode(notes) { try? d.write(to: root.appendingPathComponent("notes.json"), options: .atomic) } }

    /// Downloads without opening it.
    func download(_ it: Item) {
        guard !has(it.id), getting[it.id] == nil else { return }
        fetching[it.id] = it
        Task {
            defer { fetching[it.id] = nil }
            do { _ = try await get(it) } catch {
                if error is CancellationError || (error as? URLError)?.code == .cancelled { return }
                Confirm.shared.ask(Notice(title: "Couldn’t download the book", message: (error as? ApiError)?.message ?? (error as? BookError)?.errorDescription ?? "Check the connection and try again."))
            }
        }
    }
    func stop(_ id: String) { jobs[id]?.cancel() }
    /// asked for with the Download button and still coming
    private(set) var fetching: [String: Item] = [:]

    private func save() { if let d = try? JSONEncoder().encode(books) { try? d.write(to: root.appendingPathComponent("books.json"), options: .atomic) } }

    func dir(_ id: String) -> URL { root.appendingPathComponent(id, isDirectory: true) }
    func has(_ id: String) -> Bool { books[id] != nil }
    var bytes: Int64 { Disk.size(root) }

    func cover(_ id: String) -> UIImage? {
        if let c = covers[id] { return c }
        guard books[id] != nil, let i = UIImage(contentsOfFile: dir(id).appendingPathComponent("cover.jpg").path) else { return nil }
        covers[id] = i
        return i
    }

    private final class Watch: NSObject, URLSessionTaskDelegate {
        var seen: NSKeyValueObservation?
        let tell: @Sendable (Double) -> Void
        init(_ t: @escaping @Sendable (Double) -> Void) { tell = t }
        func urlSession(_ session: URLSession, didCreateTask task: URLSessionTask) {
            seen = task.progress.observe(\.fractionCompleted) { [tell] p, _ in tell(p.fractionCompleted) }
        }
    }

    static func kind(_ it: Item) -> String { ((it.path ?? "").replacingOccurrences(of: "\\", with: "/") as NSString).pathExtension.lowercased() }

    /// The book, fetched and unpacked if it isn't here yet.
    func get(_ it: Item) async throws -> SavedBook {
        if let b = books[it.id] { return b }
        if let j = jobs[it.id] { return try await j.value }
        let id = it.id, kind = Self.kind(it), to = dir(id)
        guard ["epub", "pdf", "cbz"].contains(kind) else { throw BookError.kind(kind.isEmpty ? "these" : kind) }
        let j = Task { () throws -> SavedBook in
            getting[id] = 0
            defer { getting[id] = nil; jobs[id] = nil }
            guard let u = Api.url("/Items/\(id)/Download") else { throw BookError.bad }
            var r = URLRequest(url: u)
            r.setValue(Session.shared.authHeader(), forHTTPHeaderField: "Authorization")
            let w = Watch { f in Task { @MainActor in if BookStore.shared.getting[id] != nil { BookStore.shared.getting[id] = f } } }
            let (tmp, resp) = try await Api.pictures.download(for: r, delegate: w)
            let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
            guard code == 200 else { throw ApiError(status: code, message: code == 403 ? "This account isn’t allowed to download, which reading needs" : "The server couldn’t send the book (\(code))") }
            var b = SavedBook(id: id, title: it.title, author: it.people?.first { $0.type == "Author" }?.name, kind: kind)
            let meta = try await Task.detached(priority: .userInitiated) { () throws -> (String?, String?) in
                let fm = FileManager.default
                do {
                    try? fm.removeItem(at: to)
                    try fm.createDirectory(at: to, withIntermediateDirectories: true)
                    var pic: UIImage?, author: String?
                    switch kind {
                    case "epub":
                        try Zip.unpack(tmp, to: to.appendingPathComponent("book"))
                        let e = try Epub(to.appendingPathComponent("book"))
                        pic = e.cover.flatMap { UIImage(contentsOfFile: $0.path) }; author = e.author
                    case "cbz":
                        try Zip.unpack(tmp, to: to.appendingPathComponent("book")) { ["jpg", "jpeg", "png", "webp", "gif"].contains(($0 as NSString).pathExtension.lowercased()) && !$0.hasPrefix("__MACOSX") }
                        let p = Comic.pages(to.appendingPathComponent("book"))
                        guard let f = p.first else { throw BookError.bad }
                        pic = UIImage(contentsOfFile: f.path)
                    default:
                        try fm.moveItem(at: tmp, to: to.appendingPathComponent("book.pdf"))
                        guard let c = PdfPages.cover(to.appendingPathComponent("book.pdf")) else { throw BookError.bad }
                        pic = c
                    }
                    if let p = pic, p.size.width > 0, p.size.height > 0 {
                        let k = min(1, 900 / max(p.size.width, p.size.height)), s = CGSize(width: p.size.width * k, height: p.size.height * k)
                        let f = UIGraphicsImageRendererFormat(); f.scale = 1
                        let small = UIGraphicsImageRenderer(size: s, format: f).image { _ in p.draw(in: CGRect(origin: .zero, size: s)) }
                        try? small.jpegData(compressionQuality: 0.85)?.write(to: to.appendingPathComponent("cover.jpg"))
                    }
                    return (nil, author)
                } catch { try? fm.removeItem(at: to); throw error }
            }.value
            if b.author == nil, let a = meta.1, !a.isEmpty { b.author = a }
            if let l = left[id] { b.place = l.place; b.part = l.part; b.partPlace = l.partPlace; b.done = l.done; b.needsSync = l.needsSync; b.opened = l.opened }
            books[id] = b
            if left[id] == nil { catchUp(it, asked: Date()) } else { left[id] = nil } // read on another device before: from there
            save()
            return books[id] ?? b
        }
        jobs[id] = j
        return try await j.value
    }

    func remove(_ id: String) {
        Task {
            if books[id]?.needsSync == true { await sync() } // its place goes to the server first
            if let b = books[id] { left[id] = b } // the exact place, for when it is downloaded again (and for the server, if it couldn't be told)
            books[id] = nil; covers[id] = nil
            try? FileManager.default.removeItem(at: dir(id))
            save()
        }
    }
    /// where removed books were left
    @ObservationIgnored private var left: [String: SavedBook] = [:] { didSet { if let d = try? JSONEncoder().encode(left) { try? d.write(to: root.appendingPathComponent("left.json"), options: .atomic) } } }

    // MARK: the place

    /// What the server keeps for a book: the web app's own measure, so the two carry on from each other. (An EPUB's is ten million
    /// times how far through it is, the others' ten thousand times the page.)
    static func ticks(_ b: SavedBook) -> Int64 { b.kind == "epub" ? Int64(b.place * 1e7) : Int64(Double(b.part) * 1e4) }

    /// Another device may have read further: its place is taken unless this phone has one the server hasn't heard of.
    /// `it` must be the server's answer from now, asked for at `asked`: one saved earlier, or from before the last page turned here, has an old place.
    func catchUp(_ it: Item, asked: Date) {
        guard var b = books[it.id], !b.needsSync, (b.opened ?? .distantPast) < asked, let ud = it.userData else { return }
        let t = ud.playbackPositionTicks ?? 0
        b.done = ud.played ?? false
        if b.kind == "epub" {
            let f = Double(t) / 1e7
            if abs(f - b.place) > 0.01, f <= 1 { b.place = f; b.part = -1 } // -1: worked out from the whole when it opens
        } else if Int(t / 10_000) != b.part { b.part = Int(t / 10_000) }
        books[it.id] = b
        save()
    }

    /// Opened, where it was left.
    func landed(_ id: String, part: Int, partPlace: Double, pages: Int?) {
        guard var b = books[id] else { return }
        if b.part < 0 { b.part = part; b.partPlace = partPlace }
        b.pages = pages ?? b.pages; b.opened = Date()
        books[id] = b
        save()
    }
    func moved(_ id: String, place: Double, part: Int, partPlace: Double, pages: Int?) {
        guard var b = books[id] else { return }
        b.place = place; b.part = part; b.partPlace = partPlace; b.pages = pages ?? b.pages; b.opened = Date(); b.needsSync = true
        b.done = place >= 0.985
        books[id] = b
        save()
    }
    func setDone(_ it: Item, _ on: Bool) {
        if books[it.id] != nil { books[it.id]!.done = on; books[it.id]!.needsSync = false; if on { books[it.id]!.place = 0; books[it.id]!.part = 0; books[it.id]!.partPlace = 0 }; save() }
    }

    /// Sends the places read since the server last heard.
    func sync() async {
        for b in Array(books.values) + Array(left.values) where b.needsSync {
            let body: [String: Any] = ["PlaybackPositionTicks": b.done ? 0 : Self.ticks(b), "Played": b.done]
            guard (try? await Api.request("/UserItems/\(b.id)/UserData", query: ["userId": Api.uid], method: "POST", body: body, quiet: true)) != nil else { continue }
            if left[b.id]?.place == b.place { left[b.id]?.needsSync = false }
            if books[b.id]?.place == b.place { books[b.id]?.needsSync = false }
        }
        save()
    }
}

// MARK: - A cover

struct BookCover: View {
    let it: Item
    let w: CGFloat
    var radius: CGFloat = 8
    private let store = BookStore.shared
    var body: some View {
        Group {
            if it.imageTag("Primary") != nil { Pic_(Pic.poster(it, h: 600), radius: 0) }
            else if store.has(it.id), let c = store.cover(it.id) { Image(uiImage: c).resizable().scaledToFill() }
            else {
                // no cover anywhere: one of its own
                let hue = genreHue(it.title.isEmpty ? "x" : it.title)
                LinearGradient(colors: [Color(h: hue, s: 30, l: 30), Color(h: hue, s: 34, l: 16)], startPoint: .topLeading, endPoint: .bottomTrailing)
                    .overlay(alignment: .leading) { Color.black.opacity(0.22).frame(width: max(3, w * 0.05)) }
                    .overlay(alignment: .topLeading) {
                        Text(it.title).font(.qb(max(11, w * 0.125))).foregroundStyle(.white.opacity(0.92)).lineLimit(6).multilineTextAlignment(.leading)
                            .padding(.leading, w * 0.13).padding(.trailing, w * 0.07).padding(.top, w * 0.14)
                    }
            }
        }
        .frame(width: w, height: w * 1.5).clipShape(RoundedRectangle(cornerRadius: radius, style: .continuous))
    }
}

/// How far through a book is: the phone's own place, else the server's.
@MainActor private func readPart(_ it: Item) -> (f: Double, done: Bool) {
    if let b = BookStore.shared.books[it.id], b.opened != nil || b.needsSync { return (b.place, b.done) }
    let t = Double(it.userData?.playbackPositionTicks ?? 0)
    return (BookStore.kind(it) == "epub" ? min(1, t / 1e7) : t > 0 ? 0.02 : 0, it.userData?.played ?? false)
}

// MARK: - The library

struct BooksScreen: View {
    let id: String
    @Environment(Nav.self) private var nav
    @State private var list: [Item] = []
    @State private var loaded = false
    @State private var failed = false
    @AppStorage("bookOrder") private var order = "title"
    private let store = BookStore.shared

    private func query() -> [String: Any?] {
        ["ParentId": id, "Recursive": true, "IncludeItemTypes": "Book", "SortBy": "SortName", "Limit": 5000, "Fields": "Path,People,Overview,DateCreated", "EnableImageTypes": "Primary", "ImageTypeLimit": 1]
    }

    var body: some View {
        let w = ((UIScreen.main.bounds.width - 40 - 32) / 3).rounded(.down)
        let reading = list.filter { let r = readPart($0); return r.f > 0 && !r.done }.sorted { (store.books[$0.id]?.opened ?? .distantPast) > (store.books[$1.id]?.opened ?? .distantPast) }
        let all = order == "added" ? list.sorted { ($0.dateCreated ?? "") > ($1.dateCreated ?? "") } : list
        Page(refresh: { await load() }) {
            if list.isEmpty {
                if !loaded || failed {
                    LoadGate(failed: failed, retry: { await load() }) {
                        HStack(spacing: 16) { ForEach(0..<3, id: \.self) { _ in Skeleton(width: w, height: w * 1.5, radius: 8) } }.padding(.horizontal, 20).padding(.top, 24)
                    }
                } else { Note("No books here yet").padding(.top, 40) }
            } else {
                if !reading.isEmpty {
                    head("Continue reading")
                    ScrollView(.horizontal, showsIndicators: false) { HStack(spacing: 12) { ForEach(reading) { keep($0) } }.padding(.horizontal, 20) }
                }
                HStack {
                    head("All books")
                    Spacer()
                    Menu { Picker("Order", selection: $order) { Text("By title").tag("title"); Text("Newest first").tag("added") } } label: {
                        Image(systemName: "arrow.up.arrow.down").font(.system(size: 15, weight: .semibold)).foregroundStyle(Color.pink).frame(width: 44, height: 44).contentShape(Rectangle())
                    }
                    .padding(.trailing, 10).padding(.top, 20).accessibilityLabel("Order")
                }
                LazyVGrid(columns: Array(repeating: GridItem(.fixed(w), spacing: 16, alignment: .top), count: 3), alignment: .leading, spacing: 20) {
                    ForEach(all) { it in
                        Button { nav.go(.book(it.id)) } label: { tile(it, w) }.buttonStyle(PressStyle()).offline(store.has(it.id))
                            .contextMenu {
                                Button("Read", systemImage: "book") { Task { await nav.read(it) } }
                                if store.has(it.id) { Button("Remove download", systemImage: "trash", role: .destructive) { store.remove(it.id) } }
                                else if store.getting[it.id] != nil { Button("Stop the download", systemImage: "stop.circle") { store.stop(it.id) } }
                                else { Button("Download", systemImage: "arrow.down.circle") { store.download(it) } }
                            }
                    }
                }
                .padding(.horizontal, 20)
            }
        }
        .task { await load() }
    }

    private func head(_ t: String) -> some View { Text(t).font(.qb(20)).foregroundStyle(Color.pink).heavy(0.4).padding(.leading, 20).padding(.top, 32).padding(.bottom, 12) }

    private func tile(_ it: Item, _ w: CGFloat) -> some View {
        let r = readPart(it)
        return VStack(alignment: .leading, spacing: 5) {
            BookCover(it: it, w: w)
                .overlay(alignment: .bottom) { if r.f > 0, !r.done { bar(r.f).padding(6) } }
                .overlay(alignment: .topLeading) {
                    if let g = store.getting[it.id], store.fetching[it.id] != nil { Text("\(Int(g * 100))%").font(.q(12)).monospacedDigit().foregroundStyle(.white).padding(.horizontal, 7).padding(.vertical, 3).background(Color.black.opacity(0.65), in: Capsule()).padding(6) }
                    else if store.has(it.id) { Image(systemName: "arrow.down.circle.fill").font(.system(size: 18)).foregroundStyle(.white, .black.opacity(0.65)).padding(6).accessibilityLabel("Downloaded") }
                }
                .overlay(alignment: .topTrailing) { if r.done { Image(systemName: "checkmark.circle.fill").font(.system(size: 18)).foregroundStyle(Color.bg, Color.pink).padding(6) } }
            Text(it.title).font(.q(13)).foregroundStyle(Color(hex: 0xe6e6e6)).lineLimit(2).multilineTextAlignment(.leading)
            if let a = store.books[it.id]?.author ?? it.people?.first(where: { $0.type == "Author" })?.name { Text(a).font(.q(12)).foregroundStyle(Color.dimText).lineLimit(1) }
        }
        .frame(width: w, alignment: .leading)
    }

    /// one being read: straight back into it
    private func keep(_ it: Item) -> some View {
        let r = readPart(it)
        return Button { Task { await nav.read(it) } } label: {
            HStack(spacing: 14) {
                BookCover(it: it, w: 62, radius: 6)
                VStack(alignment: .leading, spacing: 5) {
                    Text(it.title).font(.q(16)).foregroundStyle(Color(hex: 0xf2f2f2)).lineLimit(2).multilineTextAlignment(.leading)
                    if let a = store.books[it.id]?.author { Text(a).font(.q(13)).foregroundStyle(Color.dimText).lineLimit(1) }
                    Spacer(minLength: 0)
                    bar(r.f)
                    Text("\(Int((r.f * 100).rounded()))% read").font(.q(12)).foregroundStyle(Color.dimText)
                }
                .frame(width: 150, alignment: .leading)
            }
            .padding(12).background(Color.surface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        }
        .buttonStyle(PressStyle()).offline(store.has(it.id))
    }
    private func bar(_ f: Double) -> some View {
        GeometryReader { g in ZStack(alignment: .leading) { Capsule().fill(Color.white.opacity(0.28)); Capsule().fill(Color.pink).frame(width: g.size.width * f) } }.frame(height: 4)
    }

    private func load() async {
        if list.isEmpty, let r: ItemsResult = Api.saved("/Items", query().merging(["userId": Api.uid]) { a, _ in a }) { list = r.items; loaded = true }
        failed = false
        await store.sync()
        let asked = Date()
        let got = try? await Api.items(query(), live: true) // (with no connection the saved list above stays)
        if let got { list = got; got.forEach { store.catchUp($0, asked: asked) } }
        failed = got == nil && list.isEmpty
        loaded = true
        // the server has no cover for some: a few are fetched on Wi-Fi, for the cover inside them (and they then open at once)
        guard got != nil, !Net.shared.metered else { return }
        for it in list.filter({ $0.imageTag("Primary") == nil && !store.has($0.id) && BookStore.kind($0) == "epub" }).prefix(12) {
            if Task.isCancelled { return }
            _ = try? await store.get(it)
        }
    }
}

// MARK: - The books on the Downloads page

struct BookDownloads: View {
    @Environment(Nav.self) private var nav
    private let store = BookStore.shared
    @State private var sizes: [String: Int64] = [:]
    @State private var ask: String?

    var body: some View {
        let kept = store.books.values.sorted { $0.title.localizedCaseInsensitiveCompare($1.title) == .orderedAscending }
        let coming = store.fetching.values.filter { !store.has($0.id) }.sorted { $0.title < $1.title }
        if !kept.isEmpty || !coming.isEmpty {
            Text("Books").font(.q(20)).foregroundStyle(Color.pink).padding(.horizontal, 28).padding(.top, 28).padding(.bottom, 6).frame(maxWidth: .infinity, alignment: .leading)
            ForEach(coming) { it in
                HStack(spacing: 12) {
                    BookCover(it: it, w: 46, radius: 6)
                    words(it.title, "Downloading \(Int((store.getting[it.id] ?? 0) * 100))%")
                    Button { store.stop(it.id) } label: { Image(systemName: "stop.circle").font(.system(size: 22)).foregroundStyle(Color.pink).frame(width: 44, height: 44) }.buttonStyle(PressStyle()).accessibilityLabel("Stop the download")
                }
                .padding(.horizontal, 28).padding(.vertical, 6)
            }
            ForEach(kept, id: \.id) { b in
                HStack(spacing: 12) {
                    Button { nav.reading = b } label: {
                        HStack(spacing: 12) {
                            BookCover(it: Item(id: b.id, name: b.title, type: "Book"), w: 46, radius: 6)
                            words(b.title, [b.author, b.done ? "Finished" : b.place > 0 ? "\(Int((b.place * 100).rounded()))% read" : nil, sizes[b.id].map { ByteCountFormatter.string(fromByteCount: $0, countStyle: .file) }].compactMap { $0 }.joined(separator: " · "))
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(PressStyle())
                    Button { ask = b.id } label: { Image(systemName: "checkmark.circle.fill").font(.system(size: 22)).foregroundStyle(Color.pink).frame(width: 44, height: 44) }.buttonStyle(PressStyle()).accessibilityLabel("Downloaded, remove")
                        .confirmationDialog("Remove this book from the phone?", isPresented: Binding(get: { ask == b.id }, set: { if !$0 { ask = nil } }), titleVisibility: .visible) {
                            Button("Remove download", role: .destructive) { store.remove(b.id) }
                        } message: { Text("Your place, bookmarks and highlights are kept.") }
                }
                .padding(.horizontal, 28).padding(.vertical, 6)
            }
            .task(id: store.books.count) { for id in store.books.keys where sizes[id] == nil { let d = store.dir(id); sizes[id] = await Task.detached { Disk.size(d) }.value } }
        }
    }
    private func words(_ a: String, _ b: String) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(a).font(.q(15)).foregroundStyle(Color(hex: 0xe6e6e6)).lineLimit(2).multilineTextAlignment(.leading)
            Text(b).font(.q(12)).foregroundStyle(Color.dimText).monospacedDigit().lineLimit(1)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

// MARK: - One book

struct BookScreen: View {
    let id: String
    @Environment(Nav.self) private var nav
    @State private var it: Item?
    @State private var failed = false
    @State private var fav = false
    @State private var done = false
    @State private var whole = false
    @State private var ask = false
    private let store = BookStore.shared
    init(id: String) { self.id = id; let s = Api.savedItem(id); _it = State(initialValue: s); _fav = State(initialValue: s?.isFavourite ?? false); _done = State(initialValue: s.map { readPart($0).done } ?? false) }

    var body: some View {
        Page {
            if let it {
                let r = readPart(it), kept = store.books[id]
                VStack(spacing: 0) {
                    BookCover(it: it, w: 170, radius: 10).shadow(color: .black.opacity(0.5), radius: 18, y: 8).padding(.top, 76)
                    Text(it.title).font(.qb(25)).foregroundStyle(Color.pink).heavy(0.7).multilineTextAlignment(.center).padding(.top, 22)
                    if let a = kept?.author ?? it.people?.first(where: { $0.type == "Author" })?.name { Text(a).font(.q(16)).foregroundStyle(Color.midText).padding(.top, 6) }
                    Text(([BookStore.kind(it).uppercased(), it.productionYear.map(String.init)].compactMap { $0 } + (done ? ["Finished"] : r.f > 0 ? ["\(Int((r.f * 100).rounded()))% read"] : [])).joined(separator: "  ·  "))
                        .font(.q(14)).foregroundStyle(Color.dimText).padding(.top, 8)
                    Btn(label: store.getting[id].map { "Getting the book… \(Int($0 * 100))%" } ?? (r.f > 0 && !done ? "Continue" : done ? "Read again" : "Read"), icon: nil, kind: .primary) { Task { await nav.read(it) } }
                        .frame(maxWidth: 300).padding(.top, 22).disabled(store.getting[id] != nil)
                    HStack(spacing: 30) {
                        small(fav ? "heart.fill" : "heart", "Favourite", fav) { fav.toggle(); let on = fav; Task { if await !Api.setFavourite(id, on) { fav = !on } } }
                        small(done ? "checkmark.circle.fill" : "checkmark.circle", done ? "Finished" : "Mark finished", done) { mark(it) }
                        if kept != nil { small("arrow.down.circle.fill", "Downloaded", true) { ask = true } }
                        else if let g = store.getting[id] { small("stop.circle", "\(Int(g * 100))%", true) { store.stop(id) }.accessibilityLabel("Stop the download") }
                        else { small("arrow.down.circle", "Download", false) { store.download(it) } }
                    }
                    .padding(.top, 20)
                    .confirmationDialog("Remove this book from the phone?", isPresented: $ask, titleVisibility: .visible) {
                        Button("Remove download", role: .destructive) { store.remove(id) }
                    } message: { Text("Your place, bookmarks and highlights are kept.") }
                    if let o = it.overview, !o.isEmpty {
                        Text(o).font(.q(16)).foregroundStyle(Color(hex: 0xd4d4d4)).lineSpacing(4).lineLimit(whole ? nil : 6).frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.top, 26).onTapGesture { withAnimation(.easeOut(duration: 0.2)) { whole.toggle() } }
                    }
                }
                .frame(maxWidth: .infinity).padding(.horizontal, 24)
            } else {
                LoadGate(failed: failed, retry: { await load() }) { Skeleton(width: 170, height: 255, radius: 10).frame(maxWidth: .infinity).padding(.top, 76) }
            }
        }
        .task { await load() }
        .onChange(of: store.books[id]?.done) { _, d in if let d { done = d } }
    }
    private func small(_ sf: String, _ t: String, _ on: Bool, _ a: @escaping () -> Void) -> some View {
        Button(action: a) {
            VStack(spacing: 6) { Image(systemName: sf).font(.system(size: 20)).frame(height: 24); Text(t).font(.q(12)) }
                .foregroundStyle(on ? Color.pink : Color(hex: 0xd4d4d4)).frame(minWidth: 72, minHeight: 50).contentShape(Rectangle())
        }
        .buttonStyle(PressStyle())
    }
    private func mark(_ it: Item) {
        done.toggle()
        let on = done
        Task {
            if (try? await Api.request("/UserItems/\(id)/UserData", query: ["userId": Api.uid], method: "POST", body: ["Played": on, "PlaybackPositionTicks": 0])) == nil { done = !on } else { store.setDone(it, on) }
        }
    }
    private func load() async {
        failed = false
        await store.sync()
        let asked = Date()
        if let got = try? await Api.item(id, live: true) { it = got; fav = got.isFavourite; store.catchUp(got, asked: asked); done = readPart(got).done } else if it == nil { failed = true }
    }
}

extension Nav {
    /// Opens a book, fetching it first if it isn't on the phone.
    @MainActor func read(_ it: Item) async {
        guard reading == nil else { return }
        do {
            let b = try await BookStore.shared.get(it)
            reading = b
        } catch {
            Confirm.shared.ask(Notice(title: "Couldn’t open the book", message: (error as? ApiError)?.message ?? (error as? BookError)?.errorDescription ?? "Check the connection and try again."))
        }
    }
}
