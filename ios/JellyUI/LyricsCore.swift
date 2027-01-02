import Foundation
import CoreMedia

// Port of the app's lyrics-core.ts: lines, lead times, break rows (three dots), and the current-line search.

struct LyricWord: Decodable, Hashable {
    var t: Double
    var e: Double?
    var w: String
    /// a word sung in syllables: where each piece starts in the text (in characters) and when it is sung (the web's data-pt)
    var pt: [LyricPiece]? = nil
}

struct LyricPiece: Decodable, Hashable {
    var c: Int
    var t: Double
    var e: Double
}

struct LyricLine: Identifiable, Hashable {
    let id = UUID()
    var text: String
    var t: Double?
    var e: Double?
    var words: [LyricWord]?
    var back: [LyricWord]?
    var brk = false
    var lead: Double?
    var until: Double?
}

enum Lyr {
    static let lead = 0.25
    static let leadWords = 0.65
    static let brkMin = 7.0
    static let scrollLead = 0.85
    static let ahead = 0.125 // (0.025 until 22 Dec 2026: 0.1 s earlier, on trial)
    static let activeLead = 0.65

    static func capFirst(_ s: String) -> String {
        guard let i = s.firstIndex(where: { $0.isLetter || $0.isNumber }) else { return s }
        let c = s[i]
        guard c.isLowercase else { return s }
        return String(s[..<i]) + c.uppercased() + String(s[s.index(after: i)...])
    }

    static func lineEnd(_ l: LyricLine, next: Double?) -> Double {
        let t = l.t ?? 0
        var e = l.words?.last?.e
        if e == nil || !(e! > t) { e = t + 3 }
        if let n = next { return min(e!, n) }
        return e!
    }

    /// From the plugin's parsed .ttml
    struct TtmlLine: Decodable {
        var text: String?
        var t: Double?
        var e: Double?
        var words: [LyricWord]?
        var back: [LyricWord]?
    }

    static func fromTtml(_ lines: [TtmlLine]) -> [LyricLine] {
        lines.map { l in
            let words = (l.words?.isEmpty ?? true) ? nil : l.words.map(Lyr.joinSyllables)
            let back: [LyricWord]? = words != nil && !(l.back?.isEmpty ?? true)
                ? Lyr.joinSyllables(Lyr.capitalFirst(l.back!.map { LyricWord(t: $0.t, e: $0.e, w: $0.w.replacingOccurrences(of: "(", with: "").replacingOccurrences(of: ")", with: "")) }))
                : nil
            // backing vocals sung before the line's own words: the line starts with them, so they fill as they are sung
            // (they waited, unlit, until the main words made the line current)
            var start = l.t
            if let b = back?.first?.t, let s0 = start, b < s0 { start = b }
            return LyricLine(text: l.text ?? "", t: start, e: l.e, words: words, back: back)
        }
    }

    /// From Jellyfin's own lyrics (Start in 100 ns ticks; absent for plain lyrics)
    static func fromJellyfin(_ json: Any?) -> [LyricLine] {
        guard let o = json as? [String: Any], let ls = o["Lyrics"] as? [[String: Any]] else { return [] }
        return ls.compactMap { l in
            guard let text = l["Text"] as? String else { return nil }
            let start = (l["Start"] as? NSNumber)?.doubleValue
            return LyricLine(text: text, t: start.map { $0 / 1e7 })
        }
    }

    static func prep(_ input: [LyricLine], duration: Double) -> [LyricLine] {
        var lyr = input.map { l -> LyricLine in
            var m = l
            m.text = capFirst(l.text)
            if var w = m.words, !w.isEmpty { w[0].w = capFirst(w[0].w); m.words = w }
            return m
        }
        guard lyr.contains(where: { $0.t != nil }) else { return lyr }
        // timed lyrics often carry an empty timestamped line that only marks where the line before it ends: it was drawn
        // as a blank row a whole line tall (a gap with nothing in it). Dropped; a real long silence still gets its dots,
        // from the time between the lines either side.
        lyr = lyr.filter { !$0.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || !($0.words ?? []).isEmpty }
        if lyr.allSatisfy({ $0.t != nil }) { lyr.sort { ($0.t ?? 0) < ($1.t ?? 0) } } // stable enough for timed lyrics
        var out: [LyricLine] = []
        var prev: LyricLine?
        for var l in lyr {
            if let p = prev, let lt = l.t, p.t != nil {
                let pe = lineEnd(p, next: lt)
                let gap = lt - pe
                if l.words != nil { l.lead = max(0.05, min(leadWords, gap - 0.05)) }
                if gap >= brkMin {
                    out.append(LyricLine(text: "", t: pe + 1, e: lt, brk: true, lead: 0, until: lt - (l.lead ?? lead)))
                }
            } else if let lt = l.t {
                if l.words != nil { l.lead = min(leadWords, max(0.05, lt - 0.3)) }
                if lt >= brkMin {
                    out.append(LyricLine(text: "", t: 0.5, e: lt, brk: true, lead: 0, until: lt - (l.lead ?? lead)))
                }
            }
            out.append(l)
            if l.t != nil { prev = l }
        }
        if let p = prev, duration > 0 {
            let le = lineEnd(p, next: nil)
            if duration - le >= brkMin {
                out.append(LyricLine(text: "", t: le + 1, e: duration, brk: true, lead: 0, until: duration - 0.5))
            }
        }
        return out
    }

    /// the moment a line becomes the current one
    static func activeStart(_ l: LyricLine) -> Double {
        guard let t = l.t else { return 1e9 }
        if l.words != nil { return t - min(activeLead, l.lead ?? activeLead) }
        return t - (l.lead ?? lead)
    }

    /// the slide to a line starts this early
    static func scrollStart(_ l: LyricLine) -> Double {
        guard let t = l.t else { return 1e9 }
        let ld = l.words != nil ? max(l.lead ?? 0, scrollLead) : (l.lead ?? (l.words != nil ? leadWords : lead))
        return t - ld
    }

    static func monotone(_ raw: [Double]) -> [Double] {
        var a: [Double] = []
        var hi = -Double.infinity
        for s in raw {
            if s == 1e9 { a.append(1e9) } else { hi = max(hi, s); a.append(hi) }
        }
        var nxt = 1e9
        var i = a.count - 1
        while i >= 0 {
            if raw[i] == 1e9 { a[i] = nxt } else { nxt = a[i] }
            i -= 1
        }
        return a
    }

    static func activeStarts(_ lines: [LyricLine]) -> [Double] { monotone(lines.map(activeStart)) }
    static func scrollStarts(_ lines: [LyricLine]) -> [Double] { monotone(lines.map(scrollStart)) }

    /// index of the last line whose start <= t, or -1
    static func indexAt(_ starts: [Double], _ t: Double) -> Int {
        var lo = 0, hi = starts.count - 1, idx = -1
        while lo <= hi {
            let mid = (lo + hi) / 2
            if starts[mid] <= t { idx = mid; lo = mid + 1 } else { hi = mid - 1 }
        }
        return idx
    }

    /// A bar that goes round in a join: the lines it is sung over, first and last. The two are lit and nothing moves until it ends.
    /// `starts`: when each line is sung (not when it is lit, which is earlier).
    static func held(_ starts: [Double], _ ends: [Double], from: Double, to: Double) -> (first: Int, last: Int)? {
        let last = indexAt(starts, to - 0.05)
        guard last >= 0 else { return nil }
        var first = max(0, min(last, indexAt(starts, from + 0.05)))
        if first > 0, ends.indices.contains(first - 1), ends[first - 1] > from + 0.1 { first -= 1 } // (its last words are in the bar)
        return (max(first, last - 2), last)
    }

    static func progress(_ w: LyricWord, _ t: Double) -> Double {
        let e = (w.e ?? 0) > w.t ? w.e! : w.t + 0.25
        if t <= w.t { return 0 }
        if t >= e { return 1 }
        return (t - w.t) / (e - w.t)
    }
}

// MARK: - Loading

/// The loaded lyrics, readable on the main thread at once: a skip shows the next song's lines in the same frame (they are loaded ahead).
@MainActor
enum LyricsMemo { static var map: [String: [LyricLine]] = [:] }

extension Notification.Name {
    /// a song's lyrics changed after they were shown (the server re-timed them): `object` is the song's id
    static let lyricsChanged = Notification.Name("lyricsChanged")
}

/// Whether a song has lyrics, as the server says it: on the song itself (`HasLyrics`), then in its live messages.
enum LyricsKnown {
    private static let lock = NSLock()
    private static var told: [String: Bool] = [:]
    private static var fresh: Set<String> = []

    static func tell(_ id: String, _ has: Bool) { lock.withLock { told[Scores.norm(id)] = has } }
    /// filed during this run: its "false" can still mean "being looked up", until a live message settles it
    static func filing(_ id: String) { _ = lock.withLock { fresh.insert(Scores.norm(id)) } }
    /// Nothing to show and nothing on its way: no request, no "Loading lyrics".
    static func none(_ it: Item) -> Bool {
        let id = Scores.norm(it.id)
        return lock.withLock { if let t = told[id] { return !t }; return it.hasLyrics == false && !fresh.contains(id) }
    }
}

actor LyricsStore {
    static let shared = LyricsStore()
    private var done: [String: [LyricLine]] = [:]
    private var none: [String: Date] = [:]
    private var running: [String: Task<[LyricLine]?, Never>] = [:]
    private var failures: [String: Bool] = [:]
    /// when each song was last checked with the server (its lyrics version), this run of the app
    private var checked: [String: Date] = [:]
    private var lastSync: Date?

    func cached(_ id: String) -> [LyricLine]? { done[id] }
    func markFailed(_ id: String) { failures[id] = true }
    func didFail(_ id: String) -> Bool { failures[id] == true }

    /// As load, without the remembered "no lyrics": for a song the server is still filing, whose lyrics may have just arrived.
    func loadFresh(_ it: Item) async -> [LyricLine]? {
        if done[it.id] == nil { none[it.id] = nil; checked[it.id] = nil }
        return await load(it)
    }

    /// The server said it live: a song's lyrics are there or changed (asked for again), or there are none.
    func told(_ id: String, _ has: Bool) async {
        none[id] = nil; checked[id] = nil
        if has { return }
        done[id] = nil
        LyricsDisk.remove(id)
        await MainActor.run { LyricsMemo.map[id] = [] }
    }

    func load(_ it: Item) async -> [LyricLine]? {
        if let c = done[it.id] { recheck(it); return c }
        // (one with lyrics kept on the phone still shows them, and asks: the song in hand may be an old copy)
        if LyricsKnown.none(it), LyricsDisk.read(it.id) == nil { return nil }
        if let at = none[it.id], Date().timeIntervalSince(at) < 1800 { return nil }
        failures[it.id] = nil
        if let t = running[it.id] { return await t.value }
        let t = Task<[LyricLine]?, Never> { await self.fetch(it) }
        running[it.id] = t
        let r = await t.value
        running[it.id] = nil
        await keep(it.id, r)
        return r
    }

    private func keep(_ id: String, _ r: [LyricLine]?) async {
        if let r {
            done[id] = r
            none[id] = nil
            await MainActor.run { LyricsMemo.map[id] = r; if LyricsMemo.map.count > 60, let k = LyricsMemo.map.keys.first(where: { $0 != id }) { LyricsMemo.map[k] = nil } }
            if done.count > 40, let k = done.keys.first(where: { $0 != id }) { done[k] = nil }
        } else if failures[id] != true {
            done[id] = nil
            none[id] = Date() // a clean "no lyrics" answer is remembered; a failed request is not
            await MainActor.run { LyricsMemo.map[id] = [] }
        }
    }

    /// A song shown from what was kept asks the server whether its timings changed (a 304 when they haven't), at most every
    /// 5 minutes; if they did, the new lines replace the old ones on screen.
    private func recheck(_ it: Item) {
        if let at = checked[it.id], Date().timeIntervalSince(at) < 300 { return }
        checked[it.id] = Date()
        Task {
            let before = LyricsDisk.version(it.id)
            guard let r = await Self.fromServer(it, saved: LyricsDisk.read(it.id)), r.changed else { return }
            await keep(it.id, r.lines)
            if LyricsDisk.version(it.id) != before {
                let id = it.id
                await MainActor.run { NotificationCenter.default.post(name: .lyricsChanged, object: id) }
            }
        }
    }

    /// The lyrics kept on the phone for a song, read and parsed now (a few ms): for the full screen's first frame.
    static func savedLines(_ it: Item) -> [LyricLine]? {
        guard let s = LyricsDisk.read(it.id), s.blocked != true, let d = s.data else { return nil }
        return parse(d, ttml: s.ttml, duration: it.seconds)
    }

    private struct TtmlResp: Decodable { var blocked: Bool?; var version: String?; var lines: [Lyr.TtmlLine]? }

    /// The server's answer turned into lines (`ttml`: the word-timed file; otherwise Jellyfin's own lyrics).
    private static func parse(_ d: Data, ttml: Bool, duration: Double) -> [LyricLine]? {
        if ttml {
            guard let r = try? jellyDecoder.decode(TtmlResp.self, from: d), r.blocked != true, let ls = r.lines, !ls.isEmpty else { return nil }
            return Lyr.prep(Lyr.fromTtml(ls), duration: duration)
        }
        guard let j = try? JSONSerialization.jsonObject(with: d) else { return nil }
        let ls = Lyr.fromJellyfin(j)
        return ls.isEmpty ? nil : Lyr.prep(ls, duration: duration)
    }

    private func fetch(_ it: Item) async -> [LyricLine]? {
        let duration = it.seconds
        let saved = LyricsDisk.read(it.id)
        // the server said this song's lyric file belongs to another song
        if saved?.blocked == true, let at = checked[it.id], Date().timeIntervalSince(at) < 300 { return nil }
        // kept on the phone from an earlier play: shown at once (offline too), then checked with the server behind it
        if let s = saved, let d = s.data, let ls = Self.parse(d, ttml: s.ttml, duration: duration) {
            recheck(it)
            return ls
        }
        checked[it.id] = Date()
        guard let r = await Self.fromServer(it, saved: saved) else {
            if saved?.blocked == true { return nil }
            markFailed(it.id)
            return nil
        }
        return r.lines
    }

    enum Words { case same, new(Data, String), blocked, none, failed }

    /// GET /Monarth/Ttml/{id}, sending the version kept on the phone: 304 when it is still current.
    private static func words(_ id: String, have: String?) async -> Words {
        guard let u = Api.url("/Monarth/Ttml/\(id)") else { return .failed }
        var r = URLRequest(url: u)
        r.cachePolicy = .reloadIgnoringLocalCacheData
        r.setValue(Session.shared.authHeader(), forHTTPHeaderField: "Authorization")
        if let have, have.hasPrefix("w-") { r.setValue("\"\(have)\"", forHTTPHeaderField: "If-None-Match") }
        guard let (d, resp) = try? await Api.session.data(for: r), let h = resp as? HTTPURLResponse else { return .failed }
        // who the lyrics came from, when the server knows (said with every answer, so that the ones kept here get it too)
        if [200, 304, 404].contains(h.statusCode) {
            let by = h.value(forHTTPHeaderField: "X-Lyrics-Provider")?.trimmingCharacters(in: .whitespaces) ?? ""
            LyricsDisk.credit(id, by)
        }
        switch h.statusCode {
        case 304: return .same
        case 404: return .none
        case 200:
            guard let b = try? jellyDecoder.decode(TtmlResp.self, from: d) else { return .failed }
            if b.blocked == true { return .blocked }
            guard let ls = b.lines, !ls.isEmpty else { return .none }
            let tag = (h.value(forHTTPHeaderField: "X-Lyrics-Version") ?? h.value(forHTTPHeaderField: "ETag")?.trimmingCharacters(in: CharacterSet(charactersIn: "\"W/")))
            return .new(d, b.version ?? tag ?? "w-unknown")
        default: return .failed
        }
    }

    /// Asks the server and keeps its answer on the phone with its version. nil when the server couldn't be reached
    /// (what was kept is then used as it is). `changed` says whether what is kept changed.
    private static func fromServer(_ it: Item, saved: LyricsDisk.Saved?) async -> (lines: [LyricLine]?, changed: Bool)? {
        let r = await answer(it, saved: saved), by = LyricsDisk.provider(it.id)
        await MainActor.run { if LyricCredit.shared.by[it.id] != by { LyricCredit.shared.by[it.id] = by; DebugLog.log("lyrics", "by \(by.isEmpty ? "nobody known" : by)") } }
        return r
    }
    private static func answer(_ it: Item, saved: LyricsDisk.Saved?) async -> (lines: [LyricLine]?, changed: Bool)? {
        let duration = it.seconds
        switch await words(it.id, have: saved?.version) {
        case .failed:
            return nil
        case .same:
            if let s = saved, let d = s.data { return (parse(d, ttml: s.ttml, duration: duration), false) }
            return nil
        case .new(let d, let v):
            LyricsDisk.write(it.id, d, ttml: true, version: v)
            return (parse(d, ttml: true, duration: duration), true)
        case .blocked:
            LyricsDisk.block(it.id)
            return (nil, saved?.blocked != true)
        case .none:
            // no word timings (yet): Jellyfin's line lyrics, kept as "none" so the next play asks again
            if let s = saved, !s.ttml, s.version == "none", let d = s.data { return (parse(d, ttml: false, duration: duration), false) }
            guard let u = Api.url("/Audio/\(it.id)/Lyrics") else { return nil }
            var r = URLRequest(url: u)
            r.cachePolicy = .reloadIgnoringLocalCacheData
            r.setValue(Session.shared.authHeader(), forHTTPHeaderField: "Authorization")
            guard let (d, resp) = try? await Api.session.data(for: r), let code = (resp as? HTTPURLResponse)?.statusCode else { return nil }
            if code == 200, let ls = parse(d, ttml: false, duration: duration) {
                LyricsDisk.write(it.id, d, ttml: false, version: "none")
                return (ls, true)
            }
            guard code == 404 || code == 200 else { return nil }
            LyricsDisk.remove(it.id)
            return (nil, saved?.data != nil)
        }
    }

    /// Checks every song kept on the phone in one go (POST /Monarth/LyricVersions) and fetches again only those whose
    /// version changed, or that were kept without word timings and now have them. At most every 30 minutes.
    func syncSaved() async {
        if let l = lastSync, Date().timeIntervalSince(l) < 1800 { return }
        lastSync = Date()
        let mine = LyricsDisk.allVersions()
        guard !mine.isEmpty else { return }
        let norm = { (s: String) in s.replacingOccurrences(of: "-", with: "").lowercased() }
        var stale: [String] = []
        let ids = Array(mine.keys)
        for start in stride(from: 0, to: ids.count, by: 500) {
            let part = Array(ids[start..<min(start + 500, ids.count)])
            guard let d = try? await Api.request("/Monarth/LyricVersions", method: "POST", body: ["ids": part], quiet: true),
                  let server = (try? JSONSerialization.jsonObject(with: d)) as? [String: String] else { return }
            for id in part {
                guard let v = server[norm(id)] else { continue }
                if v != (mine[id] ?? nil) { stale.append(id) }
            }
        }
        for id in stale {
            let it = Item(id: id, type: "Audio")
            guard let r = await Self.fromServer(it, saved: LyricsDisk.read(id)) else { continue }
            checked[id] = Date()
            if r.changed, done[id] != nil || none[id] != nil {
                // shown this run with the old timings: put the new ones up (a song kept only on disk is read when played)
                done[id] = nil; none[id] = nil
                await MainActor.run { LyricsMemo.map[id] = nil }
                await MainActor.run { NotificationCenter.default.post(name: .lyricsChanged, object: id) }
            }
        }
    }
}

/// Who the lyrics came from, by song: for the name over the player's bar.
@MainActor @Observable final class LyricCredit {
    static let shared = LyricCredit()
    /// "" for a song whose lyrics come from nobody known
    fileprivate(set) var by: [String: String] = [:]
    func load(_ id: String) { if by[id] == nil { by[id] = LyricsDisk.provider(id) } }
}

/// Lyrics kept on the phone (the server's answer as it came) with their version, so a song played before shows its lyrics at
/// once, offline too. They live in Caches: the system may clear them when the phone is short of space, and they are fetched again.
enum LyricsDisk {
    struct Saved {
        var data: Data?
        var ttml: Bool
        /// "w-…" (word timings), "none" (line lyrics only), "blocked", or nil for a copy kept before versions existed
        var version: String?
        var blocked: Bool { version == "blocked" }
    }

    private static let dir: URL = {
        let d = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("Lyrics", isDirectory: true)
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }()
    private static func file(_ id: String, ttml: Bool) -> URL { dir.appendingPathComponent(id + (ttml ? ".ttml.json" : ".jf.json")) }
    private static func vfile(_ id: String) -> URL { dir.appendingPathComponent(id + ".v") }
    private static func pfile(_ id: String) -> URL { dir.appendingPathComponent(id + ".p") }

    /// who a song's lyrics came from ("" for not known): Monarth where its server timed the words, whoever wrote them down
    /// (an uploaded file may have brought its own timing)
    static func provider(_ id: String) -> String {
        let by = (try? String(contentsOf: pfile(id), encoding: .utf8)) ?? ""
        return by != "Uploaded" && version(id)?.hasPrefix("w-") == true ? "Monarth" : by
    }
    static func credit(_ id: String, _ by: String) {
        if by.isEmpty { try? FileManager.default.removeItem(at: pfile(id)) } else { try? by.write(to: pfile(id), atomically: true, encoding: .utf8) }
    }

    static func size() -> Int64 { Disk.size(dir) }
    static func clear() { Disk.empty(dir) }

    static func version(_ id: String) -> String? {
        (try? String(contentsOf: vfile(id), encoding: .utf8))?.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    static func read(_ id: String) -> Saved? {
        let v = version(id)
        if v == "blocked" { return Saved(data: nil, ttml: false, version: v) }
        if let d = try? Data(contentsOf: file(id, ttml: true)) { return Saved(data: d, ttml: true, version: v) }
        if let d = try? Data(contentsOf: file(id, ttml: false)) { return Saved(data: d, ttml: false, version: v) }
        return nil
    }
    static func write(_ id: String, _ d: Data, ttml: Bool, version: String) {
        try? d.write(to: file(id, ttml: ttml), options: .atomic)
        try? FileManager.default.removeItem(at: file(id, ttml: !ttml))
        try? version.write(to: vfile(id), atomically: true, encoding: .utf8)
    }
    static func block(_ id: String) {
        remove(id)
        try? "blocked".write(to: vfile(id), atomically: true, encoding: .utf8)
    }
    static func remove(_ id: String) {
        for u in [file(id, ttml: true), file(id, ttml: false), vfile(id), pfile(id)] { try? FileManager.default.removeItem(at: u) }
    }
    /// every song with something kept, and its version (nil for a copy from before versions)
    static func allVersions() -> [String: String?] {
        guard let names = try? FileManager.default.contentsOfDirectory(atPath: dir.path) else { return [:] }
        var out: [String: String?] = [:]
        for n in names {
            guard let dot = n.firstIndex(of: "."), !n.hasSuffix(".p") else { continue }
            let id = String(n[..<dot])
            if out[id] == nil { out[id] = .some(version(id)) }
        }
        return out
    }
}


extension Lyr {
    /// the first letter of a line's first word made upper case (backing lines often start lower case)
    static func capitalFirst(_ ws: [LyricWord]) -> [LyricWord] {
        guard var w = ws.first(where: { $0.w.contains { $0.isLetter } }), let k = ws.firstIndex(of: w),
              let i = w.w.firstIndex(where: { $0.isLetter }) else { return ws }
        var out = ws
        w.w.replaceSubrange(i...i, with: String(w.w[i]).uppercased())
        out[k] = w
        return out
    }
}

extension Lyr {
    /// The web's wordGroups: the pieces of one word (sung in syllables, no space between them) become one word, from the first
    /// piece's start to the last one's end, with the pieces' places and times kept. Its fill is then one sweep and it rises once,
    /// instead of starting over (and hopping) at every syllable. A piece ending in a space or a dash ends a word.
    static func joinSyllables(_ ws: [LyricWord]) -> [LyricWord] {
        let n = ws.count
        guard n > 1, ws.dropLast().contains(where: { $0.w.last?.isWhitespace == true }) else { return ws } // (a line with no spaces, Chinese say: left as it is)
        func ends(_ k: Int) -> Bool {
            guard k < n - 1, let c = ws[k].w.last else { return true }
            return c.isWhitespace || "-\u{2010}\u{2011}\u{2012}\u{2013}\u{2014}".contains(c)
        }
        var out: [LyricWord] = []
        var i = 0
        while i < n {
            var j = i
            while !ends(j) { j += 1 }
            if j > i && j - i < 8 {
                var text = "", pt: [LyricPiece] = []
                for k in i...j {
                    pt.append(LyricPiece(c: text.count, t: ws[k].t, e: ws[k].e ?? (ws[k].t + 0.25)))
                    text += ws[k].w
                }
                out.append(LyricWord(t: ws[i].t, e: ws[j].e ?? pt.last!.e, w: text, pt: pt))
            } else {
                out.append(contentsOf: ws[i...j])
            }
            i = j + 1
        }
        return out
    }
}

// MARK: - Live connection (docs/live-socket-prompt.md)

/// One WebSocket to the server's `/Monarth/Live` while the app is open: the server says the moment a song's lyrics are ready or
/// change, or an online song is saved, so nothing waits on the next poll. Until the server has it (a 404), this stays off until
/// the app is next opened, and the polling it would replace carries on as before.
@MainActor
final class ServerClock {
    static let shared = ServerClock()
    /// this phone's own clock, in ms: the one the sound goes by, which is never set
    nonisolated static func host() -> Double { CMClockGetTime(CMClockGetHostTimeClock()).seconds * 1000 }
    /// what to add to it for the server's time; nil: not known yet
    private(set) var offset: Double?
    private var got: [(at: Double, trip: Double, off: Double)] = []
    private var told = 0.0
    private var task: Task<Void, Never>?
    var now: Double? { offset.map { Self.host() + $0 } }
    /// answers take so long that this phone can't tell the server's time well
    var slow: Bool {
        guard got.count >= 12 else { return false }
        let t = got.suffix(24).map(\.trip).sorted()
        return t[0] > 160 || t[t.count / 2] > 500
    }

    /// Asks a dozen times, then a few times every ten seconds, until `stop`: over mobile data most answers are slow one way, and only
    /// the odd quick one tells the time well.
    func start() {
        task?.cancel()
        task = Task {
            while !Task.isCancelled {
                // (close together: the first one wakes a sleeping mobile radio, which holds it up on its way out only, and the rest go straight through)
                for i in 0..<(got.count < 24 ? 24 : 8) { LiveSocket.shared.askTime(); try? await Task.sleep(for: .milliseconds(i % 8 == 7 ? 150 : 12)) }
                try? await Task.sleep(for: .seconds(got.isEmpty ? 1 : 10))
                if let g = got.min(by: { $0.trip < $1.trip }), Self.host() - told > 30_000 { told = Self.host(); DebugLog.log("together", String(format: "clock: quickest answer %.0f ms, usual %.0f", g.trip, got.map(\.trip).sorted()[got.count / 2])) }
            }
        }
    }
    func stop() { task?.cancel(); task = nil; got = []; offset = nil }
    /// another network, or back from sleep: what was measured before no longer counts
    func again() { guard task != nil else { return }; got = []; start() }

    /// The answers that were quickest on their way say it best: the middle one of the three quickest of the last minutes.
    func take(_ sent: Double, _ came: Double, _ left: Double, _ back: Double) {
        guard task != nil, back >= sent else { return }
        got = got.filter { back - $0.at < 400_000 }
        got.append((back, (back - sent) - (left - came), ((came - sent) + (left - back)) / 2))
        let best = got.sorted { $0.trip < $1.trip }.prefix(3).map(\.off).sorted()
        // (not by the first answers alone: over mobile data they are the slowest, and everything started from them was off)
        if offset != nil || got.count >= 12 || back - got[0].at > 2500 { offset = best[best.count / 2] }
    }
}

/// The server's live connection.
@MainActor
final class LiveSocket {
    static let shared = LiveSocket()
    private(set) var connected = false
    private var task: URLSessionWebSocketTask?
    private var pinger: Task<Void, Never>?
    private var retry: Task<Void, Never>?
    private var backoff: Double = 2
    private var off = false // the server has no live connection (404): not asked again until the app is next opened
    private var wanted = false

    func start() {
        wanted = true
        off = false
        if task == nil { connect() }
    }

    func stop() {
        wanted = false
        retry?.cancel(); retry = nil
        close()
    }

    private func close() {
        pinger?.cancel(); pinger = nil
        task?.cancel(with: .goingAway, reason: nil); task = nil
        connected = false
    }

    private func connect() {
        guard wanted, !off, Session.shared.isSignedIn, let token = Session.shared.token,
              var c = URLComponents(string: Session.shared.server) else { return }
        c.scheme = c.scheme == "https" ? "wss" : "ws"
        c.path = (c.path.hasSuffix("/") ? String(c.path.dropLast()) : c.path) + "/Monarth/Live"
        c.queryItems = [URLQueryItem(name: "api_key", value: token), URLQueryItem(name: "deviceId", value: Session.shared.deviceId)]
        guard let url = c.url else { return }
        var req = URLRequest(url: url)
        req.setValue(Session.shared.authHeader(), forHTTPHeaderField: "Authorization")
        let t = URLSession.shared.webSocketTask(with: req)
        task = t
        t.resume()
        receive(t)
        pinger = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 25_000_000_000)
                guard let self, self.task === t else { return }
                t.sendPing { _ in }
            }
        }
    }

    private func receive(_ t: URLSessionWebSocketTask) {
        t.receive { [weak self] result in
            let got = ServerClock.host() // (the clock's answers are timed here, before anything else waits its turn)
            Task { @MainActor in
                guard let self, self.task === t else { return }
                switch result {
                case .success(let m):
                    if case .string(let s) = m { self.handle(s, got) } else if case .data(let d) = m, let s = String(data: d, encoding: .utf8) { self.handle(s, got) }
                    self.receive(t)
                case .failure:
                    let code = (t.response as? HTTPURLResponse)?.statusCode
                    DebugLog.log("live", "closed \(code.map(String.init) ?? "")"); DebugLog.flush()
                    self.close()
                    if code == 404 { self.off = true; return } // no live connection on this server yet
                    self.scheduleRetry()
                }
            }
        }
    }

    private func scheduleRetry() {
        guard wanted, !off else { return }
        let wait = backoff
        backoff = min(60, backoff * 2)
        retry?.cancel()
        retry = Task { [weak self] in
            try? await Task.sleep(nanoseconds: UInt64(wait * 1_000_000_000))
            guard !Task.isCancelled, let self, self.task == nil else { return }
            self.connect()
        }
    }

    /// asks the server's clock; the answer goes to ServerClock
    func askTime() { task?.send(.string("{\"type\":\"time\",\"c\":\(ServerClock.host())}")) { _ in } }

    private func handle(_ text: String, _ got: Double) {
        struct Time: Decodable { var type: String, c: Double, `in`: Double, out: Double }
        if text.contains("\"time\""), let t = try? JSONDecoder().decode(Time.self, from: Data(text.utf8)), t.type == "time" { ServerClock.shared.take(t.c, t.in, t.out, got); return }
        struct Msg: Decodable { var type: String?; var id: String?; var MessageType: String?; var hasLyrics: Bool?; var command: Invite.Command? }
        guard let m = try? JSONDecoder().decode(Msg.self, from: Data(text.utf8)) else { return }
        // Jellyfin answers a WebSocket on any path with its own socket (it starts with ForceKeepAlive): this server has no
        // Monarth live connection yet, so it is left alone until the app is next opened
        if m.MessageType != nil, !connected { DebugLog.log("live", "jellyfin's socket, not monarth's: off"); close(); off = true; return }
        if m.type == "hello" { connected = true; ServerClock.shared.again(); Task { await Together.shared.look() }; backoff = 2; DebugLog.log("live", "connected"); DebugLog.flush(); PlayerModel.shared.recheckNoLyrics(); return }
        DebugLog.log("live", "\(m.type ?? "?") \(m.id ?? "")") // Monarth's own: from here the polling is only a fallback
        if connected, m.type == "together" { Together.shared.told(text); return }
        if connected, m.type == "invite" { if let c = m.command { Invite.shared.obey(c) }; Invite.shared.nudge(); return } // (a guest's press is done straight from here)
        guard connected, let raw = m.id else { return }
        // the app's ids are the server's 32 hex characters; with or without dashes
        let id = raw.replacingOccurrences(of: "-", with: "").lowercased()
        switch m.type {
        case "lyricsReady", "lyricsChanged", "lyricsNone":
            PlayerModel.shared.lyricsTold(id, m.hasLyrics ?? (m.type != "lyricsNone"))
        case "songSaved":
            PlayerModel.shared.serverSaved(id)
            if m.hasLyrics == true { PlayerModel.shared.lyricsTold(id, true) } // (false: they are still being looked up)
        default: break
        }
    }
}
