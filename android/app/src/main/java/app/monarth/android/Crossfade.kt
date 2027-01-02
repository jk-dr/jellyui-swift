package app.monarth.android

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** How two songs join, worked out by the server (GET /Monarth/Mix/{A}/{B}): a ready-made clip that begins as the first song and ends
 *  as the second. Its first second is the first song's own sound, its last second the second song's. */
/** The part of a song that plays while it runs into its neighbour (seconds of the song): marked on the progress bar. */
data class MixMark(val id: String, val from: Double, val to: Double, val tail: Boolean)

class MixJoin(val key: String, val clip: String, val rate: Int, val clipLen: Double, val outA: Double, val joinB: Double, val inB: Double, val switchAt: Double,
    points: List<Pair<Double, Double>>, val sizeA: Long, val sizeB: Long,
    /** where the first song is while the clip plays, clip seconds to its seconds: it may run faster or slower, or repeat its last bar (its
     *  place then jumps back) */ private val mapA: List<Pair<Double, Double>> = emptyList(),
    /** there is a small copy of the clip, for mobile data */ val small: Boolean = false,
    /** a bar of the first song that goes round until `switchAt` */ val loop: Loop? = null,
    /** how much of what is heard comes from each song, and from each voice: [clip second, first, second, first voice, second voice], 0 to 1 */ levels: List<List<Double>> = emptyList(),
    /** what the server did to run them into one another: an id for the log, and words to show as they are (missing in older clips) */ val effect: String? = null, val effectLabel: String? = null,
    /** from this second of the clip on the first song's voice is taken out, and only the second one's is heard */ val solo: Double? = null,
    /** and one that sounds the same as the full one, for Wi-Fi */ val high: Boolean = false,
    /** the songs hand over their instruments one after another: the second one's play long before its voice is heard */ val stems: Boolean = false,
    /** the clip second from which the first song's voice is silent for good, where that is well before `solo` */ private val quietA: Double? = null) {
    /** from this second of the clip on; the bar in the song's seconds */
    class Loop(val clip: Double, val from: Double, val to: Double)
    /** clip seconds to the second song's seconds */
    private val map = points.filter { it.first < joinB }.sortedBy { it.first } + (joinB to inB)

    /** the first song's place when the clip is at `t` */
    fun first(t: Double): Double {
        val f = mapA.firstOrNull() ?: return outA + t; val l = mapA.last()
        if (t <= f.first) return f.second + t - f.first
        if (t >= l.first) return l.second + t - l.first
        return between(mapA, t)
    }
    /** the furthest place of the first song that is heard */
    val lastA: Double get() = max(first(switchAt), mapA.filter { it.first <= switchAt }.maxOfOrNull { it.second } ?: 0.0)
    private fun between(map: List<Pair<Double, Double>>, t: Double): Double {
        val i = map.indexOfFirst { it.first > t }; val a = map[i - 1]; val b = map[i]
        return a.second + (b.second - a.second) * (t - a.first) / max(0.0001, b.first - a.first)
    }
    /** the second song's place then: straight lines between the points, normal speed outside them */
    fun second(t: Double): Double {
        val f = map.first(); val l = map.last()
        if (t <= f.first) return max(0.0, f.second + t - f.first)
        if (t >= l.first) return l.second + t - l.first
        return between(map, t)
    }

    /** from this second of the clip on the first song isn't sung on: a bar of it goes round, it is chopped up, or its time has stopped */
    val chop: Double? = listOfNotNull(loop?.clip, mapA.zipWithNext().firstOrNull { (a, b) -> b.second < a.second - 0.02 }?.first?.first, mapA.lastOrNull()?.first?.takeIf { mapA.size > 1 })
        .minOrNull()?.takeIf { it < joinB - 0.05 }
    /** from this second of the clip on the second song plays through (before it: nothing of it, or only cuts) */
    val starts: Double = min(joinB, map.zipWithNext().lastOrNull { (a, b) -> b.second < a.second - 0.02 }?.second?.first ?: if (map.size > 1) max(0.0, map[0].first) else 0.0)

    /** the second song's part of what is heard, and how loud the two voices are */
    private class Share(val clip: Double, val all: Double, val first: Double, val second: Double)
    private val shares = levels.filter { l -> l.size >= 3 && l.all { it >= 0 } && l[1] + l[2] > 0.02 }
        .map { l -> val v = if (l.size >= 5) 3 else 1; Share(l[0], l[2] / (l[1] + l[2]), l[v], l[v + 1]) }.sortedBy { it.clip }
    /** the seconds of the clip in which both songs are heard: a second for a scratch or a spin, longer for a blend */
    val heardFrom: Double
    val heardTo: Double
    init {
        // from where the second song is first heard to where the first is gone
        val from = shares.lastOrNull { it.all < 0.04 }?.clip ?: 0.0
        val to = shares.getOrNull(shares.indexOfLast { it.all < 0.96 } + 1)?.clip ?: joinB
        heardFrom = if (shares.size > 1) max(0.0, min(from, switchAt - 0.3)) else 0.0
        heardTo = if (shares.size > 1) min(joinB, max(to, switchAt + 0.3)) else joinB
    }
    /** the seconds of the clip in which anything is done to either song: from where the first one's speed or pitch changes or a bar of it
     *  goes round, until the second one plays as it always does */
    // (the server's word at first; then as measured in the sound: `measure`)
    var spanFrom: Double; private set
    var spanTo: Double; private set
    init {
        fun changed(m: List<Pair<Double, Double>>) = m.zipWithNext().filter { (a, b) -> b.first > a.first && kotlin.math.abs((b.second - a.second) / (b.first - a.first) - 1) > 0.01 }
        spanFrom = max(0.0, minOf(heardFrom, changed(mapA).firstOrNull()?.first?.first ?: heardFrom, chop ?: heardFrom))
        spanTo = min(joinB, maxOf(heardTo, changed(map).lastOrNull()?.second?.first ?: heardTo, starts))
    }
    /** when the mix is really heard: "Mixing" and the light on the bar go by this. (The plan says where the songs lie, not when an echo or a
     *  filter begins.) Decodes both songs up to there: not on the main thread. */
    fun measure(file: File, a: File?, b: File?) {
        val c = try { piece(file, 0.0, joinB, true) } catch (e: IOException) { return }
        val w = c.second / 20
        // `spot`: a tenth of a second of the clip that is the song's own; the place of the clip's first sample in what is read of the song
        fun own(song: File, place: Double, spot: Double): Pair<ShortArray, Int>? = try {
            val from = max(0.0, place - 0.1); val s = piece(song, from, joinB + 0.2 + min(0.0, place), true)
            if (s.second != c.second) null else {
                val i = (spot * c.second).toInt(); val guess = ((place - from + spot) * c.second).roundToInt(); val slack = c.second / 10; val lo = max(0, guess - slack)
                if (c.first.size / 2 < i + 2048 || s.first.size / 2 < lo + 2048) null
                else align(c.first.copyOfRange(2 * i, 2 * (i + 2048)), s.first.copyOfRange(2 * lo, min(s.first.size, 2 * (guess + slack + 2048))), 2 * slack, guess - lo)?.let { s.first to lo + it - i }
            }
        } catch (e: IOException) { null }
        val from = a?.let { own(it, outA, 0.3) }?.let { (s, at) -> firstChange(unlike(c.first, s, at, w)) }?.let { it * w / c.second.toDouble() }
        // (the clip's last tenth of a second before the join is the second song's own)
        val to = b?.let { own(it, inB - joinB, joinB - 0.2) }?.let { (s, at) -> lastChange(unlike(c.first, s, at, w)) }?.let { (it + 1) * w / c.second.toDouble() }
        val f = from ?: spanFrom
        spanTo = min(joinB, max(f + 0.3, to ?: spanTo)); spanFrom = f
    }
    /** the songs change over at once: nothing is shown of both */
    val quick: Boolean get() = heardTo - heardFrom < 3
    /** how much of the second song is heard when the clip is at `t`, 0 to 1. Not said by the server: slowly at first, half at `switchAt`,
     *  slowly at the end */
    fun share(t: Double): Double {
        if (t <= 0) return 0.0
        if (t >= joinB) return 1.0
        if (shares.size < 2) { val u = if (t < switchAt) 0.5 * t / switchAt else 0.5 + 0.5 * (t - switchAt) / max(0.001, joinB - switchAt); return u * u * (3 - 2 * u) }
        val i = shares.indexOfFirst { it.clip > t }
        if (i == 0) return shares[0].all * t / max(0.001, shares[0].clip)
        if (i < 0) { val l = shares.last(); return l.all + (1 - l.all) * (t - l.clip) / max(0.001, joinB - l.clip) }
        val a = shares[i - 1]; val b = shares[i]
        return a.all + (b.all - a.all) * (t - a.clip) / max(0.0001, b.clip - a.clip)
    }
    /** the same for the colours: never quicker than a short fade, even where the songs swap at once */
    fun slowShare(t: Double): Double { val w = min(if (quick) 0.6 else 2.0, min(t, joinB - t)); return if (w <= 0) share(t) else (-4..4).sumOf { share(t + w * it / 4) } / 9 }
    /** how loud each voice is, 0 to 1 */
    private fun voices(t: Double): Pair<Double, Double> {
        val n = shares.indexOfFirst { it.clip > t }
        if (shares.size < 2 || n <= 0) { val k = share(t); return 1 - k to k }
        val a = shares[n - 1]; val b = shares[n]; val u = (t - a.clip) / max(0.0001, b.clip - a.clip)
        return a.first + (b.first - a.first) * u to a.second + (b.second - a.second) * u
    }
    /** How the screen goes over from the first song to the second, all of it together: lyrics, name, cover and background. By how much is
     *  heard of each while both are sung; until the second one is sung, or it is the one mostly heard, it stays with the first, also once
     *  that has nothing more to sing or is caught for a moment (a snare thrown); only a long chopping goes on to the second, whose words
     *  then wait to be sung. It never turns back, takes at least `over` seconds (a scratch is over sooner), and is complete by `shownTo`. `a`, `b`: when each is sung (`a` empty: not known). */
    /* Two songs that never sing at once ("early": the second one's voice over the first one's music, whose own voice is taken out from
       there on) change over quickly, as the second one's voice comes in. */
    fun course(a: List<ClosedFloatingPointRange<Double>>, b: List<ClosedFloatingPointRange<Double>>, over: Double = 2.5): MixCourse {
        val from = min(heardFrom, chop ?: Double.MAX_VALUE); val to = max(shownTo, from + 0.1); val step = 0.05; val n = kotlin.math.ceil((to - from) / step).toInt()
        val ahead = (3 / step).toInt()
        fun t(i: Int) = from + i * step
        val near = DoubleArray(n + 1) { if (t(it) < (solo ?: 0.0)) 0.0 else glow(b, true, t(it), 0.4) }
        val ones = DoubleArray(n + 1) { if (solo != null && t(it) >= solo) 0.0 else glow(a, false, t(it)) }
        val apart = a.isNotEmpty() && near.any { it > 0 } && (0..n).count { ones[it] > 0 && near[it] > 0 } < (0.6 / step).toInt()
        val twos = if (apart) near else DoubleArray(n + 1) { glow(b, true, t(it)) }
        // (instruments handed over: the second song is only its drums and tune until then, however loud they are)
        val held = if (stems) solo ?: 0.0 else 0.0
        val w = max(1, (min(if (swift || apart || held > 0) 0.6 else over, (to - from) / 2) / step).toInt())
        var far = 0.0
        val raw = DoubleArray(n + 1) { i ->
            val k = eased(slowShare(t(i)))
            if (i >= n - w) far = 1.0
            else if (t(i) < held) Unit
            else if (held > 0 && (a.isEmpty() || b.isEmpty())) far = 1.0 // (when one of them is sung isn't known: the server's word for it)
            else if (chop != null && t(i) >= chop) { if (!caught || t(i) >= starts) far = 1.0 }
            else if (a.isEmpty()) far = max(far, k)
            else if (twos[i] == 0.0 && share(t(i)) < 0.5) Unit
            else {
                val one = (i..min(n, i + ahead)).maxOf { ones[it] }; val two = twos[i]; val x = (1 - k) * one; val y = k * two + 1 - max(one, two)
                far = max(far, if (x + y > 0) y / (x + y) else 1.0)
            }
            far
        }
        var sum = 0.0
        return MixCourse(from, step, DoubleArray(n + 1) { i -> if (i > 0) sum += raw[i] - (if (i > w) raw[i - w] else 0.0); (sum / w).coerceIn(0.0, 1.0) })
    }
    /** the first song is cut up only for a moment before the second one plays */
    val caught: Boolean get() = chop != null && starts > chop + 0.02 && starts - chop <= 4
    private val swift: Boolean get() = caught || quick && (chop == null || starts <= chop + 0.02)
    /** until then both songs are on the screen */
    val shownTo: Double get() = min(joinB, max(heardTo, starts) + (if (swift) 0.7 else 0.0))
    /** How the background's colours go over. As all the rest does (`way`); where the songs hand over their instruments (the second one's play
     *  long before its voice is heard) they go ahead of it, by how much is heard of each. They never turn back, begin at the first song's
     *  (also where the second one is heard at once), take a second at least for the whole way, and are there a moment before both songs leave the screen.
     *  `after`: where in the clip both came on the screen (it is heard only some way in): the colours set out from there. */
    fun tone(way: MixCourse, after: Double = 0.0): MixCourse {
        if (!stems) return way
        val step = 0.05; val from = min(max(after, min(heardFrom, way.from)), shownTo - step); val to = maxOf(shownTo, way.from + way.step * (way.v.size - 1), from + step)
        val n = kotlin.math.ceil((to - from) / step).toInt(); val rest = min(5, n / 4); val w = max(1, min(20, n / 2))
        var far = 0.0
        val raw = DoubleArray(n + 1) { i -> val t = from + i * step; far = if (i >= n - rest - w) 1.0 else maxOf(far, way.at(t), eased(slowShare(t))); far }
        var sum = 0.0
        return MixCourse(from, step, DoubleArray(n + 1) { i -> if (i > 0) sum += raw[i] - (if (i > w) raw[i - w] else 0.0); (sum / w).coerceIn(0.0, 1.0) })
    }
    /** The same, around the moment the second song becomes the current one. */
    val atSwitch: MixCourse get() { val half = max(0.05, min(if (quick) 0.3 else 1.0, min(switchAt - heardFrom, heardTo - switchAt))); return MixCourse(switchAt - half, half, doubleArrayOf(0.0, 0.5, 1.0)) }
    /** how bright a song's words are at `t`: by how loud its voice is, and not at all while it is too quiet or nobody sings in it */
    fun glow(sung: List<ClosedFloatingPointRange<Double>>, second: Boolean, t: Double, lead: Double = 1.3): Double {
        if (if (second) t < starts else t > (chop ?: Double.MAX_VALUE)) return 0.0
        val v = voices(t); val mine = if (second) v.second else v.first; val at = if (second) wordsSecond(t) else wordsFirst(t)
        if (mine <= 0.1 || sung.none { it.start - lead <= at && at <= it.endInclusive + 0.5 }) return 0.0
        return min(1.0, (mine - 0.1) / 0.25)
    }
    /** The first song's place as the bar and the clock show it: it goes on while the song is chopped up */
    fun steadyFirst(t: Double) = if (chop != null && t > chop) first(chop) + t - chop else first(t)
    /** The first song's place from which its voice is heard no more: its lines stay as they are then. Its music goes on, and with it the
     *  clock, so its words ran on unsung, for up to 14 seconds. (Null: not said.) */
    val hush: Double? get() { val q = listOfNotNull(quietA, solo).minOrNull() ?: return null; return mapA.filter { it.first <= q }.fold(first(q)) { m, p -> max(m, p.second) } }
    /** where each song's words are at `t`: the first stops or is gone after its last point. The second runs up to the place it really
     *  starts from, so its words are ready there */
    fun wordsFirst(t: Double) = first(if (mapA.size > 1) min(t, mapA.last().first) else t)
    fun wordsSecond(t: Double) = if (t < starts) max(0.0, second(starts) - (starts - t)) else second(t)

    companion object {
        /** the effects that hand over instruments, for plans from before they said so */
        private val handing = setOf("relay", "modulate", "leads", "borrow", "newband", "trade", "scratchin", "guest", "first")
        /** the course of the fade: slowly at first and at the end */
        fun eased(k: Double) = k * k * (3 - 2 * k)
        /** when each line of a song is sung, first word to last */
        fun sung(lines: List<LyricLine>): List<ClosedFloatingPointRange<Double>> = lines.mapIndexedNotNull { i, l ->
            val t = l.t
            if (l.brk || t == null) return@mapIndexedNotNull null
            val ws = l.words.orEmpty() + l.back.orEmpty()
            val a = ws.minOfOrNull { it.t } ?: t
            a..max(a, ws.maxOfOrNull { it.e ?: (it.t + 0.25) } ?: l.e ?: min(lines.getOrNull(i + 1)?.t ?: Double.MAX_VALUE, t + 4))
        }

        /** The server's answer: a join, or null and the seconds to ask again after (0: there is none). */
        fun read(text: String): Pair<MixJoin?, Double> {
            val o = Json.parseToJsonElement(text) as? JsonObject ?: return null to 0.0
            fun n(k: String) = (o[k] as? JsonPrimitive)?.doubleOrNull
            fun s(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
            if (s("status") == "pending") return null to (n("retryIn") ?: 10.0).coerceIn(2.0, 60.0)
            if (s("status") != "ready") return null to 0.0
            val key = s("key")?.takeIf { Regex("[A-Za-z0-9_-]{1,80}").matches(it) }; val clip = s("clip")?.takeIf { it.startsWith("/") }
            val len = n("clipLen"); val outA = n("outA"); val joinB = n("joinB"); val inB = n("inB"); val sw = n("switchAt"); val rate = n("rate")?.toInt()
            val a = o["sizeA"]?.jsonPrimitive?.longOrNull; val b = o["sizeB"]?.jsonPrimitive?.longOrNull
            if (key == null || clip == null || len == null || outA == null || joinB == null || inB == null || sw == null || rate == null || a == null || b == null) return null to 0.0
            if (outA <= 1 || inB < 0 || sw < 1 || sw > joinB || joinB < 1.5 || len < joinB + 0.5 || len >= 120 || rate !in 8000..192_000) return null to 0.0
            val points = (o["map"] as? JsonArray).orEmpty().mapNotNull { p ->
                val x = p as? JsonArray ?: return@mapNotNull null
                if (x.size < 3 || x[1].jsonPrimitive.content != "B") null else (x[0].jsonPrimitive.doubleOrNull ?: return@mapNotNull null) to (x[2].jsonPrimitive.doubleOrNull ?: return@mapNotNull null)
            }
            val mapA = (o["mapA"] as? JsonArray).orEmpty().mapNotNull { p ->
                val x = (p as? JsonArray)?.map { (it as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null }
                if (x == null || x.size != 2 || x[0] < 0) null else x[0] to x[1]
            }.sortedBy { it.first }
            val loop = (o["loop"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull }?.takeIf { it.size == 4 && it[1] > it[0] && it[3] > it[2] }?.let { Loop(it[0], it[2], it[3]) }
            val levels = (o["levels"] as? JsonArray).orEmpty().mapNotNull { p -> (p as? JsonArray)?.map { (it as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null } }
            val stems = (o["stems"] as? JsonPrimitive)?.booleanOrNull ?: (s("effect") in handing)
            return MixJoin(key, clip, rate, len, outA, joinB, inB, sw, points, a, b, mapA, o["low"] is JsonObject, loop, levels, s("effect"), s("effectLabel")?.takeIf { it.isNotEmpty() },
                // (older plans don't say when, but in these two it is where the second song comes in)
                (o["solo"] as? JsonPrimitive)?.doubleOrNull ?: sw.takeIf { stems || s("effect") == "early" || s("effect") == "voiceswap" }, o["high"] is JsonObject, stems, n("quietA")?.takeIf { it >= 0 }) to 0.0
        }
    }
}

/** Asks for joins and keeps their clips. */
object Mixes {
    /** false: this server doesn't join songs (it has no such address: no plugin, or its owner doesn't want it). As last heard from it */
    var supported by Pref("mixSupported", true)
        private set
    /** Asks the server whether it does: each time the app comes to the front, and when the connection is back. */
    suspend fun look() {
        val now = try { Api.request("/Monarth/Mix/Keep", quiet = true, keep = false); true } catch (e: CancellationException) { throw e } catch (e: ApiError) { if (e.status == 404) false else return } catch (e: Exception) { return }
        if (now) { queues = true; fetches = true }
        if (now != supported) { supported = now; PlayerModel.needPrep() }
    }
    private val dir get() = File(App.ctx.cacheDir, "mixes")

    /** false: an older server, asked for one pair at a time (PUT /Monarth/Mix/Queue isn't there) */
    var queues = true
        private set
    /** songs the library lacks are fetched and joined without being filed (until the server is seen not to) */
    val holds: Boolean get() = queues && fetches
    private var fetches = true
    /** where the server keeps the file of a song it has fetched without filing it */
    data class Held(val path: String, val size: Long)
    /** The joins of the songs to come, made several songs ahead: each pair as `ask` answers it. `holds`: how many of the songs after the
     *  playing one are fetched when the library lacks them; null: an older server. */
    class Ahead(private val pairs: List<Triple<String, String, Pair<MixJoin?, Double>>>, val holds: Int? = null, private val kept: Map<String, Held> = emptyMap()) {
        fun held(b: String): Held? = kept[bare(b)]
        fun plan(a: String, b: String) = pairs.firstOrNull { bare(it.first) == bare(a) && bare(it.second) == bare(b) }?.third
        companion object {
            private fun bare(s: String) = s.replace("-", "").lowercase()
            fun read(text: String): Ahead? {
                val whole = Json.parseToJsonElement(text) as? JsonObject; val l = whole?.get("pairs") as? JsonArray ?: return null
                val kept = mutableMapOf<String, Held>()
                return Ahead(l.mapNotNull { p ->
                    val o = p as? JsonObject ?: return@mapNotNull null
                    fun s(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
                    val path = s("heldB"); val size = (o["sizeB"] as? JsonPrimitive)?.longOrNull; val b = s("b")
                    if (path != null && size != null && b != null && path.startsWith("/Monarth/")) kept[bare(b)] = Held(path, size)
                    // (a pair that can't be read is as good as not there)
                    try { Triple(s("a") ?: return@mapNotNull null, s("b") ?: return@mapNotNull null, MixJoin.read(o.toString())) } catch (e: IllegalArgumentException) { null }
                }, (whole["holds"] as? JsonPrimitive)?.doubleOrNull?.toInt(), kept)
            }
        }
    }
    /** Says which songs come next; null: no answer. It takes the place of what this device said before. */
    suspend fun queue(ids: List<String>, at: Double, paused: Boolean): Ahead? {
        if (!queues) return null
        return try {
            val got = Api.request("/Monarth/Mix/Queue", method = "PUT", body = mapOf("ids" to ids, "position" to Math.round(at * 10) / 10.0, "paused" to paused), quiet = true, keep = false)
            withContext(Dispatchers.Default) { Ahead.read(String(got)) }.also { if (it != null && ids.isNotEmpty()) fetches = (it.holds ?: 0) > 0 } // (up to four whole plans: not read on the main thread)
        }
        catch (e: CancellationException) { throw e } catch (e: ApiError) { if (e.status == 404 || e.status == 405) queues = false; if (e.status == 400) fetches = false; null } catch (e: Exception) { null }
    }

    suspend fun ask(a: String, b: String): Pair<MixJoin?, Double> = try {
        MixJoin.read(String(Api.request("/Monarth/Mix/$a/$b", quiet = true, keep = false)))
    } catch (e: CancellationException) { throw e } catch (e: ApiError) { if (e.status == 404) { if (a != b) supported = false; null to 0.0 } else null to 10.0 } catch (e: java.io.IOException) { null to 10.0 } catch (e: Exception) { null to 0.0 } // (no answer: asked again)

    /** How many finished joins the server keeps for everybody (the phone keeps the last HERE itself). null: an older server. */
    class Keep(val keep: Int?, val stored: Int, val min: Int, val max: Int, val canSet: Boolean)
    const val HERE = 5
    private fun keep(b: ByteArray): Keep? {
        val o = Json.parseToJsonElement(String(b)) as? JsonObject ?: return null
        fun n(k: String) = (o[k] as? JsonPrimitive)?.doubleOrNull?.toInt()
        return Keep(n("keep"), n("stored") ?: return null, n("min") ?: return null, n("max") ?: return null, (o["canSet"] as? JsonPrimitive)?.content == "true")
    }
    suspend fun kept(): Keep? = try { keep(Api.request("/Monarth/Mix/Keep", quiet = true, keep = false)) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
    suspend fun keep(n: Int?): Keep? = try { keep(Api.request("/Monarth/Mix/Keep", method = "POST", body = mapOf("keep" to n), quiet = true, keep = false)) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }

    /** The clip on the phone. A key never changes what it stands for, so a clip is fetched once; the last 5 are kept (the server keeps the others). */
    // Three sizes of it: as good as the songs' own files, "high" (a third of that, on Wi-Fi) and "low" (a tenth, on mobile data). One that
    // is here already is taken before a smaller one is fetched.
    suspend fun file(j: MixJoin): File? = withContext(Dispatchers.IO) {
        fun at(q: String?) = File(dir, j.key + when (q) { null -> ".flac"; "low" -> ".m4a"; else -> "-high.m4a" })
        val small = j.small && Net.metered
        for (f in listOfNotNull(at(null), at("high"), if (small) at("low") else null)) if (f.isFile) { f.setLastModified(System.currentTimeMillis()); return@withContext f }
        if (Net.metered && !small && Settings.songCacheWifi) return@withContext null
        val part = File(dir, j.key + ".part")
        try {
            for (q in if (small) listOf("low") else if (j.high) listOf("high", null) else listOf(null)) {
                val u = Api.httpUrl(j.clip, if (q != null) mapOf("q" to q) else emptyMap()) ?: return@withContext null
                dir.mkdirs()
                val code = songClient.newCall(Request.Builder().url(u).header("Authorization", Session.authHeader()).build()).execute().use { r ->
                    if (r.code == 200) part.outputStream().use { o -> r.body.byteStream().copyTo(o) }
                    r.code
                }
                if (code != 200) { if (q == "high") continue else return@withContext null } // (a size the server hasn't made after all: the full one)
                if (!part.renameTo(at(q))) return@withContext null
                dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(HERE).forEach { it.delete() }
                return@withContext at(q)
            }
            null
        } catch (e: IOException) { part.delete(); null }
    }
}

/** Where `ref` (left and right in turn) is found in `hay`: the frame it starts at, looked for from 0 to `most`, or null when nothing
 *  there is like it. Silence matches anywhere: `guess` then. */
fun align(ref: ShortArray, hay: ShortArray, most: Int, guess: Int): Int? {
    val n = ref.size / 2; val last = min(most, hay.size / 2 - n)
    if (last < 0) return null
    var loud = 0L
    for (i in 0 until n) loud += abs(ref[2 * i].toInt()) + abs(ref[2 * i + 1].toInt())
    if (loud < 8L * n) return guess.coerceIn(0, last) // (quieter than 4 steps of 32768)
    var best = Long.MAX_VALUE; var at = 0
    for (p in 0..last) {
        var e = 0L; var i = 0
        while (i < n) { e += abs(ref[2 * i] - hay[2 * (p + i)]) + abs(ref[2 * i + 1] - hay[2 * (p + i) + 1]); if (e >= best) break; i++ }
        if (e < best) { best = e; at = p }
    }
    // (as measured over all the server's clips: the small copy, coded more coarsely, is up to half as far off as its own loudness at the
    // right place; a wrong place is over four fifths)
    return at.takeIf { best < loud * 3 / 5 }
}

/** Whether the clip's sound from `at` on is in a song about where it should be (within 0.1 s). A saved copy can be another file than
 *  the server's and still be the same sound (other tags, another cover in it); where exactly it lies is found when it is joined. */
fun sameSound(clip: File, at: Double, song: File, place: Double): Boolean = try {
    val (c, rate) = frames(clip, at, 2048); val slack = rate / 10
    align(c, frames(song, max(0.0, place - 0.1), 2048 + 2 * slack).first, 2 * slack, slack) != null
} catch (e: IOException) { false }

/** `n` frames of a file from a second on, and its rate (`short`: or as many as there are) */
private fun frames(f: File, from: Double, n: Int, short: Boolean = false) = Pcm(f).use { p -> cut(p, from, n, short) }
private fun piece(f: File, from: Double, seconds: Double, short: Boolean) = Pcm(f).use { p -> cut(p, from, (seconds * p.rate).toInt(), short) }
private fun cut(p: Pcm, from: Double, n: Int, short: Boolean): Pair<ShortArray, Int> {
    val i = (from * p.rate).roundToInt(); val out = ShortArray(n * 2); var seen = 0; var have = 0
    while (have < n) { val x = p.read() ?: break; val l = x.size / 2; val skip = (i - seen).coerceIn(0, l); val k = min(l - skip, n - have); x.copyInto(out, have * 2, skip * 2, (skip + k) * 2); have += k; seen += l }
    if (have < n && !short) throw IOException("too short")
    return (if (have < n) out.copyOf(have * 2) else out) to p.rate
}

/** How unlike a clip is to a song, `w` frames at a time: 0 is the same sound. The clip's first frame lies at `at` in the song's; NaN where
 *  the song has none. */
fun unlike(clip: ShortArray, song: ShortArray, at: Int, w: Int): DoubleArray {
    val n = clip.size / 2 / w; val d = DoubleArray(n); val p = DoubleArray(n)
    for (i in 0 until n) {
        if (at + i * w < 0 || at + (i + 1) * w > song.size / 2) { d[i] = Double.NaN; continue }
        var e = 0.0; var x = 0.0; var y = 0.0; var q = i * w
        // (four samples as one: the highest sounds differ with the least shift between the two files)
        while (q + 4 <= (i + 1) * w) {
            var u = 0; var v = 0
            for (k in 0 until 8) { u += clip[2 * q + k]; v += song[2 * (at + q) + k] }
            e += (u - v).toDouble() * (u - v); x += u.toDouble() * u; y += v.toDouble() * v; q += 4
        }
        d[i] = e; p[i] = max(x, y)
    }
    // (against how loud it is around there: what differs in a near silence isn't heard)
    return DoubleArray(n) { i -> val r = max(0, i - 10)..min(n - 1, i + 10); d[i] / maxOf(p[i], 0.3 * r.sumOf { p[it] } / r.count(), w * 1e4) }
}
// (a smaller copy of the clip is a little unlike the song everywhere: as much as in the part that is the song's own)
private fun limit(own: List<Double>) = min(0.5, max(0.12, 2 * (own.maxOrNull() ?: 0.0)))
/** the first piece that isn't the song's own any more */
fun firstChange(u: DoubleArray): Int? {
    if (u.size < 20 || u.take(20).any { it.isNaN() }) return null
    val l = limit(u.slice(2 until 14))
    return (14 until u.size).firstOrNull { i -> u[i] > l && (i until min(u.size, i + 6)).count { u[it] > l } > 1 }
}
/** and the last one, looked at from the end */
fun lastChange(u: DoubleArray): Int? {
    if (u.size < 20 || u.takeLast(4).any { it.isNaN() }) return null
    val l = limit(u.takeLast(4))
    return u.indices.lastOrNull { i -> u[i] > l && (max(0, i - 5)..i).count { u[it] > l } > 1 }
}
/** A sound file turned into plain samples, 16 bits, left and right, one piece after the other from its start. */
class Pcm(file: File) : AutoCloseable {
    private val ex = MediaExtractor()
    private val codec: MediaCodec
    val rate: Int
    private var channels: Int
    private var encoding = AudioFormat.ENCODING_PCM_16BIT
    val seconds: Double
    private var fed = false; private var done = false
    private val info = MediaCodec.BufferInfo()

    init {
        var c: MediaCodec? = null
        try {
            ex.setDataSource(file.path)
            val k = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") } ?: throw IOException("no sound in it")
            ex.selectTrack(k)
            val f = ex.getTrackFormat(k)
            rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            seconds = if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION) / 1e6 else 0.0
            f.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            c = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!)
            c.configure(f, null, null, 0); c.start()
            codec = c
        } catch (e: Exception) { runCatching { c?.release() }; ex.release(); throw if (e is IOException) e else IOException(e) }
    }

    /** the next piece; null at the end */
    fun read(): ShortArray? {
        try {
            var idle = 0
            while (!done) {
                if (!fed) {
                    val i = codec.dequeueInputBuffer(0)
                    if (i >= 0) {
                        val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true }
                        else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = codec.outputFormat
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) encoding = f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                } else if (o >= 0) {
                    idle = 0
                    val out = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                    out.position(info.offset); out.limit(info.offset + info.size)
                    val x = both(out)
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) done = true
                    if (x.isNotEmpty()) return x
                } else if (++idle > 500) throw IOException("the decoder stopped")
            }
            return null
        } catch (e: IllegalStateException) { throw IOException(e) }
    }

    private fun both(b: ByteBuffer): ShortArray {
        val wide = when (encoding) { AudioFormat.ENCODING_PCM_16BIT -> 2; AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3; AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_32BIT -> 4; else -> throw IOException("samples of kind $encoding") }
        val n = b.remaining() / (wide * channels); val from = b.position()
        return ShortArray(n * 2) { k ->
            val p = from + ((k / 2) * channels + if (channels > 1) k % 2 else 0) * wide
            when (encoding) {
                AudioFormat.ENCODING_PCM_16BIT -> b.getShort(p)
                AudioFormat.ENCODING_PCM_24BIT_PACKED -> b.getShort(p + 1)
                AudioFormat.ENCODING_PCM_32BIT -> b.getShort(p + 2)
                else -> (b.getFloat(p) * 32768).roundToInt().coerceIn(-32768, 32767).toShort()
            }
        }
    }

    override fun close() { runCatching { codec.stop() }; codec.release(); ex.release() }
}

/** The clip from `START` on, then the rest of the second song, as one run of samples: the join between them is made here, where the clip
 *  and the song hold the same sound. */
class JoinedSound(private val join: MixJoin, private val clip: File, private val song: File) : AutoCloseable {
    private var a: Pcm? = null
    private var b: Pcm? = null
    private var ready = ArrayDeque<ShortArray>()
    private val rate = join.rate
    private fun at(s: Double) = (s * rate).roundToLong().toInt()

    fun read(): ShortArray? {
        ready.removeFirstOrNull()?.let { return it }
        if (b == null) { open(); return ready.removeFirstOrNull() }
        return b!!.read()
    }

    private fun open() {
        // the whole clip (it is short), up to a little past the join
        val p = Pcm(clip).also { a = it }
        if (p.rate != rate) throw IOException("the clip is ${p.rate} a second, not $rate")
        val end = at(join.joinB + 0.4); val c = ShortArray(end * 2); var n = 0
        while (n < end) { val x = p.read() ?: break; val k = min(x.size / 2, end - n); x.copyInto(c, n * 2, 0, k * 2); n += k }
        p.close(); a = null
        val meet = at(join.joinB + 0.2)
        if (n < meet + REF) throw IOException("the clip is too short")
        // the song from its start: entered part way, an MP3 lands a little off and its first moments are wrong
        val s = Pcm(song); b = s
        if (s.rate != rate) throw IOException("the song is ${s.rate} a second, not $rate")
        val slack = at(0.1); val from = at(join.inB + 0.2) - slack // where the clip's `meet` should be, less the slack
        val need = slack * 2 + REF; val hay = ShortArray(need * 2); var seen = 0; var have = 0; var over: ShortArray? = null
        while (have < need) {
            val x = s.read() ?: throw IOException("the song is too short")
            val f = x.size / 2; val skip = (from - seen).coerceIn(0, f); seen += f
            val k = min(f - skip, need - have)
            if (k > 0) { x.copyInto(hay, have * 2, skip * 2, (skip + k) * 2); have += k }
            if (skip + k < f && have == need) over = x.copyOfRange((skip + k) * 2, x.size)
        }
        val i = align(c.copyOfRange(meet * 2, (meet + REF) * 2), hay, slack * 2, slack) ?: slack.also { DebugLog.log("mix", "the clip's end isn't in the song") }
        DebugLog.log("mix", "the song is found ${i - slack} samples from where it should be")
        ready += c.copyOfRange(at(START) * 2, meet * 2)
        val rest = hay.copyOfRange(i * 2, hay.size)
        for (k in 0 until FADE) for (e in 0..1) rest[2 * k + e] = (c[2 * (meet + k) + e] + (rest[2 * k + e] - c[2 * (meet + k) + e]) * k / FADE).toShort()
        ready += rest
        over?.let { ready += it }
    }

    /** how many samples there will be, about */
    fun frames(): Long { val s = Pcm(song).use { it.seconds }; return max(0L, ((join.joinB - START + s - join.inB) * rate).roundToLong()) }
    override fun close() { a?.close(); b?.close() }

    companion object {
        /** second of the clip it starts at, and where the first song is cut, in seconds after its hand-over: both within the clip's first
         *  second, which is the first song's own sound */
        const val START = 0.45; const val CUT = 0.7
        const val REF = 2048; const val FADE = 384
    }
}

/** JoinedSound as a WAV file the player reads (only from its start on: a skip leaves the join, see PlayerModel.seek). */
class JoinedSource(private val join: MixJoin, private val clip: File, private val song: File) : BaseDataSource(false) {
    private var sound: JoinedSound? = null
    private var piece = ByteBuffer.allocate(0)
    private var left = 0L
    private var uri: Uri? = null

    override fun open(d: DataSpec): Long {
        uri = d.uri
        transferInitializing(d)
        val s = JoinedSound(join, clip, song).also { sound = it }
        val bytes = s.frames() * 4
        piece = header(join.rate, bytes)
        left = 44 + bytes
        var skip = d.position
        while (skip > 0) { if (!piece.hasRemaining() && !more()) break; val k = min(skip, piece.remaining().toLong()).toInt(); piece.position(piece.position() + k); skip -= k; left -= k }
        transferStarted(d)
        return left
    }
    private fun more(): Boolean {
        val x = sound?.read() ?: return false
        piece = ByteBuffer.allocate(x.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply { asShortBuffer().put(x) }
        return true
    }
    override fun read(to: ByteArray, at: Int, n: Int): Int {
        if (n == 0) return 0
        if (left <= 0) return C.RESULT_END_OF_INPUT
        while (!piece.hasRemaining()) if (!more()) return C.RESULT_END_OF_INPUT
        val k = min(min(n, piece.remaining()).toLong(), left).toInt()
        piece.get(to, at, k); left -= k
        bytesTransferred(k)
        return k
    }
    override fun getUri(): Uri? = uri
    override fun close() { uri = null; sound?.let { it.close(); sound = null; transferEnded() } }

    companion object {
        fun header(rate: Int, bytes: Long): ByteBuffer = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt((36 + bytes).toInt()); put("WAVEfmt ".toByteArray()); putInt(16); putShort(1); putShort(2); putInt(rate); putInt(rate * 4); putShort(4); putShort(16)
            put("data".toByteArray()); putInt(bytes.toInt()); flip()
        }
    }
}

/** The last step before the sound output. While a join is waiting it holds back the first song's last moments; when the joined sound
 *  begins, it finds that very place in it and carries on from there. Where a decoder ends a song that is cut (to the nearest
 *  frame, with silence or without) then doesn't matter. The rest of the time everything passes through. */
class Joiner : BaseAudioProcessor() {
    @Volatile var armed = false
    /** samples of the joined sound left out at its start: the output adds them to its clock */
    @Volatile var skipped = 0L
        private set
    /** (a test listens to what goes out) */
    @Volatile var tap: ((ShortArray, Int) -> Unit)? = null
    private var held = ShortArray(0)
    private var waiting = false
    private var start = ShortArray(0)

    override fun onConfigure(f: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if (f.encoding == C.ENCODING_PCM_16BIT && f.channelCount == 2) f else AudioProcessor.AudioFormat.NOT_SET

    override fun queueInput(b: ByteBuffer) {
        if (!b.hasRemaining()) return
        val x = ShortArray(b.remaining() / 2); b.order(ByteOrder.nativeOrder()).asShortBuffer().get(x); b.position(b.limit())
        if (waiting) { start += x; if (start.size / 2 >= window()) splice(); return }
        if (!armed) { if (held.isEmpty()) out(x) else { out(held + x); held = ShortArray(0) }; return }
        val all = held + x; val go = max(0, all.size - HOLD * 2)
        held = all.copyOfRange(go, all.size)
        if (go > 0) out(all.copyOf(go))
    }

    /** the most of the joined sound that is looked through, with the piece looked for after it */
    private fun window() = (inputAudioFormat.sampleRate * SEARCH).toInt() + JoinedSound.REF

    private fun splice() {
        waiting = false; armed = false
        val rate = inputAudioFormat.sampleRate; val n = held.size / 2; val most = min((rate * SEARCH).toInt(), start.size / 2 - JoinedSound.REF)
        val i = if (n < JoinedSound.REF || most < 0) null else align(held.copyOf(JoinedSound.REF * 2), start, most, ((JoinedSound.CUT - JoinedSound.START) * rate).toInt() - n)
        if (i == null) { DebugLog.log("mix", "the song's end isn't in the clip"); out(held + start) }
        else {
            val rest = start.copyOfRange(i * 2, start.size)
            for (k in 0 until min(JoinedSound.FADE, rest.size / 2)) for (e in 0..1) rest[2 * k + e] = (held[2 * k + e] + (rest[2 * k + e] - held[2 * k + e]) * k / JoinedSound.FADE).toShort()
            skipped = i.toLong()
            DebugLog.log("mix", "joined $i samples in")
            out(rest)
        }
        held = ShortArray(0); start = ShortArray(0)
    }

    private fun out(x: ShortArray) {
        if (x.isEmpty()) return
        tap?.invoke(x, inputAudioFormat.sampleRate)
        val o = if (hasPendingOutput()) { val old = getOutput(); val copy = ByteArray(old.remaining()); old.get(copy); replaceOutputBuffer(copy.size + x.size * 2).apply { put(copy) } } else replaceOutputBuffer(x.size * 2)
        o.order(ByteOrder.nativeOrder())
        for (v in x) o.putShort(v)
        o.flip()
    }

    override fun onQueueEndOfStream() {
        if (ended) return // (told again on every pass until the next sound comes)
        ended = true
        // (between two songs the player ends and flushes twice, before any of the joined sound has come)
        if (waiting) return
        if (armed && held.isNotEmpty()) waiting = true else if (held.isNotEmpty()) { out(held); held = ShortArray(0) }
    }
    override fun onFlush(m: AudioProcessor.StreamMetadata) {
        skipped = 0
        // (the song ended: what was held back is for the joined sound that comes next. Any other flush is a skip.)
        if (!ended || !armed) waiting = false
        if (!waiting) { held = ShortArray(0); start = ShortArray(0) }
        ended = false
    }
    private var ended = false
    override fun onReset() { waiting = false; held = ShortArray(0); start = ShortArray(0); skipped = 0; ended = false }

    companion object { const val HOLD = 6144; const val SEARCH = 0.25 }
}

/** The player's sound path with a Joiner and the equaliser in it. */
class JoinerChain(private val joiner: Joiner, eq: EqSound) : androidx.media3.exoplayer.audio.DefaultAudioSink.DefaultAudioProcessorChain(joiner, eq) {
    override fun getSkippedOutputFrameCount(): Long = super.getSkippedOutputFrameCount() + joiner.skipped
}

/** How much of the screen is the second song's as the clip plays, 0 to 1. */
class MixCourse(val from: Double, val step: Double, val v: DoubleArray) {
    /** the moment the lyrics are half way over */
    val middle = from + step * max(0, v.indexOfFirst { it >= 0.5 })
    /** the cover and the name: they change over in half a second, around that moment */
    fun turn(t: Double) = ((t - middle) / 0.5 + 0.5).coerceIn(0.0, 1.0)
    /** the same, half way at another moment */
    fun moved(t: Double) = MixCourse(from + t - middle, step, v)
    fun at(t: Double): Double { val x = (t - from) / step; if (x <= 0) return 0.0; val i = x.toInt(); return if (i + 1 < v.size) v[i] + (v[i + 1] - v[i]) * (x - i) else 1.0 }
}
