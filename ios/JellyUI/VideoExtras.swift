import AVFoundation
import SwiftUI

// What the player knows about the title besides the stream: its episodes, chapters, cast and scrubbing pictures.

/// One episode, as the player's episode list and the next-episode card show it.
struct VEp: Identifiable, Hashable {
    var id: String
    var season: Int
    var number: Int?
    var name: String
    var img: URL?
    var seconds: Double
    var pct: Double
    var played: Bool
    var code: String { "S\(season) · E\(number.map(String.init) ?? "?")" }

    init(_ it: Item) {
        id = it.id; season = it.parentIndexNumber ?? 1; number = it.indexNumber; name = it.title
        img = Pic.poster(it, h: 200); seconds = it.seconds
        played = it.userData?.played ?? false
        let p = Double(it.userData?.playbackPositionTicks ?? 0) / 1e7
        pct = seconds > 0 ? min(1, p / seconds) : 0
    }
    @MainActor init(_ d: DLItem) {
        id = d.id; season = d.season ?? 1; number = d.episode; name = d.title
        img = d.poster.map(VideoDownloads.abs); seconds = d.runtime; played = d.watched
        pct = d.runtime > 0 ? min(1, d.position / d.runtime) : 0
    }
}

struct VChapter: Hashable { var start: Double; var name: String }

/// Where the little pictures over the progress bar come from.
@MainActor protocol StillSource: AnyObject {
    var aspect: CGFloat { get }
    func want(_ sec: Double)
    func tile(_ sec: Double) -> UIImage?
}

/// Stills the phone takes out of the film itself, about one every ten seconds, as a finger reaches them. Only for a file it plays
/// as it is: a stream the server converts can't be read ahead.
@MainActor @Observable
final class FrameStills: StillSource {
    private static let step = 10.0
    private var got: [Int: UIImage] = [:]
    private(set) var aspect: CGFloat = 16 / 9
    @ObservationIgnored private var order: [Int] = []
    @ObservationIgnored private var bad = Set<Int>()
    @ObservationIgnored private var next: Int?
    @ObservationIgnored private var busy = false
    @ObservationIgnored private let url: URL
    /// made when first needed: it reads the file's index again
    @ObservationIgnored private lazy var gen: AVAssetImageGenerator = {
        let g = AVAssetImageGenerator(asset: AVURLAsset(url: url))
        g.appliesPreferredTrackTransform = true
        g.maximumSize = CGSize(width: 480, height: 480)
        // the nearest whole picture will do: an exact one means reading and decoding everything since it
        g.requestedTimeToleranceBefore = CMTime(seconds: 8, preferredTimescale: 600)
        g.requestedTimeToleranceAfter = CMTime(seconds: 8, preferredTimescale: 600)
        return g
    }()

    init(_ url: URL) { self.url = url }

    func want(_ sec: Double) {
        let n = Int(sec / Self.step)
        guard got[n] == nil, !bad.contains(n) else { return }
        next = n // only the last place asked for: the ones a fast finger passed over are skipped
        guard !busy else { return }
        busy = true
        Task {
            while let n = next {
                next = nil
                if let r = try? await gen.image(at: CMTime(seconds: (Double(n) + 0.5) * Self.step, preferredTimescale: 600)) {
                    let i = UIImage(cgImage: r.image)
                    if i.size.height > 0 { aspect = i.size.width / i.size.height }
                    got[n] = i; order.append(n)
                    if order.count > 90 { got[order.removeFirst()] = nil }
                } else { bad.insert(n) }
            }
            busy = false
        }
    }

    /// the still there, or until it is in, the closest one within a minute
    func tile(_ sec: Double) -> UIImage? {
        let n = Int(sec / Self.step)
        if let i = got[n] { return i }
        return got.keys.filter { abs($0 - n) <= 6 }.min { abs($0 - n) < abs($1 - n) }.flatMap { got[$0] }
    }
}

/// The server's scrubbing pictures (Jellyfin's Trickplay): sheets of small stills, one every few seconds. Sheets are fetched as the
/// finger reaches them and only a few are kept.
@MainActor @Observable
final class TrickSheets: StillSource {
    private let item: String, source: String, width: Int, info: TrickInfo
    private var sheets: [Int: UIImage] = [:]
    @ObservationIgnored private var order: [Int] = []
    @ObservationIgnored private var asked = Set<Int>()

    /// `playing`: the file that plays, once known (a title can have several, each with its own pictures or none)
    init?(_ it: Item, playing: String? = nil) {
        guard let src = playing ?? it.mediaSources?.first?.id ?? it.trickplay?.keys.first, let sizes = it.trickplay?[src],
              let best = sizes.compactMap({ k, v in Int(k).map { ($0, v) } }).min(by: { abs($0.0 - 320) < abs($1.0 - 320) }),
              (best.1.interval ?? 0) > 0, (best.1.tileWidth ?? 0) > 0, (best.1.tileHeight ?? 0) > 0, (best.1.thumbnailCount ?? 0) > 0,
              (best.1.width ?? 0) > 0, (best.1.height ?? 0) > 0 else { return nil }
        item = it.id; source = src; width = best.0; info = best.1
    }

    var aspect: CGFloat { CGFloat(info.width!) / CGFloat(info.height!) }

    private func spot(_ sec: Double) -> (sheet: Int, col: Int, row: Int) {
        let n = max(0, min(info.thumbnailCount! - 1, Int(sec * 1000) / info.interval!)), per = info.tileWidth! * info.tileHeight!
        return (n / per, (n % per) % info.tileWidth!, (n % per) / info.tileWidth!)
    }

    func want(_ sec: Double) {
        let s = spot(sec).sheet
        guard sheets[s] == nil, !asked.contains(s), let u = Api.keyed("/Videos/\(item)/Trickplay/\(width)/\(s).jpg", ["mediaSourceId": source]) else { return }
        asked.insert(s)
        Task {
            defer { asked.remove(s) }
            guard let (d, r) = try? await Api.pictures.data(from: u), (r as? HTTPURLResponse)?.statusCode == 200, let i = UIImage(data: d) else { return }
            sheets[s] = await i.byPreparingForDisplay() ?? i
            order.append(s)
            if order.count > 6 { sheets[order.removeFirst()] = nil }
        }
    }

    func tile(_ sec: Double) -> UIImage? {
        let p = spot(sec)
        guard let c = sheets[p.sheet]?.cgImage else { return nil }
        let w = info.width!, h = info.height!
        return c.cropping(to: CGRect(x: p.col * w, y: p.row * h, width: w, height: h)).map { UIImage(cgImage: $0) }
    }
}

// MARK: - What the glass bar opens

struct TrayClose: View {
    var action: () -> Void
    var body: some View {
        Button(action: action) { Image(systemName: "chevron.down").font(.system(size: 14, weight: .semibold)).foregroundStyle(Color(hex: 0xe6e6e6)).frame(width: 44, height: 34).contentShape(Rectangle()) }
            .buttonStyle(PressStyle()).accessibilityLabel("Close")
    }
}

/// The show's episodes in a row, a season at a time, opened at the one playing.
struct VEpisodeRow: View {
    let eps: [VEp]
    let current: String
    var close: () -> Void
    var pick: (String) -> Void
    @State private var season: Int?

    var body: some View {
        // specials last
        let seasons = Array(Set(eps.map(\.season))).sorted { ($0 == 0 ? Int.max : $0) < ($1 == 0 ? Int.max : $1) }
        let shown = season ?? eps.first { $0.id == current }?.season ?? seasons.first ?? 1
        VStack(spacing: 8) {
            HStack(spacing: 0) {
                ScrollViewReader { sr in
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 6) {
                            ForEach(seasons, id: \.self) { s in
                                Button { withAnimation(.easeOut(duration: 0.2)) { season = s } } label: {
                                    Text(s == 0 ? "Specials" : "Season \(s)").font(.q(14)).foregroundStyle(s == shown ? Color.bg : Color(hex: 0xe6e6e6))
                                        .padding(.horizontal, 14).frame(height: 34).background(s == shown ? Color.pink : Color.white.opacity(0.12), in: Capsule())
                                }
                                .buttonStyle(PressStyle()).id(s)
                            }
                        }
                        .padding(.horizontal, 14)
                    }
                    .onAppear { sr.scrollTo(shown, anchor: .center) }
                }
                TrayClose(action: close).padding(.trailing, 10)
            }
            ScrollViewReader { sr in
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(alignment: .top, spacing: 12) { ForEach(eps.filter { $0.season == shown }) { card($0) } }.padding(.horizontal, 14)
                }
                .frame(height: 126).id(shown)
                .onAppear { sr.scrollTo(current, anchor: .center) }
            }
        }
    }

    private func card(_ e: VEp) -> some View {
        let on = e.id == current
        return Button { pick(e.id) } label: {
            VStack(alignment: .leading, spacing: 5) {
                ZStack(alignment: .bottomLeading) {
                    Color(hex: 0x18181c)
                    if let u = e.img { Pic_(u, radius: 0).frame(width: 150, height: 84) }
                    if e.pct > 0.01 && !e.played { Rectangle().fill(Color.pink).frame(width: 150 * e.pct, height: 3) }
                }
                .frame(width: 150, height: 84).clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                .overlay { if on { RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(Color.pink, lineWidth: 2) } }
                Text((e.number.map { "\($0). " } ?? "") + e.name).font(.q(13)).foregroundStyle(on ? Color.pink : Color(hex: 0xf2f2f2)).lineLimit(1)
                Text(on ? "Playing" : (e.seconds > 0 ? "\(max(1, Int((e.seconds / 60).rounded())))m" : "") + (e.played ? " · Watched" : "")).font(.q(11)).foregroundStyle(Color(hex: 0xb8b8b8))
            }
            .frame(width: 150, alignment: .leading).contentShape(Rectangle())
        }
        .buttonStyle(PressStyle()).disabled(on).id(e.id)
    }
}

struct VFace: View {
    let url: URL?
    let size: CGFloat
    var body: some View {
        ZStack {
            Color(hex: 0x26262b)
            Image(systemName: "person.fill").font(.system(size: size * 0.4)).foregroundStyle(Color.dimText)
            if let url { Pic_(url, radius: 0).frame(width: size, height: size) }
        }
        .frame(width: size, height: size).clipShape(Circle())
    }
}

struct VCastRow: View {
    let cast: [CastPerson]
    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            LazyHStack(alignment: .top, spacing: 10) {
                ForEach(Array(cast.enumerated()), id: \.offset) { _, p in
                    VStack(spacing: 4) {
                        VFace(url: p.img, size: 64)
                        Text(p.name).font(.q(13)).foregroundStyle(Color(hex: 0xf2f2f2))
                        Text(p.role ?? "").font(.q(11)).foregroundStyle(Color(hex: 0xb8b8b8))
                    }
                    .lineLimit(1).frame(width: 96).accessibilityElement(children: .combine)
                }
            }
            .padding(.horizontal, 14)
        }
        .frame(height: 104)
    }
}

/// Films or shows like this one. A tap leaves the player for its page.
struct VSimilarRow: View {
    let items: [Item]?
    var pick: (Item) -> Void
    var body: some View {
        if let items, items.isEmpty {
            Text("Nothing similar in your library").font(.q(14)).foregroundStyle(Color.midText).frame(maxWidth: .infinity).frame(height: 156)
        } else {
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: 10) {
                    if let items {
                        ForEach(items) { it in
                            Button { pick(it) } label: {
                                VStack(alignment: .leading, spacing: 5) {
                                    Pic_(Pic.poster(it, h: 400), radius: 10).frame(width: 88, height: 132)
                                    Text(it.title).font(.q(12)).foregroundStyle(Color(hex: 0xf2f2f2)).lineLimit(1).frame(width: 88, alignment: .leading)
                                }
                            }
                            .buttonStyle(PressStyle())
                        }
                    } else { ForEach(0..<8, id: \.self) { _ in Skeleton(width: 88, height: 132, radius: 10) } }
                }
                .padding(.horizontal, 14)
            }
            .frame(height: 156)
        }
    }
}

// MARK: - The next episode

struct VNextCard: View {
    let ep: VEp
    /// seconds left, of how many; nil: it waits to be tapped
    let left: Double?
    let total: Double
    var play: () -> Void
    var stay: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 12) {
                ZStack { Color(hex: 0x18181c); if let u = ep.img { Pic_(u, radius: 0) } }
                    .frame(width: 112, height: 63).clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                VStack(alignment: .leading, spacing: 3) {
                    Text(left.map { "Next episode in \(max(1, Int($0.rounded(.up))))" } ?? "Next episode").font(.q(13)).foregroundStyle(Color.pink).monospacedDigit()
                    Text(ep.name).font(.q(16)).foregroundStyle(Color(hex: 0xf2f2f2)).lineLimit(2)
                    Text(ep.code).font(.q(12)).foregroundStyle(Color(hex: 0xb8b8b8))
                }
                Spacer(minLength: 0)
            }
            HStack(spacing: 8) {
                Button(action: stay) {
                    Text("Watch credits").font(.q(15)).foregroundStyle(Color(hex: 0xf2f2f2)).frame(maxWidth: .infinity).frame(height: 42)
                        .background(Color.white.opacity(0.14), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                }
                Button(action: play) {
                    HStack(spacing: 6) { Icon(name: "play", size: 18, color: .bg); Text("Play now").font(.q(15)).foregroundStyle(Color.bg) }
                        .frame(maxWidth: .infinity).frame(height: 42)
                        .background {
                            // fills up as the time runs out
                            GeometryReader { g in
                                ZStack(alignment: .leading) {
                                    Color.pink.opacity(left == nil ? 1 : 0.6)
                                    if let left { Color.pink.frame(width: g.size.width * max(0, min(1, 1 - left / max(1, total)))).animation(.linear(duration: 0.5), value: left) }
                                }
                            }
                        }
                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                }
            }
            .buttonStyle(PressStyle())
        }
        .padding(14).frame(width: 330)
        .background(Color.clear.glassEffect(.regular.tint(Color.bg.opacity(0.55)), in: RoundedRectangle(cornerRadius: 24, style: .continuous)))
    }
}
