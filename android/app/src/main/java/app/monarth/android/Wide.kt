package app.monarth.android

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowMetricsCalculator

// Tablets, unfolded phones and split screens. The iPhone app has none of this: a phone never sees any of it.

/** How much room the window has, now: `compact` is a phone (or a narrow part of a split screen), `medium` from 600 dp, `expanded` from 840. */
enum class Wide { compact, medium, expanded;
    companion object { fun of(width: Dp) = if (width < 600.dp) compact else if (width < 840.dp) medium else expanded }
}
val LocalWide = compositionLocalOf { Wide.compact }
/** the width a page (or its part of a page in two parts) has; see pageWidth() */
val LocalPageWidth = compositionLocalOf { Dp.Unspecified }

/** The window's fold, in dp from the window's top left corner. `across`: it runs from left to right. `half`: half open. `parts`: it parts
 *  the window in two (half open, or a real gap): nothing important may lie over it. */
@Immutable
data class Fold(val left: Dp, val top: Dp, val right: Dp, val bottom: Dp, val across: Boolean, val half: Boolean, val parts: Boolean) {
    /** standing like a laptop: the picture above the fold, what is touched below it */
    val table get() = half && across
    /** held like a book: one thing on each side */
    val book get() = parts && !across
}
/** null on everything that does not fold, and while it is folded shut */
val LocalFold = compositionLocalOf<Fold?> { null }

/** what the side rail takes of an expanded window */
val RAIL = 104.dp
/** the widest a page's text gets, and a form's */
val TEXT = 680.dp
/** a tile's width with its gap, from which a wide page counts its columns */
val TILE_STEP = 136.dp

/** a phone's own screen: under 600 dp at its narrowest, whichever way it is held and however the window is split */
fun isPhone(a: Activity): Boolean {
    val b = WindowMetricsCalculator.getOrCreate().computeMaximumWindowMetrics(a).bounds
    return minOf(b.width(), b.height()) < 600 * a.resources.displayMetrics.density
}
/** The app is upright on a phone, like on the iPhone, and turns freely on anything larger. (The film and photo viewers turn a phone themselves.) */
fun upright(a: Activity) { a.requestedOrientation = if (isPhone(a)) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }

/** Works out the room and the fold for everything inside, again whenever the window changes. */
@Composable
fun WideRoot(activity: ComponentActivity, content: @Composable () -> Unit) {
    val c = LocalConfiguration.current; val px = LocalWindowInfo.current.containerSize.width; val d = LocalDensity.current
    val phone = remember(c) { isPhone(activity) }
    LaunchedEffect(phone) { if (Nav.play == null && Nav.photos == null) upright(activity) }
    // a phone on its side (under a film) is as wide as a tablet: its pages stay as they were. So does everything while the film is in its small window
    val was = remember { arrayOf(Wide.compact to Dp.Unspecified) }
    val now = if (activity.isInPictureInPictureMode) was[0] else if (phone) Wide.compact to Dp.Unspecified else with(d) { px.toDp() }.let { Wide.of(it) to it }
    SideEffect { was[0] = now }
    val (wide, width) = now
    val feature by produceState<FoldingFeature?>(null, activity) {
        WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity).collect { i -> value = i.displayFeatures.firstNotNullOfOrNull { it as? FoldingFeature } }
    }
    val fold = remember(feature, d, c) {
        feature?.let { f -> with(d) { Fold(f.bounds.left.toDp(), f.bounds.top.toDp(), f.bounds.right.toDp(), f.bounds.bottom.toDp(), f.orientation == FoldingFeature.Orientation.HORIZONTAL, f.state == FoldingFeature.State.HALF_OPENED, f.isSeparating) } }
            ?: Tour.fold?.let { t -> val w = c.screenWidthDp.dp; val h = c.screenHeightDp.dp; if (t == "table") Fold(0.dp, h / 2, w, h / 2, true, true, true) else Fold(w / 2, 0.dp, w / 2, h, false, true, true) }
    }
    // the rail beside the pages, and a camera in the window's side
    val cut = WindowInsets.displayCutout; val dir = LocalLayoutDirection.current
    val left = if (wide == Wide.compact) 0.dp else with(d) { cut.getLeft(this, dir).toDp() } + if (wide == Wide.expanded) RAIL else 0.dp
    val right = if (wide == Wide.compact) 0.dp else with(d) { cut.getRight(this, dir).toDp() }
    // (written before anything inside reads them, so no frame has the old ones)
    if (Insets.left != left) Insets.left = left
    if (Insets.right != right) Insets.right = right
    if (Insets.rail != (wide == Wide.expanded)) Insets.rail = wide == Wide.expanded
    CompositionLocalProvider(LocalWide provides wide, LocalFold provides fold, LocalPageWidth provides if (wide == Wide.compact) Dp.Unspecified else width - left - right, content = content)
}

// MARK: - What pages use

/** at most this wide, from the left (nothing on a phone) */
@Composable fun Modifier.atMost(max: Dp): Modifier = if (LocalWide.current == Wide.compact) this else widthIn(max = max)
/** at most this wide, in the middle (nothing on a phone) */
@Composable fun Modifier.limited(max: Dp = TEXT): Modifier = if (LocalWide.current == Wide.compact) this else fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = max).fillMaxWidth()

/** rows of words (episodes, downloads) stand two beside each other where each has a phone's width */
@Composable fun rowsAcross(): Int = if (LocalWide.current != Wide.compact && pageWidth() >= 700.dp) 2 else 1
/** `n` rows side by side, one alone keeping its half */
@Composable
fun <T> SideBySide(row: List<T>, n: Int, key: (T) -> Any, content: @Composable (T) -> Unit) = Row {
    for (x in row) androidx.compose.runtime.key(key(x)) { Box(Modifier.weight(1f)) { content(x) } }
    repeat(n - row.size) { Spacer(Modifier.weight(1f)) }
}

/** Keeps the tile at the top of the page there when the number of tiles in a row changes. `first`: how many of the list's items come before
 *  the first row of tiles. */
@Composable
fun KeepPlace(state: LazyListState, across: Int, first: Int) {
    val was = rememberSaveable { intArrayOf(across) }
    SideEffect {
        val old = was[0]; if (old == across) return@SideEffect
        was[0] = across
        val row = state.firstVisibleItemIndex - first
        if (row > 0) state.requestScrollToItem(first + row * old / across)
    }
}

/** opens a page of Settings: beside the list where there is room, in place of the one there */
fun Nav.settings(p: SettingsPage) = beside(Route.SettingsPage(p))
fun Nav.beside(r: Route) { if (Insets.rail && tab == RootTab.settings && path.lastOrNull() != r && path.all { it.ofSettings }) { path.clear(); path.add(r) } else go(r) }

/** Where a page in two parts is parted: the left part's width and the gap after it, at the fold where one parts the window. */
@Composable
fun split(part: Float = 0.4f, min: Dp = 300.dp, max: Dp = 420.dp): Pair<Dp, Dp> {
    val w = pageWidth(); val f = LocalFold.current
    if (f != null && f.book && f.left - Insets.left >= 260.dp) return (f.left - Insets.left) to (f.right - f.left)
    return (w * part).coerceIn(min, max) to 0.dp
}

/** A page in two parts where the window is expanded: `side` (a cover and its buttons) stays on the left while `content` (a Page) scrolls on
 *  the right. Elsewhere only `content`, which keeps its place when the window changes. */
@Composable
fun Panes(bg: Color = Bg, side: @Composable ColumnScope.() -> Unit, content: @Composable () -> Unit) {
    val two = LocalWide.current == Wide.expanded
    val all = pageWidth(); val (left, gap) = if (two) split() else 0.dp to 0.dp
    Row(if (two) Modifier.fillMaxSize().background(bg) else Modifier.fillMaxSize()) {
        if (two) CompositionLocalProvider(LocalPageWidth provides left) {
            Column(Modifier.width(left).fillMaxHeight().verticalScroll(rememberScrollState()).padding(top = Insets.top + Insets.head, bottom = Insets.foot + 16.dp + if (PlayerModel.current != null) Insets.mini else 0.dp), content = side)
        }
        Box(Modifier.padding(start = gap).weight(1f).fillMaxHeight()) { CompositionLocalProvider(LocalPageWidth provides if (two) all - left - gap else LocalPageWidth.current, content = content) }
    }
}
