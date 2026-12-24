package app.monarth.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.media.ExifInterface
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.tween
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

// Swiping between pictures that can be zoomed. Shared by the photo viewer, comics and PDFs.

/** A part of a picture, sharper than the whole one shown: `at` is where in the picture it lies (0 to 1 each way). */
class Sharp(val bmp: Bitmap, val at: Rect)

/** Something that gives sharper parts of a picture, so that a huge one is never in memory whole. */
interface Fine {
    /** the part `at`, for a picture drawn `wide` pixels across; null when what is shown is as sharp already */
    suspend fun piece(at: Rect, wide: Float, shown: Int): Sharp?
    fun close()
}

class PagerSource(
    val count: Int,
    /** what is in memory already, shown at once */
    val low: (Int) -> Bitmap?,
    val load: suspend (Int) -> Bitmap?,
    /** sharper, once it is zoomed into */
    val fine: suspend (Int) -> Fine? = { null },
    val video: (Int) -> Boolean = { false },
    /** for screen readers */
    val name: (Int) -> String = { "" },
)

private const val MOST = 9_000_000L // pixels decoded at a time

/** how many times smaller a picture `full` px wide is decoded to be drawn `wide` px wide (a power of two), with `area` px of it wanted */
fun sampleFor(full: Int, wide: Float, area: Long): Int {
    var s = 1
    while (full / (s * 2) >= wide * 0.75f) s *= 2
    while (area / (s.toLong() * s) > MOST) s *= 2
    return s
}

/** Sharper parts of a picture file. One that has to be turned (its camera was held sideways), or is of a kind that can't be read in
 *  parts, is read whole, smaller. */
class FineFile private constructor(private val file: File, private val dec: BitmapRegionDecoder?) : Fine {
    private var whole: Sharp? = null
    private var closed = false
    override suspend fun piece(at: Rect, wide: Float, shown: Int): Sharp? = withContext(Dispatchers.IO) { synchronized(this@FineFile) {
        if (closed) return@synchronized null
        if (dec == null) return@synchronized whole ?: decodeSmall(file, 4096, 14_000_000)?.takeIf { it.width > shown }?.let { Sharp(it, Rect(0f, 0f, 1f, 1f)) }.also { whole = it }
        val w = dec.width; val h = dec.height
        val r = android.graphics.Rect((at.left * w).toInt(), (at.top * h).toInt(), (at.right * w).roundToInt().coerceAtMost(w), (at.bottom * h).roundToInt().coerceAtMost(h))
        if (r.isEmpty) return@synchronized null
        val s = sampleFor(w, wide, r.width().toLong() * r.height())
        if (w / s <= shown * 1.05f) return@synchronized null
        val b = runCatching { dec.decodeRegion(r, BitmapFactory.Options().apply { inSampleSize = s }) }.getOrNull() ?: return@synchronized null
        b.prepareToDraw()
        Sharp(b, Rect(r.left / w.toFloat(), r.top / h.toFloat(), r.right / w.toFloat(), r.bottom / h.toFloat()))
    } }
    override fun close() { App.io { synchronized(this@FineFile) { closed = true; whole = null; dec?.recycle() } } }

    companion object {
        suspend fun open(f: File): Fine = withContext(Dispatchers.IO) {
            val turned = runCatching { ExifInterface(f.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1) > 1
            FineFile(f, if (turned) null else runCatching { BitmapRegionDecoder.newInstance(f.path) }.getOrNull())
        }
    }
}

/** A picture file, no longer than `side` and with no more than `most` pixels. Not for the main thread. */
fun decodeSmall(f: File, side: Int, most: Int = 6_000_000, soft: Boolean = false): Bitmap? = runCatching {
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, info, _ ->
        val w = info.size.width; val h = info.size.height
        val k = minOf(1f, side / maxOf(w, h).toFloat(), kotlin.math.sqrt(most / (w.toFloat() * h)))
        if (k < 1f) d.setTargetSize(maxOf(1, (w * k).toInt()), maxOf(1, (h * k).toInt()))
        if (soft) d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
}.getOrNull()

/** One page's picture: how far it is zoomed and moved. Read only while drawing. */
class ZoomState(private val most: Float) {
    var bmp by mutableStateOf<Bitmap?>(null)
    var sharp by mutableStateOf<Sharp?>(null)
    var view by mutableStateOf(Size.Zero)
    var scale by mutableFloatStateOf(1f)
    /** the picture's middle, from the screen's */
    var x by mutableFloatStateOf(0f)
    var y by mutableFloatStateOf(0f)
    val zoomed: Boolean get() = scale > 1.02f
    val canZoom: Boolean get() = most > 1f && bmp != null
    private var jobs = listOf<Job>()

    /** the picture's size at no zoom: whole, as large as fits */
    val fit: Size get() { val b = bmp ?: return Size.Zero; val k = minOf(view.width / b.width, view.height / b.height); return Size(b.width * k, b.height * k) }
    val rect: Rect get() { val f = fit * scale; return Rect(Offset(view.width / 2 + x - f.width / 2, view.height / 2 + y - f.height / 2), f) }
    fun edgeX(s: Float = scale): Float = maxOf(0f, (fit.width * s - view.width) / 2)
    fun edgeY(s: Float = scale): Float = maxOf(0f, (fit.height * s - view.height) / 2)

    fun put(b: Bitmap) {
        val was = bmp
        bmp = b
        // only a change of shape needs a new layout (it would undo a zoom)
        if (was == null || abs(was.width / was.height.toFloat() - b.width / b.height.toFloat()) > 0.02f) reset()
    }
    fun stop() { jobs.forEach { it.cancel() }; jobs = emptyList() }
    fun reset() { stop(); scale = 1f; x = 0f; y = 0f; sharp = null }
    fun resized(s: Size) { if (s != view) { view = s; reset() } }

    /** two fingers at `c`, moved by `pan`; past the limits it gives way less and less */
    fun pinch(c: Offset, zoom: Float, pan: Offset) {
        val was = scale
        val z = if ((was < 1f && zoom < 1f) || (was > most && zoom > 1f)) zoom.pow(0.35f) else zoom
        scale = (was * z).coerceIn(0.6f, most * 1.5f)
        val k = scale / was; val q = c - Offset(view.width / 2, view.height / 2)
        x = q.x - (q.x - x) * k + pan.x; y = q.y - (q.y - y) * k + pan.y
    }
    fun drag(d: Offset) {
        x += if (abs(x + d.x) > edgeX() && x * d.x > 0) d.x * 0.35f else d.x
        y += if (abs(y + d.y) > edgeY() && y * d.y > 0) d.y * 0.35f else d.y
    }
    /** let go: back inside the limits, or on with the finger's speed */
    fun release(scope: CoroutineScope, v: Offset, d: Density) {
        stop()
        val s = scale.coerceIn(1f, most)
        val k = s / scale
        val tx = (x * k).coerceIn(-edgeX(s), edgeX(s)); val ty = (y * k).coerceIn(-edgeY(s), edgeY(s))
        if (s != scale || abs(tx - x) > 0.5f || abs(ty - y) > 0.5f) { to(scope, s, tx, ty, 220); return }
        jobs = listOf(scope.launch { AnimationState(x, v.x).animateDecay(splineBasedDecay(d)) { val e = edgeX(); x = value.coerceIn(-e, e); if (abs(value) > e) cancelAnimation() } },
            scope.launch { AnimationState(y, v.y).animateDecay(splineBasedDecay(d)) { val e = edgeY(); y = value.coerceIn(-e, e); if (abs(value) > e) cancelAnimation() } })
    }
    private fun to(scope: CoroutineScope, s: Float, tx: Float, ty: Float, ms: Int) {
        stop()
        val s0 = scale; val x0 = x; val y0 = y
        jobs = listOf(scope.launch { animate(0f, 1f, animationSpec = tween(ms, easing = FastOutSlowInEasing)) { t, _ -> scale = lerp(s0, s, t); x = lerp(x0, tx, t); y = lerp(y0, ty, t) } })
    }
    /** two taps at `p`: in to that place, or out again */
    fun toggle(scope: CoroutineScope, p: Offset) {
        if (!canZoom) return
        if (scale > 1.05f) { to(scope, 1f, 0f, 0f, 280); return }
        val s = 2.6f; val q = p - Offset(view.width / 2, view.height / 2)
        // the place that was tapped comes to the middle, as far as the picture's edges allow
        to(scope, s, (-(q.x - x) * s).coerceIn(-edgeX(s), edgeX(s)), (-(q.y - y) * s).coerceIn(-edgeY(s), edgeY(s)), 280)
    }
}

/** the pages on screen, for whoever holds the pager */
class PagerPages { val at = HashMap<Int, ZoomState>() }

/** `onTap`: where across the screen, 0 to 1. `onPull`: a pull down on a picture that isn't zoomed (dp, let go, dp a second). */
@Composable
fun PhotoPager(src: PagerSource, index: Int, onIndex: (Int) -> Unit, modifier: Modifier = Modifier, pages: PagerPages = remember { PagerPages() }, onTap: (Float) -> Unit,
               onPull: ((Float, Boolean, Float) -> Unit)? = null, onPlay: (Int) -> Unit = {}) {
    val now by rememberUpdatedState(src)
    val st = rememberPagerState(index) { now.count }
    val told by rememberUpdatedState(onIndex)
    val want by rememberUpdatedState(index)
    // only a page the finger went to is told of (one passed on the way to `index` isn't)
    val byHand = remember { booleanArrayOf(false) }
    LaunchedEffect(index) { if (index != st.currentPage) { byHand[0] = false; st.animateScrollToPage(index) } }
    LaunchedEffect(st) { launch { st.interactionSource.interactions.collect { if (it is DragInteraction.Start) byHand[0] = true } }; snapshotFlow { st.settledPage }.collect { if (it != want && byHand[0]) told(it) } }
    // only the ones either side are kept in memory (the library has tens of thousands)
    HorizontalPager(st, modifier.fillMaxSize(), pageSpacing = 16.dp, beyondViewportPageCount = 1) { i ->
        ZoomPage(i, now, pages, st.settledPage == i, onTap, onPull) { onPlay(i) }
    }
}

private val smooth = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

@Composable
private fun ZoomPage(i: Int, src: PagerSource, pages: PagerPages, here: Boolean, onTap: (Float) -> Unit, onPull: ((Float, Boolean, Float) -> Unit)?, onPlay: () -> Unit) {
    val video = src.video(i)
    val z = remember { ZoomState(if (video) 1f else 6f).apply { src.low(i)?.let { put(it) } } }
    var loading by remember { mutableStateOf(true) }
    var got by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val tap by rememberUpdatedState(onTap); val pull by rememberUpdatedState(onPull)
    DisposableEffect(Unit) { pages.at[i] = z; onDispose { if (pages.at[i] === z) pages.at.remove(i) } }
    // asked for again when the connection is back
    LaunchedEffect(got || Net.online) { if (!got) { src.load(i)?.let { z.put(it); got = true }; loading = false } }
    // a page that was left is as it was before it was zoomed into
    LaunchedEffect(here) { if (!here) z.reset() }
    if (here && !video) LaunchedEffect(Unit) {
        var fine: Fine? = null
        var asked = false
        try {
            snapshotFlow { Triple(z.scale, z.x, z.y) to z.view }.collectLatest { (t, _) ->
                if (t.first <= 1.3f) { z.sharp = null; return@collectLatest }
                delay(120) // once it stands still
                if (!asked) { val f = src.fine(i); asked = f != null || Net.online; fine = f }
                val f = fine ?: return@collectLatest
                val r = z.rect; val b = z.bmp ?: return@collectLatest
                // what is on screen, and a little more all round
                val mx = z.view.width * 0.12f; val my = z.view.height * 0.12f
                val at = Rect(((-mx - r.left) / r.width).coerceIn(0f, 1f), ((-my - r.top) / r.height).coerceIn(0f, 1f), ((z.view.width + mx - r.left) / r.width).coerceIn(0f, 1f), ((z.view.height + my - r.top) / r.height).coerceIn(0f, 1f))
                f.piece(at, r.width, b.width)?.let { z.sharp = it }
            }
        } finally { fine?.close() }
    }
    Box(Modifier.fillMaxSize().clipToBounds().onSizeChanged { z.resized(it.toSize()) }.semantics { contentDescription = src.name(i); onClick { tap(0.5f); true } }.pointerInput(Unit) { touches(z, scope, { tap(it) }, { pull }) }.drawBehind {
        val b = z.bmp ?: return@drawBehind
        val r = z.rect
        drawIntoCanvas { c ->
            c.nativeCanvas.drawBitmap(b, null, RectF(r.left, r.top, r.right, r.bottom), smooth)
            z.sharp?.let { s -> c.nativeCanvas.drawBitmap(s.bmp, null, RectF(r.left + s.at.left * r.width, r.top + s.at.top * r.height, r.left + s.at.right * r.width, r.top + s.at.bottom * r.height), smooth) }
        }
    }, Alignment.Center) {
        if (video) Box(Modifier.tap(label = "Play", action = onPlay).size(100.dp), Alignment.Center) { Sym(Icons.Rounded.PlayArrow, 76, Color.Black.copy(alpha = 0.35f)); Sym(Icons.Rounded.PlayArrow, 70) }
        else if (z.bmp == null && loading) Spinner(Color.White, 26.dp)
    }
}

private enum class Doing { nothing, moving, pulling, pinching, paging }

private suspend fun PointerInputScope.touches(z: ZoomState, scope: CoroutineScope, onTap: (Float) -> Unit, onPull: () -> ((Float, Boolean, Float) -> Unit)?) = awaitEachGesture {
    val first = awaitFirstDown()
    z.stop()
    val speed = VelocityTracker().apply { addPosition(first.uptimeMillis, first.position) }
    var doing = Doing.nothing
    var way = Offset.Zero
    var pulled = 0f
    var last = first.uptimeMillis
    while (true) {
        val e = awaitPointerEvent()
        val down = e.changes.filter { it.pressed }
        last = e.changes.first().uptimeMillis
        if (down.isEmpty()) break
        if (down.size >= 2) {
            if (doing == Doing.paging || doing == Doing.pulling) continue // the first finger's movement goes on
            if (z.canZoom) {
                doing = Doing.pinching
                z.pinch(e.calculateCentroid(true), e.calculateZoom(), e.calculatePan())
                speed.resetTracking()
            } else doing = Doing.paging
            e.changes.forEach { it.consume() }
            continue
        }
        val c = down[0]; val d = c.positionChange()
        speed.addPosition(c.uptimeMillis, c.position)
        way += d
        if (doing == Doing.pinching) doing = Doing.moving // one finger lifted: the other moves the picture
        if (doing == Doing.nothing && way.getDistance() > viewConfiguration.touchSlop) doing = when {
            // at its side, a zoomed picture gives way to the next one
            z.zoomed -> if (abs(way.x) > abs(way.y) && (if (way.x > 0) z.x >= z.edgeX() - 1f else z.x <= -z.edgeX() + 1f)) Doing.paging else Doing.moving
            onPull() != null && way.y > 0 && way.y > abs(way.x) * 1.3f -> Doing.pulling
            else -> Doing.paging
        }
        when (doing) {
            Doing.moving -> { z.drag(d); c.consume() }
            Doing.pulling -> { pulled += d.y; c.consume(); onPull()?.invoke(maxOf(0f, pulled).toDp().value, false, 0f) }
            else -> {}
        }
    }
    val v = speed.calculateVelocity()
    when (doing) {
        Doing.moving, Doing.pinching -> z.release(scope, Offset(v.x, v.y), this)
        Doing.pulling -> onPull()?.invoke(maxOf(0f, pulled).toDp().value, true, v.y / density)
        Doing.nothing -> if (last - first.uptimeMillis < viewConfiguration.longPressTimeoutMillis) {
            val at = first.position.x / size.width.coerceAtLeast(1)
            if (!z.canZoom) { onTap(at); return@awaitEachGesture }
            val again = withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) { awaitFirstDown() }
            if (again == null) onTap(at)
            else waitForUpOrCancellation()?.let { z.toggle(scope, it.position) }
        }
        Doing.paging -> {}
    }
}
