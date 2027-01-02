package app.monarth.android

import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.clipPath
import kotlinx.coroutines.ensureActive
import androidx.compose.foundation.systemGestureExclusion
import android.app.Activity
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.EaseIn
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.MarqueeSpacing
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.mediarouter.app.SystemOutputSwitcherDialogController
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min

/** Swift's .spring(response:, dampingFraction:) */
fun <T> springy(response: Float, damping: Float, end: T? = null): AnimationSpec<T> = (2 * PI / response).let { spring(damping, (it * it).toFloat(), end) }
/** the queue's and the closed player's curves */
private val SHEET: AnimationSpec<Float> = tween(170, easing = CubicBezierEasing(0.22f, 0.61f, 0.36f, 1f))
private const val FINE = 0.0005f

// MARK: - Full screen: its state

/** a song's lines as they are up on the screen; `woke`: one more each time the app comes back, for a fresh column */
/** A column of lyrics that is up: one, or in a join both songs' (`side` 1 the one ending, 2 the one coming in). */
internal data class LyricColumn(val id: String, val song: String?, val lines: List<LyricLine>, val side: Int, val ink: Ink?)
/** the columns up, and those fading out */
private class Columns { var last = emptyList<LyricColumn>(); val leaving = androidx.compose.runtime.mutableStateListOf<LyricColumn>(); val quiet = mutableSetOf<String>() }
/** Follows the join under way: how much of the screen is the second song's, looked at thirty times a second. */
@Composable
private fun mixShare(on: Boolean): androidx.compose.runtime.State<Float> {
    val k = remember { androidx.compose.runtime.mutableFloatStateOf(PlayerModel.blendShare().toFloat()) }
    LaunchedEffect(on) { if (on) while (true) { k.floatValue = PlayerModel.blendShare().toFloat(); MixSweep.k = k.floatValue; MixSweep.turn = PlayerModel.blendTurn().toFloat(); MixSweep.tone = PlayerModel.blendTone().toFloat(); delay(32); Front.wait() } }
    return k
}
/** Everything that moves on the full screen, in dp. Read while drawing, not while composing. */
@Stable
class FullState(private val scope: CoroutineScope, first: Item?) : FullStage {
    override var W by mutableFloatStateOf(0f)
    override var geo by mutableStateOf(QGeo(1f, 0f, 0f))
    /** where everything stands in this window */
    var plan by mutableStateOf(FullPlan(FullKind.phone, 0f, 0f, 0f, 0f, 0f, 0f)); private set
    fun fit(p: FullPlan) { if (p == plan) return; plan = p; W = p.W; geo = QGeo(p.h, p.top, p.bottom, if (p.phone && p.row) 222 - (KEYS - KEYS_ROW) else 222f) }
    /** how far the left part is from its place, on its way to the middle */
    fun moved(): Float = plan.toMiddle * (1 - pane.value)
    /** the cover's place as it is shown (`v` keeps the phone's own for when the window is a phone's again) */
    val cover: Float get() = plan.pinned ?: crossed() ?: (v.value + rest.value)
    /** 0 the small queue, 1 the full one; beside the player it is always whole */
    val fullness: Float get() = if (plan.phone) (qp - 1).coerceIn(0f, 1f) else 1f
    override val carries: Boolean get() = plan.pinned == null
    override fun ownZone(p: Offset): Zone? = if (plan.phone) null else plan.zone(p, showsLyrics || qp > 0.5f, moved(), nameH.value)
    /** opens the queue: the small one, or the whole where the small one would have no room */
    fun openQueue() = setQueue(if (plan.phone && geo.lift < 90) 2f else 1f, false)

    /** how far down the sheet is: 1 off the screen, 0 up */
    val sheet = Animatable(1f)
    val level = Animatable(0f)
    override val qp: Float get() = level.value
    /** The same for the lyrics and everything above them, in two parts: the way up to the small queue (0..1), and on to the full one
     *  (0..1). They don't take part in the spring: they come to rest at the small queue's height, and only what is below bounces. */
    val low = Animatable(0f)
    val high = Animatable(0f)
    /** how far the page rides up with the list. What stands above the controls keeps its place while they spring past the small queue, and is
     *  pushed along only once they reach the header. Without lyrics the cover and the name go with the controls, spring and all */
    fun rides(): Float {
        val g = geo
        if (!showsLyrics) return g.range * min(1f, high.value)
        val room = g.H - g.foot - g.bottom - g.lift - (g.top + 76)
        return maxOf(0f, g.range * min(1f, high.value), g.lifted(qp) - g.lift - max(0f, room))
    }
    private fun page(level: Float, spec: AnimationSpec<Float>, holds: Boolean = false) {
        scope.launch { low.animateTo(level.coerceIn(0f, 1f), spec) }
        scope.launch { high.animateTo(if (holds && showsLyrics) 0f else (level - 1).coerceIn(0f, 1f), spec) }
    }
    val drift = Animatable(Offset.Zero, Offset.VectorConverter)
    /** 1 while it is held: a touch larger */
    val lift = Animatable(0f)
    val nameH = Animatable(81f) // the height of the large name under the cover
    var held by mutableStateOf(false); private set
    var leaving by mutableStateOf(false); private set
    var swipe: FullSwipe? = null
    private var carrying by mutableStateOf(false)
    private var aim = 0f

    // the lyrics
    var lines by mutableStateOf<List<LyricLine>>(emptyList())
    var loading by mutableStateOf(true)
    /** no connection and no saved lyrics for this song */
    var offline by mutableStateOf(false)
    var lyricsFor by mutableStateOf<String?>(null)
    /** the song whose name and cover are up: set together with its lyrics, so the name never changes in the old layout first */
    var cur by mutableStateOf(first)
    /** the song before, while the layout changes: the name that is leaving stays its own, the one coming in is the new song's */
    var old by mutableStateOf<Item?>(null)
    /** the new song's cover coming in over the old one's on the way */
    val turn = Animatable(1f)
    private var turning: kotlinx.coroutines.Job? = null
    /** lyrics turned off with the lyrics button: remembered when the screen is closed and opened again, and from song to song */
    var coverOnly by mutableStateOf(Prefs.bool("player.coverOnly"))

    private val on: Boolean get() = !coverOnly && !Settings.lyricsHidden
    /** the lyrics can be shown for this song (there are some, or they are on their way) */
    /** both songs' lyrics while one runs into the other (null: only one is up) */
    var duo by mutableStateOf<Triple<PlayerModel.Blend, List<LyricLine>, List<LyricLine>>?>(null); private set
    /** a join between a song with lyrics and one without (`comes`: the second one has them): the cover and the name glide from the one
     *  place to the other half way through, together with the lyrics coming or going (`way`: how far) */
    class Cross(val blend: PlayerModel.Blend, val song: Item, val lines: List<LyricLine>, val comes: Boolean)
    private var crossing by mutableStateOf<Cross?>(null)
    private var way by mutableStateOf(Animatable(0f))
    private fun Cross.at() = if (comes) 1 - way.value else way.value
    val cross: Cross? get() = crossing?.takeIf { it.blend === PlayerModel.blend && on && plan.pinned == null }
    /** the cover's place in such a join (held by a finger, it is the finger's) */
    private fun crossed(): Float? = if (carrying) null else cross?.at()
    /** what is left of the way when the join is over, or cut short */
    private var rest by mutableStateOf(Animatable(0f))
    fun pairUp(x: PlayerModel.Blend?) {
        if (crossing != null && crossing?.blend !== x) {
            val at = crossing!!.at()
            crossing = null
            if (on && !carrying && plan.pinned == null) { val left = Animatable(at - v.value); rest = left; scope.launch { left.animateTo(0f, springy(0.45f, 0.88f, FINE)) } }
        }
        val y = x?.takeIf { it.a.id != it.b.id }
        if (y != null) {
            /** its lines, none if it is known to have none; null: not known */
            fun all(s: Item): List<LyricLine>? = (LyricsMemo[s.id] ?: LyricsStore.savedLines(s))?.takeIf { it.isNotEmpty() || !PlayerModel.isNewToServer(s.id) } ?: if (LyricsKnown.none(s)) emptyList() else null
            val l = all(y.a); val m = all(y.b)
            val one = l != null && m != null && l.isEmpty() != m.isEmpty() // (only one of them has lyrics)
            var over = y.join.course(MixJoin.sung(l.orEmpty()), MixJoin.sung(m.orEmpty()), if (one) 0.5 else 2.5)
            // lyrics that can't be shown together change as the next song becomes the current one: all the rest does then, too
            fun timed(l: List<LyricLine>?) = l?.any { it.t != null } == true
            if (!one && !(timed(l) && timed(m)) && !(LyricsKnown.none(y.a) && LyricsKnown.none(y.b))) over = y.join.atSwitch
            PlayerModel.goOver(y, over)
            if (one && crossing?.blend !== y) {
                val w = Animatable(if (PlayerModel.blendShare() > 0.5) 1f else 0f); way = w
                // (a little ahead of the middle: the glide is half way there as the songs are)
                scope.launch { while (PlayerModel.blend === y && PlayerModel.blendShare(0.15) <= 0.5) delay(40); if (PlayerModel.blend === y) w.animateTo(1f, springy(0.45f, 0.88f, FINE)) }
            }
            if (one) crossing = Cross(y, if (l.isEmpty()) y.b else y.a, l!!.ifEmpty { m!! }, l.isEmpty())
        }
        fun known(s: Item) = (LyricsMemo[s.id] ?: LyricsStore.savedLines(s))?.takeIf { l -> l.any { it.t != null } }?.also { LyricsMemo[s.id] = it }
        duo = x?.takeIf { it.a.id != it.b.id }?.let { b ->
            val l = known(b.a); val m = known(b.b)
            if (l == null || m == null) null else Triple(b, l, m)
        }
    }
    internal fun columns(woke: Int): List<LyricColumn> {
        val d = duo
        if (d != null && d.first === PlayerModel.blend && showsLyrics) return listOf(Triple(d.first.a, d.second, 1), Triple(d.first.b, d.third, 2)).mapNotNull { (s, l, side) -> if (l == null) null else LyricColumn("${s.id}|$woke", s.id, l, if (d.second != null && d.third != null) side else 0, Pic.square(s, 160)?.let(CoverInk::cached)?.ink) }
        cross?.let { c -> return listOf(LyricColumn("${c.song.id}|$woke", c.song.id, c.lines, 0, Pic.square(c.song, 160)?.let(CoverInk::cached)?.ink)) }
        return if (lines.isEmpty()) emptyList() else listOf(LyricColumn("$lyricsFor|$woke", lyricsFor, lines, 0, null))
    }
    override val canLyrics: Boolean get() = !Settings.lyricsHidden && (loading || lines.isNotEmpty())
    override val showsLyrics: Boolean get() = on && (loading || lines.isNotEmpty())
    override val atRest: Boolean get() = sheet.value == 0f && !leaving
    override fun places() = if (plan.phone) Places.of(W, geo, if (showsLyrics) low.value.coerceIn(0f, 1f) else max(0f, low.value), rides(), nameH.value) else plan.stand(nameH.value).art.let { Places(it, it) }

    private var lookFrom by mutableStateOf(CoverLook())
    private var lookTo by mutableStateOf(CoverLook())
    private val lookK = Animatable(1f)
    val look: CoverLook get() = lookFrom.to(lookTo, lookK.value.toDouble())
    val tint = EdgeTint(PlayerModel.current?.let { Pic.square(it, 160) })
    suspend fun turnTo(l: CoverLook, ms: Int) { if (l == lookTo) return; lookFrom = look; lookTo = l; lookK.snapTo(0f); lookK.animateTo(1f, tween(ms, easing = EaseInOut)) }

    init {
        // lyrics (or the knowledge that there are none) loaded ahead are there from the first frame: no spinner swapped for the
        // cover after the opening (read from the phone's copy when not in memory yet: the first open after launch)
        if (first != null) (LyricsMemo[first.id] ?: LyricsStore.savedLines(first)?.also { LyricsMemo[first.id] = it })?.let { lines = it; loading = false; lyricsFor = first.id }
        if (first != null && loading && LyricsKnown.none(first)) { loading = false; lyricsFor = first.id }
        // the cover's colours for the text and the edge fades, known already: the first frame has them
        first?.let { Pic.square(it, 160) }?.let(CoverInk::cached)?.let { lookFrom = it; lookTo = it }
        aim = if (showsLyrics) 0f else 1f
    }
    /** the cover's place, 0 small to 1 large: everything that rides or fades with it goes by this */
    val v = Animatable(aim)
    /** something is beside the player (or over the fold): 1, or nothing is: 0 */
    val pane = Animatable(1 - aim)
    /** the lyrics, where they don't fade with the cover's way */
    val words = Animatable(1 - aim)

    // the sheet

    fun open() { scope.launch { sheet.animateTo(0f, tween(450, easing = CubicBezierEasing(0.22f, 0.61f, 0.36f, 1f))) } }
    fun close() {
        if (leaving) return
        leaving = true
        PlayerModel.covered = false
        // (outlives this screen: closing half way must not leave it marked open)
        // And it always gets there: a last touch of the drag that comes in late takes the sheet over and ends this animation, which left
        // the screen where it was, half way down and deaf to every touch. So it sets off again, and is gone at the end whatever happens.
        App.main {
            try {
                withContext(scope.coroutineContext[androidx.compose.runtime.MonotonicFrameClock]!!) {
                    for (go in 1..4) try { sheet.animateTo(1f, tween(300, easing = CubicBezierEasing(0.4f, 0f, 0.6f, 1f))); break } catch (e: CancellationException) { ensureActive() }
                }
            } finally { PlayerModel.showFull = false; DebugLog.log("full", "closed") }
        }
    }
    override fun dragSheet(y: Float) { if (leaving) return; if (PlayerModel.covered) PlayerModel.covered = false; scope.launch { if (!leaving) sheet.snapTo(y / geo.H) } }
    override fun endSheet(close: Boolean) { if (close) close() else if (!leaving) scope.launch { if (!leaving) sheet.animateTo(0f, SHEET) } }
    /** Android's back, as it is drawn in from the edge: the screen gives way a little, and goes when it is let go */
    suspend fun peek(p: Float) { if (leaving) return; PlayerModel.covered = false; sheet.snapTo(0.12f * p) }

    // the queue

    // on a tight spring, not set outright: a fast flick is over in three or four touches, and the queue jumped open in as many steps
    // with nothing left to glide. A slow drag still stays under the finger.
    override fun dragQueue(level: Float, holds: Boolean) { page(level, springy(0.13f, 0.9f, FINE), holds); scope.launch { this@FullState.level.animateTo(level, springy(0.13f, 0.9f, FINE)) } }
    override fun returnQueue(level: Float) { page(level, springy(0.3f, 0.92f, FINE)); scope.launch { this@FullState.level.animateTo(level, springy(0.3f, 0.92f, FINE)) } }
    /** a short spring: snappy, and it carries on smoothly from wherever the finger let go. A quick flick up into the small queue
     *  overshoots a little and springs back into place, and so does the small queue reached from above */
    override fun setQueue(level: Float, elastic: Boolean) {
        val spec: AnimationSpec<Float> = if (elastic || (level == 1f && qp > 1.03f)) springy(0.42f, 0.6f, FINE) else springy(0.3f, 0.92f, FINE)
        // (the lyrics and what is above them: there without the bounce. No lyrics: the cover and the name bounce with the rest)
        page(level, if (showsLyrics && level == 1f) springy(0.3f, 1f, FINE) else spec)
        scope.launch { this@FullState.level.animateTo(level, spec) }
    }

    // the cover

    fun glide(large: Boolean, spec: AnimationSpec<Float> = springy(0.45f, 0.88f, FINE), back: AnimationSpec<Offset> = springy(0.45f, 0.88f)) {
        aim = if (large) 1f else 0f
        carrying = false
        scope.launch { v.animateTo(aim, spec) }
        scope.launch { drift.animateTo(Offset.Zero, back) }
    }
    /** the lyrics went off or on by themselves (the button, or a song with none): the cover goes to its other place */
    fun follow(lyrics: Boolean) { if (!carrying && aim != (if (lyrics) 0f else 1f)) glide(!lyrics) }
    override fun lift(on: Boolean) { if (held == on) return; held = on; scope.launch { lift.animateTo(if (on) 1f else 0f, if (on) springy(0.25f, 0.7f, FINE) else springy(0.42f, 0.8f, FINE)) } }
    override fun carry(h: Held) {
        carrying = true
        scope.launch { v.animateTo(h.v, springy(0.13f, 0.9f, FINE)) }
        scope.launch { drift.animateTo(h.drift, springy(0.13f, 0.9f)) }
    }
    /** The cover let go of: it glides into the place it was taken to (the lyrics go off or on with it), or back. */
    override fun settle(large: Boolean) {
        val change = large == showsLyrics && (large || canLyrics)
        if (change) { coverOnly = large; Prefs.set("player.coverOnly", large) }
        glide(!showsLyrics, springy(0.42f, 0.8f, FINE), springy(0.42f, 0.8f))
    }
    val isCarried: Boolean get() = carrying
    fun toggleLyrics() { coverOnly = !coverOnly; Prefs.set("player.coverOnly", coverOnly) }

    /** the song changed: its lines, its name and its cover go up in one update */
    suspend fun change(c: Item) {
        val m = LyricsMemo[c.id] ?: withContext(Dispatchers.IO) { LyricsStore.savedLines(c) }
        val on = on; val before = on && (loading || lines.isNotEmpty())
        val after: Boolean
        if (m != null && (m.isNotEmpty() || !PlayerModel.isNewToServer(c.id))) { LyricsMemo[c.id] = m; lines = m; loading = false; after = on && m.isNotEmpty() }
        else if (LyricsKnown.none(c)) { lines = emptyList(); loading = false; after = false }
        else { lines = emptyList(); loading = true; after = on }
        lyricsFor = c.id; offline = false
        // a cover held while its song ends is let go of
        if (carrying) { swipe?.songChanged(); glide(!after) }
        if (before != after && cur != null && cross == null) { old = cur; turning?.cancel(); turn.snapTo(0f); turning = scope.launch { turn.animateTo(1f, springy(0.45f, 0.88f, FINE)); delay(250); old = null } }
        cur = c
    }

    suspend fun loadSong(it: Item?) {
        // lines loaded ahead (the next song's always are) go up at once; otherwise the last song's go and the new ones load
        // (a new song's remembered "none" isn't trusted: its lyrics may be on their way)
        if (it == null) { lines = emptyList(); loading = false; return }
        LyricsMemo[it.id]?.let { m -> if (m.isNotEmpty() || !PlayerModel.isNewToServer(it.id)) { lines = m; loading = false; lyricsFor = it.id; if (m.isEmpty()) PlayerModel.recheckNoLyrics(it); return } }
        // a song the server says has no lyrics: straight to its cover (and asked whether it has got some since)
        if (LyricsKnown.none(it) && withContext(Dispatchers.IO) { LyricsStore.savedLines(it) } == null) { if (it.id == PlayerModel.current?.id) { lines = emptyList(); loading = false; lyricsFor = it.id; offline = false; PlayerModel.recheckNoLyrics(it) }; return }
        lines = emptyList(); loading = true; lyricsFor = it.id; offline = false
        // an answer for a song that is no longer the current one must not overwrite the new song's lyrics
        fun gone() = it.id != PlayerModel.current?.id
        LyricsStore.cached(it.id)?.let { c -> lines = c; loading = false; return }
        // offline, lyrics that weren't saved can't be fetched (they are when the connection is back)
        if (!Net.online) {
            val s = LyricsStore.load(it); if (gone()) return
            lines = s ?: emptyList(); loading = false; offline = s == null; return
        }
        var r = LyricsStore.load(it)
        if (r == null && LyricsStore.didFail(it.id)) { delay(1200); r = LyricsStore.load(it) }
        // a song new to the server (online, or filed moments ago): its lyrics are looked up once it is saved, so "none" now usually
        // means "not yet". Asked again every 3 s for 90 s, "Loading lyrics" up meanwhile.
        if (r == null && PlayerModel.isNewToServer(it.id)) {
            val until = System.currentTimeMillis() + 90_000
            while (r == null && System.currentTimeMillis() < until && !LyricsKnown.none(it)) {
                // the live connection says when they are ready: then this is only a slow fallback
                delay(if (LiveSocket.connected) 10_000 else 3_000)
                if (gone()) return
                r = LyricsStore.loadFresh(it)
            }
        }
        if (gone()) return
        lines = r ?: emptyList(); loading = false
    }
    /** the server re-timed the lyrics on screen (or just found some): the new lines go up in their place */
    suspend fun renew(id: String) {
        val c = PlayerModel.current ?: return
        if (c.id != id) return
        val r = if (lines.isEmpty()) LyricsStore.loadFresh(c) else LyricsStore.load(c)
        if (PlayerModel.current?.id != id || (r == null && loading && !LyricsKnown.none(c))) return // still waiting for a new song's lyrics: the wait above goes on
        lines = r ?: emptyList(); loading = false; lyricsFor = id
    }
}

// MARK: - The swipes

/** Follows one finger at a time over the whole screen, from a place that doesn't move with it. A touch that turns into one of the
 *  screen's swipes is taken from whatever button or list is under it, so letting go never counts as a tap. */
private suspend fun PointerInputScope.swipes(st: FullState) = awaitEachGesture {
    val d = awaitFirstDown(false, PointerEventPass.Initial)
    val at = d.position / density - Offset(if (st.plan.phone) st.plan.x else 0f, 0f)
    val zone = zoneAt(at, st)
    if (zone == Zone.none) return@awaitEachGesture
    val sw = FullSwipe(st, at, zone)
    st.swipe = sw
    val vt = VelocityTracker().apply { addPosition(d.uptimeMillis, d.position) }
    var t = Offset.Zero; var done = false; var rested = false; var past = 0L; var moves = 0
    try {
        while (true) {
            // held still for a moment on the large cover: it is picked up
            val e = if (!rested && !sw.taken) withTimeoutOrNull((180 - past).coerceAtLeast(1)) { awaitPointerEvent(PointerEventPass.Initial) } else awaitPointerEvent(PointerEventPass.Initial)
            if (e == null) { rested = true; if (t.getDistance() <= 8) sw.rests(); continue }
            val c = e.changes.firstOrNull { it.id == d.id } ?: break
            past = c.uptimeMillis - d.uptimeMillis
            // (a finger the system took away, for its back gesture or a panel of its own, is told as one that lifted, but used up already:
            // that is no letting go, and everything returns to where it was)
            if (!c.pressed && c.isConsumed) break
            if (!c.pressed) {
                var v = vt.calculateVelocity().let { v -> Offset(v.x, v.y) / density }
                // a busy phone hears of only a few of the finger's places, too far apart to tell a speed from: a quick swipe is still
                // one, by where it ended and how long it took
                val to = (c.position - d.position) / density
                if (to.getDistance() > 24 && (moves < 4 || (to - t).getDistance() > 24)) { t = to; v = to * (1000f / max(1L, past)); sw.move(t) }
                if (sw.taken) c.consume(); sw.end(t, v); done = true; break
            }
            moves++
            vt.addPosition(c.uptimeMillis, c.position)
            t = (c.position - d.position) / density
            sw.move(t)
            if (sw.taken) e.changes.forEach { it.consume() }
        }
    } finally { if (!done) sw.cancel(); st.swipe = null }
}

// MARK: - The screen

@Composable
fun NowPlaying() = BoxWithConstraints(Modifier.fillMaxSize()) {
    val scope = rememberCoroutineScope()
    val st = remember { FullState(scope, PlayerModel.current) }
    st.fit(fullPlan(maxWidth.value, maxHeight.value))
    val plan = st.plan
    val it = PlayerModel.current
    val g = st.geo
    var early by remember { mutableStateOf(st.lines.isNotEmpty()) } // lines there from the first frame slide up with the sheet
    var late by remember { mutableStateOf(false) }
    var woke by remember { mutableIntStateOf(0) }
    val showLyrics = st.showsLyrics

    LaunchedEffect(Unit) {
        DebugLog.log("player", "open")
        st.open()
        delay(180); early = true; delay(300); late = true
    }
    // the song changed: its lines are put up in one update with its name and cover
    LaunchedEffect(it?.id, Net.online) { if (it != null && it.id != st.cur?.id) st.change(it); st.loadSong(it); if (it != null) st.cur = it }
    LaunchedEffect(it == null) { if (it == null) st.close() }
    val blend = PlayerModel.blend
    remember(blend) { st.pairUp(blend); if (blend != null) { MixSweep.k = PlayerModel.blendShare().toFloat(); MixSweep.turn = PlayerModel.blendTurn().toFloat(); MixSweep.tone = PlayerModel.blendTone().toFloat() } }
    LaunchedEffect(Unit) { LyricsChanged.flow.collect { id -> launch { st.renew(id) } } }
    // the lyrics on or off, by the button or because the next song has none: the cover glides between its places, the rest fades
    LaunchedEffect(showLyrics) { st.follow(showLyrics) }
    // they stay up a moment after they are turned off, to fade out (then they are taken down: nothing is drawn unseen)
    var lyricsUp by remember { mutableStateOf(showLyrics) }
    LaunchedEffect(showLyrics) { if (!showLyrics) delay(600); lyricsUp = showLyrics }
    // the colours of the cover for the text and the edges (no cover: Monarth's own dark red, as the backdrop behind them)
    // (the queue ran out and guests are invited: no song is shown)
    val waiting = PlayerModel.awaiting
    val song = animateFloatAsState(if (waiting) 0f else 1f, tween(500, easing = EaseInOut), label = "song")
    val cover = if (waiting) null else it?.let { i -> Pic.square(i, 160) }
    LaunchedEffect(cover) { val l = cover?.let { u -> CoverInk.load(u) } ?: CoverLook.monarth; st.turnTo(l, if (PlayerModel.joining) 1500 else if (PlayerModel.smoothChange) 500 else 300) }
    LaunchedEffect(PlayerModel.next?.id) { PlayerModel.next?.let { n -> Pic.square(n, 160) }?.let { u -> CoverInk.load(u); CoverColours.load(u) } }
    // nothing is drawn while the app is away, and lines that changed meanwhile would come back half way through their fades: the
    // lyrics are put up afresh, at their place
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        var away = false
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) away = true else if (e == Lifecycle.Event.ON_START && away) { away = false; cameBack = android.os.SystemClock.uptimeMillis(); woke++ } }
        owner.lifecycle.addObserver(o); onDispose { owner.lifecycle.removeObserver(o) }
    }
    // fully up and not being dragged: what is behind it stops moving (it carries on the moment the sheet moves)
    val rest by remember { derivedStateOf { st.atRest } }
    LaunchedEffect(rest) { if (rest) { delay(700); PlayerModel.covered = true } else PlayerModel.covered = false }
    DisposableEffect(Unit) { onDispose { PlayerModel.covered = false } }
    // the screen stays on only while lyrics are being sung along to (lines up, playing, not under the full queue); otherwise it
    // locks after the usual time
    val full by remember { derivedStateOf { st.plan.phone && st.qp > 1.5f } }
    val queued by remember { derivedStateOf { !st.plan.phone && st.qp > 0.5f } } // the queue is beside the player, in the lyrics' place
    // the left part moves to the middle when nothing is beside it, and back
    LaunchedEffect(showLyrics || queued) { st.pane.animateTo(if (showLyrics || queued) 1f else 0f, springy(0.45f, 0.88f, FINE)) }
    LaunchedEffect(showLyrics) { st.words.animateTo(if (showLyrics) 1f else 0f, tween(300, easing = EaseInOut)) }
    val view = LocalView.current
    val awake = showLyrics && st.lines.isNotEmpty() && PlayerModel.isPlaying && !full && !queued
    DisposableEffect(awake) { view.keepScreenOn = awake; onDispose { view.keepScreenOn = false } }
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(st.held) { if (st.held) haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) }
    if (BuildConfig.DOORS) LaunchedEffect(Unit) { while (true) { if (Tour.openQueue) { Tour.openQueue = false; st.openQueue() }; delay(200) } }

    // back: the queue first, then the screen
    PredictiveBackHandler(!st.leaving) { p ->
        try {
            if (st.qp > 0.5f) { p.collect { }; st.setQueue(0f, false) } else { p.collect { b -> st.peek(b.progress) }; st.close() }
        } catch (e: CancellationException) { scope.launch { if (!st.leaving) st.endSheet(false) }; throw e }
    }

    val px = LocalDensity.current.density
    // (the swipes are followed here, on what doesn't move; gone while it leaves, so what is under it can be touched already)
    Box(Modifier.fillMaxSize().then(if (st.leaving) Modifier else Modifier.pointerInput(st) { swipes(st) })
        // the small cover stands in the strip where Android's back begins: a drag of it is the app's
        .then(if (!st.leaving && plan.phone && showLyrics && st.carries) Modifier.systemGestureExclusion { val r = reach(st.places().small); androidx.compose.ui.geometry.Rect(r.left * px, r.top * px, r.right * px, r.bottom * px) } else Modifier)) {
        // it slides, solid, and is never faded: see-through, the whole screen had to be drawn aside and blended for every frame
        Box(Modifier.fillMaxSize().graphicsLayer { translationY = st.sheet.value * size.height; clip = true }.background(hex(0x0A0A0C))) {
            val glass = rememberGlass()
            // (what is behind is copied for the glass only while there is glass: the full queue's close button)
            val near by remember { derivedStateOf { st.plan.phone && st.qp > 1.2f } }
            var glassy by remember { mutableStateOf(false) }
            LaunchedEffect(near) { if (!near) delay(400); glassy = near } // (the button slides out first)
            val behind = if (glassy) Modifier.hazeSource(glass) else Modifier
            // the phone's layout, in the middle of a wider window; the other layouts place their parts in the whole of it
            val col = if (plan.kind == FullKind.column) Modifier.offset(x = plan.x.dp).width(plan.W.dp).fillMaxHeight() else Modifier.fillMaxSize()
            Box(Modifier.fillMaxSize().then(behind)) {
                BackdropView(cover, PlayerModel.lit, st.tint, Modifier.fillMaxSize(), smooth = PlayerModel.smoothChange, pair = blend?.let { x -> Pic.square(x.a, 160)?.let { a -> Pic.square(x.b, 160)?.let { a to it } } }, quick = blend?.join?.quick == true)
                if (late) GrainView()
            }
            if (showLyrics || lyricsUp || st.cross != null || (st.isCarried && st.canLyrics)) Box(col.graphicsLayer { alpha = song.value }) { LyricsLayer(st, early, woke, showLyrics, queued) }
            EdgeFades(st)
            // the small cover closes the screen
            if (it != null && (plan.small || (plan.phone && showLyrics))) Box(col) {
                val a = if (plan.phone) null else plan.stand(NAME).art
                Box(Modifier.graphicsLayer { if (a == null) translationY = -st.rides().dp.toPx() else translationX = st.moved().dp.toPx() }.offset((a?.left ?: 16f).dp, (a?.top ?: (g.top + 14)).dp).tap(press = false, label = "Close the player") { st.close() }.size(44.dp))
            }
            val named = if (st.cur == null || st.cur?.id == it?.id) it else st.cur
            if (named != null) Box(col.graphicsLayer { alpha = song.value }) { ArtStage(st, named, plan.pinned?.let { p -> p == 0f } ?: showLyrics) }
            AnimatedVisibility(waiting, col.padding(top = (g.top + 76).dp, bottom = (g.foot + g.bottom).dp).graphicsLayer { if (plan.phone) translationY = (-st.rides() - g.lift * st.low.value.coerceIn(0f, 1f) / 2).dp.toPx() }, enter = fadeIn(tween(500)), exit = fadeOut(tween(500))) {
                Box(Modifier.fillMaxSize(), Alignment.Center) { ShimmerText("Waiting For Songs", lato(LYRIC_SIZE), st.look.ink.color()) }
            }
            // the fade under the risen controls (the cover's bottom colour), half strength. Always there, at nothing while the queue is
            // closed: put in only once the queue opened, it snapped into view
            val fade = g.lift + g.foot + 72 + g.bottom
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(fade.dp).graphicsLayer { val q = if (st.plan.phone) min(1f, max(0f, st.qp)) else 0f; alpha = 0.5f * q; translationY = (24 * (1 - q)).dp.toPx() }
                .drawBehind { val c = st.tint.now.bottom.color(0.62); drawRect(Brush.verticalGradient(0f to c.copy(alpha = 0f), 150 / fade to c, 1f to c)) })
            // the queue: always as tall as the full queue, moved (never resized) with the finger
            // (beside the player it fades in, in the lyrics' place)
            if (late) Box(col) {
                val p = plan.pane; val high = if (plan.phone) g.H - g.qtop else p.height
                Box((if (plan.phone) Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(high.dp) else Modifier.offset(p.left.dp, p.top.dp).size(p.width.dp, high.dp)).then(behind)
                    .graphicsLayer { val q = st.qp; val on = st.plan.phone; alpha = (if (on) q * 5 else 2 * q - 1).coerceIn(0f, 1f); translationY = if (q < 0.01f) st.geo.H.dp.toPx() * 2 else if (on) g.listY(q).dp.toPx() else (24 * (1 - q.coerceIn(0f, 1f))).dp.toPx() }) { QueuePanel(st, full, high) }
            }
            if (plan.phone) Box(col) { QueueBar(st); CloseQueue(st, full, glass) }
            // no fade on the way to the full queue: the controls slide up and are cut off at the status bar's edge
            Box(if (plan.phone) col.padding(top = g.top.dp).clipToBounds() else Modifier.offset(x = (plan.mid - plan.keysW / 2).dp).width(plan.keysW.dp).fillMaxHeight()) { Controls(st, it, !st.loading && st.lines.isEmpty(), full, showLyrics, queued) }
            // the song's menu: the top right corner, level with the small cover
            if (!full) Box(Modifier.align(Alignment.TopEnd).padding(top = (g.top + 8).dp, end = 12.dp)) { if (it != null) PlayerMenu(it, { st.look.ink.color() }, true) }
        }
    }
}

/** with no queue: a faint bar at the very bottom, under the controls. A tap or a pull up opens the queue */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.QueueBar(st: FullState) {
    val on by remember { derivedStateOf { st.qp < 0.3f } }
    Box(Modifier.align(Alignment.BottomCenter).padding(bottom = max(2f, st.geo.bottom - 21).dp).graphicsLayer { alpha = max(0f, 1 - max(0f, st.qp) * 3) }
        .tap(on, label = "Show the queue") { st.openQueue() }.size(140.dp, 36.dp), Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.size(40.dp, 4.dp).drawBehind { drawRoundRect(st.look.ink.color(0.35), cornerRadius = CornerRadius(size.height / 2)) })
        }
    }
}

/** the full queue's close button: on top of everything, sliding in from the right once the queue is full. It closes the queue
 *  altogether (not back to the small one). */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.CloseQueue(st: FullState, full: Boolean, glass: dev.chrisbanes.haze.HazeState) {
    val far = with(LocalDensity.current) { (140 + st.plan.x).dp.roundToPx() } // (out of the window, not only of the column)
    AnimatedVisibility(full, Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = (12 + st.geo.bottom * 0.6f).dp),
        enter = slideInHorizontally(tween(300, easing = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f))) { far }, exit = slideOutHorizontally(tween(200, easing = EaseOut)) { far }) {
        CompositionLocalProvider(LocalGlass provides glass) {
            Box(Modifier.tap(label = "Close the queue") { st.setQueue(0f, false) }.size(52.dp).glass(RoundedCornerShape(26.dp)), Alignment.Center) { Sym(Ic.close, 26, hex(0xF2F2F2)) }
        }
    }
}

// MARK: - The lyrics' place

/** the lyrics over the small queue are drawn at this size */
private const val SMALLER = 0.82f

/** The lyrics column: 76 under the status bar, 222 above the bottom (in a layout with two parts: its pane); and what stands there while they load, or can't. */
@Composable
private fun LyricsLayer(st: FullState, early: Boolean, woke: Int, showLyrics: Boolean, queued: Boolean) {
    val g = st.geo; val plan = st.plan; val phone = plan.phone
    val risen by remember { derivedStateOf { st.plan.phone && st.qp > 0.5f } }
    fun fades() = st.plan.pinned != null // by themselves, not with the cover's way
    val unseen by remember { derivedStateOf { if (!st.plan.phone && st.qp > 0.98f) true else st.qp > 1.98f || (if (fades()) st.words.value < 0.02f else st.cover > 0.98f) } }
    val cut by remember { derivedStateOf { st.plan.phone && st.qp > 0.001f } }
    Box(Modifier.fillMaxSize().graphicsLayer {
        val q = st.qp
        if (phone) translationY = -st.rides().dp.toPx()
        // (beside the player the queue takes their place: they go before it comes)
        alpha = ((if (!phone) 1 - 2 * q else ((0.95f - st.rides() / g.range) / 0.5f).coerceIn(0f, 1f) /* (gone before the full queue is there, but not for a pull that springs back) */) * if (fades()) st.words.value else max(0f, 1 - 1.3f * max(0f, st.cover))).coerceIn(0f, 1f)
        compositingStrategy = if (cut) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }.drawWithContent {
        drawContent()
        // the risen controls cover the column's lower part: the lines fade out above them
        if (cut) {
            val y2 = (g.H - g.foot - g.bottom - max(0f, g.lifted(st.qp) - st.rides())).dp.toPx(); val y1 = y2 - (0.14f * g.lift * st.qp.coerceIn(0f, 1f)).dp.toPx()
            drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), y1, max(y1 + 1, y2)), blendMode = BlendMode.DstIn)
        }
    }) {
        val p = plan.pane
        val area = if (phone) Modifier.fillMaxSize().padding(top = (g.top + 76).dp, bottom = (g.foot + g.bottom).dp, end = LYRIC_EDGE)
        // (what animates between songs asks its content to fill the window: the pane keeps its own size)
        else Modifier.fillMaxSize().wrapContentSize(Alignment.TopStart).offset(p.left.dp, p.top.dp).size(p.width.dp, p.height.dp)
        val cols = if (early) st.columns(woke) else emptyList()
        // the last song's lines stay, still, and fade out as the new ones come up: taken away at once, the column was empty for the
        // moment the new one needed to find its place (the same song's put up afresh: at once)
        val up = remember { Columns() }
        if (up.last.map { it.id } != cols.map { it.id }) {
            val songs = cols.map { it.song }
            up.leaving.removeAll { l -> l.song in songs }
            up.leaving.addAll(up.last.filter { l -> l.song !in songs })
            val before = up.last.map { it.song }; up.quiet.clear()
            up.quiet += cols.filter { it.song in before || it.side == 2 || !PlayerModel.joining && (up.last.isEmpty() || !PlayerModel.smoothChange) }.map { it.id }
        }
        up.last = cols
        for (c in up.leaving.toList() + cols) androidx.compose.runtime.key(c.id) {
            val gone = c in up.leaving
            val there = remember { Animatable(if (c.id in up.quiet) 1f else 0f) }
            LaunchedEffect(gone) { there.animateTo(if (gone) 0f else 1f, tween(if (PlayerModel.joining) 600 else 220, easing = if (gone) EaseOut else EaseIn)); if (gone) up.leaving.remove(c) }
            // two songs run into one another: their lines lie in the same place, and the second song's background and words fade in over the first's
            // (both songs' always make up one whole, so the screen is never without any)
            val single = remember { Animatable(if (c.side == 0) 1f else 0f) }
            LaunchedEffect(c.side) { single.animateTo(if (c.side == 0) 1f else 0f, tween(500, easing = EaseInOut)) }
            val hidden = animateFloatAsState(if (risen && c.side != 0 && c.song != PlayerModel.current?.id) 0f else 1f, tween(400, easing = EaseInOut), label = "hidden")
            // while the join plays a bar of a song round and round, its words fade away
            val f = PlayerModel.loopFade?.takeIf { c.side == 0 && it.song == c.song }
            val round = animateFloatAsState(if (f != null) 0f else 1f, tween(f?.over ?: 400, easing = EaseInOut), label = "round")
            Box(Modifier.fillMaxSize().graphicsLayer {
                val w = MixSweep.k; val mine = if (c.side == 1) 1 - w else if (c.side == 2) w else 1f
                alpha = there.value * hidden.value * (mine + (1 - mine) * single.value) * round.value
                // a little smaller while the small queue covers the lower part: the whole sung line fits over the controls, and the start of
                // the next (drawn smaller, not laid out anew: the lines break where they did)
                if (phone) {
                    val s = 1 - (1 - SMALLER) * st.low.value.coerceIn(0f, 1f); scaleX = s; scaleY = s
                    transformOrigin = TransformOrigin(18.dp.toPx() / max(1f, size.width), (g.top + 76).dp.toPx() / max(1f, size.height))
                }
            }) {
                CompositionLocalProvider(LocalInk provides (c.ink ?: st.look.ink)) {
                    LyricsView(c.lines, c.song, area, unseen = unseen, tappable = !gone && showLyrics && !queued && c.song == st.lyricsFor, topInset = if (phone) (-12).dp else 32.dp, bottomInset = ((if (phone) g.H else p.height) * 0.4f).dp,
                        anchor = if (risen) 0.2f else 0.4f, shown = if (risen) ((g.H - g.top - 76 - g.foot - g.bottom - 1.14f * g.lift) / SMALLER).dp else null)
                }
            }
        }
        // centred on the screen, not the column; and in what is still seen over the risen controls
        val middle = if (phone) area.offset(23.dp).graphicsLayer { translationY = (-g.lift * st.low.value.coerceIn(0f, 1f) / 2).dp.toPx() } else area
        // (only if they take a moment: lyrics that are nearly there don't flash it first)
        AnimatedVisibility(st.loading && st.lines.isEmpty() && showLyrics, middle, enter = fadeIn(tween(200, 300, EaseIn)), exit = fadeOut(tween(150, easing = EaseOut))) {
            Box(Modifier.fillMaxSize(), Alignment.Center) { ShimmerText("Loading lyrics", lato(LYRIC_SIZE), st.look.ink.color()) }
        }
        if (st.offline && st.lines.isEmpty()) Column(middle, Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            val c = st.look.ink.color(0.55)
            Sym(Ic.wifiOff, 28, c); Txt("Lyrics need a connection", lato(22, c))
        }
    }
}

/** A line of text with a light sweeping across it, over and over: something is on its way. */
@Composable
fun ShimmerText(text: String, style: TextStyle, color: Color) {
    val p = if (LocalStill.current) null else rememberInfiniteTransition(label = "shimmer").animateFloat(0f, 1f, infiniteRepeatable(tween(1500, easing = LinearEasing)), label = "p")
    BasicText(text, Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val w = max(60.dp.toPx(), size.width * 0.45f); val x = -w + (p?.value ?: 0f) * (size.width + w)
        val low = color.copy(alpha = color.alpha * 0.28f)
        drawRect(Brush.horizontalGradient(0f to low, 0.5f to color, 1f to low, startX = x, endX = x + w), blendMode = BlendMode.SrcIn)
    }, style.copy(color = Color.White))
}

/** shown only when the wait is longer than 0.3 s */
@Composable
private fun LateSpinner() {
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(300); show = true }
    Box(Modifier.padding(top = 20.dp).height(if (show) 26.dp else 0.dp)) { if (show) Spinner(Color.White.copy(alpha = 0.68f), 26.dp, 3.dp) }
}

// MARK: - The cover and its names

/** The cover with its names, one moving piece: the large name under it, the small one beside it, all placed from the same numbers in
 *  the same frame. Moved each by itself, the names trailed behind the cover. */
@Composable
private fun ArtStage(st: FullState, song: Item, showLyrics: Boolean) {
    val plan = st.plan; val g = st.geo; val pinned = plan.pinned != null
    // the widths of the two names
    val wide = if (plan.phone) st.W - 36 else plan.keysW - 32; val narrow = if (plan.phone) st.W - (if (Television.near) 134 else 90) /* (clear of the Chromecast button) */ else plan.keysW - 90
    val old = st.old
    val smallName = if (showLyrics || pinned) song else old ?: song
    val largeName = if (showLyrics && !pinned) old ?: song else song
    // laid out at its largest size and scaled down, never resized: under a finger, a new layout for every step dropped frames
    val side = remember(plan) { if (plan.phone) Places.side(st.W, g.H - (g.top + 64) - (g.foot + g.bottom)) else plan.stand(NAME).art.width }
    /** left, top and side of the cover now, and its large place's side */
    fun now(): FloatArray {
        val p = st.places(); val v = st.cover; val d = if (plan.phone) st.drift.value else Offset(st.moved(), 0f)
        val s = (p.small.width + (p.large.width - p.small.width) * v) * (1 + 0.04f * st.lift.value)
        return floatArrayOf(p.small.center.x + (p.large.center.x - p.small.center.x) * v + d.x - s / 2, p.small.center.y + (p.large.center.y - p.small.center.y) * v + d.y - s / 2, s, p.large.width)
    }
    // one name hands over to the other around half way (never neither)
    fun big(): Float { val u = ((st.cover - 0.3f) / 0.4f).coerceIn(0f, 1f); return u * u * (3 - 2 * u) }
    val d = LocalDensity.current
    val scope = rememberCoroutineScope()
    val measured = remember { booleanArrayOf(false) }
    Box(Modifier.fillMaxSize()) {
        val ink = st.look.ink.color()
        val shadow = with(d) { Shadow(Color.Black.copy(alpha = 0.75f), Offset(0f, 1.dp.toPx()), 4.dp.toPx()) }
        // the name on screen: a tap lists the song's album and artists to go to (a swipe there is the screen's, as beside it)
        var places by remember(song.id) { mutableStateOf(false) }
        val name = Modifier.tap(label = "Go to album or artist") { if (hasPlaces(song)) places = true }
        val hush = if (showLyrics) Modifier.clearSemantics() else Modifier
        Column(hush.width(wide.dp).graphicsLayer { val n = now(); val k = max(0.01f, n[2] / max(1f, n[3])); transformOrigin = TransformOrigin(0.5f, 0f); scaleX = k; scaleY = k; alpha = big(); translationX = (n[0] + n[2] / 2 - wide / 2).dp.toPx(); translationY = (if (plan.kind == FullKind.table) plan.stand(st.nameH.value).name else n[1] + n[2]).dp.toPx() }
            .onSizeChanged { s -> val h = s.height / d.density; if (st.nameH.targetValue != h) scope.launch { if (measured[0]) st.nameH.animateTo(h, tween(250, easing = EaseOut)) else { measured[0] = true; st.nameH.snapTo(h) } } }.then(if (showLyrics) Modifier else name)) {
            MixNames(largeName) { s, name, part ->
                if (name) Title(s.title, q(26, ink, shadow = shadow), part.padding(top = 24.dp), center = true, bold = 1f, hidden = showLyrics)
                else Title(s.artistLine, q(17, ink, shadow = shadow), part.padding(top = 6.dp), center = true, hidden = showLyrics)
            }
            // (a list opens at the left end of what it hangs on: this is as wide as the list, in the middle)
            if (!showLyrics) Box(Modifier.align(Alignment.CenterHorizontally).width(200.dp)) { SongPlaces(song, places, Modifier.width(200.dp)) { places = false } }
            if (st.loading && !pinned) Box(Modifier.fillMaxWidth(), Alignment.Center) { LateSpinner() }
        }
        Column((if (showLyrics) Modifier else Modifier.clearSemantics()).width(narrow.dp).heightIn(min = 44.dp).graphicsLayer { val n = now(); alpha = 1 - big(); translationX = (n[0] + n[2] + 14).dp.toPx(); translationY = n[1].dp.toPx() }.then(if (showLyrics) name else Modifier), Arrangement.Center) {
            if (showLyrics) SongPlaces(song, places) { places = false }
            MixNames(smallName) { s, name, part ->
                if (name) Title(s.title, q(15, ink), part, bold = 0.7f, hidden = !showLyrics)
                else Title(s.artistLine, q(12, ink), part, hidden = !showLyrics)
            }
        }
        // always the same view, so turning the lyrics off never waits for a picture. Until the large picture is in, it shows the
        // small one. Two covers while a skip changes the layout: the new song's comes in over the old one's on the way
        Box(Modifier.size(side.dp).graphicsLayer {
            val n = now(); val k = max(0.01f, n[2] / side)
            transformOrigin = TransformOrigin(0f, 0f); scaleX = k; scaleY = k; translationX = n[0].dp.toPx(); translationY = n[1].dp.toPx()
            shape = RoundedCornerShape(CornerSizePx((8 + 4 * st.cover.coerceIn(0f, 1f)).dp.toPx() / k)); clip = true
            // over a fold the lyrics or the queue take the cover's place
            if (plan.kind == FullKind.table) alpha = (1 - 1.5f * st.pane.value).coerceIn(0f, 1f)
        }) {
            if (old != null) Pic_(Pic.square(old, 700), Modifier.fillMaxSize(), 0.dp, low = Pic.square(old, 160))
            Pic_(Pic.square(song, 700), Modifier.fillMaxSize().graphicsLayer { alpha = if (st.old == null) 1f else st.turn.value.coerceIn(0f, 1f) }, 0.dp, low = Pic.square(song, 160))
            // in a join: the second song's comes up over the first's, by how much of it is heard
            PlayerModel.blend?.takeIf { it.a.id != it.b.id }?.let { b ->
                Pic_(Pic.square(b.a, 700), Modifier.fillMaxSize(), 0.dp, low = Pic.square(b.a, 160), bare = true)
                Pic_(Pic.square(b.b, 700), Modifier.fillMaxSize().graphicsLayer { alpha = MixSweep.turn }, 0.dp, low = Pic.square(b.b, 160), bare = true)
            }
        }
    }
}
/** A song's name and artist; in a join both songs', fading over the same time as the cover. What both songs share
 *  stays as it is. `line` draws one of the two: the name (true) or the artist. */
@Composable
private fun MixNames(song: Item, line: @Composable (Item, Boolean, Modifier) -> Unit) {
    val b = PlayerModel.blend?.takeIf { it.a.id != it.b.id && (song.id == it.a.id || song.id == it.b.id) }
    val second = song.id == b?.b?.id; val other = b?.let { if (second) it.a else it.b }
    val sameName = other?.title == song.title; val sameArtist = other?.artistLine == song.artistLine
    fun Modifier.part(new: Boolean) = graphicsLayer { alpha = MixSweep.text(new) }
    Box {
        Column(Modifier.fillMaxWidth()) {
            line(song, true, if (b == null || sameName) Modifier else Modifier.part(second)); line(song, false, if (b == null || sameArtist) Modifier else Modifier.part(second))
        }
        if (other != null) Column(Modifier.fillMaxWidth().clearSemantics()) {
            line(other, true, if (sameName) Modifier.graphicsLayer { alpha = 0f } else Modifier.part(!second)); line(other, false, if (sameArtist) Modifier.graphicsLayer { alpha = 0f } else Modifier.part(!second))
        }
    }
}
private fun CornerSizePx(px: Float) = androidx.compose.foundation.shape.CornerSize(px)
private fun Modifier.clearSemantics() = clearAndSetSemantics { }

/** One line that slides when it doesn't fit, as MarqueeText, with room above and below it for its shadow. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Title(text: String, style: TextStyle, modifier: Modifier = Modifier, center: Boolean = false, bold: Float = 0f, hidden: Boolean = false) {
    val still = LocalStill.current || hidden
    val room = 7.dp
    // held 3 s, then one slide of its own length at 38 dp a second
    Box(modifier.fillMaxWidth().layout { m, c -> val r = room.roundToPx(); val p = m.measure(c); layout(p.width, max(0, p.height - 2 * r)) { p.place(0, -r) } }, if (center) Alignment.Center else Alignment.CenterStart) {
        BasicText(text, (if (still) Modifier else Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 3000, repeatDelayMillis = 3000, velocity = 38.dp, spacing = MarqueeSpacing(36.dp)))
            .padding(vertical = room).then(if (bold > 0) Modifier.heavy(bold) else Modifier), style, maxLines = 1, softWrap = false)
    }
}

/** The fades over the top and the bottom of the screen: the cover's own edge colours, strong at the edge, clear toward the middle. */
@Composable
private fun EdgeFades(st: FullState) {
    val a = animateFloatAsState(if (PlayerModel.lit) 1f else 0.4f, tween(700, easing = EaseInOut), label = "edges")
    // (they change as the backdrop does, with the song and in a join: the backdrop says to what)
    val tint = st.tint
    LaunchedEffect(tint.from) { while (tint.from != null) androidx.compose.runtime.withFrameNanos { tint.tick.intValue++ } }
    Box(Modifier.fillMaxSize().drawBehind {
        val l = tint.now; val k = a.value
        fun stops(c: Rgb, up: Boolean) = Array(9) { n -> val i = if (up) 8 - n else n; (if (up) 1 - CoverInk.fadeAt[i] else CoverInk.fadeAt[i]) to c.color(alpha = CoverInk.fadeAlpha[i] * k) }
        drawRect(Brush.verticalGradient(*stops(l.top, false), startY = 0f, endY = size.height * 0.22f), size = Size(size.width, size.height * 0.22f))
        drawRect(Brush.verticalGradient(*stops(l.bottom, true), startY = size.height * 0.62f, endY = size.height), Offset(0f, size.height * 0.62f), Size(size.width, size.height * 0.38f))
    })
}

// MARK: - Controls

@Composable
private fun Controls(st: FullState, it: Item?, noLyrics: Boolean, full: Boolean, showLyrics: Boolean, queued: Boolean) {
    val g = st.geo; val plan = st.plan; val phone = plan.phone
    val ink = { st.look.ink.color() }
    val foot = if (phone) g.bottom else 0f
    // (beside the lyrics or the queue they stand where the plan has them: 18 is their own room at the bottom)
    Box(Modifier.fillMaxSize().graphicsLayer { if (phone) translationY = -g.lifted(st.qp).dp.toPx() else { translationY = (plan.stand(st.nameH.value).keys - (plan.h - 18)).dp.toPx(); translationX = st.moved().dp.toPx() } }) {
        val play = @Composable { size: Dp ->
            val on = PlayerModel.showsPause
            Box(Modifier.tap(!full, label = if (on) "Pause" else "Play") { PlayerModel.toggle() }.size(size).drawBehind { drawCircle(ink()) }, Alignment.Center) { Glyph(24.dp, remember(on) { roundIcon(if (on) "pause" else "play") }) { st.look.bottom.color() } }
        }
        val shuffle = @Composable { ModeButton(SHUFFLE_ROUND_D, PlayerModel.shuffleOn, "Shuffle", st, !full) { PlayerModel.toggleShuffle() } }
        val repeat = @Composable {
            val r = PlayerModel.repeatMode
            ModeButton(if (r == "one") LOOP_ONE_D else LOOP_D, r != "off", when (r) { "off" -> "Repeat off"; "all" -> "Repeat all"; else -> "Repeat one" }, st, !full) { PlayerModel.cycleRepeat() }
        }
        // shows or hides the lyrics (with the queue in their place: puts them back there)
        val lyrics = @Composable { Box(Modifier.graphicsLayer { alpha = if (noLyrics) 0.3f else 1f }.tap(!noLyrics && !full, label = "Lyrics") { if (queued) { st.setQueue(0f, false); if (!showLyrics) st.toggleLyrics() } else st.toggleLyrics() }.size(46.dp), Alignment.Center) { Glyph(24.dp, if (showLyrics && !noLyrics && !queued) bubbleOn else bubble, color = ink) } }
        // songs mixed into one another, or not (the Crossfade setting): filled while they are
        val dj = @Composable {
            val along = Together.on && !Together.mayMix; val on = if (Together.on) Together.mixing else Settings.crossfade // (listening together: the host's button counts)
            Box(Modifier.graphicsLayer { alpha = if (along) 0.3f else 1f }.tap(!full && !along, label = if (on) "Mixing on" else "Mixing off") { if (!PlayerModel.inMix) { if (Together.on) Together.switchMixing() else { Settings.crossfade = !Settings.crossfade; PlayerModel.needPrep() } } }.size(46.dp), Alignment.Center) {
                if (on) DeckOn { st.look.ink.color() } else Glyph(24.dp, record) { st.look.ink.color() }
            }
        }
        // opens the small queue (a swipe up from there opens the full one); closes the queue when it is open
        val queue = @Composable {
            val open by remember { derivedStateOf { st.qp > 0.5f } }
            Fs("queueAdd", if (open) "Close queue" else "Open queue", ink, !full) { if (st.qp > 0.5f) st.setQueue(0f, false) else st.openQueue() }
        }
        val dim = Modifier.graphicsLayer { alpha = if (Together.locked) 0.35f else 1f }
        val prev = @Composable { Fs("skipPrev", "Previous", ink, !full) { PlayerModel.previous() } }
        val next = @Composable { Fs("skipNext", "Next", ink, !full) { PlayerModel.nextSong() } }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = (18 + foot).dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
            // a window with little height: all of them in one row
            if (plan.row) Row(Modifier.widthIn(max = 520.dp).fillMaxWidth().height(54.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                for (b in listOfNotNull(shuffle, prev, { play(44.dp) }, next, repeat, dj.takeIf { Mixes.supported }, lyrics, queue, { ShareButton(ink, !full) })) Box(Modifier.weight(1f), Alignment.Center) { b() }
            } else {
                Box(Modifier.fillMaxWidth(), Alignment.Center) {
                    // the three below stand a little further apart
                    Row(dim.width(228.dp)) { Cell { prev() }; Cell { play(54.dp) }; Cell { next() } }
                    // shuffle at the screen's left edge, repeat (off / all / one) at its right
                    Row(dim.fillMaxWidth().padding(horizontal = 14.dp)) { shuffle(); Spacer(Modifier.weight(1f)); repeat() }
                }
                // (the first not on a server that doesn't mix)
                Row(horizontalArrangement = Arrangement.spacedBy(if (Mixes.supported) 6.dp else 20.dp)) { if (Mixes.supported) Cell { dj() }; Cell { lyrics() }; Cell { queue() }; Cell { ShareButton(ink, !full) } }
            }
        }
        if (!PlayerModel.awaiting) PlayBar(PlayerModel.duration, { st.look.ink }, Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp).padding(bottom = ((if (plan.row) 75 else 131) + foot).dp), lyrics = st.canLyrics)
    }
}
/** a turntable (its deck, a record and the arm), as lines and filled; and an arrow up out of a box. (What is left out of a filled one is
 *  drawn the other way round) */
private const val DECK_D = "M6 3.5h12a3 3 0 0 1 3 3v11a3 3 0 0 1-3 3H6a3 3 0 0 1-3-3v-11a3 3 0 0 1 3-3z"
private val record = listOf(Bit(DECK_D, 2f), Bit("M6.4 12a3.6 3.6 0 1 0 7.2 0a3.6 3.6 0 1 0 -7.2 0zM17.3 7.2v5.6l-1 2.6", 2f))
private const val ARM_D = "M17.3 7.2v5.6l-1 2.6"
/** The turntable, filled. While two songs are being mixed its needle goes down on the record, and the record turns. */
@Composable
private fun DeckOn(ink: () -> Color) {
    val mixing = PlayerModel.mixing; val spins = mixing && PlayerModel.isPlaying
    val down = animateFloatAsState(if (mixing) 1f else 0f, springy(0.5f, 0.8f, FINE), label = "needle")
    val turn = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    LaunchedEffect(spins) { if (spins) while (true) androidx.compose.runtime.withFrameNanos { turn.floatValue = (it % 1_800_000_000L) / 1.8e9f * 360 } }
    Canvas(Modifier.size(24.dp).graphicsLayer { alpha = ink().alpha; compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }) {
        val c = ink().copy(alpha = 1f); val mid = Offset(10f, 12f); val pivot = Offset(17.3f, 7.2f); val arm = 25 * down.value; val k = down.value.coerceIn(0f, 1f)
        fun line(w: Float) = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round)
        scale(size.minDimension / 24f, Offset.Zero) {
            drawPath(svg(DECK_D), c); drawPath(svg(DECK_D), c, style = line(2f))
            drawCircle(Color.Black, 4.6f, mid, blendMode = BlendMode.DstOut)
            rotate(arm, pivot) { drawPath(svg(ARM_D), Color.Black, style = line(2f), blendMode = BlendMode.DstOut) }
            drawCircle(c, 1.7f, mid)
            // the light on its grooves: what shows that it turns
            if (k > 0) rotate(turn.floatValue, mid) { for (a in listOf(0f, 180f)) drawArc(c, a, 72f, false, Offset(mid.x - 3.15f, mid.y - 3.15f), Size(6.3f, 6.3f), k, line(1.1f)) }
            // where the needle lies over the record it is drawn, not left out
            clipPath(Path().apply { addOval(androidx.compose.ui.geometry.Rect(mid, 4.6f)) }) { rotate(arm, pivot) { drawPath(svg(ARM_D), c, style = line(1.8f)) } }
        }
    }
}
private val shareBox = listOf(Bit("M12 14.6V3.4M8.2 7l3.8-3.8L15.8 7M8 10.4H6.8a2 2 0 0 0-2 2v6.2a2 2 0 0 0 2 2h10.4a2 2 0 0 0 2-2v-6.2a2 2 0 0 0-2-2H16", 2f))
private val bubble = listOf(Bit(BUBBLE_D, 2f), Bit(WORDS_D, 2f))
private val bubbleOn = listOf(Bit(BUBBLE_D + "M7.4 7.7a1.1 1.1 0 0 0 0 2.2h9.2a1.1 1.1 0 0 0 0-2.2zM7.4 11.2a1.1 1.1 0 0 0 0 2.2h5a1.1 1.1 0 0 0 0-2.2z"), Bit(BUBBLE_D, 2f))

@Composable private fun Cell(c: @Composable () -> Unit) = Box(Modifier.width(76.dp).heightIn(min = 46.dp), Alignment.Center) { c() }
@Composable
private fun Fs(name: String, label: String, ink: () -> Color, on: Boolean, action: () -> Unit) =
    Box(Modifier.tap(on, label = label, action = action).size(46.dp), Alignment.Center) { Glyph(22.dp, remember(name) { roundIcon(name) }, color = ink) }

/** shuffle / repeat: full colour with a dot under it when on, faint when off */
@Composable
private fun ModeButton(d: String, on: Boolean, label: String, st: FullState, enabled: Boolean, action: () -> Unit) {
    // shuffle doesn't stay on: it pulses, a little bigger for a moment then back
    val big by animateFloatAsState(if (on && label == "Shuffle") 1.18f else 1f, springy(0.3f, 0.7f, FINE), label = "pulse")
    Column(Modifier.tap(enabled, label = label, action = action).size(46.dp), Arrangement.spacedBy(3.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Glyph(22.dp, remember(d) { listOf(Bit(d, 2f)) }, Modifier.graphicsLayer { scaleX = big; scaleY = big }) { st.look.ink.color(if (on) 1.0 else 0.45) }
        Box(Modifier.size(4.dp).drawBehind { if (on) drawCircle(st.look.ink.color()) })
    }
}

/** Where the song can be sent: the Chromecasts found (looked for while this is on screen), and Android's own list of speakers and
 *  headphones. Pink while it plays on a television. */
@Composable
private fun ShareButton(ink: () -> Color, on: Boolean) {
    LookForTelevisions()
    var open by remember { mutableStateOf(false) }
    val view = LocalView.current; val away = Television.name != null
    Box {
        Box(Modifier.tap(on, label = "Share") { open = true }.size(46.dp), Alignment.Center) { Glyph(24.dp, shareBox) { if (away) Pink else ink() }
            if (Invite.waiting > 0) Box(Modifier.align(Alignment.TopEnd).offset((-8).dp, 10.dp).size(9.dp).background(Pink, CircleShape)) } // somebody waits for an answer
        Menu(open, { open = false }) {
            if (Television.near) for (l in tvLines()) MenuItem(l.label, if (l.phone) Ic.phone else Ic.tv, l.on) { open = false; l.press() }
            else MenuItem("Looking for Chromecast…", Ic.tv, enabled = false) {}
            MenuItem("Speakers and headphones", Ic.speakers) { open = false; runCatching { SystemOutputSwitcherDialogController.showDialog(view.context) } }
            val n = Invite.waiting
            if (Together.on) MenuItem(if (Together.guest) "Leave ${Together.room?.name ?: "Invitation"}" else if (Together.leads) "Stop Listening Together" else "Leave Invitation", Ic.signOut) { open = false; Together.leave() }
            else if (!Invite.hosting && !away) MenuItem("Join Invitation", Ic.people) { open = false; Together.open = true }
            // (made on another of the person's devices: that one shows its code)
            if (Invite.can && !Together.guest && (Invite.live == null || Invite.hosting)) MenuItem(if (Invite.live == null) "Create Invitation" else if (n == 0) "Invitation" else "Invitation ($n waiting)", Ic.people) { open = false; Invite.show() }
        }
    }
}

/** The song's menu, with where the sound goes. */
@Composable
private fun PlayerMenu(it: Item, ink: () -> Color, on: Boolean) {
    var open by remember { mutableStateOf(false) }
    val view = LocalView.current
    Box {
        Box(Modifier.tap(on, label = "More") { open = true }.size(46.dp), Alignment.Center) { Glyph(22.dp, remember { roundIcon("moreV") }, color = ink) }
        Menu(open, { open = false }) {
            SongMenuItems(it, { open = false }, player = true) {
                // Android's own list of speakers, headphones and televisions
                MenuItem("Play on another device", Ic.speakers) { open = false; runCatching { SystemOutputSwitcherDialogController.showDialog(view.context) } }
            }
        }
    }
}

// MARK: - The progress bar

fun timeText(s: Double): String = if (!s.isFinite() || s < 0) "0:00" else clock(s)

/** A light that runs from left to right through what is drawn, which is dimmed meanwhile. `on`: 0 to 1; `at`: where it is, in widths. */
private fun Modifier.shimmer(on: () -> Float, at: () -> Float): Modifier =
    graphicsLayer { compositingStrategy = if (on() > 0) androidx.compose.ui.graphics.CompositingStrategy.Offscreen else androidx.compose.ui.graphics.CompositingStrategy.Auto }.drawWithContent {
        drawContent()
        val o = on()
        if (o > 0) {
            val dim = Color.White.copy(alpha = 1 - 0.6f * o)
            drawRect(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(dim, Color.White, dim), (at() - 0.28f) * size.width, (at() + 0.28f) * size.width), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
        }
    }

/** The bar across the whole width, the time so far and the length of the song under its two ends. Dragging scrubs and the song seeks
 *  on release. */
@Composable
fun PlayBar(duration: Double, ink: () -> Ink, modifier: Modifier = Modifier, /** they are on the screen: who they came from is said too */ lyrics: Boolean = false) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val now = remember { mutableDoubleStateOf(PlayerModel.now) }
    val playing = PlayerModel.isPlaying
    // ten times a second: on a three-minute song the bar moves two points a second, so a step is a fifth of a point
    LaunchedEffect(playing) { while (playing) { androidx.compose.runtime.withFrameNanos { }; now.doubleValue = PlayerModel.now; delay(90) } }
    // a seek while paused moves it too, and a new song
    LaunchedEffect(Unit) { snapshotFlow { listOf(PlayerModel.position, PlayerModel.seeks, PlayerModel.current?.id) }.collect { now.doubleValue = PlayerModel.now } }
    val len = androidx.compose.runtime.rememberUpdatedState(duration)
    fun f(): Float = drag ?: if (len.value > 0) (now.doubleValue / len.value).coerceIn(0.0, 1.0).toFloat() else 0f
    val soFar by remember { derivedStateOf { timeText(drag?.let { it * len.value } ?: if (len.value > 0) min(now.doubleValue, len.value) else now.doubleValue) } }
    val thumb = animateFloatAsState(if (drag != null) 1.25f else 1f, tween(120), label = "thumb")
    val digits = TextStyle(color = ink().color(), fontSize = 11.sp, fontFeatureSettings = "tnum")
    // the part of the bar where the songs run into one another is a little brighter, with a soft light running through it
    fun marks() = listOfNotNull(PlayerModel.mixTail, PlayerModel.mixMark).filter { it.id == PlayerModel.current?.id }
    val glow = animateFloatAsState(if (marks().isEmpty()) 0f else 1f, tween(600), label = "glow")
    // (called off, by the DJ button or a changed queue: the light fades out where it was)
    val last = remember { arrayOf(emptyList<MixMark>()) }
    fun lit() = marks().also { if (it.isNotEmpty()) last[0] = it }.ifEmpty { if (glow.value > 0) last[0].filter { it.id == PlayerModel.current?.id } else emptyList() }
    val beam = remember { mutableStateOf(-1f) }
    val marked by remember { derivedStateOf { lit().isNotEmpty() } }
    LaunchedEffect(marked, playing) { // (twenty steps a second are plenty for so small a light, which is there for most of a song)
        if (playing && marked) while (true) { beam.value = (android.os.SystemClock.uptimeMillis() % 2200) / 2200f; delay(50) } else beam.value = -1f
    }
    // while two songs run into one another: its name over the bar
    val mix = animateFloatAsState(if (PlayerModel.mixing) 1f else 0f, tween(400), label = "mix")
    val share = animateFloatAsState(if (Together.sharing) 1f else 0f, tween(400), label = "share")
    val id = PlayerModel.current?.id
    LaunchedEffect(id) { if (id != null) LyricCredit.load(id) }
    val toneNow = PlayerModel.tones[id]; val byNow = if (lyrics) LyricCredit.by[id].orEmpty() else ""
    val taking = id != null && PlayerModel.taking == id
    val take = animateFloatAsState(if (taking) 1f else 0f, tween(400), label = "take")
    val more = (if (PlayerModel.mixing) 1 else 0) + (if (Together.sharing) 1 else 0) + (if (taking) 1 else 0)
    // (while it is heard, "Mixing" says so)
    val ready = id != null && PlayerModel.mixMark?.id == id && !PlayerModel.mixing
    // what the sound is, whose lyrics these are and that the next mix is ready: in words as the song starts, then they collapse into an
    // information sign. A tap parts them again for a moment (the others make room)
    var told by remember(id) { mutableStateOf(true) }; var taps by remember(id) { mutableIntStateOf(0) }
    val asked = told && taps > 0
    LaunchedEffect(byNow) { if (byNow.isNotEmpty()) told = true } // (found while the song plays)
    LaunchedEffect(ready) { if (ready) told = true }
    val barWide = remember { mutableFloatStateOf(360f) }; val dense = LocalDensity.current.density
    // (five seconds of it playing, not of waiting for it)
    LaunchedEffect(id, byNow, ready, taps, playing) { if (playing || taps > 0) { delay(5000); told = false; taps = 0 } }
    val takeWords = animateFloatAsState(if (asked || more > 1) 0f else 1f, tween(400), label = "takeWords")
    val restWords = animateFloatAsState(if (asked) 0f else 1f, tween(400), label = "restWords")
    val light = remember { mutableStateOf(0f) }
    LaunchedEffect(PlayerModel.mixing, PlayerModel.taking) { while (PlayerModel.mixing || PlayerModel.taking != null) androidx.compose.runtime.withFrameNanos { light.value = (it % 1_900_000_000L) / 1.9e9f * 1.8f - 0.4f } }
    // and the dot flashes softly: a little fainter and a little larger, and back
    val flash = remember { mutableStateOf(0f) }
    LaunchedEffect(PlayerModel.mixing, playing) {
        flash.value = 0f
        if (PlayerModel.mixing && playing) { val t0 = androidx.compose.runtime.withFrameNanos { it }; while (true) androidx.compose.runtime.withFrameNanos { flash.value = 0.5f * (1 - kotlin.math.cos((it - t0) / 1e9 * 2 * Math.PI).toFloat()) } }
    }
    Column(modifier.fillMaxWidth().onSizeChanged { barWide.floatValue = it.width / dense }) {
        // (together they are in the middle; one more fades in as the others move aside for it)
        Box(Modifier.fillMaxWidth().height(0.dp).wrapContentHeight(Alignment.Top, unbounded = true), Alignment.TopCenter) {
            Row(Modifier.offset(y = (-25).dp)) {
                InfoTags(ink, toneNow, byNow, ready, told && (more == 0 || asked), { barWide.floatValue - 44 * ((if (PlayerModel.mixing) 1 else 0) + (if (Together.sharing) 1 else 0) + (if (PlayerModel.taking != null) 1 else 0)) }) { told = true; taps++; DebugLog.log("tags", "tapped") }
                BarLabel(Ic.download, "Downloading", ink, { take.value }, { take.value }, { light.value }, { takeWords.value })
                BarLabel(Ic.people, "Sharing", ink, { share.value }, words = { restWords.value })
                BarLabel(Ic.mix, "Mixing", ink, { mix.value }, { mix.value }, { light.value }, { restWords.value })
            }
        }
        Box(Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 6.dp)
            .semantics { contentDescription = "Song position"; progressBarRangeInfo = ProgressBarRangeInfo(f(), 0f..1f); setProgress { v -> if (len.value > 0) { PlayerModel.seek(v.coerceIn(0f, 1f) * len.value); true } else false } }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val d = awaitFirstDown()
                    fun at(x: Float) = (x / max(1, size.width)).coerceIn(0f, 1f)
                    var x = at(d.position.x); drag = x
                    d.consume()
                    try {
                        while (true) {
                            // (a drag the system cuts short leaves the song where it was)
                            val c = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break
                            x = at(c.position.x)
                            // no length yet: a seek would restart the song
                            if (!c.pressed) { if (len.value > 0) PlayerModel.seek(x.toDouble() * len.value); now.doubleValue = PlayerModel.now; break }
                            drag = x; c.consume()
                        }
                    } finally { drag = null }
                }
            }.drawBehind {
                val h = 6.dp.toPx(); val y = (size.height - h) / 2; val r = CornerRadius(h / 2); val x = size.width * f(); val i = ink()
                drawRoundRect(i.color(0.3), Offset(0f, y), Size(size.width, h), r)
                fun fill(a: Float, from: Float, to: Float) { if (x > 0 && to > from) clipRect(from, 0f, to, size.height) { drawRoundRect(i.color(a.toDouble()), Offset(0f, y), Size(x, h), CornerRadius(min(h, x) / 2, h / 2)) } }
                // (at least wide enough to be seen, and a mix that is ending ends where it does)
                val g = glow.value; var done = 0f
                for (m in if (len.value > 0) lit() else emptyList()) {
                    val a = size.width * (m.from / len.value).coerceIn(0.0, 1.0).toFloat(); val b = size.width * (m.to / len.value).coerceIn(0.0, 1.0).toFloat()
                    val l = min(size.width, max(12.dp.toPx(), b - a)); val s = (if (m.tail) b - l else (a + b - l) / 2).coerceIn(0f, size.width - l)
                    // (what has been played is lighter there, so the light shows on it too)
                    // (it fades in and out along the bar instead of beginning with an edge, except at the bar's own ends)
                    val e = min(16.dp.toPx(), l * 0.4f)
                    val open0 = s > 1; val open1 = s + l < size.width - 1
                    fun soft(p: Float) = min(if (open0) (p - s) / e else 1f, if (open1) (s + l - p) / e else 1f).coerceIn(0f, 1f)
                    // (few steps: a gradient of many made a program so big that some graphics drivers, the emulator's too, died of it)
                    fun along(edge: Float, middle: Float): androidx.compose.ui.graphics.Brush {
                        val m = i.color(middle.toDouble()); val n = i.color(edge.toDouble())
                        return androidx.compose.ui.graphics.Brush.horizontalGradient(0f to if (open0) n else m, e / l to m, 1 - e / l to m, 1f to if (open1) n else m, startX = s, endX = s + l)
                    }
                    fill(1f, done, s)
                    if (x > max(s, done)) clipRect(max(s, done), 0f, s + l, size.height) { drawRoundRect(along(1f, 1 - 0.45f * g), Offset(0f, y), Size(x, h), CornerRadius(min(h, x) / 2, h / 2)) }
                    done = max(done, s + l)
                    clipRect(s, 0f, s + l, size.height) {
                        drawRoundRect(along(0f, 0.22f * g), Offset(0f, y), Size(size.width, h), r)
                        val w = max(14.dp.toPx(), l * 0.6f); val at = s - w + (l + 1.8f * w) * beam.value + w / 2
                        val bright = 0.8f * g * soft(at)
                        if (beam.value >= 0 && bright > 0) drawRoundRect(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(i.color(0.0), i.color(bright.toDouble()), i.color(0.0)), at - w / 2, at + w / 2), Offset(0f, y), Size(size.width, h), r)
                    }
                }
                fill(1f, done, size.width)
                drawCircle(i.solid, kotlin.math.round(7.dp.toPx()) * thumb.value * (if (drag != null) 1f else 1f + 0.1f * flash.value * mix.value), Offset(kotlin.math.round(x), size.height / 2), alpha = if (drag != null) 1f else 1f - 0.25f * flash.value * mix.value) // (whole pixels, or its edges seem to pulse)
            })
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp).layout { m, c -> val p = m.measure(c); val up = 6.dp.roundToPx(); layout(p.width, p.height - up) { p.place(0, -up) } }) {
            BasicText(soFar, style = digits, maxLines = 1); Spacer(Modifier.weight(1f)); BasicText(timeText(duration), style = digits, maxLines = 1)
        }
    }
}

/** What goes on, over the bar: it takes room as it fades in, and gives it back as it fades out. */
@Composable
private fun InfoTags(ink: () -> Ink, tone: SoundTone?, by: String, ready: Boolean, open: Boolean, room: () -> Float, tap: () -> Unit) {
    // (the last words stay while their capsule goes)
    val sound = remember { mutableStateOf(tone) }; val who = remember { mutableStateOf(by) }
    androidx.compose.runtime.SideEffect { if (tone != null) sound.value = tone; if (by.isNotEmpty()) who.value = by }
    val wide = remember { androidx.compose.runtime.mutableStateListOf(0f, 0f, 0f) }
    // (slow and springy: they move like jelly. The iPhone's springs: 0.9 s with a bounce of 0.4, 0.8 s with one of 0.3)
    val p = animateFloatAsState(if (open) 1f else 0f, spring(0.6f, 48.7f, 0.001f), label = "open")
    // around the words: the sides, the icon and the gap after it
    val a = animateFloatAsState(if (tone != null && wide[0] > 0) wide[0] + 47.4f else 0f, spring(0.7f, 61.7f), label = "sound")
    val b = animateFloatAsState(if (by.isNotEmpty() && wide[1] > 0) wide[1] + 47.4f else 0f, spring(0.7f, 61.7f), label = "who")
    val c = animateFloatAsState(if (ready && wide[2] > 0) wide[2] + 47.4f else 0f, spring(0.7f, 61.7f), label = "ready")
    fun grown(n: Int) = (if (n == 0) a else if (n == 1) b else c).value / max(1f, wide[n] + 47.4f)
    val drops = remember { derivedStateOf { TagDrops(p.value, a.value, b.value, c.value, room(), (0..2).maxOf { n -> min(1f, max(0f, grown(n) * (wide[n] + 47.4f)) / TagDrops.H) * max(0f, 1 - grown(n)) }) } }
    val said = listOfNotNull(tone?.let { "Sound quality ${it.text}" }, by.ifEmpty { null }?.let { "Lyrics from $it" }, if (ready) "Mix Ready" else null).joinToString(", ")
    val press = androidx.compose.runtime.rememberUpdatedState(tap); val dense = LocalDensity.current.density
    Box(Modifier.clearAndSetSemantics { if (said.isNotEmpty()) contentDescription = said }
        .pointerInput(Unit) { detectTapGestures { press.value() } }
        .layout { m, _ ->
            val g = drops.value; val side = (3 * min(1f, g.drops.map { it.there }.sum())).dp.roundToPx()
            val w = g.width.dp.roundToPx(); val h = TagDrops.H.dp.roundToPx(); val inner = m.measure(androidx.compose.ui.unit.Constraints.fixed(w, h)); val fits = (w * g.fit).toInt()
            layout(fits + 2 * side, h) { inner.placeWithLayer(side + (fits - w) / 2, 0) { scaleX = g.fit; scaleY = g.fit } }
        }
        .drawBehind { val g = drops.value; if (g.width > 0) drawPath(g.path(size.width / 2, size.height / 2, density), ink().color(0.16)) }) {
        @Composable
        // (a capsule that is still growing, or is too small for its new words, shows them only once they fit: nothing is cut off at its end)
        fun tag(n: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
            // (only its part between `from` and `to` shows)
            Box(Modifier.offset { drops.value.let { androidx.compose.ui.unit.IntOffset((it.width / 2 + it.inside[n].from).dp.roundToPx(), 0) } }.clipToBounds()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
                    drawContent()
                    if (size.width > 0) drawRect(Brush.horizontalGradient(*drops.value.inside[n].mask.map { it.first to Color.Black.copy(alpha = it.second) }.toTypedArray()), blendMode = BlendMode.DstIn)
                }.layout { m, _ ->
                val c = drops.value.inside[n]; val t = m.measure(androidx.compose.ui.unit.Constraints())
                layout(max(0f, c.to - c.from).dp.roundToPx(), TagDrops.H.dp.roundToPx()) { t.place((c.start - c.from).dp.roundToPx(), (TagDrops.H.dp.roundToPx() - t.height) / 2) }
            }.graphicsLayer { alpha = drops.value.inside[n].seen }) {
                Sym(icon, 16, ink().color(), Modifier.align(Alignment.CenterStart).offset(x = 11.dp).graphicsLayer { alpha = TagDrops.ease(0.25f, 0.45f, grown(n)) })
                Txt(text, q(13, ink().color()).copy(letterSpacing = 1.6.sp), Modifier.align(Alignment.CenterStart).padding(start = 37.dp).onSizeChanged { wide[n] = it.width / dense }.graphicsLayer { alpha = TagDrops.ease(0.88f, 1f, grown(n)) }, 1)
            }
        }
        Box(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
            drawContent()
            if (size.width > 0) drawRect(Brush.horizontalGradient(*drops.value.mask.map { it.first to Color.Black.copy(alpha = it.second) }.toTypedArray()), blendMode = BlendMode.DstIn)
        }) {
            tag(0, if (sound.value?.lossless == true) Ic.wave else Ic.waveLow, sound.value?.text.orEmpty()); tag(1, Ic.lyrics, who.value); tag(2, Ic.mix, "Mix Ready")
        }
        Sym(Ic.info, 19, ink().color(), Modifier.align(Alignment.Center).wrapContentSize(unbounded = true).graphicsLayer { val o = drops.value.one; alpha = o; val k = 0.3f + 0.7f * o; scaleX = k * (1 + 0.6f * (drops.value.across - 1)); scaleY = k * (1 + 0.6f * (drops.value.high / TagDrops.H - 1)) })
    }
}

/** A name over the bar: its icon and a word, in a capsule. */
@Composable
private fun BarLabel(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, ink: () -> Ink, shown: () -> Float, lit: () -> Float = { 0f }, light: () -> Float = { 0f }, /** 0: only the icon */ words: () -> Float = { 1f }, says: String? = null) {
    if (shown() <= 0) return
    Box(Modifier.semantics(mergeDescendants = true) { if (says != null) contentDescription = "$says $text" }
        .layout { m, c -> val p = m.measure(c); val w = (p.width * shown()).toInt(); layout(w, p.height) { p.place((w - p.width) / 2, 0) } }.padding(horizontal = 3.dp).graphicsLayer { alpha = shown(); scaleX = 0.85f + 0.15f * shown(); scaleY = scaleX }) {
        Row(Modifier.height(TagDrops.H.dp).background(ink().color(0.16), CircleShape).padding(horizontal = 11.dp).shimmer(lit, light), verticalAlignment = Alignment.CenterVertically) {
            Sym(icon, 16, ink().color())
            if (words() > 0) Txt(text, q(13, ink().color()).copy(letterSpacing = 1.6.sp), Modifier.layout { m, c -> val p = m.measure(c); layout((p.width * words()).toInt(), p.height) { p.place(0, 0) } }.graphicsLayer { alpha = words() }.padding(start = 6.dp).heavy(0.9f))
        }
    }
}
