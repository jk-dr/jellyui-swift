import SwiftUI
import UIKit

/// The cover shrunk to 6x6 colours (36 cells of r, g, b), the form the shader reads.
@MainActor
enum CoverColours {
    private static var cache: [URL: [Float]] = [:]

    static func cached(_ url: URL) -> [Float]? { cache[url] }

    static func load(_ url: URL) async -> [Float]? {
        if let c = cache[url] { return c }
        guard let img = await ImageStore.shared.load(url), let cg = img.cgImage else { return nil }
        let n = 6
        var px = [UInt8](repeating: 0, count: n * n * 4)
        let ok: Bool = px.withUnsafeMutableBytes { buf in
            guard let ctx = CGContext(data: buf.baseAddress, width: n, height: n, bitsPerComponent: 8, bytesPerRow: n * 4,
                                      space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else { return false }
            ctx.interpolationQuality = .high
            ctx.draw(cg, in: CGRect(x: 0, y: 0, width: n, height: n))
            return true
        }
        guard ok else { return nil }
        var out: [Float] = []
        for i in 0..<(n * n) {
            out.append(Float(px[i * 4]) / 255)
            out.append(Float(px[i * 4 + 1]) / 255)
            out.append(Float(px[i * 4 + 2]) / 255)
        }
        cache[url] = out
        if cache.count > 12, let k = cache.keys.first(where: { $0 != url }) { cache[k] = nil }
        return out
    }
}

/// The covers of two songs that run into one another. `quick`: they change over at once, so the colours just turn into the other's.
struct CoverPair: Equatable { let a: URL, b: URL; var quick = false }

/// In a join the second song has a background of its own, which comes up over the first one's and covers its words: how far it has come, 0 to 1.
@MainActor @Observable final class MixSweep {
    static let shared = MixSweep()
    var k = 0.0
}
/// what lies over (`new`) or under (old) the edge that rises through the screen
struct SweepMask: View {
    let new: Bool
    var body: some View {
        GeometryReader { g in
            let H = UIScreen.main.bounds.height, soft = H * 0.26
            // from just under the screen to just over it
            let y = (H + soft) * (1 - MixSweep.shared.k) - soft - g.frame(in: .global).minY
            VStack(spacing: 0) {
                if !new { Color.black.frame(height: H * 2) }
                LinearGradient(colors: new ? [.clear, .black] : [.black, .clear], startPoint: .top, endPoint: .bottom).frame(height: soft)
                if new { Color.black.frame(height: H * 2) }
            }
            .offset(y: new ? y : y - H * 2)
        }
    }
}
extension EnvironmentValues {
    /// a column of lyrics in a join: true for the second song's, false for the first's
    @Entry var sweep: Bool?
}

/// The full-screen backdrop: a lava lamp in the cover's colours. It draws the shader on a small view (1/4 of the screen) and stretches it, so the picture is smooth and cheap.
struct BackdropView: View {
    let cover: URL?
    let playing: Bool
    /// hidden behind something opaque (the full queue): nothing is drawn until it shows again
    var covered = false
    /// false: a skip; only a very short fade to the new colours
    var smooth = true
    /// a join: the colours go from the first cover's to the second's by how much of each song is heard
    var pair: CoverPair?
    private let power = Power.shared

    // the lamp's colours (Lava.palette), of the cover shown and of the one fading in
    @State private var a: [Float]
    @State private var b: [Float]
    @State private var fadeFrom: Date?
    @State private var shownCover: URL?
    /// a join: the first song's lamp stands still, as it was at `t`, while the second one's comes up over it (one lamp is drawn, as always)
    private struct Sweep { let a: [Float], b: [Float], cover: URL, t: Double }
    @State private var sweep: Sweep?

    // the cover's colours are usually known already (the player bar loaded them): the first frame has them, no fade from grey
    init(cover: URL?, playing: Bool, smooth: Bool = true, covered: Bool = false, pair: CoverPair? = nil) {
        self.pair = pair
        self.cover = cover
        self.playing = playing
        self.smooth = smooth
        self.covered = covered
        let c = cover.flatMap { CoverColours.cached($0) }.map { Lava.palette($0) } ?? Lava.monarth
        _a = State(initialValue: c)
        _b = State(initialValue: c)
        _shownCover = State(initialValue: cover.flatMap { CoverColours.cached($0) != nil ? $0 : nil })
    }
    @State private var clock = Clock()

    private let divisor: CGFloat = 4
    @State private var fadeLen = 0.9

    /// the lamp's clock: only moves while a song plays. 0.17 is slow: a large shape takes about two minutes to rise and sink again
    final class Clock {
        var t = 0.0
        var last: Date?
        /// the two covers' colours in a join, and the colours last drawn in it
        var both: (a: [Float], b: [Float])?
        var drawn: [Float]?
        func step(_ date: Date, running: Bool) -> Double {
            if let l = last, running {
                let dt = date.timeIntervalSince(l)
                if dt < 0.5 { t += dt * 0.17 }
            }
            last = date
            return t
        }
    }

    var body: some View {
        GeometryReader { geo in
            let w = geo.size.width / divisor
            let h = geo.size.height / divisor
            // the blobs drift slowly: 30 frames a second looks the same as 60 and costs the graphics chip half as much
            let still = Away.shared.on || covered || (!playing && fadeFrom == nil)
            TimelineView(.animation(minimumInterval: power.low ? 1.0 / 20.0 : 1.0 / 30.0, paused: still || sweep != nil)) { tl in
                lamp(w, h, sweep?.t ?? clock.step(tl.date, running: playing), sweep?.a ?? colours(tl.date)).frame(width: geo.size.width, height: geo.size.height).clipped()
            }
            if let s = sweep {
                TimelineView(.animation(minimumInterval: power.low ? 1.0 / 20.0 : 1.0 / 30.0, paused: still)) { tl in
                    lamp(w, h, clock.step(tl.date, running: playing), s.b).frame(width: geo.size.width, height: geo.size.height).clipped()
                }
                .mask { SweepMask(new: true) }
            }
        }
        .ignoresSafeArea()
        .opacity(playing ? 1 : 0.2)
        .animation(.easeInOut(duration: 0.9), value: playing)
        // (over, or cut short by a skip: on from the colours it had come to)
        .onChange(of: pair) { _, p in if p == nil || p?.quick == false && sweep != nil { land() } }
        .task(id: pair) {
            guard let pair, let x = await CoverColours.load(pair.a), let y = await CoverColours.load(pair.b), !Task.isCancelled else { return }
            if pair.quick { clock.both = (Lava.palette(x), Lava.palette(y)) } else { sweep = Sweep(a: Lava.palette(x), b: Lava.palette(y), cover: pair.b, t: clock.t) }
        }
        .task(id: cover) { await change() }
    }

    private func lamp(_ w: CGFloat, _ h: CGFloat, _ t: Double, _ c: [Float]) -> some View {
        Rectangle().fill(Color.black).frame(width: w, height: h)
            .colorEffect(ShaderLibrary.lava(.float2(w, h), .floatArray(Lava.blobs(t, aspect: Double(w / max(1, h)))), .floatArray(c)))
            .scaleEffect(divisor)
    }
    private func colours(_ now: Date) -> [Float] {
        guard pair != nil, let p = clock.both else { return Lava.mix(a, b, amount(now)) }
        let c = Lava.mix(p.a, p.b, Float(PlayerModel.shared.blendShare()))
        clock.drawn = c
        return c
    }
    private func land() {
        if let s = sweep {
            // the second song's lamp is the one shown from here on (cut short before it was half way: the first one's)
            let done = cover == s.cover
            a = done || MixSweep.shared.k > 0.5 ? s.b : s.a; b = a; fadeFrom = nil
            if done { shownCover = s.cover } else if shownCover == s.cover { shownCover = nil }
            sweep = nil
            return
        }
        guard let c = clock.drawn else { clock.both = nil; return }
        clock.both = nil; clock.drawn = nil
        a = c; fadeLen = 0.35; fadeFrom = a == b ? nil : Date()
        Task { await settle() }
    }

    private func change() async {
        guard let cover else { show(Lava.monarth, nil); await settle(); return }
        var tries = 0
        while !Task.isCancelled {
            if cover == shownCover { return }
            if let cells = await CoverColours.load(cover) {
                if !Task.isCancelled { show(Lava.palette(cells), cover); await settle() }
                return
            }
            guard !Task.isCancelled else { return }
            // no picture: the app's own colours, not the last song's. Asked for again now and then, in case it was only the connection.
            if tries == 0 { show(Lava.monarth, nil); await settle(); if Task.isCancelled { return } }
            tries += 1
            try? await Task.sleep(nanoseconds: UInt64(min(30, 3 * tries)) * 1_000_000_000)
            await Front.wait()
        }
    }

    /// Fades to these colours from whatever is on screen now (a fade under way carries on from where it is): short after a skip.
    private func show(_ cols: [Float], _ of: URL?) {
        a = Lava.mix(a, b, amount(Date()))
        b = cols
        shownCover = of
        fadeLen = smooth ? 0.9 : 0.35
        fadeFrom = a == b ? nil : Date()
    }

    private func amount(_ now: Date) -> Float {
        guard let f = fadeFrom else { return 1 }
        let m = min(1, max(0, now.timeIntervalSince(f) / fadeLen))
        return Float(m * m * (3 - 2 * m))
    }

    /// the fade is over: a paused lamp stops being drawn again
    private func settle() async {
        try? await Task.sleep(nanoseconds: UInt64((fadeLen + 0.1) * 1_000_000_000))
        if !Task.isCancelled { a = b; fadeFrom = nil }
    }
}
