import AVFoundation
import MediaToolbox

/// How two songs join, worked out by the server (GET /Monarth/Mix/{A}/{B}): a ready-made clip that begins as the first song and ends
/// as the second. Its first second is the first song's own sound, its last second the second song's.
struct MixPlan: Decodable {
    struct Point: Decodable {
        var clip: Double, second: Bool, at: Double
        init(clip: Double, second: Bool, at: Double) { self.clip = clip; self.second = second; self.at = at }
        init(from d: Decoder) throws { var c = try d.unkeyedContainer(); clip = try c.decode(Double.self); second = try c.decode(String.self) == "B"; at = try c.decode(Double.self) }
    }
    var status: String
    var retryIn: Double?
    var key: String?, clip: String?
    var clipLen: Double?, outA: Double?, joinB: Double?, inB: Double?, switchAt: Double?
    var map: [Point]?
    /// where the first song is while the clip plays: [clip second, song second]
    var mapA: [[Double]]?
    /// a small copy of the clip for mobile data
    var low: Low?
    /// and one that sounds the same as the full one, for Wi-Fi
    var high: Low?
    /// the first song's bar that goes round: [clip from, clip to, song from, song to]
    var loop: [Double]?
    /// how much of what is heard comes from each song: [clip second, first, second, first voice, second voice], 0 to 1
    var levels: [[Double]]?
    /// what the server did to run them into one another: an id for the log, and words to show as they are (missing in older clips)
    var effect: String?, effectLabel: String?
    /// from this second of the clip on the first song's voice is taken out
    var solo: Double?
    /// and from this one on he isn't heard any more, where that is well before (`solo` alone: until then)
    var quietA: Double?
    /// the songs hand over their instruments one after another
    var stems: Bool?
    struct Low: Decodable { var clipBytes: Int64? }
    var sizeA: Int64?, sizeB: Int64?
    /// where the file of a song lies that the server has fetched without putting it in the library
    var heldA: String?, heldB: String?
}

/// A plan that can be played: every number is there and makes sense.
/// The part of a song that plays while it runs into its neighbour (seconds of the song): marked on the progress bar.
struct MixMark: Hashable { let id: String, from: Double, to: Double, tail: Bool }

struct MixJoin {
    let key: String, clip: String
    let clipLen: Double, outA: Double, joinB: Double, inB: Double, switchAt: Double
    /// how much later than the server has them the songs' sound was taken to lie in the saved copies
    private(set) var laterA = 0.0, laterB = 0.0
    let map: [MixPlan.Point]
    /// (the first song may run faster or slower, or repeat its last bar: its place then jumps back)
    let mapA: [(clip: Double, at: Double)]
    let small: Bool, high: Bool
    /// a bar of the first song goes round from this second of the clip on, until `switchAt`
    let loop: (clip: Double, from: Double, to: Double)?
    let sizeA: Int64, sizeB: Int64
    let effect: String?, effectLabel: String?
    /// from this second of the clip on the first song's voice is taken out, and only the second one's is heard
    let solo: Double?
    /// the songs hand over their instruments one after another: the second one's play long before its voice is heard
    let stems: Bool
    /// from this second of the clip on the first song isn't sung on: a bar of it goes round, it is chopped up, or its time has stopped
    let chop: Double?
    /// from this second of the clip on the second song plays through (before it: nothing of it, or only cuts)
    let starts: Double
    private static func chopped(_ m: [(clip: Double, at: Double)], _ loop: Double?, until: Double) -> Double? {
        let back = zip(m, m.dropFirst()).first { $1.at < $0.at - 0.02 }?.0.clip, end = m.count > 1 ? m[m.count - 1].clip : nil
        return [loop, back, end].compactMap { $0 }.min().flatMap { $0 < until - 0.05 ? $0 : nil }
    }
    private static func through(_ m: [(clip: Double, at: Double)]) -> Double {
        Array(zip(m, m.dropFirst())).last { $1.at < $0.at - 0.02 }?.1.clip ?? (m.count > 1 ? max(0, m[0].clip) : 0)
    }
    /// how much of what is heard is the second song's, and how loud the two voices are, where the server says it (0 to 1)
    let shares: [(clip: Double, all: Double, voices: (Double, Double))]
    /// the seconds of the clip in which both songs are heard: a second for a scratch or a spin, longer for a blend
    let heard: (from: Double, to: Double)
    /// the seconds of the clip in which anything is done to either song: from where the first one's speed or pitch changes or a bar of it
    /// goes round, until the second one plays as it always does. The server's word at first; then as measured in the sound (`Mixes.changes`)
    var span: (from: Double, to: Double)
    private static func changed(_ m: [(clip: Double, at: Double)]) -> [(from: Double, to: Double)] {
        zip(m, m.dropFirst()).filter { a, b in b.clip > a.clip && abs((b.at - a.at) / (b.clip - a.clip) - 1) > 0.01 }.map { ($0.clip, $1.clip) }
    }
    /// the songs change over at once: nothing is shown of both
    var quick: Bool { heard.to - heard.from < 3 }
    /// when each line of a song is sung, first word to last
    static func sung(_ lines: [LyricLine]) -> [ClosedRange<Double>] {
        lines.enumerated().compactMap { i, l in
            guard !l.brk, let t = l.t else { return nil }
            let ws = (l.words ?? []) + (l.back ?? [])
            let next = i + 1 < lines.count ? lines[i + 1].t : nil
            let a = ws.map(\.t).min() ?? t
            return a...max(a, ws.map { $0.e ?? $0.t + 0.25 }.max() ?? l.e ?? min(next ?? .infinity, t + 4))
        }
    }
    /// How the screen goes over from the first song to the second, all of it together: lyrics, name, cover and background. By how much is
    /// heard of each while both are sung. Until the second one is sung, or it is the one mostly heard, it stays with the first, also once
    /// that has nothing more to sing or is caught for a moment (a snare thrown); only a long chopping goes on to the second, whose words
    /// then wait to be sung. It never turns back, takes at least `over` seconds (a scratch is over sooner), and is complete by `shownTo`. `a`, `b`: when each is sung (`a` empty: not known).
    /// Two songs that never sing at once ("early": the second one's voice over the first one's music, whose own voice is taken out from
    /// there on) change over quickly, as the second one's voice comes in.
    func course(_ a: [ClosedRange<Double>], _ b: [ClosedRange<Double>], over: Double = 2.5) -> MixCourse {
        let from = min(heard.from, chop ?? .infinity), to = max(shownTo, from + 0.1), step = 0.05, n = Int(((to - from) / step).rounded(.up))
        let ahead = Int(3 / step)
        let ts = (0...n).map { from + Double($0) * step }
        let near = ts.map { $0 < solo ?? 0 ? 0 : glow(b, second: true, $0, lead: 0.4) }
        var ones = ts.map { glow(a, second: false, $0) }
        if let solo { for k in ones.indices where ts[k] >= solo { ones[k] = 0 } }
        let apart = !a.isEmpty && near.contains { $0 > 0 } && zip(ones, near).filter { min($0, $1) > 0 }.count < Int(0.6 / step)
        let twos = apart ? near : ts.map { glow(b, second: true, $0) }
        // (instruments handed over: the second song is only its drums and tune until then, however loud they are)
        let held = stems ? solo ?? 0 : 0
        let w = max(1, Int(min(swift || apart || held > 0 ? 0.6 : over, (to - from) / 2) / step))
        var far = 0.0
        let raw = ts.indices.map { i -> Double in
            let k = Self.eased(slowShare(ts[i]))
            if i >= n - w { far = 1 }
            else if ts[i] < held { }
            else if held > 0, a.isEmpty || b.isEmpty { far = 1 } // (when one of them is sung isn't known: the server's word for it)
            else if let c = chop, ts[i] >= c { if !caught || ts[i] >= starts { far = 1 } }
            else if a.isEmpty { far = max(far, k) }
            else if twos[i] == 0, share(ts[i]) < 0.5 { }
            else {
                let one = ones[i...min(n, i + ahead)].max() ?? 0, two = twos[i], x = (1 - k) * one, y = k * two + 1 - max(one, two)
                far = max(far, x + y > 0 ? y / (x + y) : 1)
            }
            return far
        }
        var sum = 0.0
        return MixCourse(from: from, step: step, v: raw.indices.map { i in if i > 0 { sum += raw[i] - (i > w ? raw[i - w] : 0) }; return min(1, max(0, sum / Double(w))) })
    }
    /// the first song is cut up only for a moment before the second one plays
    var caught: Bool { chop.map { starts > $0 + 0.02 && starts - $0 <= 4 } ?? false }
    private var swift: Bool { caught || quick && (chop.map { starts <= $0 + 0.02 } ?? true) }
    /// until then both songs are on the screen
    var shownTo: Double { min(joinB, max(heard.to, starts) + (swift ? 0.7 : 0)) }
    /// the effects that do, for plans from before they said so
    static let handing: Set<String> = ["relay", "modulate", "leads", "borrow", "newband", "trade", "scratchin", "guest", "first"]
    /// How the background's colours go over. As all the rest does (`way`); where the instruments are handed over they go ahead of it, by how much is
    /// heard of each song. They never turn back, begin at the first song's (also where the second one is heard at once), take a second at
    /// least for the whole way, and are there a moment before both songs leave the screen.
    /// `after`: where in the clip both songs came on the screen (the clip is heard only some way in): the colours set out from there.
    func tone(_ way: MixCourse, after: Double = 0) -> MixCourse {
        guard stems else { return way }
        let step = 0.05, from = min(max(after, min(heard.from, way.from)), shownTo - step), to = max(shownTo, way.from + way.step * Double(way.v.count - 1), from + step)
        let n = Int(((to - from) / step).rounded(.up)), rest = min(5, n / 4), w = max(1, min(20, n / 2))
        var far = 0.0
        let raw = (0...n).map { i -> Double in
            let t = from + Double(i) * step
            far = i >= n - rest - w ? 1 : max(far, way.at(t), Self.eased(slowShare(t))); return far
        }
        var sum = 0.0
        return MixCourse(from: from, step: step, v: raw.indices.map { i in if i > 0 { sum += raw[i] - (i > w ? raw[i - w] : 0) }; return min(1, max(0, sum / Double(w))) })
    }
    /// The same, around the moment the second song becomes the current one.
    var atSwitch: MixCourse {
        let half = max(0.05, min(quick ? 0.3 : 1, switchAt - heard.from, heard.to - switchAt))
        return MixCourse(from: switchAt - half, step: half, v: [0, 0.5, 1])
    }
    /// the course of the fade: slowly at first and at the end
    static func eased(_ k: Double) -> Double { k * k * (3 - 2 * k) }
    /// how bright a song's words are at `t`: by how loud its voice is, and not at all while it is too quiet or nobody sings in it
    func glow(_ sung: [ClosedRange<Double>], second b: Bool, _ t: Double, lead: Double = 1.3) -> Double {
        if b ? t < starts : t > (chop ?? .infinity) { return 0 }
        let v = voices(t), mine = b ? v.second : v.first, at = b ? words(second: t) : words(first: t)
        guard mine > 0.1, sung.contains(where: { $0.lowerBound - lead <= at && at <= $0.upperBound + 0.5 }) else { return 0 }
        return min(1, (mine - 0.1) / 0.25)
    }
    /// how loud each voice is, 0 to 1
    private func voices(_ t: Double) -> (first: Double, second: Double) {
        guard shares.count > 1, let n = shares.firstIndex(where: { $0.clip > t }), n > 0 else { let k = share(t); return (1 - k, k) }
        let a = shares[n - 1], b = shares[n], u = (t - a.clip) / max(0.0001, b.clip - a.clip)
        return (a.voices.0 + (b.voices.0 - a.voices.0) * u, a.voices.1 + (b.voices.1 - a.voices.1) * u)
    }

    init?(_ p: MixPlan) {
        guard p.status == "ready", let key = p.key, key.range(of: "^[A-Za-z0-9_-]{1,80}$", options: .regularExpression) != nil, let clip = p.clip, clip.hasPrefix("/"),
              let len = p.clipLen, let outA = p.outA, let joinB = p.joinB, let inB = p.inB, let sw = p.switchAt, let a = p.sizeA, let b = p.sizeB,
              outA > 1, inB >= 0, sw >= 1, sw <= joinB, joinB >= 1.5, len >= joinB + 0.5, len < 120 else { return nil }
        self.key = key; self.clip = clip; clipLen = len; self.outA = outA; self.joinB = joinB; self.inB = inB; switchAt = sw; sizeA = a; sizeB = b
        effect = p.effect; effectLabel = p.effectLabel.flatMap { $0.isEmpty ? nil : $0 }
        // (older plans don't say when, but in these two it is where the second song comes in)
        stems = p.stems ?? Self.handing.contains(p.effect ?? "")
        solo = p.solo ?? (stems || ["early", "voiceswap"].contains(p.effect ?? "") ? p.switchAt : nil)
        quietA = p.quietA.flatMap { $0 >= 0 ? $0 : nil }
        map = (p.map ?? []).filter { $0.second && $0.clip < joinB }.sorted { $0.clip < $1.clip } + [.init(clip: joinB, second: true, at: inB)]
        mapA = (p.mapA ?? []).filter { $0.count == 2 && $0[0] >= 0 }.map { (clip: $0[0], at: $0[1]) }.sorted { $0.clip < $1.clip }
        small = p.low != nil; high = p.high != nil
        shares = (p.levels ?? []).filter { $0.count >= 3 && $0.allSatisfy { $0 >= 0 } && $0[1] + $0[2] > 0.02 }.map { l in
            let all = l[2] / (l[1] + l[2])
            return (clip: l[0], all: all, voices: l.count >= 5 ? (l[3], l[4]) : (l[1], l[2]))
        }.sorted { $0.clip < $1.clip }
        if let l = p.loop, l.count == 4, l[1] > l[0], l[3] > l[2] { loop = (l[0], l[2], l[3]) } else { loop = nil }
        // from where the second song is first heard to where the first is gone
        let s = shares, from = s.last { $0.all < 0.04 }?.clip ?? 0
        let last = s.lastIndex { $0.all < 0.96 }.map { $0 + 1 } ?? 0, to = s.indices.contains(last) ? s[last].clip : joinB
        heard = s.count > 1 ? (max(0, min(from, sw - 0.3)), min(joinB, max(to, sw + 0.3))) : (0, joinB)
        let one = Self.changed(mapA).first?.from ?? heard.from, two = Self.changed(map.map { ($0.clip, $0.at) }).last?.to ?? heard.to
        chop = Self.chopped(mapA, loop?.clip, until: joinB); starts = min(joinB, Self.through(map.map { ($0.clip, $0.at) }))
        span = (max(0, min(heard.from, one, chop ?? one)), min(joinB, max(heard.to, two, starts)))
    }

    /// the same join for copies of the songs that run `a` and `b` seconds later than the server's
    init(_ j: MixJoin, a: Double, b: Double) {
        key = j.key; clip = j.clip; clipLen = j.clipLen; joinB = j.joinB; switchAt = j.switchAt; sizeA = j.sizeA; sizeB = j.sizeB; effect = j.effect; effectLabel = j.effectLabel; solo = j.solo; quietA = j.quietA; stems = j.stems
        outA = j.outA + a; inB = j.inB + b; laterA = j.laterA + a; laterB = j.laterB + b
        map = j.map.map { .init(clip: $0.clip, second: true, at: $0.at + b) }
        mapA = j.mapA.map { (clip: $0.clip, at: $0.at + a) }; small = j.small; high = j.high
        loop = j.loop.map { ($0.clip, $0.from + a, $0.to + a) }; shares = j.shares; heard = j.heard; span = j.span; chop = j.chop; starts = j.starts
    }

    /// the first song's place when the clip is at `t`
    func first(_ t: Double) -> Double {
        guard let f = mapA.first, let l = mapA.last else { return outA + t }
        if t <= f.clip { return f.at + t - f.clip }
        if t >= l.clip { return l.at + t - l.clip }
        let i = mapA.firstIndex { $0.clip > t } ?? mapA.count - 1, a = mapA[i - 1], b = mapA[i]
        return a.at + (b.at - a.at) * (t - a.clip) / max(0.0001, b.clip - a.clip)
    }
    /// the furthest place of the first song that is heard
    var lastA: Double { max(first(switchAt), mapA.filter { $0.clip <= switchAt }.map(\.at).max() ?? 0) }
    /// the second song's place then: straight lines between the points, normal speed outside them
    func second(_ t: Double) -> Double {
        guard let f = map.first, let l = map.last else { return inB + t - joinB }
        if t <= f.clip { return max(0, f.at + t - f.clip) }
        if t >= l.clip { return l.at + t - l.clip }
        let i = map.firstIndex { $0.clip > t } ?? map.count - 1, a = map[i - 1], b = map[i]
        return a.at + (b.at - a.at) * (t - a.clip) / max(0.0001, b.clip - a.clip)
    }
    /// how much of the second song is heard when the clip is at `t`, 0 to 1. Not said by the server: slowly at first, half at `switchAt`, slowly at the end
    func share(_ t: Double) -> Double {
        if t <= 0 { return 0 }
        if t >= joinB { return 1 }
        guard shares.count > 1, let f = shares.first, let l = shares.last else {
            let u = t < switchAt ? 0.5 * t / switchAt : 0.5 + 0.5 * (t - switchAt) / max(0.001, joinB - switchAt)
            return u * u * (3 - 2 * u)
        }
        let i = shares.firstIndex { $0.clip > t }
        if i == 0 { return f.all * t / max(0.001, f.clip) }
        guard let i else { return l.all + (1 - l.all) * (t - l.clip) / max(0.001, joinB - l.clip) }
        let a = shares[i - 1], b = shares[i]
        return a.all + (b.all - a.all) * (t - a.clip) / max(0.0001, b.clip - a.clip)
    }
    /// the same for the colours: never quicker than a slow fade, even where the songs swap at once
    func slowShare(_ t: Double) -> Double {
        let w = min(quick ? 0.6 : 2, t, joinB - t)
        return w <= 0 ? share(t) : (-4...4).reduce(0) { $0 + share(t + w * Double($1) / 4) } / 9
    }
    /// The first song's place as the bar and the clock show it: it goes on while the song is chopped up
    func steady(first t: Double) -> Double { chop.map { t > $0 ? first($0) + t - $0 : first(t) } ?? first(t) }
    /// the clip second from which the first song's voice is silent for good
    private let quietA: Double?
    /// The first song's place from which its voice is heard no more: its lines stay as they are then. Its music goes on, and with it the
    /// clock, so its words ran on unsung, for up to 14 seconds. (Nil: not said.)
    var hush: Double? {
        guard let q = [quietA, solo].compactMap({ $0 }).min() else { return nil }
        return mapA.filter { $0.clip <= q }.map(\.at).reduce(first(q), max)
    }
    /// where each song's words are at `t`: the first stops or is gone after its last point. The second runs up to the place it really
    /// starts from, so its words are ready there
    func words(first t: Double) -> Double { first(mapA.count > 1 ? min(t, max(mapA[mapA.count - 1].clip, 0)) : t) }
    func words(second t: Double) -> Double { t < starts ? max(0, second(starts) - (starts - t)) : second(t) }
    /// where the clip and what follows it is when the second song is at `s` (after the join)
    func item(_ s: Double) -> Double { s - inB + joinB }
}

/// How much of the screen is the second song's as the clip plays, 0 to 1.
struct MixCourse {
    let from: Double, step: Double, v: [Double]
    /// the moment the lyrics are half way over
    var middle: Double { from + step * Double(v.firstIndex { $0 >= 0.5 } ?? 0) }
    /// the cover and the name: they change over in half a second, around that moment
    func turn(_ t: Double) -> Double { min(1, max(0, (t - middle) / 0.5 + 0.5)) }
    /// the same, half way at another moment
    func moved(to t: Double) -> MixCourse { MixCourse(from: from + t - middle, step: step, v: v) }
    func at(_ t: Double) -> Double {
        let x = (t - from) / step
        if x <= 0 { return 0 }
        let i = Int(x)
        return i + 1 < v.count ? v[i] + (v[i + 1] - v[i]) * (x - Double(i)) : 1
    }
}

@MainActor @Observable private final class MixHome {
    static let shared = MixHome()
    var on = UserDefaults.standard.object(forKey: "mixSupported") as? Bool ?? true
}
/// Asks for plans and keeps their clips.
enum Mixes {
    /// false: this server doesn't join songs (it has no such address: no plugin, or its owner doesn't want it). As last heard from it
    @MainActor static var supported: Bool {
        get { MixHome.shared.on }
        set { guard newValue != MixHome.shared.on else { return }; MixHome.shared.on = newValue; UserDefaults.standard.set(newValue, forKey: "mixSupported"); PlayerModel.shared.needPrep() }
    }
    /// Asks the server whether it does: when the app is opened or signed in, and when the connection is back.
    static func look() async {
        do { _ = try await Api.request("/Monarth/Mix/Keep", quiet: true, live: true, keep: false); await MainActor.run { supported = true; queues = true; fetches = true } }
        catch let e as ApiError { if e.status == 404 { await MainActor.run { supported = false } } } catch {}
    }
    private static let dir = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("mixes", isDirectory: true)

    /// The joins of the songs to come, made several songs ahead (PUT /Monarth/Mix/Queue): each pair as `ask` answers it.
    struct Ahead: Decodable {
        struct Pair: Decodable {
            var a: String, b: String, plan: MixPlan?
            private enum Keys: String, CodingKey { case a, b }
            init(from d: Decoder) throws { let c = try d.container(keyedBy: Keys.self); a = try c.decode(String.self, forKey: .a); b = try c.decode(String.self, forKey: .b); plan = try? MixPlan(from: d) }
        }
        var pairs: [Pair]
        /// how many of the songs after the playing one are fetched when the library doesn't have them (nothing is filed). nil: an older server
        var holds: Int?
        func plan(_ a: String, _ b: String) -> MixPlan? {
            func bare(_ s: String) -> String { s.replacingOccurrences(of: "-", with: "").lowercased() }
            return pairs.first { bare($0.a) == bare(a) && bare($0.b) == bare(b) }?.plan
        }
    }
    /// false: an older server, asked for one pair at a time
    @MainActor static var queues = true
    /// songs the library lacks are fetched and mixed without being filed (until the server is seen not to)
    @MainActor static var holds: Bool { queues && fetches }
    @MainActor private static var fetches = true
    /// Says which songs come next; nil: no answer. It takes the place of what this device said before.
    static func queue(_ ids: [String], at s: Double, paused: Bool) async -> Ahead? {
        guard await queues else { return nil }
        do {
            let a = try JSONDecoder().decode(Ahead.self, from: try await Api.request("/Monarth/Mix/Queue", method: "PUT", body: ["ids": ids, "position": (s * 10).rounded() / 10, "paused": paused] as [String: Any], quiet: true))
            if !ids.isEmpty { let on = (a.holds ?? 0) > 0; await MainActor.run { fetches = on } }
            return a
        }
        catch let e as ApiError { if e.status == 400 { await MainActor.run { fetches = false } }; if e.status == 404 || e.status == 405 { await MainActor.run { queues = false } }; return nil }
        catch { return nil }
    }

    static func ask(_ a: String, _ b: String) async -> MixPlan? {
        do { return try JSONDecoder().decode(MixPlan.self, from: try await Api.request("/Monarth/Mix/\(a)/\(b)", quiet: true, live: true, keep: false)) }
        catch let e as ApiError { if e.status == 404, a != b { await MainActor.run { supported = false } }; return nil }
        catch { if !(error is CancellationError) { DebugLog.log("mix", "no answer: \(error)") }; return nil }
    }

    /// How many finished joins the server keeps for everybody (the phone keeps the last `here` itself). nil: an older server.
    struct Keep: Decodable { var keep: Int?; var stored: Int; var min: Int; var max: Int; var canSet: Bool }
    static let here = 5
    static func kept() async -> Keep? { try? JSONDecoder().decode(Keep.self, from: try await Api.request("/Monarth/Mix/Keep", quiet: true, live: true, keep: false)) }
    static func keep(_ n: Int?) async throws -> Keep {
        try JSONDecoder().decode(Keep.self, from: try await Api.request("/Monarth/Mix/Keep", method: "POST", body: ["keep": n.map { $0 as Any } ?? NSNull()]))
    }

    /// The clip on the phone. A key never changes what it stands for, so a clip is fetched once.
    /// Three sizes of it: as good as the songs' own files, "high" (a third of that, on Wi-Fi) and "low" (a tenth, on mobile data).
    /// One that is here already is taken before a smaller one is fetched.
    static func file(_ j: MixJoin, wifiOnly: Bool) async -> URL? {
        let fm = FileManager.default
        func at(_ q: String?) -> URL { dir.appendingPathComponent(j.key + (q == nil ? ".flac" : q == "low" ? ".m4a" : "-high.m4a")) }
        let small = j.small && !SongCache.shared.wifiNow
        for f in [at(nil), at("high")] + (small ? [at("low")] : []) where fm.fileExists(atPath: f.path) { try? fm.setAttributes([.modificationDate: Date()], ofItemAtPath: f.path); return f }
        let sizes: [String?] = small ? ["low"] : j.high ? ["high", nil] : [nil]
        for q in sizes {
            guard let u = Api.url(j.clip, q.map { ["q": $0] } ?? [:]) else { return nil }
            var r = URLRequest(url: u)
            r.setValue(await Session.shared.authHeader(), forHTTPHeaderField: "Authorization")
            if wifiOnly, !small { r.allowsCellularAccess = false; r.allowsExpensiveNetworkAccess = false }
            guard let (tmp, resp) = try? await Api.session.download(for: r), !Task.isCancelled else { return nil }
            // (a size the server hasn't made after all: the full one)
            guard let code = (resp as? HTTPURLResponse)?.statusCode, code == 200 else { if q == "high" { continue }; return nil }
            try? fm.createDirectory(at: dir, withIntermediateDirectories: true)
            try? fm.moveItem(at: tmp, to: at(q))
            prune()
            return fm.fileExists(atPath: at(q).path) ? at(q) : nil
        }
        return nil
    }

    /// the last 5 are kept (the server keeps the others)
    private static func prune() {
        let fm = FileManager.default
        let all = (try? fm.contentsOfDirectory(at: dir, includingPropertiesForKeys: [.contentModificationDateKey])) ?? []
        let old = all.map { ($0, (try? $0.resourceValues(forKeys: [.contentModificationDateKey]))?.contentModificationDate ?? .distantPast) }.sorted { $0.1 > $1.1 }.dropFirst(here)
        for (u, _) in old { try? fm.removeItem(at: u) }
    }

    /// Where the clip's sound around `at` lies in a song that should have it at `place`: how many seconds later, or nil when it isn't
    /// there. A saved copy can be another file than the server's and still be the same sound (other tags, another cover in it).
    /// Looked for close by first, then further away, and at a second spot when the first is unlike the song (an effect that begins early).
    static func shift(_ clip: URL, at spots: [Double], in song: URL, place: Double, log: String) async -> Double? {
        var seen = ""
        for (i, at) in (spots + spots.prefix(1)).enumerated() {
            let far = i == spots.count
            let r = await look(clip, at: at, in: song, place: place + at, reach: far ? 24000 : 4800)
            if let s = r.shift { if i > 0 { DebugLog.log("mix", "\(log): found at \(at) s, \(Int(s * 1000)) ms later") }; return s }
            seen += String(format: " [%.1f s: %.0f %% unlike, %.0f ms, volume %.2f]", at, r.unlike * 100, r.later * 1000, r.gain)
        }
        DebugLog.log("mix", "\(log): no match\(seen)")
        return nil
    }
    private static func look(_ clip: URL, at: Double, in song: URL, place: Double, reach: Int) async -> (shift: Double?, unlike: Double, later: Double, gain: Double) {
        let rate = 48000.0, n = 4800
        // (the song is entered half a second early: the first moments of an MP3 entered part way are wrong)
        guard let c = await samples(clip, from: at, count: n, rate: rate, early: min(0.3, at)),
              let s = await samples(song, from: place - Double(reach) / rate, count: n + 2 * reach, rate: rate, early: 0.5) else { return (nil, 1, 0, 0) }
        var power: Float = 0, best = Float.infinity, off = 0
        for x in c { power += x * x }
        guard power > 0.0005 else { return (0, 0, 0, 1) } // (silence is the same anywhere)
        for k in 0...(2 * reach) {
            var e: Float = 0, i = 0
            while i < n { let d = s[k + i] - c[i]; e += d * d; i += 2; if e >= best { break } }
            if e < best { best = e; off = k }
        }
        // (measured by the server over all its clips: the right place is up to 21 % unlike, as the small copy is coded more coarsely and a
        // clip at 44.1 kHz can lie between two samples here; a wrong place is 72 % or more)
        let later = Double(off - reach) / rate, limit = 0.3
        // (the same sound a little louder or quieter is still the same sound: up to 1.5 dB can't be heard in the short change-over)
        var both: Float = 0, own: Float = 0
        for i in 0..<n { both += s[off + i] * c[i]; own += s[off + i] * s[off + i] }
        let gain = own > 0 ? Double(both / own) : 0, unlike = own > 0 ? 1 - Double(both * both / (own * power)) : 1
        return (Double(best * 2) < Double(power) * limit || (unlike < limit && abs(gain - 1) < 0.18) ? later : nil, unlike, later, gain)
    }

    /// When the mix is really heard, in the clip's seconds: from where its sound is no longer the first song's own, up to where it is the
    /// second song's own again. A twentieth of a second at a time; nil for what can't be told. (The server's plan says where the songs
    /// lie, not when an echo or a filter begins: "Mixing" came up seconds after the first chops, or seconds before anything was heard.)
    static func changes(_ clip: URL, _ j: MixJoin, a: URL?, b: URL?) async -> (from: Double?, to: Double?) {
        let rate = 48000.0, w = 2400, n = Int(j.joinB * rate), skip = max(0, j.joinB - j.inB)
        guard let c = await samples(clip, from: 0, count: n, rate: rate, early: 0, short: true) else { return (nil, nil) }
        func unlike(_ s: [Float], _ at: Int) -> [Double] {
            let k = min(s.count, c.count - at) / w
            var d = [Double](repeating: 0, count: max(0, k)), p = d
            for i in d.indices {
                var e: Float = 0, x: Float = 0, y: Float = 0
                // (four samples as one: the highest sounds differ with the least shift between the two files)
                for q in stride(from: i * w, to: (i + 1) * w, by: 4) {
                    let g = at + q, u = c[g] + c[g + 1] + c[g + 2] + c[g + 3], v = s[q] + s[q + 1] + s[q + 2] + s[q + 3]
                    e += (u - v) * (u - v); x += u * u; y += v * v
                }
                d[i] = Double(e); p[i] = Double(max(x, y))
            }
            // (against how loud it is around there: what differs in a near silence isn't heard)
            return d.indices.map { i in let r = max(0, i - 10)...min(d.count - 1, i + 10); return d[i] / max(p[i], 0.3 * r.reduce(0) { $0 + p[$1] } / Double(r.count), 0.02) }
        }
        // (a smaller copy of the clip is a little unlike the song everywhere: as much as in the second that is the song's own)
        func limit(_ own: ArraySlice<Double>) -> Double { min(0.5, max(0.12, 2 * (own.max() ?? 0))) }
        var from: Double?, to: Double?
        if let a, let s = await samples(a, from: j.outA, count: n, rate: rate, early: 0.5, short: true) {
            let u = unlike(s, 0)
            if u.count > 20 {
                let l = limit(u[2..<14])
                from = u.indices.dropFirst(14).first { i in u[i] > l && u[i..<min(u.count, i + 6)].filter { $0 > l }.count > 1 }.map { Double($0 * w) / rate }
            }
        }
        if let b, let s = await samples(b, from: j.inB - j.joinB + skip, count: n - Int(skip * rate), rate: rate, early: 0.5, short: true) {
            let at = Int(skip * rate), u = unlike(s, at), whole = (n - at) / w
            if u.count > 20, u.count >= whole {
                let l = limit(u[(u.count - 4)...])
                to = u.indices.last { i in u[i] > l && u[max(0, i - 5)...i].filter { $0 > l }.count > 1 }.map { Double(at + ($0 + 1) * w) / rate }
            }
        }
        return (from, to)
    }

    /// `count` samples (left and right mixed) from a second on (`short`: or as many as there are)
    private static func samples(_ u: URL, from: Double, count: Int, rate: Double, early: Double, short: Bool = false) async -> [Float]? {
        let a = AVURLAsset(url: u, options: [AVURLAssetPreferPreciseDurationAndTimingKey: true])
        guard from >= 0, let t = try? await a.loadTracks(withMediaType: .audio).first, let r = try? AVAssetReader(asset: a) else { return nil }
        let o = AVAssetReaderTrackOutput(track: t, outputSettings: [AVFormatIDKey: kAudioFormatLinearPCM, AVSampleRateKey: rate, AVNumberOfChannelsKey: 1, AVLinearPCMBitDepthKey: 32, AVLinearPCMIsFloatKey: true, AVLinearPCMIsNonInterleaved: false, AVLinearPCMIsBigEndianKey: false])
        let start = max(0, from - early)
        r.timeRange = CMTimeRange(start: Mix.t(start), duration: Mix.t(from - start + Double(count) / rate + 0.2))
        r.add(o)
        guard r.startReading() else { return nil }
        // Each piece goes where its own time says. (A phone's decoder can leave some hundredths of a second out near the start of what is
        // read: put one after another, the sound seemed to lie that much earlier in the file, up to 49 ms, and the join was moved by it)
        var out = [Float](), first: Double?
        while let b = o.copyNextSampleBuffer() {
            guard let d = CMSampleBufferGetDataBuffer(b) else { continue }
            let at = CMSampleBufferGetPresentationTimeStamp(b).seconds
            if first == nil { first = at }
            let len = CMBlockBufferGetDataLength(d); var y = [Float](repeating: 0, count: len / 4)
            CMBlockBufferCopyDataBytes(d, atOffset: 0, dataLength: len, destination: &y)
            let k = at.isFinite ? Int(((at - (first ?? at)) * rate).rounded()) : out.count
            if k > out.count + 2, k < out.count + Int(rate) { out += [Float](repeating: 0, count: k - out.count) }
            out += y
        }
        guard let f = first else { return nil }
        let i = Int(((from - f) * rate).rounded())
        if short, i >= 0, out.count > i { return Array(out[i..<min(out.count, i + count)]) }
        return i >= 0 && out.count >= i + count ? Array(out[i..<(i + count)]) : nil
    }

    static func size(_ u: URL) -> Int64 { ((try? FileManager.default.attributesOfItem(atPath: u.path)[.size]) as? NSNumber)?.int64Value ?? -1 }
}

/// How much later than the server has it a song's sound lies in its saved copy, as this phone played it in a join: known for certain the
/// next time. (`side`: running into the next song, or coming in)
enum Lined {
    private static let key = "mixLined", lock = NSLock()
    private static func name(_ side: String, _ id: String, _ size: Int64) -> String { "\(side) \(id) \(size)" }
    static func known(_ side: String, _ id: String, _ size: Int64) -> Double? {
        lock.withLock { (UserDefaults.standard.dictionary(forKey: key) as? [String: Double])?[name(side, id, size)] }
    }
    static func learn(_ side: String, _ id: String, _ size: Int64, _ later: Double) {
        lock.withLock {
            var d = UserDefaults.standard.dictionary(forKey: key) as? [String: Double] ?? [:]
            if d.count > 400 { d = [:] }
            d[name(side, id, size)] = abs(later) < 0.0005 ? 0 : later
            UserDefaults.standard.set(d, forKey: key)
        }
    }
}

/// A join waiting for its moment, or playing. The clip and the rest of the second song are one item (exact to the sample), played by a
/// second player that starts at an exact moment: a queue player going from one item to the next leaves 72 ms between them (measured).
/// Both players play the same sound for the clip's first second, and swap within it.
@MainActor final class Mix {
    /// into the clip: where the first song hands over to it, and for how long both sound
    static let swap = 0.5, blend = 0.05
    #if DEBUG
    /// for the tests: the join starts this much late
    static var skew = 0.0
    #endif

    let a: String, b: Item, join: MixJoin
    let item: AVPlayerItem
    let player = AVQueuePlayer()
    private let song: AVMutableCompositionTrack, clipTrack: AVMutableCompositionTrack
    /// `faded`: the first song is already told to fade out at the hand-over
    var prerolled = false, readying = false, armed = false, faded = false
    /// how often it was set again, having started beside its moment
    var tries = 0
    /// the second song is the one on the screen
    var shown = false
    /// when it becomes that, in the clip: as the cover, the name and the lyrics change over, where that is known (the full screen says it)
    var turn: Double?
    var turnAt: Double { turn ?? join.switchAt }
    var marks: [Any] = []

    /// the equaliser in the clip, from the first song's to the second's, and in the rest of the second song
    private let clipEq: EqSound, songEq: EqSound
    /// the second song's own sound, once it is the one playing
    var sound: EqSound { songEq }
    private func tune(silentStart: Bool) { item.audioMix = Self.sound(clipTrack, song, join, silentStart: silentStart, clipEq, songEq) }
    func equalise(_ a: [Double], _ b: [Double]) { clipEq.set(a, b); songEq.set(b) }

    init?(a: String, b: Item, join j: MixJoin, clip: URL, file: URL, eqA: [Double] = Eq.flat, eqB: [Double] = Eq.flat) async {
        func open(_ u: URL) -> AVURLAsset { AVURLAsset(url: u, options: [AVURLAssetPreferPreciseDurationAndTimingKey: true]) }
        let c = open(clip), s = open(file), comp = AVMutableComposition()
        guard let ct = try? await c.loadTracks(withMediaType: .audio).first, let st = try? await s.loadTracks(withMediaType: .audio).first, let full = try? await s.load(.duration), let long = try? await c.load(.duration),
              long.seconds >= j.joinB + 0.4, full.seconds > j.inB + 2,
              let k1 = comp.addMutableTrack(withMediaType: .audio, preferredTrackID: kCMPersistentTrackID_Invalid), let k2 = comp.addMutableTrack(withMediaType: .audio, preferredTrackID: kCMPersistentTrackID_Invalid) else { return nil }
        let real = PlayerModel.length(full.seconds, b), whole = real < full.seconds ? Self.t(real) : full
        // the second song comes in a little early and silent: the first moments of an MP3 entered part way are wrong
        let early = min(0.3, j.inB)
        do {
            try k1.insertTimeRange(CMTimeRange(start: .zero, end: min(long, Self.t(j.clipLen))), of: ct, at: .zero)
            try k2.insertTimeRange(CMTimeRange(start: Self.t(j.inB - early), end: whole), of: st, at: Self.t(j.joinB - early))
        } catch { return nil }
        self.a = a; self.b = b; join = j; clipTrack = k1; song = k2
        item = AVPlayerItem(asset: comp)
        clipEq = EqSound(eqA, eqB, shares: stride(from: 0, through: j.joinB + 0.1, by: 0.1).map { j.share($0) }); songEq = EqSound(eqB)
        let used = j.laterB, size = Mixes.size(file), id = b.id
        let seam = Seam("new", around: j.joinB) { Lined.learn("b", id, size, used + $0) }
        clipEq.compare(seam, 0); songEq.compare(seam, 1)
        tune(silentStart: true)
        player.automaticallyWaitsToMinimizeStalling = false
        player.insert(item, after: nil)
    }

    nonisolated static func t(_ s: Double) -> CMTime { CMTime(value: CMTimeValue((s * 48000).rounded()), timescale: 48000) }
    private static func over(_ from: Double, _ long: Double) -> CMTimeRange { CMTimeRange(start: t(from), duration: t(long)) }

    private static func sound(_ clip: AVMutableCompositionTrack, _ song: AVMutableCompositionTrack, _ j: MixJoin, silentStart: Bool, _ clipEq: EqSound, _ songEq: EqSound) -> AVAudioMix {
        let m = AVMutableAudioMix(), c = AVMutableAudioMixInputParameters(track: clip), s = AVMutableAudioMixInputParameters(track: song), meet = over(j.joinB + 0.2, 0.01)
        if silentStart { c.setVolume(0, at: .zero); c.setVolumeRamp(fromStartVolume: 0, toEndVolume: 1, timeRange: over(swap, blend)) }
        c.setVolumeRamp(fromStartVolume: 1, toEndVolume: 0, timeRange: meet)
        s.setVolume(0, at: .zero); s.setVolumeRamp(fromStartVolume: 0, toEndVolume: 1, timeRange: meet)
        c.audioTapProcessor = clipEq.tap(); s.audioTapProcessor = songEq.tap()
        m.inputParameters = [c, s]
        return m
    }
    /// the same where the first song hands over to the clip. `sound`: the first song's, `out`: when the clip begins in its item
    func compare(_ sound: EqSound, _ out: Double, size: Int64) {
        let used = join.laterA, id = a
        let seam = Seam("old", around: Self.swap) { Lined.learn("a", id, size, used + $0) }
        clipEq.compare(seam, 0); sound.compare(seam, 1, from: out)
    }
    /// the clip is heard from here on, whatever its place
    func loud() { songEq.fade(at: nil); tune(silentStart: false) }
    /// the second song's own hand-over to the song after it, at `s` in the song (nil: none)
    func fade(at s: Double?) { songEq.fade(at: s.map { join.item($0) + Self.swap }) }

    /// how far (seconds) the clip is from where the first song has it now. `out`: the hand-over in the first song's item
    func off(_ first: AVPlayerItem, _ out: Double) -> Double? {
        guard let x = first.timebase, let y = item.timebase else { return nil }
        let host = CMClockGetHostTimeClock(), n = CMClockGetTime(host)
        return CMSyncConvertTime(n, from: host, to: y).seconds - (CMSyncConvertTime(n, from: host, to: x).seconds - out)
    }

    #if DEBUG
    /// for the tests: what the two parts of the join give the player
    func listen(_ f: @escaping @Sendable (Bool, Double, Double, [Float]) -> Void) { clipEq.heard = { @Sendable in f(false, $0, $1, $2) }; songEq.heard = { @Sendable in f(true, $0, $1, $2) } }
    #endif

    /// not at that moment after all: ready to be set again
    func unset() {
        for m in marks { player.removeTimeObserver(m) }; marks = []
        player.pause()
        armed = false; prerolled = false; tries = 0
    }

    func close() { for m in marks { player.removeTimeObserver(m) }; marks = []; player.pause(); player.removeAllItems() }
}

// MARK: - The equaliser

/// Six bands, each louder or quieter by up to 12 dB: a shelf at either end, bells between them. The whole is turned down by as much as
/// the loudest part is raised, so that a loud song never distorts.
enum Eq {
    /// The line drawn through the bands: `u` counts them (0 is the first one's dot), flat outside. Never past the dots it runs between.
    static func curve(_ b: [Double], _ u: Double) -> Double {
        let n = b.count
        if u <= 0 { return b[0] }; if u >= Double(n - 1) { return b[n - 1] }
        func slope(_ i: Int) -> Double {
            guard i > 0, i < n - 1 else { return 0 }
            let l = b[i] - b[i - 1], r = b[i + 1] - b[i]
            return l * r <= 0 ? 0 : 2 * l * r / (l + r)
        }
        let i = Int(u), t = u - Double(i), t2 = t * t, t3 = t2 * t
        return (2 * t3 - 3 * t2 + 1) * b[i] + (t3 - 2 * t2 + t) * slope(i) + (3 * t2 - 2 * t3) * b[i + 1] + (t3 - t2) * slope(i + 1)
    }

    static let at: [Double] = [60, 150, 400, 1000, 3000, 10000]
    static let names = ["60", "150", "400", "1k", "3k", "10k"]
    static let most = 12.0
    static let flat = [Double](repeating: 0, count: at.count)
    static let presets: [(name: String, bands: [Double])] = [
        ("None", flat), ("Bass boost", [6, 4, 1, 0, 0, 0]), ("Less bass", [-6, -4, -1, 0, 0, 0]), ("Treble boost", [0, 0, 0, 1, 4, 6]),
        ("Less treble", [0, 0, 0, -1, -4, -6]), ("Bass and treble", [5, 3, -1, -1, 3, 5]), ("Vocals", [-3, -2, 1, 4, 3, 0]), ("Warm", [3, 2, 1, 0, -2, -3]),
    ]
    static func good(_ b: [Double]?) -> [Double]? {
        guard let b, b.count == at.count, b.allSatisfy(\.isFinite) else { return nil }
        return b.map { min(most, max(-most, $0)) }
    }

    /// one band's filter: b0, b1, b2, a1, a2
    static func filter(_ i: Int, _ db: Double, rate: Double) -> (Double, Double, Double, Double, Double) {
        let g = pow(10, db / 40), w = 2 * Double.pi * min(at[i], rate * 0.45) / rate, c = cos(w), s = sin(w)
        if i > 0, i < at.count - 1 {
            let al = s / (2 * 0.9), a0 = 1 + al / g
            return ((1 + al * g) / a0, -2 * c / a0, (1 - al * g) / a0, -2 * c / a0, (1 - al / g) / a0)
        }
        let al = s / 2 * 2.0.squareRoot(), r = 2 * g.squareRoot() * al, k = i == 0 ? 1.0 : -1.0 // (a low shelf, or its mirror image)
        let a0 = (g + 1) + k * (g - 1) * c + r
        return (g * ((g + 1) - k * (g - 1) * c + r) / a0, k * 2 * g * ((g - 1) - k * (g + 1) * c) / a0, g * ((g + 1) - k * (g - 1) * c - r) / a0,
                -k * 2 * ((g - 1) + k * (g + 1) * c) / a0, ((g + 1) + k * (g - 1) * c - r) / a0)
    }
    /// how much all bands together raise (dB) at one pitch
    static func gain(_ b: [Double], at f: Double, rate: Double = 48000) -> Double {
        let w = 2 * Double.pi * f / rate, c1 = cos(w), s1 = sin(w), c2 = cos(2 * w), s2 = sin(2 * w)
        return b.indices.reduce(0) { sum, i in
            let q = filter(i, b[i], rate: rate)
            let n = pow(q.0 + q.1 * c1 + q.2 * c2, 2) + pow(q.1 * s1 + q.2 * s2, 2), d = pow(1 + q.3 * c1 + q.4 * c2, 2) + pow(q.3 * s1 + q.4 * s2, 2)
            return sum + 10 * log10(n / d)
        }
    }
    /// how far all of it is turned down, dB (0 or less): only for what is raised by more than 6 dB. Below that nothing gets quieter, and
    /// the peaks that would distort are held back as they come (EqSound)
    static func headroom(_ b: [Double]) -> Double {
        b.allSatisfy { $0 <= 0 } ? 0 : min(0, 6 - ((0...60).map { gain(b, at: 20 * pow(1000, Double($0) / 60)) }.max() ?? 0))
    }
}

/// The equaliser of one track of a player's item: its sound runs through here. In a join's clip it goes from the first song's bands to the
/// second's as the songs do.
/// How well a join's clip and the second song meet, as this phone really plays them: both are compared where they sound at once, and
/// the difference is written in the log.
final class Seam: @unchecked Sendable {
    private let from: Double, lock = NSLock(), name: String, found: @Sendable (Double) -> Void
    private static let long = 0.3
    private var x = [[Float]](repeating: [Float](repeating: 0, count: 48000 * 3 / 10), count: 2), got = [0, 0], rate = 0.0, done = false
    /// `around`: the moment in the clip. `found`: how much later (seconds) the song's sound lies than the join has it
    init(_ name: String, around: Double, found: @escaping @Sendable (Double) -> Void) { from = around - 0.15; self.name = name; self.found = found }
    /// (called as the sound is made: nothing is allocated here)
    fileprivate func add(_ side: Int, _ p: UnsafePointer<Float>, _ wide: Int, _ frames: Int, _ t: Double, _ r: Double) {
        guard t < from + Self.long, t + Double(frames) / r > from, r <= 48000 else { return }
        lock.lock(); defer { lock.unlock() }
        guard !done else { return }
        rate = r
        let all = Int(Self.long * r), at = Int(((t - from) * r).rounded())
        for i in max(0, -at)..<max(max(0, -at), min(frames, all - at)) { x[side][at + i] = p[i * wide]; got[side] += 1 }
        if got[0] >= all - 2, got[1] >= all - 2 { done = true; DispatchQueue.global(qos: .utility).async { self.look() } }
    }
    private func look() {
        let all = Int(Self.long * rate), reach = Int(0.05 * rate), n = all - 2 * reach, c = x[0], s = x[1]
        func unlike(_ k: Int, _ step: Int) -> (Double, Double) {
            var r = 0.0, e = 1e-9, p = 1e-9
            for i in stride(from: 0, to: n, by: step) { let a = Double(c[reach + i]), b = Double(s[k + i]); r += a * b; e += b * b; p += a * a }
            return (1 - r * abs(r) / (e * p), 10 * log10(p / e))
        }
        var best = reach, least = 9.0
        for k in 0...(2 * reach) { let u = unlike(k, 6).0; if u < least { least = u; best = k } }
        for k in max(0, best - 3)...min(2 * reach, best + 3) { let u = unlike(k, 1).0; if u <= least { least = u; best = k } }
        let v = unlike(best, 1)
        DebugLog.log("mix", String(format: "the \(name) song meets it within %.2f ms, %.1f dB, %.1f %% unlike", Double(best - reach) / rate * 1000, v.1, v.0 * 100))
        #if DEBUG
        if v.0 >= 0.05 { for (i, n) in ["clip", "song"].enumerated() { try? x[i].withUnsafeBytes { Data($0) }.write(to: FileManager.default.temporaryDirectory.appendingPathComponent("seam-\(name)-\(n).f32")) }; DebugLog.log("mix", "seam at \(from), \(rate)") }
        #endif
        if v.0 < 0.05, best > 0, best < 2 * reach { found(Double(best - reach) / rate) }
    }
}

final class EqSound: @unchecked Sendable {
    /// what is compared, which side of it this is, and when in this item the clip begins
    private var seams: [(Seam, Int, Double)] = []
    func compare(_ s: Seam, _ side: Int, from: Double = 0) { lock.lock(); seams = Array(seams.suffix(3)) + [(s, side, from)]; lock.unlock() }
    private let lock = NSLock()
    private var from: [Double], to: [Double]
    /// how much is the second song's, every tenth of a second
    private let shares: [Double]
    private var now: [Double]?
    private var q = [(Double, Double, Double, Double, Double)](repeating: (1, 0, 0, 0, 0), count: Eq.at.count), loud = 1.0
    private var kept = [Double](repeating: 0, count: Eq.at.count * 2 * 8)
    private var idle = 0, gliding = false
    private var rate = 48000.0, plain = false
    /// the peaks: how far they are held down now, and for how many samples yet before it lets go
    private var hold = 1.0, held = 0
    /// where (seconds, in the item) this sound ends, over Mix.blend: a song handing over to a join
    private var end: Double?, clock = 0.0
    func fade(at s: Double?) { lock.lock(); end = s; lock.unlock() }

    /// (the turning down is one more number that glides along)
    private static func all(_ b: [Double]) -> [Double] { b + [Eq.headroom(b)] }
    init(_ a: [Double], _ b: [Double]? = nil, shares: [Double] = []) { from = Self.all(a); to = Self.all(b ?? a); self.shares = shares }
    func set(_ a: [Double], _ b: [Double]? = nil) {
        let x = Self.all(a), y = Self.all(b ?? a)
        lock.lock(); from = x; to = y; lock.unlock()
    }

    #if DEBUG
    /// what comes out of here, for the tests: when (in the item), the rate and the sound
    var heard: (@Sendable (Double, Double, [Float]) -> Void)?
    #endif

    fileprivate func ready(_ f: AudioStreamBasicDescription) {
        lock.lock(); defer { lock.unlock() }
        plain = f.mFormatID != kAudioFormatLinearPCM || f.mFormatFlags & kAudioFormatFlagIsFloat == 0 || f.mBitsPerChannel != 32
        if f.mSampleRate > 0, f.mSampleRate != rate { rate = f.mSampleRate; tune() }
    }
    private func tune() {
        guard let now else { return }
        for i in q.indices { q[i] = Eq.filter(i, now[i], rate: rate) }
        loud = pow(10, now[q.count] / 20)
    }
    fileprivate func run(_ list: UnsafeMutableAudioBufferListPointer, _ frames: Int, at t: Double) {
        lock.lock(); defer { lock.unlock() }
        guard !plain, frames > 0 else { return }
        let t = t.isFinite ? t : clock
        clock = t + Double(frames) / rate
        if !seams.isEmpty, let b = list.first, let p = b.mData?.assumingMemoryBound(to: Float.self) { for s in seams { s.0.add(s.1, p, max(1, Int(b.mNumberChannels)), frames, t - s.2, rate) } }
        #if DEBUG
        defer { if let heard, let b = list.first, let p = b.mData?.assumingMemoryBound(to: Float.self) { let w = max(1, Int(b.mNumberChannels)); heard(t, rate, (0..<frames).map { p[$0 * w] }) } }
        #endif
        defer { if let end, clock > end { close(list, frames, from: t, end) } }
        var done = 0
        while done < frames {
            let n = min(gliding ? 32 : 128, frames - done), n0 = now, loud0 = loud
            var k = 0.0
            if !shares.isEmpty { k = shares[min(shares.count - 1, max(0, Int((t + Double(done) / rate) * 10)))] }
            // (a change glides in over about a tenth of a second: at once, it clicked)
            let step = min(1, Double(n) / rate / 0.1)
            var next = n0 ?? self.from, moved = n0 == nil
            for i in next.indices {
                let want = self.from[i] + (to[i] - self.from[i]) * k, d = want - next[i]
                if d == 0 { continue }
                next[i] = n0 == nil || abs(d) < 0.005 ? want : next[i] + d * step; moved = true
            }
            gliding = moved
            if moved { now = next; tune(); idle = 0 }
            let from = n0 == nil ? loud : loud0, up = (loud - from) / Double(n)
            // flat: the sound is left exactly as it is, once what the filters still hold has died away
            if !moved, next.allSatisfy({ $0 == 0 }) { if idle > 8192 { hold = 1; done += n; continue }; idle += n }
            var ch = 0
            for b in list {
                let wide = max(1, Int(b.mNumberChannels))
                guard let p = b.mData?.assumingMemoryBound(to: Float.self) else { continue }
                for c in 0..<wide where ch < 8 {
                    for i in 0..<n {
                        var x = Double(p[(done + i) * wide + c]) * (from + up * Double(i + 1))
                        for j in 0..<q.count {
                            let z = (ch * q.count + j) * 2, y = q[j].0 * x + kept[z]
                            kept[z] = q[j].1 * x - q[j].3 * y + kept[z + 1]; kept[z + 1] = q[j].2 * x - q[j].4 * y
                            x = y
                        }
                        p[(done + i) * wide + c] = Float(x)
                    }
                    ch += 1
                }
            }
            for i in kept.indices where abs(kept[i]) < 1e-15 { kept[i] = 0 }
            peaks(list, done, n)
            done += n
        }
    }
    /// What bands turned up make too loud is held down at once, all channels alike, and let go again slowly.
    private func peaks(_ list: UnsafeMutableAudioBufferListPointer, _ at: Int, _ n: Int) {
        let most = 0.985, back = 1 / (rate * 0.15)
        for i in at..<(at + n) {
            var top = 0.0
            for b in list { let w = max(1, Int(b.mNumberChannels)); if let p = b.mData?.assumingMemoryBound(to: Float.self) { for c in 0..<w { top = max(top, Double(abs(p[i * w + c]))) } } }
            if top * hold > most { hold = most / top; held = Int(rate * 0.0125) } else if held > 0 { held -= 1 } else if hold < 1 { hold = min(1, hold + (1.0001 - hold) * back) }
            if hold < 1 { for b in list { let w = max(1, Int(b.mNumberChannels)); if let p = b.mData?.assumingMemoryBound(to: Float.self) { for c in 0..<w { p[i * w + c] *= Float(hold) } } } }
        }
    }
    private func close(_ list: UnsafeMutableAudioBufferListPointer, _ frames: Int, from t: Double, _ end: Double) {
        for b in list {
            let w = max(1, Int(b.mNumberChannels))
            guard let p = b.mData?.assumingMemoryBound(to: Float.self) else { continue }
            for i in max(0, Int((end - t) * rate))..<frames { let k = Float(max(0, min(1, 1 - (t + Double(i) / rate - end) / Mix.blend))); for c in 0..<w { p[i * w + c] *= k } }
        }
    }

    /// A tap that runs a track's sound through here (a new one for every mix it is put in; what the filters hold goes on).
    func tap() -> MTAudioProcessingTap? {
        var c = MTAudioProcessingTapCallbacks(version: kMTAudioProcessingTapCallbacksVersion_0, clientInfo: Unmanaged.passRetained(self).toOpaque(),
            init: { _, info, out in out.pointee = info },
            finalize: { Unmanaged<EqSound>.fromOpaque(MTAudioProcessingTapGetStorage($0)).release() },
            prepare: { t, _, f in Unmanaged<EqSound>.fromOpaque(MTAudioProcessingTapGetStorage(t)).takeUnretainedValue().ready(f.pointee) },
            unprepare: nil,
            process: { t, n, _, list, got, flags in
                var r = CMTimeRange.invalid
                guard MTAudioProcessingTapGetSourceAudio(t, n, list, flags, &r, got) == noErr else { got.pointee = 0; return }
                Unmanaged<EqSound>.fromOpaque(MTAudioProcessingTapGetStorage(t)).takeUnretainedValue().run(UnsafeMutableAudioBufferListPointer(list), got.pointee, at: r.start.seconds)
            })
        var t: MTAudioProcessingTap?
        guard MTAudioProcessingTapCreate(kCFAllocatorDefault, &c, kMTAudioProcessingTapCreationFlag_PreEffects, &t) == noErr else { return nil }
        return t
    }
}

/// How a plain song's item sounds: its equaliser, and its fade where it hands over to a join. Both are there from the song's start, flat
/// and without an end: put in while it plays, the sound stops for 0.4 s (measured).
@MainActor final class ItemSound {
    let eq: EqSound, mix: AVAudioMix
    init(_ t: AVAssetTrack, _ bands: [Double]) {
        eq = EqSound(bands)
        let m = AVMutableAudioMix(), p = AVMutableAudioMixInputParameters(track: t)
        p.audioTapProcessor = eq.tap(); m.inputParameters = [p]; mix = m
    }
}
