package app.monarth.android

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

const val ROW = 66f

/** how far a list gives way under a finger that pulls it past its end: the further, the heavier (iPhone's own curve) */
fun rubber(pull: Float, height: Float): Float { val a = abs(pull); val d = (1 - 1 / (a * 0.55f / max(1f, height) + 1)) * height; return if (pull < 0) -d else d }

/** where a row carried this far (in rows) lands */
fun carriedTo(from: Int, rows: Float, count: Int): Int = (from + rows).roundToInt().coerceIn(0, max(0, count - 1))
/** how many rows a row steps aside while another is carried from `from` to `to` */
fun stepAside(i: Int, from: Int, to: Int): Int = if (i in (from + 1)..to) -1 else if (i in to until from) 1 else 0

/** a row being carried to another place in the queue */
@Stable
private class Carry(val list: LazyListState, val scope: CoroutineScope, val density: Float) {
    var from by mutableIntStateOf(-1)
    var to by mutableIntStateOf(-1)
    /** where the finger has it, from its own place (px) */
    var dy by mutableFloatStateOf(0f)
    val row = ROW * density
    /** the playing song's new place after a row was carried past it: the list stays where it is */
    var quiet = -1
    fun start(i: Int) { from = i; to = i; dy = 0f }
    fun to(y: Float, count: Int) { if (from < 0) return; dy = y; to = carriedTo(from, dy / row, count) }
    fun end() {
        val a = from; val b = to
        if (a < 0) return
        scope.launch {
            Animatable(dy).animateTo((b - a) * row, tween(160, easing = EaseOut)) { dy = value }
            if (from != a) return@launch
            val i = list.firstVisibleItemIndex; val o = list.firstVisibleItemScrollOffset
            if (b != a) { val was = PlayerModel.index; PlayerModel.move(a, b); if (PlayerModel.index != was) quiet = PlayerModel.index; list.requestScrollToItem(i, o) } // (the list would follow the row it had on top)
            from = -1; to = -1; dy = 0f
        }
    }
    fun drop() { from = -1; to = -1; dy = 0f }
}

/** The queue: no title; the songs (the playing one at the top). In the full queue a chevron at the top lowers it and a close button
 *  slides in at the bottom right. Swipe a song to the right to take it out (the red deepens as it goes); hold one for its menu, or
 *  carry it to another place. Pulling the list down at its top lowers the queue; a long, fast swipe up in the small queue opens the
 *  full one. `high`: its height. Beside the player (a wide window) it is only a list: no levels, no chevron. */
@Composable
fun QueuePanel(st: FullState, full: Boolean, high: Float = st.geo.H - st.geo.qtop) {
    val g = st.geo; val d = LocalDensity.current
    val queue = PlayerModel.queue; val index = PlayerModel.index
    val list = rememberLazyListState(index.coerceIn(0, max(0, queue.size - 1)))
    val scope = rememberCoroutineScope()
    val carry = remember { Carry(list, scope, d.density) }
    // a song can be in the queue more than once: its key says which of them it is
    val keys = remember(queue) { val seen = HashMap<String, Int>(); queue.map { s -> val n = seen[s.id] ?: 0; seen[s.id] = n + 1; "${s.id}#$n" } }
    // the playing song goes to the top at once, with no animation
    val first = remember { intArrayOf(index) }
    LaunchedEffect(index) { if (first[0] != index) { first[0] = index; if (carry.quiet == index) { carry.quiet = -1; return@LaunchedEffect }; carry.quiet = -1; carry.drop(); list.scrollToItem(index.coerceAtLeast(0)) } }
    LaunchedEffect(Unit) { snapshotFlow { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) to PlayerModel.queue.size }.collect { (last, n) -> if (n > 0 && last >= n - 6) PlayerModel.moreQueue() } }

    val pull = remember { Animatable(0f) }
    val height = with(d) { high.dp.toPx() }
    val levels = st.plan.phone
    val state = rememberUpdatedState(st)
    class Touch { var on = false; var raw = 0f; var moved = 0f; var wentDown = false }
    val touch = remember { Touch() }
    val conn = remember(height, levels) {
        object : NestedScrollConnection {
            fun to(v: Float) {
                touch.raw = v
                val y = rubber(v, height)
                // pulled down past its top: down a level
                if (levels && y > 60 * d.density && touch.on) { touch.on = false; touch.raw = 0f; val s = state.value; s.setQueue(max(0f, s.qp.roundToInt() - 1f), false); scope.launch { pull.animateTo(0f, springy(0.42f, 0.9f)) }; return }
                scope.launch { pull.snapTo(y) }
            }
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                if (available.y > 2) touch.wentDown = true
                if (!touch.on) return available // (this touch has already lowered the queue)
                val r = touch.raw
                if (r == 0f || (r > 0) == (available.y > 0)) return Offset.Zero
                val use = if (r > 0) max(available.y, -r) else minOf(available.y, -r)
                to(r + use); return Offset(0f, use)
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                touch.moved -= consumed.y
                if (available.y == 0f || !touch.on) return Offset.Zero
                to(touch.raw + available.y); return Offset(0f, available.y)
            }
            override suspend fun onPreFling(available: Velocity): Velocity {
                val s = state.value; val k = d.density
                if (touch.raw != 0f) { touch.raw = 0f; scope.launch { pull.animateTo(0f, springy(0.42f, 0.9f)) }; return available }
                if (!touch.on) return available
                // a long, hard swipe up (over about three songs, still fast) opens the full queue. Anything less only scrolls: judged
                // from one frame to the next, a small quick scroll was enough to open it.
                if (levels && !touch.wentDown && s.qp > 0.5f && s.qp < 1.5f && touch.moved > 190 * k && available.y < -2000 * k) s.setQueue(2f, false)
                return Velocity.Zero
            }
            // a list thrown against its end goes a little past it and comes back
            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (abs(available.y) > 300 * d.density) scope.launch { pull.animateTo(0f, springy(0.42f, 0.9f), available.y * 0.35f) }
                return available
            }
        }
    }
    val still by remember { derivedStateOf { st.qp < 0.1f } }
    // (closed, it needs no picture of its own to be faded in)
    val shut by remember { derivedStateOf { st.qp < 0.01f } }
    CompositionLocalProvider(LocalStill provides still) {
        Box(Modifier.fillMaxSize()) {
            // the small queue hides the 40 kept above the playing song (the song before it showed there, behind the buttons); the full
            // queue fades its top 22 instead. In between, one turns into the other with the level.
            Box(Modifier.fillMaxSize().graphicsLayer { translationY = -40 * (1 - st.fullness) * density; compositingStrategy = if (shut) CompositingStrategy.Auto else CompositingStrategy.Offscreen; clip = true }
                .drawWithContent {
                    drawContent()
                    if (shut) return@drawWithContent
                    val k = st.fullness; val y = 40 * (1 - k) * density
                    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), y, y + max(1f, 22 * k * density)), blendMode = BlendMode.DstIn)
                }
                .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(false, PointerEventPass.Initial); touch.on = true; touch.raw = 0f; touch.moved = 0f; touch.wentDown = false } }
                .nestedScroll(conn)) {
                // room at the end so the playing song can always reach the top, even near the end of the queue: the rows from it down
                // plus this fill the list below the 40 kept above it. In the small queue the list (always the full queue's height) runs
                // past the bottom of the screen: that much more room, so the last songs can still be scrolled up into view.
                val room = max((if (levels) 90 + g.bottom else 24f) + if (full || !levels) 0f else g.range, high - 40 - max(0, queue.size - index) * ROW)
                LazyColumn(Modifier.fillMaxSize().graphicsLayer { translationY = pull.value }, list, PaddingValues(start = 12.dp, end = 12.dp, top = 40.dp), overscrollEffect = null) {
                    items(queue.size, key = { keys[it] }, contentType = { 0 }) { i -> queue.getOrNull(i)?.let { QueueRow(it, i, i == index, i < index, carry) } }
                    item(key = "room", contentType = 1) { Spacer(Modifier.height(room.dp)) }
                }
            }
            // the chevron at the top of the full queue lowers it to the small one
            if (full && levels) Box(Modifier.fillMaxWidth().tap(press = false, label = "Lower the queue") { st.setQueue(1f, false) }.height(52.dp), Alignment.TopCenter) {
                Box(Modifier.padding(top = 12.dp).size(26.dp, 8.dp).drawBehind {
                    val p = Path().apply { moveTo(0f, 0f); lineTo(size.width / 2, size.height); lineTo(size.width, 0f) }
                    drawPath(p, Color.White.copy(alpha = 0.75f), style = Stroke(3.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                })
            }
        }
    }
}

/** One song in the queue. A swipe to the right takes it out: the row follows the finger over a red that deepens as it goes, and
 *  letting go past a third of the width removes it (the playing song too: the next one plays). */
@Composable
private fun QueueRow(song: Item, i: Int, now: Boolean, played: Boolean, carry: Carry) {
    val dx = remember { Animatable(0f) }
    var gone by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val h = LocalHapticFeedback.current
    val at = rememberUpdatedState(i); val its = rememberUpdatedState(song)
    fun play() = PlayerModel.jump(at.value)
    fun remove() {
        // the queue may have moved meanwhile (a song ended, more songs came): the swiped song is found by its id
        val q = PlayerModel.queue; val id = its.value.id
        val k = if (q.getOrNull(at.value)?.id == id) at.value else q.indexOfFirst { it.id == id }
        if (k >= 0) PlayerModel.remove(k)
    }
    val carried = carry.from == i
    val aside = if (carry.from < 0 || carried) 0 else stepAside(i, carry.from, carry.to)
    // (set back at once when the row is put down: the queue itself has changed by then)
    val step = animateFloatAsState(aside * ROW, if (carry.from < 0) tween(0) else tween(180), label = "aside")
    Box(Modifier.fillMaxWidth().height(ROW.dp).zIndex(if (carried) 1f else 0f)
        // (outside the moving layer: the finger's place is told from where the row belongs, not from where it is carried)
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val vt = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
                var mode = 0 // 0 undecided, 1 sideways, 2 held (its menu is up), 3 carried
                var t = Offset.Zero; var y = down.position.y; var past = 0L
                val slop = viewConfiguration.touchSlop
                try {
                    while (true) {
                        val e = if (mode == 0) withTimeoutOrNull((viewConfiguration.longPressTimeoutMillis - past).coerceAtLeast(1)) { awaitPointerEvent() } else awaitPointerEvent(PointerEventPass.Initial)
                        if (e == null) { mode = 2; menu = true; h.performHapticFeedback(HapticFeedbackType.LongPress); continue }
                        val c = e.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                        past = c.uptimeMillis - down.uptimeMillis
                        // taken for a hold only because a busy phone was late with this: it happened before a hold was due
                        if (mode == 2 && (c.historical.firstOrNull()?.uptimeMillis ?: c.uptimeMillis) - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis) { mode = 0; menu = false }
                        // the list, or a swipe of the whole screen, has taken it
                        if (mode == 0 && c.isConsumed) return@awaitEachGesture
                        if (!c.pressed) {
                            c.consume()
                            // a busy phone may hear only of the finger's coming and going: where it went and how long it stayed
                            // still tell a swipe or a hold from a tap
                            // (all of it counts, to where it let go: the last word before may be from the swipe's beginning)
                            t = c.position - down.position
                            for (it in c.historical) vt.addPosition(it.uptimeMillis, it.position)
                            vt.addPosition(c.uptimeMillis, c.position)
                            if (mode == 0) {
                                if (hypot(t.x, t.y) > slop * 2) { if (t.x > abs(t.y) * 1.3f) mode = 1 else return@awaitEachGesture }
                                else if (past >= viewConfiguration.longPressTimeoutMillis) { mode = 2; menu = true }
                            }
                            DebugLog.log("queue", "let go: ${arrayOf("tap", "swipe", "hold", "carry")[mode.coerceIn(0, 3)]}, ${(t.x / density).roundToInt()} across, ${(t.y / density).roundToInt()} down, $past ms")
                            when (mode) {
                                0 -> play()
                                1 -> { val v = vt.calculateVelocity().x / density; val x = max(0f, t.x); val w = size.width.toFloat()
                                    mode = 4
                                    scope.launch {
                                        if (x > w * 0.35f || (x > 20 * density && v > 900)) {
                                            gone = false; dx.animateTo(w, tween(220, easing = EaseOut)); gone = true
                                            remove(); delay(50); dx.snapTo(0f); gone = false
                                        } else dx.animateTo(0f, tween(200, easing = EaseOut))
                                    } }
                                // (moved only as it let go, or further since the last word of it: the last place counts)
                                2 -> if (abs(c.position.y - down.position.y) > 12 * density) { menu = false; carry.start(at.value); carry.to(c.position.y - down.position.y, PlayerModel.queue.size); mode = 4; carry.end() }
                                3 -> { carry.to(c.position.y - y, PlayerModel.queue.size); mode = 4; carry.end() }
                            }
                            return@awaitEachGesture
                        }
                        for (it in c.historical) vt.addPosition(it.uptimeMillis, it.position)
                        vt.addPosition(c.uptimeMillis, c.position)
                        t = c.position - down.position
                        if (mode == 0 && hypot(t.x, t.y) > slop) {
                            // a busy phone may hear of the hold and the move after it together: when the finger first left its place tells them apart
                            val left = c.historical.firstOrNull { (it.position - down.position).getDistance() > slop }?.uptimeMillis ?: c.uptimeMillis
                            // only a swipe that goes mostly to the right: an up or down drag is left to the list, which scrolls
                            if (t.x > 0 && t.x > abs(t.y) * 1.3f) mode = 1
                            else if (left - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis) mode = 2 else return@awaitEachGesture
                        }
                        if (mode == 1) { c.consume(); scope.launch { dx.snapTo(max(0f, t.x)) } }
                        // held, then moved: its menu goes, and it is carried to another place
                        if (mode == 2) { c.consume(); if (abs(t.y) > 12 * density) { mode = 3; menu = false; carry.start(at.value); h.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                            // from where the hold ended, not from where the finger is first heard of again: a busy phone hears late
                            y = down.position.y + (if (t.y > 0) 12 else -12) * density; carry.to(c.position.y - y, PlayerModel.queue.size) } }
                        else if (mode == 3) { c.consume(); carry.to(c.position.y - y, PlayerModel.queue.size) }
                    }
                } finally { if (mode == 1) scope.launch { dx.animateTo(0f, tween(200)) } else if (mode == 3) carry.end() }
            }
        }
        .graphicsLayer { translationY = if (carry.from == i) carry.dy else if (carry.from < 0) 0f else step.value * density; val s = if (carry.from == i) 1.03f else 1f; scaleX = s; scaleY = s; alpha = if (gone) 0f else 1f }
        .semantics(mergeDescendants = true) {
            role = Role.Button; testTag = "queue-row-$i"; onClick("Play from here") { play(); true }
            customActions = listOf(CustomAccessibilityAction("Remove from queue") { remove(); true }, CustomAccessibilityAction("Song menu") { menu = true; true })
        }) {
        val wide = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toFloat()
        // the red under the row is one colour throughout: it fades in from nothing, full by a quarter of the screen
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = (dx.value / (minOf(wide, size.width + 24 * density) * 0.25f)).coerceIn(0f, 1f) }.background(Color(0.86f, 0.16f, 0.18f), RoundedCornerShape(14.dp)).padding(start = 20.dp), Alignment.CenterStart) { Sym(Ic.trash, 20) }
        Row(Modifier.fillMaxSize().graphicsLayer { translationX = dx.value; alpha = if (!Net.playable(song)) 0.3f else if (played) 0.5f else 1f } // offline and not saved: skipped
            .background(if (carried) hex(0x2A2A2E) else if (now) Color.White.copy(alpha = 0.07f) else Color.Transparent, RoundedCornerShape(14.dp)).padding(horizontal = 10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Pic_(Pic.thumb(song, 132), Modifier.size(44.dp).savedEdge(song.id, 7.dp), 7.dp)
            Column(Modifier.weight(1f)) {
                Txt(song.title, q(16, if (now) Pink else hex(0xD4D4D4)), lines = 1)
                Txt(song.artistLine + if (song.runTimeTicks == null) "" else " • ${mmss(song.runTimeTicks)}", q(12.5, DimText), lines = 1)
            }
        }
        Menu(menu, { menu = false }) {
            MenuItem("Play from here", Ic.play) { menu = false; play() }
            MenuItem("Remove from queue", Ic.minusCircle, danger = true) { menu = false; remove() }
            if (PlayerModel.queue.size > 1) MenuItem("Clear the queue", Ic.clear, danger = true) { menu = false; PlayerModel.clearUpcoming() }
            HorizontalDivider(color = Color.White.copy(alpha = 0.1f))
            SongMenuItems(song, { menu = false })
        }
    }
}
