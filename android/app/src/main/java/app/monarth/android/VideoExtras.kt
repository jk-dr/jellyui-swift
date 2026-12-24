package app.monarth.android

import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Person
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

// What the player knows about the title besides the stream: its episodes, chapters, cast and scrubbing pictures.

/** One episode, as the player's episode list and the next-episode card show it. */
data class VEp(val id: String, val season: Int, val number: Int?, val name: String, val img: String?, val seconds: Double, val pct: Double, val played: Boolean) {
    val code: String get() = "S$season · E${number ?: "?"}"
    companion object {
        fun of(it: Item): VEp {
            val p = (it.userData?.playbackPositionTicks ?: 0) / 1e7
            return VEp(it.id, it.parentIndexNumber ?: 1, it.indexNumber, it.title, Pic.poster(it, 200), it.seconds, if (it.seconds > 0) minOf(1.0, p / it.seconds) else 0.0, it.userData?.played ?: false)
        }
        fun of(d: DLItem) = VEp(d.id, d.season ?: 1, d.episode, d.title, keptPic(d.poster), d.runtime, if (d.runtime > 0) minOf(1.0, d.position / d.runtime) else 0.0, d.watched)
    }
}
data class VChapter(val start: Double, val name: String)
data class VCast(val name: String, val role: String?, val img: String?)

/** a piece of a picture: drawn from its sheet, without cutting it out */
class Still(val img: ImageBitmap, val at: IntOffset, val size: IntSize)

/** Where the little pictures over the progress bar come from. */
interface StillSource {
    val aspect: Float
    fun want(sec: Double)
    fun tile(sec: Double): Still?
}

/** Stills the phone takes out of the film itself, about one every ten seconds, as a finger reaches them. Only for a file it plays
 *  as it is: a stream the server converts can't be read ahead. */
class FrameStills(private val url: String) : StillSource {
    private val step = 10.0
    private val got = mutableStateMapOf<Int, ImageBitmap>()
    override var aspect by mutableFloatStateOf(16f / 9); private set
    private val order = ArrayDeque<Int>()
    private val bad = HashSet<Int>()
    private var next: Int? = null
    private var busy = false
    private var closed = false
    private val scope = CoroutineScope(App.scope.coroutineContext + SupervisorJob())
    /** made when first needed: it reads the file's index again */
    private var gen: MediaMetadataRetriever? = null

    override fun want(sec: Double) {
        val n = (sec / step).toInt()
        if (closed || n in got || n in bad) return
        next = n // only the last place asked for: the ones a fast finger passed over are skipped
        if (busy) return
        busy = true
        scope.launch {
            while (!closed) {
                val k = next ?: break
                next = null
                val b = withContext(Dispatchers.IO) { runCatching {
                    val g = gen ?: MediaMetadataRetriever().also { gen = it; if (url.startsWith("/")) it.setDataSource(url) else it.setDataSource(url, emptyMap()) }
                    // the nearest whole picture will do: an exact one means reading and decoding everything since it
                    g.getScaledFrameAtTime(((k + 0.5) * step * 1e6).toLong(), MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 480, 480)
                }.getOrNull() }
                if (b != null && b.height > 0) {
                    aspect = b.width.toFloat() / b.height
                    got[k] = b.asImageBitmap(); order.addLast(k)
                    if (order.size > 90) got.remove(order.removeFirst())
                } else bad += k
            }
            busy = false
            if (closed) drop()
        }
    }
    private fun drop() { val g = gen; gen = null; if (g != null) App.io { runCatching { g.release() } } }
    fun close() { closed = true; if (!busy) drop() }

    /** the still there, or until it is in, the closest one within a minute */
    override fun tile(sec: Double): Still? {
        val n = (sec / step).toInt()
        val b = got[n] ?: got.keys.filter { abs(it - n) <= 6 }.minByOrNull { abs(it - n) }?.let { got[it] } ?: return null
        return Still(b, IntOffset.Zero, IntSize(b.width, b.height))
    }
}

/** The server's scrubbing pictures (Jellyfin's Trickplay): sheets of small stills, one every few seconds. Sheets are fetched as the
 *  finger reaches them and only a few are kept. */
class TrickSheets(private val item: String, private val grid: TrickGrid) : StillSource {
    private val sheets = mutableStateMapOf<Int, ImageBitmap>()
    private val order = ArrayDeque<Int>()
    private val asked = HashSet<Int>()
    override val aspect: Float get() = grid.w.toFloat() / grid.h

    override fun want(sec: Double) {
        val s = grid.spot(sec).sheet
        if (s in sheets || s in asked) return
        val u = Api.keyed("/Videos/$item/Trickplay/${grid.width}/$s.jpg", mapOf("mediaSourceId" to grid.source)) ?: return
        asked += s
        App.main {
            try {
                val b = withContext(Dispatchers.IO) { attempt { Api.client.newCall(Request.Builder().url(u).build()).await().use { r -> if (r.code == 200) ImageStore.decode(r.body.bytes()) else null } } } ?: return@main
                sheets[s] = b.asImageBitmap()
                order.addLast(s)
                if (order.size > 6) sheets.remove(order.removeFirst())
            } finally { asked -= s }
        }
    }

    override fun tile(sec: Double): Still? {
        val p = grid.spot(sec)
        val b = sheets[p.sheet] ?: return null
        // the last sheet can be shorter than the others
        if ((p.col + 1) * grid.w > b.width || (p.row + 1) * grid.h > b.height) return null
        return Still(b, IntOffset(p.col * grid.w, p.row * grid.h), IntSize(grid.w, grid.h))
    }
}

/** A picture from the server, or from a file on the phone (a download's own). */
@Composable
fun VPic(url: String?, modifier: Modifier, radius: Dp = 0.dp) {
    if (url == null || !url.startsWith("/")) { Pic_(url, modifier, radius); return }
    val b by produceState(ImageStore.cached(url), url) { if (value == null) value = withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile(url) }.getOrNull() }?.also { ImageStore.put(url, it) } }
    Box(modifier.clip(RoundedCornerShape(radius)).background(Surface)) { b?.let { i -> Image(remember(i) { i.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
}

// MARK: - What the glass bar opens

@Composable
fun TrayClose(modifier: Modifier = Modifier, action: () -> Unit) =
    Box(modifier.tap(label = "Close", action = action).size(48.dp, 40.dp).described("Close"), Alignment.Center) { Sym(Icons.Rounded.KeyboardArrowDown, 22, hex(0xE6E6E6)) }

/** The show's episodes in a row, a season at a time, opened at the one playing. */
@Composable
fun VEpisodeRow(eps: List<VEp>, current: String, close: () -> Unit, pick: (String) -> Unit) {
    var season by remember { mutableStateOf<Int?>(null) }
    // specials last
    val seasons = remember(eps) { eps.map { it.season }.distinct().sortedBy { if (it == 0) Int.MAX_VALUE else it } }
    val shown = season ?: eps.firstOrNull { it.id == current }?.season ?: seasons.firstOrNull() ?: 1
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LazyRow(Modifier.weight(1f), remember { LazyListState((seasons.indexOf(shown) - 1).coerceAtLeast(0)) }, PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(seasons, key = { it }) { s ->
                    val on = s == shown
                    Box(Modifier.tap { season = s }.height(40.dp).padding(vertical = 3.dp).background(if (on) Pink else Color.White.copy(alpha = 0.12f), CircleShape).padding(horizontal = 14.dp), Alignment.Center) {
                        Txt(if (s == 0) "Specials" else "Season $s", q(14, if (on) Bg else hex(0xE6E6E6)), lines = 1)
                    }
                }
            }
            TrayClose(Modifier.padding(end = 10.dp), close)
        }
        key(shown) {
            val list = remember(eps) { eps.filter { it.season == shown } }
            LazyRow(Modifier.fillMaxWidth().height(126.dp), rememberLazyListState((list.indexOfFirst { it.id == current } - 1).coerceAtLeast(0)), PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(list, key = { it.id }) { e -> EpCard(e, e.id == current) { pick(e.id) } }
            }
        }
    }
}

@Composable
private fun EpCard(e: VEp, on: Boolean, pick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.tap(!on, action = pick).width(150.dp), Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(150.dp, 84.dp).clip(shape).background(hex(0x18181C)).then(if (on) Modifier.border(2.dp, Pink, shape) else Modifier)) {
            if (e.img != null) VPic(e.img, Modifier.fillMaxSize().then(if (on) Modifier.padding(2.dp).clip(RoundedCornerShape(10.dp)) else Modifier))
            if (e.pct > 0.01 && !e.played) Box(Modifier.align(Alignment.BottomStart).size(150.dp * e.pct.toFloat(), 3.dp).background(Pink))
        }
        Txt((e.number?.let { "$it. " } ?: "") + e.name, q(13, if (on) Pink else hex(0xF2F2F2)), lines = 1)
        Txt(if (on) "Playing" else (if (e.seconds > 0) "${maxOf(1, (e.seconds / 60).roundToInt())}m" else "") + if (e.played) " · Watched" else "", q(11, hex(0xB8B8B8)), lines = 1)
    }
}

@Composable
fun VFace(url: String?, size: Dp) = Box(Modifier.size(size).clip(CircleShape).background(hex(0x26262B)), Alignment.Center) {
    Sym(Icons.Rounded.Person, size.value * 0.5f, DimText)
    if (url != null) VPic(url, Modifier.fillMaxSize())
}

@Composable
fun VCastRow(cast: List<VCast>) = LazyRow(Modifier.fillMaxWidth().height(108.dp), contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    itemsIndexed(cast) { _, p ->
        Column(Modifier.width(96.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
            VFace(p.img, 64.dp)
            Txt(p.name, q(13, hex(0xF2F2F2), TextAlign.Center), lines = 1)
            Txt(p.role ?: "", q(11, hex(0xB8B8B8), TextAlign.Center), lines = 1)
        }
    }
}

/** Films or shows like this one. A tap leaves the player for its page. */
@Composable
fun VSimilarRow(items: List<Item>?, pick: (Item) -> Unit) {
    if (items != null && items.isEmpty()) { Box(Modifier.fillMaxWidth().height(156.dp), Alignment.Center) { Txt("Nothing similar in your library", q(14, MidText)) }; return }
    LazyRow(Modifier.fillMaxWidth().height(156.dp), contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (items == null) items(8) { Skeleton(Modifier.size(88.dp, 132.dp), 10.dp) }
        else items(items, key = { it.id }) { it ->
            Column(Modifier.tap { pick(it) }.width(88.dp), Arrangement.spacedBy(5.dp)) {
                Pic_(Pic.poster(it, 400), Modifier.size(88.dp, 132.dp), 10.dp)
                Txt(it.title, q(12, hex(0xF2F2F2)), lines = 1)
            }
        }
    }
}

// MARK: - The next episode

/** `left`: seconds left, of `total`; null: it waits to be tapped */
@Composable
fun VNextCard(ep: VEp, left: Double?, total: Double, play: () -> Unit, stay: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.width(330.dp).glassPlain(RoundedCornerShape(24.dp), Bg.copy(alpha = 0.55f)).swallow().padding(14.dp), Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(112.dp, 63.dp).clip(RoundedCornerShape(10.dp)).background(hex(0x18181C))) { if (ep.img != null) VPic(ep.img, Modifier.fillMaxSize()) }
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                Txt(if (left != null) "Next episode in ${maxOf(1, ceil(left).toInt())}" else "Next episode", q(13, Pink).copy(fontFeatureSettings = "tnum"), lines = 1)
                Txt(ep.name, q(16, hex(0xF2F2F2)), lines = 2)
                Txt(ep.code, q(12, hex(0xB8B8B8)), lines = 1)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f).tap(action = stay).height(42.dp).background(Color.White.copy(alpha = 0.14f), shape), Alignment.Center) { Txt("Watch credits", q(15, hex(0xF2F2F2)), lines = 1) }
            // fills up as the time runs out
            val done by animateFloatAsState(if (left == null) 1f else (1 - left / maxOf(1.0, total)).toFloat().coerceIn(0f, 1f), tween(500, easing = LinearEasing), label = "left")
            Row(Modifier.weight(1f).tap(action = play).height(42.dp).clip(shape).drawBehind { drawRect(Pink.copy(alpha = if (left == null) 1f else 0.6f)); if (left != null) drawRect(Pink, size = Size(size.width * done, size.height)) }
                .fillMaxHeight(), Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) { Icon("play", 18, Bg); Txt("Play now", q(15, Bg), lines = 1) }
        }
    }
}
