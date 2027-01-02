import Foundation

/// The lava lamp behind the full-screen player: where each blob is, how big, and its colour. Worked out once a frame here;
/// the shader (Backdrop.metal) only draws them.
/// Lengths are in screen heights: x runs 0...aspect, y runs 0 (top)...1 (bottom).
enum Lava {
    static let bigs = 5, smalls = 5
    static var count: Int { bigs + smalls }

    private static func smooth(_ a: Double, _ b: Double, _ x: Double) -> Double {
        let t = max(0, min(1, (x - a) / (b - a)))
        return t * t * (3 - 2 * t)
    }

    /// x, y, radius, angle, stretch, taper and phase for every shape at time `t`
    static func blobs(_ t: Double, aspect: Double) -> [Float] {
        var x = [Double](), y = [Double](), r = [Double](), vx = [Double](), vy = [Double]()
        func place(_ at: (Double) -> (Double, Double), _ size: Double) {
            let p = at(t), q = at(t + 0.05)
            x.append(p.0); y.append(p.1); r.append(size)
            vx.append((q.0 - p.0) / 0.05); vy.append((q.1 - p.1) / 0.05)
        }
        // the large ones: slow, rising and sinking past each other and past the screen's ends
        let R = [0.182, 0.150, 0.126, 0.168, 0.112]
        for i in 0..<bigs {
            let k = Double(i)
            place({ t in
                let rise = t * (0.30 + 0.047 * k) + k * 2.4
                return (aspect * (0.5 + 0.40 * sin(t * (0.19 + 0.031 * k) + k * 1.9 + 0.6 * sin(rise * 0.5))),
                        0.5 + 0.50 * sin(rise) + 0.05 * sin(rise * 2.3 + k))
            }, R[i] * (1 + 0.08 * sin(t * (0.5 + 0.06 * k) + k * 3)))
        }
        // the small ones wander across them
        let S = [0.080, 0.066, 0.090, 0.062, 0.074]
        for i in 0..<smalls {
            let k = Double(i)
            place({ t in
                (aspect * (0.5 + 0.48 * sin(t * (0.37 + 0.043 * k) + k * 2.71)), 0.5 + 0.54 * sin(t * (0.52 + 0.061 * k) + k * 1.37))
            }, S[i])
        }
        // each points along the way it is going, drawn out by its speed; one about to be swallowed leans into the large one
        var angle = [Double](), stretch = [Double](), taper = [Double]()
        for i in 0..<count {
            let k = Double(i), speed = (vx[i] * vx[i] + vy[i] * vy[i]).squareRoot()
            // (turned by a slow sway of its own, not by its direction alone: that would flip as it turns round)
            angle.append(0.7 * sin(t * (0.23 + 0.03 * k) + k * 2.2) + k * 0.9)
            stretch.append(1.10 + 0.20 * sin(t * (0.31 + 0.027 * k) + k * 1.7) + min(0.25, speed * 0.9))
            taper.append(0.26 * sin(t * (0.27 + 0.021 * k) + k * 2.9))
        }
        // a small one that drifts into a large one is swallowed: it shrinks to nothing as it sinks in, and the large one swells
        // by as much and bulges. On its way out the other side it buds off again.
        for s in bigs..<count {
            let mine = r[s]
            var eaten = 0.0
            for b in 0..<bigs {
                let d = ((x[s] - x[b]) * (x[s] - x[b]) + (y[s] - y[b]) * (y[s] - y[b])).squareRoot()
                let k = 1 - smooth(0.20, 1.10, d / r[b])
                if k > 0 { r[b] = (r[b] * r[b] + k * mine * mine * 1.6).squareRoot(); stretch[b] += 0.10 * k * (1 - k) * 4 }
                eaten = max(eaten, k)
            }
            r[s] = mine * (1 - eaten)
        }
        var out: [Float] = []
        out.reserveCapacity(count * 7)
        for i in 0..<count {
            out += [Float(x[i]), Float(y[i]), Float(r[i]), Float(angle[i]), Float(stretch[i]), Float(taper[i]), Float(t * (0.42 + 0.035 * Double(i)) + Double(i) * 1.93)]
        }
        return out
    }

    /// Monarth's own colours (the logo's deep red, the app's pink, near black): for a song without a cover
    static let monarth: [Float] = {
        let red: [Float] = [0.46, 0.06, 0.09], wine: [Float] = [0.30, 0.04, 0.07], rose: [Float] = [0.62, 0.27, 0.29], pink: [Float] = [0.72, 0.47, 0.47], dark: [Float] = [0.07, 0.03, 0.04]
        return [0.11, 0.025, 0.035] + [red, wine, rose, dark, red, pink, dark, wine, rose, red].flatMap { $0 }
    }()

    /// A cover's colours for the lamp: the background first, then one per blob (r, g, b each).
    /// `cells`: the cover shrunk to 36 colours.
    static func palette(_ cells: [Float]) -> [Float] {
        typealias C = (r: Float, g: Float, b: Float)
        let c: [C] = stride(from: 0, to: cells.count - 2, by: 3).map { (cells[$0], cells[$0 + 1], cells[$0 + 2]) }
        guard !c.isEmpty else { return Array(repeating: 0.15, count: (count + 1) * 3) }
        func lum(_ x: C) -> Float { 0.299 * x.r + 0.587 * x.g + 0.114 * x.b }
        func sat(_ x: C) -> Float { max(x.r, x.g, x.b) - min(x.r, x.g, x.b) }
        func dist(_ a: C, _ b: C) -> Float { let r = a.r - b.r, g = a.g - b.g, b = a.b - b.b; return (r * r * 0.9 + g * g * 1.4 + b * b * 0.7).squareRoot() }
        func scale(_ x: C, _ k: Float) -> C { (x.r * k, x.g * k, x.b * k) }
        let n = Float(c.count)
        let mean: C = (c.reduce(0) { $0 + $1.r } / n, c.reduce(0) { $0 + $1.g } / n, c.reduce(0) { $0 + $1.b } / n)
        // five colours of the cover, as unlike each other as it has: the strongest first, then always the furthest from those taken
        var picked = [c.max { sat($0) * 1.4 + lum($0) * 0.5 < sat($1) * 1.4 + lum($1) * 0.5 }!]
        while picked.count < 5 {
            picked.append(c.max { a, b in
                func score(_ x: C) -> Float { picked.map { dist($0, x) }.min()! * (0.6 + sat(x) + 0.5 * lum(x)) }
                return score(a) < score(b)
            }!)
        }
        // the colour that holds the lamp together: the cover's average, leaning to its strongest colour
        let tone: C = { let p = scale(picked[0], lum(mean) / max(0.02, lum(picked[0]))); return (mean.r * 0.5 + p.r * 0.5, mean.g * 0.5 + p.g * 0.5, mean.b * 0.5 + p.b * 0.5) }()
        // the liquid: that colour, a good way down but not black, so the wax sits in it instead of standing out hard
        var base = scale(tone, min(1.6, 0.26 / max(0.02, lum(tone))))
        let bm = max(base.r, base.g, base.b); if bm > 0.58 { base = scale(base, 0.58 / bm) }
        // how much of the cover is black: from none (a third of it) to nearly all. A mostly black cover keeps a dark lamp, with
        // only what really is bright in it glowing; its near-blacks used to be lifted to the same grey as any other colour
        let black = Float(smooth(0.33, 0.80, Double(c.filter { lum($0) < 0.15 }.count) / Double(c.count)))
        // the wax: bright enough to stand off the liquid, never so bright that the lyrics on it are hard to read
        let wax = picked.map { x -> C in
            let l = max(0.02, lum(x))
            let want = min(0.50 - 0.10 * black, max(0.36 - 0.24 * black, l * 1.05))
            var y = scale(x, min(want / l, 6))
            // a pale cover averages out to grey: what colour there is, is brought up
            let k: Float = 1 + 1.1 * max(0, 1 - sat(y) / 0.45)
            y = (max(0, want + (y.r - want) * k), max(0, want + (y.g - want) * k), max(0, want + (y.b - want) * k))
            // colours far from the lamp's tone (blue wax in an orange lamp) are drawn towards it: related, not clashing
            let near = scale(tone, want / max(0.02, lum(tone)))
            let pull = 0.10 + 0.28 * min(1, dist(y, near) / 0.6)
            y = (y.r + (near.r - y.r) * pull, y.g + (near.g - y.g) * pull, y.b + (near.b - y.b) * pull)
            let m = max(y.r, y.g, y.b)
            if m > 0.95 { y = scale(y, 0.95 / m) }
            // and never so luminous that near-white text is hard to read on it (as the eye sees it: a full red or orange glared)
            func lin(_ v: Float) -> Float { pow(max(0, v), 2.2) }
            let seen = 0.2126 * lin(y.r) + 0.7152 * lin(y.g) + 0.0722 * lin(y.b)
            let strong = min(1, sat(y) / 0.5), most = 0.085 - 0.015 * strong
            if seen > most { y = scale(y, pow(most / seen, 1 / 2.2)) }
            return y
        }
        // how much of a night scene the cover is: 0 with few dark parts, 1 when most of it is dark
        let night = Float(smooth(0.12, 0.48, Double(c.filter { lum($0) < 0.27 }.count) / Double(c.count)))
        // then some of the shapes are its shadows: its own dark colours (black takes a little of the lamp's tone), up to three in
        // ten (more and the whole screen goes dark), so the bright ones glow against them as the lights do in the picture. A bright cover has none.
        let darks = c.filter { lum($0) < 0.27 }.sorted { sat($0) > sat($1) }
        let shade = [0, darks.count / 2].compactMap { darks.indices.contains($0) ? darks[$0] : nil }.map { x -> C in
            let l = lum(x), want = max(0.08 - 0.045 * black, min(0.15, l))
            let t = scale(tone, want / max(0.02, lum(tone))), y = l > 0.02 ? scale(x, want / l) : t
            let y2: C = (y.r * 0.6 + t.r * 0.4, y.g * 0.6 + t.g * 0.4, y.b * 0.6 + t.b * 0.4)
            let m = max(y2.r, y2.g, y2.b)
            return m > 0.4 ? scale(y2, 0.4 / m) : y2
        }
        base = scale(base, (1 - 0.35 * night) * (1 - 0.4 * black))
        let shadows = Array([3, 6, 8, 1, 4].prefix(shade.isEmpty ? 0 : Int((night * 3 + black * 2).rounded())))
        var out: [Float] = [base.r, base.g, base.b]
        let order = [0, 1, 2, 3, 4, 2, 0, 1, 4, 3, 0, 1]
        for i in 0..<count {
            let w = shadows.firstIndex(of: i).map { shade[$0 % shade.count] } ?? wax[order[i % order.count]]
            out += [w.r, w.g, w.b]
        }
        return out
    }

    static func mix(_ a: [Float], _ b: [Float], _ k: Float) -> [Float] {
        k <= 0 || a.count != b.count ? a : (k >= 1 ? b : zip(a, b).map { $0 + ($1 - $0) * k })
    }
}
