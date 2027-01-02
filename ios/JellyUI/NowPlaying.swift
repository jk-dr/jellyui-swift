import AVKit
import SwiftUI
import UIKit

/// How far a swipe had got at its furthest (kept without redrawing anything).
@MainActor private final class Swipe { var start: CGPoint?; var peak: CGFloat = 0; var at = Date.distantPast }
/// A swipe that opens or closes the full screen had turned round when the finger let go: moving back, or already a good part of the
/// way back. `speed`: how much further it would have gone on its way (negative: back).
private func turnedBack(_ now: CGFloat, peak: CGFloat, speed: CGFloat) -> Bool { speed < -30 || (speed < 90 && now < peak * 0.7) }

func timeText(_ s: Double) -> String {
    guard s.isFinite, s >= 0 else { return "0:00" }
    let t = Int(s)
    let h = t / 3600, m = (t % 3600) / 60, r = t % 60
    return (h > 0 ? "\(h):" + String(format: "%02d", m) : "\(m)") + ":" + String(format: "%02d", r)
}

// MARK: - A title or artist too long for its place scrolls (the web's marquee)

struct MarqueeText: View {
    let text: String
    var font: Font
    var color: Color
    var center = false
    /// above 0: thickened by this much (the font has no bold)
    var bold: CGFloat = 0
    /// not on screen just now (the title of the other view): it doesn't slide
    var hidden = false
    @Environment(\.still) private var still
    @State private var box: CGFloat = 0
    @State private var w: CGFloat = 0
    @State private var x: CGFloat = 0
    /// a new one for every slide: what is left of the last (the app was left in the middle of it) isn't added to it.
    /// It was: the line stood too far right after coming back, mostly empty, and rushed in
    @State private var slide = 0
    /// set by the system when a slide has really ended, however long the app was away during it
    private final class Ended { var yes = false }
    private let HOLD = 3.0, SPEED: CGFloat = 38, GAPX: CGFloat = 36

    @ViewBuilder private var line: some View {
        let t = Text(text).font(font).foregroundStyle(color).lineLimit(1).contentTransition(.identity) // (a new name is there at once, not mixed with the last)
        // (a new name is a new view, at its full width at once: the old one's width grew into it, cutting it short on the way)
        Group { if bold > 0 { t.heavy(bold).accessibilityElement(children: .ignore).accessibilityLabel(text) } else { t } }
            .id(text).transition(.identity)
    }

    private func reset() {
        var t = Transaction(); t.disablesAnimations = true
        withTransaction(t) { x = 0; slide += 1 }
    }

    var body: some View {
        let over = box > 0 && w > box + 2
        let d = w + GAPX
        let cruise = max(0.01, Double(d / SPEED))
        ZStack(alignment: center && !over ? .center : .leading) {
            if Away.shared.on {
                line // out of sight: plain, still text
            } else if over {
                // one slide a cycle, handed to the system to draw (no redraw at all during the 3 s hold)
                HStack(spacing: GAPX) {
                    line.fixedSize()
                    line.fixedSize()
                }.offset(x: x).id(slide).transition(.identity).frame(width: box, alignment: .leading)
                // (out of sight nothing of it may move or be measured again: it went round and round there, building the name anew each
                // time, until iOS closed the app for it)
                .task(id: "\(text)|\(Int(d))|\(hidden || still || Away.shared.on)") {
                    if hidden || still || Away.shared.on { if x != 0 { reset() }; return }
                    while !Task.isCancelled {
                        reset()
                        try? await Task.sleep(nanoseconds: UInt64(HOLD * 1e9))
                        await Front.wait()
                        if Task.isCancelled { return }
                        let end = Ended(), mine = slide
                        withAnimation(.linear(duration: cruise)) { x = -d } completion: { end.yes = true }
                        try? await Task.sleep(nanoseconds: UInt64(cruise * 1e9))
                        while !end.yes, slide == mine, !Task.isCancelled { try? await Task.sleep(nanoseconds: 50_000_000) }
                        await Front.wait()
                    }
                }
            } else {
                line
            }
        }
        .frame(maxWidth: .infinity, alignment: center ? .center : .leading).clipped()
        .geometryGroup() // a new name put in while the line is moving moves with it, instead of waiting at its end place
        .background(GeometryReader { g in Color.clear.onAppear { box = g.size.width }.onChange(of: g.size.width) { _, v in if abs(v - box) > 0.6, !Away.shared.on { box = v } }.onChange(of: Away.shared.on) { _, a in if !a, abs(g.size.width - box) > 0.6 { box = g.size.width } } })
        .background(alignment: .leading) {
            Text(text).font(font).lineLimit(1).fixedSize().hidden()
                .background(GeometryReader { g in Color.clear.onAppear { w = g.size.width }.onChange(of: g.size.width) { _, v in if abs(v - w) > 0.6, !Away.shared.on { w = v } }.onChange(of: Away.shared.on) { _, a in if !a, abs(g.size.width - w) > 0.6 { w = g.size.width } } })
        }
    }
}

// MARK: - Player bar

/// The web's phone player bar: a cover (80 px) at the left beside both rows; the name and artist on the top row, centred;
/// Back / Play / Next on the second row with the heart in the top right corner and the three dots at the far right; the progress bar along the bottom.
struct MiniPlayer: View {
    @Environment(PlayerModel.self) private var pm
    @Environment(Nav.self) private var nav
    @State private var closeAsk = false
    @State private var opening = false
    @State private var swipe = Swipe()
    @State private var tint = Color(hex: 0x1c1c1f)

    var body: some View {
        if let it = pm.current {
            let fav = Favs.isFav(it), waiting = pm.awaiting
            // the web's phone player bar: cover, name and artist, then Back / Play / Next on one row; times and the bar under it
            VStack(spacing: 2) {
                HStack(spacing: 12) {
                    Button { tap { open() } } label: {
                        HStack(spacing: 12) {
                            Pic_(waiting ? nil : Pic.square(it, 160), radius: 8).frame(width: 52, height: 52)
                            VStack(alignment: .leading, spacing: 1) {
                                MarqueeText(text: waiting ? "Waiting For Songs" : it.title, font: .q(15), color: .pink)
                                // lighter than the usual dim grey, with a soft shadow: readable over any cover's colour
                                MarqueeText(text: waiting ? "Guests can add them" : it.artistLine, font: .q(12), color: Color.white.opacity(0.68))
                                    .shadow(color: .black.opacity(0.45), radius: 3, y: 1)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    HStack(spacing: 4) {
                        mini("skipPrev") { tap { pm.previous() } }
                        Button { tap { pm.toggle() } } label: {
                            RoundIcon(name: pm.showsPause ? "pause" : "play", color: .bg).frame(width: 22, height: 22)
                                .frame(width: 46, height: 46).background(Color.pink, in: Circle())
                        }.buttonStyle(PressStyle()).accessibilityLabel(pm.showsPause ? "Pause" : "Play")
                        mini("skipNext") { tap { pm.nextSong() } }
                    }
                }
            }
            .padding(.leading, 13).padding(.trailing, 10).padding(.vertical, 10)
            // Liquid Glass, like the tab bar under it (the web's corner: 20). It is a layer behind the bar, not on it:
            // .glassEffect on the bar itself swallowed every tap on its buttons, which fell through to the page beneath
            .background {
                Color.clear
                    .glassEffect(.regular.tint(tint.opacity(0.6)), in: RoundedRectangle(cornerRadius: 20, style: .continuous))
                    .allowsHitTesting(false)
            }
            .contentShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
            .task(id: waiting ? "" : it.id) {
                // the cover's average colour, darkened, as the web's bar does
                guard !waiting, let u = Pic.square(it, 160), let c = await CoverColours.load(u) else {
                    if !Task.isCancelled { withAnimation(.easeInOut(duration: 0.3)) { tint = Color(red: 0.19, green: 0.05, blue: 0.07) } } // no cover: Monarth's own
                    return
                }
                _ = await CoverInk.load(u) // ready for the full screen's first frame
                var r: Float = 0, g: Float = 0, b: Float = 0
                for k in stride(from: 0, to: c.count, by: 3) { r += c[k]; g += c[k + 1]; b += c[k + 2] }
                let n = Float(max(1, c.count / 3))
                // darkened as the web's bar is, and never lighter than a dark grey: a white or grey cover used to give a
                // mid-grey bar that the grey artist name disappeared into
                let lum = (0.2126 * r + 0.7152 * g + 0.0722 * b) / n
                let dim: Float = min(0.55, 0.24 / max(0.01, lum))
                let c2 = Color(red: Double(r / n * dim), green: Double(g / n * dim), blue: Double(b / n * dim))
                // a skip changes the bar's colour at once; a song that ended fades into the next one's
                // (nor is it faded under the full screen: the glass was made anew for every frame of it, unseen, and the join stuttered)
                if pm.smoothChange, !pm.covered { withAnimation(.easeInOut(duration: 0.6)) { tint = c2 } } else { tint = c2 }
            }
            // every picture the full screen draws (its big cover, the next song's, the queue's thumbnails) is fetched while
            // the bar shows, so the sheet never slides up with an empty square
            .task(id: "\(it.id)|\(pm.queue.count)") { await FullArt.warm(pm) }
            .padding(.horizontal, 12)
            .contextMenu {
                Button { Favs.toggle(it) } label: { Label(fav ? "Remove from Favourites" : "Favourite", sym: fav ? "heart.slash" : "heart") }
                Button { open() } label: { Label("Lyrics and full screen", sym: "music.quarternote.3") }
                Button(role: .destructive) { closeAsk = true } label: { Label("Close playback", sym: "xmark") }
            }
            // a swipe up from anywhere on the bar (its buttons too) opens the full screen
            // (not one that had turned back down when the finger let go)
            .simultaneousGesture(DragGesture(minimumDistance: 10).onChanged { v in
                if v.startLocation != swipe.start { swipe.start = v.startLocation; swipe.peak = 0 }
                swipe.peak = max(swipe.peak, -v.translation.height)
                if swipe.peak > 20 { swipe.at = Date() }
            }.onEnded { v in
                let up = -v.translation.height
                if up > 36 && abs(v.translation.width) < up && !turnedBack(up, peak: swipe.peak, speed: v.translation.height - v.predictedEndTranslation.height) { open() }
            })
            .alert("Close playback?", isPresented: $closeAsk) {
                Button("Cancel", role: .cancel) {}
                Button("Close", role: .destructive) { pm.stop() }
            } message: { Text("This stops the music and removes everything from the queue.") }
        }
    }

    /// a button's action, unless the finger had swiped up and come back: let go near the button, that still counted as a tap on it
    private func tap(_ action: () -> Void) { if Date().timeIntervalSince(swipe.at) > 0.3 { action() } }

    private func open() {
        FrameMonitor.event("player", "open")
        // a full screen that was left marked open but is not showing (a close that was cut short) is reset, so a tap always opens it
        func show() { if pm.showFull { pm.showFull = false; DispatchQueue.main.async { pm.showFull = true } } else { pm.showFull = true } }
        guard let c = pm.current, !FullArt.ready(c) else { show(); return }
        // the art is not in memory yet (a song just started): the sheet waits for it, but only a moment (0.25 s), and not
        // past the loading finishing: a picture that failed to load never counts as ready, which made every open wait in full
        if opening { return }
        opening = true
        Task { @MainActor in
            var done = false
            Task { await FullArt.prepare(c); done = true }
            let end = Date().addingTimeInterval(0.25)
            while !done && !FullArt.ready(c) && Date() < end { try? await Task.sleep(nanoseconds: 15_000_000) }
            opening = false
            FrameMonitor.event("player", FullArt.ready(c) ? "art ready" : "art late, opening anyway")
            show()
        }
    }

    private func mini(_ name: String, color: Color = Color(hex: 0xd4d4d4), _ a: @escaping () -> Void) -> some View {
        Button(action: a) { RoundIcon(name: name, color: color).frame(width: 20, height: 20).frame(width: 38, height: 38) }.buttonStyle(.plain)
    }
}

/// A thin progress bar, drawn from the player's own clock a frame at a time.
/// The pictures the full screen needs, loaded ahead of it.
@MainActor
enum FullArt {
    /// the big cover, and the small one the colours, the backdrop and the header come from
    static func ready(_ it: Item) -> Bool {
        guard let small = Pic.square(it, 160) else { return true }
        let big = Pic.square(it, 700)
        return CoverColours.cached(small) != nil && CoverInk.cached(small) != nil
            && ImageStore.shared.cached(small) != nil && (big.map { ImageStore.shared.cached($0) != nil } ?? true)
    }

    static func prepare(_ it: Item) async {
        guard let small = Pic.square(it, 160) else { return }
        async let big = loadBig(Pic.square(it, 700))
        _ = await CoverColours.load(small)
        _ = await CoverInk.load(small)
        _ = await big
    }

    private static func loadBig(_ u: URL?) async -> UIImage? {
        guard let u else { return nil }
        return await ImageStore.shared.load(u)
    }

    /// the song playing and the next one in full, the queue's nearby rows as thumbnails
    static func warm(_ pm: PlayerModel) async {
        guard let c = pm.current else { return }
        await prepare(c)
        if Task.isCancelled { return }
        if let n = pm.next { await prepare(n) }
        if Task.isCancelled { return }
        let q = pm.queue, i = pm.index
        let lo = max(0, i - 2), hi = min(q.count, i + 25)
        guard lo < hi else { return }
        let urls = q[lo..<hi].compactMap { Pic.thumb($0, 132) }.filter { ImageStore.shared.cached($0) == nil }
        await withTaskGroup(of: Void.self) { g in
            for u in urls { g.addTask { _ = await ImageStore.shared.load(u) } }
        }
    }
}

struct MiniProgress: View {
    let duration: Double
    @Environment(PlayerModel.self) private var pm
    var body: some View {
        // redrawn as the player's clock moves (twice a second), not 20 times a second: on a bar this short a step is under a point
        let f = duration > 0 ? max(0, min(1, pm.now / duration)) : 0
        GeometryReader { g in
            ZStack(alignment: .leading) {
                Capsule().fill(Color.white.opacity(0.3))
                Capsule().fill(Color.pink).frame(width: g.size.width * CGFloat(f))
            }
        }.frame(height: 6)
        .frame(height: 20)
    }
}

// MARK: - Full screen

private let SHEET = Animation.timingCurve(0.22, 0.61, 0.36, 1, duration: 0.17)
private let FAR: CGFloat = 90

/// The cover with its names, one moving piece: the large name under it, the small one beside it, all placed from the same numbers in
/// the same frame. Moved each by itself, the names trailed behind the cover.
private struct ArtStage<Cover: View, Under: View, Beside: View>: View, Animatable {
    /// 0 in its small place, 1 in its large one
    var v: CGFloat
    /// how far off the line between the two a finger has it
    var drift: CGSize
    var lift: CGFloat
    var small: CGRect, large: CGRect
    @ViewBuilder var cover: Cover
    @ViewBuilder var under: Under
    @ViewBuilder var beside: Beside

    typealias Two<A: VectorArithmetic, B: VectorArithmetic> = AnimatablePair<A, B>
    var animatableData: Two<Two<Two<CGFloat, CGFloat>, CGSize.AnimatableData>, Two<CGRect.AnimatableData, CGRect.AnimatableData>> {
        get { .init(.init(.init(v, lift), drift.animatableData), .init(small.animatableData, large.animatableData)) }
        set {
            v = newValue.first.first.first; lift = newValue.first.first.second; drift.animatableData = newValue.first.second
            small.animatableData = newValue.second.first; large.animatableData = newValue.second.second
        }
    }

    var body: some View {
        let W = UIScreen.main.bounds.width
        let side = (small.width + (large.width - small.width) * v) * (1 + 0.04 * lift)
        let x = small.midX + (large.midX - small.midX) * v + drift.width - side / 2
        let y = small.midY + (large.midY - small.midY) * v + drift.height - side / 2
        let shrink = max(0.01, side / max(1, large.width))
        // one name hands over to the other around half way (never neither)
        let u = max(0, min(1, (v - 0.3) / 0.4)), big = u * u * (3 - 2 * u)
        ZStack(alignment: .topLeading) {
            under.frame(width: W - 36)
                .scaleEffect(max(0.01, shrink), anchor: .top)
                .opacity(Double(big))
                .offset(x: x + side / 2 - (W - 36) / 2, y: y + side)
            beside.frame(width: W - 134, alignment: .leading).frame(minHeight: 44)
                .opacity(Double(1 - big))
                .offset(x: x + side + 14, y: y)
            // laid out at its large size and scaled down, never resized: under a finger, a new layout for every step dropped frames
            cover.frame(width: large.width, height: large.width)
                .clipShape(RoundedRectangle(cornerRadius: (8 + 4 * v) / shrink, style: .continuous))
                .scaleEffect(shrink, anchor: .topLeading)
                .offset(x: x, y: y)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    }
}

struct NowPlaying: View {
    @Environment(PlayerModel.self) private var pm
    private let settings = Settings.shared
    @State private var sheetY: CGFloat = UIScreen.main.bounds.height
    /// the queue: 0 closed, 1 small (the controls risen, the list under them), 2 full (the list fills the screen); in between while a finger moves it
    @State private var qp: CGFloat = 0
    /// The same for the lyrics and everything above them, in two parts: the way up to the small queue (0...1), and on to the full one
    /// (0...1). They don't take part in the spring: they come to rest at the small queue's height, and only what is below bounces.
    @State private var low: CGFloat = 0
    @State private var high: CGFloat = 0
    /// how those two move. (Set in the same moment as the queue's level, they would go by its animation, or it by theirs: one update has one)
    @State private var calm = Animation.spring(response: 0.3, dampingFraction: 1)
    private var keepAwake: Bool { !coverOnly && !settings.lyricsHidden && !lines.isEmpty && pm.isPlaying && qp < 1.5 }
    @State private var zoneDrag = false // a swipe from the controls is moving the queue: the list under it must not scroll
    @State private var qBase: CGFloat = 0 // the level when the drag began
    @State private var qPeak: CGFloat = 0 // the highest it was pulled in this drag
    @State private var pull = Swipe()
    @State private var qFromButton = false // the full queue was opened by the queue button (its close button then closes it altogether)
    @State private var mode = 0 // 0 undecided, 1 closing the sheet, 2 moving the queue
    @State private var edge = false
    @State private var gestureStart: CGPoint? // where the drag under way began; nil between drags
    @State private var early = false
    @State private var late = false
    @State private var lyricsFor: String?
    @State private var shown = false
    @State private var lines: [LyricLine] = []
    @State private var loading = true
    @State private var lyricsOffline = false // no connection and no saved lyrics for this song
    /// lyrics turned off with the lyrics button: remembered when the screen is closed and opened again, and from song to song
    @State private var coverOnly = UserDefaults.standard.bool(forKey: "player.coverOnly")
    @State private var look = CoverLook()
    @State private var tint = EdgeTint(PlayerModel.shared.current.flatMap { Pic.square($0, 160) })
    @State private var leaving = false
    @State private var placesOpen = false // the album and artists of the song, listed at its name
    /// when a finger last moved the sheet or the queue. The buttons ride along under it, so letting go counted as a tap on the
    /// one the swipe began on (it switched repeat on)
    private final class Moved { var at = Date.distantPast }
    @State private var moved = Moved()
    private func press(_ action: () -> Void) { if Date().timeIntervalSince(moved.at) > 0.3 { action() } }
    /// the cover held by a finger: how far it is from its small place (0) to its large one (1), and how far off the line between
    /// them. nil when it isn't held: it is at one end or the other
    @State private var grab: CGFloat?
    @State private var drift: CGSize = .zero
    @State private var lift: CGFloat = 0 // 1 while it is held: a touch larger
    @State private var grabbed: (from: CGRect, to: CGRect, wasLarge: Bool)? // where it was picked up, and the place it can be taken to
    /// a finger resting on the large cover has picked it up: any way it moves now takes the cover along (a quick swipe there still
    /// raises the queue or closes the screen)
    @GestureState private var armed = false
    @GestureState private var touching = false
    /// the lyrics can be shown for this song (there are some, or they are on their way)
    private var canLyrics: Bool { !settings.lyricsHidden && (loading || !lines.isEmpty) }
    /// the cover's two places: small in the header over the lyrics, large in the middle without them
    private var places: (small: CGRect, large: CGRect) {
        let p = stood, up = ride.up
        return (p.small.offsetBy(dx: 0, dy: -up), p.large.offsetBy(dx: 0, dy: -up))
    }
    /// how far the page rides up with the list. What stands above the controls keeps its place while they spring past the small queue, and
    /// is pushed along only once they reach the header. Without lyrics the cover and the name go with the controls, spring and all.
    private var ride: Ride {
        let H = UIScreen.main.bounds.height
        return Ride(L: qg.lifted(qp), high: high, g: qg, room: showsLyrics ? max(0, H - Insets.top - 76 - 222 - Insets.bottom - qg.lift) : nil)
    }
    /// the same, before they ride up with the list on its way to the full queue
    private var stood: (small: CGRect, large: CGRect) {
        let W = UIScreen.main.bounds.width, H = UIScreen.main.bounds.height, top = Insets.top
        let room = H - (top + 64) - (222 + Insets.bottom + low * qg.lift)
        let side = max(72, min(420, W * 0.82, room - 90))
        return (CGRect(x: 16, y: top + 14, width: 44, height: 44),
                CGRect(x: (W - side) / 2, y: top + 64 + (room - nameH - side) / 2, width: side, height: side))
    }
    /// the lyrics stay up a moment after they are turned off, to fade out (then they are taken down: nothing is drawn unseen)
    @State private var lyricsUp = false
    /// the song whose name and cover are up: set together with its lyrics, so the name never changes in the old layout first
    @State private var cur: Item? = PlayerModel.shared.current
    /// one more when a skip also changes the layout (a song with lyrics, then one without, or back): the cover glides to its other
    /// place and turns into the new song's on the way; the old layout's lines fade out still the old song's
    @State private var turn = 0
    /// one more each time the app comes back to the screen: nothing is drawn while it is away, and lines that changed meanwhile came
    /// back stuck half way through their fades (all blurred and dark), so the lyrics are put up afresh
    /// the song before, for that moment: the name that is leaving stays its own, the one coming in is the new song's
    @State private var old: Item?
    @State private var nameH: CGFloat = 81 // the height of the large name under the cover
    private var showsLyrics: Bool { !coverOnly && !settings.lyricsHidden && (loading || !lines.isEmpty) }
    private static let swap = Animation.spring(response: 0.45, dampingFraction: 0.88)

    private var qg: QGeo { QGeo(H: UIScreen.main.bounds.height, top: Insets.top, bottom: Insets.bottom) }

    init() {
        // it was taken down while the app was away: there again as it was left, at once
        if Date().timeIntervalSince(Away.shared.restored) < 1 {
            let q = Away.shared.queue
            _sheetY = State(initialValue: 0); _shown = State(initialValue: true); _early = State(initialValue: true); _late = State(initialValue: true)
            _qp = State(initialValue: q.level); _low = State(initialValue: min(1, q.level)); _high = State(initialValue: max(0, q.level - 1)); _qBase = State(initialValue: q.level); _qFromButton = State(initialValue: q.byButton)
        }
        // lyrics (or the knowledge that there are none) loaded ahead are there from the first frame: no spinner swapped for the cover after the opening
        if let c = PlayerModel.shared.current, let m = LyricsMemo.map[c.id] ?? LyricsStore.savedLines(c) {
            LyricsMemo.map[c.id] = m // (read from the phone's copy when not in memory yet: the first open after launch)
            _lines = State(initialValue: m); _loading = State(initialValue: false); _lyricsFor = State(initialValue: c.id)
            _early = State(initialValue: true) // the column is there from the first frame, so it slides up with the sheet (and down with it on closing)
        } else if let c = PlayerModel.shared.current, LyricsKnown.none(c) {
            _loading = State(initialValue: false); _lyricsFor = State(initialValue: c.id)
        }
    }

    /// both songs' lyrics while one runs into the other
    private struct Duo { let blend: PlayerModel.Blend, a: [LyricLine], b: [LyricLine] }
    @State private var duo: Duo?
    /// a join between a song with lyrics and one without (`comes`: the second one has them): the cover and the name glide from
    /// the one place to the other half way through, together with the lyrics coming or going (`past`: they have)
    private struct Cross { let blend: PlayerModel.Blend, song: Item, lines: [LyricLine], comes: Bool }
    @State private var crossing: Cross?
    @State private var past = false
    private var cross: Cross? { crossing.flatMap { $0.blend == pm.blend && !coverOnly && !settings.lyricsHidden ? $0 : nil } }
    /// the columns of lyrics up: one, or in a join both songs' (`side` 1 the one ending, 2 the one coming in)
    private struct Column: Identifiable { let id: String, song: String?, lines: [LyricLine], side: Int, ink: Ink? }
    @ViewBuilder private func column(_ c: Column, song: String?, showLyrics: Bool, grabbed: CGFloat) -> some View {
        // two songs run into one another: their lines lie in the same place, and the second song's background and words fade in over the first's
        LyricsView(lines: c.lines, player: pm, song: c.song, unseen: qp > 1.98 || grabbed > 0.98, topInset: -12, bottomInset: UIScreen.main.bounds.height * 0.4,
                   raised: low, shown: (UIScreen.main.bounds.height - Insets.top - 76 - 222 - Insets.bottom - 1.14 * qg.lift) / Smaller.to)
            .modifier(Smaller(raised: low))
            .modifier(LoopFade(song: c.side == 0 ? c.song : nil))
            .modifier(MixFade(side: c.side, hidden: qp > 0.5 && c.song != song))
            .allowsHitTesting(c.song == song)
            .environment(\.ink, c.ink ?? look.ink)
            .transaction(value: showLyrics) { $0.animation = nil } // it fades in at its place, it doesn't scroll there
            // (and a fresh one on coming back to the app) a new song gets a new column: it starts at its own first line, with no glide from the last song's place
            // the last song's lines stay, still, and fade out as the new ones come up: taken away at once, the column
            // was empty for the moment the new one needed to find its place
            // (in a join always softly, also after a song that was put on by hand)
            .transition(.asymmetric(insertion: pm.joining ? .opacity.animation(.easeInOut(duration: 0.6)) : pm.smoothChange ? .opacity.animation(.easeIn(duration: 0.22)) : .identity,
                                    removal: .opacity.animation(.easeOut(duration: pm.joining ? 0.6 : 0.22))))
    }
    /// the song's name and artist, large under the cover or small beside it; in a join both songs', one going as the other comes
    @ViewBuilder private func names(_ it: Item?, center: Bool, hidden: Bool) -> some View {
        let b = pm.blend.flatMap { b in b.a.id != b.b.id && (it?.id == b.a.id || it?.id == b.b.id) ? b : nil }
        ZStack(alignment: center ? .top : .leading) {
            // (each song's name stays its own view as the second song becomes the current one: changed over, the old name flashed up)
            ForEach(b.map { [$0.a, $0.b] } ?? [it].compactMap { $0 }) { s in
                let mine = s.id == it?.id
                name(s, b.map { s.id == $0.a.id ? $0.b : $0.a }, part: b == nil ? 0 : s.id == b?.b.id ? 2 : 1, center: center, hidden: hidden, over: b != nil && s.id == b?.b.id)
                    .transition(.identity).accessibilityHidden(!mine)
            }
        }
    }
    /// `over`: the second copy, which leaves out what both songs share (that line stays as it is)
    @ViewBuilder private func name(_ it: Item?, _ other: Item?, part: Int, center: Bool, hidden: Bool, over: Bool = false) -> some View {
        let ink = look.ink, title = it?.title ?? "", artist = it?.artistLine ?? ""
        let p = other?.title == title ? (over ? 3 : 0) : part, q = other?.artistLine == artist ? (over ? 3 : 0) : part
        if center {
            VStack(spacing: 0) {
                MarqueeText(text: title, font: .qb(26), color: ink.color(), center: true, bold: 1, hidden: hidden).modifier(MixPart(part: p, text: true)).padding(.top, 24).shadow(color: .black.opacity(0.75), radius: 4, y: 1)
                MarqueeText(text: artist, font: .q(17), color: ink.color(), center: true, hidden: hidden).modifier(MixPart(part: q, text: true)).padding(.top, 6).shadow(color: .black.opacity(0.75), radius: 4, y: 1)
            }
        } else {
            VStack(alignment: .leading, spacing: 0) {
                MarqueeText(text: title, font: .qb(15), color: ink.color(), bold: 0.7, hidden: hidden).modifier(MixPart(part: p, text: true))
                MarqueeText(text: artist, font: .q(12), color: ink.color(), hidden: hidden).modifier(MixPart(part: q, text: true))
            }
        }
    }
    private func corner(_ it: Item, y: CGFloat) -> some View {
        SongMenu(it: it, player: true) { Icon(name: "moreV", size: 22, color: look.ink.color()).frame(width: 44, height: 44).contentShape(Rectangle()) }
            .padding(.top, y).padding(.trailing, 12)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing)
            .modifier(RidesUp(ride: ride, fades: true))
            .animation(calm, value: [low, high])
            .allowsHitTesting(qp < 1.2)
            .zIndex(4)
    }
    private var columns: [Column] {
        if let d = duo, d.blend == pm.blend, showsLyrics {
            return [(d.blend.a, d.a, 1), (d.blend.b, d.b, 2)].map { s, l, side in
                Column(id: "\(s.id)", song: s.id, lines: l, side: side, ink: Pic.square(s, 160).flatMap { CoverInk.cached($0)?.ink })
            }
        }
        if let c = cross { return [Column(id: "\(c.song.id)", song: c.song.id, lines: c.lines, side: 0, ink: Pic.square(c.song, 160).flatMap { CoverInk.cached($0)?.ink })] }
        return lines.isEmpty ? [] : [Column(id: "\(lyricsFor ?? "")", song: lyricsFor, lines: lines, side: 0, ink: nil)]
    }
    private func pairUp() {
        guard let b = pm.blend, b.a.id != b.b.id else { duo = nil; crossing = nil; return }
        /// its lines, none if it is known to have none; nil: not known
        func all(_ s: Item) -> [LyricLine]? {
            if let l = LyricsMemo.map[s.id] ?? LyricsStore.savedLines(s), !l.isEmpty || !pm.isNewToServer(s.id) { return l }
            return LyricsKnown.none(s) ? [] : nil
        }
        let p = all(b.a), q = all(b.b)
        let one = p.flatMap { p in q.map { p.isEmpty != $0.isEmpty } } ?? false // (only one of them has lyrics)
        var way = b.join.course(MixJoin.sung(p ?? []), MixJoin.sung(q ?? []), over: one ? 0.5 : 2.5)
        // lyrics that can't be shown together change as the next song becomes the current one: all the rest does then, too
        func timed(_ l: [LyricLine]?) -> Bool { l?.contains { $0.t != nil } == true }
        if !one, !(timed(p) && timed(q)), !(p?.isEmpty == true && q?.isEmpty == true) { way = b.join.atSwitch }
        pm.goOver(b, way)
        if one, crossing?.blend != b { past = pm.blendShare() > 0.5 }
        crossing = p.flatMap { p in q.flatMap { q in p.isEmpty == q.isEmpty ? nil : Cross(blend: b, song: p.isEmpty ? b.b : b.a, lines: p.isEmpty ? q : p, comes: p.isEmpty) } }
        func known(_ s: Item) -> [LyricLine]? {
            guard let l = LyricsMemo.map[s.id] ?? LyricsStore.savedLines(s), l.contains(where: { $0.t != nil }) else { return nil }
            LyricsMemo.map[s.id] = l; return l
        }
        guard let x = known(b.a), let y = known(b.b) else {
            duo = nil
            return
        }
        duo = Duo(blend: b, a: x, b: y)
    }
    /// the covers of the two songs, whose colours run into one another
    private var pair: CoverPair? { pm.blend.flatMap { x in Pic.square(x.a, 160).flatMap { a in Pic.square(x.b, 160).map { CoverPair(a: a, b: $0, quick: x.join.quick) } } } }

    var body: some View {
        let H = UIScreen.main.bounds.height
        let top = Insets.top, bottom = Insets.bottom
        let it = pm.current
        let g = qg
        let L = g.lifted(qp)
        let ride = ride
        let up = ride.up // how far past the small queue: the header, lyrics and controls ride up with the list
        let named = cur == nil || cur?.id == it?.id ? it : cur
        let smallName = showsLyrics ? named : old ?? named
        let largeName = showsLyrics ? old ?? named : named
        let showLyrics = showsLyrics
        // the cover's place, 0 small to 1 large: everything that rides or fades with it goes by this
        let cross = cross
        let v = grab ?? cross.map { $0.comes == past ? 0 : 1 } ?? (showLyrics ? 0 : 1)
        let spots = places
        let noLyrics = !loading && lines.isEmpty
        let waiting = pm.awaiting // the queue ran out and guests are invited: no song is shown
        let cover = waiting ? nil : it.flatMap { Pic.square($0, 160) }
        let ink = look.ink

        ZStack {
            Color(hex: 0x0a0a0c)
            // the backdrop is there from the first frame (it came in late and faded up from black)
            BackdropView(cover: cover, playing: pm.lit, smooth: pm.smoothChange, pair: pair, tint: tint).allowsHitTesting(false)
            if late, showLyrics, let n = pm.next, n.id != it?.id { LyricMeasure(song: n, player: pm) }
            if late, let g = Grain.image { Image(uiImage: g).resizable(resizingMode: .tile).allowsHitTesting(false) }

            // the lyrics column: 76 under the safe area, 222 above the bottom; the sung line rests in its middle
            ZStack { if showLyrics || lyricsUp || cross != nil || (grab != nil && canLyrics) {
                ZStack {
                    if early { ForEach(columns) { column($0, song: it?.id, showLyrics: showLyrics, grabbed: v) } }
                    if loading && lines.isEmpty {
                        // centred in the lyrics column, in the lyrics' own type, with a light sweeping across it
                        ShimmerText(text: "Loading lyrics", font: .lato(30), color: ink.color())
                            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .center)
                            .offset(x: 23) // the column leaves 46 on the right for the side strip: centred on the screen, not the column
                            // the risen controls cover the column's lower part: centred in what is still seen
                            .offset(y: -low * g.lift / 2)
                            // (only if they take a moment: lyrics that are nearly there don't flash it first)
                            .transition(.asymmetric(insertion: .opacity.animation(.easeIn(duration: 0.2).delay(0.3)), removal: .opacity.animation(.easeOut(duration: 0.15))))
                    }
                    if lyricsOffline && lines.isEmpty {
                        VStack(spacing: 12) {
                            Sym("wifi.slash", 26)
                            Text("Lyrics need a connection").font(.lato(22))
                        }
                        .foregroundStyle(ink.color().opacity(0.55))
                        .frame(maxWidth: .infinity, maxHeight: .infinity).offset(x: 23, y: -low * g.lift / 2)
                        .transition(.opacity)
                    }
                }
                .padding(.top, top + 76).padding(.bottom, 222 + bottom).padding(.trailing, 46)
                .modifier(RidesUp(ride: ride, fades: true, drawn: true))
                .animation(calm, value: [low, high])
                .modifier(OverKeys(L: L, g: g))
                .opacity(Double(max(0, 1 - 1.3 * v)))
                .allowsHitTesting(showLyrics)
                .id(turn)
                .transition(.opacity)
            } }.opacity(waiting ? 0 : 1).animation(.easeInOut(duration: 0.5), value: waiting)
            if waiting {
                ShimmerText(text: "Waiting For Songs", font: .lato(30), color: ink.color())
                    .frame(maxWidth: .infinity, maxHeight: .infinity).padding(.top, top + 76).padding(.bottom, 222 + bottom).offset(y: -low * g.lift / 2)
                    .modifier(RidesUp(ride: ride)).allowsHitTesting(false)
                    .transition(.opacity.animation(.easeInOut(duration: 0.5)))
            }
            do {
                // no lyrics (or hidden): the cover and the name fill the space, centred
                // the column sits between the header room and the controls; as the controls rise over the small queue only the cover
                // shrinks to fit (the title and artist keep their size and stay under it)
                let room = H - (top + 64) - (222 + bottom + low * g.lift)
                let side = max(72, min(420, UIScreen.main.bounds.width * 0.82, room - 90))
                VStack(spacing: 0) {
                    if it != nil {
                        // the large cover's place (the cover itself is drawn over it). Rested on, it is picked up
                        Color.clear.frame(width: side, height: side).contentShape(Rectangle())
                            .simultaneousGesture(LongPressGesture(minimumDuration: 0.18, maximumDistance: 8).sequenced(before: DragGesture(minimumDistance: 0, coordinateSpace: .global))
                                .updating($armed) { s, a, _ in if case .second = s, qp < 1.2 { a = true } }
                                // (the finger is this gesture's from here on: the swipes under it hear no more of it)
                                .onChanged { s in if case .second(_, let d?) = s, armed, mode == 0 || mode == 3 { mode = 3; moved.at = Date(); hold(d) } }
                                .onEnded { s in if case .second(_, let d?) = s, mode == 3 { letGo(d) }; mode = 0 })
                    }
                    Color.clear.frame(height: nameH) // the name under it (drawn with the cover)
                }
                .padding(.horizontal, 18).frame(maxWidth: .infinity, maxHeight: .infinity)
                .padding(.top, top + 64).padding(.bottom, 222 + bottom + min(L, g.lift))
                .offset(y: -up)
                .contentShape(Rectangle()).gesture(zone(H))
                .allowsHitTesting(!showLyrics).accessibilityHidden(showLyrics)
            }

            MixEdges(tint: tint, on: pm.blend != nil).opacity(pm.lit ? 1 : 0.4).animation(.easeInOut(duration: 0.7), value: pm.lit)

            // the strip down the right edge: a swipe up there raises the queue a level (closed -> small -> full), down lowers it or closes the screen.
            // It reaches down to the risen controls, so it works over the small queue too (the shrunk cover no longer covers the right side).
            // (it stays while a swipe is on it: taken away half way up, it took the finger with it and the full queue never opened)
            if qp < 1.5 || zoneDrag {
                // the web's strip is 46, but its lines run nearly to it; here the lines stop 92 from the edge, so the strip takes all of that empty
                // margin (88) and is easy to hit without covering any words
                Color.clear.contentShape(Rectangle()).frame(width: 88).frame(maxWidth: .infinity, alignment: .trailing)
                    .padding(.top, top + 64).padding(.bottom, 222 + bottom + min(L, g.lift))
                    .gesture(zone(H))
            }

            if let it {
                // around the small cover (the header row's own touch area ends right under it)
                let near = reach(spots.small)
                Color.clear.contentShape(Rectangle()).frame(width: near.width, height: near.height).gesture(zone(H))
                    .offset(y: near.minY).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
                    .allowsHitTesting(showLyrics).accessibilityHidden(true)
                HStack(spacing: 14) {
                    // (a button kept the touch to itself until late in a drag, and the cover didn't follow the finger)
                    Color.clear.frame(width: 44, height: 44).contentShape(Rectangle())
                        .onTapGesture { press { requestClose() } }
                        .highPriorityGesture(zone(H)) // a short drag is a drag, not a tap
                        .accessibilityElement().accessibilityAddTraits(.isButton).accessibilityLabel("Close the player")
                }
                .padding(.horizontal, 16).padding(.vertical, 6)
                .frame(maxWidth: .infinity, alignment: .leading)
                // only the header row itself catches touches (a full-screen hit area here used to swallow taps on the lyrics)
                .contentShape(Rectangle()).gesture(zone(H))
                .frame(maxHeight: .infinity, alignment: .top).padding(.top, top + 8)
                .offset(y: -up)
                .allowsHitTesting(showLyrics).accessibilityHidden(!showLyrics)
            }

            // the cover itself: always the same view, so turning the lyrics off never waits for a picture (it flashed grey). Until the
            // large picture is in, it shows the small one.
            if let it = named {
                ArtStage(v: v, drift: drift, lift: lift, small: stood.small, large: stood.large) {
                    // two covers in it, taking turns: when a skip changes the layout, the old song's fades into the new one's on the
                    // way. Both are always there (a view put in or taken out mid-glide doesn't scale with the frame).
                    ZStack {
                        ForEach(0..<2, id: \.self) { k in
                            let up = turn % 2 == k, s = up ? it : old ?? it
                            Pic_(Pic.square(s, 700), radius: 0, low: Pic.square(s, 160), steady: true).opacity(up ? 1 : 0)
                        }
                        // in a join: the second song's comes up over the first's, by how much of it is heard
                        if let b = pm.blend, b.a.id != b.b.id {
                            Pic_(Pic.square(b.a, 700), radius: 0, low: Pic.square(b.a, 160), steady: true, bare: true).transition(.identity)
                            Pic_(Pic.square(b.b, 700), radius: 0, low: Pic.square(b.b, 160), steady: true, bare: true).modifier(MixPart(part: 2)).transition(.identity)
                        }
                    }
                } under: {
                    VStack(spacing: 0) {
                        names(largeName, center: true, hidden: showLyrics)
                        if loading { Spinner().padding(.top, 20) }
                    }
                    .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { nameH = $0 }
                    .accessibilityHidden(showLyrics)
                } beside: {
                    names(smallName ?? it, center: false, hidden: !showLyrics)
                    .accessibilityHidden(!showLyrics)
                }
                .modifier(RidesUp(ride: ride))
                .animation(calm, value: [low, high])
                .animation(.easeOut(duration: 0.25), value: nameH) // (the spinner under the name going)
                .allowsHitTesting(false)
                .opacity(waiting ? 0 : 1).animation(.easeInOut(duration: 0.5), value: waiting).accessibilityHidden(waiting)

                // the name itself: a tap lists the song's album and artists to go to, a swipe is the screen's as beside it
                let area = showLyrics ? CGRect(x: spots.small.maxX + 14, y: spots.small.minY, width: UIScreen.main.bounds.width - 134, height: 44)
                    : CGRect(x: 18, y: spots.large.maxY + 14, width: UIScreen.main.bounds.width - 36, height: 72)
                Color.clear.frame(width: area.width, height: area.height).contentShape(Rectangle())
                    .onTapGesture { press { if SongPlaces.any(it) { placesOpen = true } } }
                    .highPriorityGesture(zone(H)) // a short drag is a drag, not a tap
                    .popover(isPresented: $placesOpen, arrowEdge: .top) {
                        SongPlaces(it: it) { placesOpen = false }.presentationCompactAdaptation(.popover)
                    }
                    .accessibilityElement().accessibilityAddTraits(.isButton).accessibilityLabel("Go to album or artist")
                    .offset(x: area.minX, y: area.minY).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
                    .allowsHitTesting(qp < 1.2 && grab == nil)
                    .onChange(of: it.id) { placesOpen = false }
            }

            // the fade under the risen controls (the cover's bottom colour), half strength. Always there, at nothing while the queue
            // is closed: put in only once the queue opened, it snapped into view
            do {
                TintedFoot(tint: tint, at: 150 / (g.lift + 294 + bottom))
                    .frame(height: g.lift + 294 + bottom).frame(maxHeight: .infinity, alignment: .bottom)
                    .opacity(0.5 * Double(min(1, qp))).offset(y: 24 * (1 - min(1, qp)))
                    .allowsHitTesting(false)
            }

            // the queue: always as tall as the full queue, moved (never resized) with the finger
            QueuePanel(level: qp, set: { setQ($0) }, zone: zone(H, noQueue: true), top: top, bottom: bottom, locked: zoneDrag, below: g.range)
                .frame(height: H - g.qtop).frame(maxHeight: .infinity, alignment: .bottom)
                .offset(y: g.listY(qp))
                .opacity(late ? Double(min(1, qp * 5)) : 0)
                .environment(\.still, qp < 0.1)
                .allowsHitTesting(qp > 0.5)

            // with no queue: a faint bar at the very bottom, under the controls. A tap or a pull up opens the queue
            Button { press { setQ(1) } } label: {
                Capsule().fill(look.ink.color().opacity(0.35)).frame(width: 40, height: 4)
                .frame(width: 140, height: 34).contentShape(Rectangle())
            }
            .buttonStyle(PressStyle())
            .simultaneousGesture(zone(H))
            .accessibilityLabel("Show the queue")
            .opacity(Double(max(0, 1 - qp * 3)))
            .allowsHitTesting(qp < 0.3)
            .padding(.bottom, max(4, bottom - 18))
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
            .zIndex(4)

            // the song's menu: the top right corner, level with the small cover (favourites are in it)
            if let it { corner(it, y: top + 14) }

            // the full queue's close button: on top of everything, sliding in from the right once the queue is full
            let fullQ = qp > 1.5
            // closes the queue altogether (not back to the small one)
            Button { setQ(0) } label: {
                Sym("xmark", 20).foregroundStyle(Color(hex: 0xf2f2f2))
                    .frame(width: 52, height: 52)
                    .contentShape(Circle().inset(by: -12))
            }
            .buttonStyle(.plain)
            .glassEffect(.regular.interactive(), in: Circle())
            // (labelled on the button itself: on the full-screen frame below it covered the whole screen for VoiceOver)
            .accessibilityLabel("Close the queue")
            .accessibilityHidden(!fullQ)
            .offset(x: fullQ ? 0 : 140)
            .animation(fullQ ? .timingCurve(0.2, 0.8, 0.2, 1, duration: 0.3) : .easeOut(duration: 0.2), value: fullQ)
            .padding(.trailing, 14).padding(.bottom, 12 + bottom * 0.6)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing)
            .allowsHitTesting(fullQ)
            .zIndex(5)

            // the whole width around the controls takes the swipes (down: lower the queue or close; up: raise it), as the web's
            // "everything under the progress bar"; it ends where the small queue's list begins, so it never covers the songs
            Color.clear.contentShape(Rectangle())
                .frame(height: 222).padding(.bottom, bottom + 4)
                .frame(maxHeight: .infinity, alignment: .bottom)
                .offset(y: -L)
                .allowsHitTesting(qp < 1.5 || zoneDrag)
                .gesture(zone(H))

            controls(it, noLyrics: noLyrics, bottom: bottom, H: H)
                .offset(y: -L)
                // no fade on the way to the full queue: they slide up and are cut off at the status bar's edge (cut, not masked: a
                // mask had the whole screen of controls drawn aside and blended back every time the bar moved)
                .padding(.top, -top).frame(height: H - top, alignment: .bottom).clipped().frame(maxHeight: .infinity, alignment: .bottom)
                .allowsHitTesting(qp < 1.5 || zoneDrag)
        }
        // lyrics on or off, by the button or because the next song has none: the cover glides between its places, the rest fades
        .animation(Self.swap, value: showLyrics)
        .animation(Self.swap, value: cross == nil) // (a join cut short: on to where they belong)
        .onChange(of: armed || grab != nil) { _, on in withAnimation(.spring(response: on ? 0.25 : 0.42, dampingFraction: on ? 0.7 : 0.8)) { lift = on ? 1 : 0 } }
        .sensoryFeedback(trigger: armed || grab != nil) { _, on in on ? .impact(weight: .light) : nil }
        // (a drag the system cut short never says it ended: the cover goes back)
        .onChange(of: touching || armed) { _, on in if !on { DispatchQueue.main.async { if !touching, !armed, grab != nil { settle(large: grabbed?.wasLarge ?? !showsLyrics) } } } }
        // (the same for a swipe of the queue: it settles on the nearest level)
        .onChange(of: touching) { _, on in if !on { DispatchQueue.main.async { if !touching, zoneDrag { gestureStart = nil; mode = 0; setQ(qp.rounded()) } } } }
        .task(id: showLyrics) {
            if showLyrics { lyricsUp = true; return }
            try? await Task.sleep(nanoseconds: 600_000_000)
            if !Task.isCancelled { lyricsUp = false }
        }
        .task(id: turn) {
            try? await Task.sleep(nanoseconds: 700_000_000)
            if !Task.isCancelled { old = nil }
        }
        .environment(\.ink, ink)
        .frame(width: UIScreen.main.bounds.width, height: H)
        .clipped()
        // one geometry for the whole sheet: a view that appears while it slides (a cover that finishes loading, "Loading lyrics",
        // the header) moves with it, instead of being put at its end place and uncovered by the moving edge
        .geometryGroup()
        .offset(y: sheetY)
        // it slides, solid, and is never faded: see-through, the whole screen (its lava, masks and lyrics) had to be drawn aside and
        // blended for every frame, and the slide ran at 10 to 20 frames a second
        .ignoresSafeArea()
        .onAppear {
            FrameMonitor.event("player", "sheet mounted")
            if sheetY > 0 { Away.shared.queue = (0, false) } // (opened, not put back)
            // the cover's colours for the text and the edge fades, known already: the first frame has them
            if let u = pm.current.flatMap({ Pic.square($0, 160) }), let l = CoverInk.cached(u) { look = l }
            withAnimation(.timingCurve(0.22, 0.61, 0.36, 1, duration: 0.45)) { sheetY = 0 }
            withAnimation(.easeOut(duration: 0.38)) { shown = true }
            Task {
                try? await Task.sleep(nanoseconds: 180_000_000); early = true
                try? await Task.sleep(nanoseconds: 300_000_000); FrameMonitor.event("player", "heavy parts mount now"); withAnimation { late = true }
            }
        }
        // the screen stays on only while lyrics are being sung along to (lines up, playing, not under the full queue);
        // otherwise it locks after the usual time, as any other app
        .onChange(of: keepAwake, initial: true) { _, a in UIApplication.shared.isIdleTimerDisabled = a }
        .onDisappear { UIApplication.shared.isIdleTimerDisabled = false; pm.covered = false }
        // fully up and not being dragged: what is behind it stops moving (it carries on the moment the sheet moves)
        .task(id: sheetY == 0 && shown && !leaving) {
            guard sheetY == 0, shown, !leaving else { pm.covered = false; return }
            try? await Task.sleep(nanoseconds: 700_000_000)
            if !Task.isCancelled { pm.covered = true }
        }
        #if DEBUG
        .onReceive(NotificationCenter.default.publisher(for: .tourQueue)) { n in
            let k = n.object as? Int ?? 1
            if k >= 100 { pullQ(CGFloat(k - 100) / 100) } else { setQ(k == 3 ? 1 : CGFloat(k), elastic: k == 3) }
        } // the CI tour's "queue" screen: the small queue
        #endif
        // the song changed: its lines are put up in this same update (a task would run a frame later)
        .onChange(of: it?.id) { _, _ in
            guard let c = pm.current else { return }
            let on = !coverOnly && !settings.lyricsHidden
            let before = on && (loading || !lines.isEmpty)
            var after = on
            if let m = LyricsMemo.map[c.id] ?? LyricsStore.savedLines(c), !m.isEmpty || !pm.isNewToServer(c.id) {
                LyricsMemo.map[c.id] = m
                lines = m; loading = false; after = on && !m.isEmpty
            } else if LyricsKnown.none(c) { lines = []; loading = false; after = false
            } else { lines = []; loading = true }
            lyricsFor = c.id
            // a cover held while its song ends is let go of
            if grab != nil { mode = 4; withAnimation(Self.swap) { grab = nil; drift = .zero } }
            if before != after, cross == nil { turn += 1; old = cur }
            cur = c
        }
        .onChange(of: pm.blend, initial: true) { _, _ in pairUp() }
        .onChange(of: pm.mixing && pm.covered && !Away.shared.on) { _, on in if on { FrameMonitor.event("join"); FrameMonitor.shared.start() } else { FrameMonitor.shared.stop() } }
        .task(id: crossing?.blend.key) {
            guard let c = crossing, !past else { return }
            // (a little ahead of the middle: the glide is half way there as the songs are)
            while !Task.isCancelled, pm.blend == c.blend, pm.blendShare(0.15) <= 0.5 { try? await Task.sleep(for: .milliseconds(40)) }
            if !Task.isCancelled, pm.blend == c.blend { withAnimation(Self.swap) { past = true } }
        }
        .task(id: "\(it?.id ?? "")|\(Net.shared.online)") { await loadSong(it) }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.willEnterForegroundNotification)) { _ in
            // (the lyrics move to their place by themselves, before the first frame: put up afresh, they were gone for a moment)
            Away.shared.back = Date()
        }
        // the server re-timed the lyrics on screen: the new lines go up in their place
        .onReceive(NotificationCenter.default.publisher(for: .lyricsChanged)) { n in
            guard let id = n.object as? String, let c = pm.current, c.id == id else { return }
            Task {
                let r = lines.isEmpty ? await LyricsStore.shared.loadFresh(c) : await LyricsStore.shared.load(c)
                guard pm.current?.id == id else { return }
                if r == nil && loading && !LyricsKnown.none(c) { return } // still waiting for a new song's lyrics: the wait below goes on
                // (from no lyrics to lyrics or back, the cover moves to its other place)
                withAnimation(lines.isEmpty == (r ?? []).isEmpty ? nil : Self.swap) { lines = r ?? []; loading = false }
                lyricsFor = id
            }
        }
        .task(id: cover) {
            var l: CoverLook?
            if let u = cover { l = await CoverInk.load(u) }
            if Task.isCancelled { return }
            // (no cover: Monarth's own dark red at the edges, as the backdrop behind them)
            withAnimation(.easeInOut(duration: pm.joining ? 1.5 : (pm.smoothChange ? 0.5 : 0.3))) { look = l ?? .monarth }
        }
        .task(id: pm.next?.id) { if let n = pm.next, let u = Pic.square(n, 160) { _ = await CoverInk.load(u); _ = await CoverColours.load(u) } }
        .onChange(of: pm.current == nil) { _, none in if none { requestClose() } }
    }

    private func loadSong(_ it: Item?) async {
        // lines loaded ahead (the next song's always are) go up at once; otherwise the last song's go and the new ones load
        // (a new song's remembered "none" isn't trusted: its lyrics may be on their way)
        if let it, let m = LyricsMemo.map[it.id], !m.isEmpty || !pm.isNewToServer(it.id) { lines = m; loading = false; lyricsFor = it.id; if m.isEmpty { pm.recheckNoLyrics(it) }; return }
        // a song the server says has no lyrics: straight to its cover (and asked whether it has got some since)
        if let it, LyricsKnown.none(it), LyricsStore.savedLines(it) == nil { lines = []; loading = false; lyricsOffline = false; lyricsFor = it.id; pm.recheckNoLyrics(it); return }
        lines = []; loading = true; lyricsFor = it?.id
        guard let it else { loading = false; return }
        // an answer for a song that is no longer the current one must not overwrite the new song's lyrics
        lyricsOffline = false
        if let c = await LyricsStore.shared.cached(it.id) {
            guard !Task.isCancelled, it.id == pm.current?.id else { return }
            lines = c; loading = false; return
        }
        // offline, lyrics that weren't saved can't be fetched (they are when the connection is back)
        if !Net.shared.online { loading = false; lyricsOffline = true; return }
        var r = await LyricsStore.shared.load(it)
        if r == nil, await LyricsStore.shared.didFail(it.id) { try? await Task.sleep(nanoseconds: 1_200_000_000); if Task.isCancelled { return }; r = await LyricsStore.shared.load(it) }
        // a song new to the server (online, or filed moments ago): its lyrics are looked up once it is saved, so "none" now
        // usually means "not yet". Asked again every 3 s for 90 s, "Loading lyrics" up meanwhile.
        if r == nil, pm.isNewToServer(it.id) {
            let until = Date().addingTimeInterval(90)
            while r == nil, Date() < until, !LyricsKnown.none(it) {
                // the live connection says when they are ready: then this is only a slow fallback
                try? await Task.sleep(nanoseconds: LiveSocket.shared.connected ? 10_000_000_000 : 3_000_000_000)
                if Task.isCancelled || it.id != pm.current?.id { return }
                r = await LyricsStore.shared.loadFresh(it)
            }
        }
        guard it.id == pm.current?.id else { return }
        withAnimation(.easeOut(duration: 0.25)) { lines = r ?? []; loading = false }
    }

    // MARK: sheet and queue

    private func requestClose() {
        if leaving { return }
        leaving = true
        pm.covered = false
        let H = UIScreen.main.bounds.height
        withAnimation(.timingCurve(0.4, 0, 0.6, 1, duration: 0.3)) { sheetY = H; shown = false }
        Task { try? await Task.sleep(nanoseconds: 310_000_000); pm.showFull = false }
    }

    /// the queue follows the finger to this level. (Pulled up from no queue, the page above stops at the small queue's height)
    private func pullQ(_ l: CGFloat) {
        calm = .interactiveSpring(response: 0.13, dampingFraction: 0.9)
        withAnimation(.interactiveSpring(response: 0.13, dampingFraction: 0.9)) { qp = l; low = min(1, max(0, l)); high = qBase == 0 && showsLyrics ? 0 : max(0, l - 1) }
    }

    /// the web's --qease: .27 s, cubic-bezier(.5, 0, .2, 1)
    private func setQ(_ level: CGFloat, elastic: Bool = false) {
        zoneDrag = false
        if level < 1.5 && level > 0.5 { qFromButton = false } // the small queue: from here the full one returns to it
        // a short spring: snappy, and it carries on smoothly from wherever the finger let go. A quick flick up into the
        // small queue overshoots a little and springs back into place, and so does the small queue reached from above (the full one
        // lowered, or let go on the way up to it).
        Away.shared.queue = (level, qFromButton)
        let spring = elastic || (level == 1 && qp > 1.03) ? Animation.spring(response: 0.42, dampingFraction: 0.6) : .spring(response: 0.3, dampingFraction: 0.92)
        // (the lyrics and what is above them: there without the bounce. No lyrics: the cover and the name bounce with the rest)
        calm = showsLyrics && level == 1 ? .spring(response: 0.3, dampingFraction: 1) : spring
        withAnimation(spring) { qp = level; low = min(1, level); high = max(0, level - 1) }
        qBase = level
    }

    /// Where a drag takes the small cover: twice its size, from the screen's left edge to the first letters of the name, down to the lyrics.
    private func reach(_ small: CGRect) -> CGRect { CGRect(x: 0, y: small.minY - 14, width: small.maxX + 28, height: small.height + 36) }

    /// The spot of the cover a drag has hold of (0...1 across and down), and that spot on the screen: the finger's own, or the nearest
    /// on the cover when it set off beside it.
    private func grip(_ d: DragGesture.Value, _ r: CGRect) -> (x: CGFloat, y: CGFloat, at: CGPoint) {
        let at = CGPoint(x: max(r.minX, min(r.maxX, d.startLocation.x)), y: max(r.minY, min(r.maxY, d.startLocation.y)))
        return ((at.x - r.minX) / r.width, (at.y - r.minY) / r.height, at)
    }

    /// A drag that began on the cover, and goes the way of its other place, takes the cover with it.
    private func takesCover(_ d: DragGesture.Value) -> Bool {
        guard qp < 1.2, sheetY == 0, !leaving else { return false }
        let x = d.translation.width, y = d.translation.height, spots = places
        if showsLyrics { return reach(spots.small).contains(d.startLocation) && y > -abs(x) }
        guard spots.large.contains(d.startLocation) else { return false }
        // anything that leans left; only a clear swipe up (within 14 degrees of straight, or leaning right) is the queue, straight
        // down closes the screen
        return armed || (x < 0 && (y < 0 ? -x > 0.25 * -y : -x > 1.5 * y))
    }

    /// a swipe up on the large cover that has not come far enough to tell which way it goes (its first few points are unsteady)
    private func unsure(_ d: DragGesture.Value) -> Bool {
        let t = d.translation
        return !showsLyrics && qp < 1.2 && t.height < 0 && hypot(t.width, t.height) < 16 && places.large.contains(d.startLocation)
    }

    /// The held cover, with the finger at this point: along the way to its other place, the same spot of the cover stays under it.
    private func hold(_ d: DragGesture.Value) {
        if grabbed == nil || grab == nil { let s = places, big = !showsLyrics; grabbed = big ? (s.large, s.small, true) : (s.small, s.large, false) }
        guard let h = grabbed else { return }
        var done = max(0, min(1, along(d, d.translation)))
        // no lyrics to go to: it sets off that way, but on a short rubber band, and springs back when let go of
        if h.wasLarge, !canLyrics { done = 0.14 * (1 - 1 / (1 + done * 0.5 / 0.14)) }
        let v = h.wasLarge ? 1 - done : done
        let side = h.from.width + (h.to.width - h.from.width) * done
        let g = grip(d, h.from)
        let c = CGPoint(x: g.at.x + d.translation.width + (0.5 - g.x) * side, y: g.at.y + d.translation.height + (0.5 - g.y) * side)
        // off the line between its two places it pulls back like a rubber band: the further the finger strays, the less the cover
        // goes with it, never more than 56 points (24 with no
        // lyrics to go to)
        let dx = c.x - (h.from.midX + (h.to.midX - h.from.midX) * done), dy = c.y - (h.from.midY + (h.to.midY - h.from.midY) * done)
        let far = hypot(dx, dy), most: CGFloat = h.wasLarge && !canLyrics ? 24 : 56, give = 0.55 / (1 + far * 0.55 / most)
        let off = CGSize(width: dx * give, height: dy * give)
        withAnimation(.interactiveSpring(response: 0.13, dampingFraction: 0.9)) { grab = v; drift = off }
    }

    /// how much of the way to the cover's other place a movement of the finger is (1: all of it)
    private func along(_ d: DragGesture.Value, _ t: CGSize) -> CGFloat {
        guard let h = grabbed else { return 0 }
        let g = grip(d, h.from)
        let x = h.to.minX + g.x * h.to.width - g.at.x, y = h.to.minY + g.y * h.to.height - g.at.y
        return (t.width * x + t.height * y) / max(1, x * x + y * y)
    }

    /// A third of the way is enough, and a flick counts for where it would have gone; moving back as it is let go, it goes back.
    private func letGo(_ d: DragGesture.Value) {
        guard let h = grabbed, grab != nil else { return }
        let now = along(d, d.translation), then = along(d, d.predictedEndTranslation)
        settle(large: then > 0.35 && then > now - 0.1 ? !h.wasLarge : h.wasLarge)
    }

    /// The cover let go of: it glides into the place it was taken to (the lyrics go off or on with it), or back.
    private func settle(large: Bool) {
        let change = large == showsLyrics && (large || canLyrics)
        withAnimation(.spring(response: 0.42, dampingFraction: 0.8)) {
            grab = nil; drift = .zero
            if change { coverOnly = large }
        }
        grabbed = nil
        if change { UserDefaults.standard.set(large, forKey: "player.coverOnly") }
    }

    /// A swipe DOWN drags the whole screen down (queue closed) or lowers the queue a level; a swipe UP raises the queue a level.
    /// Everything follows the finger; letting go settles on the nearest level (a flick goes on to the next one).
    private func zone(_ H: CGFloat, noQueue: Bool = false) -> AnyGesture<DragGesture.Value> {
        AnyGesture(DragGesture(minimumDistance: 8, coordinateSpace: .global)
            .updating($touching) { _, t, _ in t = true }
            .onChanged { v in
                // a new drag has a new start point. A cancelled drag never reaches onEnded, so this is what clears its mode.
                if v.startLocation != gestureStart { gestureStart = v.startLocation; mode = 0; edge = v.startLocation.y > H - 44; qBase = qp.rounded(); qPeak = qBase }
                if mode == 4 { moved.at = Date(); return } // the cover's song changed under the finger
                if !noQueue, mode == 0 {
                    if unsure(v) { return }
                    if takesCover(v) { mode = 3 }
                } else if !noQueue, mode == 2, v.translation.height < 0, abs(v.translation.height) < 110, -v.translation.width > 0.4 * -v.translation.height, takesCover(v) {
                    // it set off as a swipe up and turned towards the corner: the queue goes back down, the cover comes along
                    mode = 3; zoneDrag = false
                    withAnimation(.spring(response: 0.3, dampingFraction: 0.92)) { qp = qBase; low = min(1, qBase); high = max(0, qBase - 1) }
                }
                if mode == 3 { moved.at = Date(); hold(v); return }
                let dy = v.translation.height
                if abs(v.translation.width) > abs(dy) * 1.5 && mode == 0 { return }
                if mode == 0 {
                    // over the small queue, only a swipe down from the very top (above the large cover, beside the small one) closes
                    // the player; from the cover, the lyrics or lower, it puts the queue away
                    if dy > 0 && (qBase == 0 || (qBase == 1 && v.startLocation.y < Insets.top + 64)) { mode = 1 }
                    else if dy < 0 && edge { return }
                    else { mode = 2 }
                }
                moved.at = Date()
                if mode == 1 { if pm.covered { pm.covered = false }; if dy < 12 || pull.start != v.startLocation { pull.start = v.startLocation; pull.peak = 0 }; pull.peak = max(pull.peak, dy); sheetY = max(0, dy) }
                else {
                    if !zoneDrag { zoneDrag = true }
                    // on a tight spring, not set outright: a fast flick is over in three or four touches, and the queue jumped open
                    // in as many steps with nothing left to glide. A slow drag still stays under the finger.
                    pullQ(qg.level(qg.lifted(qBase) - dy))
                    qPeak = max(qPeak, qg.level(qg.lifted(qBase) - dy))
                }
            }
            .onEnded { v in
                let dy = v.translation.height
                let speed = v.predictedEndTranslation.height - dy // how much further it would have gone: down is positive
                let flick = abs(speed) > 90
                gestureStart = nil
                zoneDrag = false
                if mode == 3 { letGo(v) } else if mode == 1 {
                    // brought back up before letting go: it stays open, however far down it had been
                    if !turnedBack(dy, peak: pull.peak, speed: speed), dy > FAR || (flick && dy > 30) { requestClose() } else { withAnimation(SHEET) { sheetY = 0 } }
                } else if mode == 2 {
                    // a flick goes on the way the finger was moving as it let go (not by where the drag began: pulled up from the
                    // small queue and flicked back down, it still opened the full one)
                    let at = qg.level(qg.lifted(qBase) - dy)
                    let up = v.predictedEndTranslation.height < dy
                    var to = at.rounded()
                    if flick { to = up ? min(2, qBase + 1, at.rounded(.up)) : max(0, qBase - 1, at.rounded(.down)) }
                    // one long swipe, from no queue to the top of the screen: the full queue, not only the next level. (By how far the
                    // finger went, never by how quick it was: a quick swipe is for the small queue)
                    if qBase == 0 { to = at >= 1.5 || (at > 1.3 && v.location.y < H * 0.15) ? 2 : min(1, to) }
                    // let go while moving back to where it came from: it goes there, at any speed
                    if (at > qBase + 0.02 && speed > 30) || (at < qBase - 0.02 && speed < -30) { to = qBase }
                    // on the way to the full queue and brought back: the small queue, however far down the finger ends
                    if qBase == 1, qPeak > 1.08, !(flick && up) { to = max(1, to) }
                    setQ(to, elastic: to == 1 && ((flick && up) || (qBase == 1 && qPeak > 1.08)))
                }
                mode = 0
            })
    }

    // MARK: controls

    private func controls(_ it: Item?, noLyrics: Bool, bottom: CGFloat, H: CGFloat) -> some View {
        let ink = look.ink
        return ZStack(alignment: .bottom) {
            VStack(spacing: 10) {
                ZStack {
                    HStack(spacing: 0) {
                        fs("skipPrev", "Previous") { pm.previous() }
                        fs(pm.showsPause ? "pause" : "play", pm.showsPause ? "Pause" : "Play", main: true) { pm.toggle() }
                        fs("skipNext", "Next") { pm.nextSong() }
                    }
                    .opacity(Together.shared.locked ? 0.35 : 1)
                    .padding(.horizontal, 38) // the three below stand a little further apart
                    .frame(width: 304)
                    // shuffle at the screen's left edge, repeat (off / all / one) at its right
                    HStack(spacing: 0) {
                        modeButton(nil, loop: SHUFFLE_ROUND_D, on: pm.shuffleOn, label: "Shuffle") { pm.toggleShuffle() }
                        Spacer(minLength: 0)
                        modeButton(nil, loop: pm.repeatMode == "one" ? LOOP_ONE_D : LOOP_D, on: pm.repeatMode != "off",
                                   label: pm.repeatMode == "off" ? "Repeat off" : (pm.repeatMode == "all" ? "Repeat all" : "Repeat one")) { pm.cycleRepeat() }
                    }
                    .padding(.horizontal, 14).opacity(Together.shared.locked ? 0.35 : 1)
                }
                HStack(spacing: 0) {
                    // (not on a server that doesn't mix)
                    if Mixes.supported { cell { djButton } }
                    // the lyrics button (new in the Swift app): shows or hides the lyrics
                    cell { Button { press { if !noLyrics { withAnimation(Self.swap) { coverOnly.toggle() }; UserDefaults.standard.set(coverOnly, forKey: "player.coverOnly") } } } label: {
                        // two lines of words in a speech bubble (our own drawing, the same on the web): filled while they are shown
                        FillIcon(shape: BUBBLE_D, inside: WORDS_D, cut: WORDS_CUT, on: showsLyrics && !noLyrics, color: ink.color()).frame(width: 46, height: 46)
                    }.buttonStyle(.plain).opacity(noLyrics ? 0.3 : 1).accessibilityLabel("Lyrics") }
                    // opens the small queue (a swipe up from there opens the full one); closes the queue when it is open
                    fs("queueAdd", qp > 0.5 ? "Close queue" : "Open queue") { qFromButton = false; setQ(qp > 0.5 ? 0 : 1) }
                    // sends it somewhere: to other speakers
                    cell { ShareButton(ink: ink) }
                }
                .frame(width: Mixes.supported ? 328 : 288)
            }
            // full width, so the shuffle and loop buttons at the screen's edges take taps
            .frame(maxWidth: .infinity)
            // (their touch area ends where the small queue's list begins: it hung over the first 38 points of it, and a song showing
            // only that much couldn't be tapped)
            .padding(.bottom, 14).contentShape(Rectangle()).simultaneousGesture(zone(H)).padding(.bottom, 4 + bottom)
            // no contentShape here: the padding below the bar is part of this view, and a shape over it swallowed every tap on the buttons under it
            // no layout animation inside the bar: the sheet's opening animation slid the times in from the top-left corner
            PlayBar(duration: pm.duration, ink: ink, lyrics: showsLyrics).geometryGroup().padding(.horizontal, 16).padding(.bottom, 131 + bottom)
                .opacity(pm.awaiting ? 0 : 1).animation(.easeInOut(duration: 0.5), value: pm.awaiting).allowsHitTesting(!pm.awaiting)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
    }

    private func cell<C: View>(@ViewBuilder _ c: () -> C) -> some View { c().frame(width: 76).frame(maxWidth: .infinity) }

    /// a turntable: filled while songs are mixed into one another (the Crossfade setting)
    private var djButton: some View {
        let ink = look.ink, along = Together.shared.on && !Together.shared.mayMix, on = Together.shared.on ? Together.shared.mixing : settings.crossfade
        return Button {
            // (a mix that is heard plays on: it can be switched once it is over)
            // (listening together: the host's button counts, and a mix is played only if every device has it)
            if pm.inMix || along { UIImpactFeedbackGenerator(style: .rigid).impactOccurred(intensity: 0.6); return }
            press { if Together.shared.on { Together.shared.switchMixing() } else { settings.crossfade.toggle() } }
        } label: {
            DeckIcon(on: on, mixing: pm.mixing, spins: pm.isPlaying, color: ink.color(along ? 0.35 : 1)).frame(width: 46, height: 46)
        }.buttonStyle(PressStyle()).accessibilityLabel("Mixing").accessibilityValue(on ? "On" : "Off")
    }

    /// shuffle / repeat: full colour with a dot under it when on, faint when off
    private func modeButton(_ d: String?, loop: String? = nil, on: Bool, label: String, _ action: @escaping () -> Void) -> some View {
        let ink = look.ink
        return Button { press(action) } label: {
            VStack(spacing: 3) {
                Group {
                    // the loop is drawn as even 2 pt lines with round ends: the same weight as the shuffle beside it, both halves alike
                    if let loop { SVGPath(d: loop).stroke(ink.color(on ? 1 : 0.45), style: StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round)) }
                    else if let d { SVGPath(d: d).fill(ink.color(on ? 1 : 0.45)) }
                }
                .frame(width: 22, height: 22)
                // shuffle doesn't stay on: it pulses, a little bigger for a moment then back
                .scaleEffect(on && label == "Shuffle" ? 1.18 : 1)
                Circle().fill(ink.color()).frame(width: 4, height: 4).opacity(on ? 1 : 0)
            }
            .frame(width: 46, height: 46)
        }
        .buttonStyle(PressStyle()).accessibilityLabel(label)
    }

    private func fs(_ name: String, _ label: String, main: Bool = false, _ action: @escaping () -> Void) -> some View {
        let size: CGFloat = main ? 54 : 46
        let ink = look.ink
        return cell {
            Button { press(action) } label: {
                RoundIcon(name: name, color: main ? Color(red: look.bottom.0 / 255, green: look.bottom.1 / 255, blue: look.bottom.2 / 255) : ink.color())
                    .frame(width: main ? 24 : 22, height: main ? 24 : 22).frame(width: size, height: size)
                    .background(main ? ink.color() : .clear, in: Circle())
            }.buttonStyle(PressStyle()).accessibilityLabel(label).accessibilityIdentifier("fs-" + label)
        }
    }
}

/// The web's loading spinner: 26 px, shown only when the lyrics take longer than 0.3 s.
/// A line of text with a light sweeping across it, over and over: something is on its way.
struct ShimmerText: View {
    let text: String
    let font: Font
    let color: Color
    @State private var phase: CGFloat = 0
    var body: some View {
        Text(text).font(font).foregroundStyle(color.opacity(0.28))
            .overlay {
                GeometryReader { g in
                    let w = max(60, g.size.width * 0.45)
                    LinearGradient(colors: [color.opacity(0), color.opacity(0.95), color.opacity(0)], startPoint: .leading, endPoint: .trailing)
                        .frame(width: w)
                        .offset(x: -w + phase * (g.size.width + w))
                }
                .mask(Text(text).font(font))
            }
            .endless(.linear(duration: 1.5).repeatForever(autoreverses: false)) { phase = $0 ? 1 : 0 }
            .accessibilityLabel(text)
    }
}

struct Spinner: View {
    @State private var show = false
    @State private var rot = 0.0
    var body: some View {
        Group {
            if show {
                Circle().trim(from: 0, to: 0.75).stroke(Color.white.opacity(0.85), lineWidth: 3).frame(width: 26, height: 26).rotationEffect(.degrees(rot)).opacity(0.8)
                    .endless(.linear(duration: 0.9).repeatForever(autoreverses: false)) { rot = $0 ? 360 : 0 }
            }
        }.task { try? await Task.sleep(nanoseconds: 300_000_000); show = true }
    }
}

/// The drawings of the two buttons that fill in while they are on. (`cut`: what is left out of the filled one, drawn the other way round)
private let BUBBLE_D = "M7 3.5h10a4 4 0 0 1 4 4v6a4 4 0 0 1-4 4h-5.2L8.1 20.6c-.5.42-1.1.1-1.1-.5v-2.6a4 4 0 0 1-4-4v-6a4 4 0 0 1 4-4z"
private let WORDS_D = "M7.4 8.8h9.2M7.4 12.3h5", WORDS_CUT = "M7.4 7.7a1.1 1.1 0 0 0 0 2.2h9.2a1.1 1.1 0 0 0 0-2.2zM7.4 11.2a1.1 1.1 0 0 0 0 2.2h5a1.1 1.1 0 0 0 0-2.2z"
/// a turntable: its deck, then the record and the arm
private let DECK_D = "M6 3.5h12a3 3 0 0 1 3 3v11a3 3 0 0 1-3 3H6a3 3 0 0 1-3-3v-11a3 3 0 0 1 3-3z"
private let RECORD_D = "M6.4 12a3.6 3.6 0 1 0 7.2 0a3.6 3.6 0 1 0 -7.2 0z", ARM_D = "M17.3 7.2v5.6l-1 2.6"
private struct FillIcon: View {
    let shape: String, inside: String, cut: String, on: Bool, color: Color
    var body: some View {
        let line = StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round)
        ZStack {
            SVGPath(d: shape + inside).stroke(color, style: line).opacity(on ? 0 : 1)
            ZStack { SVGPath(d: shape + cut).fill(color); SVGPath(d: shape).stroke(color, style: line) }.compositingGroup().opacity(on ? 1 : 0)
        }.frame(width: 24, height: 24).animation(.easeInOut(duration: 0.15), value: on)
    }
}
/// The turntable. While two songs are being mixed its needle goes down on the record, and the record turns.
private struct DeckIcon: View {
    let on: Bool, mixing: Bool, spins: Bool, color: Color
    var body: some View {
        let line = StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round)
        // (24 points across: the drawing's own units)
        let record = Circle().frame(width: 9.2, height: 9.2).position(x: 10, y: 12), turn = Angle.degrees(mixing ? 25 : 0), pivot = UnitPoint(x: 17.3 / 24, y: 7.2 / 24)
        ZStack {
            SVGPath(d: DECK_D + RECORD_D + ARM_D).stroke(color, style: line).opacity(on ? 0 : 1)
            ZStack {
                SVGPath(d: DECK_D).fill(color); SVGPath(d: DECK_D).stroke(color, style: line)
                record.blendMode(.destinationOut)
                SVGPath(d: ARM_D).stroke(.black, style: line).rotationEffect(turn, anchor: pivot).blendMode(.destinationOut)
                TimelineView(.animation(minimumInterval: 1.0 / 30, paused: !mixing || !spins)) { t in
                    ZStack {
                        Circle().fill(color).frame(width: 3.4, height: 3.4)
                        // the light on its grooves: what shows that it turns
                        ForEach([0.0, 180], id: \.self) { Circle().trim(from: 0, to: 0.2).stroke(color, style: StrokeStyle(lineWidth: 1.1, lineCap: .round)).frame(width: 6.3, height: 6.3).rotationEffect(.degrees($0)) }.opacity(mixing ? 1 : 0)
                    }
                    .rotationEffect(.degrees(mixing ? (t.date.timeIntervalSinceReferenceDate * 200).truncatingRemainder(dividingBy: 360) : 0))
                    .position(x: 10, y: 12)
                }
                // where the needle lies over the record it is drawn, not left out
                SVGPath(d: ARM_D).stroke(color, style: StrokeStyle(lineWidth: 1.8, lineCap: .round, lineJoin: .round)).rotationEffect(turn, anchor: pivot).mask { record }
            }.compositingGroup().opacity(on ? 1 : 0)
        }
        .frame(width: 24, height: 24).animation(.easeInOut(duration: 0.15), value: on).animation(.spring(response: 0.5, dampingFraction: 0.8), value: mixing)
    }
}
/// an arrow up out of a box
let SHARE_D = "M12 14.6V3.4M8.2 7l3.8-3.8L15.8 7M8 10.4H6.8a2 2 0 0 0-2 2v6.2a2 2 0 0 0 2 2h10.4a2 2 0 0 0 2-2v-6.2a2 2 0 0 0-2-2H16"

/// Where the song can be sent. Pink while it plays on other speakers.
private struct ShareButton: View {
    let ink: Ink
    @State private var away = false
    /// (made once, when it is first shown: made with the button, there was a new one at every change of the screen)
    fileprivate final class Picker { lazy var view = AVRoutePickerView() }
    @State private var picker = Picker()
    private var waiting: Int { Invite.shared.waiting }
    private static var elsewhere: Bool { AVAudioSession.sharedInstance().currentRoute.outputs.contains { $0.portType == .airPlay } }
    var body: some View {
        Menu {
            Button { RoutePicker.open(picker.view) } label: { Label("AirPlay", systemImage: "airplayaudio") }
            if Together.shared.guest {
                Button(role: .destructive) { Together.shared.leave() } label: { Label("Leave \(Together.shared.room?.name ?? "Invitation")", sym: "rectangle.portrait.and.arrow.right") }
            } else if Invite.shared.can {
                if Together.shared.on { Button { Together.shared.leave() } label: { Label(Together.shared.leads ? "Stop Listening Together" : "Leave Invitation", sym: "rectangle.portrait.and.arrow.right") } }
                // (also while the person's other device has an invitation: this one may join it)
                else if !Invite.shared.hosting { Button { Together.shared.open = true } label: { Label("Join Invitation", sym: "person.2") } }
            }
            // (made on another of the person's devices: that one shows its code)
            if Invite.shared.can, !Together.shared.guest, Invite.shared.live == nil || Invite.shared.hosting { Button { Invite.shared.show() } label: { Label(Invite.shared.live == nil ? "Create Invitation" : waiting == 0 ? "Invitation" : "Invitation (\(waiting) waiting)", systemImage: "person.2") } }
        } label: {
            SVGPath(d: SHARE_D).stroke(away ? Color.pink : ink.color(), style: StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))
                .frame(width: 24, height: 24)
                .overlay(alignment: .topTrailing) { if waiting > 0 { Circle().fill(Color.pink).frame(width: 9, height: 9).offset(x: 3, y: -1) } } // somebody waits for an answer
                .frame(width: 46, height: 46).contentShape(Rectangle())
        }
        .background { RoutePicker(picker: picker).frame(width: 46, height: 46).opacity(0.02).allowsHitTesting(false).accessibilityHidden(true) }
        .accessibilityLabel("Share").accessibilityValue(waiting > 0 ? "\(waiting) waiting" : "")
        .onAppear { away = Self.elsewhere }
        .onReceive(NotificationCenter.default.publisher(for: AVAudioSession.routeChangeNotification).receive(on: DispatchQueue.main)) { _ in away = Self.elsewhere }
    }
}
/// Apple's own list of places to play on (Apple TVs, HomePods, speakers, headphones). It opens only from its own button, which is kept
/// unseen behind ours.
private struct RoutePicker: UIViewRepresentable {
    let picker: ShareButton.Picker
    func makeUIView(context: Context) -> AVRoutePickerView { let view = picker.view; view.backgroundColor = .clear; view.prioritizesVideoDevices = false; return view }
    func updateUIView(_ v: AVRoutePickerView, context: Context) {}
    static func open(_ v: AVRoutePickerView) {
        let b = v.subviews.compactMap { $0 as? UIButton }.first
        DebugLog.log("player", b == nil ? "Apple's list of speakers has no button" : "Apple's list of speakers opens")
        b?.sendActions(for: .touchUpInside)
    }
}

/// The web's fades over the top and the bottom of the screen: the cover's own edge colours, strong at the edge, clear toward the middle.
struct EdgeFades: View {
    let top: Rgb, bottom: Rgb
    var body: some View {
        let H = UIScreen.main.bounds.height
        func stops(_ c: Rgb, reversed: Bool) -> [Gradient.Stop] {
            let col = Color(red: c.0 / 255, green: c.1 / 255, blue: c.2 / 255)
            var s = zip(CoverInk.fadeAlpha, CoverInk.fadeAt).map { Gradient.Stop(color: col.opacity($0), location: $1) }
            if reversed { s = s.map { Gradient.Stop(color: $0.color, location: 1 - $0.location) }.reversed() }
            return s
        }
        return ZStack {
            LinearGradient(stops: stops(top, reversed: false), startPoint: .top, endPoint: .bottom).frame(height: H * 0.22).frame(maxHeight: .infinity, alignment: .top)
            LinearGradient(stops: stops(bottom, reversed: true), startPoint: .top, endPoint: .bottom).frame(height: H * 0.38).frame(maxHeight: .infinity, alignment: .bottom)
        }.allowsHitTesting(false)
    }
}

// What moves with the queue goes by one number, how far the controls have risen (`L`), worked out anew for every frame. Each with an
// animation of its own from where it was to where it ends, they went different ways on a quick pull past the small queue and back: the
// lyrics jumped ahead of the controls, faded and came back.

/// How far the page rides up. `L`: how far the controls have risen, spring and all. `high`: the page's own way on to the full queue.
/// `room`: how far the controls can go past the small queue before they reach what stands above.
private struct Ride {
    var L: CGFloat, high: CGFloat
    /// nil: one piece with the controls (then `high` springs as they do, also a little below 0)
    let g: QGeo, room: CGFloat?
    var up: CGFloat { room.map { max(0, g.range * min(1, high), L - g.lift - $0) } ?? g.range * min(1, high) }
    var data: AnimatablePair<CGFloat, CGFloat> { get { .init(L, high) } set { L = newValue.first; high = newValue.second } }
}
/// Past the small queue it rides up with the list. (`fades`: gone before the full queue is there, but not for a pull that springs back)
private struct RidesUp: ViewModifier, Animatable {
    var ride: Ride
    var fades = false
    /// moved only as it is drawn (see `Drawn`)
    var drawn = false
    nonisolated var animatableData: AnimatablePair<CGFloat, CGFloat> { get { ride.data } set { ride.data = newValue } }
    func body(content: Content) -> some View {
        let up = ride.up
        content.offset(y: drawn ? 0 : -up).modifier(Drawn { _ in CGAffineTransform(translationX: 0, y: drawn ? -up : 0) }.ignoredByLayout()).opacity(fades ? Double(max(0, min(1, (0.95 - up / ride.g.range) / 0.5))) : 1)
    }
}
/// The lyrics end over the risen controls, also while those spring past the small queue and the lyrics don't.
private struct OverKeys: ViewModifier, Animatable {
    var L: CGFloat
    let g: QGeo
    nonisolated var animatableData: CGFloat { get { L } set { L = newValue } }
    func body(content: Content) -> some View {
        content.mask(alignment: .top) {
            // (the box's own padding under the lines, 222 + the bottom inset, is part of the masked area)
            VStack(spacing: 0) {
                Rectangle()
                LinearGradient(colors: [.black, .clear], startPoint: .top, endPoint: .bottom).frame(height: 0.14 * max(0, min(g.lift, L)))
                Color.clear.frame(height: 222 + g.bottom + max(0, min(L, g.H - 222 - g.bottom)))
            }
        }
    }
}
/// The lyrics are a little smaller while the small queue covers the lower part: the whole sung line fits over the controls, and the start
/// of the next. (Drawn smaller, not laid out anew: the lines break where they did, and nothing has to be scrolled)
private struct Smaller: ViewModifier, Animatable {
    static let to: CGFloat = 0.82
    /// 0 closed, 1 the small queue
    var raised: CGFloat
    nonisolated var animatableData: CGFloat { get { raised } set { raised = newValue } }
    func body(content: Content) -> some View {
        content.scaleEffect(1 - (1 - Self.to) * min(1, max(0, raised)), anchor: UnitPoint(x: 18 / max(1, UIScreen.main.bounds.width - 46), y: 0))
    }
}

/// While a join plays a bar of a song round and round, its words fade away.
private struct LoopFade: ViewModifier {
    let song: String?
    func body(content: Content) -> some View {
        let f = PlayerModel.shared.loopFade, away = f != nil && f?.song == song
        content.opacity(away ? 0 : 1).animation(.easeInOut(duration: away ? f?.over ?? 0.4 : 0.4), value: away)
    }
}

/// In a join: what is the first song's (`part` 1) goes and what is the second's (2) comes. 0: always there, 3: never.
/// `text`: fades over the same time as the cover, the old one going a little ahead of the new one, so they can be read.
private struct MixPart: ViewModifier {
    let part: Int
    var text = false
    func body(content: Content) -> some View { content.opacity(part == 0 ? 1 : part == 3 ? 0 : MixSweep.part(MixSweep.shared.turn, new: part == 2, text: text)) }
}

/// In a join: how much of the lyrics shown are this song's; both songs' always make up one whole, so the screen is never without any.
private struct MixFade: ViewModifier {
    let side: Int, hidden: Bool
    func body(content: Content) -> some View {
        let w = side == 0 ? 0 : MixSweep.shared.k
        content.opacity(side == 0 ? 1 : side == 2 ? w : 1 - w).animation(.easeInOut(duration: 0.5), value: side == 0)
            .opacity(hidden ? 0 : 1).animation(.easeInOut(duration: 0.4), value: hidden)
    }
}

/// The colours at the top and bottom edge: they change as the backdrop does, with the song and in a join.
private struct MixEdges: View {
    let tint: EdgeTint, on: Bool
    var body: some View {
        Tinted(tint: tint) { EdgeFades(top: $0.top, bottom: $0.bottom) }
            .followsMix(on) { MixSweep.shared.k = $0; MixSweep.shared.turn = $1; MixSweep.shared.tone = $2 }
    }
}
/// under the risen controls
private struct TintedFoot: View {
    let tint: EdgeTint, at: CGFloat
    var body: some View {
        Tinted(tint: tint) { e in
            let c = Color(red: e.bottom.0 * 0.62 / 255, green: e.bottom.1 * 0.62 / 255, blue: e.bottom.2 * 0.62 / 255)
            LinearGradient(stops: [.init(color: c.opacity(0), location: 0), .init(color: c, location: at)], startPoint: .top, endPoint: .bottom)
        }
    }
}
/// One picture that is always there and changes its colours. (In a join there were two, the second song's fading in over the first's: put in
/// in the middle of the running animation, iOS left it undrawn, and the edges were gone until the join was over and then there at once.)
private struct Tinted<Content: View>: View {
    let tint: EdgeTint
    @ViewBuilder let content: (EdgeTint.Edges) -> Content
    var body: some View {
        let p = tint.pair, k = MixSweep.shared.tone
        TimelineView(.animation(minimumInterval: 1 / 30, paused: tint.from == nil || p != nil || Away.shared.on)) { c in
            let e = tint.at(max(c.date, Date()))
            Blended(k: p == nil ? 0 : k, a: p?.a ?? e, b: p?.b ?? e, content: content)
        }
    }
}
/// between two songs' colours, worked out anew for every frame of the background's own change
private struct Blended<Content: View>: View, Animatable {
    var k: Double
    let a: EdgeTint.Edges, b: EdgeTint.Edges
    let content: (EdgeTint.Edges) -> Content
    nonisolated var animatableData: Double { get { k } set { k = newValue } }
    var body: some View { content(a.to(b, min(1, max(0, k)))) }
}

private extension View {
    /// five times a second while a join is under way: how much of the screen is the second song's, glided to
    func followsMix(_ on: Bool, _ set: @escaping (Double, Double, Double) -> Void) -> some View {
        task(id: on) {
            guard on else { return }
            set(PlayerModel.shared.blendShare(), PlayerModel.shared.blendTurn(), PlayerModel.shared.blendTone())
            while !Task.isCancelled {
                withAnimation(.linear(duration: 0.2)) { set(PlayerModel.shared.blendShare(0.2), PlayerModel.shared.blendTurn(0.2), PlayerModel.shared.blendTone(0.2)) }
                try? await Task.sleep(nanoseconds: 200_000_000)
                await Front.wait()
            }
        }
    }
}

/// A light that runs from left to right through what is drawn, which is dimmed meanwhile.
private struct Shimmer: ViewModifier {
    let on: Bool
    @Environment(\.accessibilityReduceMotion) private var still

    func body(content: Content) -> some View {
        content.mask {
            ZStack {
                if on {
                    TimelineView(.animation(minimumInterval: 1 / 30, paused: Away.shared.on || still)) { c in
                        let p = still ? 0.5 : c.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 1.9) / 1.9 * 1.8 - 0.4
                        LinearGradient(colors: [.white.opacity(0.4), .white, .white.opacity(0.4)], startPoint: UnitPoint(x: p - 0.28, y: 0.5), endPoint: UnitPoint(x: p + 0.28, y: 0.5))
                    }
                }
                Color.white.opacity(on ? 0 : 1).animation(.easeInOut(duration: 0.6), value: on)
            }
            .padding(-12) // (the dot stands out at the bar's two ends)
        }
    }
}
private extension View { func shimmer(_ on: Bool) -> some View { modifier(Shimmer(on: on)) } }

/// The part of the bar where two songs run into one another: a little brighter, with a soft light running through it.
/// (The light is moved by the system, not drawn again and again by the app: it is there for most of a song.)
private struct MixGlow: View {
    let ink: Ink, width: CGFloat, playing: Bool, edges: LinearGradient
    @Environment(\.accessibilityReduceMotion) private var still
    @State private var run = false
    @State private var shown = false

    var body: some View {
        let beam = max(14, width * 0.6)
        ZStack(alignment: .leading) {
            Rectangle().fill(ink.color(0.22))
            if playing && !still {
                LinearGradient(colors: [ink.color(0), ink.color(0.8), ink.color(0)], startPoint: .leading, endPoint: .trailing)
                    .frame(width: beam).offset(x: run ? width + beam * 0.8 : -beam)
                    .endless(.linear(duration: 2.2).repeatForever(autoreverses: false)) { run = $0 }
            }
        }
        .frame(width: width, height: 6).clipped().mask(edges)
        .opacity(shown ? 1 : 0).onAppear { withAnimation(.easeOut(duration: 0.6)) { shown = true } }
        .allowsHitTesting(false)
    }
}

/// The bar's dot. It flashes softly while two songs run into one another: a little fainter and a little larger, and back.
private struct BarDot: View {
    let ink: Ink, flashing: Bool
    @Environment(\.accessibilityReduceMotion) private var still
    @State private var dim = false
    var body: some View {
        Circle().fill(ink.solid).frame(width: 14, height: 14).scaleEffect(dim ? 1.1 : 1).opacity(dim ? 0.75 : 1)
            .id(Away.shared.on).transition(.identity)
            .onChange(of: flashing && !still && !Away.shared.on, initial: true) { _, on in
                if on { withAnimation(.easeInOut(duration: 0.5).repeatForever(autoreverses: true)) { dim = true } }
                else if dim { withAnimation(.easeOut(duration: 0.25)) { dim = false } }
            }
    }
}

/// The sound's quality, who the lyrics came from and that the mix into the next song is ready, each in its own capsule; closed, they have
/// collapsed into one information sign.
private struct InfoTags: View {
    let ink: Ink, tone: SoundTone?, by: String, ready: Bool, open: Bool, room: CGFloat
    let tap: () -> Void
    /// (the last words stay while their capsule goes)
    @State private var words = ["", "", "Mix Ready"]
    @State private var icon = "wave"
    @State private var wide: [CGFloat] = [0, 0, 0]

    var body: some View {
        // around the words: the sides, the icon and the gap after it
        func full(_ i: Int, _ there: Bool) -> Double { there && wide[i] > 0 ? Double(wide[i]) + 49 : 0 }
        return Drops(ink: ink, icons: [icon, "music.quarternote.3", "mix"], words: words, wide: wide, room: room, p: open ? 1 : 0, a: full(0, tone != nil), b: full(1, !by.isEmpty), c: full(2, ready)) { wide[$0] = $1 }
            // (slow and springy: they move like jelly)
            .animation(.spring(duration: 0.9, bounce: 0.4), value: open).animation(.spring(duration: 0.8, bounce: 0.3), value: wide)
            .animation(.spring(duration: 0.8, bounce: 0.3), value: [tone != nil, !by.isEmpty, ready])
            .contentShape(Rectangle().inset(by: -8)).onTapGesture(perform: tap)
            .onChange(of: tone, initial: true) { _, t in if let t { words[0] = t.text; icon = t.lossless ? "wave" : "wave.low" } }
            .onChange(of: by, initial: true) { _, b in if !b.isEmpty { words[1] = b } }
            .accessibilityElement(children: .ignore).accessibilityAddTraits(.isButton)
            .accessibilityLabel([tone.map { "Sound quality \($0.text)" }, by.isEmpty ? nil : "Lyrics from \(by)", ready ? "Mix Ready" : nil].compactMap { $0 }.joined(separator: ", "))
    }

    /// `p`: 1 the capsules, 0 the information sign; between them they collapse straight into it, and it swallows what is in them.
    /// `a`, `b`, `c`: how wide the capsules are (0: not there).
    private struct Drops: View, @preconcurrency Animatable {
        let ink: Ink, icons: [String], words: [String], wide: [CGFloat], room: CGFloat
        var p: Double, a: Double, b: Double, c: Double
        let measured: (Int, CGFloat) -> Void
        var animatableData: AnimatablePair<Double, AnimatablePair<Double, AnimatablePair<Double, Double>>> {
            get { .init(p, .init(a, .init(b, c))) }
            set { p = newValue.first; a = newValue.second.first; b = newValue.second.second.first; c = newValue.second.second.second }
        }
        var body: some View {
            let g = TagDrops(p: p, a: a, b: b, c: c, room: room, loose: [a, b, c].enumerated().map { min(1, $1 / TagDrops.H) * max(0, 1 - $1 / (Double(wide[$0]) + 49)) }.max() ?? 0)
            ZStack {
                g.path(in: CGRect(x: 0, y: 0, width: g.width, height: TagDrops.H)).fill(ink.color(0.16))
                ZStack(alignment: .leading) { ForEach(0..<3, id: \.self) { tag($0, g.inside[$0], g) } }
                    .frame(width: g.width, height: TagDrops.H, alignment: .leading)
                    .mask { LinearGradient(stops: g.mask.map { .init(color: .black.opacity($0.1), location: $0.0) }, startPoint: .leading, endPoint: .trailing) }
                Sym("info.circle", 17).foregroundStyle(ink.color()).opacity(g.one).scaleEffect(x: (0.3 + 0.7 * g.one) * (1 + 0.6 * (g.across - 1)), y: (0.3 + 0.7 * g.one) * (1 + 0.6 * (g.high / TagDrops.H - 1)))
            }.frame(width: g.width, height: TagDrops.H).scaleEffect(g.fit).frame(width: g.width * g.fit, height: TagDrops.H)
        }
        private func tag(_ i: Int, _ c: TagDrops.Content, _ g: TagDrops) -> some View {
            // (a capsule that is still growing, or is too small for its new words, shows them only once they fit: nothing is cut off at its end)
            let grown = [a, b, self.c][i] / max(1, Double(wide[i]) + 49), w = max(0, c.to - c.from)
            return ZStack(alignment: .leading) {
                Sym(icons[i], 14).opacity(TagDrops.ease(0.25, 0.45, grown)).offset(x: 12)
                Text(words[i]).font(.q(13)).tracking(1.6).padding(.trailing, -1.6).heavy(0.9).lineLimit(1).fixedSize()
                    .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { measured(i, $0) }.opacity(TagDrops.ease(0.88, 1, grown)).offset(x: 37)
            }.foregroundStyle(ink.color()).offset(x: c.start - c.from)
                .frame(width: w, height: TagDrops.H, alignment: .leading).clipped()
                .mask { LinearGradient(stops: c.mask.map { .init(color: .black.opacity($0.1), location: $0.0) }, startPoint: .leading, endPoint: .trailing) }
                .opacity(c.seen).offset(x: g.width / 2 + c.from)
        }
    }
}

/// Where the capsules of `InfoTags` are, and their outline: side by side, or on the way into the sign in their middle, flowing into one
/// another like jelly. (The same sums as on Android: TagDrops.kt.) From the middle; `p`, `a`, `b` and `c` as above, `room` how wide they may be,
/// `loose` how far one of them is from having its size (0...1).
struct TagDrops {
    static let H = 29.0, gap = 6.0, soft = 12.0
    struct Drop { var mid: Double, width: Double, there: Double; var from: Double { mid - width / 2 }; var to: Double { mid + width / 2 } }
    /// what is in a capsule: where it starts, what part of it shows, and how strongly
    struct Content {
        var start: Double, from: Double, to: Double, seen: Double
        /// how softly it ends at the two sides, where it goes under its neighbours
        var softs: (Double, Double)
        var mask: [(Double, Double)] {
            let w = to - from
            guard w > 0 else { return [(0, 1), (1, 1)] }
            return [(0, softs.0 > 0 ? 0 : 1), (min(0.5, softs.0 / w), 1), (max(0.5, 1 - softs.1 / w), 1), (1, softs.1 > 0 ? 0 : 1)]
        }
    }
    let drops: [Drop], inside: [Content], width: Double, high: Double
    /// from how far away they flow together, and how wide the sign's drop is squashed (1: round)
    let flow: Double, across: Double
    /// how much is seen of the sign; where its middle is among the tags, and how far around it it swallows what is in them
    let one: Double, part: Double, hole: Double
    /// how much smaller all of it is, to fit
    let fit: Double

    static func ease(_ a: Double, _ b: Double, _ x: Double) -> Double { let t = max(0, min(1, (x - a) / (b - a))); return t * t * (3 - 2 * t) }

    init(p: Double, a: Double, b: Double, c: Double = 0, room: Double = .infinity, loose: Double = 0) {
        // (a spring's overshoot: below 0 they have run into one another and are pressed upwards, over 1 they are a little too long, and thinner)
        let H = Self.H, over = max(0, p - 1), q = max(0, min(1, p)) + 0.35 * over, press = min(0.25, 1.6 * max(0, -p))
        let apart = Self.ease(0, 0.3, q) * (1 - Self.ease(0.7, 1, q))
        let w = [max(0, a), max(0, b), max(0, c)], t = w.map { min(1, $0 / H) }
        let ab = t[0] * t[1], bc = t[1] * t[2], ac = t[0] * t[2] * (1 - t[1])
        let all = w[0] + w[1] + w[2] + Self.gap * (ab + bc + ac)
        let ends = [-all / 2 + w[0] / 2, -all / 2 + w[0] + Self.gap * (ab + ac / 2) + w[1] / 2, all / 2 - w[2] / 2]
        let d = (0..<3).map { i in Drop(mid: ends[i] * q, width: (H * (1 - press) + (max(w[i], H) - H) * q) * t[i], there: t[i]) }
        drops = d
        high = H * (1 + press - min(0.2, 1.2 * over) - 0.06 * apart); across = 1 - press
        flow = 28 * max(apart, min(1, loose))
        width = 2 * max(0, d.filter { $0.there > 0 }.map { max(-$0.from, $0.to) }.max() ?? 0)
        // where two of them part. Of two, the sign swallows there; of three, in the middle one
        let x = [(d[0].to + d[1].from) / 2, (d[1].to + d[2].from) / 2], x02 = (d[0].to + d[2].from) / 2
        part = x[0] * ab * (1 - t[2]) + x[1] * bc * (1 - t[0]) + x02 * ac
        // the outer ones go in with their outer ends, the side next to the sign first; one in the middle, or alone, fades where it is
        let still = Self.ease(0.75, 1, q), soft = 14 * (1 - Self.ease(0.8, 1, q))
        inside = (0..<3).map { i in
            let l = i == 0 ? 0 : i == 1 ? t[0] : 1 - (1 - t[0]) * (1 - t[1]), r = i == 2 ? 0 : i == 1 ? t[2] : 1 - (1 - t[1]) * (1 - t[2])
            let first = r * (1 - l), last = l * (1 - r), mid = 1 - first - last, e = d[i]
            return Content(start: e.from * first + (e.to - w[i]) * last + (e.mid - w[i] / 2) * mid,
                           from: i == 0 ? e.from : e.from + (x[i - 1] - e.from) * l, to: i == 2 ? e.to : e.to + (x[i] - e.to) * r, seen: t[i] * (first + last + mid * still), softs: (soft * l, soft * r))
        }
        hole = -Self.soft + (Self.soft + 18) * (1 - Self.ease(0.3, 1, q))
        one = (1 - Self.ease(0.2, 0.7, q)) * min(1, t[0] + t[1] + t[2])
        fit = 1 - (1 - min(1, room / max(1, all))) * min(1, q)
    }

    /// how strongly what is in them shows along the whole width (0...1): not at all at the sign, softly more away from it
    var mask: [(Double, Double)] {
        let c = width / 2, far = max(0, hole), ends = [0, c + part - far - Self.soft, c + part - far, c + part, c + part + far, c + part + far + Self.soft, width]
        guard width > 0 else { return [(0, 1), (1, 1)] }
        return ends.map { min(width, max(0, $0)) }.map { ($0 / width, max(0, min(1, (abs($0 - c - part) - hole) / Self.soft))) }
    }

    /// half the height of the outline at `x`; 0: nothing there. Every capsule draws the others' edges towards it (a smooth smallest distance),
    /// so that they reach for one another, and bulge where they have run together.
    func half(_ x: Double) -> Double {
        let r = high / 2
        func far(_ y: Double) -> Double {
            var s = Double.infinity
            for d in drops where d.there > 0 {
                // (a drop that is just coming is small and round)
                let r = r * d.there, c = min(d.width / 2, r), u = abs(x - d.mid) - (d.width / 2 - c), v = y - (r - c)
                let e = (max(u, 0) * max(u, 0) + max(v, 0) * max(v, 0)).squareRoot() + min(max(u, v), 0) - c
                let h = flow > 0 && s.isFinite ? max(0, flow - abs(s - e)) / flow : 0
                s = min(s, e) - h * h * h * flow / 6
            }
            return s
        }
        guard far(0) < 0 else { return 0 }
        var a = 0.0, b = r + flow
        for _ in 0..<14 { let m = (a + b) / 2; if far(m) < 0 { a = m } else { b = m } }
        return a
    }

    func path(in r: CGRect) -> Path {
        let there = drops.filter { $0.there > 0 }
        if flow < 0.1 {
            return Path { p in for d in there { p.addRoundedRect(in: CGRect(x: r.midX + d.from, y: r.midY - high / 2 * d.there, width: max(0, d.width), height: high * d.there), cornerSize: CGSize(width: min(high, d.width) / 2, height: min(high, d.width) / 2), style: .circular) } }
        }
        // those that hang together are one outline
        var groups: [[Drop]] = []
        for d in there { if let l = groups.last?.last, half((l.to + d.from) / 2) > 0 { groups[groups.count - 1].append(d) } else { groups.append([d]) } }
        return Path { p in
            for g in groups {
                func end(_ inside: Double, _ outside: Double) -> Double { var a = inside, b = outside; for _ in 0..<14 { let m = (a + b) / 2; if half(m) > 0 { a = m } else { b = m } }; return a }
                let l = end(g[0].mid, g[0].from - flow), e = end(g[g.count - 1].mid, g[g.count - 1].to + flow), n = 150
                // (closer together at the round ends)
                let pts = (0...n).map { k in let x = (l + e) / 2 - (e - l) / 2 * cos(.pi * Double(k) / Double(n)); return (x, k == 0 || k == n ? 0 : half(x)) }
                p.move(to: CGPoint(x: r.midX + l, y: r.midY))
                for (x, y) in pts.dropFirst() { p.addLine(to: CGPoint(x: r.midX + x, y: r.midY - y)) }
                for (x, y) in pts.reversed().dropFirst() { p.addLine(to: CGPoint(x: r.midX + x, y: r.midY + y)) }
                p.closeSubpath()
            }
        }
    }
}

/// The web's bar: the time so far, the bar, the length of the song. It fills a frame at a time; dragging scrubs and the song seeks on release.
struct PlayBar: View {
    let duration: Double
    let ink: Ink
    var compact = false
    /// the lyrics are on the screen: who they came from is said too
    var lyrics = false
    /// the sound's and the lyrics' tags say it in words (else: icons), and how often that was asked for with a tap
    @State private var told = true
    @State private var taps = 0
    @State private var barWide: CGFloat = 370
    @Environment(PlayerModel.self) private var pm
    // a drag that is cancelled (Control Center, a call) resets by itself
    @GestureState private var drag: Double?

    var body: some View {
        let _ = (pm.position, pm.seeks) // a seek while paused redraws the bar (the timelines below are paused then)
        if compact {
            HStack(spacing: 8) { now; bar; total }
        } else {
            // the full screen: the bar across the whole width, the times under its two ends
            VStack(spacing: -6) {
                bar
                    // while two songs run into one another: its name over the bar
                    .overlay(alignment: .top) {
                        // (together they are in the middle; one more fades in as the others move aside for it)
                        let shares = Together.shared.sharing, id = pm.current?.id, taking = id != nil && pm.taking == id
                        let more = (shares ? 1 : 0) + (pm.mixing ? 1 : 0) + (taking ? 1 : 0), asked = told && taps > 0
                        let tone = id.flatMap { pm.tones[$0] }, by = lyrics ? id.flatMap { LyricCredit.shared.by[$0] } ?? "" : ""
                        // (while it is heard, "Mixing" says so)
                        let ready = id != nil && pm.mixMark?.id == id && !pm.mixing
                        HStack(spacing: 6) {
                            // what the sound is, whose lyrics these are and that the next mix is ready: in words as the song starts, then they collapse
                            // into an information sign. A tap parts them again for a moment (the others make room)
                            if tone != nil || !by.isEmpty || ready {
                                InfoTags(ink: ink, tone: tone, by: by, ready: ready, open: told && (more == 0 || asked), room: barWide - CGFloat(more) * 44) { told = true; taps += 1 }
                                    .transition(.opacity.combined(with: .scale(scale: 0.85)))
                            }
                            Group {
                                if taking { label("arrow.down.to.line", "Downloading", lit: true, short: asked || more > 1).transition(.opacity.combined(with: .scale(scale: 0.85))) }
                                if shares { label("person.2", "Sharing", short: asked).transition(.opacity.combined(with: .scale(scale: 0.85))) }
                                if pm.mixing { label("mix", "Mixing", lit: true, short: asked).transition(.opacity.combined(with: .scale(scale: 0.85))) }
                            }.allowsHitTesting(false)
                        }.fixedSize()
                            .animation(.smooth(duration: 0.4), value: more).animation(.smooth(duration: 0.4), value: told).animation(.smooth(duration: 0.4), value: taps)
                            .animation(.smooth(duration: 0.4), value: tone).animation(.smooth(duration: 0.4), value: by)
                            .onChange(of: id, initial: true) { _, id in told = true; taps = 0; if let id { LyricCredit.shared.load(id) } }
                            .onChange(of: by) { _, by in if !by.isEmpty { told = true } } // (found while the song plays)
                            .onChange(of: ready) { _, r in if r { told = true } }
                            // five seconds of it playing, not of waiting for it
                            .task(id: [id ?? "", by, "\(taps)", "\(pm.isPlaying)", "\(ready)"]) {
                                guard pm.isPlaying || taps > 0 else { return }
                                try? await Task.sleep(for: .seconds(5)); if !Task.isCancelled { told = false; taps = 0 }
                            }
                            .offset(y: -25)
                    }
                HStack { now; Spacer(minLength: 0); total }.padding(.horizontal, 6)
            }.onGeometryChange(for: CGFloat.self) { $0.size.width } action: { barWide = $0 }
        }
    }

    private func label(_ icon: String, _ text: String, lit: Bool = false, short: Bool = false, says: String? = nil) -> some View {
        HStack(spacing: 6) {
            Sym(icon, 14)
            if !short { Text(text).font(.q(13)).tracking(1.6).padding(.trailing, -1.6).heavy(0.9).lineLimit(1).contentTransition(.opacity).transition(.opacity) }
        }.accessibilityElement(children: .ignore).accessibilityLabel(says.map { "\($0) \(text)" } ?? text).foregroundStyle(ink.color()).shimmer(lit).padding(.horizontal, 12).padding(.vertical, 5).background(ink.color(0.16), in: Capsule())
    }

    /// where on a bar this wide the songs run into one another: at least wide enough to be seen, and a mix that is ending ends where it does
    /// the light at the bar's end, and how bright it is: it fades out where it was when the mix is called off (the DJ button, a changed queue)
    @State private var lit: MixMark?
    @State private var glow = 0.0

    private func span(_ m: MixMark, _ w: CGFloat) -> (x: CGFloat, w: CGFloat) {
        let a = w * max(0, min(1, m.from / duration)), b = w * max(0, min(1, m.to / duration)), l = min(w, max(12, b - a))
        return (max(0, min(w - l, m.tail ? b - l : (a + b - l) / 2)), l)
    }

    /// a mark fades in and out along the bar instead of beginning with an edge (not where it meets the bar's own end)
    private func soft(_ s: (x: CGFloat, w: CGFloat), _ w: CGFloat) -> LinearGradient {
        let e = min(16, s.w * 0.4) / max(1, s.w)
        return LinearGradient(stops: [.init(color: .black.opacity(s.x > 1 ? 0 : 1), location: 0), .init(color: .black, location: e), .init(color: .black, location: 1 - e),
                                      .init(color: .black.opacity(s.x + s.w < w - 1 ? 0 : 1), location: 1)], startPoint: .leading, endPoint: .trailing)
    }

    private var now: some View {
        // (the label changes once a second)
        TimelineView(.animation(minimumInterval: 0.2, paused: Away.shared.on || !pm.isPlaying && drag == nil)) { _ in
            Text(timeText(drag.map { $0 * duration } ?? min(pm.now, duration > 0 ? duration : pm.now))).font(.system(size: 11)).monospacedDigit()
                .foregroundStyle(ink.color()).frame(minWidth: 34, alignment: .leading)
        }
    }

    private var total: some View {
        Text(timeText(duration)).font(.system(size: 11)).monospacedDigit().foregroundStyle(ink.color()).frame(minWidth: 34, alignment: .trailing)
    }

    private var bar: some View {
            GeometryReader { g in
                // ten times a second: on a three-minute song the bar moves two points a second, so a step is a fifth of a point
                TimelineView(.animation(minimumInterval: 0.1, paused: Away.shared.on || !pm.isPlaying && drag == nil)) { _ in
                    let _ = pm.position // read here too: a seek while paused moves the bar, not only the time under it
                    let marks = [pm.mixTail, lit].compactMap { $0 }.filter { $0.id == pm.current?.id && duration > 0 }
                    let f: CGFloat = CGFloat(drag ?? (duration > 0 ? max(0, min(1, pm.now / duration)) : 0))
                    ZStack(alignment: .leading) {
                        Capsule().fill(ink.color(0.3)).frame(height: 6)
                        Capsule().fill(ink.color()).frame(width: g.size.width * f, height: 6)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            // (what has been played is lighter where the songs run into one another, so the light shows on it too)
                            .mask(alignment: .leading) {
                                ZStack(alignment: .leading) {
                                    Color.white
                                    ForEach(marks, id: \.self) { m in
                                        let s = span(m, g.size.width)
                                        soft(s, g.size.width).opacity(0.45 * (m.tail ? 1 : glow)).frame(width: s.w).offset(x: s.x).blendMode(.destinationOut)
                                    }
                                }.compositingGroup()
                            }
                        ZStack(alignment: .leading) {
                            ForEach(marks, id: \.self) { m in
                                let s = span(m, g.size.width)
                                MixGlow(ink: ink, width: s.w, playing: pm.isPlaying, edges: soft(s, g.size.width)).opacity(m.tail ? 1 : glow).offset(x: s.x)
                            }
                        }.frame(width: g.size.width, height: 6, alignment: .leading).clipShape(Capsule())
                        BarDot(ink: ink, flashing: pm.mixing && pm.isPlaying && drag == nil).scaleEffect(drag != nil ? 1.25 : 1)
                            // (whole pixels: between two, its edges are drawn softer and it seems to pulse)
                            .offset(x: ((g.size.width * f - 7) * UIScreen.main.scale).rounded() / UIScreen.main.scale)
                    }.frame(height: compact ? 20 : 40)
                }
                .contentShape(Rectangle())
                .gesture(DragGesture(minimumDistance: 0)
                    .updating($drag) { v, st, _ in st = Double(max(0, min(1, v.location.x / max(1, g.size.width)))) }
                    .onEnded { v in
                        guard duration > 0 else { return } // no length yet: a seek would restart the song
                        let f = Double(max(0, min(1, v.location.x / max(1, g.size.width))))
                        pm.seek(to: f * duration)
                    })
            }.frame(height: compact ? 20 : 40).padding(.horizontal, 6)
            .onChange(of: pm.mixMark, initial: true) { _, m in
                if let m { lit = m; withAnimation(.easeOut(duration: 0.6)) { glow = 1 } }
                else { withAnimation(.easeOut(duration: 0.6)) { glow = 0 } completion: { if pm.mixMark == nil { lit = nil } } }
            }
    }
}

// MARK: - Queue

/// The web's phone queue: no title; the songs (the playing one at the top). In the full queue a chevron at the top lowers it
/// and a close button slides in at the bottom right. Swipe a song to the right to take it out (the red deepens as it goes);
/// hold one for its menu. Pulling the list down at its top lowers the queue; a long, fast swipe up in the small queue opens the full one.
struct QueuePanel: View {
    var level: CGFloat
    var set: (CGFloat) -> Void
    var zone: AnyGesture<DragGesture.Value>
    var top: CGFloat
    var bottom: CGFloat
    var locked = false
    /// how far the small queue's list runs past the bottom of the screen
    var below: CGFloat = 0
    @Environment(PlayerModel.self) private var pm
    @State private var touching = false
    @State private var wentDown = false // this touch moved the list down at some point
    @State private var from: CGFloat = 0 // where the list was when this touch began
    @State private var viewH: CGFloat = UIScreen.main.bounds.height // the list's visible height

    /// scrolls a row to 40 under the list's top (the room kept above the first row), not to the very top: a row's point at y = f * 66
    /// meets the list's point at f * its height, so f = 40 / (height - 66)
    private var rowTop: UnitPoint {
        let h = UIScreen.main.bounds.height - (top + 12)
        return UnitPoint(x: 0.5, y: 40 / max(1, h - 66))
    }

    var body: some View {
        let full = level > 1.5
        ZStack(alignment: .top) {
            ScrollViewReader { proxy in
                ScrollView(showsIndicators: false) {
                    LazyVStack(spacing: 0) {
                        ForEach(Array(pm.queue.enumerated()), id: \.offset) { i, s in
                            QueueRow(song: s, i: i, now: i == pm.index, played: i < pm.index)
                                .id(i)
                                .onAppear { if i >= pm.queue.count - 6 { pm.moreQueue() } }
                        }
                        // room at the end so the playing song can always reach the top, even near the end of the queue:
                        // the rows from it down plus this fill the list below the 40 kept above it
                        // In the small queue the list (always the full queue's height) runs past the bottom of the screen by
                        // `below`: that much more room, so the last songs can still be scrolled up into view.
                        let left = CGFloat(max(0, pm.queue.count - pm.index)) * 66
                        Color.clear.frame(height: max(90 + bottom + (full ? 0 : below), viewH - 40 - left))
                    }
                    .padding(.horizontal, 12).padding(.top, 40)
                }
                // the small queue hides the 40 kept above the playing song (the song before it showed there, behind the buttons);
                // the full queue fades its top 22 instead. In between, one turns into the other with the level.
                .mask {
                    let k = max(0, min(1, level - 1))
                    VStack(spacing: 0) {
                        Color.clear.frame(height: 40 * (1 - k))
                        LinearGradient(colors: [.clear, .black], startPoint: .top, endPoint: .bottom).frame(height: max(1, 22 * k))
                        Color.black
                    }
                }
                .onScrollGeometryChange(for: CGFloat.self) { $0.containerSize.height } action: { _, h in viewH = h }
                .scrollDisabled(locked)
                .onScrollPhaseChange { o, p, c in
                    let was = o == .interacting || o == .tracking, y = c.geometry.contentOffset.y + c.geometry.contentInsets.top
                    let lifted = was && touching
                    touching = p == .interacting || p == .tracking
                    if touching && !was { wentDown = false; from = y } // a new touch
                    // the finger let go: a long, hard swipe up (over about three songs, still fast) opens the full queue. Anything less only
                    // scrolls: judged from one frame to the next, a small quick scroll was enough to open it.
                    // (the speed comes in points per millisecond; taken as per second should that ever change)
                    let raw = abs(c.velocity?.dy ?? 0), speed = raw < 50 ? raw * 1000 : raw
                    if lifted, !touching, !wentDown, from >= 0, level > 0.5, level < 1.5, y - from > 190, speed > 2000 { set(2) }
                }
                .onScrollGeometryChange(for: CGFloat.self) { $0.contentOffset.y + $0.contentInsets.top } action: { old, y in
                    // only the person's own scrolling moves the queue: pulled down past the top, down a level
                    guard touching else { return }
                    if y < old - 2 { wentDown = true }
                    if y < -60 { touching = false; set(max(0, level.rounded() - 1)) }
                }
                // the web's: in the small queue the list is lifted by the 40 kept for the chevron, so it starts right under the buttons
                .offset(y: -40 * (1 - max(0, min(1, level - 1))))
                .onAppear { proxy.scrollTo(pm.index, anchor: rowTop) }
                // the playing song goes to the top at once, with no animation
                .onChange(of: pm.index) { _, n in var t = Transaction(); t.disablesAnimations = true; withTransaction(t) { proxy.scrollTo(n, anchor: rowTop) } }
            }
            // the 40 hidden above the small queue's list lie under the controls' bottom row: a swipe that starts there moves the
            // queue (as on the buttons), it never scrolls the list
            let k = max(0, min(1, level - 1))
            Color.clear.contentShape(Rectangle()).frame(height: 40 * (1 - k)).offset(y: -40 * (1 - k))
                .allowsHitTesting(!full).gesture(zone)
            // the chevron at the top of the full queue lowers it to the small one
            Button { set(1) } label: {
                Sym("chevron.compact.down", 26).foregroundStyle(.white.opacity(0.75))
                    .frame(maxWidth: .infinity).frame(height: 44, alignment: .top).padding(.top, 8).contentShape(Rectangle())
            }
            .buttonStyle(.plain).opacity(full ? 1 : 0).allowsHitTesting(full).gesture(zone)
            .accessibilityLabel("Lower the queue")
        }

    }

}

/// One song in the queue. A swipe to the right takes it out: the row follows the finger over a red that deepens as it goes,
/// and letting go past a third of the width removes it (the playing song too: the next one plays).
private struct QueueRow: View {
    let song: Item
    let i: Int
    let now: Bool
    let played: Bool
    @Environment(PlayerModel.self) private var pm
    @State private var dx: CGFloat = 0
    @State private var gone = false

    var body: some View {
        GeometryReader { g in
            let w = max(1, g.size.width)
            // the red under the row is one colour throughout: it fades in from nothing, full by a quarter of the screen
            let f = min(1, dx / (UIScreen.main.bounds.width * 0.25))
            ZStack(alignment: .leading) {
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .fill(Color(red: 0.86, green: 0.16, blue: 0.18))
                    .overlay(alignment: .leading) {
                        Sym("trash.fill", 17).foregroundStyle(.white)
                            .padding(.leading, 20)
                    }
                    .opacity(Double(f))
                row
                    .offset(x: dx)
            }
            // a UIKit pan that only starts on a swipe to the right: an up/down drag is left to the list, which scrolls
            // (a SwiftUI drag on every row took the vertical drags too, and the queue could not be scrolled)
            .gesture(RowSwipe(changed: { dx = max(0, $0) }, ended: { x, v in
                if x > w * 0.35 || (x > 20 && v > 900) {
                    withAnimation(.easeOut(duration: 0.22)) { dx = w; gone = true }
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.22) {
                        // the queue may have moved in those 0.22 s (a song ended, more songs came): the swiped song is found by its id
                        let k = pm.queue.indices.contains(i) && pm.queue[i].id == song.id ? i : pm.queue.firstIndex { $0.id == song.id }
                        if let k { pm.remove(at: k) }
                        dx = 0; gone = false
                    }
                } else {
                    withAnimation(.easeOut(duration: 0.2)) { dx = 0 }
                }
            }))
        }
        .frame(height: 66)
        .opacity(gone ? 0 : 1)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
        .accessibilityIdentifier("queue-row-\(i)")
    }

    private var row: some View {
        HStack(spacing: 14) {
            Pic_(Pic.thumb(song, 132), radius: 7).frame(width: 44, height: 44).savedEdge(song.id, radius: 7)
            VStack(alignment: .leading, spacing: 0) {
                Text(song.title).font(.q(16)).foregroundStyle(now ? Color.pink : Color(hex: 0xd4d4d4)).lineLimit(1)
                Text(song.artistLine + (song.runTimeTicks == nil ? "" : " • \(mmss(song.runTimeTicks))")).font(.q(12.5)).foregroundStyle(Color.dimText).lineLimit(1)
            }
            Spacer(minLength: 0)
        }
        .opacity(!Net.playable(song) ? 0.3 : (played ? 0.5 : 1)) // offline and not saved: skipped
        .padding(.vertical, 11).padding(.horizontal, 10).frame(height: 66)
        .background(now ? Color.white.opacity(0.07) : Color.black.opacity(0.001), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .contentShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .onTapGesture { pm.jump(to: i) }
        .heldMenu(8) {
            Button { pm.jump(to: i) } label: { Label("Play from here", sym: "play") }
            Button(role: .destructive) { pm.remove(at: i) } label: { Label("Remove from queue", sym: "minus.circle") }
            Divider()
            SongMenuItems(it: song)
        }
    }
}



/// The web's queue geometry (--qlift, --qtop, --qrange): how far the controls have risen at a level, and where the list sits.
struct QGeo {
    let H: CGFloat, top: CGFloat, bottom: CGFloat
    var lift: CGFloat { H * 0.27 }
    var qtop: CGFloat { top + 12 }
    var range: CGFloat { max(1, H - qtop - lift - 4 - bottom) }
    /// how far the controls have risen at level p (0...2)
    func lifted(_ p: CGFloat) -> CGFloat { p <= 1 ? lift * max(0, p) : lift + range * min(1, p - 1) }
    /// the level for a rise of l points
    func level(_ l: CGFloat) -> CGFloat { l <= lift ? max(0, l / lift) : min(2, 1 + (l - lift) / range) }
    /// the list's offset from its full-queue place
    func listY(_ p: CGFloat) -> CGFloat { p <= 1 ? range + lift * (1 - max(0, p)) : range * (2 - min(2, p)) }
}


/// A pan that begins only when the finger moves mostly to the right, so the scroll view keeps every vertical drag.
struct RowSwipe: UIGestureRecognizerRepresentable {
    var changed: (CGFloat) -> Void
    var ended: (_ dx: CGFloat, _ velocity: CGFloat) -> Void

    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        func gestureRecognizerShouldBegin(_ g: UIGestureRecognizer) -> Bool {
            guard let p = g as? UIPanGestureRecognizer else { return false }
            let v = p.velocity(in: p.view)
            return v.x > 0 && abs(v.x) > abs(v.y) * 1.3
        }
    }

    func makeCoordinator(converter: CoordinateSpaceConverter) -> Coordinator { Coordinator() }

    func makeUIGestureRecognizer(context: Context) -> UIPanGestureRecognizer {
        let g = UIPanGestureRecognizer()
        g.delegate = context.coordinator
        return g
    }

    func handleUIGestureRecognizerAction(_ g: UIPanGestureRecognizer, context: Context) {
        let dx = g.translation(in: g.view).x
        switch g.state {
        case .began, .changed: changed(dx)
        case .ended: ended(dx, g.velocity(in: g.view).x)
        case .cancelled, .failed: ended(0, 0)
        default: break
        }
    }
}

/// the loop: two rounded halves, each the other turned half a turn, with matching arrowheads
private let LOOP_D = "M4 12V9.5A3.5 3.5 0 0 1 7.5 6H19M16 3l3 3-3 3M20 12v2.5a3.5 3.5 0 0 1-3.5 3.5H5M8 21l-3-3 3-3"
/// repeat one: the loop with a small 1 inside
private let LOOP_ONE_D = LOOP_D + "M11 10.6l1.4-1V14.4"
/// shuffle in the loop's style: two lines that cross in soft curves, each ending in the same arrowhead
private let SHUFFLE_ROUND_D = "M4 7h2.5c2 0 3.2 1 4.3 2.7l2.4 4.6c1.1 1.7 2.3 2.7 4.3 2.7H19M16 14l3 3-3 3M4 17h2.5c1.5 0 2.5-.6 3.4-1.6M14.1 8.6c.9-1 1.9-1.6 3.4-1.6H19M16 4l3 3-3 3"

/// The player's play / pause / previous / next drawn with rounded corners (a filled shape traced with a round-joined line),
/// to sit with the loop and shuffle.
struct RoundIcon: View {
    let name: String
    let color: Color
    private var shape: (fill: String, line: String) {
        switch name {
        case "play": return ("M8.5 5.8v12.4l9.8-6.2z", "")
        case "pause": return ("M7.5 5.5h2.6v13H7.5zM13.9 5.5h2.6v13h-2.6z", "")
        case "skipPrev": return ("M17.5 6.8v10.4L9.6 12z", "M6.5 6.5v11")
        case "skipNext": return ("M6.5 6.8v10.4l7.9-5.2z", "M17.5 6.5v11")
        default: return ("", "")
        }
    }
    var body: some View {
        let s = shape
        if s.fill.isEmpty { Icon(name: name, size: 23, color: color) } // the other controls keep their own drawing
        else { ZStack {
            SVGPath(d: s.fill).fill(color)
            SVGPath(d: s.fill).stroke(color, style: StrokeStyle(lineWidth: 2.2, lineJoin: .round))
            if !s.line.isEmpty { SVGPath(d: s.line).stroke(color, style: StrokeStyle(lineWidth: 2.4, lineCap: .round)) }
        } }
    }
}
