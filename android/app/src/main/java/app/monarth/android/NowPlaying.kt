package app.monarth.android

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
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SpeakerGroup
import androidx.compose.material.icons.rounded.WifiOff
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
private data class Shown(val song: String?, val lines: List<LyricLine>, val woke: Int)

/** Everything that moves on the full screen, in dp. Read while drawing, not while composing. */
@Stable
class FullState(private val scope: CoroutineScope, first: Item?) : FullStage {
    override var W by mutableFloatStateOf(0f)
    override var geo by mutableStateOf(QGeo(1f, 0f, 0f))
    fun fit(w: Float, h: Float, top: Float, bottom: Float) { if (W != w) W = w; if (geo.H != h || geo.top != top || geo.bottom != bottom) geo = QGeo(h, top, bottom) }

    /** how far down the sheet is: 1 off the screen, 0 up */
    val sheet = Animatable(1f)
    val level = Animatable(0f)
    override val qp: Float get() = level.value
    /** the cover's place, 0 small to 1 large: everything that rides or fades with it goes by this */
    val v = Animatable(0f)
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
    /** lyrics turned off with the lyrics button: remembered when the screen is closed and opened again, and from song to song */
    var coverOnly by mutableStateOf(Prefs.bool("player.coverOnly"))

    private val on: Boolean get() = !coverOnly && !Settings.lyricsHidden
    /** the lyrics can be shown for this song (there are some, or they are on their way) */
    override val canLyrics: Boolean get() = !Settings.lyricsHidden && (loading || lines.isNotEmpty())
    override val showsLyrics: Boolean get() = on && (loading || lines.isNotEmpty())
    override val atRest: Boolean get() = sheet.value == 0f && !leaving
    override fun places() = Places.of(W, geo, qp, nameH.value)

    private var lookFrom by mutableStateOf(CoverLook())
    private var lookTo by mutableStateOf(CoverLook())
    private val lookK = Animatable(1f)
    val look: CoverLook get() = lookFrom.to(lookTo, lookK.value.toDouble())
    suspend fun turnTo(l: CoverLook, ms: Int) { if (l == lookTo) return; lookFrom = look; lookTo = l; lookK.snapTo(0f); lookK.animateTo(1f, tween(ms, easing = EaseInOut)) }

    init {
        // lyrics (or the knowledge that there are none) loaded ahead are there from the first frame: no spinner swapped for the
        // cover after the opening (read from the phone's copy when not in memory yet: the first open after launch)
        if (first != null) (LyricsMemo[first.id] ?: LyricsStore.savedLines(first)?.also { LyricsMemo[first.id] = it })?.let { lines = it; loading = false; lyricsFor = first.id }
        // the cover's colours for the text and the edge fades, known already: the first frame has them
        first?.let { Pic.square(it, 160) }?.let(CoverInk::cached)?.let { lookFrom = it; lookTo = it }
        aim = if (showsLyrics) 0f else 1f
        scope.launch { v.snapTo(aim) }
    }

    // the sheet

    fun open() { scope.launch { sheet.animateTo(0f, tween(450, easing = CubicBezierEasing(0.22f, 0.61f, 0.36f, 1f))) } }
    fun close() {
        if (leaving) return
        leaving = true
        PlayerModel.covered = false
        // (outlives this screen: closing half way must not leave it marked open)
        App.main { withContext(scope.coroutineContext[androidx.compose.runtime.MonotonicFrameClock]!!) { sheet.animateTo(1f, tween(300, easing = CubicBezierEasing(0.4f, 0f, 0.6f, 1f))) }; PlayerModel.showFull = false }
    }
    override fun dragSheet(y: Float) { if (PlayerModel.covered) PlayerModel.covered = false; scope.launch { sheet.snapTo(y / geo.H) } }
    override fun endSheet(close: Boolean) { if (close) close() else scope.launch { sheet.animateTo(0f, SHEET) } }
    /** Android's back, as it is drawn in from the edge: the screen gives way a little, and goes when it is let go */
    suspend fun peek(p: Float) { PlayerModel.covered = false; sheet.snapTo(0.12f * p) }

    // the queue

    // on a tight spring, not set outright: a fast flick is over in three or four touches, and the queue jumped open in as many steps
    // with nothing left to glide. A slow drag still stays under the finger.
    override fun dragQueue(level: Float) { scope.launch { this@FullState.level.animateTo(level, springy(0.13f, 0.9f, FINE)) } }
    override fun returnQueue(level: Float) { scope.launch { this@FullState.level.animateTo(level, springy(0.3f, 0.92f, FINE)) } }
    /** a short spring: snappy, and it carries on smoothly from wherever the finger let go. A quick flick up into the small queue
     *  overshoots a little and springs back into place, and so does the small queue reached from above */
    override fun setQueue(level: Float, elastic: Boolean) {
        val spec: AnimationSpec<Float> = if (elastic || (level == 1f && qp > 1.03f)) springy(0.42f, 0.6f, FINE) else springy(0.3f, 0.92f, FINE)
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
        else { lines = emptyList(); loading = true; after = on }
        lyricsFor = c.id; offline = false
        // a cover held while its song ends is let go of
        if (carrying) { swipe?.songChanged(); glide(!after) }
        if (before != after && cur != null) { old = cur; turn.snapTo(0f); scope.launch { turn.animateTo(1f, springy(0.45f, 0.88f, FINE)); delay(250); old = null } }
        cur = c
    }

    suspend fun loadSong(it: Item?) {
        // lines loaded ahead (the next song's always are) go up at once; otherwise the last song's go and the new ones load
        // (a new song's remembered "none" isn't trusted: its lyrics may be on their way)
        if (it == null) { lines = emptyList(); loading = false; return }
        LyricsMemo[it.id]?.let { m -> if (m.isNotEmpty() || !PlayerModel.isNewToServer(it.id)) { lines = m; loading = false; lyricsFor = it.id; return } }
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
            while (r == null && System.currentTimeMillis() < until) {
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
        if (PlayerModel.current?.id != id || (r == null && loading)) return // still waiting for a new song's lyrics: the wait above goes on
        lines = r ?: emptyList(); loading = false; lyricsFor = id
    }
}

// MARK: - The swipes

/** Follows one finger at a time over the whole screen, from a place that doesn't move with it. A touch that turns into one of the
 *  screen's swipes is taken from whatever button or list is under it, so letting go never counts as a tap. */
private suspend fun PointerInputScope.swipes(st: FullState) = awaitEachGesture {
    val d = awaitFirstDown(false, PointerEventPass.Initial)
    val at = d.position / density
    val zone = zoneAt(at, st)
    if (zone == Zone.none) return@awaitEachGesture
    val sw = FullSwipe(st, at, zone)
    st.swipe = sw
    val vt = VelocityTracker().apply { addPosition(d.uptimeMillis, d.position) }
    var t = Offset.Zero; var done = false; var rested = false; var past = 0L
    try {
        while (true) {
            // held still for a moment on the large cover: it is picked up
            val e = if (!rested && !sw.taken) withTimeoutOrNull((180 - past).coerceAtLeast(1)) { awaitPointerEvent(PointerEventPass.Initial) } else awaitPointerEvent(PointerEventPass.Initial)
            if (e == null) { rested = true; if (t.getDistance() <= 8) sw.rests(); continue }
            val c = e.changes.firstOrNull { it.id == d.id } ?: break
            past = c.uptimeMillis - d.uptimeMillis
            if (!c.pressed) { val v = vt.calculateVelocity(); if (sw.taken) c.consume(); sw.end(t, Offset(v.x, v.y) / density); done = true; break }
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
    st.fit(maxWidth.value, maxHeight.value, Insets.top.value, Insets.bottom.value)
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
    LaunchedEffect(Unit) { LyricsChanged.flow.collect { id -> launch { st.renew(id) } } }
    // the lyrics on or off, by the button or because the next song has none: the cover glides between its places, the rest fades
    LaunchedEffect(showLyrics) { st.follow(showLyrics) }
    // they stay up a moment after they are turned off, to fade out (then they are taken down: nothing is drawn unseen)
    var lyricsUp by remember { mutableStateOf(showLyrics) }
    LaunchedEffect(showLyrics) { if (!showLyrics) delay(600); lyricsUp = showLyrics }
    // the colours of the cover for the text and the edges (no cover: Monarth's own dark red, as the backdrop behind them)
    val cover = it?.let { i -> Pic.square(i, 160) }
    LaunchedEffect(cover) { val l = cover?.let { u -> CoverInk.load(u) } ?: CoverLook.monarth; st.turnTo(l, if (PlayerModel.smoothChange) 500 else 300) }
    LaunchedEffect(PlayerModel.next?.id) { PlayerModel.next?.let { n -> Pic.square(n, 160) }?.let { u -> CoverInk.load(u); CoverColours.load(u) } }
    // nothing is drawn while the app is away, and lines that changed meanwhile would come back half way through their fades: the
    // lyrics are put up afresh, at their place
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        var away = false
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) away = true else if (e == Lifecycle.Event.ON_START && away) { away = false; woke++ } }
        owner.lifecycle.addObserver(o); onDispose { owner.lifecycle.removeObserver(o) }
    }
    // fully up and not being dragged: what is behind it stops moving (it carries on the moment the sheet moves)
    val rest by remember { derivedStateOf { st.atRest } }
    LaunchedEffect(rest) { if (rest) { delay(700); PlayerModel.covered = true } else PlayerModel.covered = false }
    DisposableEffect(Unit) { onDispose { PlayerModel.covered = false } }
    // the screen stays on only while lyrics are being sung along to (lines up, playing, not under the full queue); otherwise it
    // locks after the usual time
    val full by remember { derivedStateOf { st.qp > 1.5f } }
    val view = LocalView.current
    val awake = showLyrics && st.lines.isNotEmpty() && PlayerModel.isPlaying && !full
    DisposableEffect(awake) { view.keepScreenOn = awake; onDispose { view.keepScreenOn = false } }
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(st.held) { if (st.held) haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) }
    if (BuildConfig.DEBUG) LaunchedEffect(Unit) { while (true) { if (Tour.openQueue) { Tour.openQueue = false; st.setQueue(1f, false) }; delay(200) } }

    // back: the queue first, then the screen
    PredictiveBackHandler(!st.leaving) { p ->
        try {
            if (st.qp > 0.5f) { p.collect { }; st.setQueue(0f, false) } else { p.collect { b -> st.peek(b.progress) }; st.close() }
        } catch (e: CancellationException) { scope.launch { if (!st.leaving) st.endSheet(false) }; throw e }
    }

    // (the swipes are followed here, on what doesn't move; gone while it leaves, so what is under it can be touched already)
    Box(Modifier.fillMaxSize().then(if (st.leaving) Modifier else Modifier.pointerInput(st) { swipes(st) })) {
        // it slides, solid, and is never faded: see-through, the whole screen had to be drawn aside and blended for every frame
        Box(Modifier.fillMaxSize().graphicsLayer { translationY = st.sheet.value * size.height; clip = true }.background(hex(0x0A0A0C))) {
            val glass = rememberGlass()
            Box(Modifier.fillMaxSize().hazeSource(glass)) {
                BackdropView(cover, PlayerModel.isPlaying, Modifier.fillMaxSize(), smooth = PlayerModel.smoothChange)
                if (late) GrainView()
            }
            if (showLyrics || lyricsUp || (st.isCarried && st.canLyrics)) LyricsLayer(st, early, woke, showLyrics)
            EdgeFades(st)
            if (it != null && showLyrics) Box(Modifier.graphicsLayer { translationY = -max(0f, g.lifted(st.qp) - g.lift).dp.toPx() }.offset(16.dp, g.top.dp + 14.dp).tap(press = false, label = "Close the player") { st.close() }.size(44.dp))
            val named = if (st.cur == null || st.cur?.id == it?.id) it else st.cur
            if (named != null) ArtStage(st, named, showLyrics)
            // the fade under the risen controls (the cover's bottom colour), half strength. Always there, at nothing while the queue is
            // closed: put in only once the queue opened, it snapped into view
            val fade = g.lift + 294 + g.bottom
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(fade.dp).graphicsLayer { val q = min(1f, max(0f, st.qp)); alpha = 0.5f * q; translationY = (24 * (1 - q)).dp.toPx() }
                .drawBehind { val c = st.look.bottom.color(0.62); drawRect(Brush.verticalGradient(0f to c.copy(alpha = 0f), 150 / fade to c, 1f to c)) })
            // the queue: always as tall as the full queue, moved (never resized) with the finger
            if (late) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height((g.H - g.qtop).dp).hazeSource(glass)
                .graphicsLayer { val q = st.qp; alpha = (q * 5).coerceIn(0f, 1f); translationY = if (q < 0.01f) size.height * 2 else g.listY(q).dp.toPx() }) { QueuePanel(st, full) }
            UpArrow(st)
            CloseQueue(st, full, glass)
            // no fade on the way to the full queue: the controls slide up and are cut off at the status bar's edge
            Box(Modifier.fillMaxSize().padding(top = g.top.dp).clipToBounds()) { Controls(st, it, !st.loading && st.lines.isEmpty(), full) }
        }
    }
}

/** with no queue: an up arrow at the very bottom, under the controls, that opens the small queue */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.UpArrow(st: FullState) {
    val on by remember { derivedStateOf { st.qp < 0.3f } }
    Box(Modifier.align(Alignment.BottomCenter).padding(bottom = max(2f, st.geo.bottom - 21).dp).graphicsLayer { alpha = max(0f, 1 - max(0f, st.qp) * 3) }
        .tap(on, label = "Show the queue") { st.setQueue(1f, false) }.size(64.dp, 36.dp), Alignment.Center) { Sym(Icons.Rounded.KeyboardArrowUp, 26, st.look.ink.color(0.7)) }
}

/** the full queue's close button: on top of everything, sliding in from the right once the queue is full. It closes the queue
 *  altogether (not back to the small one). */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.CloseQueue(st: FullState, full: Boolean, glass: dev.chrisbanes.haze.HazeState) {
    val far = with(LocalDensity.current) { 140.dp.roundToPx() }
    AnimatedVisibility(full, Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = (12 + st.geo.bottom * 0.6f).dp),
        enter = slideInHorizontally(tween(300, easing = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f))) { far }, exit = slideOutHorizontally(tween(200, easing = EaseOut)) { far }) {
        CompositionLocalProvider(LocalGlass provides glass) {
            Box(Modifier.tap(label = "Close the queue") { st.setQueue(0f, false) }.size(52.dp).glass(RoundedCornerShape(26.dp)), Alignment.Center) { Sym(Icons.Rounded.Close, 26, hex(0xF2F2F2)) }
        }
    }
}

// MARK: - The lyrics' place

/** The lyrics column: 76 under the status bar, 222 above the bottom; and what stands there while they load, or can't. */
@Composable
private fun LyricsLayer(st: FullState, early: Boolean, woke: Int, showLyrics: Boolean) {
    val g = st.geo
    val risen by remember { derivedStateOf { st.qp > 0.5f } }
    val unseen by remember { derivedStateOf { st.qp > 1.98f || st.v.value > 0.98f } }
    val cut by remember { derivedStateOf { st.qp > 0.001f } }
    Box(Modifier.fillMaxSize().graphicsLayer {
        val q = st.qp
        translationY = -max(0f, g.lifted(q) - g.lift).dp.toPx()
        alpha = ((if (q > 1) 2 - q else 1f) * max(0f, 1 - 1.3f * max(0f, st.v.value))).coerceIn(0f, 1f)
        compositingStrategy = if (cut) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }.drawWithContent {
        drawContent()
        // the risen controls cover the column's lower part: the lines fade out above them
        if (cut) {
            val y2 = (g.H - 222 - g.bottom - min(g.lifted(st.qp), g.lift)).dp.toPx(); val y1 = y2 - (0.2f * g.lift * st.qp.coerceIn(0f, 1f)).dp.toPx()
            drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), y1, max(y1 + 1, y2)), blendMode = BlendMode.DstIn)
        }
    }) {
        val area = Modifier.fillMaxSize().padding(top = (g.top + 76).dp, bottom = (222 + g.bottom).dp, end = LYRIC_EDGE)
        CompositionLocalProvider(LocalInk provides st.look.ink) {
            // the last song's lines stay, still, and fade out as the new ones come up: taken away at once, the column was empty for
            // the moment the new one needed to find its place
            AnimatedContent(if (early && st.lines.isNotEmpty()) Shown(st.lyricsFor, st.lines, woke) else null, Modifier.fillMaxSize(), contentKey = { s -> s?.let { it.song to it.woke } }, label = "lyrics", transitionSpec = {
                val a = initialState; val b = targetState
                if (a != null && b != null && a.song == b.song) EnterTransition.None togetherWith ExitTransition.None
                else (if (PlayerModel.smoothChange) fadeIn(tween(220, easing = EaseIn)) else EnterTransition.None) togetherWith fadeOut(tween(220, easing = EaseOut)) using null
            }) { s ->
                if (s != null) LyricsView(s.lines, s.song, area, unseen = unseen, topInset = (-12).dp, bottomInset = (g.H * 0.4f).dp, anchor = if (risen) 0.25f else 0.4f)
                else Box(Modifier.fillMaxSize())
            }
        }
        // centred on the screen, not the column; and in what is still seen over the risen controls
        val middle = area.offset(23.dp).graphicsLayer { translationY = (-min(g.lifted(st.qp), g.lift) / 2).dp.toPx() }
        // (only if they take a moment: lyrics that are nearly there don't flash it first)
        AnimatedVisibility(st.loading && st.lines.isEmpty() && showLyrics, middle, enter = fadeIn(tween(200, 300, EaseIn)), exit = fadeOut(tween(150, easing = EaseOut))) {
            Box(Modifier.fillMaxSize(), Alignment.Center) { ShimmerText("Loading lyrics", lato(LYRIC_SIZE), st.look.ink.color()) }
        }
        if (st.offline && st.lines.isEmpty()) Column(middle, Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            val c = st.look.ink.color(0.55)
            Sym(Icons.Rounded.WifiOff, 28, c); Txt("Lyrics need a connection", lato(22, c))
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
    val W = st.W; val g = st.geo
    val old = st.old
    val smallName = if (showLyrics) song else old ?: song
    val largeName = if (showLyrics) old ?: song else song
    // laid out at its largest size and scaled down, never resized: under a finger, a new layout for every step dropped frames
    val side = remember(W, g) { Places.side(W, g.H - (g.top + 64) - (222 + g.bottom)) }
    /** left, top and side of the cover now, and its large place's side */
    fun now(): FloatArray {
        val p = st.places(); val v = st.v.value; val d = st.drift.value
        val s = (p.small.width + (p.large.width - p.small.width) * v) * (1 + 0.04f * st.lift.value)
        return floatArrayOf(p.small.center.x + (p.large.center.x - p.small.center.x) * v + d.x - s / 2, p.small.center.y + (p.large.center.y - p.small.center.y) * v + d.y - s / 2, s, p.large.width)
    }
    // one name hands over to the other around half way (never neither)
    fun big(): Float { val u = ((st.v.value - 0.3f) / 0.4f).coerceIn(0f, 1f); return u * u * (3 - 2 * u) }
    val d = LocalDensity.current
    val scope = rememberCoroutineScope()
    val measured = remember { booleanArrayOf(false) }
    Box(Modifier.fillMaxSize()) {
        val ink = st.look.ink.color()
        val shadow = with(d) { Shadow(Color.Black.copy(alpha = 0.75f), Offset(0f, 1.dp.toPx()), 4.dp.toPx()) }
        val hush = if (showLyrics) Modifier.clearSemantics() else Modifier
        Column(hush.width((W - 36).dp).graphicsLayer { val n = now(); val k = max(0.01f, n[2] / max(1f, n[3])); transformOrigin = TransformOrigin(0.5f, 0f); scaleX = k; scaleY = k; alpha = big(); translationX = (n[0] + n[2] / 2 - (W - 36) / 2).dp.toPx(); translationY = (n[1] + n[2]).dp.toPx() }
            .onSizeChanged { s -> val h = s.height / d.density; if (st.nameH.targetValue != h) scope.launch { if (measured[0]) st.nameH.animateTo(h, tween(250, easing = EaseOut)) else { measured[0] = true; st.nameH.snapTo(h) } } }) {
            Title(largeName.title, q(26, ink, shadow = shadow), Modifier.padding(top = 24.dp), center = true, bold = 1f, hidden = showLyrics)
            Title(largeName.artistLine, q(17, ink, shadow = shadow), Modifier.padding(top = 6.dp), center = true, hidden = showLyrics)
            if (st.loading) Box(Modifier.fillMaxWidth(), Alignment.Center) { LateSpinner() }
        }
        Column((if (showLyrics) Modifier else Modifier.clearSemantics()).width((W - 90).dp).heightIn(min = 44.dp).graphicsLayer { val n = now(); alpha = 1 - big(); translationX = (n[0] + n[2] + 14).dp.toPx(); translationY = n[1].dp.toPx() }, Arrangement.Center) {
            Title(smallName.title, q(15, ink), bold = 0.7f, hidden = !showLyrics)
            Title(smallName.artistLine, q(12, ink), hidden = !showLyrics)
        }
        // always the same view, so turning the lyrics off never waits for a picture. Until the large picture is in, it shows the
        // small one. Two covers while a skip changes the layout: the new song's comes in over the old one's on the way
        Box(Modifier.size(side.dp).graphicsLayer {
            val n = now(); val k = max(0.01f, n[2] / side)
            transformOrigin = TransformOrigin(0f, 0f); scaleX = k; scaleY = k; translationX = n[0].dp.toPx(); translationY = n[1].dp.toPx()
            shape = RoundedCornerShape(CornerSizePx((8 + 4 * st.v.value.coerceIn(0f, 1f)).dp.toPx() / k)); clip = true
        }) {
            if (old != null) Pic_(Pic.square(old, 700), Modifier.fillMaxSize(), 0.dp, low = Pic.square(old, 160))
            Pic_(Pic.square(song, 700), Modifier.fillMaxSize().graphicsLayer { alpha = if (st.old == null) 1f else st.turn.value.coerceIn(0f, 1f) }, 0.dp, low = Pic.square(song, 160))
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
    val a = animateFloatAsState(if (PlayerModel.isPlaying) 1f else 0.4f, tween(700, easing = EaseInOut), label = "edges")
    Box(Modifier.fillMaxSize().drawBehind {
        val l = st.look; val k = a.value
        fun stops(c: Rgb, up: Boolean) = Array(9) { n -> val i = if (up) 8 - n else n; (if (up) 1 - CoverInk.fadeAt[i] else CoverInk.fadeAt[i]) to c.color(alpha = CoverInk.fadeAlpha[i] * k) }
        drawRect(Brush.verticalGradient(*stops(l.top, false), startY = 0f, endY = size.height * 0.22f), size = Size(size.width, size.height * 0.22f))
        drawRect(Brush.verticalGradient(*stops(l.bottom, true), startY = size.height * 0.62f, endY = size.height), Offset(0f, size.height * 0.62f), Size(size.width, size.height * 0.38f))
    })
}

// MARK: - Controls

@Composable
private fun Controls(st: FullState, it: Item?, noLyrics: Boolean, full: Boolean) {
    val g = st.geo
    val ink = { st.look.ink.color() }
    Box(Modifier.fillMaxSize().graphicsLayer { translationY = -g.lifted(st.qp).dp.toPx() }) {
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = (18 + g.bottom).dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth(), Alignment.Center) {
                // the three sit centred over the four below
                Row(Modifier.width(228.dp)) {
                    val on = PlayerModel.isPlaying || PlayerModel.loading || PlayerModel.stalled
                    Cell { Fs("skipPrev", "Previous", ink, !full) { PlayerModel.previous() } }
                    Cell { Box(Modifier.tap(!full, label = if (on) "Pause" else "Play") { PlayerModel.toggle() }.size(54.dp).drawBehind { drawCircle(ink()) }, Alignment.Center) { Glyph(24.dp, remember(on) { roundIcon(if (on) "pause" else "play") }) { st.look.bottom.color() } } }
                    Cell { Fs("skipNext", "Next", ink, !full) { PlayerModel.nextSong() } }
                }
                // shuffle at the screen's left edge, repeat (off / all / one) at its right
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
                    ModeButton(SHUFFLE_ROUND_D, PlayerModel.shuffleOn, "Shuffle", st, !full) { PlayerModel.toggleShuffle() }
                    Spacer(Modifier.weight(1f))
                    val r = PlayerModel.repeatMode
                    ModeButton(if (r == "one") LOOP_ONE_D else LOOP_D, r != "off", when (r) { "off" -> "Repeat off"; "all" -> "Repeat all"; else -> "Repeat one" }, st, !full) { PlayerModel.cycleRepeat() }
                }
            }
            Row(Modifier.width(304.dp)) {
                // shows or hides the lyrics
                Cell { Box(Modifier.graphicsLayer { alpha = if (noLyrics) 0.3f else 1f }.tap(!noLyrics && !full, label = "Lyrics") { st.toggleLyrics() }.size(46.dp), Alignment.Center) { Glyph(24.dp, bubble, color = ink) } }
                // opens the small queue (a swipe up from there opens the full one); closes the queue when it is open
                val open by remember { derivedStateOf { st.qp > 0.5f } }
                Cell { Fs("queueAdd", if (open) "Close queue" else "Open queue", ink, !full) { st.setQueue(if (st.qp > 0.5f) 0f else 1f, false) } }
                val fav = it?.let { i -> Favs.isFav(i) } ?: false
                Cell { Box(Modifier.tap(!full, label = if (fav) "Remove from favourites" else "Add to favourites") { it?.let { i -> Favs.toggle(i) } }.size(46.dp), Alignment.Center) { Glyph(22.dp, if (fav) heartOn else heartOff, color = ink) } }
                if (it != null) Cell { PlayerMenu(it, ink, !full) }
            }
        }
        PlayBar(PlayerModel.duration, { st.look.ink }, Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp).padding(bottom = (131 + g.bottom).dp))
    }
}
private val bubble = listOf(Part(BUBBLE_D, 1.8f), Part(WORDS_D, 1.8f))
private val heartOff = listOf(Part(HEART_D, 2f))
private val heartOn = listOf(Part(HEART_D), Part(HEART_D, 2f))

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
        Glyph(22.dp, remember(d) { listOf(Part(d, 2f)) }, Modifier.graphicsLayer { scaleX = big; scaleY = big }) { st.look.ink.color(if (on) 1.0 else 0.45) }
        Box(Modifier.size(4.dp).drawBehind { if (on) drawCircle(st.look.ink.color()) })
    }
}

/** The song's menu, with what only the player has: shuffle, repeat, and where the sound goes. */
@Composable
private fun PlayerMenu(it: Item, ink: () -> Color, on: Boolean) {
    var open by remember { mutableStateOf(false) }
    val view = LocalView.current
    Box {
        Box(Modifier.tap(on, label = "More") { open = true }.size(46.dp), Alignment.Center) { Glyph(22.dp, remember { roundIcon("moreV") }, color = ink) }
        Menu(open, { open = false }) {
            SongEntries(it) { open = false }
            MenuItem("Shuffle", Icons.Rounded.Shuffle) { open = false; PlayerModel.toggleShuffle() }
            val r = PlayerModel.repeatMode
            MenuItem(if (r == "one") "Repeat: one song" else if (r == "all") "Repeat: all" else "Repeat: off", if (r == "one") Icons.Rounded.RepeatOne else Icons.Rounded.Repeat) { open = false; PlayerModel.cycleRepeat() }
            // Android's own list of speakers, headphones and televisions
            MenuItem("Play on another device", Icons.Rounded.SpeakerGroup) { open = false; runCatching { SystemOutputSwitcherDialogController.showDialog(view.context) } }
        }
    }
}

// MARK: - The progress bar

fun timeText(s: Double): String = if (!s.isFinite() || s < 0) "0:00" else clock(s)

/** The bar across the whole width, the time so far and the length of the song under its two ends. Dragging scrubs and the song seeks
 *  on release. */
@Composable
fun PlayBar(duration: Double, ink: () -> Ink, modifier: Modifier = Modifier) {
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
    Column(modifier.fillMaxWidth()) {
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
                if (x > 0) drawRoundRect(i.color(), Offset(0f, y), Size(x, h), CornerRadius(min(h, x) / 2, h / 2))
                drawCircle(i.solid, 7.2.dp.toPx() * thumb.value, Offset(x, size.height / 2))
            })
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp).layout { m, c -> val p = m.measure(c); val up = 6.dp.roundToPx(); layout(p.width, p.height - up) { p.place(0, -up) } }) {
            BasicText(soFar, style = digits, maxLines = 1); Spacer(Modifier.weight(1f)); BasicText(timeText(duration), style = digits, maxLines = 1)
        }
    }
}
