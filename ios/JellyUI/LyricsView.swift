import SwiftUI

// Fullscreen lyrics, built for 120 Hz without dropped frames:
//  - Every row is ONE Text laid out once. Rows never relayout when they become current, so nothing jumps.
//  - The word wipe, the soft edge and the letter jump are drawn by a TextRenderer straight from the laid-out glyphs:
//    per frame there is no layout, no view diffing, only drawing of the single sung row.
//  - Only the sung row sits in a TimelineView. The other rows are Equatable and static.
//  - Which row is sung is not polled per frame: LyricsClock sleeps until the next row's start (or a seek / pause).

/// The playing time of ONE song. Once another song is on, it stays where it was: lyrics fading out after a skip keep still
/// instead of jumping back to their first line with the new song's 0:00.
@MainActor
final class SongTime {
    let song: String?
    let player: PlayerModel
    private var last = 0.0
    init(_ song: String?, _ player: PlayerModel) { self.song = song; self.player = player; last = player.now }
    private var shown: Bool { song == nil || player.current?.id == song }
    /// (in a join both songs go on, whichever is the one on the screen)
    private var on: Bool { shown || (player.blend.map { $0.a.id == song || $0.b.id == song } ?? false) }
    var now: Double { if let t = player.blendPlace(song, 0) { last = t } else if shown { last = player.now }; return min(last, still) }
    private var lastAhead: Double?
    /// the place the words are shown for: a moment ahead of what is heard
    var ahead: Double { if let t = player.blendPlace(song, Lyr.ahead) { lastAhead = t } else if shown { lastAhead = player.ahead(Lyr.ahead) }; return min(lastAhead ?? last + Lyr.ahead, still) }
    private var lastHush: Double?
    /// in a join: the place from which its singer is silent; it stays so for the lines as they go
    var hush: Double? { if let h = player.hush(song) { lastHush = h } else if shown { lastHush = nil }; return lastHush }
    /// (the last word is filled, no other begins)
    private var still: Double { hush.map { $0 + 0.1 } ?? .infinity }
    /// two songs run into one another: the time can jump back without anyone skipping
    var mixing: Bool { on && player.joining }
    var loop: (from: Double, to: Double, on: Bool)? { shown ? player.loop(Lyr.ahead) : nil }
    var isPlaying: Bool { on && player.isPlaying }
    var lead: Double? { player.lead(song) }
    /// (lines left behind keep their brightness: they are not dimmed as paused ones are)
    var dimmed: Bool { on && !player.lit }
}

// MARK: - Clock: the current and scroll-target row, changed only at row boundaries

@MainActor
@Observable
final class LyricsClock {
    private(set) var idx = -1
    private(set) var sidx = -1
    /// a line before the sung one whose last words are still filling (the web's .fill): it stays lit, full size, until they are sung
    private(set) var fill = -1
    /// the last change of the sung row was a jump (back, or past more than one row: a seek), not the song moving on
    private(set) var jumped = false
    /// the line that last finished filling by itself: it shrinks and blurs as always, even just after a seek (when the others are set at once)
    private(set) var filled = -1
    @ObservationIgnored private var task: Task<Void, Never>?
    @ObservationIgnored private var ends: [Double] = []
    /// when each line is sung
    @ObservationIgnored private var sung: [Double] = []
    /// the line that was tapped, and the time the song was sent to (a second before it): it is the sung line from the tap on, so the
    /// line above doesn't light up and the column doesn't move up for that second
    @ObservationIgnored private var pin: (i: Int, from: Double, at: Date)?
    /// a song coming in cut up: the line it will really be sung from, where the lines wait until it is
    @ObservationIgnored private var wait: Int?
    func hold(_ i: Int, from: Double) { pin = (i, from, Date()); filled = -1 }

    func run(starts: [Double], sstarts: [Double], ends: [Double], sung: [Double], player: SongTime) {
        task?.cancel()
        self.ends = ends; self.sung = sung; wait = nil
        step(starts, sstarts, player) // the current row now, before the first frame, so an opening screen can scroll to it
        task = Task { @MainActor [weak self] in
            while !Task.isCancelled {
                guard let self else { return }
                let wait = self.step(starts, sstarts, player)
                try? await Task.sleep(for: .seconds(wait))
            }
        }
    }

    /// Updates the sung row and the scroll target; returns how long to sleep before the next boundary.
    @discardableResult
    private func step(_ starts: [Double], _ sstarts: [Double], _ player: SongTime) -> Double {
        let t = player.ahead
        var i = Lyr.indexAt(starts, t)
        // (over once the song has reached the line, or was moved somewhere else)
        if let p = pin, i >= p.i || (t < p.from - 0.3 && Date().timeIntervalSince(p.at) > 0.6) { pin = nil }
        if let p = pin { i = p.i }
        var s = max(i, pin == nil ? Lyr.indexAt(sstarts, t) : i)
        // a bar goes round in a join: its lines stay lit where they are (their words fill again with each repeat), and the line after
        // it, which is never sung, doesn't come. Sung over two lines, the column stays at the first of them from before the first repeat
        // on: both are in view
        if pin == nil, let l = player.loop, let h = Lyr.held(sung, ends, from: l.from, to: l.to) {
            s = min(s, h.first)
            if l.on || (i >= h.last && h.first < h.last) {
                s = h.first
                if idx != h.last { if jumped { jumped = false }; idx = h.last }
                if sidx != s { sidx = s }
                let f = h.first < h.last ? h.first : -1
                if fill != f { fill = f }
                return player.isPlaying ? 0.04 : 0.25
            }
            i = min(i, h.last)
        }
        // the lines before the one it will be sung from run by above it
        if pin == nil, let at = player.lead {
            let k = max(0, Lyr.indexAt(sung, at + 0.05))
            wait = ends.indices.contains(k) && ends[k].isFinite && ends[k] <= at + 0.1 && k + 1 < sung.count ? k + 1 : k
        }
        if pin != nil { wait = nil }
        if let w = wait { if s >= w { wait = nil } else { s = w } }
        // the singer has gone: no line after the last one he sang comes, also while this one is still being sung
        if pin == nil, let h = player.hush { let k = Lyr.indexAt(sung, h - 0.05); i = min(i, k); s = min(s, k) }
        let moved = i != idx
        if i != idx { let j = i < idx || i > idx + 1; if j != jumped { jumped = j }; idx = i }
        if s != sidx { sidx = s }
        // the line before still filling (its last word ends after now); also above a tapped line, whose song starts a second before it
        var f = -1
        var k = i - 1
        while k >= 0 && k >= i - 2 { if ends.indices.contains(k), ends[k] > t { f = k; break }; k -= 1 }
        if f != fill {
            let own = !moved && fill >= 0 && ends.indices.contains(fill) && ends[fill] <= t && ends[fill] > t - 0.5 // its words ran out (not a seek past them)
            let done = own ? fill : -1
            if done != filled { filled = done }
            fill = f
        }
        // sleep until the next boundary (either list, or the filling line's end), capped so a seek or pause is noticed within 0.25 s
        let nextA = i + 1 < starts.count ? starts[i + 1] : .infinity
        let nextS = s + 1 < sstarts.count ? sstarts[s + 1] : .infinity
        let nextF = f >= 0 ? ends[f] : .infinity
        return player.isPlaying ? min(player.mixing ? 0.04 : 0.25, max(0.008, min(nextA, nextS, nextF) - t)) : 0.25
    }

    func stop() { task?.cancel(); task = nil }
    deinit { task?.cancel() }
}

// MARK: - Text pieces

/// Marks which word a run of glyphs belongs to (index into the row's words; back vocals offset by 10_000).
private struct WordTag: TextAttribute { let i: Int }

private func rowText(_ words: [LyricWord], base: Int, size: CGFloat) -> Text {
    var out = Text("")
    for (k, w) in words.enumerated() {
        out = out + Text(w.w).customAttribute(WordTag(i: base + k))
    }
    return out.font(.lyric(size))
}

private struct RowWords: View, Equatable {
    let words: [LyricWord]
    let base: Int
    let size: CGFloat
    let ink: Color
    static func == (a: RowWords, b: RowWords) -> Bool {
        a.base == b.base && a.size == b.size && a.ink == b.ink && a.words.count == b.words.count && zip(a.words, b.words).allSatisfy { $0.w == $1.w }
    }
    var body: some View {
        rowText(words, base: base, size: size).foregroundStyle(ink).lineSpacing(6).fixedSize(horizontal: false, vertical: true)
    }
}

/// The web's letter jump: a word of n letters sung for at least max(360, 240 + 40 n) ms has its letters rise one after another.
private func jumpNeed(_ n: Int) -> Double { max(0.36, 0.24 + 0.04 * Double(n)) }
private func wordEnd(_ w: LyricWord) -> Double { (w.e ?? 0) > w.t ? w.e! : w.t + 0.25 }
private func isJumpy(_ w: LyricWord) -> Bool {
    let n = w.w.filter { !$0.isWhitespace }.count
    return w.e != nil && n >= 3 && wordEnd(w) - w.t >= jumpNeed(n)
}
/// 0...1, eased both ways (the web's .5 - .5 cos)
@inline(__always) private func ease(_ u: Double) -> Double { 0.5 - 0.5 * cos(Double.pi * max(0, min(1, u))) }

// MARK: - Renderer

/// Where the middle of a word's soft edge is (in px from its left) at a time after the word's start: straight across a plain word;
/// through each syllable's place at its own start for a word sung in syllables, held through any gap between them (the web's pieceMap).
/// Before the word it comes in at the word's first speed, after it it leaves at the last.
private struct Sweep {
    let T: [Double], P: [Double]
    let W: Double, dur: Double
    let v0: Double, v1: Double

    init(_ w: LyricWord, run: Text.Layout.Run, rect r: CGRect, dur: Double) {
        let W = max(1, Double(r.width))
        var T: [Double] = [0], P: [Double] = [0]
        if let pt = w.pt, pt.count > 1 {
            let chars = max(1, w.w.count), n = run.count
            func x(_ c: Int) -> Double {
                let k = n == chars ? c : Int((Double(c) / Double(chars) * Double(n)).rounded())
                if k <= 0 { return 0 }
                if k >= n { return W }
                return Double(run[run.startIndex + k].typographicBounds.rect.minX - r.minX)
            }
            func add(_ tm: Double, _ v: Double) { T.append(max(T.last!, min(dur, tm))); P.append(max(P.last!, v)) }
            for i in 1..<pt.count {
                let v = x(pt[i].c)
                add(pt[i - 1].e - w.t, v)
                if pt[i].t - w.t > T.last! { add(pt[i].t - w.t, v) }
            }
            add(dur, W)
        } else {
            T = [0, dur]; P = [0, W]
        }
        var a = W / dur, b = W / dur
        if let i = (1..<T.count).first(where: { P[$0] > P[$0 - 1] }) { a = (P[i] - P[i - 1]) / max(0.001, T[i] - T[i - 1]) }
        if let i = (1..<T.count).reversed().first(where: { P[$0] > P[$0 - 1] }) { b = (P[i] - P[i - 1]) / max(0.001, T[i] - T[i - 1]) }
        self.T = T; self.P = P; self.W = W; self.dur = dur; v0 = a; v1 = b
    }

    private static func map(_ A: [Double], _ B: [Double], _ x: Double) -> Double {
        for i in 1..<A.count where x <= A[i] {
            return A[i] > A[i - 1] ? B[i - 1] + (B[i] - B[i - 1]) * (x - A[i - 1]) / (A[i] - A[i - 1]) : B[i]
        }
        return B[B.count - 1]
    }

    /// the edge's middle at rel seconds after the word's start (-inf / +inf: not in or past the word yet)
    func mid(_ rel: Double, edge: Double) -> Double {
        let lead = min(0.35, (edge / 2) / max(1, v0)), trail = min(0.35, (edge / 2) / max(1, v1))
        if rel < -lead { return -.infinity }
        if rel > dur + trail { return .infinity }
        if rel < 0 { return v0 * rel }
        if rel > dur { return W + v1 * (rel - dur) }
        return Sweep.map(T, P, rel)
    }

    /// when the edge's middle reaches x (for the letter jump)
    func time(at x: Double) -> Double { max(0, min(dur, Sweep.map(P, T, x))) }
}

/// Draws a row as the web does: the unsung words at 30 %, a fill whose soft edge sweeps across each word while it is sung
/// (coming in up to 0.35 s before the word and leaving up to 0.35 s after it), the sung word lifted 0.05 em, and long words'
/// letters rising one after another as the edge passes them.
private struct WipeRenderer: TextRenderer {
    var t: Double
    let words: [LyricWord]
    let back: [LyricWord]
    let size: CGFloat
    var dim: Double = 0.3

    var displayPadding: EdgeInsets { EdgeInsets(top: size * 0.12, leading: 2, bottom: 2, trailing: 2) }

    private func word(_ i: Int) -> LyricWord? {
        if i >= 10_000 { let j = i - 10_000; return back.indices.contains(j) ? back[j] : nil }
        return words.indices.contains(i) ? words[i] : nil
    }

    func draw(layout: Text.Layout, in ctx: inout GraphicsContext) {
        if t == .infinity { for line in layout { for run in line { ctx.draw(run) } }; return } // not sung: plain, fully lit
        let edge = Double(size) * 0.9 // the soft edge's width
        var dimmed = ctx; dimmed.opacity = dim
        for line in layout {
            for run in line {
                guard let tag = run[WordTag.self], let w = word(tag.i) else { ctx.draw(run); continue }
                let r = run.typographicBounds.rect
                let dur = max(0.05, wordEnd(w) - w.t)
                // most words of the row are well past or well ahead: plainly lit or plainly dim, with nothing to work out
                if t - w.t < -0.5 { dimmed.draw(run); continue }
                if t - w.t > max(dur, 0.3) + 0.5 { ctx.draw(run); continue }
                // the middle of the soft edge, in px from the word's left: crosses the word while it is sung (through its syllables' times)
                let sweep = Sweep(w, run: run, rect: r, dur: dur)
                let rel = t - w.t
                let mid = sweep.mid(rel, edge: edge)
                if isJumpy(w) && rel > -0.45 && rel < dur + 0.45 {
                    let n = max(1, run.count)
                    let R = min(0.45, max(0.11, 0.06 * Double(n - 1), 1.2 * dur / Double(n)))
                    let up = min(0.075, 0.035 + 0.025 * log(max(1, dur / jumpNeed(n)))) * Double(size)
                    // each letter's lift, worked out once
                    var lifts: [CGFloat] = []
                    lifts.reserveCapacity(n)
                    for g in run {
                        let gr = g.typographicBounds.rect
                        let pk = sweep.time(at: Double(gr.midX - r.minX))
                        let F = max(0.08, min(R * 0.75, dur - pk)), t0 = max(-0.45, pk - R)
                        let y: Double = rel < t0 || rel > pk + F ? 0 : (rel <= pk ? ease((rel - t0) / max(0.001, pk - t0)) : ease(1 - (rel - pk) / F))
                        lifts.append(-CGFloat(up * y))
                    }
                    let x0 = Double(r.minX) + mid - edge / 2, x1 = x0 + edge
                    func letters(_ c: inout GraphicsContext) {
                        for (k, g) in run.enumerated() { var cc = c; if lifts[k] != 0 { cc.translateBy(x: 0, y: lifts[k]) }; cc.draw(g) }
                    }
                    // dim under (unless the whole word is lit), the lit copy over it through one mask for the word
                    if x1 > Double(r.minX) { } else { var dmc = ctx; dmc.opacity = dim; letters(&dmc); continue }
                    if x0 < Double(r.maxX) { var dmc = ctx; dmc.opacity = dim; letters(&dmc) }
                    var lit = ctx
                    if x0 < Double(r.maxX) {
                        lit.clipToLayer { m in
                            m.fill(Path(r.insetBy(dx: -2, dy: -size * 0.4)), with: .linearGradient(WipeRenderer.soft,
                                startPoint: CGPoint(x: x0, y: 0), endPoint: CGPoint(x: x1, y: 0)))
                        }
                    }
                    letters(&lit)
                } else {
                    // the sung word sits 0.05 em higher: up over 0.3 s from 0.15 s before it, down over 0.32 s after it
                    let upT = 0.3, pre = 0.15, down = 0.32, top = max(upT, dur)
                    let a = rel + pre
                    let y: Double = a <= 0 ? 0 : (a < upT ? ease(a / upT) : (a < top ? 1 : max(0, ease(1 - (a - top) / down))))
                    var c = ctx
                    if y > 0 { c.translateBy(x: 0, y: -CGFloat(0.05 * Double(size) * y)) }
                    fill(run, rect: r, wordX: r.minX, mid: mid, edge: edge, in: &c)
                }
            }
        }
    }

    /// One piece (a word or a letter of it): dim, with the lit copy on top through an eased soft-edged mask.
    private func fill<S: GlyphDrawable>(_ piece: S, rect: CGRect, wordX: CGFloat, mid: Double, edge: Double, in ctx: inout GraphicsContext) {
        let x0 = Double(wordX) + mid - edge / 2, x1 = x0 + edge
        if x1 <= Double(rect.minX) { var c = ctx; c.opacity = dim; piece.draw(in: &c); return }
        if x0 >= Double(rect.maxX) { piece.draw(in: &ctx); return }
        var d = ctx; d.opacity = dim; piece.draw(in: &d)
        var lit = ctx
        lit.clipToLayer { m in
            m.fill(Path(rect.insetBy(dx: -2, dy: -size * 0.3)), with: .linearGradient(WipeRenderer.soft,
                startPoint: CGPoint(x: x0, y: 0), endPoint: CGPoint(x: x1, y: 0)))
        }
        piece.draw(in: &lit)
    }

    /// lit -> unlit along a smoothstep curve (no visible band at either end of the edge)
    static let soft: Gradient = {
        Gradient(stops: (0...8).map { k in
            let u = Double(k) / 8
            return .init(color: .white.opacity(1 - u * u * (3 - 2 * u)), location: u)
        })
    }()
}

private protocol GlyphDrawable { func draw(in ctx: inout GraphicsContext) }
extension Text.Layout.Run: GlyphDrawable { fileprivate func draw(in ctx: inout GraphicsContext) { ctx.draw(self) } }
extension Text.Layout.RunSlice: GlyphDrawable { fileprivate func draw(in ctx: inout GraphicsContext) { ctx.draw(self) } }

// MARK: - A row

private struct LyricRow: View, Equatable {
    let ink: Ink
    let line: LyricLine
    let size: CGFloat
    let active: Bool
    let level: Double // brightness: 1 current, .3 next, .15 others
    let playing: Bool
    let player: SongTime
    var dimmed = false // paused: every row at 7 %, faded in and out
    var soft = false // out of focus (the web's blur of the lines not being sung)
    var tick = 0 // changes on a seek while paused, so the sung row redraws at the new place
    var snap = false // a seek to somewhere else: every row takes its new look quickly, together (no slow fades one after another)
    var onTap: (CGFloat) -> Void = { _ in }
    static let quick = Animation.easeOut(duration: 0.3)
    static let blurIn = Animation.easeInOut(duration: 0.7).delay(0.84)

    static func == (a: LyricRow, b: LyricRow) -> Bool {
        a.ink == b.ink && a.line.id == b.line.id && a.size == b.size && a.active == b.active && a.level == b.level && a.playing == b.playing && a.tick == b.tick && a.soft == b.soft && a.dimmed == b.dimmed
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if line.brk {
                if active {
                    TimelineView(.animation(minimumInterval: Power.shared.low ? 1.0 / 30.0 : nil, paused: Away.shared.on || !playing)) { _ in
                        Dots(ink: ink, line: line, t: player.ahead, size: size)
                    }
                    .modifier(FadeIn())
                } else {
                    Dots(ink: ink, line: line, t: 0, size: size)
                }
            } else if let words = line.words {
                timed(words)
            } else {
                Text(line.text).font(.lyric(size)).foregroundStyle(ink.color())
                    .lineSpacing(6).fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.trailing, 28) // with the column's 18: the web's (width - 16) / 1.08, so the sung line grows from its left edge and still fits
        .padding(.vertical, 25)
        // the line that becomes current takes its full colour at once (a fade made the words hard to follow); the others ease
        .opacity(line.brk ? (active ? (dimmed ? 0.07 : 1) : 0) : (dimmed ? 0.07 : level))
        // smooth, never sudden: the line coming in brightens quickly (so it can be followed), the others ease over 0.7 s
        .animation(snap ? Self.quick : (active ? nil : .easeInOut(duration: 0.7)), value: level)
        .animation(.easeInOut(duration: 0.4), value: dimmed)
        // out of focus: sharp at once when it comes into focus; going out, it first finishes shrinking (0.8 s), then blurs over 0.7 s
        .blur(radius: soft ? size * 0.1 : 0)
        .animation(snap ? Self.quick : (soft ? Self.blurIn : .easeOut(duration: 0.25)), value: soft)
        .scaleEffect(active && !line.brk ? 1.08 : 1, anchor: .leading)
        // growing: done in 0.5 s, so the line is at full size (it turns current 0.65 s ahead) before its first word is sung; shrinking keeps the slow 0.8 s
        .animation(active ? .timingCurve(0.25, 0.1, 0.25, 1, duration: 0.5) : (snap ? Self.quick : .timingCurve(0.45, 0.05, 0.15, 1, duration: 0.8)), value: active)
        .contentShape(Rectangle())
        .onTapGesture { p in onTap(p.y) }
    }

    @ViewBuilder private func timed(_ words: [LyricWord]) -> some View {
        let back = line.back ?? []
        // same Text whether sung or not: only the renderer's time changes, never the layout
        if active {
            Sung(words: words + back, playing: playing, player: player) { t in face(words, back, t: t) }
        } else {
            // a row that is not sung is drawn fully lit (its level dims it), with no per-frame work
            face(words, back, t: .infinity)
        }
    }

    private func face(_ words: [LyricWord], _ back: [LyricWord], t: Double) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            // the text itself is its own unchanging view, laid out once: only the renderer over it changes from frame to frame
            // (built here, the whole line was put together and laid out again sixty times a second)
            RowWords(words: words, base: 0, size: size, ink: ink.color()).equatable()
                .textRenderer(WipeRenderer(t: t, words: words, back: [], size: size, dim: ink.dim))
            if !back.isEmpty {
                RowWords(words: back, base: 10_000, size: size * 0.7, ink: ink.color(0.7)).equatable()
                    .textRenderer(WipeRenderer(t: t, words: [], back: back, size: size * 0.7, dim: ink.dim))
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// Redraws the sung row every frame, but only while one of its words is moving (coming in, being filled, settling). In the
/// pauses between words, and after the last one until the next line, nothing changes and nothing is drawn.
private struct Sung<Content: View>: View {
    let words: [LyricWord]
    let playing: Bool
    let player: SongTime
    @ViewBuilder let content: (Double) -> Content
    @State private var moving = true

    /// whether anything moves at `t`, and how long until that may change
    private func look(_ t: Double) -> (Bool, Double) {
        var next = Double.infinity, end = -Double.infinity
        for w in words {
            let a = w.t - 0.5, b = wordEnd(w) + 0.55
            if t < a { next = min(next, a) } else if t < b { end = max(end, b) }
        }
        return end > t ? (true, end - t) : (false, next - t)
    }

    var body: some View {
        TimelineView(.animation(minimumInterval: Power.shared.low ? 1.0 / 30.0 : nil, paused: Away.shared.on || !playing || !moving)) { _ in
            content(player.ahead)
        }
        .task(id: playing) {
            guard playing else { return }
            while !Task.isCancelled {
                let (m, wait) = look(player.ahead)
                if m != moving { moving = m }
                // looked at again within 0.15 s whatever happens: a seek can land anywhere
                try? await Task.sleep(for: .seconds(max(0.01, min(player.mixing ? 0.04 : 0.15, wait))))
            }
        }
    }
}

/// The lyrics column's soft top and bottom: eased curves (no visible band where a straight ramp would end). `top`: the soft top is on.
private struct LyricsFade: View {
    let top: Bool
    /// over the small queue the soft top is half as deep: there is less to see, and more of it is whole
    var raised: CGFloat = 0
    var body: some View {
        LinearGradient(gradient: Self.gradient, startPoint: .top, endPoint: .bottom)
            .overlay(alignment: .top) {
                GeometryReader { g in
                    Color.black.frame(height: g.size.height * 0.21)
                        .mask(alignment: .top) { LinearGradient(gradient: Self.short, startPoint: .top, endPoint: .bottom) }
                        .opacity(Double(min(1, max(0, raised))))
                }
            }
            .overlay(alignment: .top) {
                // off: the top fifth is filled in
                GeometryReader { g in Color.black.frame(height: g.size.height * 0.21).opacity(top ? 0 : 1) }
            }
    }

    private static let short = Gradient(stops: (0...10).map { k in let x = Double(k) / 10; return .init(color: .black.opacity(x * x * (3 - 2 * x)), location: 0.45 * x) })
    private static let gradient: Gradient = {
        func ss(_ u: Double) -> Double { let x = max(0, min(1, u)); return x * x * (3 - 2 * x) }
        var stops: [Gradient.Stop] = []
        for k in 0...10 { let u = Double(k) / 10; stops.append(.init(color: .black.opacity(ss(u)), location: 0.2 * u)) }
        for k in 0...10 { let u = Double(k) / 10; stops.append(.init(color: .black.opacity(ss(1 - u)), location: 0.68 + 0.32 * u)) }
        return Gradient(stops: stops)
    }()
}

/// Comes up softly each time it appears, but is simply there when the app has just come back (the lyrics are then put up afresh).
private struct FadeIn: ViewModifier {
    @State private var up = Date().timeIntervalSince(Away.shared.back) < 1.5
    func body(content: Content) -> some View {
        content.opacity(up ? 1 : 0).onAppear { withAnimation(.easeInOut(duration: 0.6)) { up = true } }
    }
}

/// Three dots for a long silence (the web's): each in turn lights over its third of the break and swells as it does.
private struct Dots: View {
    let ink: Ink
    let line: LyricLine
    let t: Double
    let size: CGFloat

    var body: some View {
        let from = line.t ?? 0
        let to = line.until ?? (line.e ?? from + 1)
        let p = max(0, min(1, (t - from) / max(0.5, to - from)))
        HStack(spacing: size * 0.6) {
            ForEach(0..<3, id: \.self) { i in
                let q = max(0, min(1, (p - Double(i) / 3) * 3))
                let bounce = q > 0 && q < 1 ? sin(Double.pi * q) : 0
                Circle()
                    .fill(ink.color())
                    .frame(width: size * 0.5, height: size * 0.5)
                    .opacity(0.28 + 0.72 * q)
                    .scaleEffect(CGFloat(1 + 0.6 * bounce))
            }
        }
        .padding(.leading, size * 0.2)
        .frame(height: size * 1.4)
    }
}

/// Watches the player's position while paused: a seek then redraws the sung row.
private struct SeekWatch: View {
    let player: PlayerModel
    let changed: () -> Void
    var body: some View { Color.clear.onChange(of: player.position) { _, _ in changed() } }
}

// MARK: - The column

/// How far the lines have slid by themselves in the last fifth of a second (nothing is redrawn for it).
@MainActor
/// where the column of lyrics is scrolled to, as last laid out
private final class Spot { var y: CGFloat?; var glide = Date.distantPast; /** the line they were last sent to */ var line = -1 }

/// How far down the column stands over the small queue so that what is being sung is in view.
enum LyricsFit {
    /// the empty space above and below the words in a row
    static let pad: CGFloat = 25
    /// `s`: the line the column rests at; `sung`: the one being sung; `fill`: one before it whose last words are still sung (or -1);
    /// `top`, `bottom`: the part of the column that is clear to see
    static func shift(s: Int, sung: Int, fill: Int, height: (Int) -> CGFloat, inset: CGFloat, h: CGFloat, rest: CGFloat, lift: CGFloat, top: CGFloat, bottom: CGFloat, now: CGFloat? = nil, same: Bool = false) -> CGFloat {
        var before: CGFloat = inset
        for k in 0..<s { before += height(k) }
        // (the first lines can't be scrolled as far)
        let scroll = max(0, before + rest * height(s) - rest * h)
        let at = before - scroll - min(lift, scroll) // where the resting line's row begins
        func y(_ i: Int) -> CGFloat { i >= s ? at + (s..<i).reduce(0) { $0 + height($1) } : at - (i..<s).reduce(0) { $0 + height($1) } }
        func from(_ i: Int) -> CGFloat { y(i) + pad }
        func to(_ i: Int) -> CGFloat { y(i) + height(i) - pad }
        let a = fill >= 0 ? min(fill, sung) : sung, b = max(s, sung)
        var d: CGFloat = 0
        // all of it; if that is too much, from the first line still sung on; and in any case the one being sung, from its beginning
        if to(b) > bottom { d = bottom - to(b) }
        if from(a) + d < top { d = top - from(a) }
        if to(sung) + d > bottom { d = bottom - to(sung) }
        if from(sung) + d < top { d = top - from(sung) }
        // One movement for each line, with the scroll to it: while the column rests at a line it stays where it stands, as long as the line
        // being sung is in view (it settled a little each time an earlier line ended); and a new line needs a good reason to stand elsewhere.
        if let now, same || abs(d - now) < 40, from(same ? sung : a) + now >= top - 1, to(same ? sung : b) + now <= bottom + 1 { return now }
        return d
    }
}

/// how tall each row is, once it has been laid out
private final class Tall {
    private var of: [LyricLine.ID: CGFloat] = [:]
    /// the heights measured before a song's lines are shown, for the width of this screen
    private static var known: [LyricLine.ID: CGFloat] = [:], width: CGFloat = 0
    static func has(_ id: LyricLine.ID) -> Bool { width == UIScreen.main.bounds.width && known[id] != nil }
    static func keep(_ id: LyricLine.ID, _ h: CGFloat) {
        let w = UIScreen.main.bounds.width
        if w != width || known.count > 3000 { known = [:]; width = w }
        known[id] = h
    }
    subscript(_ id: LyricLine.ID) -> CGFloat? {
        get { of[id] ?? (Self.has(id) ? Self.known[id] : nil) }
        set {
            #if DEBUG
            if of[id] == nil, let k = self[id], let h = newValue, abs(k - h) > 0.01 { DebugLog.log("tall", "measured \(k), is \(h)") }
            #endif
            of[id] = newValue
        }
    }
}

/// Finds out how tall the next song's lines are while this one plays, a row at a time and unseen. When that song comes up only the lines
/// near the sung one are laid out: all of them at once held the screen up in the middle of a join.
struct LyricMeasure: View {
    let song: Item, player: PlayerModel
    @State private var line: LyricLine?
    var body: some View {
        ZStack { if let line {
            LyricRow(ink: .white, line: line, size: 30, active: false, level: 0, playing: false, player: SongTime(song.id, player))
                .frame(width: UIScreen.main.bounds.width - 82) // (the column leaves 46 on the right, and has 18 on both sides)
                .fixedSize(horizontal: false, vertical: true)
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { Tall.keep(line.id, $0) }
                .id(line.id)
        } }
        .frame(width: 0, height: 0).hidden().allowsHitTesting(false).accessibilityHidden(true)
        .task(id: song.id) {
            // (not in the first moments of a song, when much else happens)
            try? await Task.sleep(for: .seconds(4))
            // (never an outside song's: asking for its lyrics puts it in the library)
            guard !Task.isCancelled, !player.isOnline(song), let l = await LyricsStore.shared.load(song), l.contains(where: { $0.t != nil }) else { return }
            for x in l where !Tall.has(x.id) {
                while player.joining || Away.shared.on { try? await Task.sleep(for: .milliseconds(500)); if Task.isCancelled { return } }
                line = x
                try? await Task.sleep(for: .milliseconds(50))
                if Task.isCancelled { return }
            }
            line = nil
        }
    }
}

private final class Slide {
    private var past: [(at: Double, y: CGFloat)] = []
    func at(_ y: CGFloat, own: Bool) {
        if own { past = []; return } // moved by the person's own finger
        let now = CACurrentMediaTime()
        past.removeAll { now - $0.at > 0.5 }
        past.append((now, y))
    }
    func moved() -> CGFloat {
        let now = CACurrentMediaTime()
        guard let last = past.last, now - last.at < 0.2 else { return 0 } // at rest since
        let then = past.last { now - $0.at >= 0.2 } ?? past[0]
        let d = last.y - then.y
        return d > 0 && d < 120 ? d : 0 // (a jump after a seek is not a slide)
    }
}

/// How much higher the lines stand over the small queue (`raised`: 0 closed, 1 there), worked out anew for every frame of its movement.
/// `nudge`: moved down by that much there, so that all that is being sung is in view.
private struct Raise: ViewModifier, Animatable {
    var raised: CGFloat
    let below: CGFloat
    var nudge: CGFloat
    nonisolated var animatableData: AnimatablePair<CGFloat, CGFloat> { get { .init(raised, nudge) } set { raised = newValue.first; nudge = newValue.second } }
    func body(content: Content) -> some View {
        content.visualEffect { [raised, below, nudge] c, g in
            let r = min(1, max(0, raised))
            return c.offset(y: r * nudge - min(LyricsView.lift * r * max(0, g.size.height - 90), below))
        }
    }
}
/// Moved only as it is drawn: the layout hears nothing of it. The spring past the small queue carries the lyrics up under the status bar for
/// a moment: moved for the layout too, iOS made room for the bar at their top, a scroll to a line in that moment ended that much off, and
/// the lines jumped up, down and back. (Taps go by the layout, so only for a movement that is over in a moment)
struct Drawn: GeometryEffect {
    let to: @Sendable (CGSize) -> CGAffineTransform
    nonisolated func effectValue(size: CGSize) -> ProjectionTransform { ProjectionTransform(to(size)) }
}

struct LyricsView: View {
    let lines: [LyricLine]
    let player: PlayerModel
    @State private var time: SongTime
    /// covered (the full queue) or fading out: the words stop being drawn
    var unseen = false
    var topInset: CGFloat = 40
    var bottomInset: CGFloat = 200
    /// where the sung line rests, down the column
    private static let rest: CGFloat = 0.4
    /// How much higher it stands while the small queue covers the lower part. The column is moved as a whole, with the queue, and not
    /// scrolled: a scroll for the queue and one to the next line got in each other's way, and the lines jumped a second later.
    var raised: CGFloat = 0
    nonisolated static let lift: CGFloat = 0.2
    /// how much of the column is clear of the controls over the small queue
    var shown: CGFloat = 0
    @State private var nudge: CGFloat = 0
    @State private var landing: Int? // the line they were put at as the app came back
    @State private var tallness: CGFloat = 0 // the column's own height

    @Environment(\.ink) private var ink
    @State private var clock = LyricsClock()
    @State private var slide = Slide()
    @State private var hold = Date.distantPast
    @State private var seekTick = 0
    @State private var placed = false
    @State private var openedAt = Date.distantPast // just opened: put at the sung line, never slid to it
    @State private var spot = Spot()
    @State private var tall = Tall()
    @State private var below: CGFloat = 0 // how far it is scrolled, up to 200
    @State private var scrolled = false // moved off the top (for the soft top while the person scrolls)
    @State private var browsing = false // the person is scrolling the lyrics: every row is drawn
    @State private var seekedAt = Date.distantPast // a seek (the bar let go, a line tapped, the lock screen) just landed

    // written out (not the memberwise one): the private state above would make that initializer private
    init(lines: [LyricLine], player: PlayerModel, song: String? = nil, unseen: Bool = false, topInset: CGFloat = 40, bottomInset: CGFloat = 200, raised: CGFloat = 0, shown: CGFloat = 0) {
        self.raised = raised
        self.shown = shown
        self.lines = lines
        self.player = player
        _time = State(initialValue: SongTime(song, player))
        self.unseen = unseen
        self.topInset = topInset
        self.bottomInset = bottomInset
    }

    var body: some View {
        let idx = clock.idx
        let synced = lines.contains { $0.t != nil }
        let playing = time.isPlaying
        // a seek to somewhere else: rows ahead go dark and rows behind lit together, quickly. (Only then: the song reaching its next
        // line just after a seek, or a seek to the next line, changes as always)
        let snap = clock.jumped
        // the soft top: off while the first line is in focus, so close under the title it is whole; it comes in as that line blurs
        let first = lines.firstIndex { !$0.brk } ?? 0
        let past = synced && idx > first && clock.fill != first
        let byHand = (browsing || !synced) && scrolled
        let opens = synced && clock.sidx < 0 ? { let t = time.now; return lines.lastIndex { ($0.t ?? .infinity) <= t } ?? 0 }() : nil
        ScrollViewReader { proxy in
            ScrollView(showsIndicators: false) {
                VStack(alignment: .leading, spacing: 0) {
                    Color.clear.frame(height: max(0, topInset))
                    // every row laid out for real (not a lazy column: iOS guessed the heights of the rows it had not drawn, and changed its guess
                    // for a second after opening and at every new row, so the lines were thrown about, most of all in a join, where a second
                    // song's lines open beside the first's)
                    VStack(alignment: .leading, spacing: 0) {
                        ForEach(Array(lines.enumerated()), id: \.element.id) { i, l in
                            let isActive = synced && i == idx
                            // still filling after the next line began: lit and full size until done. (A bar that repeats in a join: all of
                            // its lines, also those between its first and its last)
                            let filling = synced && clock.fill >= 0 && i >= clock.fill && i < idx
                            let upcoming = synced && i > idx && i <= idx + 2
                            // in focus: the sung line, the next one, and up to two more starting within 2.5 s of it.
                            // before the first line (idx -1) the first line counts as the sung one, so its next line is already sharp
                            let focus = max(idx, 0)
                            let near = i > idx && (i <= focus + 1 || (i <= focus + 2 && (l.t ?? 1e9) - (lines[focus].t ?? 0) <= 2.5))
                            Group {
                            // away from the sung line: only its height, as measured when it was first laid out
                            if synced, far(i) || unseenYet(i, first: opens), let h = tall[l.id] { Color.clear.frame(height: h) } else {
                            LyricRow(
                                ink: ink, line: l, size: 30,
                                active: isActive || filling || !synced,
                                level: !synced ? 0.9 : (isActive || filling || (i < idx && l.words != nil) ? 1 : (upcoming ? ink.dim : ink.dim / 2)),
                                playing: playing && !unseen && (isActive || filling),
                                player: time,
                                dimmed: time.dimmed,
                                soft: synced && !l.brk && !isActive && !filling && !near,
                                tick: seekTick,
                                snap: snap && i != clock.filled,
                                onTap: { y in
                                    // the lines were sliding up as the finger came down: it is taken for the line that was there
                                    // when it was aimed, a fifth of a second before, not the one that slid under it
                                    let i = y < slide.moved() && i > 0 && !lines[i - 1].brk ? i - 1 : i
                                    if let lt = lines[i].t {
                                    let to = max(0, lt - 1)
                                    clock.hold(i, from: to)
                                    if clock.sidx == i { browsing = false; withAnimation(.timingCurve(0.45, 0.05, 0.15, 1, duration: 0.4)) { proxy.scrollTo(i, anchor: UnitPoint(x: 0.5, y: Self.rest)) } }
                                    player.seek(to: to); hold = .distantPast; Task { try? await Task.sleep(for: .milliseconds(60)); start() } } }
                            )
                            .equatable()
                            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { tall[l.id] = $0 }
                            }
                            }
                            // culling: rows well away from the sung line are not drawn (no text, no blur), only kept for the layout.
                            // By distance from the sung line, not by what is on screen: the sheet slides in from below the screen,
                            // and a row hidden for being "off screen" did not come back until the slide had finished.
                            .opacity(synced && far(i) ? 0 : 1)
                            .accessibilityElement(children: .combine)
                            .accessibilityAddTraits(.isButton)
                            .accessibilityIdentifier("lyric-\(i)")
                            .id(i)
                        }
                    }
                    Color.clear.frame(height: bottomInset)
                }
                // (below 0: into the first row's own empty 25 points)
                .padding(.top, min(0, topInset))
                // the same margin both sides: a line scrolled to is centred, and uneven margins put its centre off the column's,
                // which slid every line sideways a little at each line change
                .padding(.horizontal, 18)
            }
            .simultaneousGesture(DragGesture(minimumDistance: 8).onChanged { _ in hold = Date().addingTimeInterval(3); if !browsing { browsing = true } })
            .onChange(of: goal) { old, new in
                spot.glide = Date(); spot.line = new
                if synced { check(proxy, new) }
                if landing == new { landing = nil; return } // (it is there already)
                guard synced, Date() > hold else { return }
                if browsing { browsing = false }
                // a bar that repeats in a join, or the small queue opened (the line still sung is back in its place): a line or two back, by a short glide
                if new < old, new >= 0, old - new <= 4, time.mixing || clock.sidx >= old, Date().timeIntervalSince(seekedAt) > 1 {
                    withAnimation(.timingCurve(0.45, 0.05, 0.15, 1, duration: 0.4)) { proxy.scrollTo(new, anchor: UnitPoint(x: 0.5, y: Self.rest)) }
                    return
                }
                if new < old {
                    var t = Transaction(); t.disablesAnimations = true
                    withTransaction(t) { proxy.scrollTo(max(0, new), anchor: UnitPoint(x: 0.5, y: Self.rest)) }
                    // a slide to the next line that was still running could win over it, and left the tapped line above its place: put
                    // there once more by a short slide of its own (which takes the running one over), and checked when both are over
                    Task {
                        try? await Task.sleep(for: .milliseconds(50))
                        guard goal == new, Date() > hold else { return }
                        withAnimation(.easeOut(duration: 0.15)) { proxy.scrollTo(max(0, new), anchor: UnitPoint(x: 0.5, y: Self.rest)) }
                        try? await Task.sleep(for: .milliseconds(850))
                        guard goal == new, Date() > hold else { return }
                        proxy.scrollTo(max(0, new), anchor: UnitPoint(x: 0.5, y: Self.rest))
                    }
                    return
                }
                guard new >= 0 else { return }
                // just opened, or further on than the next lines (a seek, back from the background): straight there (no glide).
                // Opened: only while the lines are being put at their place; the song then moving on to its next line glides as always
                // (coming back to the app opens them afresh, and a line changing in that moment jumped)
                let opening = Date().timeIntervalSince(openedAt) < 0.8 && (!placed || old < 0 || new > old + 1)
                if opening || new > old + 3 {
                    var t = Transaction(); t.disablesAnimations = true
                    withTransaction(t) { proxy.scrollTo(new, anchor: UnitPoint(x: 0.5, y: Self.rest)) }
                    return
                }
                withAnimation(.timingCurve(0.45, 0.05, 0.15, 1, duration: 0.8)) {
                    proxy.scrollTo(new, anchor: UnitPoint(x: 0.5, y: Self.rest))
                }
            }
            .onScrollGeometryChange(for: CGFloat.self) { $0.contentOffset.y } action: { _, y in slide.at(y, own: browsing) }
            // (the first value isn't reported as a change: `spot` always knows where the lines are)
            .onScrollGeometryChange(for: Bool.self) { spot.y = $0.contentOffset.y; return $0.contentOffset.y > 24 } action: { _, on in scrolled = on }
            // for the first line it is moved no further than it is scrolled
            .onScrollGeometryChange(for: CGFloat.self) { min(200, max(0, $0.contentOffset.y)) } action: { _, y in below = y }
            // (moved down for a line still being sung, that line lies above the scroll view's own top; the mask below ends the column)
            .scrollClipDisabled()
            // (all of the scroll view: moved inside it, the next scroll to a line took the move back again)
            .modifier(Raise(raised: raised, below: below, nudge: nudge))
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { tallness = $0; fit(nil) }
            .onChange(of: [goal, clock.idx, clock.fill]) { old, new in
                guard synced, Date() > hold else { return }
                let far = !placed || new[0] < old[0] - 4 || new[0] > old[0] + 3 || Date().timeIntervalSince(seekedAt) < 0.3
                fit(far ? nil : .timingCurve(0.45, 0.05, 0.15, 1, duration: 0.8), same: old[0] == new[0], keep: !far)
            }
            .mask {
                LyricsFade(top: past || byHand, raised: raised)
                    // with the first line's own blur (LyricRow); by hand at once, so no line runs over the title
                    .animation(byHand ? .easeOut(duration: 0.25) : (snap && clock.filled != first ? LyricRow.quick : (past ? LyricRow.blurIn : .easeOut(duration: 0.25))), value: past || byHand)
            }
            .opacity(placed ? 1 : 0)
            .onAppear {
                openedAt = Date()
                start()
                // (with no animation: this happens inside the sheet's own opening animation, which slid the lines from the top to the
                // sung one as the screen came up)
                @MainActor func place() {
                    spot.line = goal
                    guard synced, goal >= 0 else { return }
                    var t = Transaction(); t.disablesAnimations = true
                    withTransaction(t) { proxy.scrollTo(goal, anchor: UnitPoint(x: 0.5, y: Self.rest)) }
                }
                // the lazy column has no layout yet on the first pass: place it, then place it again once it has, then show it
                place()
                DispatchQueue.main.async {
                    place()
                    // shown at once (a fade let a slow first open slide the sheet up with the lyrics still hidden)
                    fit(nil)
                    withAnimation(.easeOut(duration: 0.06)) { placed = true }
                }
                rescue(proxy)
            }
            // on the way back into the app: the line of the moment, at its place and in its look, all at once and before anything is drawn. The
            // lines were not followed meanwhile, and gliding or fading there from where they were left looked like a page being put together
            .onReceive(NotificationCenter.default.publisher(for: UIApplication.willEnterForegroundNotification)) { _ in
                var t = Transaction(); t.disablesAnimations = true
                withTransaction(t) {
                    let was = goal
                    start()
                    hold = .distantPast; if browsing { browsing = false }
                    guard synced, goal >= 0 else { return }
                    landing = goal == was ? nil : goal
                    spot.glide = Date(); spot.line = goal
                    proxy.scrollTo(goal, anchor: UnitPoint(x: 0.5, y: Self.rest))
                    fit(nil)
                }
            }
            // back in the app: were the lines not ready when they were put at their place, they lay at the top
            .onReceive(NotificationCenter.default.publisher(for: UIApplication.didBecomeActiveNotification)) { _ in rescue(proxy) }
            .onChange(of: lines.first?.id) { _, _ in start() }
            .onChange(of: playing) { _, _ in start() } // a resume or a seek wakes the clock at once
            .onChange(of: player.seeks) { _, _ in seekedAt = Date(); hold = .distantPast; start() }
            // the seek has only begun (the bar let go): the rows are set for the new place now, not when the audio gets there
            .onChange(of: player.seekStarts) { _, _ in seekedAt = Date(); hold = .distantPast; start() }
            // a seek (bar, lock screen, a line) re-syncs the lines at once
            // a seek (a row tap or the bar) while paused: the paused sung row is redrawn, as it is not on a timeline
            // only this tiny view reads the position (it changes twice a second): the column itself is not redrawn for it
            .background { if !playing { SeekWatch(player: player) { seekTick += 1 } } }
            // nobody sees them in the background: the lines rest (NowPlaying puts them up afresh on the way back)
            .onReceive(NotificationCenter.default.publisher(for: UIApplication.didEnterBackgroundNotification)) { _ in clock.stop() }
            .onDisappear { clock.stop() }
        }
    }

    /// The rows are laid out as they are needed, so a jump far down goes by a guess of the heights in between, and now and then
    /// the lines came to lie somewhere else than at the sung one. So they are sent there once more when they are at rest: nothing
    /// moves if they lay right.
    private func again(_ proxy: ScrollViewProxy, gently: Bool = false) async {
        guard !browsing, Date() > hold, goal >= 0, lines.contains(where: { $0.t != nil }), Date().timeIntervalSince(spot.glide) > 0.85 else { return }
        // (the song has just reached its next line and the glide to it is about to begin: sent there now, it jumped)
        guard spot.line == goal else { return }
        let was = spot.y, i = goal
        var t = Transaction(animation: gently ? .easeInOut(duration: 0.3) : nil); t.disablesAnimations = !gently
        withTransaction(t) { proxy.scrollTo(i, anchor: UnitPoint(x: 0.5, y: Self.rest)) }
        try? await Task.sleep(for: .milliseconds(gently ? 340 : 60))
        if let was, let y = spot.y, goal == i, abs(y - was) > 4 { DebugLog.log("lyrics", "line \(i) lay \(Int(y - was)) off its place") }
    }
    private func check(_ proxy: ScrollViewProxy, _ i: Int) {
        Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(950))
            if goal == i { await again(proxy, gently: true) }
        }
    }
    /// The line the column rests at: the clock's, a moment ahead of the singing. Over the small queue, if what is still sung and that line
    /// don't both fit, it waits until the old one is sung out, and then goes there in one movement (it went, was held back, and settled).
    private var goal: Int {
        let s = clock.sidx, i = clock.idx
        guard raised > 0.5, i >= 0, s > i, lines.indices.contains(s), tallness > 0, shown > 0 else { return s }
        let a = clock.fill >= 0 ? min(clock.fill, i) : i
        let all = (a...s).reduce(CGFloat(0)) { $0 + (tall[lines[$1].id] ?? 0) } - 2 * LyricsFit.pad
        return all <= shown - tallness * 0.09 ? s : i
    }
    /// Over the small queue only a few lines are in view, and the column moves on to the next line a moment before the last one is sung out:
    /// that one went under the top's soft edge. So the column stands lower by what it takes to keep every line that is still being sung in
    /// view, and the coming one under it; and a very long line higher, clear of the controls.
    private func fit(_ a: Animation?, same: Bool = false, keep: Bool = false) {
        let d = nudged(same: same, keep: keep)
        guard abs(d - nudge) > 0.5 else { return }
        #if DEBUG
        DebugLog.log("lyrics", "line \(goal) stands \(Int(d - nudge)) lower\(same ? ", again" : "")")
        #endif
        if let a, raised > 0 { withAnimation(a) { nudge = d } } else { var t = Transaction(); t.disablesAnimations = true; withTransaction(t) { nudge = d } }
    }
    private func nudged(same: Bool, keep: Bool) -> CGFloat {
        let s = goal, i = clock.idx, h = tallness
        guard s >= 0, i >= 0, lines.indices.contains(max(s, i)), h > 0, shown > 0 else { return 0 }
        return LyricsFit.shift(s: s, sung: i, fill: clock.fill, height: { tall[lines[$0].id] ?? 0 }, inset: topInset, h: h, rest: Self.rest, lift: Self.lift * max(0, h - 90), top: h * 0.09, bottom: shown, now: keep ? nudge : nil, same: same)
    }
    /// The same for the first moments on the screen, over and over.
    private func rescue(_ proxy: ScrollViewProxy) {
        Task { @MainActor in
            for _ in 0..<12 {
                try? await Task.sleep(for: .milliseconds(150))
                if let y = spot.y, scrolled != (y > 24) { scrolled = y > 24 }
                await again(proxy)
                if placed, Date() > hold, !browsing { fit(nil, same: true, keep: true) }
            }
        }
    }

    /// a row more than 8 lines above or 12 below the sung one (the screen shows about 4 above and 6 below)
    /// before the clock has found its line: far from where the song is (`first`)
    private func unseenYet(_ i: Int, first: Int?) -> Bool {
        guard let first, !browsing, clock.sidx < 0 else { return false }
        return i < first - 8 || i > first + 12
    }
    private func far(_ i: Int) -> Bool {
        guard !browsing, clock.sidx >= 0 else { return false }
        return i < clock.sidx - 8 || i > clock.sidx + 12
    }

    private func start() {
        // when each word-timed line's last word (or backing word) is sung
        let ends = lines.map { l -> Double in
            let ws = (l.words ?? []) + (l.back ?? [])
            return ws.map { ($0.e ?? 0) > $0.t ? $0.e! : $0.t + 0.25 }.max() ?? -.infinity
        }
        clock.run(starts: Lyr.activeStarts(lines), sstarts: Lyr.scrollStarts(lines), ends: ends, sung: Lyr.monotone(lines.map { $0.t ?? 1e9 }), player: time)
    }
}
