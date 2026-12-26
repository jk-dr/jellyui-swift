package app.monarth.android

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.util.UUID
import kotlin.math.round

/** Monarth song scores: what the person heard, liked, and picked, sent to POST /Monarth/Score.
 *  Every report goes through a queue saved on the phone, so it survives no signal, a failed send or the app being closed, and is
 *  sent in order, once. Used on the main thread. */
object Scores {
    // the web's defaults until GET /Monarth/ScoreSettings answers
    var minListenSec = 0.0; private set
    private var startDownloaded = 60.0
    private var startLibrary = 40.0
    private var mine: Set<String> = emptySet()
    private var loadedAt = 0L
    /** what the server makes of every song this person has heard, liked or picked (0 to 100), for the search */
    @Volatile private var scores: Map<String, Double> = emptyMap()
    private var scoresAt = 0L
    @Volatile private var boost = SearchBoost()

    /** when the person picked a song from search / tapped it directly (cleared once its play is reported) */
    private val searched = mutableMapOf<String, Long>()
    private val direct = mutableMapOf<String, Long>()

    fun norm(id: String): String = id.replace("-", "").lowercase()

    // MARK: settings and "mine"

    fun refresh(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!Session.isSignedIn || (!force && now - loadedAt < 600_000)) return
        loadedAt = now
        App.main {
            attempt { parseJson(Api.request("/Monarth/ScoreSettings", quiet = true)) }?.let { lower(it["settings"] ?: it["Settings"]) }?.let { s ->
                s["minlistensec"].num?.let { minListenSec = it }
                s["startdownloaded"].num?.let { startDownloaded = it }
                s["startlibrary"].num?.let { startLibrary = it }
                val b = boost
                boost = SearchBoost(s["searchboost"]?.toString() != "false", s["searchboostflat"].num ?: b.flat, s["searchboostperpoint"].num ?: b.perPoint,
                    s["searchboostmax"].num ?: b.most, s["searchpenaltymax"].num ?: b.least)
            }
            attempt { parseJson(Api.request("/YtSearch/MyDownloads", quiet = true)) }?.let { j -> (j["ids"] ?: j["Ids"])?.let { l -> mine = l.list.mapNotNull { it.str }.map(::norm).toSet() } }
        }
    }
    private fun lower(e: JsonElement?): Map<String, JsonElement> = (e as? kotlinx.serialization.json.JsonObject)?.mapKeys { it.key.lowercase() } ?: emptyMap()

    /** the song's starting score, as the web works it out */
    private fun base(id: String): Double = if (norm(id) in mine) startDownloaded else startLibrary

    // MARK: search

    /** The scores, for ordering what a search finds: asked for when the search opens, at most once a minute
     *  (with no connection: the ones the server gave last time). */
    suspend fun loadScores() {
        refresh()
        val now = System.currentTimeMillis()
        if (!Session.isSignedIn || now - scoresAt < 60_000) return
        scoresAt = now
        val got = attempt { parseJson(Api.request("/Monarth/Scores", quiet = true)) }?.let { (it["scores"] ?: it["Scores"]) as? kotlinx.serialization.json.JsonObject }
        if (got == null) { scoresAt = 0; return }
        scores = got.entries.mapNotNull { (k, v) -> v.num?.let { norm(k) to it } }.toMap()
    }

    /** `items` as the web's search orders them: how well the name fits what was typed, and for songs what this person makes of them.
     *  Equal ones keep their order. `slips`: the server's count of typing mistakes, by id. */
    fun ranked(items: List<Item>, query: String, slips: Map<String, Double> = emptyMap()): List<Item> = items.map { it to
        points(it, query, slips) + if (it.type == "Audio") boost.points(scores[norm(it.id)]?.let { s -> s - base(it.id) } ?: 0.0) else 0.0
    }.sortedByDescending { it.second }.map { it.first }

    /** how well `it` fits what was typed */
    fun points(it: Item, query: String, slips: Map<String, Double> = emptyMap()): Double {
        val other = if (it.type == "Audio" || it.type == "MusicAlbum") it.artistLine else if (it.type == "Book") it.albumArtist ?: "" else ""
        return SearchBoost.fit(looseText(it.title), looseText(other), looseText(query), it.type == "Audio" && SearchBoost.isVideo(it.title), slips[norm(it.id)])
    }

    // MARK: picks

    fun markSearched(id: String) { searched[norm(id)] = System.currentTimeMillis() }
    fun markDirect(id: String) { direct[norm(id)] = System.currentTimeMillis() }

    // MARK: reports

    /** A finished play: `heard` seconds actually played of a song `duration` long. */
    fun reportPlay(id: String, heard: Double, duration: Double) {
        val k = norm(id); val now = System.currentTimeMillis(); val hour = 3_600_000L
        val s = searched.remove(k); val d = direct.remove(k)
        if (heard < 0.2 || heard < minListenSec || duration <= 0) return
        ScoreOutbox.add(mapOf(
            "id" to k, "pct" to (heard / duration).coerceIn(0.0, 1.0), "sec" to tenth(heard), "base" to base(id), "mine" to (k in mine),
            "searched" to (s != null && now - s < hour), "direct" to (d != null && now - d < hour),
        ))
    }

    /** like / unlike: `sec` is how long the song had been playing, or null */
    fun like(id: String, on: Boolean, sec: Double? = null) = event(id, if (on) "like" else "unlike", if (on) sec?.let(::tenth) else null)
    fun interest(id: String, up: Boolean) = event(id, if (up) "interest" else "nointerest")

    /** this-or-that: `win` beat `lose`; no winner means neither was wanted */
    fun pick(win: String?, lose: List<String>) {
        if (win != null) { event(win, "pickwin"); lose.forEach { event(it, "picklose") } } else lose.forEach { event(it, "pickneither") }
    }

    private fun tenth(s: Double) = round(s * 10) / 10
    private fun event(id: String, name: String, sec: Double? = null) {
        val k = norm(id)
        ScoreOutbox.add(mapOf("id" to k, "pct" to 0, "base" to base(id), "mine" to (k in mine), "event" to name, "sec" to (sec ?: -1)))
    }
}

/** Reports waiting to reach the server, kept in a file so nothing is lost; sent oldest first. Used on the main thread. */
object ScoreOutbox {
    @Serializable private data class Entry(val uid: String, val user: String, val body: JsonElement, val at: Long)
    private val file = File(App.ctx.filesDir, "score-outbox.json")
    private var entries: List<Entry> = runCatching { json.decodeFromString<List<Entry>>(file.readText()) }.getOrDefault(emptyList())
    private var sending = false
    private var retry: Job? = null
    /** one write at a time, in order */
    private val disk = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    init { Front.onReturn { flush() } }

    val count: Int get() = entries.size

    fun add(body: Map<String, Any?>) {
        val user = Session.userId ?: return
        val b = toJson(body)
        entries = (entries + Entry(UUID.randomUUID().toString(), user, b, System.currentTimeMillis())).takeLast(2000)
        save()
        DebugLog.log("score", b.toString())
        flush()
    }

    private fun save() {
        val l = entries
        disk.launch { runCatching { val t = File(file.path + ".tmp"); t.writeText(json.encodeToString(l)); t.renameTo(file) } }
    }

    /** Send what is waiting, in order. Stops at the first one the server can't take yet and tries again later. */
    fun flush() {
        val me = Session.userId
        if (sending || entries.isEmpty() || !Session.isSignedIn || me == null) return
        sending = true
        App.main {
            var failed = false
            try {
                // only this person's reports, oldest first (another account's wait until they sign in again)
                while (true) {
                    val e = entries.firstOrNull { it.user == me } ?: break
                    try {
                        Api.request("/Monarth/Score", method = "POST", body = e.body, quiet = true)
                        drop(e.uid) // 204: saved
                    } catch (x: ApiError) {
                        if (x.status !in 400..499 || x.status in setOf(401, 403, 408, 429)) { failed = true; break }
                        DebugLog.log("score", "dropped (${x.status})")
                        drop(e.uid) // the server will never take this one
                    } catch (x: java.io.IOException) { failed = true; break } // offline: keep it, try later
                }
            } finally { sending = false }
            if (failed && retry == null) retry = App.main { delay(30_000); retry = null; flush() }
        }
    }

    private fun drop(uid: String) { entries = entries.filter { it.uid != uid }; save() }
}

/** The web's search points (its relevance, fuzzyRel and songBoost; the amounts are the server's ScoreSettings). */
class SearchBoost(val on: Boolean = true, val flat: Double = 150.0, val perPoint: Double = 100.0, val most: Double = 500.0, val least: Double = 200.0) {
    /** what a song gains for being listened to, or loses for being skipped; `gain` is its score less the one it started with */
    fun points(gain: Double): Double = if (!on || kotlin.math.abs(gain) <= 0.001) 0.0
        else (if (gain > 0) flat + gain * perPoint else gain * perPoint).coerceAtMost(most).coerceAtLeast(-least)

    companion object {
        /** `title`, `other` (its artist) and `query` as looseText gives them */
        fun fit(title: String, other: String, query: String, video: Boolean = false, slips: Double? = null): Double {
            if (query.isEmpty()) return 0.0
            var p = one(title, query)
            if (other.isNotEmpty()) p = maxOf(p, one(other, query) - 150)
            if (slips != null) p = maxOf(p, 560 - 140 * slips - (title.length - query.length).coerceIn(0, 150))
            return if (video) p - 300 else p
        }

        private fun one(t: String, q: String): Double {
            val words = q.split(' '); val spaced = " $t "
            val p = if (t == q) 1000 else if (t.startsWith(q)) 800 else if (" $q " in spaced) 700 else if (words.all { " $it " in spaced }) 600
                else if (q in t) 500 else if (words.all { it in t }) 300 else 100
            return (p - (t.length - q.length).coerceIn(0, 150)).toDouble()
        }

        private val video = Regex("""\b(?:music|lyrics?|official|performance)\s+video\b|[(\[]\s*(?:video|mv|m/v)\s*[)\]]|\bvisuali[sz]er\b""", RegexOption.IGNORE_CASE)
        fun isVideo(title: String) = video.containsMatchIn(title)
    }
}
