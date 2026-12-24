package app.monarth.android

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MusicVideo
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos

private val coverType = mapOf("movies" to "Movie", "tvshows" to "Series", "music" to "MusicAlbum", "homevideos" to "Photo,Video", "photos" to "Photo,Video")

/** one picture of a library tile: a film's or show's scene and title logo, or an album's cover */
@Serializable data class LibPick(val scene: String? = null, val logo: String? = null, val poster: String? = null)
/** `picks`: the slowly changing mix: newest first, then favourites, most played and random titles in turn */
@Serializable data class LibCover(val img: String? = null, val picks: List<LibPick>? = null, val at: Long = 0)

/** What Home shows, and how it is fetched. */
private class HomeModel {
    var ready by mutableStateOf(false) // what was saved has been read
    var views by mutableStateOf<List<Item>>(emptyList())
    var home by mutableStateOf<HomeData?>(null)
    var resume by mutableStateOf<List<Item>>(emptyList())
    var covers by mutableStateOf<Map<String, LibCover>>(emptyMap())
    var loaded by mutableStateOf(false)
    var libsFailed by mutableStateOf(false)
    private var at = 0L
    private var job: Job? = null
    val libs: List<Item> get() = views.filter { !it.collectionType.isNullOrEmpty() && it.collectionType != "playlists" && it.collectionType != "boxsets" }

    /** asked again when what is shown is over a minute old */
    fun refreshOld() {
        if (job?.isActive == true || loaded && System.currentTimeMillis() - at < 60_000) return
        job = App.main { if (!ready) readSaved(); load(false) }
    }

    private suspend fun readSaved() {
        withContext(Dispatchers.IO) {
            val v = Mem.stale<List<Item>>("views") ?: emptyList(); val h = Mem.stale<HomeData>("home") ?: Api.saved<HomeData>("/JellyUI/Home")
            val r = Mem.stale<List<Item>>("resume") ?: emptyList(); val c = Mem.stale<Map<String, LibCover>>("libcovers") ?: emptyMap()
            withContext(Dispatchers.Main) { views = v; home = h; resume = r; covers = c }
        }
        ready = true
    }

    suspend fun load(force: Boolean): Unit = coroutineScope {
        at = System.currentTimeMillis()
        if (force) Mem.clear()
        val v = async { attempt { Api.views() } }; val hm = async { Plugin.home() }; val rs = async { attempt { Api.resume() } }
        val got = v.await()
        Nav.settled()
        if (got != null) { views = got; Mem.set("views", got) }
        libsFailed = got == null
        hm.await()?.let { Nav.settled(); home = it; Mem.set("home", it) }
        rs.await()?.let { Nav.settled(); val l = it.distinctBy { x -> x.id }; resume = l; Mem.set("resume", l) }
        loaded = true
        // each library: a clean cover (its newest title's artwork), and for films, shows and music the changing mix of pictures
        // (kept 10 minutes, then picked again)
        val old = covers
        val out = old + libs.map { l -> async { l.id to cover(l, old[l.id], force) } }.awaitAll()
        Nav.settled()
        covers = out
        Mem.set("libcovers", out)
    }

    private suspend fun cover(v: Item, old: LibCover?, force: Boolean): LibCover = coroutineScope {
        val ct = v.collectionType ?: ""
        val type = coverType[ct] ?: return@coroutineScope LibCover()
        if (!force && old?.picks != null && System.currentTimeMillis() - old.at < 600_000) return@coroutineScope old
        val p = async { picks(v.id, ct) }
        val newest = async { attempt { Api.items(mapOf("ParentId" to v.id, "Recursive" to true, "Limit" to 1, "IncludeItemTypes" to type, "ImageTypes" to "Primary", "SortBy" to "DateCreated", "SortOrder" to "Descending", "EnableImageTypes" to "Primary", "ImageTypeLimit" to 1)) } }
        val got = p.await(); val img = newest.await()?.firstOrNull()?.let { Pic.poster(it, 450) }
        // nothing came (no connection): the tile keeps what it has
        if (got.isEmpty() && img == null && old != null) return@coroutineScope old
        // the pictures that show first are loaded before they take the old ones' place, so the tile doesn't go grey in between
        withTimeoutOrNull(4000) { (if (ct == "music") got.mapNotNull { it.poster } else got.take(1).flatMap { listOfNotNull(it.scene ?: it.poster, it.logo) }).map { u -> async { ImageStore.load(u) } }.awaitAll() }
        LibCover(got.firstOrNull()?.let { it.scene ?: it.poster } ?: img, got.ifEmpty { null }, System.currentTimeMillis())
    }

    /** The mix for a library tile: the newest title, then favourites, most played, the second newest and random titles in turn, without
     *  repeats. Films and shows need a backdrop (with their logo when they have one); music albums a cover. */
    private suspend fun picks(lib: String, ct: String): List<LibPick> = coroutineScope {
        val music = ct == "music"
        if (!music && ct != "movies" && ct != "tvshows") return@coroutineScope emptyList()
        val base = mapOf("ParentId" to lib, "Recursive" to true, "IncludeItemTypes" to if (music) "MusicAlbum" else if (ct == "movies") "Movie" else "Series", "ImageTypes" to if (music) "Primary" else "Backdrop",
            "EnableImageTypes" to if (music) "Primary" else "Primary,Backdrop,Logo", "ImageTypeLimit" to 1)
        fun ask(vararg q: Pair<String, Any?>) = async { attempt { Api.items(base + q) } ?: emptyList() }
        val newest = ask("SortBy" to "DateCreated", "SortOrder" to "Descending", "Limit" to 2)
        val favs = ask("Filters" to "IsFavorite", "SortBy" to "Random", "Limit" to if (music) 4 else 3)
        val played = ask("Filters" to "IsPlayed", "SortBy" to "PlayCount,DatePlayed", "SortOrder" to "Descending", "Limit" to if (music) 4 else 2)
        val random = ask("SortBy" to "Random", "Limit" to if (music) 14 else 8)
        val n = newest.await(); val groups = listOf(favs.await(), played.await(), n.drop(1), random.await())
        val want = if (music) 14 else 8
        val list = n.take(1).toMutableList(); val seen = list.map { it.id }.toMutableSet()
        var i = 0
        while (list.size < want && groups.any { i < it.size }) {
            for (g in groups) if (i < g.size && list.size < want && seen.add(g[i].id)) list += g[i]
            i++
        }
        list.map { t ->
            if (music) return@map LibPick(poster = Pic.poster(t, 240))
            val scene = t.backdropImageTags?.firstOrNull()?.let { Api.url("/Items/${t.id}/Images/Backdrop", mapOf("maxHeight" to 720, "quality" to 85, "tag" to it)) }
            val logo = t.imageTag("Logo")?.let { Api.url("/Items/${t.id}/Images/Logo", mapOf("maxWidth" to 480, "quality" to 90, "tag" to it)) }
            LibPick(scene, if (scene == null) null else logo, Pic.poster(t, 450))
        }
    }
}

/** The home page: the streaming services, libraries, genres, then continue watching. */
@Composable
fun HomeScreen() {
    val m = rememberPage("home") { HomeModel() }
    val w = pageWidth()
    val cw = minOf(w - 56.dp, 460.dp)
    val h = m.home
    OnShown { m.refreshOld() }
    // back from a film: what is left to watch has changed
    var played by remember { mutableStateOf(false) }
    LaunchedEffect(Nav.play) { if (Nav.play != null) played = true else if (played) { played = false; App.main { m.load(true) } } }

    Page(refresh = { m.load(true) }) {
        if (!m.ready) return@Page // a moment, while what was saved is read
        // the streaming services first, with no heading: only the logos
        val streaming = (h?.services ?: emptyList()).filter { it.kind == "provider" }.distinctBy { it.id }
        if (h?.ready == true && streaming.isNotEmpty()) item("services") {
            HomeRow(72.dp, Modifier.padding(top = 10.dp).offline { false }) { items(streaming, { it.id }) { ServiceLogo(it) } }
        } else if (h == null && !m.loaded) item("services-wait") { Box(Modifier.padding(top = 10.dp, bottom = 6.dp)) { HRowSkeleton(72.dp, 72.dp, 28.dp) } }

        // requests waiting for approval are in the notifications (the bell), not here
        if (Settings.homeLibraries) {
            item("libs-head") { HomeHeader("Libraries", 26.dp) }
            item("libs") {
                val libs = m.libs
                if (libs.isEmpty() && (!m.loaded || m.libsFailed)) LoadGate(m.libsFailed, { m.load(true) }) {
                    Column(Modifier.padding(horizontal = 28.dp).padding(top = 12.dp), Arrangement.spacedBy(10.dp)) {
                        repeat(2) { Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { repeat(2) { Skeleton(Modifier.weight(1f).height(TILE_H)) } } }
                    }
                } else if (libs.isEmpty()) Txt("No libraries yet.", q(16, DimText, TextAlign.Center), Modifier.fillMaxWidth().padding(top = 30.dp))
                else LibraryGrid(libs, m.covers, w - 56.dp, Modifier.padding(horizontal = 28.dp).padding(top = 12.dp))
            }
        }

        if (Settings.homeGenres) {
            val g = (h?.genres ?: emptyList()).distinctBy { it.id }
            if (h == null && !m.loaded) item("genres-wait") { Column { HomeHeader("Genres"); Box(Modifier.padding(vertical = 6.dp)) { HRowSkeleton(112.dp, 210.dp, 28.dp, 10.dp) } } }
            else if (h?.ready == true && g.isNotEmpty()) {
                item("genres-head") { HomeHeader("Genres") }
                item("genres") { HomeRow(112.dp, Modifier.offline { false }, 10.dp) { items(g, { it.id }) { GenreTile(it) } } }
            }
        }

        if (Settings.homeContinue && m.resume.isNotEmpty()) {
            item("continue-head") { HomeHeader("Continue Watching") }
            item("continue") { HomeRow(cw * 0.5625f, snap = true) { items(m.resume, { it.id }) { c -> Box(Modifier.animateItem().offline { Local.has(c) }) { ContinueCard(c, cw) } } } }
        }

        // Trending, Popular Movies and Popular Series live on Search, not here

        if (h != null && h.ready != true && h.seerr == false) item("no-seerr") {
            Box(Modifier.padding(horizontal = 12.dp)) { Note("Seerr is not set up in the On-Demand plugin, so services, genres and trending are unavailable.") }
        }
    }
}

// MARK: - The libraries

private val TILE_H = 96.dp

/** The libraries two to a row (MOVIES | SHOWS, MUSIC | BOOKS). A name too long to sit inside half a row gets the whole row; an odd one
 *  out at the end gets the whole row too. */
@Composable
private fun LibraryGrid(libs: List<Item>, covers: Map<String, LibCover>, width: Dp, modifier: Modifier) {
    val measure = rememberTextMeasurer(); val d = LocalDensity.current
    // a wide window: as many as fit, with no row left holding just one
    val n = if (LocalWide.current == Wide.compact) 2 else (width / 200.dp).toInt().coerceIn(3, 5).let { if (it < libs.size && libs.size % it == 1) it - 1 else minOf(it, libs.size.coerceAtLeast(2)) }
    val rows = remember(libs, width, d, n) {
        if (n > 2) return@remember libs.chunked(n)
        val half = with(d) { ((width - 10.dp) / 2 - 4.dp).toPx() }
        val out = mutableListOf<List<Item>>(); var waiting: Item? = null
        for (v in libs) {
            if (measure.measure(v.title, q(15)).size.width + with(d) { 6.dp.toPx() } > half) { out += listOf(v); continue } // a long name: a row of its own, keeping its place
            val w = waiting
            if (w != null) { out += listOf(w, v); waiting = null } else waiting = v
        }
        waiting?.let { out += listOf(it) }
        out
    }
    // the pictures move only while they can be seen: Home in front, the app open, no full player over it (the row itself is only
    // here while it is near the screen)
    val calm = remember { noMotion }
    val running = !LocalStill.current && !calm && Net.online
    // the tiles that change, in order (films, shows, music): one timer changes one of them every 3.2 s
    val moving = libs.filter { (covers[it.id]?.picks?.size ?: 0) > 1 }.map { it.id }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(running) { while (running) { delay(3200); Front.wait(); tick++ } }
    // the scenes drift at about 2 dp a second: 15 pictures a second are as smooth as more
    val clock = rememberClock(running, 60)
    Column(modifier, Arrangement.spacedBy(10.dp)) {
        for (row in rows) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (v in row) LibraryTile(v, covers[v.id], if (tick > 0 && moving.isNotEmpty() && moving[(tick - 1) % moving.size] == v.id) tick else 0, clock, calm, Modifier.weight(1f))
            if (n > 2) repeat(n - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

private val libIcons = mapOf(
    "movies" to "M12 2a10 10 0 100 20 10 10 0 000-20zm0 3.5a1.8 1.8 0 110 3.6 1.8 1.8 0 010-3.6zM6.5 13.2a1.8 1.8 0 110-3.6 1.8 1.8 0 010 3.6zm2.2 4.6a1.8 1.8 0 113.6 0 1.8 1.8 0 01-3.6 0zm6.8-4.6a1.8 1.8 0 110-3.6 1.8 1.8 0 010 3.6zM12 12.9a.9.9 0 110-1.8.9.9 0 010 1.8z",
    "livetv" to "M8.3 1.5l3.7 3.7 3.7-3.7 1.2 1.2-3 3H20a2 2 0 012 2V20a2 2 0 01-2 2H4a2 2 0 01-2-2V8.7a2 2 0 012-2h6.1l-3-3zM4 8.7V20h12.5V8.7zM18.5 10a1 1 0 100 2 1 1 0 000-2zm0 4a1 1 0 100 2 1 1 0 000-2z",
    "music" to "M20 2H8c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2zm-2 5h-3v5.5c0 1.38-1.12 2.5-2.5 2.5S10 13.88 10 12.5s1.12-2.5 2.5-2.5c.57 0 1.08.19 1.5.51V5h4v2zM4 6H2v14c0 1.1.9 2 2 2h14v-2H4V6z",
)
private const val PHOTO_ICON = "M5 3h14a2 2 0 012 2v14a2 2 0 01-2 2H5a2 2 0 01-2-2V5a2 2 0 012-2zm0 2v10l4-4 4 4 3-3 4 4V5zm11 1.5a1.5 1.5 0 100 3 1.5 1.5 0 000-3z"

/** A wide tile with the newest titles' artwork, what kind of library it is in the corner, and its name under it. */
@Composable
private fun LibraryTile(v: Item, cover: LibCover?, turn: Int, clock: LongState, still: Boolean, modifier: Modifier) {
    val ct = v.collectionType ?: ""
    Column(modifier.offline { Local.hasLibrary(ct) }.tap {
        // opens in the Libraries tab (the tab bar moves to it), at that library
        when (ct) { "movies" -> Nav.root(Lib.movies); "tvshows" -> Nav.root(Lib.shows); "music" -> Nav.root(Lib.music); "livetv" -> Nav.root(Lib.live); else -> Nav.other(v.id) }
    }, Arrangement.spacedBy(7.dp)) {
        Box(Modifier.fillMaxWidth().height(TILE_H).clip(RoundedCornerShape(14.dp)).background(Brush.verticalGradient(listOf(hex(0x181818), hex(0x0F0F11))))) {
            val picks = cover?.picks
            if (!picks.isNullOrEmpty() && Net.online) { if (ct == "music") Mosaic(picks, turn, still) else Scenes(picks, turn, clock, still) }
            else if (cover?.img != null) Pic_(cover.img, Modifier.fillMaxSize(), 0.dp)
            else Svg(libIcons[ct] ?: PHOTO_ICON, 44.dp, hex(0x232323), Modifier.align(Alignment.Center))
            Box(Modifier.padding(8.dp).size(30.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape).border(1.dp, Color.White.copy(alpha = 0.15f), CircleShape), Alignment.Center) {
                Sym(if (ct == "musicvideos") Icons.Rounded.MusicVideo else libSymbol(ct), 16)
            }
        }
        Txt(v.title, q(15, hex(0xF2F2F2)), Modifier.padding(start = 2.dp).heavy(1.1f), 1)
    }
}

/** Films and shows: a scene from a title with its logo over a soft dark glow. The scene drifts slowly sideways, and every so often the
 *  next title fades in over it. */
@Composable
private fun Scenes(picks: List<LibPick>, turn: Int, clock: LongState, still: Boolean) {
    var at by remember(picks) { mutableIntStateOf(0) }
    LaunchedEffect(turn) {
        if (turn == 0 || still || picks.size < 2) return@LaunchedEffect
        // the next one is loaded first (scene and logo), then faded in
        val n = (at + 1) % picks.size
        (picks[n].scene ?: picks[n].poster)?.let { ImageStore.load(it) }; picks[n].logo?.let { ImageStore.load(it) }
        at = n
    }
    Crossfade(picks[at % picks.size], Modifier.fillMaxSize(), tween(1200, easing = FastOutSlowInEasing), label = "scene") { p ->
        BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(), Alignment.Center) {
            if (p.scene != null) {
                // the scene fills the tile 16% larger, with room to drift 6% each way (a 32-second round trip). Moved as it is drawn:
                // moving a layer would tell the screen reader that the page changed, 15 times a second
                Pic_(p.scene, Modifier.drawWithContent { translate(-cos(clock.longValue / 1000.0 * PI / 16).toFloat() * 0.06f * size.width) { scale(1.16f) { this@drawWithContent.drawContent() } } }.fillMaxSize(), 0.dp)
                if (p.logo != null) {
                    Box(Modifier.size(maxWidth * 0.75f, maxHeight * 0.62f).drawBehind {
                        scale(1f, size.height / size.width) { drawCircle(Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.5f), Color.Transparent), center, size.width / 2), size.width / 2) }
                    })
                    Pic_(p.logo, Modifier.size(maxWidth * 0.62f, maxHeight * 0.44f), 0.dp, fit = true)
                }
            } else if (p.poster != null) Pic_(p.poster, Modifier.fillMaxSize(), 0.dp)
        }
    }
}

/** Music: two rows of square album covers across the whole tile, no gaps, one changing at a time. */
@Composable
private fun Mosaic(picks: List<LibPick>, turn: Int, still: Boolean) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val side = maxHeight / 2; val across = maxWidth
    val cols = ceil(across / side).toInt().coerceIn(2, 12)
    val cells = remember(picks, cols) { mutableStateListOf<Int>().apply { repeat(cols * 2) { add(it % picks.size) } } }
    LaunchedEffect(turn) {
        if (turn == 0 || still) return@LaunchedEffect
        val fresh = picks.indices.filter { it !in cells }.randomOrNull() ?: return@LaunchedEffect
        picks[fresh].poster?.let { ImageStore.load(it) }
        cells[cells.indices.random()] = fresh
    }
    Column {
        for (r in 0..1) Row { for (c in 0 until cols) Crossfade(cells[r * cols + c], Modifier.size(across / cols, side), tween(1200, easing = FastOutSlowInEasing), label = "cover") { i ->
            Pic_(picks[i % picks.size].poster, Modifier.fillMaxSize(), 0.dp)
        } }
    }
}

// MARK: - Tiles

/** A title in the Trending and Popular rows: its poster, with the name and a line under it. */
@Composable
fun HomeTile(card: Card, width: Dp = 150.dp, badge: Boolean = false) {
    val sub = if (card.t == 'm' || card.t == 's') card.sub.replace(Regex("^(Movie|Show)( · )?"), "") else card.sub
    val small = width < 120.dp
    val r = if (small) 9.dp else 12.dp
    val box = remember(card.id) { ZoomBox(r.value) }
    Column(Modifier.offline { Local.has(card.route) }.tap { Nav.open(card.route, card.title, card.img, box) }.width(width)) {
        Box(Modifier.size(width, width * 1.5f).zoomBox(box).clip(RoundedCornerShape(r)).background(Brush.verticalGradient(listOf(hex(0x181818), hex(0x0F0F11))))) {
            if (card.img != null) Pic_(card.img, Modifier.fillMaxSize(), 0.dp) else Txt(card.title.take(1), q(56, hex(0x2C2C30)), Modifier.align(Alignment.Center))
            if (badge) TypeBadge(card.t, Modifier.align(Alignment.TopEnd))
        }
        if (small) {
            Txt(card.title, q(12, hex(0xE6E6E6)), Modifier.padding(top = 6.dp), 1)
            if (sub.isNotEmpty()) Txt(sub, q(10, hex(0x9A9AA0)), Modifier.padding(top = 1.dp), 1)
        } else {
            Txt(card.title, q(15, MidText), Modifier.padding(start = 2.dp, end = 2.dp, top = 8.dp), 1)
            if (sub.isNotEmpty()) Txt(sub, q(11, DimText), Modifier.padding(start = 2.dp, end = 2.dp, top = 1.dp), 1)
        }
    }
}
/** the poster's width in the small rows, and a row's height for a width */
val HOME_TILE_SMALL = 94.dp
fun homeTileHeight(w: Dp): Dp = w * 1.5f + 40.dp

@Composable
fun ServiceLogo(s: HomeService) {
    val company = s.kind != "provider"
    val u = Pic.tmdb(s.logo, if (company) "w185" else "w154")
    Box(Modifier.named(s.name).tap { Nav.go(Route.Service(s.id)) }.size(72.dp).clip(RoundedCornerShape(12.dp)).background(if (company) SurfaceHi else Surface), Alignment.Center) {
        if (u == null) Txt(s.name, q(11, DimText, TextAlign.Center), Modifier.padding(4.dp))
        else if (company) Pic_(u, Modifier.size(52.dp), 0.dp, fit = true) else Pic_(u, Modifier.fillMaxSize(), 0.dp)
    }
}

@Composable
fun GenreTile(g: HomeGenre) {
    val hue = genreHue(g.id)
    val box = remember(g.id) { ZoomBox(12f) }
    // grows into the genre's page, as a film or a show does from its tile
    Box(Modifier.tap { genreSeeds[g.id] = g; Nav.open(Route.Genre(g.id), from = box) }.size(210.dp, 112.dp).zoomBox(box).clip(RoundedCornerShape(12.dp))
        .background(Brush.linearGradient(listOf(Color.hsl(hue, 0.38f, 0.25f), Color.hsl((hue + 35) % 360, 0.42f, 0.12f))))) {
        Pic.tmdb(g.picture, "w780")?.let { u ->
            Pic_(u, Modifier.fillMaxSize(), 0.dp)
            // the genre's colour (the server takes it from the picture), from the name's corner to clear
            Box(Modifier.fillMaxSize().background(corner(colorOf(g.tint) ?: Color.hsl(hue, 0.45f, 0.28f), 0.9f, 0.55f, 0.1f)))
        }
        Txt(g.name, q(17, hex(0xF2F2F2)), Modifier.align(Alignment.BottomStart).padding(horizontal = 12.dp, vertical = 10.dp).heavy(0.4f), 2)
    }
}
/** a colour from the bottom left corner, thinner toward the top right */
private fun corner(c: Color, a: Float, b: Float, d: Float) = Brush.linearGradient(listOf(c.copy(alpha = a), c.copy(alpha = b), c.copy(alpha = d)), Offset(0f, Float.POSITIVE_INFINITY), Offset(Float.POSITIVE_INFINITY, 0f))

@Composable
private fun ContinueCard(it: Item, width: Dp) {
    val episode = it.type == "Episode"
    val done = ((it.userData?.playedPercentage ?: 0.0) / 100).toFloat().coerceIn(0f, 1f)
    val page = if (episode) Route.Show(it.seriesId ?: it.id) else Route.Movie(it.id)
    val title = if (episode) it.seriesName ?: it.title else it.title
    val sub = if (episode) "S${it.parentIndexNumber ?: "?"} · E${it.indexNumber ?: "?"}" + (if (it.title.isEmpty()) "" else " · ${it.title}") else ""
    // an episode shows its own still (the series' picture only when the episode has none)
    val still = if (episode) it.imageTag("Primary")?.let { t -> Api.url("/Items/${it.id}/Images/Primary", mapOf("maxHeight" to 540, "quality" to 85, "tag" to t)) } else null
    val box = remember(it.id) { ZoomBox(16f) } // the series' or film's page grows out of this card
    Box(Modifier.size(width, width * 0.5625f).zoomBox(box)) {
        Box(Modifier.fillMaxSize().named("Play $title").tap { Nav.play = PlayRequest(it.id) }.clip(RoundedCornerShape(16.dp)).background(Surface)) {
            (still ?: Pic.backdrop(it, 540))?.let { u -> Pic_(u, Modifier.fillMaxSize(), 0.dp) }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Bg.copy(alpha = 0.85f), 0.5f to Bg.copy(alpha = 0.15f), 1f to Bg.copy(alpha = 0.55f))))
            Box(Modifier.align(Alignment.Center).size(54.dp).background(Color.Black.copy(alpha = 0.45f), CircleShape).border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape), Alignment.Center) { Sym(Icons.Rounded.PlayArrow, 34) }
            // how far: a thick bar, the watched part white and the rest faint, with a clear gap between them
            Row(Modifier.align(Alignment.BottomCenter).padding(horizontal = 14.dp).padding(bottom = 14.dp).fillMaxWidth().height(5.dp), Arrangement.spacedBy(3.dp)) {
                if (done > 0f) Box(Modifier.weight(done.coerceAtLeast(0.02f)).fillMaxSize().background(Color.White, CircleShape))
                if (done < 1f) Box(Modifier.weight(1f - done).fillMaxSize().background(Color.White.copy(alpha = 0.28f), CircleShape))
            }
        }
        // the series' or film's page: the i and the whole title (and episode line) are one button
        Row(Modifier.widthIn(max = width - 8.dp).named("Open $title").tap { Nav.open(page, title, if (episode) null else Pic.poster(it, 600), box) }.padding(start = 16.dp, top = 12.dp, end = 10.dp, bottom = 10.dp), Arrangement.spacedBy(8.dp)) {
            Sym(Icons.Outlined.Info, 24, modifier = Modifier.padding(top = 1.dp))
            Column {
                Txt(title, q(20, hex(0xF2F2F2), shadow = WordShadow), lines = 1)
                if (sub.isNotEmpty()) Txt(sub, q(13, MidText, shadow = WordShadow), lines = 1)
            }
        }
    }
}

// MARK: - A genre's or a service's page

/** What the Home tile already showed for a genre (name, picture, colour): the page opens with them at once, the same picture the tile
 *  loaded (already in memory), instead of waiting for the page's own answer and a sharper copy. */
val genreSeeds = mutableMapOf<String, HomeGenre>()

private class CollectionModel(val id: String, val service: Boolean) {
    private val seed = if (service) null else genreSeeds[id]
    var name by mutableStateOf(seed?.name ?: "")
    var logo by mutableStateOf<String?>(null)
    var logoKind by mutableStateOf<String?>(null)
    var backdrop by mutableStateOf(seed?.picture)
    var tint by mutableStateOf(seed?.tint)
    var tiles by mutableStateOf<List<SeerrTile>>(emptyList())
    var mode by mutableStateOf("all")
    var loading by mutableStateOf(true)
    var finished by mutableStateOf(false)
    var error by mutableStateOf(false)
    private var nextPage = 2
    private var busy = false

    suspend fun load() {
        loading = true; error = false
        val r = attempt { if (service) Plugin.service(id) else Plugin.genre(id) }
        if (r == null) error = true else {
            name = r.name ?: name
            if (r.logo != null) { logo = r.logo; logoKind = r.kind }
            if (backdrop == null) backdrop = r.backdrop // keep the tile's picture (a change would load and flash a new one)
            if (tint == null) tint = r.tint
            tiles = (r.items ?: emptyList()).distinctBy { it.key }
            nextPage = (r.pages ?: 1) + 1
            finished = false
        }
        loading = false
    }
    fun more() {
        if (busy || finished || tiles.isEmpty()) return
        busy = true
        App.main {
            try {
                val r = Plugin.more(if (service) "service" else "genre", id, nextPage)
                if (r == null) { finished = true; return@main }
                nextPage++
                tiles = (tiles + (r.items ?: emptyList())).distinctBy { it.key }
                if (r.done == true || r.items.isNullOrEmpty()) finished = true
            } finally { busy = false }
        }
    }
}

@Composable
fun CollectionScreen(id: String, service: Boolean) {
    val m = rememberPage("${if (service) "service" else "genre"}-$id") { CollectionModel(id, service) }
    val new = justOpened()
    LaunchedEffect(Unit) { if (new) m.mode = "all"; if (new || m.tiles.isEmpty()) m.load() }
    // three posters across on a phone, 28 at the sides and 12 between
    val across = pageWidth() - 56.dp
    val cols = if (across < 544.dp) 3 else ((across + 12.dp) / TILE_STEP).toInt()
    val w = (across - 12.dp * (cols - 1)) / cols
    val sel = remember(m.tiles, m.mode) { m.tiles.filter { m.mode == "all" || it.t == m.mode } }
    val rows = remember(sel, cols) { sel.chunked(cols) }
    val shows = m.tiles.count { it.t == "s" }; val films = m.tiles.count { it.t == "m" }
    val logo = Pic.tmdb(m.logo, if (m.logoKind == "provider") "w154" else "w300")
    val color = if (service) null else colorOf(m.tint)
    // the header takes on the genre's colour too
    LaunchedEffect(color) { if (color != null) Nav.tints[Route.Genre(id)] = color }
    val wash by animateFloatAsState(if (color != null) 1f else 0f, tween(300), label = "wash")

    Box(Modifier.fillMaxSize().background(Bg)) {
        // the genre's colour washes down from the top of the page behind everything
        if (color != null) Box(Modifier.graphicsLayer { alpha = wash }) { PageTint(color) }
        val list = rememberLazyListState()
        KeepPlace(list, cols, 4)
        Page(bg = Color.Transparent, state = list) {
            item("head") {
                val banner = if (logo == null) Pic.tmdb(m.backdrop, "w780") else null
                if (banner != null) Box(Modifier.padding(horizontal = 28.dp).padding(top = 44.dp).fillMaxWidth().height(170.dp).clip(RoundedCornerShape(16.dp))) {
                    // a genre with a picture: a wide banner with its name on it
                    Pic_(banner, Modifier.fillMaxSize(), 0.dp)
                    Box(Modifier.fillMaxSize().background(corner(colorOf(m.tint) ?: Color.Black, 0.9f, 0.5f, 0.05f)))
                    Txt(m.name, q(30), Modifier.align(Alignment.BottomStart).padding(16.dp).heavy(0.9f), 2)
                } else Row(Modifier.padding(horizontal = 28.dp).padding(top = 44.dp).fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    val provider = m.logoKind == "provider"
                    if (logo != null) Box(Modifier.named(m.name).size(if (provider) 64.dp else 110.dp, 64.dp).background(Surface, RoundedCornerShape(12.dp)).padding(if (provider) 0.dp else 8.dp)) { Pic_(logo, Modifier.fillMaxSize(), 12.dp, fit = !provider) }
                    else Txt(m.name, q(28, Pink, shadow = WordShadow), Modifier.weight(1f, false), 2)
                    Txt("${sel.size} ${if (sel.size == 1) "title" else "titles"}${if (m.finished) "" else "+"}", q(14, DimText))
                }
            }
            item("kinds") { SegmentedBar(listOf(Triple("all", "All", m.tiles.size), Triple("s", "Shows", shows), Triple("m", "Movies", films)), m.mode, Modifier.padding(start = 12.dp), 18.dp) { m.mode = it } }
            item("gap") { Gap(12.dp) }
            if (m.tiles.isEmpty() && (m.loading || m.error)) item("wait") {
                LoadGate(m.error, { m.load() }) {
                    Column(Modifier.padding(horizontal = 28.dp), Arrangement.spacedBy(12.dp)) { repeat(4) { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { repeat(cols) { Skeleton(Modifier.size(w, w * 1.5f)) } } } }
                }
            } else if (sel.isEmpty()) item("none") { Txt("Nothing here", q(18, DimText, TextAlign.Center), Modifier.fillMaxWidth().padding(top = 30.dp)) }
            else {
                itemsIndexed(rows, { _, r -> r.first().key }, { _, _ -> "posters" }) { i, r ->
                    // the next page is asked for a little before the end is reached
                    if (i >= rows.size - 3) LaunchedEffect(m.tiles.size) { m.more() }
                    Row(Modifier.padding(start = 28.dp, end = 28.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp)) { for (t in r) CollectionPoster(t.card, w, m.mode == "all") }
                }
                if (!m.finished) item("more") { Txt("Loading more…", q(15, DimText), Modifier.padding(horizontal = 28.dp)) }
            }
        }
    }
}

@Composable
private fun CollectionPoster(card: Card, width: Dp, badge: Boolean) {
    val box = remember(card.id) { ZoomBox(12f) }
    Box(Modifier.named(card.title).offline { Local.has(card.route) }.tap { Nav.open(card.route, card.title, card.img, box) }.size(width, width * 1.5f).zoomBox(box).clip(RoundedCornerShape(12.dp))) {
        if (card.img != null) Pic_(card.img, Modifier.fillMaxSize(), 12.dp)
        else Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(hex(0x1D1D20), hex(0x111113)))).padding(8.dp), Arrangement.spacedBy(6.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Txt(card.title.trim().take(1).uppercase(), q(42, Pink)); Txt(card.title, q(12, hex(0xD4D4D4), TextAlign.Center), lines = 3)
        }
        if (badge) TypeBadge(card.t, Modifier.align(Alignment.TopEnd))
    }
}

// MARK: - Pending requests

/** Requests waiting for approval, as a sideways row of cards: a check to approve, an x to deny. A tap anywhere else opens the title's
 *  page, which says who asked for it. (The iPhone app has it too but shows it nowhere: requests are in the notifications.) */
@Composable
fun PendingRequests(items: List<PendingRequest>, onDone: (Int) -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<Int?>(null) }
    var error by remember { mutableStateOf("") }
    fun decide(r: PendingRequest, verb: String) { scope.launch {
        busy = r.id; error = ""
        if (attempt { Plugin.decide(r.id, verb) } != null) onDone(r.id) else error = "Could not ${if (verb == "approve") "approve" else "deny"} it"
        busy = null
    } }
    Column {
        Txt("Pending requests", q(20, Pink), Modifier.padding(start = 28.dp, top = 18.dp))
        HRow(120.dp, 10.dp, 28.dp, snap = true) { items(items, { it.id }) { r ->
            val seasons = if (r.type == "tv") r.seasons ?: emptyList() else emptyList()
            val meta = (if (r.type == "tv") "Series" else "Movie") + (if (r.year.isNullOrEmpty()) "" else " · ${r.year}") + (if (seasons.isEmpty()) "" else " · Season${if (seasons.size > 1) "s" else ""} ${seasons.joinToString(", ")}") + if (r.is4k == true) " · 4K" else ""
            Box(Modifier.width(290.dp).height(116.dp).clip(RoundedCornerShape(18.dp)).tap { r.tmdbId?.takeIf { it.isNotEmpty() }?.let { t -> PendingRequest.byTmdb += t to r; Nav.go(if (r.type == "tv") Route.Show("tmdb-$t") else Route.Movie("tmdb-$t")) } }) {
                val u = Pic.tmdb(r.poster, "w185")
                // the poster behind the card, blurred and darkened
                Pic_(u, Modifier.fillMaxSize().graphicsLayer { scaleX = 1.4f; scaleY = 1.4f }.blur(24.dp), 0.dp)
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)))
                Row(Modifier.padding(10.dp), Arrangement.spacedBy(12.dp)) {
                    Pic_(u, Modifier.size(96.dp), 8.dp)
                    Column(Modifier.weight(1f), Arrangement.spacedBy(2.4.dp)) {
                        Txt(r.title, q(15.6, Pink), lines = 1); Txt(meta, q(12, hex(0xA9A9A9)), lines = 1); Txt("Requested by ${r.requestedBy ?: ""}", q(12, hex(0xA9A9A9)), lines = 1)
                        Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(8.dp)) {
                            for ((verb, label, c) in listOf(Triple("approve", "Approve", hex(0x46B46E, 0.25f) to hex(0x8FE0AE)), Triple("decline", "Deny", hex(0xE04040, 0.2f) to hex(0xFF9A9A))))
                                Box(Modifier.named(label).tap(busy == null) { decide(r, verb) }.size(36.dp).background(c.first, CircleShape), Alignment.Center) { Sym(if (verb == "approve") Icons.Rounded.Check else Icons.Rounded.Close, 18, c.second) }
                        }
                    }
                }
            }
        } }
        if (error.isNotEmpty()) Txt(error, q(12, Danger), Modifier.padding(start = 28.dp, top = 6.dp))
    }
}

// MARK: - With no connection

/** Everything that still works with no connection: the films and episodes downloaded, and the songs saved on the phone. (The iPhone app
 *  has this page but opens it nowhere: Home and the libraries stay, with what can't be used greyed out.) */
@Composable
fun OfflineScreen() {
    val films = VideoDownloads.all.filter { it.done }
    var songs by remember { mutableStateOf<List<Item>>(emptyList()) }
    var lists by remember { mutableStateOf<List<Item>>(emptyList()) }
    LaunchedEffect(SavedMarks.changes) { songs = SongCache.savedItems(); lists = withContext(Dispatchers.IO) { KeptPlaylists.available() } }
    val keys = remember(songs) { rowKeys(songs) }
    Page(refresh = { Net.probe(); songs = SongCache.savedItems() }) {
        item("head") {
            Column(Modifier.padding(start = 28.dp, end = 28.dp, top = 68.dp), Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { Sym(Icons.Rounded.WifiOff, 26, Pink); Txt("You're offline", q(32, Pink)) }
                Txt("Your downloads and the songs saved on this phone still play. Everything else comes back when the server can be reached.", q(14, DimText))
            }
        }
        item("films") {
            Column {
                OfflineHead("Downloads", if (films.isEmpty()) null else ({ Nav.root(Lib.downloads) }))
                if (films.isEmpty()) Txt("Nothing downloaded. Tap the download button on a film or an episode when you're back online.", q(14, DimText), Modifier.padding(horizontal = 28.dp))
                else HRow(271.dp, pad = 28.dp) { items(films, { it.id }) { e ->
                    SavedTile((e.seriesPoster ?: e.poster)?.let { java.io.File(VideoDownloads.dir, it) }, 225.dp, if (e.isEpisode) e.seriesName ?: e.title else e.title, if (e.isEpisode) "${e.code} · ${e.title}" else e.year?.toString() ?: "Film") { Nav.play = PlayRequest(e.id) }
                } }
            }
        }
        if (lists.isNotEmpty()) item("lists") { Column { OfflineHead("Playlists"); HRow(190.dp, pad = 28.dp) { items(lists, { it.id }) { p -> SavedTile(Pic.square(p, 300), 150.dp, p.title, null) { Nav.open(Route.Playlist(p.id), p.title, Pic.square(p, 300)) } } } } }
        item("songs") {
            Column {
                OfflineHead("Saved songs")
                if (songs.isEmpty()) Txt("No songs saved yet. Songs are saved as you play them (Settings › Music).", q(14, DimText), Modifier.padding(horizontal = 28.dp))
                else Row(Modifier.padding(start = 28.dp, end = 28.dp, bottom = 10.dp), Arrangement.spacedBy(10.dp)) {
                    Btn("Play", Modifier.weight(1f), "play", BtnKind.primary) { PlayerModel.play(songs) }
                    Btn("Shuffle", Modifier.weight(1f), "shuffle") { PlayerModel.shuffle(songs) }
                }
            }
        }
        itemsIndexed(songs, { i, _ -> keys[i] }, { _, _ -> "song" }) { i, s -> SongRow(s, i, showIndex = false) { PlayerModel.play(songs, it) } }
    }
}

@Composable
private fun OfflineHead(t: String, more: (() -> Unit)? = null) = Row(Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, top = 28.dp, bottom = 10.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
    Txt(t, q(20, Pink)); if (more != null) Txt("See all", q(14, MidText), Modifier.tap(action = more))
}

@Composable
private fun SavedTile(img: Any?, height: Dp, title: String, sub: String?, open: () -> Unit) = Column(Modifier.tap(action = open).width(150.dp), Arrangement.spacedBy(6.dp)) {
    if (img is java.io.File) coil3.compose.AsyncImage(img, null, Modifier.size(150.dp, height).clip(RoundedCornerShape(12.dp)).background(Surface), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
    else Pic_(img as? String, Modifier.size(150.dp, height), 12.dp)
    Txt(title, q(14, hex(0xE6E6E6)), lines = 1); if (sub != null) Txt(sub, q(12, DimText), lines = 1)
}
