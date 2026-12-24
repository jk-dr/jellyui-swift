package app.monarth.android

import androidx.compose.ui.platform.LocalConfiguration
import android.content.pm.ActivityInfo
import android.view.SurfaceView
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PeopleOutline
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.BrightnessLow
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FilterNone
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** what a screen reader says of something with no words on it */
fun Modifier.described(text: String): Modifier = semantics { contentDescription = text }
/** a touch between its buttons stays with it, and does not reach what is under it */
fun Modifier.swallow(): Modifier = pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false).consume() } }
/** seen as much as `a` says, and not there at all (nothing to touch) once it is gone */
@Composable private fun Modifier.shownBy(a: State<Float>): Modifier {
    // (whether it is there is read as it is composed, not as it is placed: a part that came back while what holds it was away
    // stayed away, and the title and the bar were missing after the first film's hints)
    val there by remember(a) { derivedStateOf { a.value > 0.01f } }
    return layoutIf(there).graphicsLayer { alpha = a.value }
}
private fun Modifier.layoutIf(there: Boolean) = layout { m, c -> val p = m.measure(c); layout(p.width, p.height) { if (there) p.place(0, 0) } }

// MARK: - Sideways while it is open

private object Orient {
    /** (a tablet or an unfolded phone stays as it is held) */
    fun side(a: ComponentActivity, locked: Boolean) { a.requestedOrientation = if (locked && !isPhone(a)) ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED else if (locked) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR }
    /** as the app was before: upright on a phone, whichever way it was held on a tablet */
    fun back(a: ComponentActivity, was: Int) { if (was == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED || was == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT) upright(a) else a.requestedOrientation = was }
}

// MARK: - The screen

@Composable
fun VideoScreen(request: PlayRequest) {
    val activity = LocalActivity.current as? ComponentActivity ?: return
    val pb = remember { VideoModel(request) }
    var everReady by remember { mutableStateOf(false) }
    var prepGone by remember { mutableStateOf(false) }
    val before = remember { activity.requestedOrientation.let { if (it == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE || it == ActivityInfo.SCREEN_ORIENTATION_SENSOR) ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED else it } }
    val leave = remember { {
        // only what watching changes: continue-watching, next-up, episode progress, the item itself
        Mem.clear()
        Orient.back(activity, before)
        // the small window closes with the film, instead of showing the app in it
        if (activity.isInPictureInPictureMode) activity.finish()
        Nav.play = null
    } }
    DisposableEffect(Unit) {
        Orient.side(activity, true) // straight away, while the picture is still black, not once it is ready
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { bars.show(WindowInsetsCompat.Type.systemBars()); Orient.back(activity, before); pb.dispose() }
    }
    LaunchedEffect(Unit) { pb.start() }
    LaunchedEffect(pb.phase) { if (pb.phase == VideoModel.Phase.ready) everReady = true }
    LaunchedEffect(pb.clientStarted) { if (pb.clientStarted) { delay(900); prepGone = true } }
    BackHandler { leave() }
    Box(Modifier.fillMaxSize().background(Color.Black).swallow()) {
        // (half open on a table: over the fold)
        val high = LocalFold.current?.takeIf { it.table }?.let { Modifier.fillMaxWidth().height(it.top) } ?: Modifier.fillMaxSize()
        if (everReady) Stage(pb, activity, leave)
        else Box(high) { if (pb.phase == VideoModel.Phase.error) PlayError(pb, leave) else PrepScreen(pb, leave) }
        // a stream that waited on the server: its checklist stays over the player until the picture starts, ticks "Begin streaming on
        // client", then fades away (the web's)
        AnimatedVisibility(everReady && pb.hadGate && !prepGone && pb.phase != VideoModel.Phase.error, enter = fadeIn(snap()), exit = fadeOut(tween(350))) { Box(Modifier.swallow().then(high)) { PrepScreen(pb, leave) } }
    }
}

// MARK: - The player

@Composable
private fun Stage(pb: VideoModel, activity: ComponentActivity, onExit: () -> Unit) {
    val view = LocalView.current
    val st = remember { VideoStage(pb, activity, view, onExit) }
    DisposableEffect(st) {
        st.setup()
        onDispose { activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); st.teardown() }
    }
    // (while a television has the film, the phone's screen may go off)
    LaunchedEffect(st.onTv) { if (st.onTv) activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    LaunchedEffect(st.textSub, st.player) { (st.player as? TvPlayer)?.subtitle(st.textSub) }
    LookForTelevisions()
    LaunchedEffect(pb.source) { pb.source?.let { st.swap(it) } }
    LaunchedEffect(pb.phase) { st.phaseChanged() }
    LaunchedEffect(pb.ms?.id) { st.chooseDefaultSub() }
    LaunchedEffect(pb.itemId) { st.loadSegments() }
    LaunchedEffect(Net.metered) { if (Net.metered) st.onData() }
    LaunchedEffect(Net.online) { if (Net.online) st.netBack() }
    val phone = LocalConfiguration.current.let { c -> remember(c) { isPhone(activity) } } // (a phone may be unfolded, or shut, under the film)
    LaunchedEffect(st.landscapeLock, phone) { Orient.side(activity, st.landscapeLock) }
    BackHandler { st.back() }

    val pull by animateFloatAsState(st.pull, if (st.slide == VideoStage.Slide.pull) snap() else spring(0.85f, 305f), label = "pull")
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).pointerInput(st) { touches(st) }
        .semantics { onClick("Show or hide the controls") { if (st.visible) st.visible = false else st.wake(); true } }) {
        val w = maxWidth
        Box(Modifier.fillMaxSize().graphicsLayer {
            if (pull <= 0.5f) return@graphicsLayer
            val d = pull / density
            translationY = pull; val s = 1 - minOf(0.12f, d / 2400); scaleX = s; scaleY = s
            shape = RoundedCornerShape(minOf(28f, d / 4).dp); clip = true
        }) {
            // half open on a table: the film is over the fold, everything to touch or read about it is under it
            val fold = LocalFold.current?.takeIf { it.table && !st.pip }
            Box(if (fold != null) Modifier.fillMaxWidth().height(fold.top) else Modifier.fillMaxSize()) {
            Picture(st)
            if (st.onTv) OnTelevision(pb)
            if (st.pip) { Subs(st, 6.dp, w.value / 850); return@Box }
            if (!st.onTv) { if (fold != null) Subs(st, 16.dp, 1f) else Subs(st, animateDpAsState(if (st.visible && !st.locked) 140.dp else 52.dp, tween(200), label = "subs").value, 1f) }
            st.flash?.let { f ->
                Txt(f.text, q(20), Modifier.align(if (f.side < 0) Alignment.CenterStart else if (f.side > 0) Alignment.CenterEnd else Alignment.Center).padding(horizontal = w * 0.14f)
                    .background(Color.Black.copy(alpha = 0.55f), CircleShape).padding(horizontal = 18.dp, vertical = 10.dp).heavy(0.5f), 1)
            }
            if (st.buffering || st.swapMsg.isNotEmpty()) Column(Modifier.align(Alignment.Center), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                Spinner(Color.White, 34.dp, 3.dp)
                if (st.swapMsg.isNotEmpty()) Txt(st.swapMsg, q(14, shadow = Shadow(Color.Black, blurRadius = 8f)))
            }
            }
            if (st.pip) return@Box
            Box(if (fold != null) Modifier.padding(top = fold.bottom).fillMaxSize() else Modifier.fillMaxSize()) {
            if (st.playErr.isNotEmpty()) Column(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.7f)).swallow(), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                Txt(st.playErr, q(15, hex(0xC4C4C4), TextAlign.Center), Modifier.padding(horizontal = 24.dp))
                Row(Modifier.widthIn(max = 360.dp), Arrangement.spacedBy(8.dp)) {
                    Btn("Try again", Modifier.weight(1f), kind = BtnKind.primary) { st.retry() }
                    Btn("Back", Modifier.weight(1f)) { st.exit() }
                }
            } else { Controls(st, w); Over(st, w) }
            }
        }
    }
}

/** what the phone shows while the film is on a television: its poster, faint, and where it plays */
@Composable
private fun OnTelevision(pb: VideoModel) = Box(Modifier.fillMaxSize().background(Bg), Alignment.TopCenter) {
    pb.poster?.let { Pic_(it, Modifier.fillMaxSize().alpha(0.22f), 0.dp) }
    Row(Modifier.padding(top = 76.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { Sym(Icons.Rounded.CastConnected, 18, Pink); Txt("Playing on ${Television.name ?: "the television"}", q(14, hex(0xD4D4D4)), lines = 1) }
}

/** The film itself: a surface of its own (its colours, HDR and battery are the system's best there), sized to the picture's shape. */
@Composable
private fun Picture(st: VideoStage) {
    val ctx = LocalContext.current
    val surface = remember { SurfaceView(ctx) }
    DisposableEffect(st.player) { val p = st.player; p.setVideoSurfaceView(surface); onDispose { p.clearVideoSurfaceView(surface) } }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val w = constraints.maxWidth; val h = constraints.maxHeight
        val held = st.pinch
        val zoom = animateFloatAsState(if (st.pip) 1f else held ?: if (st.filled) st.fillScale(w.toFloat(), h.toFloat()) else 1f, if (held != null || st.pip) snap() else spring(0.86f, 341f), label = "zoom")
        // where the small window grows out of, told once the picture has settled
        LaunchedEffect(w, h, st.aspect, st.filled) { delay(600); if (!st.pip) st.session.pipChanged() }
        AndroidView({ surface }, Modifier.layout { m, _ ->
            val fit = if (w.toFloat() / h > st.aspect) IntSize((h * st.aspect).roundToInt(), h) else IntSize(w, (w / st.aspect).roundToInt())
            val p = m.measure(Constraints.fixed((fit.width * zoom.value).roundToInt().coerceAtLeast(1), (fit.height * zoom.value).roundToInt().coerceAtLeast(1)))
            layout(w, h) { p.place((w - p.width) / 2, (h - p.height) / 2) }
        }.onGloballyPositioned { c ->
            if (st.pip || st.pull > 0) return@onGloballyPositioned // (kept from before: the small window goes back into it)
            val b = c.boundsInWindow()
            st.session.rect = android.graphics.Rect(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt())
        })
    }
}

@Composable
private fun BoxScope.Subs(st: VideoStage, bottom: Dp, scale: Float) {
    val cues = st.cues
    if (cues.isEmpty()) return
    val text by produceState("", cues) { while (true) { value = VTT.at(cues, st.now - Settings.subOffset).joinToString("\n") { it.text }; delay(100) } }
    if (text.isEmpty()) return
    val back = Settings.subBackground
    Txt(text, TextStyle(Color.White, (Settings.subSize * scale).sp, if (Settings.subBold) FontWeight.ExtraBold else FontWeight.SemiBold, textAlign = TextAlign.Center,
        shadow = if (back) null else Shadow(Color.Black.copy(alpha = 0.95f), Offset(0f, with(LocalDensity.current) { 1.dp.toPx() }), with(LocalDensity.current) { 4.dp.toPx() })),
        Modifier.align(Alignment.BottomCenter).padding(horizontal = 32.dp * scale).padding(bottom = bottom).then(if (back) Modifier.background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(6.dp)).padding(horizontal = 10.dp, vertical = 3.dp) else Modifier))
}

// MARK: - Touches on the picture

/** A tap, two taps, a finger resting (double speed), one sliding, two pinching. */
private suspend fun PointerInputScope.touches(st: VideoStage) = awaitEachGesture {
    val first = awaitFirstDown()
    if (st.pip) return@awaitEachGesture
    val w = size.width.toFloat(); val h = size.height.toFloat(); val most = st.fillScale(w, h)
    val began = android.os.SystemClock.uptimeMillis()
    val start = first.position; var at = start
    val speed = VelocityTracker().apply { addPosition(first.uptimeMillis, start) }
    var still = true; var rested = false; var slid = false; var cut = false
    var spread = 0f; var apart = 1f; var pinching = false; var two = false
    while (true) {
        val e = if (still && !rested && !two) withTimeoutOrNull((400 - (android.os.SystemClock.uptimeMillis() - began)).coerceAtLeast(1)) { awaitPointerEvent() } else awaitPointerEvent()
        if (e == null) { rested = true; st.rest(); continue }
        val down = e.changes.filter { it.pressed }
        if (e.changes.any { it.isConsumed }) { cut = true; break } // Android took the touch for itself
        if (down.isEmpty()) break
        if (down.size >= 2) {
            two = true
            val d = (down[0].position - down[1].position).getDistance()
            if (spread == 0f) spread = max(1f, d)
            apart = d / spread
            if (!pinching && abs(apart - 1) > 0.03f && !st.fast) { pinching = true; if (slid) { slid = false; st.slideEnded(false, 0f, 0f, h) }; st.slide = VideoStage.Slide.other }
            if (pinching) { st.pinching(apart, most); down.forEach { it.consume() } }
            continue
        }
        if (two) continue // one finger of the two is off: what is left of the touch does nothing
        val c = down[0]; at = c.position
        speed.addPosition(c.uptimeMillis, at)
        val dx = at.x - start.x; val dy = at.y - start.y; val far = (at - start).getDistance()
        if (far > 12.dp.toPx()) still = false
        if (far > 16.dp.toPx() && !st.fast) {
            if (!slid) { slid = true; st.slideBegan(dx, dy, start.x, w, start.y < 28.dp.toPx() || start.y > h - 28.dp.toPx()) }
            st.sliding(dx, dy, w, h)
            c.consume()
        }
    }
    if (rested) st.restEnd()
    if (pinching) { st.pinched(apart, most); st.slide = VideoStage.Slide.none }
    if (slid) { val dy = at.y - start.y; st.slideEnded(!cut, dy, dy + speed.calculateVelocity().y * 0.25f, h) }
    else if (!cut && !two && still) st.tap(start.x, w)
}

// MARK: - The controls

@Composable private fun side(left: Boolean): Dp { val i = WindowInsets.displayCutout; val d = LocalDensity.current; val r = LocalLayoutDirection.current; return with(d) { maxOf(16.dp, (if (left) i.getLeft(d, r) else i.getRight(d, r)).toDp()) } }
private val shade = Shadow(Color.Black.copy(alpha = 0.6f), Offset(0f, 2f), 8f)

@Composable
private fun Controls(st: VideoStage, w: Dp) {
    val pb = st.pb; val tray = st.tray
    val padL = side(true); val padR = side(false); val wide = w > 500.dp
    val top = with(LocalDensity.current) { WindowInsets.displayCutout.getTop(this).toDp() }
    val calm = st.scrub == null && !st.hint && !st.barOnly // a scrub, or the hint, has the screen to itself
    val fold = LocalFold.current
    val on = (st.visible || fold?.table == true) && !st.locked // (under the fold they cover nothing: they stay)
    val all = animateFloatAsState(if (on) 1f else 0f, tween(if (on) 160 else 260, easing = LinearOutSlowInEasing), label = "controls")
    val rest = animateFloatAsState(if (calm) 1f else 0f, tween(160, easing = LinearOutSlowInEasing), label = "calm")
    val middle = animateFloatAsState(if (calm && !st.buffering && (tray == null || !wide)) 1f else 0f, tween(160, easing = LinearOutSlowInEasing), label = "middle")
    Box(Modifier.fillMaxSize().shownBy(all)) {
        // dark only behind the writing: the picture between stays as it is
        Box(Modifier.fillMaxSize().drawBehind {
            val a = (if (wide) 110 else 170).dp.toPx(); val b = (if (wide) 200 else 320).dp.toPx()
            drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent), 0f, a), size = Size(size.width, a))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f)), size.height - b, size.height), Offset(0f, size.height - b), Size(size.width, b))
        })
        Row(Modifier.padding(start = if (fold?.book == true) fold.right else 0.dp).align(Alignment.Center).shownBy(middle), Arrangement.spacedBy(if (wide) 30.dp else 6.dp), Alignment.CenterVertically) {
            if (pb.isEpisode) Step(Icons.Rounded.SkipPrevious, "Previous episode", pb.prevId, st)
            if (!pb.isLive) Jump(-Settings.skipBack, st)
            Box(Modifier.tap { st.togglePlay() }.size(84.dp).soft().described(if (st.playing) "Pause" else "Play"), Alignment.Center) {
                AnimatedContent(st.playing, transitionSpec = { (fadeIn(tween(120)) + scaleIn(tween(160), 0.7f)) togetherWith (fadeOut(tween(90)) + scaleOut(tween(120), 0.7f)) }, label = "play") { Sym(if (it) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, 66) }
            }
            if (!pb.isLive) Jump(Settings.skipFwd, st)
            if (pb.isEpisode) Step(Icons.Rounded.SkipNext, "Next episode", pb.nextId, st)
        }
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.shownBy(rest).padding(start = padL, end = padR, top = if (wide) 16.dp else top + 12.dp).fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Round(Icons.Rounded.KeyboardArrowDown, "Close") { st.exit() }
                Column(Modifier.weight(1f), Arrangement.spacedBy(1.dp), Alignment.CenterHorizontally) {
                    Txt(pb.title, q(17, hex(0xF2F2F2), shadow = shade), lines = 1)
                    if (pb.epLabel.isNotEmpty()) Txt(pb.epLabel, q(13, hex(0xC4C4C4), shadow = shade), lines = 1)
                }
                Round(Icons.Rounded.MoreHoriz, "More", tray == VTray.more) { if (tray == VTray.more) st.closeTray() else st.open(VTray.more) }
            }
            // who is in it, while it is paused: the first few faces, and the whole cast on a tap
            AnimatedVisibility(wide && !st.playing && !st.buffering && calm && tray == null && pb.clientStarted && pb.cast.isNotEmpty(), Modifier.padding(start = padL + 2.dp, top = 12.dp), fadeIn(tween(300, 500)), fadeOut(tween(120))) {
                Row(Modifier.tap { st.open(VTray.cast) }.described("Cast"), Arrangement.spacedBy(14.dp)) {
                    for (p in pb.cast.take(5)) Column(Modifier.width(70.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) { VFace(p.img, 44.dp); Txt(p.name, q(11, hex(0xD4D4D4), TextAlign.Center, shade), lines = 1) }
                }
            }
            Spacer(Modifier.weight(1f))
            // the times sit either side of the bar where there is room
            val gap by animateDpAsState(if (tray != null) 10.dp else if (wide) (-18).dp else 12.dp, spring(0.86f, 273f), label = "gap")
            Column(Modifier.padding(start = padL, end = padR, bottom = if (wide) 12.dp else 28.dp)) {
                Box(Modifier.layout { m, c -> val p = m.measure(c); layout(p.width, (p.height + gap.roundToPx()).coerceAtLeast(0)) { p.place(0, 0) } }) {
                    if (pb.isLive) Box(Modifier.fillMaxWidth().height(32.dp), Alignment.CenterStart) {
                        Txt("LIVE", TextStyle(Color.White, 11.sp, FontWeight.Black, letterSpacing = 1.sp), Modifier.background(Danger, RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 2.dp))
                    } else VideoSeek(st, on)
                }
                Bar(st, w - padL - padR, Modifier.shownBy(rest))
            }
        }
    }
}

/** no discs behind the buttons: a soft shadow keeps them readable over a bright picture */
private fun Modifier.soft(): Modifier = drawBehind { val r = size.minDimension * 0.62f; drawCircle(Brush.radialGradient(0f to Color.Black.copy(alpha = 0.34f), 0.55f to Color.Black.copy(alpha = 0.2f), 1f to Color.Transparent, center = center, radius = r), r) }

@Composable
private fun Round(v: ImageVector, label: String, on: Boolean = false, action: () -> Unit) =
    Box(Modifier.tap(action = action).size(44.dp).glassPlain(CircleShape, Bg.copy(alpha = 0.35f)).described(label), Alignment.Center) { Sym(v, 24, if (on) Pink else Color.White) }

/** skip back or on, with the number of seconds in it */
@Composable
private fun Jump(d: Int, st: VideoStage) = Box(Modifier.tap(press = true) { st.skip(d) }.size(64.dp, 72.dp).soft().described(if (d < 0) "Back ${-d} seconds" else "Forward $d seconds"), Alignment.Center) {
    Sym(Icons.Rounded.Replay, 44, modifier = Modifier.graphicsLayer { if (d > 0) scaleX = -1f })
    // (the arrow's circle sits a little below the middle of its box)
    Txt("${abs(d)}", q(12.5f), Modifier.offset(y = 3.5.dp).heavy(0.5f).clearAndSetSemantics {}, 1)
}

/** the episode before or after (grey at the ends of the show) */
@Composable
private fun Step(v: ImageVector, label: String, id: String?, st: VideoStage) =
    Box(Modifier.alpha(if (id == null) 0.35f else 1f).tap(id != null) { id?.let { st.go(it) } }.size(56.dp, 72.dp).soft().described(label), Alignment.Center) { Sym(v, 38) }

// MARK: - The glass bar

/** The player's one bar. A button on it opens what it is for in the same piece of glass, with the film still in view above. */
@Composable
private fun Bar(st: VideoStage, room: Dp, modifier: Modifier) = Box(modifier.fillMaxWidth(), Alignment.BottomCenter) {
    val pb = st.pb
    val shape = RoundedCornerShape(26.dp)
    AnimatedContent(st.tray, Modifier.glassPlain(shape).swallow(), contentAlignment = Alignment.BottomCenter, label = "bar", transitionSpec = {
        fadeIn(tween(200, 60)) togetherWith fadeOut(tween(110)) using SizeTransform(true) { _, _ -> spring(0.86f, 273f) }
    }) { t ->
        when (t) {
            null -> Row(Modifier.padding(horizontal = 8.dp)) {
                BarBtn(Icons.Rounded.LockOpen, "Lock") { st.lock() }
                if (!pb.isLive) BarBtn(Icons.Rounded.Speed, if (st.speed == 1f) "Speed" else speedText(st.speed), st.speed != 1f) { st.open(VTray.speed) }
                if (pb.eps.size > 1) BarBtn(Icons.Rounded.VideoLibrary, "Episodes") { st.open(VTray.episodes) }
                if (!pb.ms?.subs.isNullOrEmpty() || (pb.ms?.audio?.size ?: 0) > 1) {
                    val on = pb.subIndex > -1 || st.textSub > -1
                    BarBtn(if (on) Icons.Rounded.Subtitles else Icons.Outlined.Subtitles, "Subtitles", on) { st.open(VTray.subs) }
                }
                if (Television.near) BarBtn(if (st.onTv) Icons.Rounded.CastConnected else Icons.Rounded.Cast, "Play on", st.onTv) { st.open(VTray.tv) }
            }
            VTray.more -> More(st)
            else -> Tray(st, t, Modifier.width(if (t == VTray.speed || t == VTray.quality || t == VTray.subs || t == VTray.tv) minOf(room, 560.dp) else room))
        }
    }
}

@Composable
private fun BarBtn(v: ImageVector, label: String, on: Boolean = false, modifier: Modifier = Modifier.width(70.dp), action: () -> Unit) =
    Column(modifier.tap(action = action).height(54.dp), Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Sym(v, 22, if (on) Pink else hex(0xF2F2F2))
        Txt(label, q(12, if (on) Pink else hex(0xF2F2F2), TextAlign.Center), lines = 1)
    }

@Composable
private fun More(st: VideoStage) = Row(Modifier.widthIn(max = 470.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    val pb = st.pb; val each = Modifier.weight(1f)
    if (pb.local == null) BarBtn(Icons.Rounded.Tune, "Quality", pb.maxBitrate < 120_000_000, each) { st.open(VTray.quality) }
    if (pb.cast.isNotEmpty()) BarBtn(Icons.Outlined.PeopleOutline, "Cast", modifier = each) { st.open(VTray.cast) }
    if (!pb.isLive && pb.local == null) BarBtn(Icons.Rounded.FilterNone, "Similar", modifier = each) { st.open(VTray.similar) }
    BarBtn(if (st.fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Favourite", st.fav, each) { st.favourite() }
    if (st.session.canPop) BarBtn(Icons.Rounded.PictureInPictureAlt, "Pop out", modifier = each) { st.closeTray(); st.session.pop() }
    BarBtn(Icons.Rounded.ScreenRotation, "Rotate", !st.landscapeLock, each) { st.rotate() }
    TrayClose { st.closeTray() }
}

@Composable
private fun Tray(st: VideoStage, t: VTray, modifier: Modifier) = Column(modifier.padding(top = 8.dp, bottom = 14.dp), Arrangement.spacedBy(10.dp)) {
    val pb = st.pb
    if (t == VTray.episodes) { VEpisodeRow(pb.eps, pb.itemId, { st.closeTray() }) { st.go(it) }; return@Column }
    Row(Modifier.padding(start = 18.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(when (t) { VTray.speed -> "Speed"; VTray.quality -> "Quality"; VTray.cast -> "Cast"; VTray.similar -> "Similar"; VTray.tv -> "Play on"; else -> "Subtitles and audio" }, q(17, Pink), Modifier.weight(1f).heavy(), 1)
        TrayClose { st.closeTray() }
    }
    when (t) {
        VTray.speed -> Row(Modifier.padding(horizontal = 14.dp), Arrangement.spacedBy(6.dp)) { for (s in SPEEDS) Pick(speedText(s), s == st.speed, Modifier.weight(1f)) { st.chooseSpeed(s) } }
        VTray.quality -> LazyRow(contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(BITRATES_VIDEO, key = { it.first }) { (v, name) -> Pick(name, v == minOf(pb.maxBitrate, 120_000_000), pad = 16.dp) { st.chooseQuality(v) } }
        }
        VTray.cast -> VCastRow(pb.cast)
        VTray.similar -> VSimilarRow(pb.similar) { st.exit(); Nav.go(it.route) }
        VTray.tv -> Row(Modifier.padding(horizontal = 10.dp)) { Lines(null, tvLines().map { l -> Line(l.label, null, l.on) { st.closeTray(); l.press() } }) }
        else -> TracksPanel(st)
    }
}

@Composable
private fun Pick(text: String, on: Boolean, modifier: Modifier = Modifier, pad: Dp = 0.dp, action: () -> Unit) =
    Box(modifier.tap(action = action).height(44.dp).background(if (on) Pink else Color.White.copy(alpha = 0.12f), CircleShape).padding(horizontal = pad), Alignment.Center) { Txt(text, q(15, if (on) Bg else hex(0xF2F2F2)), lines = 1) }

private class Line(val label: String, val sub: String?, val on: Boolean, val press: () -> Unit)
/** subtitles on the left, and the sound beside them when there is a choice of it */
@Composable
private fun TracksPanel(st: VideoStage) = Row(Modifier.padding(horizontal = 10.dp), Arrangement.spacedBy(8.dp)) {
    val pb = st.pb
    val subs = pb.ms?.subs ?: emptyList(); val audio = pb.ms?.audio ?: emptyList()
    val sub = if (pb.subIndex > -1) pb.subIndex else st.textSub
    val sound = if (pb.audioIndex > -1) pb.audioIndex else pb.ms?.defaultAudio ?: audio.firstOrNull()?.index ?: -1
    if (subs.isNotEmpty()) Lines(if (audio.size > 1) "Subtitles" else null, listOf(Line("Off", null, sub == -1) { st.chooseSub(-1) }) + subs.map { x ->
        Line(x.displayTitle ?: ((x.language ?: "Subtitles") + if (x.isForced) " (forced)" else ""), if (x.isText == false) "Picture subtitles: converted by the server" else null, sub == x.index) { st.chooseSub(x.index) }
    })
    if (audio.size > 1) Lines(if (subs.isEmpty()) null else "Audio", audio.map { x -> Line(x.displayTitle ?: x.language ?: "Track ${x.index}", null, sound == x.index) { st.chooseAudio(x.index) } })
}
@Composable
private fun RowScope.Lines(name: String?, rows: List<Line>) = Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
    if (name != null) Txt(name, q(12, MidText), Modifier.padding(start = 12.dp))
    LazyColumn(Modifier.fillMaxWidth().height(minOf(150, rows.size * 44).dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        itemsIndexed(rows) { _, r ->
            Row(Modifier.tap(action = r.press).fillMaxWidth().heightIn(min = 40.dp).background(if (r.on) Color.White.copy(alpha = 0.1f) else Color.Transparent, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f), Arrangement.spacedBy(1.dp)) { Txt(r.label, q(15, if (r.on) Pink else hex(0xF2F2F2)), lines = 1); if (r.sub != null) Txt(r.sub, q(11, MidText), lines = 1) }
                if (r.on) Icon("check", 18, Pink)
            }
        }
    }
}

// MARK: - What lies over the controls

@Composable
private fun BoxScope.Over(st: VideoStage, w: Dp) {
    val pb = st.pb
    if (st.fast) Row(Modifier.align(Alignment.TopCenter).padding(top = 22.dp).height(34.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape).padding(horizontal = 16.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Txt(speedText(if (st.speed >= 2) 3f else 2f), q(15)); Sym(Icons.Rounded.FastForward, 16)
    }
    var b by remember { mutableStateOf(0f) }
    st.bright?.let { b = it }
    AnimatedVisibility(st.bright != null, Modifier.align(Alignment.CenterStart).padding(start = side(true) + 8.dp), fadeIn(tween(120)), fadeOut(tween(300))) {
        Column(Modifier.width(44.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape).padding(vertical = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
            Sym(if (b > 0.5f) Icons.Rounded.LightMode else Icons.Rounded.BrightnessLow, 20)
            Canvas(Modifier.size(5.dp, 120.dp)) {
                val r = CornerRadius(size.width / 2); val h = max(size.width, size.height * b)
                drawRoundRect(Color.White.copy(alpha = 0.28f), cornerRadius = r); drawRoundRect(Pink, Offset(0f, size.height - h), Size(size.width, h), r)
            }
        }
    }
    val lift by animateDpAsState(if (st.visible && !st.locked) (if (w > 500.dp) 126.dp else 192.dp) else 26.dp, tween(200), label = "lift")
    val right = side(false)
    val calm = st.scrub == null && st.tray == null
    var seg by remember { mutableStateOf<VSegment?>(null) }
    st.skipSeg?.let { seg = it }
    AnimatedVisibility(st.skipSeg != null && calm && !st.hint && !st.locked, Modifier.align(Alignment.BottomEnd).padding(end = right, bottom = lift), fadeIn(tween(200)), fadeOut(tween(200))) {
        val s = seg ?: return@AnimatedVisibility
        Row(Modifier.tap { st.skipSegment(s) }.height(42.dp).background(Pink, CircleShape).padding(horizontal = 18.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
            Txt("Skip ${st.segLabel(s.type)}", q(15, Bg), lines = 1); Sym(Icons.Rounded.FastForward, 16, Bg)
        }
    }
    var ep by remember { mutableStateOf<VEp?>(null) }
    val next = pb.next
    if (st.cardT != null && next != null) ep = next
    AnimatedVisibility(st.cardT != null && next != null && calm, Modifier.align(Alignment.BottomEnd).padding(end = right, bottom = lift), fadeIn(tween(200)) + slideInHorizontally(spring(0.82f, 224f)) { it }, fadeOut(tween(250)) + slideOutHorizontally(tween(250)) { it }) {
        ep?.let { n -> VNextCard(n, st.cardLeft, st.cardTotal, { st.go(n.id, finished = true) }, { st.stayForCredits() }) }
    }
    AnimatedVisibility(st.hint, Modifier.align(Alignment.Center), fadeIn(tween(300)), fadeOut(tween(300))) { HintCard() }
    AnimatedVisibility(st.locked, Modifier.matchParentSize(), fadeIn(tween(200)), fadeOut(tween(200))) {
        val seen = animateFloatAsState(if (st.unlockShown) 1f else 0f, tween(if (st.unlockShown) 160 else 260), label = "unlock")
        Box(Modifier.fillMaxSize().tap(press = false, label = "Show the unlock button") { st.showUnlock() }) {
            Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 34.dp).shownBy(seen).tap { st.unlock() }.height(46.dp).background(Pink, CircleShape).padding(horizontal = 22.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Sym(Icons.Rounded.Lock, 18, Bg); Txt("Unlock", q(16, Bg), lines = 1)
            }
        }
    }
}

private val hints = listOf(Triple(Icons.Rounded.SwapHoriz, "Slide sideways", "Move through it"), Triple(Icons.Rounded.LightMode, "Slide the left side", "Brightness"), Triple(Icons.Rounded.TouchApp, "Hold", "Double speed"),
    Triple(Icons.Rounded.ZoomOutMap, "Pinch out", "Fill the screen"), Triple(Icons.Rounded.ArrowDownward, "Pull down", "Close"))
/** the first film only: what a finger on the picture does */
@Composable
private fun HintCard() = Row(Modifier.padding(horizontal = 16.dp).widthIn(max = 640.dp).fillMaxWidth().glassPlain(RoundedCornerShape(26.dp), Bg.copy(alpha = 0.55f)).padding(vertical = 18.dp, horizontal = 10.dp)) {
    for ((icon, what, does) in hints) Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        Sym(icon, 26, Pink); Txt(what, q(13, hex(0xF2F2F2), TextAlign.Center)); Txt(does, q(12, hex(0xC4C4C4), TextAlign.Center))
    }
}

// MARK: - The seek bar

@Composable
private fun VideoSeek(st: VideoStage, active: Boolean) {
    val pb = st.pb; val ctx = LocalContext.current
    val total = st.total
    var drag by remember { mutableStateOf<Double?>(null) } // seconds
    val held = drag ?: st.scrub?.takeIf { st.slide == VideoStage.Slide.scrub }
    // the place now, read only while the bar can be seen, and only where it is drawn
    val pos = remember { mutableDoubleStateOf(st.now) }
    LaunchedEffect(active, held != null) { while (active && held == null) { pos.doubleValue = st.now; delay(if (st.playing) 33 else 200) } }
    // the stills around here are ready before a finger lands
    LaunchedEffect(active, pb.stills) { if (active) pb.stills?.want(st.now) }
    LaunchedEffect(held) { held?.let { pb.stills?.want(it) } }
    val fat = animateFloatAsState(if (held != null) 1f else 0f, tween(120), label = "fat")
    val len by rememberUpdatedState(total)
    var endsAt by remember { mutableStateOf(Prefs.bool("videoEndsAt")) }
    val at = { held ?: pos.doubleValue }
    Column {
        BoxWithConstraints(Modifier.fillMaxWidth().height(32.dp).semantics {
            contentDescription = "Position"
            // (read without following it: a screen reader asks, it is not told thirty times a second)
            if (total > 0) { progressBarRangeInfo = ProgressBarRangeInfo(Snapshot.withoutReadObservation { at() / total }.toFloat().coerceIn(0f, 1f), 0f..1f); setProgress { f -> st.seekTo(f * total); true } }
        }.pointerInput(st) {
            awaitEachGesture {
                val d = awaitFirstDown(); d.consume()
                if (len <= 0) return@awaitEachGesture // no known length, nothing to scrub to
                fun to(x: Float) { val s = st.limit((x / size.width).coerceIn(0f, 1f) * len); drag = s; st.scrub = s }
                st.tick(android.view.HapticFeedbackConstants.CLOCK_TICK)
                st.wake(stay = true); to(d.position.x)
                var cut = false
                while (true) {
                    val e = awaitPointerEvent()
                    val c = e.changes.firstOrNull { it.id == d.id } ?: break
                    if (c.isConsumed) { cut = true; break }
                    if (!c.pressed) break
                    to(c.position.x); c.consume()
                }
                val s = drag
                drag = null; st.scrub = null
                if (s != null && !cut) st.seekTo(s) else st.wake()
            }
        }) {
            val w = maxWidth
            Canvas(Modifier.fillMaxSize()) {
                val thick = (5 + 4 * fat.value).dp.toPx(); val y = (size.height - thick) / 2; val r = CornerRadius(thick / 2)
                fun bar(c: Color, f: Double) { if (f > 0) drawRoundRect(c, Offset(0f, y), Size(size.width * f.coerceIn(0.0, 1.0).toFloat(), thick), r) }
                bar(Color.White.copy(alpha = 0.28f), 1.0)
                if (pb.downloaded > 0 && pb.downloaded < 99.95) bar(hex(0x2F8CFF), pb.downloaded / 100)
                val f = if (total > 0) (at() / total).coerceIn(0.0, 1.0) else 0.0
                if (total > 0) bar(Color.White.copy(alpha = 0.3f), st.buffered / total)
                bar(Pink, f)
                // a gap where each chapter starts
                if (total > 0) for (c in pb.chapters) if (c.start > 1 && c.start < total) drawRect(Color.Black.copy(alpha = 0.75f), Offset((size.width * c.start / total).toFloat() - 1.dp.toPx(), y), Size(2.dp.toPx(), thick))
                val o = Offset((size.width * f).toFloat(), size.height / 2); val big = 6.6.dp.toPx() * (1 + 0.4f * fat.value)
                drawCircle(Brush.radialGradient(0.6f to Color.Black.copy(alpha = 0.45f), 1f to Color.Transparent, center = o + Offset(0f, 1.dp.toPx()), radius = big + 3.dp.toPx()), big + 3.dp.toPx(), o + Offset(0f, 1.dp.toPx()))
                drawCircle(Color.White, big, o)
            }
            if (held != null && total > 0) {
                val half = if (pb.stills?.tile(held) == null && pb.chapters.isEmpty()) 45.dp else 100.dp // the time alone goes right to the ends
                val x = (w * (held / total).toFloat()).coerceIn(half, maxOf(half, w - half)) - 100.dp
                Preview(pb, held, Modifier.layout { m, _ -> val p = m.measure(Constraints(maxWidth = 200.dp.roundToPx())); layout(0, 0) { p.place(x.roundToPx(), (32 - 36).dp.roundToPx() - p.height) } })
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val cur by remember(held, total) { derivedStateOf { (held ?: pos.doubleValue).let { if (total > 0) minOf(it, total) else it }.roundToInt() } }
            Txt(filmTime(cur.toDouble()), q(13, hex(0xD4D4D4), shadow = shade).tabular, lines = 1)
            Spacer(Modifier.weight(1f))
            // what is left, or, tapped, when it will be over
            if (held == null && total > 0) {
                val left = max(0.0, total - cur)
                val text = if (endsAt) "Ends " + android.text.format.DateFormat.getTimeFormat(ctx).format(java.util.Date(System.currentTimeMillis() + (left / st.speed * 1000).toLong())) else "-" + filmTime(left)
                // (a bigger place to touch than the text, without moving anything)
                Txt(text, q(13, hex(0xD4D4D4), shadow = shade).tabular, Modifier.layout { m, c ->
                    val more = 14.dp.roundToPx(); val p = m.measure(c.copy(minHeight = 0, maxHeight = Constraints.Infinity)); layout(p.width, (p.height - 2 * more).coerceAtLeast(0)) { p.place(0, -more) }
                }.tap(label = "Show the time left or when it ends") { endsAt = !endsAt; Prefs.set("videoEndsAt", endsAt) }.padding(start = 20.dp).padding(vertical = 14.dp), 1)
            } else Txt(" ", q(13), lines = 1)
        }
    }
}

/** over the finger: the picture there (when there is one), the time, and the chapter */
@Composable
private fun Preview(pb: VideoModel, t: Double, modifier: Modifier) = Column(modifier.width(200.dp), Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally) {
    val src = pb.stills; val i = src?.tile(t)
    if (src != null && i != null) {
        val iw = minOf(190f, 110 * src.aspect)
        Canvas(Modifier.size(iw.dp, (iw / src.aspect).dp)) { still(i) }
    }
    Txt(filmTime(t), q(if (i == null) 26 else 19, shadow = shade).tabular, lines = 1)
    pb.chapters.lastOrNull { it.start <= t + 0.5 }?.let { Txt(it.name, q(13, Pink, shadow = shade), lines = 1) }
}
private fun DrawScope.still(i: Still) {
    val r = CornerRadius(10.dp.toPx())
    val path = androidx.compose.ui.graphics.Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, size.width, size.height, r)) }
    drawContext.canvas.save(); drawContext.canvas.clipPath(path)
    drawImage(i.img, i.at, i.size, IntOffset.Zero, IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Medium)
    drawContext.canvas.restore()
    drawRoundRect(Color.White.copy(alpha = 0.3f), cornerRadius = r, style = Stroke(1.dp.toPx()))
}
