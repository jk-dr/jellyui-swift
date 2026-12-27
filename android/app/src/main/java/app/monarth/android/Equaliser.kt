package app.monarth.android

import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.mutableLongStateOf
import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Six bands, each louder or quieter by up to 12 dB: a shelf at either end, bells between them. The whole is turned down by as much as
 *  the loudest part is raised, so that a loud song never distorts. (The same sums as on iPhone.) */
object Eq {
    /** The line drawn through the bands: `u` counts them (0 is the first one's dot), flat outside. Never past the dots it runs between. */
    fun curve(b: List<Double>, u: Double): Double {
        if (u <= 0) return b.first(); if (u >= b.size - 1) return b.last()
        fun slope(i: Int): Double {
            if (i <= 0 || i >= b.size - 1) return 0.0
            val l = b[i] - b[i - 1]; val r = b[i + 1] - b[i]
            return if (l * r <= 0) 0.0 else 2 * l * r / (l + r)
        }
        val i = u.toInt(); val t = u - i; val t2 = t * t; val t3 = t2 * t
        return (2 * t3 - 3 * t2 + 1) * b[i] + (t3 - 2 * t2 + t) * slope(i) + (3 * t2 - 2 * t3) * b[i + 1] + (t3 - t2) * slope(i + 1)
    }

    val at = doubleArrayOf(60.0, 150.0, 400.0, 1000.0, 3000.0, 10000.0)
    val names = listOf("60", "150", "400", "1k", "3k", "10k")
    const val MOST = 12.0
    val flat = List(at.size) { 0.0 }
    val presets: List<Pair<String, List<Double>>> = listOf(
        "None" to flat, "Bass boost" to listOf(6.0, 4.0, 1.0, 0.0, 0.0, 0.0), "Less bass" to listOf(-6.0, -4.0, -1.0, 0.0, 0.0, 0.0),
        "Treble boost" to listOf(0.0, 0.0, 0.0, 1.0, 4.0, 6.0), "Less treble" to listOf(0.0, 0.0, 0.0, -1.0, -4.0, -6.0),
        "Bass and treble" to listOf(5.0, 3.0, -1.0, -1.0, 3.0, 5.0), "Vocals" to listOf(-3.0, -2.0, 1.0, 4.0, 3.0, 0.0), "Warm" to listOf(3.0, 2.0, 1.0, 0.0, -2.0, -3.0),
    )
    fun good(b: List<Double>?) = b?.takeIf { it.size == at.size && it.all { v -> v.isFinite() } }?.map { it.coerceIn(-MOST, MOST) }

    /** one band's filter: b0, b1, b2, a1, a2 */
    fun filter(i: Int, db: Double, rate: Double): DoubleArray {
        val g = 10.0.pow(db / 40); val w = 2 * PI * min(at[i], rate * 0.45) / rate; val c = cos(w); val s = sin(w)
        if (i > 0 && i < at.size - 1) {
            val al = s / (2 * 0.9); val a0 = 1 + al / g
            return doubleArrayOf((1 + al * g) / a0, -2 * c / a0, (1 - al * g) / a0, -2 * c / a0, (1 - al / g) / a0)
        }
        val r = 2 * sqrt(g) * (s / 2 * sqrt(2.0)); val k = if (i == 0) 1.0 else -1.0 // (a low shelf, or its mirror image)
        val a0 = (g + 1) + k * (g - 1) * c + r
        return doubleArrayOf(g * ((g + 1) - k * (g - 1) * c + r) / a0, k * 2 * g * ((g - 1) - k * (g + 1) * c) / a0, g * ((g + 1) - k * (g - 1) * c - r) / a0,
            -k * 2 * ((g - 1) + k * (g + 1) * c) / a0, ((g + 1) + k * (g - 1) * c - r) / a0)
    }
    /** how much all bands together raise (dB) at one pitch */
    fun gain(b: List<Double>, f: Double, rate: Double = 48000.0): Double {
        val w = 2 * PI * f / rate
        return b.indices.sumOf { i ->
            val q = filter(i, b[i], rate)
            val n = (q[0] + q[1] * cos(w) + q[2] * cos(2 * w)).pow(2) + (q[1] * sin(w) + q[2] * sin(2 * w)).pow(2)
            val d = (1 + q[3] * cos(w) + q[4] * cos(2 * w)).pow(2) + (q[3] * sin(w) + q[4] * sin(2 * w)).pow(2)
            10 * log10(n / d)
        }
    }
    /** how far all of it is turned down, dB (0 or less): only for what is raised by more than 6 dB. Below that nothing gets quieter, and
     *  the peaks that would distort are held back as they come (EqSound) */
    fun headroom(b: List<Double>) = if (b.all { it <= 0 }) 0.0 else min(0.0, 6 - (0..60).maxOf { gain(b, 20 * 1000.0.pow(it / 60.0)) })
}

/** The equaliser in the player's sound path. While it is flat every sample passes through as it is. */
class EqSound : BaseAudioProcessor() {
    private class Aim(val now: DoubleArray, /** from the next song's first sample, which comes here before it is heard */ val next: DoubleArray?)
    @Volatile private var aim = Aim(DoubleArray(Eq.at.size + 1), null)
    private var used: Aim? = null
    private var to = aim.now
    private var now: DoubleArray? = null
    private var q = Array(Eq.at.size) { doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0) }
    private var loud = 1.0
    private var kept = DoubleArray(0)
    private var idle = 0
    private var over = false
    private var gliding = false
    /** the peaks: how far they are held down now, and for how many samples yet before it lets go */
    private var hold = 1.0
    private var held = 0
    private val frame = DoubleArray(8)

    /** (the turning down is one more number that glides along) */
    private fun all(b: List<Double>) = (b + Eq.headroom(b)).toDoubleArray()
    private var last: Pair<List<Double>, List<Double>?>? = null
    fun set(b: List<Double>, next: List<Double>? = null) {
        val x = b to next
        if (last == x) return
        last = x; aim = Aim(all(b), next?.let(::all))
    }

    override fun onConfigure(f: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat = if (f.encoding == C.ENCODING_PCM_16BIT) f else AudioProcessor.AudioFormat.NOT_SET
    override fun onQueueEndOfStream() { over = true }
    override fun onFlush(m: AudioProcessor.StreamMetadata) {
        if (over) aim.next?.let { used = aim; to = it } // (one song ran into the next)
        else { kept.fill(0.0); now = null }
        over = false; tune()
    }
    override fun onReset() { kept = DoubleArray(0); now = null; used = null; over = false }

    private fun tune() {
        val n = now ?: return
        val rate = inputAudioFormat.sampleRate.toDouble()
        if (rate <= 0) return
        for (i in q.indices) q[i] = Eq.filter(i, n[i], rate)
        loud = 10.0.pow(n[q.size] / 20)
    }

    override fun queueInput(b: ByteBuffer) {
        if (!b.hasRemaining()) return
        val a = aim
        if (a !== used) { used = a; to = a.now }
        if (now == null) { now = to.copyOf(); tune() }
        val x = b.order(ByteOrder.nativeOrder()); val o = replaceOutputBuffer(b.remaining()).order(ByteOrder.nativeOrder())
        val flat = to.all { it == 0.0 }
        if (flat && now!!.all { it == 0.0 } && idle > 8192) { hold = 1.0; o.put(x); o.flip(); return }
        val ch = inputAudioFormat.channelCount; val rate = inputAudioFormat.sampleRate
        if (kept.size != ch * q.size * 2) kept = DoubleArray(ch * q.size * 2)
        var left = x.remaining() / 2 / ch
        while (left > 0) {
            val n = min(if (gliding) 32 else 128, left); left -= n; val was = loud
            // (a change glides in over about a tenth of a second: at once, it clicked)
            val step = min(1.0, n / (rate * 0.1)); val g = now!!; var moved = false
            for (i in g.indices) { val d = to[i] - g[i]; if (d != 0.0) { g[i] = if (abs(d) < 0.005) to[i] else g[i] + d * step; moved = true } }
            gliding = moved
            if (moved) { tune(); idle = 0 } else if (flat) idle += n else idle = 0
            val up = (loud - was) / n
            val back = 1 / (rate * 0.15)
            repeat(n) { s ->
                var top = 0.0
                for (c in 0 until ch) {
                    var v = x.getShort() * (was + up * (s + 1))
                    for (j in q.indices) {
                        val z = (c * q.size + j) * 2; val f = q[j]; val y = f[0] * v + kept[z]
                        kept[z] = f[1] * v - f[3] * y + kept[z + 1]; kept[z + 1] = f[2] * v - f[4] * y
                        v = y
                    }
                    frame[c] = v; top = max(top, abs(v))
                }
                // what bands turned up make too loud is held down at once, all channels alike, and let go again slowly
                if (!flat) {
                    if (top * hold > 32276) { hold = 32276 / top; held = (rate * 0.0125).toInt() } else if (held > 0) held-- else if (hold < 1) hold = min(1.0, hold + (1.0001 - hold) * back)
                } else if (hold < 1) hold = min(1.0, hold + (1.0001 - hold) * back)
                for (c in 0 until ch) o.putShort((frame[c] * hold).roundToInt().coerceIn(-32768, 32767).toShort())
            }
            for (i in kept.indices) if (abs(kept[i]) < 1e-9) kept[i] = 0.0
        }
        x.position(x.limit()); o.flip()
    }
}

// MARK: - Its controls

/** The equaliser's preset and its curve, as two rows. `cover`: the song whose colours it has (null: Monarth's). */
internal fun Rows.eqRows(bands: List<Double>, cover: String?, /** a song's: whether it has the ones in Settings, and what gives it those */ shared: Boolean = false, share: (() -> Unit)? = null, set: (List<Double>) -> Unit) {
    val own = Eq.presets.none { it.second == bands }
    row { SelectRow("Preset", (if (share != null) listOf(-2 to "Same as Global") else emptyList()) + (if (own && !shared) listOf(-1 to "Your own") else emptyList()) + Eq.presets.mapIndexed { i, p -> i to p.first }, if (shared) -2 else Eq.presets.indexOfFirst { it.second == bands }) { if (it >= 0) set(Eq.presets[it].second) else if (it == -2) share?.invoke() } }
    row { EqGraph(bands, cover, set) }
}

/** The curve over the six bands. A dot is dragged up for louder and down for quieter, by as far as the finger moves (the one nearest
 *  the finger, wherever it is put down). It catches at 0; a double tap puts it there. */
@Composable
private fun EqGraph(bands: List<Double>, cover: String?, set: (List<Double>) -> Unit) {
    val now by rememberUpdatedState(bands); val put by rememberUpdatedState(set); val haptic = LocalHapticFeedback.current
    var held by remember { mutableIntStateOf(-1) }
    var ink by remember { mutableStateOf(EqInk.of(cover?.let { CoverColours.cached(it) })) }
    LaunchedEffect(cover) { if (cover == null) ink = EqInk.of(null) else CoverColours.load(cover)?.let { ink = EqInk.of(it) } }
    val shown = bands.map { animateFloatAsState(it.toFloat(), if (held >= 0) snap() else tween(250), label = "band") }
    val text = rememberTextMeasurer(); val number = q(12, Color.White.copy(alpha = 0.85f)).copy(fontFeatureSettings = "tnum")
    fun change(i: Int, v: Double) = put(now.toMutableList().also { it[i] = v })
    Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 14.dp), Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth().height(210.dp).pointerInput(Unit) {
            detectTapGestures(onDoubleTap = { haptic.performHapticFeedback(HapticFeedbackType.SegmentTick); change((it.x / size.width * now.size).toInt().coerceIn(now.indices), 0.0) })
        }.pointerInput(Unit) {
            var from = 0.0; var gone = 0f
            detectVerticalDragGestures({ held = (it.x / size.width * now.size).toInt().coerceIn(now.indices); from = now[held]; gone = 0f }, { held = -1 }, { held = -1 }) { c, d ->
                c.consume(); gone += d
                val i = held; if (i < 0) return@detectVerticalDragGestures
                var v = ((from - gone / (size.height / 2f - 28.dp.toPx()) * Eq.MOST).coerceIn(-Eq.MOST, Eq.MOST) * 2).roundToInt() / 2.0
                if (abs(v) < 0.8) v = 0.0
                if (v != now[i]) { if (v == 0.0 || abs(v) == Eq.MOST) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick); change(i, v) }
            }
        }) {
            Canvas(Modifier.fillMaxSize()) { graph(shown.map { it.value.toDouble() }, held, ink, text, number) }
            // (what a screen reader finds)
            Row(Modifier.fillMaxSize()) { for (i in bands.indices) Box(Modifier.weight(1f).fillMaxHeight().semantics {
                contentDescription = "${Eq.names[i].replace("k", " thousand")} hertz"; stateDescription = "${eqText(bands[i])} decibels"
                progressBarRangeInfo = ProgressBarRangeInfo(bands[i].toFloat(), -12f..12f, 23); setProgress { change(i, it.roundToInt().toDouble()); true }
            }) }
        }
        Row(Modifier.fillMaxWidth().clearAndSetSemantics {}) { for (n in Eq.names) Box(Modifier.weight(1f), Alignment.Center) { Txt(n, q(12, DimText), lines = 1) } }
    }
}

private fun eqText(v: Double) = if (v == 0.0) "0" else (if (v > 0) "+" else "−") + abs(v).let { if (it % 1 == 0.0) it.toInt().toString() else it.toString() }

/** The picture: the line through the dots, and under it the song's colours, strongest at the line and gone at the bottom. */
private fun DrawScope.graph(b: List<Double>, held: Int, ink: List<Color>, text: TextMeasurer, number: TextStyle) {
    val mid = size.height / 2 + 8.dp.toPx(); val step = size.width / b.size; val k = (size.height / 2 - 28.dp.toPx()) / Eq.MOST.toFloat()
    fun y(x: Float) = mid - Eq.curve(b, x / step - 0.5).toFloat() * k
    fun colour(x: Float, white: Float = 0f): Color { val u = (x / size.width).coerceIn(0f, 1f) * (ink.size - 1); val i = u.toInt().coerceAtMost(ink.size - 2); return lerp(lerp(ink[i], ink[i + 1], u - i), Color.White, white) }
    val line = Path().apply { moveTo(0f, y(0f)); val d = 2.dp.toPx(); var x = d; while (x < size.width) { lineTo(x, y(x)); x += d }; lineTo(size.width, y(size.width)) }
    // under the line: each part fades from the line where it is. One small picture, stretched, clear above the line (a gradient for each
    // point across was hundreds of them in every frame; so was cutting it along the curve hard work for a slow graphics chip)
    val w = 128; val h = 144; val px = IntArray(w * h); val row = size.height / h
    for (c in 0 until w) {
        val x = (c + 0.5f) / w * size.width; val top = y(x); val of = colour(x).toArgb() and 0xFFFFFF; val under = max(1f, size.height - top)
        for (r in max(0, (top / row).toInt() - 1) until h) {
            val at = (r + 0.5f) * row - top
            px[r * w + c] = of or ((fade((at / under).coerceIn(0f, 1f)) * (at / row + 0.5f).coerceIn(0f, 1f) * 255).roundToInt() shl 24)
        }
    }
    drawImage(Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap(), dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low)
    drawLine(Color.White.copy(alpha = 0.14f), Offset(0f, mid), Offset(size.width, mid), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 5.dp.toPx())))
    drawPath(line, Brush.horizontalGradient((0..8).map { colour(size.width * it / 8, 0.35f) }), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    for (i in b.indices) {
        val at = Offset(step * (i + 0.5f), mid - b[i].toFloat() * k); val r = if (held == i) 12.dp.toPx() else 9.dp.toPx()
        if (held == i) drawCircle(colour(at.x).copy(alpha = 0.35f), 20.dp.toPx(), at)
        drawCircle(hex(0xF4F4F6), r, at); drawCircle(colour(at.x), r - 4.dp.toPx(), at)
        val v = (b[i] * 2).roundToInt() / 2.0
        if (v != 0.0 || held == i) { val t = text.measure(eqText(v), number); drawText(t, topLeft = Offset(at.x - t.size.width / 2f, at.y - (if (held == i) 30 else 20).dp.toPx() - t.size.height / 2f)) }
    }
}

/** how strong the colour is, from the line (0) to the bottom (1) */
private fun fade(t: Float) = when { t < 0.38f -> 0.72f - 0.42f * t / 0.38f; t < 0.75f -> 0.30f - 0.22f * (t - 0.38f) / 0.37f; else -> 0.08f * (1 - t) / 0.25f }

/** A few of a cover's colours, as unlike each other as it has, light enough for the dark page. Without a cover, and in Settings: Monarth's own. */
internal object EqInk {
    fun of(cells: FloatArray?): List<Color> {
        val c = List((cells?.size ?: 0) / 3) { floatArrayOf(cells!![it * 3], cells[it * 3 + 1], cells[it * 3 + 2]) }
        if (c.isEmpty()) return listOf(Color(0.80f, 0.13f, 0.19f), Color(0.88f, 0.47f, 0.54f), Color(1f, 0.79f, 0.80f), Color(0.84f, 0.24f, 0.31f))
        fun sat(x: FloatArray) = x.max() - x.min()
        fun far(a: FloatArray, b: FloatArray) = sqrt((0..2).sumOf { ((a[it] - b[it]) * (a[it] - b[it])).toDouble() })
        val out = mutableListOf(c.maxBy { sat(it) * 1.4f + it.max() * 0.5f })
        while (out.size < 4) out += c.maxBy { x -> out.minOf { far(it, x) } * (0.4 + 1.5 * sat(x) + 0.4 * x.max()) }
        return out.map { x ->
            if (x.max() <= 0.06f) return@map Color(0.7f, 0.7f, 0.7f) // black: silver
            val y = Color(x[0] * 0.92f / x.max(), x[1] * 0.92f / x.max(), x[2] * 0.92f / x.max()); val l = 0.299f * y.red + 0.587f * y.green + 0.114f * y.blue
            if (l >= 0.42f) y else { val k = (0.42f - l) / (1 - l); Color(y.red + (1 - y.red) * k, y.green + (1 - y.green) * k, y.blue + (1 - y.blue) * k) } // (a deep blue or red is lifted until it stands out)
        }
    }
}

/** The songs' own equalisers belong to the account: the server keeps them, in the place Jellyfin has for an app's settings, one entry
 *  for each song. What is changed here is sent a moment later, or once the server can be reached again. (Called on the main thread.) */
object EqSync {
    private const val PATH = "/DisplayPreferences/monarth-eq"
    private const val PREFIX = "eq."
    /** changed here and not on the server yet (empty: taken away) */
    private var waiting: Map<String, List<Double>> = runCatching { json.decodeFromString<Map<String, List<Double>>>(Prefs.string("eqWaiting") ?: "{}") }.getOrDefault(emptyMap())
        set(v) { field = v; Prefs.set("eqWaiting", json.encodeToString(v)) }
    private var busy = false
    private var again = false
    private var soon: Job? = null

    fun changed(id: String, b: List<Double>?) { whose(); waiting = waiting + (id to (b ?: emptyList())); later(1000) }
    private fun later(ms: Long) { soon?.cancel(); soon = App.main { delay(ms); soon = null; sync() } }

    /** another account's are not this one's. (Those made before they were kept on the server are sent there.) */
    private fun whose() {
        val me = Session.userId ?: return; val was = Prefs.string("eqUser")
        if (was == me) return
        if (was == null) waiting = Settings.eqSongs else { waiting = emptyMap(); Settings.songEqs(emptyMap()) }
        Prefs.set("eqUser", me)
    }

    fun sync() {
        if (!Session.isSignedIn) return
        whose()
        if (busy) { again = true; return }
        busy = true
        App.main {
            try { run() } catch (e: CancellationException) { throw e } catch (e: Exception) { if (waiting.isNotEmpty()) later(30_000) } finally { busy = false }
            if (again) { again = false; sync() }
        }
    }

    private suspend fun run() {
        val me = Session.userId ?: return; val q = mapOf("userId" to me, "client" to "monarth")
        val all = parseJson(Api.request(PATH, q, quiet = true, keep = false)) as? JsonObject ?: return
        if (me != Session.userId) return
        val kept = ((all["CustomPrefs"] as? JsonObject) ?: JsonObject(emptyMap())).toMutableMap()
        val sent = waiting
        for ((id, b) in sent) if (b.isEmpty()) kept.remove(PREFIX + id) else kept[PREFIX + id] = JsonPrimitive(b.joinToString(","))
        val songs = kept.filterKeys { it.startsWith(PREFIX) }.mapNotNull { (k, v) -> Eq.good(v.str?.split(",")?.mapNotNull { it.toDoubleOrNull() })?.let { k.removePrefix(PREFIX) to it } }.toMap()
        Settings.songEqs(songs)
        if (sent.isEmpty()) return
        Api.request(PATH, q, "POST", JsonObject(all + ("CustomPrefs" to JsonObject(kept))), quiet = true)
        if (me != Session.userId) return
        waiting = waiting.filter { (id, b) -> sent[id] != b }
        DebugLog.log("eq", "${sent.size} sent, the account has ${songs.size}")
    }
}

/** The song whose own equaliser is open. */
object SongEq {
    var song by mutableStateOf<Item?>(null)
    /** when it last led to the one in Settings (that page then scrolls to it) */
    var global by mutableLongStateOf(0L)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongEqSheet(it: Item) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true); val scope = rememberCoroutineScope()
    val own = Settings.eqSongs[it.id]
    // (only its handle pulls it away: a finger on a slider must not)
    ModalBottomSheet({ SongEq.song = null }, sheetState = state, containerColor = hex(0x121214), shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) { Txt("Equaliser", q(22, Pink)); Txt(it.title, q(14, DimText), lines = 1) }
                Box(Modifier.tap(label = "Close") { scope.launch { state.hide(); SongEq.song = null } }.size(40.dp), Alignment.Center) { Box(Modifier.size(34.dp).background(SurfaceHi, CircleShape), Alignment.Center) { Sym(Ic.close, 19, MidText) } }
            }
            SGroup {
                // (with none in Settings, flat is what a song without its own has)
                eqRows(Settings.bands(it.id), Pic.square(it, 160), Settings.eqOn && own == null, if (Settings.eqOn) ({ Settings.ownEq(it.id, null) }) else null) { b -> Settings.ownEq(it.id, if (!Settings.eqOn && b == Eq.flat) null else b) }
            }
            // the one for every song without its own: in Settings (the group leaves room for one after it)
            Box(Modifier.offset(y = (-14).dp).tap(label = "Global Equaliser") {
                scope.launch {
                    state.hide(); SongEq.song = null; SongEq.global = System.currentTimeMillis()
                    PlayerModel.showFull = false; Nav.tab = RootTab.settings
                    Nav.path.clear(); Nav.path.add(Route.SettingsPage(SettingsPage.music))
                }
            }.fillMaxWidth().height(48.dp).background(SurfaceHi, CircleShape), Alignment.Center) { Txt("Global Equaliser", q(16, Pink)) }
        }
    }
}
