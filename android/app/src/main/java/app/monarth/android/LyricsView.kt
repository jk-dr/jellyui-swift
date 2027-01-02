package app.monarth.android

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.BreakIterator
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Fullscreen lyrics, built for 120 Hz without dropped frames:
//  - Every line's text is laid out once, before it is needed. Lines never relayout when they become current, so nothing jumps.
//  - The word wipe, the soft edge and the letter jump are drawn straight from the laid-out text: per frame there is no layout and no
//    recomposition, only drawing of the single sung line.
//  - Which line is sung is not polled per frame: LyricsClock sleeps until the next line's start (or a seek / pause).
//  - Only the lines around the sung one (or on screen) exist; the heights of all are known, so the column's places are exact.

/** the web's slide */
val GLIDE = CubicBezierEasing(0.45f, 0.05f, 0.15f, 1f)

// MARK: - A line's text, laid out

/** One word's stretch on one visual line. */
private class Piece(val word: LyricWord, val start: Int, val end: Int, val from: Int, val to: Int, val left: Float, val right: Float, val base: Float, val rtl: Boolean, val sweep: Sweep, val letters: List<Letter>?)
private class Letter(val start: Int, val end: Int, val x: Float, val peak: Double)

/** The laid-out words of a line (or its backing vocals). */
class RowText(private val words: List<LyricWord>?, plain: String, width: Int, val size: Float, gap: Float, face: android.graphics.Typeface?) {
    private val text: String = words?.joinToString("") { it.w } ?: plain
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        typeface = face; textSize = size; hinting = Paint.HINTING_OFF
        fontFeatureSettings = "'liga' 0, 'clig' 0" // f and i (or l) stay two letters: joined into one shape they would light and jump as one
    }
    private val layout: StaticLayout = run {
        // left to right or not, the lines keep to the left, as the column does
        val rtl = TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(text, 0, text.length)
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width).setLineSpacing(gap, 1f).setIncludePad(false).setUseLineSpacingFromFallbacks(true)
            .setAlignment(if (rtl) android.text.Layout.Alignment.ALIGN_OPPOSITE else android.text.Layout.Alignment.ALIGN_NORMAL).build()
    }
    val height: Int = layout.height

    private val pieces: List<Piece> by lazy(LazyThreadSafetyMode.NONE) {
        val out = mutableListOf<Piece>()
        var c = 0
        for (w in words ?: emptyList()) {
            val a = c; val b = a + w.w.length; c = b
            if (b == a) continue
            for (line in layout.getLineForOffset(a)..layout.getLineForOffset(b - 1)) {
                val from = layout.getLineStart(line); val to = layout.getLineEnd(line)
                val s = maxOf(a, from); val e = minOf(b, to)
                if (e <= s) continue
                fun x(i: Int) = if (i >= to) (if (layout.isRtlCharAt(maxOf(0, i - 1))) layout.getLineLeft(line) else layout.getLineRight(line)) else layout.getPrimaryHorizontal(i)
                val x0 = x(s); val x1 = x(e); val left = minOf(x0, x1); val right = maxOf(x0, x1); val W = maxOf(1f, right - left).toDouble()
                // a word broken over two lines (or a whole line with no spaces): each part is sung for its share of the letters, in turn
                val whole = maxOf(0.05, w.end - w.t); val n = (b - a).toDouble()
                val part = if (s == a && e == b || w.pt != null) w else w.copy(t = w.t + whole * (s - a) / n, e = w.t + whole * (e - a) / n)
                val dur = maxOf(0.05, part.end - part.t)
                val sweep = Sweep(part, W, dur) { k -> if (a + k <= s) 0.0 else if (a + k >= e) W else abs(x(a + k) - x0).toDouble() }
                val letters = if (!isJumpy(part)) null else buildList<Letter> {
                    val it = BreakIterator.getCharacterInstance(); it.setText(text.substring(s, e))
                    var p = it.first(); var q = it.next()
                    while (q != BreakIterator.DONE) {
                        val l = x(s + p); val r = x(s + q)
                        add(Letter(s + p, s + q, minOf(l, r), sweep.time((l + r) / 2.0 - left))); p = q; q = it.next()
                    }
                }
                out += Piece(part, s, e, from, to, left, right, layout.getLineBaseline(line).toFloat(), layout.isRtlCharAt(s), sweep, letters)
            }
        }
        out
    }

    private val edge = size * 0.9f // the soft edge's width
    private var soft: Shader? = null
    private var softFor = 0L
    private val move = Matrix()

    /** lit -> unlit along a smoothstep curve (no visible band at either end of the edge), its middle at `mid` */
    private fun light(lit: Int, unlit: Int, mid: Float): Shader {
        val k = (lit.toLong() shl 32) or (unlit.toLong() and 0xFFFFFFFFL)
        val g = soft.takeIf { softFor == k } ?: run {
            val a1 = lit ushr 24; val a0 = unlit ushr 24
            fun at(u: Float): Int { val m = 1 - u * u * (3 - 2 * u); return ((a0 + (a1 - a0) * m).roundToInt() shl 24) or (lit and 0xFFFFFF) }
            // from a strip of the shades, not a gradient of many steps: that made a program for the graphics chip so big that some drivers
            // (the emulator's) died of it. It is also less work
            BitmapShader(Bitmap.createBitmap(IntArray(STRIP) { at(it / (STRIP - 1f)) }, STRIP, 1, Bitmap.Config.ARGB_8888), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also { soft = it; softFor = k }
        }
        move.setScale(edge / STRIP, 1f); move.postTranslate(mid - edge / 2, 0f); g.setLocalMatrix(move)
        return g
    }

    /** `t`: the song's time, or infinity for a line that is not sung: plain, fully lit (its level dims it). */
    fun draw(c: android.graphics.Canvas, t: Double, ink: Ink, k: Double) {
        val lit = ink.color(k).toArgb()
        paint.shader = null; paint.color = lit
        if (t == Double.POSITIVE_INFINITY || words == null) { layout.draw(c); return }
        val unlit = ink.color(k * ink.dim).toArgb()
        for (p in pieces) {
            val rel = t - p.word.t; val dur = p.sweep.dur
            // most words of the line are well past or well ahead: plainly lit or plainly dim, with nothing to work out
            if (rel < -0.5 || rel > maxOf(dur, 0.3) + 0.5) { fill(p, if (rel < 0) unlit else lit, null); run(c, p, 0f); continue }
            // the middle of the soft edge, from the word's left: crosses the word while it is sung (through its syllables' times)
            val mid = p.sweep.mid(rel, edge.toDouble())
            val x0 = p.left + mid - edge / 2; val x1 = x0 + edge
            if (x1 <= p.left) fill(p, unlit, null) else if (x0 >= p.right) fill(p, lit, null) else fill(p, lit, light(lit, unlit, (p.left + mid).toFloat()))
            val ls = p.letters
            if (ls != null && rel > -0.45 && rel < dur + 0.45) {
                val up = jumpHeight(ls.size, dur) * size
                lifted(c, p) { for (l in ls) c.drawTextRun(text, l.start, l.end, p.from, p.to, l.x, p.base - (up * letterRise(rel, l.peak, dur, ls.size)).toFloat(), p.rtl, paint) }
            } else {
                val y = if (ls != null) 0.0 else wordRise(rel, dur)
                if (y > 0) lifted(c, p) { run(c, p, (0.05 * size * y).toFloat()) } else run(c, p, 0f)
            }
        }
        paint.shader = null
    }
    private fun fill(p: Piece, color: Int, s: Shader?) { paint.shader = s; paint.color = if (s != null) -0x1000000 or (color and 0xFFFFFF) else color }
    private fun run(c: android.graphics.Canvas, p: Piece, up: Float) = c.drawTextRun(text, p.start, p.end, p.from, p.to, p.left, p.base - up, p.rtl, paint)
    /** Text on a level line is put on whole pixels, so a slow rise went up in steps. Tilted by a hair (a tenth of a pixel over the
     *  word) it is drawn where it is asked to be. */
    private inline fun lifted(c: android.graphics.Canvas, p: Piece, f: () -> Unit) {
        val mx = (p.left + p.right) / 2
        c.save(); c.translate(0f, -mx * TILT); c.skew(0f, TILT); f(); c.restore()
    }
    private companion object { const val TILT = 0.0006f; const val STRIP = 64 }
}

/** A song's lines laid out for one width: each one's text, height and place in the column. */
class LyricRows(val lines: List<LyricLine>, val width: Int, val size: Float, density: Float) {
    class Row(val main: RowText?, val back: RowText?, val height: Int)
    val gap = 3 * density
    val pad = 25 * density
    val rows: List<Row> = run {
        val face = LyricRows.face
        lines.map { l ->
            if (l.brk) return@map Row(null, null, (size * 1.4f + pad * 2).roundToInt())
            val a = RowText(l.words, l.text, width, size, 6 * density, face)
            val b = l.back?.takeIf { l.words != null && it.isNotEmpty() }?.let { RowText(it, "", width, size * 0.7f, 6 * density, face) }
            Row(a, b, (a.height + pad * 2 + if (b != null) gap + b.height else 0f).roundToInt())
        }
    }
    /** where each line begins, and the end of the last */
    val at = IntArray(lines.size + 1).also { a -> rows.forEachIndexed { i, r -> a[i + 1] = a[i] + r.height } }
    /** the line at this height of the column */
    fun rowAt(y: Float): Int { var lo = 0; var hi = lines.size - 1; while (lo < hi) { val m = (lo + hi + 1) / 2; if (at[m] <= y) lo = m else hi = m - 1 }; return lo }

    companion object {
        private val face by lazy { ResourcesCompat.getFont(App.ctx, R.font.lato_black) }
        private val kept = ArrayDeque<LyricRows>()
        /** the lines laid out, now or from before (the bar has the playing and the next song's ready before the screen opens) */
        fun of(lines: List<LyricLine>, width: Int, size: Float, density: Float): LyricRows {
            synchronized(kept) { kept.firstOrNull { it.lines === lines && it.width == width && it.size == size } }?.let { return it }
            val r = LyricRows(lines, width, size, density)
            synchronized(kept) { kept.addFirst(r); while (kept.size > 4) kept.removeLast() }
            return r
        }
    }
}

/** the lyrics' letter size, and the room a line has in a column this wide: 18 each side, and 28 so the sung line can grow */
const val LYRIC_SIZE = 30
fun lyricWidth(column: Dp): Dp = column - 36.dp - 28.dp
/** the empty margin right of the column, where a swipe moves the queue */
val LYRIC_EDGE = 46.dp
/** Where a place in one layout of the lines is in another: the same line, as far down it. `from`, `to`: where each line begins, and the end. */
fun samePlace(from: IntArray, to: IntArray, y: Float): Float {
    if (from.size < 2 || from.size != to.size) return y
    var i = 0; while (i < from.size - 2 && from[i + 1] <= y) i++
    return to[i] + (y - from[i]) / maxOf(1, from[i + 1] - from[i]) * (to[i + 1] - to[i])
}
/** lays a song's lines out ahead of the full screen (off the main thread), for a column this wide */
fun warmLyrics(lines: List<LyricLine>, column: Int, d: Density) { with(d) { LyricRows.of(lines, lyricWidth(column.toDp()).roundToPx(), LYRIC_SIZE.sp.toPx(), density) } }

// MARK: - A line

/** what a line needs besides its own look, the same for all of them */
private class RowsHost(val time: SongTime) { /** on screen, or nearly */ var near: (Int) -> Boolean = { true }; var snap: (Int) -> Boolean = { false }; var tap: (Int, Float) -> Unit = { _, _ -> } }

@Composable
private fun LyricRow(i: Int, line: LyricLine, row: LyricRows.Row, geo: LyricRows, ink: Ink, look: RowLook, running: Boolean, paused: () -> Float, host: RowsHost) {
    val active = look.active; val level = if (!line.brk) look.level.toFloat() else if (active) 1f else 0f
    val was = remember { Look(look) }
    // the line that becomes current takes its full colour at once (a fade made the words hard to follow); the others ease over 0.7 s
    if (was.look != look) {
        val snap = host.snap(i)
        if (was.look.level != look.level || line.brk) { was.levelNow = active && !snap; was.levelQuick = snap }
        if (was.look.active != active) was.sizeQuick = snap
        if (was.look.soft != look.soft) was.blurQuick = snap
        was.look = look
    }
    val shade = remember { Animatable(level) }
    val levelNow = was.levelNow
    LaunchedEffect(level, levelNow) { if (levelNow) shade.snapTo(level) else shade.animateTo(level, if (was.levelQuick) QUICK else tween(700, easing = EaseInOut)) }
    // growing: done in 0.5 s, so the line is at full size (it turns current 0.65 s ahead) before its first word is sung; shrinking
    // keeps the slow 0.8 s
    val grow = remember { Animatable(if (active) 1f else 0f) }
    LaunchedEffect(active) { val to = if (active) 1f else 0f; grow.animateTo(to, if (active) tween(500, easing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)) else if (was.sizeQuick) QUICK else tween(800, easing = GLIDE)) }
    // out of focus: sharp at once when it comes into focus; going out, it first finishes shrinking (0.8 s), then blurs over 0.7 s
    val blur = remember { Animatable(if (look.soft) 1f else 0f) }
    LaunchedEffect(look.soft) { val to = if (look.soft) 1f else 0f; blur.animateTo(to, if (was.blurQuick) QUICK else if (look.soft) tween(700, 840, EaseInOut) else tween(250, easing = EaseOut)) }
    // a long silence's dots come up softly each time, but are simply there when the app has just come back (the lyrics are then put up afresh)
    val up = remember { Animatable(if (active && android.os.SystemClock.uptimeMillis() - cameBack < 1500) 1f else 0f) }
    if (line.brk) LaunchedEffect(active) { if (active) up.animateTo(1f, tween(600, easing = EaseInOut)) else up.snapTo(0f) }

    val frame = remember { mutableIntStateOf(0) }
    if (active) {
        val words = remember(line) { (line.words ?: emptyList()) + (line.back ?: emptyList()) }
        // redrawn every frame, but only while one of its words is moving (coming in, being filled, settling). In the pauses between
        // words, and after the last one until the next line, nothing changes and nothing is drawn.
        if (running && (words.isNotEmpty() || line.brk)) LaunchedEffect(line, LowPower.on) {
            // the dots light and swell over seconds: 30 times a second is as smooth, and the whole screen is drawn half as often
            val gap = if (LowPower.on || line.brk) 31_000_000L else 0L; var last = 0L; var moving = false
            while (true) {
                val (m, wait) = if (line.brk) true to 1.0 else stirring(words, host.time.ahead)
                if (m || moving) {
                    var drew = false
                    withFrameNanos { n -> if (n - last >= gap) { last = n; frame.intValue++; drew = true } }
                    if (drew && gap > 0) delay(20)
                }
                // looked at again within 0.15 s whatever happens: a seek can land anywhere
                else delay((wait.coerceIn(0.01, if (host.time.mixing) 0.04 else 0.15) * 1000).toLong())
                moving = m
            }
        }
        // a seek (a line tapped, or the bar) while paused: the paused line is redrawn at the new place
        else if (words.isNotEmpty() || line.brk) LaunchedEffect(line) { snapshotFlow { PlayerModel.position to PlayerModel.seeks }.collect { frame.intValue++ } }
    }

    val sigma = geo.size * 0.1f
    Box(Modifier.graphicsLayer {
        val shown = if (line.brk) (if (active) up.value else if (levelNow) level else shade.value) else if (levelNow) level else shade.value
        // paused: every line at 7 %, faded in and out
        val dark = paused()
        alpha = (shown + (0.07f - shown) * dark).coerceIn(0f, 1f).let { if (line.brk && !active) minOf(it, shown) else it }
        compositingStrategy = CompositingStrategy.ModulateAlpha
        transformOrigin = TransformOrigin(0f, 0.5f)
        if (!line.brk) { val s = 1 + 0.08f * grow.value; scaleX = s; scaleY = s }
        val b = if (host.near(i)) blur.value * sigma else 0f // (each blurred line is a picture of its own: none for those out of sight)
        // (Android's blur is given a radius it turns into a spread; this is the radius for the spread wanted)
        renderEffect = if (b > 0.6f) ((b - 0.5f) / 0.57735f).let { BlurEffect(it, it, TileMode.Decal) } else null
    }.semantics { if (!line.brk) contentDescription = line.text; role = Role.Button; testTag = "lyric-$i"; onClick { host.tap(i, Float.MAX_VALUE); true } }
        .drawBehind {
            frame.intValue
            val t = if (active) host.time.ahead else if (line.brk) Double.MAX_VALUE else Double.POSITIVE_INFINITY
            if (line.brk) dots(line, t, ink, geo.size) else drawIntoCanvas { c ->
                val n = c.nativeCanvas
                n.save(); n.translate(0f, geo.pad); row.main?.draw(n, t, ink, 1.0)
                if (row.back != null) { n.translate(0f, row.main!!.height + geo.gap); row.back.draw(n, t, ink, 0.7) }
                n.restore()
            }
        })
}
private class Before { var geo: LyricRows? = null; var scroll: ScrollState? = null; var viewH = 0; var top = 0; var up = false }
private class Look(var look: RowLook) { var levelNow = false; var levelQuick = false; var sizeQuick = false; var blurQuick = false }
/** a seek to somewhere else: every line takes its new look quickly, together */
private val QUICK = tween<Float>(300, easing = EaseOut)

/** when the lyrics were last put up afresh because the app came back */
internal var cameBack = -10_000L

/** Three dots for a long silence: each in turn lights over its third of the break and swells as it does. */
private fun DrawScope.dots(l: LyricLine, t: Double, ink: Ink, s: Float) {
    for (i in 0 until 3) {
        val (light, swell) = dot(l, i, t)
        drawCircle(ink.color(light), (s * 0.25 * swell).toFloat(), Offset(s * 0.2f + s * 0.25f + i * s * 1.1f, size.height / 2))
    }
}

// MARK: - The column

/** `song`: whose lines these are. `tappable`: false while they fade out. `unseen`: covered (the full queue) or fading out: the words stop being drawn. `anchor`: where the
 *  sung line rests, down the column (0.4; higher while the small queue covers the lower part). */
@Composable
fun LyricsView(lines: List<LyricLine>, song: String?, modifier: Modifier = Modifier, unseen: Boolean = false, tappable: Boolean = true, topInset: Dp = 40.dp, bottomInset: Dp = 200.dp, anchor: Float = 0.4f,
    /** over the small queue: how much of the column is clear of the controls */ shown: Dp? = null) = BoxWithConstraints(modifier) {
    if (lines.isEmpty()) return@BoxWithConstraints
    val d = LocalDensity.current
    val geo = with(d) { val w = lyricWidth(maxWidth).roundToPx(); val s = LYRIC_SIZE.sp.toPx(); remember(lines, w, s) { LyricRows.of(lines, maxOf(1, w), s, density) } }
    val viewH = constraints.maxHeight
    val top = with(d) { topInset.roundToPx() }; val foot = with(d) { bottomInset.roundToPx() }
    val total = maxOf(viewH, top + geo.at.last() + foot)
    val synced = remember(lines) { lines.any { it.t != null } }
    val first = remember(lines) { lines.indexOfFirst { !it.brk }.coerceAtLeast(0) }

    val time = remember { SongTime(song) }
    val now = remember { { System.nanoTime() / 1e9 } }
    val clock = remember { LyricsClock({ time.ahead }, { time.isPlaying }, now, { if (time.mixing) 0.04 else 0.25 }, { time.loop }, { time.lead }, { time.hush }) }
    // the sung line now, before the first frame: the screen opens at it
    remember(lines) { clock.set(lines) }
    /** The line the column rests at: the clock's, a moment ahead of the singing. Over the small queue, if what is still sung and that line
     *  don't both fit, it waits until the old one is sung out, and then goes there in one movement (it went, was held back, and settled). */
    fun goal(): Int {
        val s = clock.sidx; val i = clock.idx
        if (shown == null || i < 0 || s <= i || s >= lines.size) return s
        val a = if (clock.fill >= 0) min(clock.fill, i) else i
        return with(d) { if (geo.at[s + 1] - geo.at[a] - 50.dp.toPx() <= shown.toPx() - viewH * 0.09f) s else i }
    }
    val stands = remember(geo) { floatArrayOf(0f) } // how much lower the column stands now
    fun place(i: Int, a: Float = anchor, keep: Boolean = false, same: Boolean = false): Int { val r = i.coerceIn(0, lines.size - 1); return (top + geo.at[r] + geo.rows[r].height * a - viewH * a).let { y ->
        // over the small queue everything that is being sung stays in view
        if (shown == null || r != goal() || clock.idx < 0) y
        else y - with(d) { sungShift(geo.at, r, clock.idx, clock.fill, y.coerceAtLeast(0f) - top, 25.dp.toPx(), viewH * 0.09f, shown.toPx(), if (keep) stands[0] else null, same, 40.dp.toPx()).also { stands[0] = it } }
    }.roundToInt().coerceIn(0, total - viewH) }
    var browsing by remember { mutableStateOf(false) } // the person is scrolling the lyrics
    // the window changed size (unfolded, turned): scrolled by hand, the same words stay where they were
    val was = remember { Before() }
    val scroll = remember(geo) {
        val o = was.geo; val s = was.scroll
        ScrollState(if (o != null && s != null && o.lines === lines && (browsing || !synced)) Snapshot.withoutReadObservation { samePlace(o.at, geo.at, s.value + was.viewH * 0.4f - was.top) + top - viewH * 0.4f }.roundToInt().coerceIn(0, total - viewH)
        else if (synced && goal() >= 0) place(goal()) else 0)
    }
    SideEffect { was.geo = geo; was.scroll = scroll; was.viewH = viewH; was.top = top }
    LaunchedEffect(viewH) { if (was.up && synced && !browsing && goal() >= 0) scroll.scrollTo(place(goal())); was.up = true }

    class Hand { var hold = 0.0; var seekedAt = -10.0; val openedAt = now(); var sidx = goal(); /** where the column was last sent */ var aim = -1 }
    val hand = remember { Hand() }
    val slide = remember { Slide() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val restart = remember { mutableIntStateOf(0) }

    // the clock rests while nobody sees the app, and starts again at once after a seek, a pause, or new lines
    val owner = LocalLifecycleOwner.current
    val playing = time.isPlaying
    LaunchedEffect(lines, playing, restart.intValue) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) delay((clock.step() * 1000).toLong().coerceAtLeast(1)) } }
    // a seek (the bar let go, a line tapped, the lock screen) begins, and lands: the lines are set for the new place at once
    val seeks = PlayerModel.seeks; val starts = PlayerModel.seekStarts
    val seen = remember { intArrayOf(seeks, starts) }
    if (seen[0] != seeks || seen[1] != starts) { seen[0] = seeks; seen[1] = starts; hand.seekedAt = now(); hand.hold = 0.0 }
    LaunchedEffect(seeks, starts) { clock.step(); restart.intValue++ }

    fun go(i: Int, keep: Boolean = false): Int = place(i, keep = keep).also { hand.aim = it }
    // the lines move to the next one
    LaunchedEffect(goal(), geo) {
        val old = hand.sidx; val new = goal()
        if (!synced || old == new) return@LaunchedEffect
        hand.sidx = new
        if (now() < hand.hold) return@LaunchedEffect
        browsing = false
        if (new < 0) { if (old > 0) scroll.scrollTo(0); return@LaunchedEffect }
        // just opened, back, or further on than the next lines (a seek, back from the background): straight there (no
        // glide). Opened: only while the lines are being put at their place; the song then moving on to its next line glides as always
        val opening = now() - hand.openedAt < 0.8 && (old < 0 || new > old + 1)
        // a bar that repeats in a join, or the small queue opened (the line still sung is back in its place): a line or two back, by a short glide
        if (new < old && old - new <= 4 && (time.mixing || clock.sidx >= old) && now() - hand.seekedAt > 1.0) { scroll.animateScrollTo(go(new), tween(400, easing = GLIDE)); return@LaunchedEffect }
        if (new < old || opening || new > old + 3) scroll.scrollTo(go(new))
        else scroll.animateScrollTo(go(new, keep = true), tween(800, easing = GLIDE))
    }
    // over the small queue: the line now sung is not in view where the column stands (otherwise it stays: one movement for each line)
    LaunchedEffect(clock.idx, clock.fill) {
        if (shown == null || !synced || browsing || now() < hand.hold || goal() < 0 || goal() != hand.sidx) return@LaunchedEffect
        val to = place(goal(), keep = true, same = true)
        if (abs(to - hand.aim) > 2) { hand.aim = to; scroll.animateScrollTo(to, tween(800, easing = GLIDE)) }
    }
    // the small queue opened or closed: the sung line glides to its new resting place, with the queue's own curve
    val firstAnchor = remember { floatArrayOf(anchor) }
    LaunchedEffect(anchor) {
        if (firstAnchor[0] == anchor) return@LaunchedEffect
        firstAnchor[0] = anchor
        if (synced && goal() >= 0) scroll.animateScrollTo(place(goal(), anchor).also { hand.aim = it }, tween(270, easing = CubicBezierEasing(0.5f, 0f, 0.2f, 1f)))
    }
    LaunchedEffect(scroll) { snapshotFlow { scroll.value }.collect { slide.at(it.toFloat(), browsing, now()) } }

    val idx = clock.idx; val fill = clock.fill
    // a seek to somewhere else: lines ahead go dark and lines behind lit together, quickly. (Only then: the song reaching its next line
    // just after a seek, or a seek to the next line, changes as always)
    val snap = clock.jumped
    val filled = clock.filled
    val host = remember { RowsHost(time) }
    host.snap = { i -> clock.jumped && i != clock.filled }
    val far = with(d) { 120.dp.toPx() }
    host.tap = { row, y ->
        // the lines were sliding up as the finger came down: it is taken for the line that was there when it was aimed, a fifth of a
        // second before, not the one that slid under it
        val i = if (row > 0 && y < slide.moved(now(), far) && !lines[row - 1].brk) row - 1 else row
        lines[i].t?.let { at ->
            val to = maxOf(0.0, at - 1)
            clock.hold(i, to)
            if (clock.sidx == i) { browsing = false; scope.launch { scroll.animateScrollTo(place(i), tween(400, easing = GLIDE)) } }
            PlayerModel.seek(to); hand.hold = 0.0
            scope.launch { delay(60); clock.step(); restart.intValue++ }
        }
    }

    // the soft top: off while the first line is in focus, so close under the title it is whole; it comes in with that line's own blur.
    // By hand at once, so no line runs over the title
    val past = synced && idx > first && fill != first
    val moved by remember(scroll) { derivedStateOf { scroll.value > far / 5 } }
    val byHand = (browsing || !synced) && moved
    val soft = (past || byHand)
    val topFade = remember { Animatable(if (soft) 1f else 0f) }
    LaunchedEffect(soft) {
        val to = if (soft) 1f else 0f
        if (!byHand && snap && filled != first) topFade.animateTo(to, QUICK)
        else topFade.animateTo(to, if (past && !byHand) tween(700, 840, EaseInOut) else tween(250, easing = EaseOut))
    }

    // over the small queue the soft top is half as deep: there is less to see, and more of it is whole
    val short = animateFloatAsState(if (shown != null) 1f else 0f, tween(270), label = "short")
    val canTap = rememberUpdatedState(tappable); val shape = rememberUpdatedState(geo); val list = rememberUpdatedState(scroll)
    val dark = animateFloatAsState(if (time.dimmed) 1f else 0f, tween(400, easing = EaseInOut), label = "paused")
    val paused = remember { { dark.value } }
    val ink = LocalInk.current
    // the lines that exist: 8 above the sung one to 12 below (the screen shows about 4 and 6), and any the finger has brought into view
    val near by remember(geo) { derivedStateOf { val y = scroll.value - top; (geo.rowAt(y.toFloat()) - 1).coerceAtLeast(0)..(geo.rowAt((y + viewH).toFloat()) + 1).coerceAtMost(lines.size - 1) } }
    host.near = { it in near }
    val sidx = clock.sidx
    val range = if (synced) minOf(near.first, maxOf(0, sidx - 8)).coerceAtMost(lines.size - 1)..maxOf(near.last, minOf(lines.size - 1, maxOf(0, sidx) + 12)) else near

    Box(Modifier.fillMaxSize()
        .pointerInput(top) {
            val slop = 8.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(false, PointerEventPass.Initial); val at = down.position
                // a list flung by hand is stopped by a touch, not tapped; one gliding by itself to its next line is (the list keeps
                // that touch to itself, so the tap is told here)
                val y = list.value.value + at.y - top
                var tap = canTap.value && !down.isConsumed && !(browsing && list.value.isScrollInProgress)
                while (true) {
                    val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    if (c.isConsumed) break // the whole screen's own swipe
                    if (!c.pressed) {
                        val g = shape.value; val i = g.rowAt(y)
                        if (tap && c.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis && y in 0f..g.at.last().toFloat()) host.tap(i, y - g.at[i])
                        break
                    }
                    if ((c.position - at).getDistance() > slop) { tap = false; if (abs(c.position.y - at.y) > slop) { hand.hold = now() + 3; browsing = true } }
                }
            }
        }
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent { drawContent(); drawRect(lyricsFade(topFade.value, short.value, size), blendMode = BlendMode.DstIn) }
        .verticalScroll(scroll)) {
        Layout({
            for (i in range) key(i) {
                val look = rowLook(lines, i, idx, fill, synced, ink.dim)
                LyricRow(i, lines[i], geo.rows[i], geo, ink, look, playing && !unseen && look.active && synced, paused, host)
            }
        }) { ms, c ->
            val x = 18.dp.roundToPx(); val w = (c.maxWidth - 2 * x).coerceAtLeast(0)
            val ps = ms.mapIndexed { k, m -> m.measure(Constraints.fixed(w, geo.rows[range.first + k].height)) }
            layout(c.maxWidth, total) { ps.forEachIndexed { k, p -> p.place(x, top + geo.at[range.first + k]) } }
        }
    }
}

/** How far down the column stands over the small queue so that what is being sung is in view. `at`: where each row begins. `s`: the line the
 *  column rests at; `sung`: the one being sung; `fill`: one before it whose last words are still sung (or -1); `scroll`: where the rows'
 *  own top is; `pad`: the empty space above and below a row's words; `top`, `bottom`: the part of the column that is clear to see. */
fun sungShift(at: IntArray, s: Int, sung: Int, fill: Int, scroll: Float, pad: Float, top: Float, bottom: Float, now: Float? = null, same: Boolean = false, slack: Float = 0f): Float {
    fun from(i: Int) = at[i] - scroll + pad
    fun to(i: Int) = at[i + 1] - scroll - pad
    val a = if (fill >= 0) min(fill, sung) else sung; val b = max(s, sung)
    var d = 0f
    // all of it; if that is too much, from the first line still sung on; and in any case the one being sung, from its beginning
    if (to(b) > bottom) d = bottom - to(b)
    if (from(a) + d < top) d = top - from(a)
    if (to(sung) + d > bottom) d = bottom - to(sung)
    if (from(sung) + d < top) d = top - from(sung)
    // One movement for each line: while the column rests at a line (`same`) it stays where it stands (`now`), as long as the line being sung
    // is in view (it settled a little each time an earlier line ended); and a new line needs a good reason to stand elsewhere.
    if (now != null && (same || abs(d - now) < slack) && from(if (same) sung else a) + now >= top - 1 && to(if (same) sung else b) + now <= bottom + 1) return now
    return d
}

/** The column's soft top and bottom: eased curves (no visible band where a straight ramp would end). `top`: how far the soft top is on. */
private fun lyricsFade(top: Float, short: Float, s: Size): Brush {
    fun ss(u: Float): Float { val x = u.coerceIn(0f, 1f); return x * x * (3 - 2 * x) }
    val stops = Array(22) { n ->
        val u = (n % 11) / 10f
        if (n < 11) { val a = ss(u); 0.2f * (1 - 0.55f * short) * u to Color.Black.copy(alpha = a + (1 - a) * (1 - top)) } else (0.68f + 0.32f * u) to Color.Black.copy(alpha = ss(1 - u))
    }
    return Brush.verticalGradient(*stops, startY = 0f, endY = s.height)
}
