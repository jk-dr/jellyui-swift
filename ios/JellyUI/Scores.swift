import Foundation
import Network
import UIKit

/// Monarth song scores: what the person heard, liked, and picked, sent to POST /Monarth/Score
/// (copies the web's SC.report / SC.like / SC.interest / SC.pick and scoreSwitch).
/// Every report goes through a queue saved on the device, so it survives no signal, a failed send
/// or the app being closed, and is sent in order, once.
@MainActor
final class Scores {
    static let shared = Scores()

    // the web's defaults until GET /Monarth/ScoreSettings answers
    private(set) var minListenSec: Double = 0
    private var startDownloaded: Double = 60
    private var startLibrary: Double = 40
    private var mine: Set<String> = []
    private var loadedAt = Date.distantPast
    /// what the server makes of every song this person has heard, liked or picked (0 to 100), for the search
    private var scores: [String: Double] = [:]
    private var scoresAt = Date.distantPast
    private var boost = SearchBoost()

    /// when the person picked a song from search / tapped it directly (cleared once its play is reported)
    private var searched: [String: Date] = [:]
    private var direct: [String: Date] = [:]

    nonisolated static func norm(_ id: String) -> String { id.replacingOccurrences(of: "-", with: "").lowercased() }

    // MARK: settings and "mine"

    func refresh(force: Bool = false) {
        guard Session.shared.isSignedIn, force || Date().timeIntervalSince(loadedAt) > 600 else { return }
        loadedAt = Date()
        Task {
            if let d = try? await Api.request("/Monarth/ScoreSettings", quiet: true),
               let j = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
               let s = j["settings"] as? [String: Any] {
                if let v = s["minListenSec"] as? Double { minListenSec = v }
                if let v = s["startDownloaded"] as? Double { startDownloaded = v }
                if let v = s["startLibrary"] as? Double { startLibrary = v }
                if let v = s["searchBoost"] as? Bool { boost.on = v }
                if let v = s["searchBoostFlat"] as? Double { boost.flat = v }
                if let v = s["searchBoostPerPoint"] as? Double { boost.perPoint = v }
                if let v = s["searchBoostMax"] as? Double { boost.most = v }
                if let v = s["searchPenaltyMax"] as? Double { boost.least = v }
            }
            if let d = try? await Api.request("/YtSearch/MyDownloads", quiet: true),
               let j = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
               let ids = j["ids"] as? [String] {
                mine = Set(ids.map(Scores.norm))
            }
        }
    }

    /// the song's starting score, as the web works it out
    private func base(_ id: String) -> Double { mine.contains(Scores.norm(id)) ? startDownloaded : startLibrary }

    // MARK: search

    /// The scores, for ordering what a search finds: asked for when the search opens, at most once a minute
    /// (with no connection: the ones the server gave last time).
    func loadScores() async {
        refresh()
        guard Session.shared.isSignedIn, Date().timeIntervalSince(scoresAt) > 60 else { return }
        scoresAt = Date()
        guard let d = try? await Api.request("/Monarth/Scores", quiet: true), let j = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
              let s = j["scores"] as? [String: Any] else { scoresAt = .distantPast; return }
        scores = Dictionary(s.compactMap { k, v in (v as? Double).map { (Scores.norm(k), $0) } }, uniquingKeysWith: { a, _ in a })
    }

    /// `items` as the web's search orders them: how well the name fits what was typed, and for songs what this person makes of them.
    /// Equal ones keep their order. `slips`: the server's count of typing mistakes, by id.
    func ranked(_ items: [Item], _ query: String, slips: [String: Double] = [:]) -> [Item] {
        let all = items.map { it -> (item: Item, points: Double) in
            var p = points(it, query, slips: slips)
            if it.type == "Audio", let s = scores[Scores.norm(it.id)] { p += boost.points(gain: s - base(it.id)) }
            return (it, p)
        }
        return all.enumerated().sorted { ($0.element.points, -$0.offset) > ($1.element.points, -$1.offset) }.map(\.element.item)
    }

    /// how well `it` fits what was typed
    func points(_ it: Item, _ query: String, slips: [String: Double] = [:]) -> Double {
        let other = it.type == "Audio" || it.type == "MusicAlbum" ? it.artistLine : it.type == "Book" ? it.albumArtist ?? "" : ""
        return SearchBoost.fit(SearchScreen.loose(it.title), SearchScreen.loose(other), SearchScreen.loose(query), video: it.type == "Audio" && SearchBoost.isVideo(it.title), slips: slips[Scores.norm(it.id)])
    }

    // MARK: picks

    func markSearched(_ id: String) { searched[Scores.norm(id)] = Date() }
    func markDirect(_ id: String) { direct[Scores.norm(id)] = Date() }

    // MARK: reports

    /// A finished play: `heard` seconds actually played of a song `duration` long.
    func reportPlay(id: String, heard: Double, duration: Double) {
        let k = Scores.norm(id)
        defer { searched[k] = nil; direct[k] = nil }
        guard heard >= 0.2, heard >= minListenSec, duration > 0 else { return }
        let hour: TimeInterval = 3600
        let body: [String: Any] = [
            "id": k,
            "pct": min(1, max(0, heard / duration)),
            "sec": (heard * 10).rounded() / 10,
            "base": base(id),
            "mine": mine.contains(k),
            "searched": searched[k].map { Date().timeIntervalSince($0) < hour } ?? false,
            "direct": direct[k].map { Date().timeIntervalSince($0) < hour } ?? false,
        ]
        ScoreOutbox.shared.add(body)
    }

    /// like / unlike: `sec` is how long the song had been playing, or nil
    func like(_ id: String, _ on: Bool, sec: Double? = nil) {
        event(id, on ? "like" : "unlike", sec: on ? sec.map { ($0 * 10).rounded() / 10 } : nil)
    }

    func interest(_ id: String, _ up: Bool) { event(id, up ? "interest" : "nointerest") }

    /// this-or-that: `win` beat `lose`; no winner means neither was wanted
    func pick(win: String?, lose: [String]) {
        if let win {
            event(win, "pickwin")
            lose.forEach { event($0, "picklose") }
        } else {
            lose.forEach { event($0, "pickneither") }
        }
    }

    private func event(_ id: String, _ name: String, sec: Double? = nil) {
        let k = Scores.norm(id)
        ScoreOutbox.shared.add([
            "id": k, "pct": 0, "base": base(id), "mine": mine.contains(k), "event": name, "sec": sec ?? -1,
        ])
    }
}

/// Reports waiting to reach the server, kept in a file so nothing is lost; sent oldest first.
@MainActor
final class ScoreOutbox {
    static let shared = ScoreOutbox()

    private struct Entry: Codable {
        var uid: String
        var user: String
        var body: Data
        var at: Date
    }

    private var entries: [Entry] = []
    private var sending = false
    private var retry: Timer?
    private let monitor = NWPathMonitor()
    private let file: URL = {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.appendingPathComponent("score-outbox.json")
    }()

    private init() {
        if let d = try? Data(contentsOf: file), let e = try? JSONDecoder().decode([Entry].self, from: d) { entries = e }
        monitor.pathUpdateHandler = { path in
            if path.status == .satisfied { Task { @MainActor in ScoreOutbox.shared.flush() } }
        }
        monitor.start(queue: .global(qos: .utility))
        NotificationCenter.default.addObserver(forName: UIApplication.willEnterForegroundNotification, object: nil, queue: .main) { _ in
            Task { @MainActor in ScoreOutbox.shared.flush() }
        }
    }

    var count: Int { entries.count }

    func add(_ body: [String: Any]) {
        guard let user = Session.shared.userId, let d = try? JSONSerialization.data(withJSONObject: body) else { return }
        entries.append(Entry(uid: UUID().uuidString, user: user, body: d, at: Date()))
        if entries.count > 2000 { entries.removeFirst(entries.count - 2000) }
        save()
        DebugLog.log("score", String(data: d, encoding: .utf8) ?? "")
        flush()
    }

    private func save() {
        if let d = try? JSONEncoder().encode(entries) { try? d.write(to: file, options: .atomic) }
    }

    /// Send what is waiting, in order. Stops at the first one the server can't take yet and tries again later.
    func flush() {
        guard !sending, !entries.isEmpty, Session.shared.isSignedIn, let me = Session.shared.userId else { return }
        sending = true
        // a few seconds of background time, so a report started as the app goes away still lands
        var bg = UIBackgroundTaskIdentifier.invalid
        bg = UIApplication.shared.beginBackgroundTask(withName: "scores") {
            UIApplication.shared.endBackgroundTask(bg); bg = .invalid
        }
        Task {
            var failed = false
            // only this person's reports, oldest first (another account's wait until they sign in again)
            while let e = entries.first(where: { $0.user == me }) {
                let body = (try? JSONSerialization.jsonObject(with: e.body)) ?? [:]
                do {
                    _ = try await Api.request("/Monarth/Score", method: "POST", body: body, quiet: true)
                    drop(e.uid) // 204: saved
                } catch let err as ApiError where err.status >= 400 && err.status < 500 && ![401, 403, 408, 429].contains(err.status) {
                    DebugLog.log("score", "dropped (\(err.status))")
                    drop(e.uid) // the server will never take this one
                } catch {
                    failed = true // offline, 503 or a server error: keep it, try later
                    break
                }
            }
            sending = false
            if failed { scheduleRetry() }
            if bg != .invalid { UIApplication.shared.endBackgroundTask(bg) }
        }
    }

    private func drop(_ uid: String) {
        entries.removeAll { $0.uid == uid }
        save()
    }

    private func scheduleRetry() {
        guard retry == nil else { return }
        retry = Timer.scheduledTimer(withTimeInterval: 30, repeats: false) { _ in
            Task { @MainActor in
                ScoreOutbox.shared.retry = nil
                ScoreOutbox.shared.flush()
            }
        }
    }
}

/// The web's search points (its relevance, fuzzyRel and songBoost; the amounts are the server's ScoreSettings).
struct SearchBoost {
    var on = true, flat = 150.0, perPoint = 100.0, most = 500.0, least = 200.0

    /// what a song gains for being listened to, or loses for being skipped; `gain` is its score less the one it started with
    func points(gain: Double) -> Double {
        guard on, abs(gain) > 0.001 else { return 0 }
        return max(-least, min(most, gain > 0 ? flat + gain * perPoint : gain * perPoint))
    }

    /// `title`, `other` (its artist) and `query` as SearchScreen.loose gives them
    static func fit(_ title: String, _ other: String, _ query: String, video: Bool = false, slips: Double? = nil) -> Double {
        guard !query.isEmpty else { return 0 }
        let longer = Double(min(150, max(0, title.count - query.count)))
        var p = one(title, query)
        if !other.isEmpty { p = max(p, one(other, query) - 150) }
        if let slips { p = max(p, 560 - 140 * slips - longer) }
        return video ? p - 300 : p
    }

    private static func one(_ t: String, _ q: String) -> Double {
        let words = q.split(separator: " "), spaced = " \(t) "
        let p: Double = t == q ? 1000 : t.hasPrefix(q) ? 800 : spaced.contains(" \(q) ") ? 700
            : words.allSatisfy { spaced.contains(" \($0) ") } ? 600 : t.contains(q) ? 500 : words.allSatisfy { t.contains($0) } ? 300 : 100
        return p - Double(min(150, max(0, t.count - q.count)))
    }

    static func isVideo(_ title: String) -> Bool {
        title.range(of: #"\b(?:music|lyrics?|official|performance)\s+video\b|[(\[]\s*(?:video|mv|m/v)\s*[)\]]|\bvisuali[sz]er\b"#, options: [.regularExpression, .caseInsensitive]) != nil
    }
}
