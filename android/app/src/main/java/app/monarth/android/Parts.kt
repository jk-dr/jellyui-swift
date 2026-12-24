package app.monarth.android

import android.content.Context
import android.os.PowerManager
import android.provider.Settings.Global
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow

// What Home, the music pages and Discover share.

// MARK: - What a page holds

/** What a page has loaded, kept while the app runs. Deep in a stack only the top pages are laid out: one that comes back finds its rows
 *  here at once, so it can also go back to its place in them. */
object KeptPages {
    private const val MOST = 30
    private val map = object : LinkedHashMap<String, Any>(16, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Any>) = size > MOST }
    @Suppress("UNCHECKED_CAST") fun <T : Any> get(key: String, make: () -> T): T = map.getOrPut("${Session.server}|${Session.userId}|$key") { make() } as T
}
/** true the first time a page is shown after it was opened, false when it is only laid out again (the pages over it closed) */
@Composable
fun justOpened(): Boolean {
    var seen by rememberSaveable { mutableStateOf(false) }
    val first = remember { !seen }
    LaunchedEffect(Unit) { seen = true }
    return first
}
@Composable fun <T : Any> rememberPage(key: String, make: () -> T): T = remember(key) { KeptPages.get(key, make) }

/** A song or album that changed on the server while its lists are on screen. Send with `tryEmit`. */
object LibraryChanges {
    /** the id of a song deleted from the server's storage */
    val deleted = MutableSharedFlow<String>(extraBufferCapacity = 16)
    /** the new details of a song or album that was edited */
    val edited = MutableSharedFlow<Item>(extraBufferCapacity = 16)
}
@Composable fun OnDeleted(f: suspend (String) -> Unit) { val now by rememberUpdatedState(f); LaunchedEffect(Unit) { LibraryChanges.deleted.collect { now(it) } } }
@Composable fun OnItemEdited(f: suspend (Item) -> Unit) { val now by rememberUpdatedState(f); LaunchedEffect(Unit) { LibraryChanges.edited.collect { now(it) } } }
/** the list with this item's new details in its place */
fun List<Item>.replacing(it: Item): List<Item> = if (none { x -> x.id == it.id }) this else map { x -> if (x.id == it.id) it else x }

/** A key for each row of a list that can hold the same song twice. */
fun rowKeys(l: List<Item>): List<String> { val n = HashMap<String, Int>(); return l.map { val k = n.merge(it.id, 1, Int::plus)!!; if (k == 1) it.id else "${it.id}#$k" } }

/** Runs each time the page can be seen again (its tab chosen, the page over it closed), and the first time. Not when only the full player
 *  was over it: closing that must not deal the rows anew. */
@Composable
fun OnShown(f: () -> Unit) {
    val now by rememberUpdatedState(f); val still = LocalStill.current
    var under by remember { mutableStateOf(false) }
    LaunchedEffect(still) { if (still) under = PlayerModel.covered else { if (!under) now(); under = false } }
}

// MARK: - Sizes

/** the width a page has */
@Composable fun pageWidth(): Dp = LocalConfiguration.current.screenWidthDp.dp
/** a column of songs: the page less its sides, so the next column shows at the edge (never wider than reads well) */
@Composable fun songColumn(): Dp = minOf(pageWidth() - 56.dp, 460.dp)

// MARK: - Movement

/** animations turned off in the phone's settings */
val noMotion: Boolean get() = Global.getFloat(App.ctx.contentResolver, Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
/** battery saver on */
val saving: Boolean get() = (App.ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isPowerSaveMode

/** The time in milliseconds, going on only while `running`, every frame or every `step` ms. Read it where things are drawn. */
@Composable
fun rememberClock(running: Boolean, step: Long = 0): LongState {
    val t = remember { mutableLongStateOf(0L) }
    LaunchedEffect(running) {
        if (!running || noMotion || saving) return@LaunchedEffect
        while (true) { withFrameMillis { t.longValue = it }; if (step > 0) delay(step) }
    }
    return t
}

// MARK: - Headings

/** black behind words that lie on the page or on a picture */
val WordShadow = Shadow(Color.Black, Offset(0f, 2f), 10f)

/** A section heading: Questrial 20, pink, 28 in from the edge; `top` is the room above it. */
@Composable
fun HomeHeader(text: String, top: Dp = 36.dp) = Txt(text, q(20, Pink, shadow = WordShadow), Modifier.padding(start = 28.dp, top = top).fillMaxWidth().heavy())

/** a page's big title */
@Composable
fun BigTitle(text: String) = Txt(text, q(36, Pink, shadow = WordShadow), Modifier.padding(start = 28.dp, end = 28.dp, top = if (LocalRootPage.current) 40.dp else 18.dp).fillMaxWidth().heavy(1.1f))

/** A row of cards that starts 28 in, with 6 above and below. */
@Composable
fun HomeRow(height: Dp, modifier: Modifier = Modifier, gap: Dp = 12.dp, snap: Boolean = false, content: LazyListScope.() -> Unit) =
    Box(modifier.padding(vertical = 6.dp)) { HRow(height, gap, 28.dp, snap, content) }

@Composable fun Gap(h: Dp) = Spacer(Modifier.height(h))

/** what a button with only an icon is called */
fun Modifier.named(label: String): Modifier = semantics { contentDescription = label }

/** A short line that goes away by itself. */
class Said(private val ms: Long = 3000) {
    var text by mutableStateOf("")
        private set
    fun say(t: String) { text = t; App.main { delay(ms); if (text == t) text = "" } }
}
