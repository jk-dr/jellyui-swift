package app.monarth.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin

// The lyrics' timing, apart from their drawing: which line is sung, where the light stands on a word, how a letter rises.

/** The playing time of ONE song. Once another song is on, it stays where it was: lyrics fading out after a skip keep still instead
 *  of jumping back to their first line with the new song's 0:00. */
class SongTime(private val song: String?) {
    private var last = PlayerModel.now
    private val shown: Boolean get() = song == null || PlayerModel.current?.id == song
    /** (in a join both songs go on, whichever is the one on the screen) */
    private val on: Boolean get() = shown || PlayerModel.blend?.let { it.a.id == song || it.b.id == song } == true
    private var lastAhead: Double? = null
    /** the place the words are shown for: a moment ahead of what is heard */
    val ahead: Double get() { val t = PlayerModel.blendPlace(song, Lyr.ahead); if (t != null) lastAhead = t else if (shown) lastAhead = PlayerModel.ahead(Lyr.ahead); return minOf(lastAhead ?: (last + Lyr.ahead), (hush ?: Double.MAX_VALUE) + 0.1) } // (the last word is filled, no other begins)
    private var lastHush: Double? = null
    /** in a join: the place from which its singer is silent; it stays so for the lines as they go */
    val hush: Double? get() { val h = PlayerModel.hush(song); if (h != null) lastHush = h else if (shown) lastHush = null; return lastHush }
    /** two songs run into one another: the time can jump back without anyone skipping */
    val mixing: Boolean get() = on && PlayerModel.joining
    val loop: Pair<MixJoin.Loop, Boolean>? get() = if (shown) PlayerModel.loop(Lyr.ahead) else null
    val lead: Double? get() = PlayerModel.lead(song)
    val isPlaying: Boolean get() = on && PlayerModel.isPlaying
    /** (lines left behind keep their brightness: they are not dimmed as paused ones are) */
    val dimmed: Boolean get() = on && !PlayerModel.lit
}

/** The sung line and the line to scroll to, changed only at the lines' own starts: nothing is polled frame by frame.
 *  `at`: the place the words are shown for, `wall`: any clock in seconds, `most`: the longest it may sleep. */
class LyricsClock(private val at: () -> Double, private val playing: () -> Boolean, private val wall: () -> Double, private val most: () -> Double = { 0.25 },
    /** the bar that repeats in a join, and whether it is going round */ private val loop: () -> Pair<MixJoin.Loop, Boolean>? = { null },
    /** a song coming in cut up: where it will really play on from */ private val lead: () -> Double? = { null },
    /** the place from which the singer is silent in a join */ private val hush: () -> Double? = { null }) {
    var idx by mutableIntStateOf(-1); private set
    var sidx by mutableIntStateOf(-1); private set
    /** a line before the sung one whose last words are still filling: it stays lit, full size, until they are sung */
    var fill by mutableIntStateOf(-1); private set
    /** the last change of the sung line was a jump (back, or past more than one line: a seek), not the song moving on */
    var jumped by mutableStateOf(false); private set
    /** the line that last finished filling by itself: it shrinks and blurs as always, even just after a seek (when the others are set at once) */
    var filled by mutableIntStateOf(-1); private set

    private var starts = DoubleArray(0)
    private var sstarts = DoubleArray(0)
    private var ends = DoubleArray(0)
    private var sung = DoubleArray(0)
    private class Pin(val i: Int, val from: Double, val at: Double)
    /** the line that was tapped, and the time the song was sent to (a second before it): it is the sung line from the tap on, so the
     *  line above doesn't light up and the column doesn't move up for that second */
    private var pin: Pin? = null
    /** the line it will really be sung from, where the lines wait until it is */
    private var wait: Int? = null
    fun hold(i: Int, from: Double) { pin = Pin(i, from, wall()); filled = -1 }

    fun set(lines: List<LyricLine>) { starts = Lyr.activeStarts(lines); sstarts = Lyr.scrollStarts(lines); ends = Lyr.ends(lines); sung = Lyr.monotone(lines.map { it.t ?: Lyr.NEVER }); wait = null; step() }

    /** Updates the sung line and the scroll target; returns how long (in seconds) to sleep before the next boundary. */
    fun step(): Double {
        val t = at()
        var i = Lyr.indexAt(starts, t)
        // (over once the song has reached the line, or was moved somewhere else)
        pin?.let { p -> if (i >= p.i || (t < p.from - 0.3 && wall() - p.at > 0.6)) pin = null }
        pin?.let { i = it.i }
        var s = maxOf(i, if (pin == null) Lyr.indexAt(sstarts, t) else i)
        // a bar goes round in a join: its lines stay lit where they are (their words fill again with each repeat), and the line after
        // it, which is never sung, doesn't come. Sung over two lines, the column stays at the first of them from before the first repeat
        // on: both are in view
        if (pin == null) loop()?.let { (l, on) ->
            val h = Lyr.held(sung, ends, l.from, l.to) ?: return@let
            if (on || i >= h.last && h.first < h.last) {
                sidx = h.first
                if (idx != h.last) { jumped = false; idx = h.last }
                fill = if (h.first < h.last) h.first else -1
                return if (playing()) 0.04 else 0.25
            }
            i = minOf(i, h.last); s = minOf(s, h.first)
        }
        // the lines before the one it will be sung from run by above it
        if (pin == null) lead()?.let { p ->
            val k = maxOf(0, Lyr.indexAt(sung, p + 0.05))
            wait = if (k in ends.indices && ends[k].isFinite() && ends[k] <= p + 0.1 && k + 1 < sung.size) k + 1 else k
        } else wait = null
        wait?.let { w -> if (s >= w) wait = null else s = w }
        // the singer has gone: no line after the last one he sang comes, also while this one is still being sung
        if (pin == null) hush()?.let { h -> val k = Lyr.indexAt(sung, h - 0.05); i = minOf(i, k); s = minOf(s, k) }
        val moved = i != idx
        if (moved) { jumped = i < idx || i > idx + 1; idx = i }
        if (s != sidx) sidx = s
        // the line before still filling (its last word ends after now); also above a tapped line, whose song starts a second before it
        val f = (i - 1 downTo maxOf(0, i - 2)).firstOrNull { it < ends.size && ends[it] > t } ?: -1
        if (f != fill) {
            val own = !moved && fill in ends.indices && ends[fill] <= t && ends[fill] > t - 0.5 // its words ran out (not a seek past them)
            filled = if (own) fill else -1
            fill = f
        }
        // sleep until the next boundary (either list, or the filling line's end), capped so a seek or pause is noticed within 0.25 s
        if (!playing()) return 0.25
        val next = minOf(starts.getOrElse(i + 1) { Double.MAX_VALUE }, sstarts.getOrElse(s + 1) { Double.MAX_VALUE }, if (f >= 0) ends[f] else Double.MAX_VALUE)
        return (next - t).coerceIn(0.008, most())
    }
}

/** How a line looks: from its place against the sung one. `level`: 1 the sung line (and those behind it), the ink's dim the next two,
 *  half of it the others. */
data class RowLook(val active: Boolean, val level: Double, val soft: Boolean)
fun rowLook(lines: List<LyricLine>, i: Int, idx: Int, fill: Int, synced: Boolean, dim: Double): RowLook {
    if (!synced) return RowLook(true, 0.9, false)
    // still filling after the next line began: lit and full size until done. (A bar that repeats in a join: all of its lines, also
    // those between its first and its last)
    val lit = i == idx || fill in 0..i && i < idx
    // in focus: the sung line, the next one, and up to two more starting within 2.5 s of it. Before the first line (idx -1) the
    // first line counts as the sung one, so its next line is already sharp
    val focus = maxOf(idx, 0)
    val near = i > idx && (i <= focus + 1 || (i <= focus + 2 && (lines[i].t ?: Lyr.NEVER) - (lines[focus].t ?: 0.0) <= 2.5))
    return RowLook(lit, if (lit || (i < idx && lines[i].words != null)) 1.0 else if (i in idx + 1..idx + 2) dim else dim / 2, !lines[i].brk && !lit && !near)
}

// MARK: - The light along a word

/** 0...1, eased both ways */
fun ease(u: Double): Double = 0.5 - 0.5 * cos(PI * u.coerceIn(0.0, 1.0))

/** Where the middle of a word's soft edge is (from its left) at a time after the word's start: straight across a plain word;
 *  through each syllable's place at its own start for a word sung in syllables, held through any gap between them.
 *  Before the word it comes in at the word's first speed, after it it leaves at the last.
 *  `x`: where the character c begins, from the word's left. */
class Sweep(w: LyricWord, val W: Double, val dur: Double, x: (Int) -> Double) {
    private val T: DoubleArray
    private val P: DoubleArray
    val v0: Double
    val v1: Double

    init {
        val tm = mutableListOf(0.0); val ps = mutableListOf(0.0)
        val pt = w.pt
        if (pt != null && pt.size > 1) {
            fun add(a: Double, v: Double) { tm += maxOf(tm.last(), minOf(dur, a)); ps += maxOf(ps.last(), v) }
            for (i in 1 until pt.size) {
                val v = x(pt[i].c)
                add(pt[i - 1].e - w.t, v)
                if (pt[i].t - w.t > tm.last()) add(pt[i].t - w.t, v)
            }
            add(dur, W)
        } else { tm += dur; ps += W }
        T = tm.toDoubleArray(); P = ps.toDoubleArray()
        val moving = (1 until T.size).filter { P[it] > P[it - 1] }
        fun speed(i: Int?) = if (i == null) W / dur else (P[i] - P[i - 1]) / maxOf(0.001, T[i] - T[i - 1])
        v0 = speed(moving.firstOrNull()); v1 = speed(moving.lastOrNull())
    }

    private fun map(a: DoubleArray, b: DoubleArray, x: Double): Double {
        for (i in 1 until a.size) if (x <= a[i]) return if (a[i] > a[i - 1]) b[i - 1] + (b[i] - b[i - 1]) * (x - a[i - 1]) / (a[i] - a[i - 1]) else b[i]
        return b.last()
    }

    /** the edge's middle at rel seconds after the word's start (-inf / +inf: not in or past the word yet) */
    fun mid(rel: Double, edge: Double): Double {
        val lead = minOf(0.35, (edge / 2) / maxOf(1.0, v0)); val trail = minOf(0.35, (edge / 2) / maxOf(1.0, v1))
        return when { rel < -lead -> Double.NEGATIVE_INFINITY; rel > dur + trail -> Double.POSITIVE_INFINITY; rel < 0 -> v0 * rel; rel > dur -> W + v1 * (rel - dur); else -> map(T, P, rel) }
    }
    /** when the edge's middle reaches x (for the letter jump) */
    fun time(at: Double): Double = map(P, T, at).coerceIn(0.0, dur)
}

/** The letter jump: a word of n letters sung for at least max(360, 240 + 40 n) ms has its letters rise one after another. */
fun jumpNeed(n: Int): Double = maxOf(0.36, 0.24 + 0.04 * n)
fun isJumpy(w: LyricWord): Boolean { val n = w.w.count { !it.isWhitespace() }; return w.e != null && n >= 3 && w.end - w.t >= jumpNeed(n) }
/** how high a jumping word's letters go, in the text's own size */
fun jumpHeight(n: Int, dur: Double): Double = minOf(0.075, 0.035 + 0.025 * ln(maxOf(1.0, dur / jumpNeed(n))))
/** a letter's rise (0...1) at rel seconds after the word's start; `pk`: when the light reaches it, `n`: the word's letters */
fun letterRise(rel: Double, pk: Double, dur: Double, n: Int): Double {
    val r = minOf(0.45, maxOf(0.11, 0.06 * (n - 1), 1.2 * dur / n))
    val f = maxOf(0.08, minOf(r * 0.75, dur - pk)); val t0 = maxOf(-0.45, pk - r)
    return if (rel < t0 || rel > pk + f) 0.0 else if (rel <= pk) ease((rel - t0) / maxOf(0.001, pk - t0)) else ease(1 - (rel - pk) / f)
}
/** a plain sung word sits 0.05 em higher: up over 0.3 s from 0.15 s before it, down over 0.32 s after it */
fun wordRise(rel: Double, dur: Double): Double {
    val top = maxOf(0.3, dur); val a = rel + 0.15
    return if (a <= 0) 0.0 else if (a < 0.3) ease(a / 0.3) else if (a < top) 1.0 else ease(1 - (a - top) / 0.32)
}

/** Whether anything moves at `t` in a sung line, and how long until that may change. */
fun stirring(words: List<LyricWord>, t: Double): Pair<Boolean, Double> {
    var next = Double.MAX_VALUE; var end = -Double.MAX_VALUE
    for (w in words) { val a = w.t - 0.5; val b = w.end + 0.55; if (t < a) next = minOf(next, a) else if (t < b) end = maxOf(end, b) }
    return if (end > t) true to end - t else false to next - t
}

/** The three dots of a long silence: how far each (i) is lit at `t`, and how much it swells. */
fun dot(l: LyricLine, i: Int, t: Double): Pair<Double, Double> {
    val from = l.t ?: 0.0; val to = l.until ?: l.e ?: (from + 1)
    val q = (((t - from) / maxOf(0.5, to - from)).coerceIn(0.0, 1.0) * 3 - i).coerceIn(0.0, 1.0)
    return 0.28 + 0.72 * q to 1 + 0.6 * if (q > 0 && q < 1) sin(PI * q) else 0.0
}

/** How far the lines have slid by themselves in the last fifth of a second (nothing is redrawn for it). Times in seconds. */
class Slide {
    private class At(val at: Double, val y: Float)
    private val past = ArrayDeque<At>()
    fun at(y: Float, own: Boolean, now: Double) {
        if (own) { past.clear(); return } // moved by the person's own finger
        while (past.isNotEmpty() && now - past.first().at > 0.5) past.removeFirst()
        past.addLast(At(now, y))
    }
    /** `most`: further than this is a jump after a seek, not a slide */
    fun moved(now: Double, most: Float): Float {
        val last = past.lastOrNull() ?: return 0f
        if (now - last.at >= 0.2) return 0f // at rest since
        val then = past.lastOrNull { now - it.at >= 0.2 } ?: past.first()
        val d = last.y - then.y
        return if (d > 0 && d < most) d else 0f
    }
}
