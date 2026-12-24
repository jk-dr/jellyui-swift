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
            }
            attempt { parseJson(Api.request("/YtSearch/MyDownloads", quiet = true)) }?.let { j -> (j["ids"] ?: j["Ids"])?.let { l -> mine = l.list.mapNotNull { it.str }.map(::norm).toSet() } }
        }
    }
    private fun lower(e: JsonElement?): Map<String, JsonElement> = (e as? kotlinx.serialization.json.JsonObject)?.mapKeys { it.key.lowercase() } ?: emptyMap()

    /** the song's starting score, as the web works it out */
    private fun base(id: String): Double = if (norm(id) in mine) startDownloaded else startLibrary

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
