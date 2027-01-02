package app.monarth.android

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

// Lyrics: lines, lead times, break rows (three dots), and the current-line search; then where they come from.

/** `pt`: a word sung in syllables: where each piece starts in the text (in characters) and when it is sung */
@Immutable @Serializable data class LyricWord(val t: Double, val e: Double? = null, val w: String, val pt: List<LyricPiece>? = null) {
    val end: Double get() = if ((e ?: 0.0) > t) e!! else t + 0.25
}
@Immutable @Serializable data class LyricPiece(val c: Int, val t: Double, val e: Double)
@Immutable data class LyricLine(val text: String, val t: Double? = null, val e: Double? = null, val words: List<LyricWord>? = null, val back: List<LyricWord>? = null,
                                val brk: Boolean = false, val lead: Double? = null, val until: Double? = null)

object Lyr {
    const val lead = 0.25
    const val leadWords = 0.65
    const val brkMin = 7.0
    const val scrollLead = 0.85
    const val ahead = 0.125 // (0.025 until 22 Dec 2026: 0.1 s earlier, on trial)
    const val activeLead = 0.65
    /** a line with no time */
    const val NEVER = 1e9

    fun capFirst(s: String): String {
        val i = s.indexOfFirst { it.isLetterOrDigit() }
        if (i < 0 || !s[i].isLowerCase()) return s
        return s.substring(0, i) + s[i].uppercase() + s.substring(i + 1)
    }

    fun lineEnd(l: LyricLine, next: Double?): Double {
        val t = l.t ?: 0.0
        val last = l.words?.lastOrNull()?.e
        val e = if (last == null || last <= t) t + 3 else last
        return if (next != null) minOf(e, next) else e
    }

    /** From the plugin's parsed .ttml */
    @Serializable data class TtmlLine(val text: String? = null, val t: Double? = null, val e: Double? = null, val words: List<LyricWord>? = null, val back: List<LyricWord>? = null)

    fun fromTtml(lines: List<TtmlLine>): List<LyricLine> = lines.map { l ->
        val words = l.words?.takeIf { it.isNotEmpty() }?.let(::joinSyllables)
        val back = if (words != null && !l.back.isNullOrEmpty()) joinSyllables(capitalFirst(l.back.map { it.copy(w = it.w.replace("(", "").replace(")", ""), pt = null) })) else null
        // backing vocals sung before the line's own words: the line starts with them, so they fill as they are sung
        // (they waited, unlit, until the main words made the line current)
        var start = l.t
        val b = back?.firstOrNull()?.t
        if (b != null && start != null && b < start) start = b
        LyricLine(l.text ?: "", start, l.e, words, back)
    }

    /** From Jellyfin's own lyrics (Start in 100 ns ticks; absent for plain lyrics) */
    fun fromJellyfin(b: ByteArray): List<LyricLine> = parseJson(b)["Lyrics"].list.mapNotNull { l -> l["Text"].str?.let { LyricLine(it, l["Start"].num?.div(1e7)) } }

    fun prep(input: List<LyricLine>, duration: Double): List<LyricLine> {
        var lyr = input.map { l -> l.copy(text = capFirst(l.text), words = l.words?.mapIndexed { i, w -> if (i == 0) w.copy(w = capFirst(w.w)) else w }) }
        if (lyr.none { it.t != null }) return lyr
        // timed lyrics often carry an empty timestamped line that only marks where the line before it ends: it was drawn as a blank
        // row a whole line tall. Dropped; a real long silence still gets its dots, from the time between the lines either side.
        lyr = lyr.filter { it.text.isNotBlank() || !it.words.isNullOrEmpty() }
        if (lyr.all { it.t != null }) lyr = lyr.sortedBy { it.t }
        val out = mutableListOf<LyricLine>()
        var prev: LyricLine? = null
        for (line in lyr) {
            var l = line
            val p = prev; val lt = l.t
            if (p?.t != null && lt != null) {
                val pe = lineEnd(p, lt)
                val gap = lt - pe
                if (l.words != null) l = l.copy(lead = maxOf(0.05, minOf(leadWords, gap - 0.05)))
                if (gap >= brkMin) out += LyricLine("", pe + 1, lt, brk = true, lead = 0.0, until = lt - (l.lead ?: lead))
            } else if (lt != null) {
                if (l.words != null) l = l.copy(lead = minOf(leadWords, maxOf(0.05, lt - 0.3)))
                if (lt >= brkMin) out += LyricLine("", 0.5, lt, brk = true, lead = 0.0, until = lt - (l.lead ?: lead))
            }
            out += l
            if (l.t != null) prev = l
        }
        val p = prev
        if (p != null && duration > 0) {
            val le = lineEnd(p, null)
            if (duration - le >= brkMin) out += LyricLine("", le + 1, duration, brk = true, lead = 0.0, until = duration - 0.5)
        }
        return out
    }

    /** the moment a line becomes the current one */
    fun activeStart(l: LyricLine): Double { val t = l.t ?: return NEVER; return if (l.words != null) t - minOf(activeLead, l.lead ?: activeLead) else t - (l.lead ?: lead) }

    /** the slide to a line starts this early */
    fun scrollStart(l: LyricLine): Double { val t = l.t ?: return NEVER; return t - if (l.words != null) maxOf(l.lead ?: 0.0, scrollLead) else l.lead ?: lead }

    fun monotone(raw: List<Double>): DoubleArray {
        val a = DoubleArray(raw.size)
        var hi = Double.NEGATIVE_INFINITY
        raw.forEachIndexed { i, s -> a[i] = if (s == NEVER) NEVER else { hi = maxOf(hi, s); hi } }
        var nxt = NEVER
        for (i in a.indices.reversed()) if (raw[i] == NEVER) a[i] = nxt else nxt = a[i]
        return a
    }
    fun activeStarts(lines: List<LyricLine>) = monotone(lines.map(::activeStart))
    fun scrollStarts(lines: List<LyricLine>) = monotone(lines.map(::scrollStart))
    /** when each word-timed line's last word (or backing word) is sung */
    fun ends(lines: List<LyricLine>) = DoubleArray(lines.size) { i -> ((lines[i].words ?: emptyList()) + (lines[i].back ?: emptyList())).maxOfOrNull { it.end } ?: Double.NEGATIVE_INFINITY }

    /** A bar that goes round in a join: the lines it is sung over, first to last. They stay lit and nothing moves until it ends.
     *  `starts`: when each line is sung (not when it is lit, which is earlier). */
    fun held(starts: DoubleArray, ends: DoubleArray, from: Double, to: Double): IntRange? {
        val last = indexAt(starts, to - 0.05)
        if (last < 0) return null
        var first = indexAt(starts, from + 0.05).coerceIn(0, last)
        if (first > 0 && ends.getOrElse(first - 1) { 0.0 } > from + 0.1) first-- // (its last words are in the bar)
        return maxOf(first, last - 2)..last
    }

    /** index of the last line whose start <= t, or -1 */
    fun indexAt(starts: DoubleArray, t: Double): Int {
        var lo = 0; var hi = starts.size - 1; var idx = -1
        while (lo <= hi) { val mid = (lo + hi) / 2; if (starts[mid] <= t) { idx = mid; lo = mid + 1 } else hi = mid - 1 }
        return idx
    }

    /** the first letter of a line's first word made upper case (backing lines often start lower case) */
    fun capitalFirst(ws: List<LyricWord>): List<LyricWord> {
        val k = ws.indexOfFirst { w -> w.w.any { it.isLetter() } }
        if (k < 0) return ws
        val w = ws[k].w; val i = w.indexOfFirst { it.isLetter() }
        return ws.toMutableList().also { it[k] = ws[k].copy(w = w.substring(0, i) + w[i].uppercase() + w.substring(i + 1)) }
    }

    /** The pieces of one word (sung in syllables, no space between them) become one word, from the first piece's start to the last
     *  one's end, with the pieces' places and times kept. Its fill is then one sweep and it rises once, instead of starting over
     *  (and hopping) at every syllable. A piece ending in a space or a dash ends a word. */
    fun joinSyllables(ws: List<LyricWord>): List<LyricWord> {
        val n = ws.size
        if (n <= 1 || ws.dropLast(1).none { it.w.lastOrNull()?.isWhitespace() == true }) return ws // (a line with no spaces, Chinese say: left as it is)
        fun ends(k: Int): Boolean { val c = (if (k < n - 1) ws[k].w.lastOrNull() else null) ?: return true; return c.isWhitespace() || c in "-\u2010\u2011\u2012\u2013\u2014" }
        val out = mutableListOf<LyricWord>()
        var i = 0
        while (i < n) {
            var j = i
            while (!ends(j)) j++
            if (j > i && j - i < 8) {
                val text = StringBuilder(); val pt = mutableListOf<LyricPiece>()
                for (k in i..j) { pt += LyricPiece(text.length, ws[k].t, ws[k].e ?: (ws[k].t + 0.25)); text.append(ws[k].w) }
                out += LyricWord(ws[i].t, ws[j].e ?: pt.last().e, text.toString(), pt)
            } else out += ws.subList(i, j + 1)
            i = j + 1
        }
        return out
    }
}

// MARK: - Loading

/** The loaded lyrics, readable on the main thread at once: a skip shows the next song's lines in the same frame (they are loaded
 *  ahead). An empty list: the server has none. */
object LyricsMemo {
    private val map = LinkedHashMap<String, List<LyricLine>>()
    operator fun get(id: String): List<LyricLine>? = map[id]
    operator fun set(id: String, l: List<LyricLine>?) { if (l == null) map.remove(id) else { map[id] = l; if (map.size > 60) map.keys.first { it != id }.let { map.remove(it) } } }
}

/** a song's lyrics changed after they were shown (the server re-timed them): its id */
object LyricsChanged { val flow = MutableSharedFlow<String>(extraBufferCapacity = 32); fun post(id: String) { flow.tryEmit(id) } }

/** Whether a song has lyrics, as the server says it: on the song itself (`HasLyrics`), then in its live messages. (main thread) */
object LyricsKnown {
    private val told = HashMap<String, Boolean>()
    private val fresh = HashSet<String>()
    fun tell(id: String, has: Boolean) { told[Scores.norm(id)] = has }
    /** filed during this run: its "false" can still mean "being looked up", until a live message settles it */
    fun filing(id: String) { fresh += Scores.norm(id) }
    /** Nothing to show and nothing on its way: no request, no "Loading lyrics". */
    fun none(it: Item): Boolean { val id = Scores.norm(it.id); return told[id]?.not() ?: (it.hasLyrics == false && id !in fresh) }
}

/** Everything here runs on the main thread, but for the files and the network. */
object LyricsStore {
    private val done = LinkedHashMap<String, List<LyricLine>>()
    private val none = HashMap<String, Long>()
    private val running = HashMap<String, Deferred<List<LyricLine>?>>()
    private val failures = HashSet<String>()
    /** when each song was last checked with the server (its lyrics version), this run of the app */
    private val checked = HashMap<String, Long>()
    private var lastSync = 0L
    private fun clock() = System.currentTimeMillis()

    fun cached(id: String): List<LyricLine>? = done[id]
    fun didFail(id: String): Boolean = id in failures

    /** As load, without the remembered "no lyrics": for a song the server is still filing, whose lyrics may have just arrived. */
    suspend fun loadFresh(it: Item): List<LyricLine>? = withContext(Dispatchers.Main.immediate) {
        if (done[it.id] == null) { none.remove(it.id); checked.remove(it.id) }
        load(it)
    }

    /** A song's lines, ready to show; null when it has none or they couldn't be fetched (didFail). */
    suspend fun load(it: Item): List<LyricLine>? = withContext(Dispatchers.Main.immediate) {
        done[it.id]?.let { c -> recheck(it); return@withContext c }
        // (one with lyrics kept on the phone still shows them, and asks: the song in hand may be an old copy)
        if (LyricsKnown.none(it) && withContext(Dispatchers.IO) { LyricsDisk.read(it.id) } == null) return@withContext null
        none[it.id]?.let { at -> if (clock() - at < 1_800_000) return@withContext null }
        running[it.id]?.let { r -> return@withContext r.await() }
        failures.remove(it.id)
        val job = App.scope.async { try { fetch(it).also { r -> keep(it.id, r) } } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; failures += it.id; null } finally { running.remove(it.id) } }
        if (job.isActive) running[it.id] = job
        job.await()
    }

    /** The server said it live: a song's lyrics are there or changed (asked for again), or there are none. */
    suspend fun told(id: String, has: Boolean) = withContext(Dispatchers.Main.immediate) {
        none.remove(id); checked.remove(id)
        if (has) return@withContext
        done.remove(id)
        withContext(Dispatchers.IO) { LyricsDisk.remove(id) }
        LyricsMemo[id] = emptyList()
    }

    private fun keep(id: String, r: List<LyricLine>?) {
        if (r != null) {
            done[id] = r; none.remove(id)
            LyricsMemo[id] = r
            if (done.size > 40) done.keys.first { it != id }.let { done.remove(it) }
        } else if (id !in failures) {
            done.remove(id)
            none[id] = clock() // a clean "no lyrics" answer is remembered; a failed request is not
            LyricsMemo[id] = emptyList()
        }
    }

    /** A song shown from what was kept asks the server whether its timings changed (a 304 when they haven't), at most every
     *  5 minutes; if they did, the new lines replace the old ones on screen. */
    private fun recheck(it: Item) {
        checked[it.id]?.let { at -> if (clock() - at < 300_000) return }
        checked[it.id] = clock()
        App.main {
            val (saved, before) = withContext(Dispatchers.IO) { LyricsDisk.read(it.id) to LyricsDisk.version(it.id) }
            val r = fromServer(it, saved) ?: return@main
            if (!r.changed) return@main
            keep(it.id, r.lines)
            if (withContext(Dispatchers.IO) { LyricsDisk.version(it.id) } != before) LyricsChanged.post(it.id)
        }
    }

    /** The lyrics kept on the phone for a song, read and parsed now (a few ms): for the full screen's first frame. */
    fun savedLines(it: Item): List<LyricLine>? { val s = LyricsDisk.read(it.id) ?: return null; return s.data?.let { d -> parse(d, s.ttml, it.seconds) } }

    @Serializable private data class TtmlResp(val blocked: Boolean? = null, val version: String? = null, val lines: List<Lyr.TtmlLine>? = null)

    /** The server's answer turned into lines (`ttml`: the word-timed file; otherwise Jellyfin's own lyrics). */
    private fun parse(d: ByteArray, ttml: Boolean, duration: Double): List<LyricLine>? {
        if (ttml) {
            val r = runCatching { decode<TtmlResp>(d) }.getOrNull() ?: return null
            if (r.blocked == true || r.lines.isNullOrEmpty()) return null
            return Lyr.prep(Lyr.fromTtml(r.lines), duration)
        }
        return Lyr.fromJellyfin(d).takeIf { it.isNotEmpty() }?.let { Lyr.prep(it, duration) }
    }

    private suspend fun fetch(it: Item): List<LyricLine>? {
        val saved = withContext(Dispatchers.IO) { LyricsDisk.read(it.id) }
        // the server said this song's lyric file belongs to another song
        if (saved?.blocked == true && checked[it.id]?.let { at -> clock() - at < 300_000 } == true) return null
        // kept on the phone from an earlier play: shown at once (offline too), then checked with the server behind it
        saved?.data?.let { d -> withContext(Dispatchers.Default) { parse(d, saved.ttml, it.seconds) } }?.let { ls -> recheck(it); return ls }
        checked[it.id] = clock()
        val r = fromServer(it, saved)
        if (r == null && saved?.blocked != true) failures += it.id
        return r?.lines
    }

    private sealed interface Words { object Same : Words; class New(val d: ByteArray, val v: String) : Words; object Blocked : Words; object None : Words; object Failed : Words }
    private class Answer(val lines: List<LyricLine>?, val changed: Boolean)

    private suspend fun ask(path: String, have: String? = null): Pair<Response, ByteArray>? {
        val r = Request.Builder().url(Api.url(path)?.toHttpUrlOrNull() ?: return null).header("Authorization", Session.authHeader()).header("Cache-Control", "no-cache")
        if (have != null) r.header("If-None-Match", "\"$have\"")
        return try { Api.client.newCall(r.build()).await().use { it to it.body.bytes() } } catch (e: IOException) { null }
    }

    /** GET /Monarth/Ttml/{id}, sending the version kept on the phone: 304 when it is still current. */
    private suspend fun words(id: String, have: String?): Words {
        val (h, d) = ask("/Monarth/Ttml/$id", have?.takeIf { it.startsWith("w-") }) ?: return Words.Failed
        // who the lyrics came from, when the server knows (said with every answer, so that the ones kept here get it too)
        if (h.code == 200 || h.code == 304 || h.code == 404) {
            val by = h.header("X-Lyrics-Provider")?.trim() ?: ""
            LyricsDisk.credit(id, by)
        }
        return when (h.code) {
            304 -> Words.Same
            404 -> Words.None
            200 -> {
                val b = runCatching { decode<TtmlResp>(d) }.getOrNull() ?: return Words.Failed
                if (b.blocked == true) return Words.Blocked
                if (b.lines.isNullOrEmpty()) return Words.None
                Words.New(d, b.version ?: h.header("X-Lyrics-Version") ?: h.header("ETag")?.trim('"', 'W', '/') ?: "w-unknown")
            }
            else -> Words.Failed
        }
    }

    /** Asks the server and keeps its answer on the phone with its version. null when the server couldn't be reached (what was kept
     *  is then used as it is). `changed` says whether what is kept changed. */
    private suspend fun fromServer(it: Item, saved: LyricsDisk.Saved?): Answer? {
        val r = answer(it, saved); val by = withContext(Dispatchers.IO) { LyricsDisk.provider(it.id) }
        withContext(Dispatchers.Main) { if (LyricCredit.by[it.id] != by) { LyricCredit.by[it.id] = by; DebugLog.log("lyrics", "by ${by.ifEmpty { "nobody known" }}") } }
        return r
    }
    private suspend fun answer(it: Item, saved: LyricsDisk.Saved?): Answer? = withContext(Dispatchers.IO) {
        when (val w = words(it.id, saved?.version)) {
            Words.Failed -> null
            Words.Same -> saved?.data?.let { d -> Answer(parse(d, saved.ttml, it.seconds), false) }
            is Words.New -> { LyricsDisk.write(it.id, w.d, true, w.v); Answer(parse(w.d, true, it.seconds), true) }
            Words.Blocked -> { LyricsDisk.block(it.id); Answer(null, saved?.blocked != true) }
            Words.None -> {
                // no word timings (yet): Jellyfin's line lyrics, kept as "none" so the next play asks again
                if (saved?.data != null && !saved.ttml && saved.version == "none") return@withContext Answer(parse(saved.data, false, it.seconds), false)
                val (h, d) = ask("/Audio/${it.id}/Lyrics") ?: return@withContext null
                val ls = if (h.code == 200) parse(d, false, it.seconds) else null
                if (ls != null) { LyricsDisk.write(it.id, d, false, "none"); return@withContext Answer(ls, true) }
                if (h.code != 404 && h.code != 200) return@withContext null
                LyricsDisk.remove(it.id)
                Answer(null, saved?.data != null)
            }
        }
    }

    /** Checks every song kept on the phone in one go (POST /Monarth/LyricVersions) and fetches again only those whose version
     *  changed, or that were kept without word timings and now have them. At most every 30 minutes. */
    suspend fun syncSaved() = withContext(Dispatchers.Main.immediate) {
        if (clock() - lastSync < 1_800_000) return@withContext
        lastSync = clock()
        val mine = withContext(Dispatchers.IO) { LyricsDisk.allVersions() }
        if (mine.isEmpty()) return@withContext
        val stale = mutableListOf<String>()
        for (part in mine.keys.chunked(500)) {
            val d = attempt { Api.request("/Monarth/LyricVersions", method = "POST", body = mapOf("ids" to part), quiet = true) } ?: return@withContext
            val server = parseJson(d) ?: return@withContext
            for (id in part) { val v = server[Scores.norm(id)].str ?: continue; if (v != mine[id]) stale += id }
        }
        for (id in stale) {
            val r = fromServer(Item(id = id, type = "Audio"), withContext(Dispatchers.IO) { LyricsDisk.read(id) }) ?: continue
            checked[id] = clock()
            if (r.changed && (done[id] != null || none[id] != null)) {
                // shown this run with the old timings: put the new ones up (a song kept only on disk is read when played)
                done.remove(id); none.remove(id); LyricsMemo[id] = null
                LyricsChanged.post(id)
            }
        }
    }
}

/** Lyrics kept on the phone (the server's answer as it came) with their version, so a song played before shows its lyrics at once,
 *  offline too. They live in the cache folder: Android may clear them when the phone is short of space, and they are fetched again. */
object LyricCredit {
    /** who the lyrics came from, by song: for the name over the player's bar ("" for nobody known) */
    val by = androidx.compose.runtime.mutableStateMapOf<String, String>()
    suspend fun load(id: String) { if (by[id] == null) { val s = withContext(Dispatchers.IO) { LyricsDisk.provider(id) }; if (by[id] == null) by[id] = s } }
}

object LyricsDisk {
    /** version: "w-…" (word timings), "none" (line lyrics only), "blocked", or null for a copy with no version */
    class Saved(val data: ByteArray?, val ttml: Boolean, val version: String?) { val blocked: Boolean get() = version == "blocked" }

    private val dir: File by lazy { File(App.ctx.cacheDir, "Lyrics").apply { mkdirs() } }
    private fun file(id: String, ttml: Boolean) = File(dir, id + if (ttml) ".ttml.json" else ".jf.json")
    private fun vfile(id: String) = File(dir, "$id.v")
    private fun pfile(id: String) = File(dir, "$id.p")
    /** who a song's lyrics came from ("" for not known): Monarth where its server timed the words, whoever wrote them down
     *  (an uploaded file may have brought its own timing) */
    fun provider(id: String): String {
        val by = runCatching { pfile(id).readText() }.getOrDefault("")
        return if (by != "Uploaded" && version(id)?.startsWith("w-") == true) "Monarth" else by
    }
    fun credit(id: String, by: String) { if (by.isEmpty()) pfile(id).delete() else put(pfile(id), by.toByteArray()) }
    private fun put(f: File, d: ByteArray) { runCatching { dir.mkdirs(); val t = File(f.path + ".tmp"); t.writeBytes(d); if (!t.renameTo(f)) t.delete() } }

    fun size(): Long = Disk.size(dir)
    fun clear() = Disk.empty(dir)
    fun version(id: String): String? = runCatching { vfile(id).readText().trim() }.getOrNull()
    fun read(id: String): Saved? {
        val v = version(id)
        if (v == "blocked") return Saved(null, false, v)
        for (ttml in listOf(true, false)) runCatching { file(id, ttml).takeIf { it.exists() }?.readBytes() }.getOrNull()?.let { return Saved(it, ttml, v) }
        return null
    }
    fun write(id: String, d: ByteArray, ttml: Boolean, version: String) { put(file(id, ttml), d); file(id, !ttml).delete(); put(vfile(id), version.toByteArray()) }
    fun block(id: String) { remove(id); put(vfile(id), "blocked".toByteArray()) }
    fun remove(id: String) { file(id, true).delete(); file(id, false).delete(); vfile(id).delete(); pfile(id).delete() }
    /** every song with something kept, and its version (null for a copy with none) */
    fun allVersions(): Map<String, String?> = (dir.list() ?: emptyArray()).filter { !it.endsWith(".p") }.map { it.substringBefore('.') }.distinct().associateWith { version(it) }
}

// MARK: - Live connection

/** One WebSocket to the server's `/Monarth/Live` while the app is open: the server says the moment a song's lyrics are ready or
 *  change, or an online song is saved, so nothing waits on the next poll. Where the server has none (a 404), this stays off until
 *  the app is next opened, and the polling it would replace carries on. */
object LiveSocket {
    var connected by mutableStateOf(false); private set
    private var task: WebSocket? = null
    private var retry: Job? = null
    private var backoff = 2L
    private var off = false // the server has no live connection (404): not asked again until the app is next opened
    private var wanted = false
    private val client by lazy { Api.client.newBuilder().pingInterval(25, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).build() }

    fun start() { wanted = true; off = false; if (task == null) connect() }
    fun stop() { wanted = false; retry?.cancel(); retry = null; close() }
    private fun close() { val t = task; task = null; connected = false; t?.close(1001, null) }

    private fun connect() {
        val token = Session.token
        if (!wanted || off || !Session.isSignedIn || token == null) return
        val u = (Session.server + "/Monarth/Live").toHttpUrlOrNull()?.newBuilder()?.addQueryParameter("api_key", token)?.addQueryParameter("deviceId", Session.deviceId)?.build() ?: return
        task = client.newWebSocket(Request.Builder().url(u).header("Authorization", Session.authHeader()).build(), object : WebSocketListener() {
            private fun main(w: WebSocket, f: () -> Unit) { App.main { if (task === w) f() } }
            override fun onMessage(webSocket: WebSocket, text: String) { val got = ServerClock.host(); main(webSocket) { handle(text, got) } } // (the clock's answers are timed here, before anything else waits its turn)
            override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) = onMessage(webSocket, bytes.utf8())
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = main(webSocket) { ended(code) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { val code = response?.code; main(webSocket) { ended(code) } }
        })
    }

    private fun ended(code: Int?) {
        DebugLog.log("live", "closed ${code ?: ""}"); DebugLog.flush()
        close()
        if (code == 404) { off = true; return } // no live connection on this server yet
        if (!wanted) return
        val wait = backoff
        backoff = minOf(60, backoff * 2)
        retry?.cancel()
        retry = App.main { delay(wait * 1000); if (task == null) connect() }
    }

    @Serializable private data class Msg(val type: String? = null, val id: String? = null, val messageType: String? = null, val hasLyrics: Boolean? = null, val command: Invite.Command? = null)
    @Serializable private data class Time(val type: String? = null, val c: Double = 0.0, @kotlinx.serialization.SerialName("in") val came: Double = 0.0, @kotlinx.serialization.SerialName("out") val left: Double = 0.0)
    /** asks the server's clock; the answer goes to ServerClock */
    fun askTime() { task?.send("{\"type\":\"time\",\"c\":${ServerClock.host()}}") }
    private fun handle(text: String, got: Double) {
        if ("\"time\"" in text) runCatching { decode<Time>(text.toByteArray()) }.getOrNull()?.takeIf { it.type == "time" }?.let { ServerClock.take(it.c, it.came, it.left, got); return }
        val m = runCatching { decode<Msg>(text.toByteArray()) }.getOrNull() ?: return
        // Jellyfin answers a WebSocket on any path with its own socket (it starts with ForceKeepAlive): this server has no Monarth
        // live connection yet, so it is left alone until the app is next opened
        if (m.messageType != null && !connected) { DebugLog.log("live", "the server's own socket, not monarth's: off"); close(); off = true; return }
        if (m.type == "hello") { connected = true; backoff = 2; ServerClock.again(); App.main { Together.look() }; DebugLog.log("live", "connected"); DebugLog.flush(); PlayerModel.recheckNoLyrics(); return }
        DebugLog.log("live", "${m.type ?: "?"} ${m.id ?: ""}") // Monarth's own: from here the polling is only a fallback
        if (connected && m.type == "together") { Together.told(text); return }
        if (connected && m.type == "invite") { m.command?.let { Invite.obey(it) }; Invite.nudge(); return } // (a guest's press is done straight from here)
        val id = Scores.norm(m.id ?: return)
        if (!connected) return
        when (m.type) {
            "lyricsReady", "lyricsChanged", "lyricsNone" -> PlayerModel.lyricsTold(id, m.hasLyrics ?: (m.type != "lyricsNone"))
            "songSaved" -> { PlayerModel.serverSaved(id); if (m.hasLyrics == true) PlayerModel.lyricsTold(id, true) } // (false: they are still being looked up)
        }
    }
}
