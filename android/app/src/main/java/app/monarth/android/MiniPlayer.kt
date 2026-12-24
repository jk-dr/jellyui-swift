package app.monarth.android

import androidx.compose.animation.Animatable
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.HeartBroken
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

// MARK: - Player bar

/** The player bar over the tab bar: the cover, the name and artist, then Back / Play / Next. A tap or a swipe up opens the full
 *  screen; press and hold opens its menu. */
@Composable
fun MiniPlayer() {
    val it = PlayerModel.current ?: return
    val scope = rememberCoroutineScope()
    val h = LocalHapticFeedback.current
    val d = LocalDensity.current
    val column = with(d) { fullPlan().let { p -> if (p.phone) p.W.dp.roundToPx() - LYRIC_EDGE.roundToPx() else p.pane.width.dp.roundToPx() } } // the lyrics' own, on the full screen
    var menu by remember { mutableStateOf(false) }
    val tint = remember { Animatable(Pic.square(it, 160)?.let(CoverColours::cached)?.let(CoverColours::bar) ?: hex(0x1C1C1F)) }
    LaunchedEffect(it.id) {
        val u = Pic.square(it, 160)
        val c = u?.let { CoverColours.load(it) }
        if (c == null) { tint.animateTo(Color(0.19f, 0.05f, 0.07f), tween(300, easing = EaseInOut)); return@LaunchedEffect } // no cover: Monarth's own
        // a skip changes the bar's colour at once; a song that ended fades into the next one's
        if (PlayerModel.smoothChange) tint.animateTo(CoverColours.bar(c), tween(600, easing = EaseInOut)) else tint.snapTo(CoverColours.bar(c))
    }
    // everything the full screen draws first (its big cover, the next song's, the queue's thumbnails, the lyrics laid out) is made
    // ready while the bar shows, so the sheet never slides up with an empty square
    LaunchedEffect(it.id, PlayerModel.queue.size, column) { FullArt.warm(column, d) }
    val shape = RoundedCornerShape(20.dp)
    Box(Modifier.padding(horizontal = 12.dp).fillMaxWidth()
        .pointerInput(Unit) {
            // a swipe up from anywhere on the bar (its buttons too) opens the full screen (not one that had turned back down when
            // the finger let go); a finger held still opens the menu. Either way the button under it hears no more of the touch
            awaitEachGesture {
                val at = awaitFirstDown(false, PointerEventPass.Initial)
                val vt = VelocityTracker().apply { addPosition(at.uptimeMillis, at.position) }
                var peak = 0f; var held = false; var still = true; var t = Offset.Zero; var past = 0L
                while (true) {
                    val e = if (still && !held) withTimeoutOrNull((viewConfiguration.longPressTimeoutMillis - past).coerceAtLeast(1)) { awaitPointerEvent(PointerEventPass.Initial) } else awaitPointerEvent(PointerEventPass.Initial)
                    if (e == null) { held = true; menu = true; h.performHapticFeedback(HapticFeedbackType.LongPress); continue }
                    val c = e.changes.firstOrNull { it.id == at.id } ?: break
                    past = c.uptimeMillis - at.uptimeMillis
                    if (!c.pressed) {
                        if (held || peak > 20) c.consume()
                        val up = -t.y; val speed = coast(-vt.calculateVelocity().y / density)
                        if (!held && up > 36 && abs(t.x) < up && !turnedBack(up, peak, speed)) FullArt.open(scope)
                        break
                    }
                    vt.addPosition(c.uptimeMillis, c.position)
                    t = (c.position - at.position) / density
                    if (t.getDistance() > 10) still = false
                    peak = maxOf(peak, -t.y)
                    if (held || peak > 20) c.consume()
                }
            }
        }
        .glass(shape, tint.value.copy(alpha = 0.6f)).padding(start = 13.dp, end = 10.dp).padding(vertical = 10.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Row(Modifier.weight(1f).tap(label = "Open the player") { FullArt.open(scope) }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Pic_(Pic.square(it, 160), Modifier.size(52.dp), 8.dp)
                Column(Modifier.weight(1f), Arrangement.spacedBy(1.dp)) {
                    MarqueeText(it.title, q(15, Pink))
                    // lighter than the usual dim grey, with a soft shadow: readable over any cover's colour
                    MarqueeText(it.artistLine, q(12, Color.White.copy(alpha = 0.68f), shadow = with(d) { Shadow(Color.Black.copy(alpha = 0.45f), Offset(0f, 1.dp.toPx()), 3.dp.toPx()) }))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Mini("skipPrev", "Previous") { PlayerModel.previous() }
                val on = PlayerModel.isPlaying || PlayerModel.loading || PlayerModel.stalled
                Box(Modifier.tap(label = if (on) "Pause" else "Play") { PlayerModel.toggle() }.size(46.dp).background(Pink, CircleShape), Alignment.Center) { Glyph(22.dp, remember(on) { roundIcon(if (on) "pause" else "play") }) { Bg } }
                Mini("skipNext", "Next") { PlayerModel.nextSong() }
            }
        }
        Menu(menu, { menu = false }) {
            val fav = Favs.isFav(it)
            MenuItem(if (fav) "Remove from Favourites" else "Favourite", if (fav) Icons.Rounded.HeartBroken else Icons.Rounded.Favorite) { menu = false; Favs.toggle(it) }
            MenuItem("Lyrics and full screen", Icons.Rounded.Lyrics) { menu = false; FullArt.open(scope) }
            MenuItem("Close playback", Icons.Rounded.Close, danger = true) { menu = false
                Confirm.ask(ConfirmRequest("Close playback?", "This stops the music and removes everything from the queue.", "Close") { PlayerModel.stop() }) }
        }
    }
}

@Composable
private fun Mini(name: String, label: String, action: () -> Unit) {
    val c = hex(0xD4D4D4)
    Box(Modifier.tap(label = label, action = action).size(38.dp, 46.dp), Alignment.Center) { Glyph(20.dp, remember(name) { roundIcon(name) }) { c } }
}

/** What the full screen needs, loaded ahead of it. */
object FullArt {
    /** the big cover, and the small one the colours, the backdrop and the header come from */
    fun ready(it: Item): Boolean {
        val small = Pic.square(it, 160) ?: return true
        return CoverColours.cached(small) != null && CoverInk.cached(small) != null && ImageStore.cached(small) != null && Pic.square(it, 700)?.let { u -> ImageStore.cached(u) != null } != false
    }
    suspend fun prepare(it: Item) = coroutineScope {
        val small = Pic.square(it, 160) ?: return@coroutineScope
        val big = async { Pic.square(it, 700)?.let { u -> ImageStore.load(u) } }
        CoverColours.load(small); CoverInk.load(small); big.await()
        Unit
    }

    /** `column`: the lyrics' width (px). The song playing and the next one in full (their lyrics too), the queue's nearby rows as thumbnails */
    suspend fun warm(column: Int, d: Density) {
        val c = PlayerModel.current ?: return
        prepare(c); lyrics(c, column, d)
        PlayerModel.next?.let { n -> prepare(n); if (!PlayerModel.isOnline(n)) lyrics(n, column, d) }
        val q = PlayerModel.queue; val i = PlayerModel.index
        val lo = maxOf(0, i - 2); val hi = minOf(q.size, i + 25)
        if (lo < hi) coroutineScope { for (u in q.subList(lo, hi).mapNotNull { Pic.thumb(it, 132) }.distinct()) if (ImageStore.cached(u) == null) launch { ImageStore.load(u) } }
    }
    private suspend fun lyrics(it: Item, column: Int, d: Density) {
        val l = LyricsStore.load(it) ?: return
        if (l.isNotEmpty()) withContext(Dispatchers.Default) { runCatching { warmLyrics(l, column, d) } }
    }

    private var opening = false
    fun open(scope: CoroutineScope) {
        // a full screen that was left marked open but is not showing (a close that was cut short) is reset, so a tap always opens it
        suspend fun show() { if (PlayerModel.showFull) { PlayerModel.showFull = false; delay(32) }; PlayerModel.showFull = true }
        val c = PlayerModel.current ?: return
        if (opening) return
        opening = true
        // the art is not in memory yet (a song just started): the sheet waits for it, but only a moment, and not past the loading
        // finishing: a picture that failed to load never counts as ready, which made every open wait in full
        scope.launch { try { if (!ready(c)) { val job = App.main { prepare(c) }; withTimeoutOrNull(250) { job.join() } }; show() } finally { opening = false } }
    }
}
