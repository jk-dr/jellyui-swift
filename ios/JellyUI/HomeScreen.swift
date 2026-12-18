import SwiftUI
import UIKit

extension Color {
    /// hsl(h, s%, l%) as the web's style sheet writes it
    init(h: Double, s: Double, l: Double) {
        let s = s / 100, l = l / 100
        let c = (1 - abs(2 * l - 1)) * s
        let x = c * (1 - abs((h / 60).truncatingRemainder(dividingBy: 2) - 1))
        let m = l - c / 2
        let (r, g, b): (Double, Double, Double)
        switch h {
        case ..<60: (r, g, b) = (c, x, 0)
        case ..<120: (r, g, b) = (x, c, 0)
        case ..<180: (r, g, b) = (0, c, x)
        case ..<240: (r, g, b) = (0, x, c)
        case ..<300: (r, g, b) = (x, 0, c)
        default: (r, g, b) = (c, 0, x)
        }
        self.init(red: r + m, green: g + m, blue: b + m)
    }
}

/// Answers kept for a while so a page opens with what it showed last time, then refreshes.
enum Mem {
    private static var store: [String: (at: Date, value: Any)] = [:]
    static func get<T>(_ key: String, ttl: TimeInterval = 600) -> T? {
        guard let e = store[key], Date().timeIntervalSince(e.at) < ttl else { return nil }
        return e.value as? T
    }
    static func stale<T>(_ key: String) -> T? { store[key]?.value as? T }
    /// the last value, from memory or (after the app was closed) from the phone
    static func stale<T: Decodable>(_ key: String) -> T? {
        if let v = store[key]?.value as? T { return v }
        guard let d = Disk.readKey(key), let v = try? JSONDecoder().decode(T.self, from: d) else { return nil }
        store[key] = (.distantPast, v) // known, but old: pages still ask again
        return v
    }
    static func set(_ key: String, _ v: Any) { store[key] = (Date(), v) }
    static func set<T: Encodable>(_ key: String, _ v: T) {
        store[key] = (Date(), v)
        if let d = try? JSONEncoder().encode(v) { Disk.writeKey(key, d) }
    }
    static func clear() { store = [:] }
}

private let coverType = ["movies": "Movie", "tvshows": "Series", "music": "MusicAlbum", "homevideos": "Photo,Video", "photos": "Photo,Video"]
private let countType = ["movies": "Movie", "tvshows": "Series", "music": "Audio", "homevideos": "Video,Photo", "photos": "Photo,Video"]

struct LibCover: Hashable, Codable { var n: Int?; var img: URL? }

/// The home page, in the web's order and sizes: libraries, services, genres, continue watching, then Seerr's rows.
struct HomeScreen: View {
    @Environment(Nav.self) private var nav
    @Environment(Session.self) private var session
    private let settings = Settings.shared

    @State private var views: [Item] = Mem.stale("views") ?? []
    @State private var home: HomeData? = Mem.stale("home") ?? Api.saved("/JellyUI/Home")
    @State private var resume: [Item] = Mem.stale("resume") ?? []
    @State private var covers: [String: LibCover] = Mem.stale("libcovers") ?? [:]
    @State private var loaded = false
    @State private var libsFailed = false
    @State private var svcKind = "network"

    private var libs: [Item] { views.filter { ($0.collectionType ?? "") != "" && $0.collectionType != "playlists" && $0.collectionType != "boxsets" } }

    private let kinds = [("network", "Networks"), ("provider", "Streaming"), ("studio", "Studios")]

    var body: some View {
        let w = UIScreen.main.bounds.width
        let cw = w - 56
        let h = home
        let availKinds = kinds.filter { k in h?.services?.contains { $0.kind == k.0 } ?? false }
        let activeKind = availKinds.contains { $0.0 == svcKind } ? svcKind : (availKinds.first?.0 ?? svcKind)
        let svcList = (h?.services ?? []).filter { $0.kind == activeKind }

        Page(refresh: { await load(force: true) }) {
            VStack(alignment: .leading, spacing: 0) {
                // requests waiting for approval are in the notifications (the bell), not here
                if settings.homeLibraries {
                    HomeHeader("Libraries", top: 14)
                    if libs.isEmpty && (!loaded || libsFailed) {
                        LoadGate(failed: libsFailed, retry: { await load(force: true) }) {
                            HRowSkeleton(height: Tile.rowH, width: 150, pad: 28).padding(.vertical, 6)
                        }
                    } else if libs.isEmpty {
                        Text("No libraries yet.").font(.q(16)).foregroundStyle(Color.dimText).frame(maxWidth: .infinity).padding(.top, 30)
                    } else {
                        HomeRow(height: Tile.rowH) { ForEach(libs) { LibraryTile(v: $0, cover: covers[$0.id]) } }
                    }
                }

                if h?.ready == true, !availKinds.isEmpty {
                    HomeHeader("Explore Services", top: 36)
                    HomePills(options: availKinds.map { (value: $0.0, label: $0.1) }, value: Binding(get: { activeKind }, set: { svcKind = $0 }), top: 10)
                    HomeRow(height: 72) { ForEach(svcList) { ServiceLogo(s: $0) } }.padding(.top, 2)
                } else if h == nil && !loaded {
                    // stand-ins with the real sections' sizes, so nothing moves when they arrive
                    HomeHeader("Explore Services", top: 36)
                    Skeleton(width: 270, height: 40, radius: 20).padding(.leading, 28).padding(.top, 10)
                    HRowSkeleton(height: 72, width: 72, pad: 28).padding(.vertical, 6)
                    if settings.homeGenres {
                        HomeHeader("Genres")
                        HRowSkeleton(height: 112, width: 210, pad: 28, gap: 10).padding(.vertical, 6)
                    }
                }

                if settings.homeGenres, h?.ready == true, let g = h?.genres, !g.isEmpty {
                    HomeHeader("Genres")
                    HomeRow(height: 112, gap: 10) { ForEach(g) { GenreTile(g: $0) } }
                }

                if settings.homeContinue, !resume.isEmpty {
                    HomeHeader("Continue Watching")
                    HomeRow(height: cw * 0.5625, snap: cw) { ForEach(resume) { ContinueCard(it: $0, width: cw) } }
                }

                // Trending, Popular Movies and Popular Series live on Search now, not here

                if let h, h.ready != true, h.seerr == false {
                    Note("Seerr is not set up in the On-Demand plugin, so services, genres and trending are unavailable.").padding(.horizontal, 12)
                }
            }
        }
        .task { if !loaded || Date().timeIntervalSince(HomeScreen.lastLoad) > 60 { await load(force: false) } }
        .onChange(of: nav.play) { _, n in if n == nil { Task { await load(force: true) } } }
    }

    static var lastLoad = Date.distantPast

    private func load(force: Bool) async {
        HomeScreen.lastLoad = Date()
        if force { Mem.clear() }
        async let v = try? Api.views()
        async let hm = Plugin.home()
        async let rs = try? Api.resume()
        let gotViews = await v
        if let v = gotViews { views = v; Mem.set("views", v) }
        libsFailed = gotViews == nil
        if let hm = await hm { home = hm; Mem.set("home", hm) }
        if let rs = await rs { resume = rs; Mem.set("resume", rs) }
        loaded = true
        // each library: how many items it holds, and a clean cover (the artwork of its newest title)
        var out: [String: LibCover] = covers
        await withTaskGroup(of: (String, LibCover).self) { group in
            for v in libs {
                group.addTask {
                    let ct = v.collectionType ?? ""
                    guard let cov = coverType[ct], ct != "livetv" else { return (v.id, LibCover(n: nil, img: nil)) }
                    async let n = try? await Api.get("/Items", ["userId": Api.uid, "ParentId": v.id, "Recursive": true, "Limit": 0, "IncludeItemTypes": countType[ct]]) as ItemsResult
                    async let newest = try? await Api.items(["ParentId": v.id, "Recursive": true, "Limit": 1, "IncludeItemTypes": cov, "ImageTypes": "Primary", "SortBy": "DateCreated", "SortOrder": "Descending", "EnableImageTypes": "Primary", "ImageTypeLimit": 1])
                    let count = await n?.totalRecordCount
                    let img = await newest?.first.flatMap { Pic.poster($0, h: 450) }
                    return (v.id, LibCover(n: count, img: img))
                }
            }
            for await (id, c) in group { out[id] = c }
        }
        covers = out
        Mem.set("libcovers", out)
    }
}

// MARK: - Home rows and headings (the web's phone sizes: 28 in from the edge)

/// A section heading: Questrial 20, pink, 28 in from the edge; `top` is the room above it.
struct HomeHeader: View {
    let text: String
    var top: CGFloat
    init(_ t: String, top: CGFloat = 36) { text = t; self.top = top }
    var body: some View {
        Text(text).font(.qb(20)).foregroundStyle(Color.pink).heavy()
            .shadow(color: .black, radius: 4, y: 1)
            .padding(.leading, 28).padding(.top, top)
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// A row of cards (the web's .libs, .svc, .gens, .cont): starts 28 in, 6 above and 6 below the cards.
struct HomeRow<Content: View>: View {
    var height: CGFloat
    var gap: CGFloat = 12
    var snap: CGFloat?
    @ViewBuilder var content: () -> Content
    var body: some View {
        HRow(height: height, gap: gap, pad: 28, snap: snap) { content() }
            .padding(.top, 6).padding(.bottom, 6)
    }
}

/// The web's All / Movie / Show and Networks / Streaming / Studios switch: pink on the chosen one, 28 in from the edge.
private struct HomePills<T: Hashable>: View {
    let options: [(value: T, label: String)]
    @Binding var value: T
    var top: CGFloat
    var body: some View {
        HStack(spacing: 2.4) {
            ForEach(Array(options.enumerated()), id: \.offset) { _, o in
                let on = o.value == value
                Button { value = o.value } label: {
                    Text(o.label).font(.q(14)).lineLimit(1).frame(height: 20)
                        .foregroundStyle(on ? Color.bg : Color.midText)
                        .padding(.horizontal, 16).padding(.vertical, 6)
                        .background(on ? Color.pink : Color.clear, in: Capsule())
                }
                .buttonStyle(.plain)
            }
        }
        .padding(4)
        .background(Color(hex: 0x16161a), in: Capsule())
        .padding(.leading, 28).padding(.top, top)
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// The web's cover fade for the tall tiles (.lib.has:before)
private struct HomeFade: View {
    var body: some View {
        let stops: [Gradient.Stop] = [
            .init(color: Color(hex: 0x0c0c0e, alpha: 0.8), location: 0), .init(color: Color(hex: 0x0c0c0e, alpha: 0.61), location: 0.12),
            .init(color: Color(hex: 0x0c0c0e, alpha: 0.45), location: 0.21), .init(color: Color(hex: 0x0c0c0e, alpha: 0.24), location: 0.29),
            .init(color: Color(hex: 0x0c0c0e, alpha: 0.07), location: 0.37), .init(color: Color(hex: 0x0c0c0e, alpha: 0.12), location: 0.46),
            .init(color: Color(hex: 0x0c0c0e, alpha: 0.33), location: 0.54), .init(color: Color(hex: 0x0c0c0e, alpha: 0.52), location: 0.62),
            .init(color: Color(hex: 0x0c0c0e, alpha: 0.68), location: 0.71), .init(color: Color(hex: 0x0c0c0e, alpha: 0.73), location: 0.79),
            .init(color: Color(hex: 0x0c0c0e, alpha: 0.8), location: 0.87), .init(color: Color(hex: 0x0c0c0e, alpha: 0.86), location: 1),
        ]
        LinearGradient(stops: stops, startPoint: .top, endPoint: .bottom)
    }
}

/// A title in the Trending and Popular rows: the web's .lib tile (150 x 225, 12 corners), with the type badge top right when asked.
struct HomeTile: View {
    let card: Card
    var badge = false
    @Environment(Nav.self) private var nav
    var body: some View {
        let sub = (card.t == "m" || card.t == "s") ? card.sub.replacingOccurrences(of: "^(Movie|Show)( · )?", with: "", options: .regularExpression) : card.sub
        Button { nav.go(card.route) } label: {
            VStack(alignment: .leading, spacing: 0) {
                ZStack {
                    LinearGradient(colors: [Color(hex: 0x181818), Color(hex: 0x0f0f11)], startPoint: .top, endPoint: .bottom)
                    if card.img != nil {
                        Pic_(card.img, radius: 0)
                    } else {
                        Text(String(card.title.prefix(1))).font(.q(56)).foregroundStyle(Color(hex: 0x2c2c30))
                    }
                    if badge { TypeBadge(t: card.t).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing) }
                }
                .frame(width: 150, height: 225)
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                Tile.caption(card.title, sub)
            }
            .frame(width: 150, alignment: .leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(PressStyle())
    }
}

// MARK: - Tiles

/// The poster tiles' title and line under it, below the art (not on it).
enum Tile {
    static let rowH: CGFloat = 225 + 46
    @ViewBuilder static func caption(_ title: String, _ sub: String) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(title).font(.q(15)).foregroundStyle(Color.midText).lineLimit(1)
            if !sub.isEmpty { Text(sub).font(.q(11)).foregroundStyle(Color.dimText).lineLimit(1) }
        }
        .padding(.horizontal, 2).padding(.top, 8)
        .frame(width: 150, height: 46, alignment: .topLeading)
    }
}

struct LibraryTile: View {
    let v: Item
    var cover: LibCover?
    @Environment(Nav.self) private var nav

    private static let icons: [String: String] = [
        "movies": "M12 2a10 10 0 100 20 10 10 0 000-20zm0 3.5a1.8 1.8 0 110 3.6 1.8 1.8 0 010-3.6zM6.5 13.2a1.8 1.8 0 110-3.6 1.8 1.8 0 010 3.6zm2.2 4.6a1.8 1.8 0 113.6 0 1.8 1.8 0 01-3.6 0zm6.8-4.6a1.8 1.8 0 110-3.6 1.8 1.8 0 010 3.6zM12 12.9a.9.9 0 110-1.8.9.9 0 010 1.8z",
        "livetv": "M8.3 1.5l3.7 3.7 3.7-3.7 1.2 1.2-3 3H20a2 2 0 012 2V20a2 2 0 01-2 2H4a2 2 0 01-2-2V8.7a2 2 0 012-2h6.1l-3-3zM4 8.7V20h12.5V8.7zM18.5 10a1 1 0 100 2 1 1 0 000-2zm0 4a1 1 0 100 2 1 1 0 000-2z",
        "music": "M20 2H8c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2zm-2 5h-3v5.5c0 1.38-1.12 2.5-2.5 2.5S10 13.88 10 12.5s1.12-2.5 2.5-2.5c.57 0 1.08.19 1.5.51V5h4v2zM4 6H2v14c0 1.1.9 2 2 2h14v-2H4V6z",
        "photo": "M5 3h14a2 2 0 012 2v14a2 2 0 01-2 2H5a2 2 0 01-2-2V5a2 2 0 012-2zm0 2v10l4-4 4 4 3-3 4 4V5zm11 1.5a1.5 1.5 0 100 3 1.5 1.5 0 000-3z",
    ]

    var body: some View {
        let ct = v.collectionType ?? ""
        Button {
            switch ct {
            case "movies": nav.root(.movies)
            case "tvshows": nav.root(.shows)
            case "music": nav.root(.music)
            case "livetv": nav.root(.live)
            default: nav.go(.photos(v.id))
            }
        } label: {
            VStack(alignment: .leading, spacing: 0) {
                ZStack {
                    LinearGradient(colors: [Color(hex: 0x181818), Color(hex: 0x0f0f11)], startPoint: .top, endPoint: .bottom)
                    if let u = cover?.img {
                        Pic_(u, radius: 0)
                    } else {
                        SVGPath(d: Self.icons[ct] ?? Self.icons["photo"]!).fill(Color(hex: 0x232323)).frame(width: 60, height: 60)
                    }
                }
                .frame(width: 150, height: 225)
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                Tile.caption(v.title, "") // the name only, no count of items
            }
            .frame(width: 150, alignment: .leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(PressStyle())
    }
}

struct ServiceLogo: View {
    let s: HomeService
    @Environment(Nav.self) private var nav
    var body: some View {
        let u = Pic.tmdb(s.logo, s.kind == "provider" ? "w154" : "w185")
        let co = s.kind != "provider"
        Button { nav.go(.service(s.id)) } label: {
            ZStack {
                (co ? Color.surfaceHi : Color.surface)
                if let u {
                    if co { Pic_(u, radius: 0, fit: .fit).frame(width: 52, height: 52).brightness(0.15) } else { Pic_(u, radius: 0) }
                } else {
                    Text(s.name).font(.q(11)).foregroundStyle(Color.dimText).multilineTextAlignment(.center).padding(4)
                }
            }
            .frame(width: 72, height: 72)
            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        }
        .buttonStyle(PressStyle())
    }
}

struct GenreTile: View {
    let g: HomeGenre
    @Environment(Nav.self) private var nav
    var body: some View {
        let hue = genreHue(g.id)
        Button { nav.go(.genre(g.id)) } label: {
            VStack(alignment: .leading, spacing: 0) {
                Spacer(minLength: 0)
                Text(g.name).font(.qb(17)).foregroundStyle(Color(hex: 0xf2f2f2)).heavy(0.4).lineLimit(2)
            }
            .padding(.horizontal, 12).padding(.vertical, 10)
            .frame(width: 210, height: 112, alignment: .leading)
            .background {
                ZStack {
                    LinearGradient(colors: [Color(h: hue, s: 38, l: 25), Color(h: (hue + 35).truncatingRemainder(dividingBy: 360), s: 42, l: 12)], startPoint: .topLeading, endPoint: .bottomTrailing)
                    // Seerr's picture for the genre, darkened at the bottom so the name stays readable
                    if let u = Pic.tmdb(g.backdrop, "w780") { // sharp on a 3x screen
                        Pic_(u, radius: 0)
                        // the genre's colour (the server takes it from the picture), from the name's corner to clear
                        let t = Color(hexString: g.tint) ?? Color(h: hue, s: 45, l: 28)
                        LinearGradient(colors: [t.opacity(0.9), t.opacity(0.55), t.opacity(0.1)], startPoint: .bottomLeading, endPoint: .topTrailing)
                    }
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        }
        .buttonStyle(PressStyle())
    }
}

private func hm(_ ticks: Int64) -> String {
    let m = Int((Double(ticks) / 600_000_000).rounded())
    let h = m / 60
    if ticks <= 0 { return "0m" }
    if m < 1 { return "<1m" }
    return (h > 0 ? "\(h)h " : "") + (m % 60 != 0 ? "\(m % 60)m" : (h > 0 ? "" : "0m"))
}

private func rel(_ d: String?) -> String {
    guard let d, let date = ISO8601DateFormatter.flexible(d) else { return "" }
    let s = Date().timeIntervalSince(date)
    if s < 3600 { return "\(max(1, Int((s / 60).rounded()))) minutes ago" }
    if s < 86400 { let h = Int((s / 3600).rounded()); return "\(h) \(h == 1 ? "hour" : "hours") ago" }
    let dd = Int((s / 86400).rounded())
    return "\(dd) \(dd == 1 ? "day" : "days") ago"
}

extension ISO8601DateFormatter {
    static func flexible(_ s: String) -> Date? {
        let a = ISO8601DateFormatter(); a.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let d = a.date(from: s) { return d }
        let b = ISO8601DateFormatter(); b.formatOptions = [.withInternetDateTime]
        if let d = b.date(from: s) { return d }
        // Jellyfin writes 7 fraction digits: cut them to 3
        if let dot = s.firstIndex(of: ".") {
            let rest = s[s.index(after: dot)...]
            let digits = rest.prefix { $0.isNumber }
            let tail = rest.dropFirst(digits.count)
            return a.date(from: String(s[..<dot]) + "." + digits.prefix(3) + tail)
        }
        return nil
    }
}

struct ContinueCard: View {
    let it: Item
    let width: CGFloat
    @Environment(Nav.self) private var nav
    var body: some View {
        let ud = it.userData
        let pos = ud?.playbackPositionTicks ?? 0
        let pct = ud?.playedPercentage ?? 0
        let episode = it.type == "Episode"
        let title = episode ? (it.seriesName ?? it.title) : it.title
        let sub = (episode ? "S\(it.parentIndexNumber.map(String.init) ?? "?") · E\(it.indexNumber.map(String.init) ?? "?") · " : "") + rel(ud?.lastPlayedDate)
        Button {
            if episode { nav.play = PlayRequest(itemId: it.id) } else { nav.go(.movie(it.id)) }
        } label: {
            ZStack(alignment: .topLeading) {
                Color(hex: 0x181818)
                if let u = Pic.backdrop(it, h: 540) { Pic_(u, radius: 0) }
                LinearGradient(stops: [
                    .init(color: Color(hex: 0x0c0c0e, alpha: 0.9), location: 0), .init(color: Color(hex: 0x0c0c0e, alpha: 0.21), location: 0.62),
                    .init(color: Color(hex: 0x0c0c0e, alpha: 0.45), location: 1),
                ], startPoint: .top, endPoint: .bottom)
                VStack(alignment: .leading, spacing: 0) {
                    Text(title).font(.q(20)).foregroundStyle(Color.midText).lineLimit(1).shadow(color: .black, radius: 4)
                    Text(sub).font(.q(13)).foregroundStyle(Color.midText).lineLimit(1).shadow(color: .black, radius: 4)
                }
                .padding(.leading, 14).padding(.top, 12).padding(.trailing, 14)
                if pos > 0 {
                    Text("\(hm(pos)) watched").font(.system(size: 10, weight: .bold)).foregroundStyle(Color(hex: 0xe6e6e6)).shadow(color: .black, radius: 4)
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomLeading).padding(.leading, 12).padding(.bottom, 4)
                }
                ZStack(alignment: .leading) {
                    Capsule().fill(Color.white.opacity(0.35))
                    Capsule().fill(Color.white).frame(width: (width - 28) * CGFloat(min(1, pct / 100)))
                }
                .frame(height: 2.4).padding(.horizontal, 14)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom).padding(.bottom, 14)
            }
            .frame(width: width, height: width * 0.5625)
            .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        }
        .buttonStyle(PressStyle())
    }
}

struct PendingRequestsView: View {
    let items: [PendingRequest]
    var onDone: (Int) -> Void
    @Environment(Nav.self) private var nav
    @State private var busy: Int?
    @State private var error = ""

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("Pending requests").font(.q(20)).foregroundStyle(Color.pink).padding(.top, 18).padding(.leading, 28)
            // a sideways carousel of cards (the web's .reqs on a phone), so a long list doesn't push the page down
            ScrollView(.horizontal, showsIndicators: false) {
              HStack(alignment: .top, spacing: 10) {
                ForEach(items) { r in
                    let kind: String = r.type == "tv" ? "Series" : "Movie"
                    let yr: String = (r.year ?? "").isEmpty ? "" : " · " + (r.year ?? "")
                    let seasonNums: [Int] = r.type == "tv" ? (r.seasons ?? []) : []
                    let seasonList: String = seasonNums.map { String($0) }.joined(separator: ", ")
                    let seasonText: String = seasonNums.isEmpty ? "" : " · Season" + (seasonNums.count > 1 ? "s " : " ") + seasonList
                    let hd: String = r.is4k == true ? " · 4K" : ""
                    let meta: String = kind + yr + seasonText + hd
                    HStack(alignment: .top, spacing: 12) {
                        // the poster cropped to a square
                        Pic_(Pic.tmdb(r.poster, "w185"), radius: 8).frame(width: 96, height: 96)
                        VStack(alignment: .leading, spacing: 2.4) {
                            Text(r.title).font(.q(15.6)).foregroundStyle(Color.pink).lineLimit(1)
                            Text(meta).font(.q(12)).foregroundStyle(Color(hex: 0xa9a9a9)).lineLimit(1)
                            Text("Requested by \(r.requestedBy ?? "")").font(.q(12)).foregroundStyle(Color(hex: 0xa9a9a9)).lineLimit(1)
                            Spacer(minLength: 7)
                            HStack(spacing: 8) {
                                pill("checkmark", "Approve", Color(red: 70 / 255, green: 180 / 255, blue: 110 / 255).opacity(0.25), Color(hex: 0x8fe0ae)) { await decide(r, "approve") }
                                pill("xmark", "Deny", Color(red: 224 / 255, green: 64 / 255, blue: 64 / 255).opacity(0.2), Color(hex: 0xff9a9a)) { await decide(r, "decline") }
                            }
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .padding(10).frame(width: 290, alignment: .leading) // the cover sits at the card's left edge, not centred
                    // the whole card's backdrop: the poster blurred and darkened
                    .background {
                        Pic_(Pic.tmdb(r.poster, "w185"), radius: 0)
                            .blur(radius: 24).scaleEffect(1.4)
                            .overlay(Color.black.opacity(0.55))
                    }
                    .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous)) // 8 (art) + 10 (padding)
                    // a tap anywhere but the ✓ and ✕ opens the title's page, which says who asked for it and which seasons
                    .contentShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
                    .onTapGesture { open(r) }
                    .accessibilityAction(named: r.type == "tv" ? "Go to show" : "Go to movie") { open(r) }
                }
              }
              .padding(.horizontal, 28).padding(.vertical, 2)
              .scrollTargetLayout()
            }
            .scrollTargetBehavior(.viewAligned)
            .padding(.top, 8)
            if !error.isEmpty { Text(error).font(.q(12)).foregroundStyle(Color.danger).padding(.leading, 28).padding(.top, 6) }
        }
    }

    private func open(_ r: PendingRequest) {
        guard let t = r.tmdbId, !t.isEmpty else { return }
        PendingRequest.byTmdb[t] = r
        nav.go(r.type == "tv" ? .show("tmdb-" + t) : .movie("tmdb-" + t))
    }

    /// a round icon button (a check to approve, an x to deny)
    private func pill(_ icon: String, _ label: String, _ bg: Color, _ fg: Color, _ act: @escaping () async -> Void) -> some View {
        Button { Task { await act() } } label: {
            Image(systemName: icon).font(.system(size: 14, weight: .bold)).foregroundStyle(fg)
                .frame(width: 36, height: 36).background(bg, in: Circle())
        }
        .buttonStyle(.plain).disabled(busy != nil)
        .accessibilityLabel(label)
    }

    private func decide(_ r: PendingRequest, _ verb: String) async {
        busy = r.id; error = ""
        defer { busy = nil }
        do { try await Plugin.decide(r.id, verb); onDone(r.id) } catch { self.error = "Could not \(verb == "approve" ? "approve" : "deny"): \(error.localizedDescription)" }
    }
}
