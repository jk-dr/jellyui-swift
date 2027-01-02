package app.monarth.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.os.PowerManager
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Battery Saver, watched: the backdrop then draws 20 frames a second and the lyrics at most 30. */
object LowPower {
    var on by mutableStateOf(false); private set
    init {
        val pm = App.ctx.getSystemService(PowerManager::class.java)
        on = pm.isPowerSaveMode
        App.ctx.registerReceiver(object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { on = pm.isPowerSaveMode } }, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
    }
}

/** A join: the first song's lamp as it stood at `t`, and the second one's colours, coming up over it. */
private class LampSweep(val a: FloatArray, val b: FloatArray, val cover: String, val t: Double)

/** The colours of the screen's top and bottom edge. The backdrop sets them as it changes its own, and they go over as it does. */
class EdgeTint(cover: String?) {
    private var a = look(cover)
    private var b by mutableStateOf(a)
    var from by mutableStateOf<Long?>(null); private set
    private var len = 0.9
    /** a join: the two songs' (how far it has come is MixSweep's) */
    private var pair by mutableStateOf<Pair<CoverLook, CoverLook>?>(null)
    /** (counted on with the frames while they change) */
    val tick = mutableIntStateOf(0)
    val now: CoverLook get() {
        pair?.let { return it.first.to(it.second, MixSweep.tone.toDouble()) }
        val f = from ?: return b
        tick.intValue
        val m = ((System.nanoTime() - f) / 1e9 / len).coerceIn(0.0, 1.0)
        return a.to(b, m * m * (3 - 2 * m))
    }
    fun join(x: String, y: String) { pair = look(x) to look(y) }
    fun show(cover: String?, over: Double) { a = now; pair = null; b = look(cover); len = over; from = if (a == b) null else System.nanoTime() }
    fun rest() { if (pair == null) { a = b; from = null } }
    /** the join is over, or cut short: `over`: the time to the colours of the song nearer by (null: at once) */
    fun land(over: Double?, second: Boolean = MixSweep.tone > 0.5f) {
        val p = pair ?: return; val c = now
        pair = null; b = if (second) p.second else p.first
        if (over != null && c != b) { a = c; len = over; from = System.nanoTime() } else { a = b; from = null }
    }
    companion object { fun look(cover: String?) = cover?.let { CoverInk.cached(it) ?: CoverLook.monarth } ?: CoverLook.monarth }
}

/** The lamp's colours: those shown and those fading in, and its clock. */
private class Lamp(cover: String?, val tint: EdgeTint) {
    val known = cover?.let { CoverColours.cached(it) }
    var a = known?.let(Lava::palette) ?: Lava.monarth
    var b = a
    var shown: String? = if (known != null) cover else null
    var fadeFrom by mutableStateOf<Long?>(null)
    private var fadeLen = 0.9
    /** only moves while a song plays. 0.17 is slow: a large shape takes about two minutes to rise and sink again */
    var t = 0.0
    private var last = 0L
    fun step(now: Long, running: Boolean) { val dt = (now - last) / 1e9; if (last != 0L && running && dt < 0.5) t += dt * 0.17; last = now }
    fun amount(now: Long): Float { val m = (((now - (fadeFrom ?: return 1f)) / 1e9) / fadeLen).coerceIn(0.0, 1.0); return (m * m * (3 - 2 * m)).toFloat() }
    /** a join: the two covers' colours, and those last drawn in it */
    var both: Pair<FloatArray, FloatArray>? = null
    private var drawn: FloatArray? = null
    var sweep by mutableStateOf<LampSweep?>(null)
    fun colours(now: Long): FloatArray { sweep?.let { return it.b }; val p = both ?: return Lava.mix(a, b, amount(now)); return Lava.mix(p.first, p.second, PlayerModel.blendTone().toFloat()).also { drawn = it } }
    /** the join is over, or cut short by a skip: on from the colours it had come to */
    suspend fun land(cover: String?) {
        sweep?.let { s ->
            // the second song's lamp is the one shown from here on (cut short before it was half way: the first one's)
            val done = cover == s.cover
            // (the last of the way is faded, not jumped)
            val k = MixSweep.tone.coerceIn(0f, 1f); val second = done || k > 0.5f; val now = System.nanoTime()
            b = if (second) s.b else s.a; val there = if (second) k > 0.98f else k < 0.02f
            a = if (there) b else Lava.mix(s.a, s.b, k); fadeLen = 0.35; fadeFrom = if (there) null else now
            if (done) shown = cover else if (shown == s.cover) shown = null
            tint.land(if (there) null else 0.35, second)
            sweep = null
            if (!there) { delay(450); if (fadeFrom == now) { a = b; fadeFrom = null; tint.rest() } }
            return
        }
        val c = drawn; both = null; drawn = null
        tint.land(0.35)
        if (c == null || c.contentEquals(b)) return
        val now = System.nanoTime(); a = c; fadeLen = 0.35; fadeFrom = now
        delay(450)
        if (fadeFrom == now) { a = b; fadeFrom = null; tint.rest() }
    }

    /** Fades to these colours from whatever is on screen now (a fade under way carries on from where it is): short after a skip. */
    suspend fun show(cols: FloatArray, of: String?, smooth: Boolean) {
        val now = System.nanoTime()
        a = colours(now); b = cols; shown = of
        fadeLen = if (smooth) 0.9 else 0.35
        fadeFrom = if (a.contentEquals(b)) null else now
        tint.show(of, fadeLen)
        // the fade is over: a paused lamp stops being drawn again
        delay((fadeLen * 1000 + 100).toLong())
        a = b; fadeFrom = null; tint.rest()
    }
}

/** The full-screen backdrop: a lava lamp in the cover's colours. It is drawn on a small layer (1/4 of the screen) and stretched, so
 *  the picture is smooth and cheap. `covered`: hidden behind something opaque: nothing is drawn until it shows again. `smooth`
 *  false: a skip; only a very short fade to the new colours. */
@Composable
fun BackdropView(cover: String?, playing: Boolean, tint: EdgeTint, modifier: Modifier = Modifier, smooth: Boolean = true, covered: Boolean = false, /** a join: the colours go from the first cover's to the second's by how much of each song is heard */ pair: Pair<String, String>? = null, /** the songs change over at once: the colours just turn into the other's */ quick: Boolean = false) {
    // the cover's colours are usually known already (the player bar loaded them): the first frame has them, no fade from grey
    val lamp = remember { Lamp(cover, tint) }
    LaunchedEffect(pair) {
        if (pair == null) { lamp.land(cover); return@LaunchedEffect }
        val x = CoverColours.load(pair.first); val y = CoverColours.load(pair.second)
        CoverInk.load(pair.first); CoverInk.load(pair.second)
        if (x != null && y != null) { tint.join(pair.first, pair.second); if (quick) lamp.both = Lava.palette(x) to Lava.palette(y) else lamp.sweep = LampSweep(Lava.palette(x), Lava.palette(y), pair.second, lamp.t) }
    }
    LaunchedEffect(cover) {
        if (cover == null) { lamp.show(Lava.monarth, null, smooth); return@LaunchedEffect }
        if (cover == lamp.shown) return@LaunchedEffect
        var tries = 0
        while (true) {
            CoverColours.load(cover)?.let { CoverInk.load(cover); lamp.show(Lava.palette(it), cover, smooth); return@LaunchedEffect }
            // no picture: the app's own colours, not the last song's. Asked for again now and then, in case it was only the connection.
            if (tries == 0) lamp.show(Lava.monarth, null, smooth)
            tries++
            delay(minOf(30, 3 * tries) * 1000L)
            Front.wait()
        }
    }
    val fading = lamp.fadeFrom != null
    val tick = remember { mutableIntStateOf(0) }
    // the blobs drift slowly: 30 frames a second looks the same as 60 and costs the graphics chip half as much
    LaunchedEffect(covered, playing, fading, LowPower.on) {
        if (covered || (!playing && !fading)) { tick.intValue++; return@LaunchedEffect }
        val gap = (if (LowPower.on) 48e6 else 31e6).toLong(); var last = 0L
        while (true) {
            var drew = false
            withFrameNanos { n -> if (n - last >= gap) { last = n; lamp.step(System.nanoTime(), playing); tick.intValue++; drew = true } }
            // (between its pictures no frame is asked for, or Android gets ready for all 120 of them)
            if (drew) delay(gap / 1_000_000 - 11)
        }
    }
    val seen by animateFloatAsState(if (playing) 1f else 0.2f, tween(900, easing = EaseInOut), label = "lamp")
    val small = Modifier.fillMaxSize().clipToBounds().layout { m, c ->
        val p = m.measure(c.copy(minWidth = c.maxWidth / 4 + 1, maxWidth = c.maxWidth / 4 + 1, minHeight = c.maxHeight / 4 + 1, maxHeight = c.maxHeight / 4 + 1))
        layout(c.maxWidth, c.maxHeight) { p.placeWithLayer(0, 0) { transformOrigin = TransformOrigin(0f, 0f); scaleX = 4f; scaleY = 4f; alpha = seen; compositingStrategy = CompositingStrategy.Offscreen } }
    }
    val sweep = lamp.sweep
    @Composable fun draw(still: LampSweep?, m: Modifier) = Box(m.then(small)) {
        val sh = remember { if (Build.VERSION.SDK_INT >= 33) runCatching { RuntimeShader(Lava.AGSL) }.onFailure { DebugLog.log("lava", "no shader: ${it.message}") }.getOrNull() else null }
        // (the first song's lamp stands still under the second one's: one lamp is drawn, as always)
        if (Build.VERSION.SDK_INT >= 33 && sh != null) Shaded(sh, lamp, still) { if (still == null) tick.intValue else 0 } else Painted(lamp, still) { if (still == null) tick.intValue else 0 }
    }
    Box(modifier) {
        if (sweep != null) draw(sweep, Modifier)
        draw(null, Modifier.graphicsLayer { alpha = if (sweep != null) MixSweep.tone else 1f })
    }
}

/** In a join the lyrics, the name, the cover and the background go over to the second song's together: how far, 0 to 1. */
object MixSweep {
    var k by androidx.compose.runtime.mutableFloatStateOf(0f)
    /** the same for the cover and the name, which change over quickly as the lyrics are half way */
    var turn by androidx.compose.runtime.mutableFloatStateOf(0f)
    /** the same for the background's colours, which go ahead where the songs hand over their instruments (MixJoin.tone) */
    var tone by androidx.compose.runtime.mutableFloatStateOf(0f)
    /** how bright a song's name is: it fades over the same time as the cover, the old one a little ahead of the new one, so they can be read */
    fun text(new: Boolean) = (if (new) (turn - 0.35f) / 0.65f else (0.65f - turn) / 0.65f).coerceIn(0f, 1f)
}

@RequiresApi(33)
@Composable
private fun Shaded(sh: RuntimeShader, lamp: Lamp, still: LampSweep?, tick: () -> Int) {
    val blobs = remember { FloatArray(Lava.count * 7) }
    Box(Modifier.fillMaxSize().drawBehind {
        tick()
        sh.setFloatUniform("size", size.width, size.height)
        sh.setFloatUniform("b", Lava.blobs(still?.t ?: lamp.t, (size.width / size.height).toDouble(), blobs))
        sh.setFloatUniform("c", still?.a ?: lamp.colours(System.nanoTime()))
        drawRect(ShaderBrush(sh))
    })
}

/** Android 12: the picture worked out by the processor, very small, then stretched and blurred. Shapes this soft lose nothing by it. */
@Composable
private fun Painted(lamp: Lamp, still: LampSweep?, tick: () -> Int) {
    var image by remember { mutableStateOf<Bitmap?>(null) }
    var size by remember { mutableStateOf(Size.Zero) }
    LaunchedEffect(size) {
        if (size.height < 1) return@LaunchedEffect
        val h = 84; val w = (h * size.width / size.height).toInt().coerceIn(20, 200); val px = IntArray(w * h)
        val two = Array(2) { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }
        var n = 0; var last = -1
        while (true) {
            // (paused, nothing changes and nothing is worked out)
            last = snapshotFlow { tick() }.first { it != last }
            val b = Lava.blobs(still?.t ?: lamp.t, w.toDouble() / h); val c = still?.a ?: lamp.colours(System.nanoTime())
            val at = two[n++ % 2]
            withContext(Dispatchers.Default) { Lava.paint(b, c, w, h, px); at.setPixels(px, 0, w, 0, 0, w, h) }
            image = at
            delay(30) // about 15 pictures a second: the shapes move a point or two in that time
        }
    }
    Box(Modifier.fillMaxSize().graphicsLayer { renderEffect = BlurEffect(this.size.height / 70, this.size.height / 70, TileMode.Clamp) }.drawBehind {
        if (size != this.size) size = this.size
        val i = image ?: return@drawBehind
        drawImage(i.asImageBitmap(), dstSize = IntSize(this.size.width.toInt(), this.size.height.toInt()), filterQuality = FilterQuality.Medium)
    })
}

/** the grain over the lamp: without it the soft colours show as bands */
@Composable
fun GrainView() = Box(Modifier.fillMaxSize().drawWithCache {
    val s = BitmapShader(Grain.image, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply { setLocalMatrix(Matrix().apply { setScale(density, density) }) }
    val brush = ShaderBrush(s)
    onDrawBehind { drawRect(brush) }
})
