package app.monarth.android

import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.LocalLibrary
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.ArrowCircleDown
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The phone's margins and the app's own bars. */
object Insets {
    var top by mutableStateOf(28.dp)
    var bottom by mutableStateOf(24.dp)
    /** the MONARTH bar under the status bar, on every page */
    val head = 50.dp
    /** the floating player bar and its gap */
    val mini = 88.dp
    /** the floating tab bar above the system's own */
    val bar = 62.dp
    /** what covers a page's bottom: the tab bar, the system bar */
    val foot: Dp get() = (if (rail) 0.dp else bar) + bottom + 6.dp
    /** a wide window: what the side rail (and a camera in its side) takes, and whether the rail is there in place of the tab bar */
    var left by mutableStateOf(0.dp)
    var right by mutableStateOf(0.dp)
    var rail by mutableStateOf(false)
}

fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RootView() {
    val d = LocalDensity.current
    // (their full height even while a viewer or reader hides them, or the pages underneath would move)
    val st = WindowInsets.statusBarsIgnoringVisibility.getTop(d); val nb = WindowInsets.navigationBarsIgnoringVisibility.getBottom(d)
    val land = LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp && it.screenHeightDp < 500 }
    LaunchedEffect(st, nb, land) { if (!land && st > 0) with(d) { Insets.top = st.toDp(); Insets.bottom = nb.toDp() } }
    LaunchedEffect(Unit) { PlayerModel.restore(); Tour.apply() }
    LaunchedEffect(Net.online) { if (Net.online) SongCache.repairMissing() }
    val glass = rememberGlass()
    Box(Modifier.fillMaxSize().background(Bg)) {
        // (under a film nothing can be seen either)
        val covered = PlayerModel.covered || Nav.play != null
        CompositionLocalProvider(LocalStill provides covered, LocalGlass provides glass) {
            val visited = remember { mutableStateListOf(Nav.tab) }
            LaunchedEffect(Nav.tab) { if (Nav.tab !in visited) visited += Nav.tab }
            // Home, then out of the app: Android's back on a tab's first page
            BackHandler(Nav.tab != RootTab.home && Nav.path.isEmpty()) { Nav.tab = RootTab.home }
            Box(Modifier.fillMaxSize().hazeSource(glass).padding(start = Insets.left, end = Insets.right)) {
                for (t in RootTab.entries) if (t in visited || t == Nav.tab) key(t) {
                    // a tab in the back stays as it was (its place, its open pages) but is not drawn
                    val on = t == Nav.tab
                    CompositionLocalProvider(LocalStill provides (covered || !on)) {
                        Box(Modifier.fillMaxSize().layout { m, c -> val p = m.measure(c); layout(p.width, p.height) { if (on) p.place(0, 0) } }) { TabStack(t) }
                    }
                }
            }
            if (Insets.rail) Rail(Modifier.align(Alignment.CenterStart))
            Column(Modifier.align(Alignment.BottomCenter).padding(start = Insets.left, end = Insets.right, bottom = Insets.bottom + 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (PlayerModel.current != null) Box(Modifier.widthIn(max = 640.dp).padding(bottom = 8.dp)) { MiniPlayer() }
                if (!Insets.rail) TabBar()
            }
        }
        // a field being typed in on the page behind lets go, or its keyboard would stay up over the full screen
        val focus = LocalFocusManager.current
        // (and it is sent away besides: one still on its way up when the field let go stayed there, with nothing to type in)
        val keys = LocalSoftwareKeyboardController.current
        LaunchedEffect(PlayerModel.showFull) { if (PlayerModel.showFull) { focus.clearFocus(); repeat(6) { keys?.hide(); delay(200) } } }
        if (PlayerModel.showFull) NowPlaying()
        NotificationsLayer()
        Over(Nav.photos) { s -> PhotoViewer(s) { Nav.photos = null } }
        Over(Nav.reading) { b -> BookReader(b) { Nav.reading = null } }
        // the film or episode: over everything, faded in
        Over(Nav.play) { r -> key(r.id) { VideoScreen(r) } }
        Editor.target?.let { EditScreen(it) }
        NewPlaylistHost()
        ConfirmHost()
    }
}

/** something over the whole app, faded in and out */
@Composable
private fun <T : Any> Over(v: T?, content: @Composable (T) -> Unit) =
    AnimatedContent(v, transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(250)) }, contentKey = { it != null }, label = "over") { x -> if (x != null) content(x) }

// MARK: - The tab bar

private val tabs = listOf(Triple(RootTab.home, "Home", Icons.Rounded.Home), Triple(RootTab.libraries, "Libraries", Icons.Rounded.VideoLibrary), Triple(RootTab.search, "Search", Icons.Rounded.Search), Triple(RootTab.settings, "Settings", Icons.Rounded.Settings))

@Composable
private fun TabBar() {
    val shape = RoundedCornerShape(31.dp)
    Row(Modifier.padding(horizontal = 20.dp).widthIn(max = if (LocalWide.current == Wide.compact) 480.dp else 420.dp).fillMaxWidth().height(Insets.bar).glass(shape, Bg.copy(alpha = 0.72f)).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        for ((t, name, icon) in tabs) {
            val on = Nav.tab == t
            val c = if (on) Pink else hex(0xDADADA)
            Column(Modifier.weight(1f).fillMaxSize().tap(label = name) { Nav.select(t) }.background(if (on) Color.White.copy(alpha = 0.10f) else Color.Transparent, RoundedCornerShape(27.dp)),
                Arrangement.Center, Alignment.CenterHorizontally) { Sym(icon, 25, c); Txt(name, q(10.5f, c), lines = 1) }
        }
    }
}

/** The tab bar of a wide window: the same four, down the left side, and the library switcher under them. */
@Composable
private fun Rail(modifier: Modifier) {
    val shape = RoundedCornerShape(31.dp)
    Column(modifier.padding(start = Insets.left - RAIL + 12.dp, top = Insets.top + 8.dp, bottom = Insets.bottom + 8.dp).width(84.dp).glass(shape, Bg.copy(alpha = 0.72f)).verticalScroll(rememberScrollState()).padding(4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
        for ((t, name, icon) in tabs) {
            val on = Nav.tab == t
            val c = if (on) Pink else hex(0xDADADA)
            Column(Modifier.fillMaxWidth().height(62.dp).tap(label = name) { Nav.select(t) }.background(if (on) Color.White.copy(alpha = 0.10f) else Color.Transparent, RoundedCornerShape(27.dp)),
                Arrangement.Center, Alignment.CenterHorizontally) { Sym(icon, 25, c); Txt(name, q(10.5f, c), lines = 1) }
        }
        Box(Modifier.padding(vertical = 4.dp).size(44.dp, 1.dp).background(Color.White.copy(alpha = 0.1f)))
        LibrarySwitcher(if (Nav.tab == RootTab.home) RootTab.home else RootTab.libraries, rail = true)
    }
}

// MARK: - One tab: its stack of pages, the header over it

private class Entry(val route: Route, val key: String, val box: ZoomBox?, start: Float) {
    val p = Animatable(start)
    var rect: Rect? = null
    var gone by mutableStateOf(false)
}

@Composable
private fun TabStack(tab: RootTab) {
    val path = Nav.paths.getValue(tab)
    val shown = remember { mutableStateListOf<Entry>().apply { path.forEachIndexed { i, r -> add(Entry(r, "$i|$r", null, 1f)) } } }
    val holder = rememberSaveableStateHolder()
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        snapshotFlow { path.toList() }.collect { want ->
            val live = shown.filter { !it.gone }
            var same = 0
            while (same < want.size && same < live.size && live[same].route == want[same]) same++
            val out = live.drop(same)
            // only the page on top moves away; any under it that go too just go
            out.dropLast(1).forEach { e -> shown.remove(e); holder.removeState(e.key) }
            val swap = want.size > same
            out.lastOrNull()?.let { e ->
                e.gone = true
                if (swap) { shown.remove(e); holder.removeState(e.key) }
                else scope.launch { e.rect = e.box?.rect(); e.p.animateTo(0f, spring(1f, 380f)); shown.remove(e); holder.removeState(e.key) }
            }
            for (i in same until want.size) {
                val e = Entry(want[i], "$i|${want[i]}", Nav.zoomed[want[i]], if (i == want.lastIndex && !(swap && out.isNotEmpty())) 0f else 1f)
                e.rect = e.box?.rect()
                shown += e
                if (e.p.value < 1f) scope.launch { e.p.animateTo(1f, spring(0.92f, 320f)) }
            }
        }
    }
    val top = shown.lastOrNull { !it.gone }
    PredictiveBackHandler(tab == Nav.tab && top != null) { progress ->
        val e = top ?: return@PredictiveBackHandler
        try { progress.collect { b -> e.p.snapTo(1f - 0.22f * b.progress) }; Nav.back() }
        catch (c: CancellationException) { scope.launch { e.p.animateTo(1f, tween(180)) }; throw c }
    }
    // Settings in a wide window: its list stays on the left, its pages open beside it
    val panes = tab == RootTab.settings && LocalWide.current == Wide.expanded
    val (listW, gap) = split(0.36f, 320.dp, 400.dp); val all = pageWidth()
    fun beside(e: Entry) = panes && e.route.ofSettings
    val bare by remember { derivedStateOf { shown.none { it.route.ofSettings && !it.gone && it.p.value >= 1f } } }
    Box(Modifier.fillMaxSize()) {
        // the first page, then the pushed ones; only the top two are kept laid out, deeper ones keep their state
        val under = shown.size - 1
        Layer(if (panes) shown.firstOrNull { !beside(it) } else shown.getOrNull(0), under < 1) { holder.SaveableStateProvider("root") { CompositionLocalProvider(LocalRootPage provides true, LocalCloseOnPull provides null) {
            Box(if (panes) Modifier.width(listW).fillMaxHeight() else Modifier.fillMaxSize()) { CompositionLocalProvider(LocalPageWidth provides if (panes) listW else LocalPageWidth.current) { TabRoot(tab) } }
            // nothing chosen yet: the first of them
            if (panes && bare) Box(Modifier.padding(start = listW + gap).fillMaxSize()) { CompositionLocalProvider(LocalPageWidth provides all - listW - gap) { SettingsPageScreen(SettingsPage.account) } }
        } } }
        shown.forEachIndexed { i, e ->
            if (i >= shown.size - 2 || !e.p.isRunning && i >= shown.size - 2) key(e.key) {
                Box(Modifier.fillMaxSize().padding(start = if (beside(e)) listW + gap else 0.dp)) { PageMove(e) { Layer(shown.getOrNull(i + 1), i == under) { holder.SaveableStateProvider(e.key) {
                    CompositionLocalProvider(LocalPageWidth provides if (beside(e)) all - listW - gap else LocalPageWidth.current, LocalRootPage provides false, LocalCloseOnPull provides if (e.box != null) ({ if (path.lastOrNull() == e.route) Nav.back() }) else null) {
                        Box(Modifier.fillMaxSize().background(Bg)) { Destination(e.route) }
                    }
                } } } }
            }
        }
        TabHeader(tab)
    }
}

/** a page with another over it: it moves aside a little and dims, and its animations stop once it is covered */
@Composable
private fun Layer(over: Entry?, top: Boolean, content: @Composable () -> Unit) {
    val covered = over != null && !over.gone && over.p.value >= 1f
    CompositionLocalProvider(LocalStill provides (LocalStill.current || covered)) {
        Box(Modifier.fillMaxSize().layout { m, c -> val p = m.measure(c); layout(p.width, p.height) { if (!covered) p.place(0, 0) } }
            .graphicsLayer { if (over != null && over.box == null) translationX = -size.width * 0.28f * over.p.value }) {
            content()
            if (over != null) Box(Modifier.fillMaxSize().graphicsLayer { alpha = 0.45f * over.p.value }.background(Color.Black))
        }
    }
}

/** A page coming in: out of its tile (scaled and cut to it), or from the right. */
@Composable
private fun PageMove(e: Entry, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().graphicsLayer {
        val t = e.p.value; val r = e.rect
        if (t >= 0.9995f) return@graphicsLayer
        if (e.box == null) { translationX = size.width * (1 - t); return@graphicsLayer }
        transformOrigin = TransformOrigin(0f, 0f)
        if (r == null) { alpha = t.coerceIn(0f, 1f); val s = lerp(0.9f, 1f, t); scaleX = s; scaleY = s; translationX = size.width * (1 - s) / 2; translationY = size.height * (1 - s) / 2; return@graphicsLayer }
        val s = lerp(r.width / size.width, 1f, t)
        scaleX = s; scaleY = s
        translationX = lerp(r.left - Insets.left.toPx(), 0f, t); translationY = lerp(r.top, 0f, t)
        alpha = (t / 0.22f).coerceIn(0f, 1f)
        val h = lerp(r.height, size.height, t) / s; val rad = lerp(e.box.radius * density, 28f * density, t.coerceIn(0f, 1f)) / s
        clip = true
        shape = object : Shape { override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: androidx.compose.ui.unit.Density) =
            Outline.Rounded(androidx.compose.ui.geometry.RoundRect(0f, 0f, size.width, h, androidx.compose.ui.geometry.CornerRadius(rad))) }
    }) { content() }
}

@Composable
private fun TabRoot(tab: RootTab) = when (tab) {
    RootTab.home -> HomeScreen(); RootTab.libraries -> LibraryRoot(); RootTab.search -> SearchScreen(); RootTab.settings -> SettingsScreen()
}

@Composable
private fun Destination(route: Route) = when (route) {
    is Route.Movie -> DetailScreen(route.id, false)
    is Route.Show -> DetailScreen(route.id, true)
    is Route.Album -> ListScreen(route.id, ListKind.album)
    is Route.Playlist -> ListScreen(route.id, ListKind.playlist)
    is Route.Artist -> ArtistScreen(route.id)
    is Route.Genre -> CollectionScreen(route.id, false)
    is Route.Service -> CollectionScreen(route.id, true)
    is Route.Photos -> key(route.id) { OtherLibrary(route.id) }
    is Route.Book -> key(route.id) { BookScreen(route.id) }
    Route.Settings -> SettingsScreen()
    is Route.SettingsPage -> SettingsPageScreen(route.page)
    is Route.Server -> ServerScreen(route.page, route.id)
    is Route.DiscoverArtist -> DiscoverArtistScreen(route.id)
    is Route.DiscoverAlbum -> DiscoverAlbumScreen(route.id)
    is Route.Discover -> if (route.kind == "music") MusicDiscoverScreen() else DiscoverScreen(route.kind)
    is Route.Library -> LibraryPage(route.lib)
}

/** The Libraries tab: the library last chosen. Each stays mounted once visited, so switching back keeps its place. */
@Composable
fun LibraryRoot() {
    val open = if (Nav.other == null) Nav.lib else null
    val visited = remember { mutableStateListOf<Lib>() }
    LaunchedEffect(open) { if (open != null && open !in visited) visited += open }
    // the last one with no section of its own is kept too
    var lastOther by remember { mutableStateOf(Nav.other) }
    LaunchedEffect(Nav.other) { Nav.other?.let { lastOther = it } }
    LaunchedEffect(Unit) {
        // the library left open last time may be gone, or belong to another account
        val all = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { otherLibraries() }
        if (all.isNotEmpty() && Nav.other != null && all.none { it.id == Nav.other }) { Nav.other = null; lastOther = null }
    }
    Box(Modifier.fillMaxSize()) {
        (Nav.other ?: lastOther)?.let { id -> key(id) {
            val on = Nav.other != null
            // (these pages bring their own room at the top)
            CompositionLocalProvider(LocalStill provides (LocalStill.current || !on), LocalRootPage provides false) {
                Box(Modifier.fillMaxSize().layout { m, c -> val p = m.measure(c); layout(p.width, p.height) { if (on) p.place(0, 0) } }) { OtherLibrary(id) }
            }
        } }
        for (l in Lib.entries) if (l in visited || l == open) key(l) {
            val on = l == open
            CompositionLocalProvider(LocalStill provides (LocalStill.current || !on)) {
                Box(Modifier.fillMaxSize().layout { m, c -> val p = m.measure(c); layout(p.width, p.height) { if (on) p.place(0, 0) } }) { LibraryPage(l) }
            }
        }
    }
}

@Composable
fun LibraryPage(l: Lib) = when (l) { Lib.movies -> LibraryListScreen(true); Lib.shows -> LibraryListScreen(false); Lib.music -> MusicScreen(); Lib.live -> LiveScreen(); Lib.downloads -> DownloadsScreen() }

// MARK: - The header: back, the mark, the library switcher, the bell

@Composable
private fun TabHeader(tab: RootTab) {
    val path = Nav.paths.getValue(tab)
    val last = path.lastOrNull()
    // a library's own page is a place, not a step: no back button
    val pushed = last != null && last !is Route.Library &&
        !(Insets.rail && tab == RootTab.settings && path.size == 1 && last.ofSettings) // (its list is beside it)
    val tint = last?.let { Nav.tints[it] }
    Box(Modifier.fillMaxWidth().height(Insets.top + Insets.head).clipToBounds().background(Bg).pointerInput(Unit) { awaitEachGesture { awaitPointerEvent(PointerEventPass.Final).changes.forEach { it.consume() } } }) {
        if (tint != null) { PageTint(tint); Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Bg, Bg.copy(alpha = 0f))))) }
        Box(Modifier.padding(top = Insets.top).fillMaxSize()) {
            Row(Modifier.fillMaxSize().padding(start = if (pushed) 12.dp else 20.dp, end = 12.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                AnimatedVisibility(pushed, enter = fadeIn(tween(200)) + expandHorizontally(tween(200)), exit = fadeOut(tween(200)) + shrinkHorizontally(tween(200))) {
                    Box(Modifier.tap(label = "Back") { Nav.back() }.size(36.dp).background(hex(0x1A1A1C), CircleShape).border(1.dp, hex(0x2A2A2D), CircleShape), Alignment.Center) { Icon("back", 18, Pink) }
                }
                Image(painterResource(R.drawable.logo), "Monarth", Modifier.size(32.dp))
                Spacer(Modifier.weight(1f))
                BellButton()
            }
            if (!Insets.rail && (tab == RootTab.home || tab == RootTab.libraries)) Box(Modifier.align(Alignment.Center).padding(horizontal = if (pushed) 84.dp else 60.dp)) { LibrarySwitcher(tab) }
        }
    }
}

/** the colour wash of a page (its genre's colour), from the top down */
@Composable
fun PageTint(color: Color) = Box(Modifier.fillMaxWidth().layout { m, c -> val h = (LocalConfigHeight * density).toInt(); val p = m.measure(c.copy(minHeight = h, maxHeight = h)); layout(p.width, 0) { p.place(0, 0) } }
    .background(Brush.verticalGradient(listOf(color.copy(alpha = 0.75f), color.copy(alpha = 0.3f), Color.Transparent))))
private val LocalConfigHeight: Float get() = App.ctx.resources.configuration.screenHeightDp * 0.75f

val Lib.icon: ImageVector get() = when (this) { Lib.shows -> Icons.Rounded.SmartDisplay; Lib.movies -> Icons.Rounded.Movie; Lib.music -> Icons.Rounded.MusicNote; Lib.live -> Icons.Rounded.LiveTv; Lib.downloads -> Icons.Rounded.ArrowCircleDown }
fun libSymbol(kind: String?): ImageVector = when (kind) { "books" -> Icons.Rounded.MenuBook; "homevideos", "photos" -> Icons.Rounded.PhotoLibrary; "movies" -> Icons.Rounded.Movie; "tvshows" -> Icons.Rounded.SmartDisplay; "music" -> Icons.Rounded.MusicNote; "livetv" -> Icons.Rounded.LiveTv; else -> Icons.Rounded.Folder }

/** the server's libraries with no section of their own (home videos, books, photos…) */
fun otherLibraries(): List<Item> = (Mem.stale<List<Item>>("views") ?: emptyList()).filter { it.collectionType !in listOf("movies", "tvshows", "music", "livetv", "playlists") }

/** The page's place in the middle of the header: a menu that switches library. */
@Composable
private fun LibrarySwitcher(tab: RootTab, rail: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    var others by remember { mutableStateOf(emptyList<Item>()) }
    LaunchedEffect(Unit) {
        others = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { otherLibraries() }
        if (others.isEmpty()) attempt { Api.views() }?.let { Mem.set("views", it); others = otherLibraries() }
    }
    val path = Nav.paths.getValue(tab)
    val other = if (tab == RootTab.libraries) others.firstOrNull { it.id == Nav.other } else null
    val lib = if (tab == RootTab.libraries) Nav.lib else (path.lastOrNull { it is Route.Library } as? Route.Library)?.lib
    val home = tab == RootTab.home && lib == null
    // the menu hangs under the middle of the title (a menu by itself starts at its left edge), a little below it
    var title by remember { mutableStateOf(0) }
    val d = LocalDensity.current
    val wide = (240.dp * d.fontScale).coerceIn(240.dp, 280.dp)
    Box(Modifier.onSizeChanged { title = it.width }) {
        if (rail) Column(Modifier.fillMaxWidth().height(70.dp).tap(label = "Choose a library") { open = true }.padding(horizontal = 4.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Sym(if (other != null) libSymbol(other.collectionType) else lib?.icon ?: Icons.Rounded.VideoLibrary, 23, Pink)
            Txt(if (home) "Browse" else other?.title ?: lib?.title ?: "Library", q(10.5f, Pink), Modifier.padding(top = 1.dp), 1)
            Sym(Icons.Rounded.KeyboardArrowDown, 15, Pink.copy(alpha = 0.7f))
        } else Row(Modifier.tap { open = true }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Txt(other?.title ?: lib?.title ?: "Home", q(19, Pink), Modifier.weight(1f, false).heavy(0.6f), 1)
            Sym(Icons.Rounded.KeyboardArrowDown, 16, Pink.copy(alpha = 0.7f))
        }
        Menu(open, { open = false }, if (rail) Modifier else Modifier.width(wide), if (rail) DpOffset.Zero else DpOffset((with(d) { title.toDp() } - wide) / 2, 8.dp)) {
            MenuItem("Home", Icons.Rounded.Home, home) { open = false; Nav.paths.getValue(RootTab.home).clear(); Nav.tab = RootTab.home }
            for (l in Lib.entries) if (l != Lib.downloads) MenuItem(l.title, l.icon, other == null && l == lib) { open = false; Nav.root(l) }
            for (v in others) MenuItem(v.title, libSymbol(v.collectionType), v.id == other?.id) { open = false; Nav.other(v.id) }
        }
    }
}

// MARK: - Page scaffolding

/** A scrolling page that starts under the header; its rows are lazy (`item { }`, `items(...)`). Pull down to reload, or, on a page
 *  that grew out of a tile, to close it. */
@Composable
fun Page(refresh: (suspend () -> Unit)? = null, bg: Color = Bg, state: LazyListState = rememberLazyListState(), content: LazyListScope.() -> Unit) {
    val root = LocalRootPage.current
    val close = rememberUpdatedState(LocalCloseOnPull.current)
    val again = rememberUpdatedState(refresh)
    val h = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val d = LocalDensity.current
    val pull = remember { Animatable(0f) }
    var refreshing by remember { mutableStateOf(false) }
    val line = with(d) { 72.dp.toPx() }; val shut = with(d) { 56.dp.toPx() }
    val conn = remember {
        object : NestedScrollConnection {
            var raw = 0f; var closed = false
            fun to(v: Float) {
                // (from the finger, not from where the page is drawn: that is a moment behind, and a quick pull was over before it)
                val was = raw * 0.55f
                raw = v.coerceAtLeast(0f)
                val now = raw * 0.55f // heavier than the finger, like the end of any list
                scope.launch { pull.snapTo(now) }
                val c = close.value
                if (c != null) { if (!closed && was < shut && now >= shut) { closed = true; h.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate); c() } }
                else if (again.value != null && !refreshing && was < line && now >= line) h.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
            }
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || raw <= 0f || available.y >= 0f) return Offset.Zero
                val use = maxOf(available.y, -raw); to(raw + use); return Offset(0f, use)
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y <= 0f || (close.value == null && again.value == null)) return Offset.Zero
                to(raw + available.y); return Offset(0f, available.y)
            }
            override suspend fun onPreFling(available: Velocity): Velocity {
                if (raw <= 0f) return Velocity.Zero
                val f = again.value
                if (close.value == null && f != null && !refreshing && raw * 0.55f >= line) {
                    h.performHapticFeedback(HapticFeedbackType.Confirm)
                    refreshing = true
                    // its own job, so a redraw of the page can't cancel the reload half way
                    App.main { val t = System.currentTimeMillis(); f(); delay((600 - (System.currentTimeMillis() - t)).coerceAtLeast(0)); refreshing = false }
                }
                raw = 0f; closed = false
                scope.launch { pull.animateTo(0f, spring(1f, 300f)) }
                return available
            }
        }
    }
    val room = remember { Animatable(0f) }
    LaunchedEffect(refreshing) { room.animateTo(if (refreshing) 38f else 0f, tween(250, easing = FastOutSlowInEasing)) }
    Box(Modifier.fillMaxSize().background(bg).nestedScroll(conn)) {
        LazyColumn(Modifier.fillMaxSize().graphicsLayer { translationY = pull.value }, state,
            PaddingValues(top = Insets.top + Insets.head + if (root) 4.dp else 0.dp, bottom = Insets.foot + 16.dp + if (PlayerModel.current != null) Insets.mini else 0.dp)) {
            item(key = "refresh-room") { Spacer(Modifier.height(room.value.dp)) }
            content()
        }
        if (refresh != null && close.value == null) PullSpinner({ if (refreshing) 1f else (pull.value / line).coerceIn(0f, 1f) }, refreshing, Modifier.align(Alignment.TopCenter).padding(top = Insets.top + Insets.head + 10.dp))
    }
}

/** The pull-to-refresh mark: an arc that grows as the page is pulled, then turns while the page reloads. */
@Composable
fun PullSpinner(progress: () -> Float, spinning: Boolean, modifier: Modifier = Modifier) {
    val turn = if (spinning) rememberInfiniteTransition(label = "spin").animateFloat(-90f, 270f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "t").value else -90f
    Canvas(modifier.size(18.dp)) {
        val p = progress(); if (p <= 0.05f && !spinning) return@Canvas
        drawArc(Color.White.copy(alpha = (if (p >= 1f || spinning) 0.55f else 0.3f) * if (spinning) 1f else minOf(1f, p * 1.5f)), turn, 360f * if (spinning) 0.7f else maxOf(0.02f, p * 0.8f), false, style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round))
    }
}
