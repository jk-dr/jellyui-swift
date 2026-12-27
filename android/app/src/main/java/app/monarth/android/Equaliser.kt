package app.monarth.android

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import kotlinx.coroutines.launch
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

/** Six bands, each louder or quieter by up to 12 dB: a shelf at either end, bells between them. The whole is turned down by as much as
 *  the loudest part is raised, so that a loud song never distorts. (The same sums as on iPhone.) */
object Eq {
    val at = doubleArrayOf(60.0, 150.0, 400.0, 1000.0, 3000.0, 10000.0)
    val names = listOf("60", "150", "400", "1k", "3k", "10k")
    const val MOST = 12.0
    val flat = List(at.size) { 0.0 }
    val presets: List<Pair<String, List<Double>>> = listOf(
        "Flat" to flat, "Bass boost" to listOf(6.0, 4.0, 1.0, 0.0, 0.0, 0.0), "Less bass" to listOf(-6.0, -4.0, -1.0, 0.0, 0.0, 0.0),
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
    /** how far all of it is turned down, dB (0 or less) */
    fun headroom(b: List<Double>) = if (b.all { it <= 0 }) 0.0 else -max(0.0, (0..60).maxOf { gain(b, 20 * 1000.0.pow(it / 60.0)) })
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
        if (flat && now!!.all { it == 0.0 } && idle > 8192) { o.put(x); o.flip(); return }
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
            repeat(n) { s ->
                for (c in 0 until ch) {
                    var v = x.getShort() * (was + up * (s + 1))
                    for (j in q.indices) {
                        val z = (c * q.size + j) * 2; val f = q[j]; val y = f[0] * v + kept[z]
                        kept[z] = f[1] * v - f[3] * y + kept[z + 1]; kept[z + 1] = f[2] * v - f[4] * y
                        v = y
                    }
                    o.putShort(v.roundToInt().coerceIn(-32768, 32767).toShort())
                }
            }
            for (i in kept.indices) if (abs(kept[i]) < 1e-9) kept[i] = 0.0
        }
        x.position(x.limit()); o.flip()
    }
}

// MARK: - Its controls

/** The equaliser's preset and its six sliders, as two rows. */
internal fun Rows.eqRows(bands: List<Double>, set: (List<Double>) -> Unit) {
    val own = Eq.presets.none { it.second == bands }
    row { SelectRow("Preset", (if (own) listOf(-1 to "Your own") else emptyList()) + Eq.presets.mapIndexed { i, p -> i to p.first }, Eq.presets.indexOfFirst { it.second == bands }) { if (it >= 0) set(Eq.presets[it].second) } }
    row {
        val now by rememberUpdatedState(bands); val put by rememberUpdatedState(set)
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 14.dp)) {
            for (i in bands.indices) EqSlider(Eq.names[i], bands[i], Modifier.weight(1f)) { v -> put(now.toMutableList().also { it[i] = v }) }
        }
    }
}

/** One band: dragged up for louder, down for quieter, by as far as the finger moves. It catches at 0; a double tap puts it there. */
@Composable
private fun EqSlider(name: String, value: Double, modifier: Modifier, set: (Double) -> Unit) {
    val now by rememberUpdatedState(value); val put by rememberUpdatedState(set); val haptic = LocalHapticFeedback.current
    val text = if (value == 0.0) "0" else (if (value > 0) "+" else "−") + abs(value).let { if (it % 1 == 0.0) it.toInt().toString() else it.toString() }
    val y = (75 * value / Eq.MOST).dp
    Column(modifier.clearAndSetSemantics {
        contentDescription = "${name.replace("k", " thousand")} hertz"; stateDescription = "$text decibels"
        progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), -12f..12f, 23); setProgress { put(it.roundToInt().toDouble()); true }
    }, Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        Txt(text, q(12, if (value == 0.0) DimText else Pink).copy(fontFeatureSettings = "tnum"), lines = 1)
        Box(Modifier.fillMaxWidth().height(172.dp).pointerInput(Unit) {
            detectTapGestures(onDoubleTap = { haptic.performHapticFeedback(HapticFeedbackType.SegmentTick); put(0.0) })
        }.pointerInput(Unit) {
            var from = 0.0; var gone = 0f
            detectVerticalDragGestures({ from = now; gone = 0f }) { c, d ->
                c.consume(); gone += d
                var v = ((from - gone / 75.dp.toPx() * Eq.MOST).coerceIn(-Eq.MOST, Eq.MOST) * 2).roundToInt() / 2.0
                if (abs(v) < 0.8) v = 0.0
                if (v != now) { if (v == 0.0 || abs(v) == Eq.MOST) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick); put(v) }
            }
        }, Alignment.Center) {
            Box(Modifier.size(5.dp, 150.dp).background(Color.White.copy(alpha = 0.1f), CircleShape))
            Box(Modifier.offset(y = -y / 2).size(5.dp, if (value < 0) -y else y).background(Pink, CircleShape))
            Box(Modifier.size(13.dp, 1.dp).background(Color.White.copy(alpha = 0.25f)))
            Box(Modifier.offset(y = -y).size(22.dp).background(hex(0xF4F4F6), CircleShape))
        }
        Txt(name, q(12, DimText), lines = 1)
    }
}

/** The song whose own equaliser is open. */
object SongEq { var song by mutableStateOf<Item?>(null) }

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
                Box(Modifier.tap(label = "Done") { scope.launch { state.hide(); SongEq.song = null } }.height(44.dp), Alignment.Center) { Txt("Done", q(16, Pink)) }
            }
            SGroup(note = if (own != null) "Only this song sounds like this, on this phone." else if (Settings.eqOn) "This song uses the equaliser in Settings." else "The equaliser in Settings is off, so this song plays as it is.") {
                row { ToggleRow("Custom for this song", own != null) { on -> Settings.ownEq(it.id, if (on) Settings.bands(null) else null) } }
                if (own != null) eqRows(own) { b -> Settings.ownEq(it.id, b) }
            }
        }
    }
}
