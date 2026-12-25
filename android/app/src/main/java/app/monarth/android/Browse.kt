package app.monarth.android

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

suspend fun Api.suggestions(kind: String, limit: Int = 8): List<Item> =
    attempt { get<ItemsResult>("/Items/Suggestions", mapOf("userId" to uid, "type" to kind, "limit" to limit, "enableTotalRecordCount" to false)) }?.items ?: emptyList()

// MARK: - Parts of the browsing pages

val HEAD_SHADOW = Shadow(Color.Black, Offset(0f, 2f), 10f)

/** A library's own page has its name and switcher in the top bar: only a little room at the top (more under a back button). */
@Composable fun LibraryRoom(root: Boolean) = Spacer(Modifier.height(if (root) 6.dp else 10.dp))

/** The name of a page that is not a library: 36 pink, left, with a shadow. */
@Composable fun PageTitle(text: String) = Txt(text, q(36, Pink, shadow = HEAD_SHADOW), Modifier.padding(horizontal = 28.dp).padding(top = 18.dp).fillMaxWidth().heavy(1.1f))

/** A quiet link to the downloads page from a library's own page. */
@Composable
private fun DownloadsLink() = Row(Modifier.padding(horizontal = 28.dp).padding(top = 3.dp).tap { Nav.go(Route.Library(Lib.downloads)) }.padding(vertical = 3.dp).background(Surface, CircleShape).height(34.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
    Sym(Ic.downloadCircle, 18, Pink); Txt("Downloads", q(15, Pink)); Sym(Ic.chevronRight, 16, Pink.copy(alpha = 0.6f))
}

/** The numbered pages: Previous, 1 … n … last, Next. */
@Composable
fun Pager(cur: Int, total: Int, width: Dp, onPage: (Int) -> Unit) {
    if (total <= 1) return
    val n = remember(cur, total, width) { pageNumbers(cur, total, width.value) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 12.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        PageButton("‹", "Previous page", false, cur > 1, Modifier.weight(1f)) { onPage(cur - 1) }
        n.forEachIndexed { i, v ->
            if (i > 0 && v - n[i - 1] > 1) Txt("…", q(15, DimText))
            PageButton("$v", "Page $v", v == cur, true, Modifier.weight(1f)) { onPage(v) }
        }
        PageButton("›", "Next page", false, cur < total, Modifier.weight(1f)) { onPage(cur + 1) }
    }
}
@Composable
private fun PageButton(t: String, label: String, on: Boolean, enabled: Boolean, modifier: Modifier, tap: () -> Unit) =
    Box(modifier.tap(enabled, press = false, action = tap).called(label).height(40.dp).background((if (on) Pink else SurfaceHi).copy(alpha = if (enabled) 1f else 0.3f), RoundedCornerShape(10.dp)), Alignment.Center) { Txt(t, q(15, (if (on) Bg else hex(0xD4D4D4)).copy(alpha = if (enabled) 1f else 0.3f)), lines = 1) }

/** which page numbers fit: the first, the last and the ones around the page being read */
fun pageNumbers(cur: Int, total: Int, width: Float): List<Int> {
    val n = maxOf(5, ((width - 32 + 6) / 46).toInt() - 2)
    if (total <= n) return (1..total).toList()
    if (n < 7) { val a = minOf(maxOf(1, cur - n / 2), total - n + 1); return (a until a + n).toList() }
    val mid = n - 4
    val lo = minOf(maxOf(2, cur - mid / 2), total - 1 - mid)
    return ((lo until lo + mid) + 1 + total + cur).distinct().sorted()
}

@Composable private fun SectionHead(text: String, top: Dp) = Txt(text, q(20, Pink, shadow = HEAD_SHADOW), Modifier.padding(start = 28.dp, top = top).fillMaxWidth())

/** an empty section: 18 grey, centred */
@Composable private fun BrowseEmpty(t: String) = Txt(t, q(18, DimText, TextAlign.Center), Modifier.fillMaxWidth().padding(horizontal = 28.dp).padding(top = 30.dp))

/** A poster in a grid, with 12 corners. */
@Composable
private fun BrowsePoster(card: Card, width: Dp) {
    val box = remember(card.id) { ZoomBox(12f) }
    Box(Modifier.offline { Local.has(card.route) }.tap { Nav.open(card.route, card.title, card.img, box) }.called(card.title).size(width, width * 1.5f).zoomBox(box).clip(RoundedCornerShape(12.dp))) {
        if (card.img != null) Pic_(card.img, Modifier.fillMaxSize(), 12.dp) else NoPoster(card.title)
    }
}
@Composable
private fun NoPoster(title: String) = Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(hex(0x1D1D20), hex(0x111113)))).padding(8.dp), Arrangement.spacedBy(6.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
    Txt(title.trim().take(1).uppercase(), q(42, Pink)); Txt(title, q(12, hex(0xD4D4D4), TextAlign.Center), lines = 3)
}

// (the small rows of films here, on Search and on Live TV; they leave room for larger text)
val FILM_TILE = 94.dp
@Composable fun filmRowHeight(): Dp = FILM_TILE * 1.5f + 40.dp * fontScale()
@Composable fun FilmHead(text: String, top: Dp = 36.dp) = HomeHeader(text, top)
@Composable fun FilmRow(height: Dp, content: LazyListScope.() -> Unit) = HomeRow(height, gap = 10.dp, content = content)
/** A film or show in a row: its poster, with the name and the year under it. */
@Composable
fun FilmTile(card: Card, before: () -> Unit = {}) {
    val sub = if (card.t == 'm' || card.t == 's') card.sub.replace(KIND_WORD, "") else card.sub
    val box = remember(card.id) { ZoomBox(9f) }
    Column(Modifier.offline { Local.has(card.route) }.tap { before(); Nav.open(card.route, card.title, card.img, box) }.width(FILM_TILE)) {
        Box(Modifier.size(FILM_TILE, FILM_TILE * 1.5f).zoomBox(box).clip(RoundedCornerShape(9.dp)).background(Brush.verticalGradient(listOf(hex(0x181818), hex(0x0F0F11)))), Alignment.Center) {
            if (card.img != null) Pic_(card.img, Modifier.fillMaxSize(), 0.dp) else Txt(card.title.take(1), q(56, hex(0x2C2C30)))
        }
        Txt(card.title, q(12, hex(0xE6E6E6)), Modifier.padding(top = 6.dp), 1)
        if (sub.isNotEmpty()) Txt(sub, q(10, hex(0x9A9AA0)), Modifier.padding(top = 1.dp), 1)
    }
}
private val KIND_WORD = Regex("^(Movie|Show)( · )?")

// MARK: - Movies / TV Shows

private const val PAGE = 100

/** Movies / TV Shows: Recommended, Recently Added, then a row for each category, and the way to every title by name. */
@Composable
fun LibraryListScreen(movies: Boolean) {
    val k = if (movies) "Movie" else "Series"; val name = if (movies) "Movies" else "TV Shows"
    // what this page showed last time (kept on the phone), while it asks again
    var rec by remember { mutableStateOf(Mem.stale<List<Item>>("rec$k") ?: emptyList()) }
    var recent by remember { mutableStateOf(Mem.stale<List<Item>>("recent$k") ?: emptyList()) }
    var lib by remember { mutableStateOf(Mem.stale<List<Item>>("libg$k") ?: emptyList()) }
    var loaded by remember { mutableStateOf(lib.isNotEmpty()) }
    var failed by remember { mutableStateOf(false) }
    val day = remember { System.currentTimeMillis() / 86_400_000 }
    var rows by remember { mutableStateOf(Mem.get<List<Shelf>>("shelves$k", 86_400) ?: emptyList()) }
    LaunchedEffect(lib) { if (lib.isNotEmpty()) { val l = lib; rows = withContext(Dispatchers.Default) { shelves(l, movies, day) }.also { Mem.keep("shelves$k", it) } } }

    suspend fun load(force: Boolean) {
        if (!force) {
            val r = Mem.get<List<Item>>("rec$k", 300); val n = Mem.get<List<Item>>("recent$k", 120); val l = Mem.get<List<Item>>("libg$k", 600)
            if (r != null && n != null && l != null) { rec = r; recent = n; lib = l; loaded = true; return }
        }
        failed = false
        coroutineScope {
            val s = async { Api.suggestions(k, 8).ifEmpty { attempt { Api.recent(k, 8) } ?: emptyList() }.take(8) }
            val n = async { attempt { Api.recent(k, 24) } }
            val l = async { attempt { Api.library(k) } }
            val a = s.await(); val b = n.await(); val c = l.await()
            // all at once, so the page doesn't move under a finger three times (nothing came: what is there stays)
            if (a.isNotEmpty() || b != null) { rec = a; withContext(Dispatchers.Default) { Mem.set("rec$k", a) } }
            if (b != null) { recent = b; withContext(Dispatchers.Default) { Mem.set("recent$k", b) } }
            if (c != null) { lib = c; withContext(Dispatchers.Default) { Mem.set("libg$k", c) } }
            // no connection, or the server answered with an error: not "nothing here"
            failed = b == null || c == null
        }
        loaded = true
    }
    LaunchedEffect(Unit) { load(false) }

    val root = LocalRootPage.current
    val saved by remember { derivedStateOf { VideoDownloads.items.isNotEmpty() } }
    var resets by remember { mutableIntStateOf(0) }
    val list = rememberLazyListState()
    val recCards = remember(rec) { rec.map { it.card }.distinctBy { it.id } }; val newCards = remember(recent) { recent.map { it.card }.distinctBy { it.id } }
    androidx.compose.runtime.CompositionLocalProvider(LocalRowsReset provides resets) {
            Page(refresh = { load(true); resets++ }, state = list) {
                // this library's downloads (they are not a library of their own in the switcher)
                item(key = "top") { Column { LibraryRoom(root); if (saved) DownloadsLink() } }
                if (lib.isEmpty() && (!loaded || failed)) {
                    item(key = "gate") { LoadGate(failed, { load(true) }) { Column { SectionHead("Recommended", 36.dp); CardRow(emptyList(), true); SectionHead("Recently Added", 34.dp); CardRow(emptyList(), true) } } }
                    return@Page
                }
                item(key = "rec-h") { SectionHead("Recommended", 36.dp) }
                item(key = "rec") { CardRow(recCards, !loaded) }
                item(key = "new-h") { SectionHead("Recently Added", 34.dp) }
                item(key = "new") { CardRow(newCards, !loaded) }
                items(rows, key = { "shelf-" + it.id }, contentType = { "shelf" }) { r ->
                    val cards = remember(r) { r.items.take(SHELF_ROW).map { it.card }.distinctBy { it.id } }
                    Column { ShelfHead(r.title) { Nav.go(Route.Shelf(movies, r.id)) }; CardRow(cards, false) }
                }
                if (lib.isNotEmpty()) item(key = "all") { EverythingButton(lib.size) { Nav.go(Route.Shelf(movies, SHELF_ALL)) } }
            }
    }
}

/** One category's titles, or the whole library by name: a grid, a hundred to a page. */
@Composable
fun ShelfScreen(movies: Boolean, id: String) {
    val k = if (movies) "Movie" else "Series"
    val day = remember { System.currentTimeMillis() / 86_400_000 }
    var lib by remember { mutableStateOf(Mem.stale<List<Item>>("libg$k") ?: emptyList()) }
    var failed by remember { mutableStateOf(false) }
    var pageNo by rememberSaveable { mutableIntStateOf(1) }
    var shelf by remember { mutableStateOf(if (id == SHELF_ALL) null else Mem.get<List<Shelf>>("shelves$k", 86_400)?.firstOrNull { it.id == id }) }
    var sorted by remember { mutableStateOf(shelf != null || id == SHELF_ALL) }
    LaunchedEffect(lib) {
        if (id == SHELF_ALL || lib.isEmpty()) return@LaunchedEffect
        val l = lib; val all = withContext(Dispatchers.Default) { shelves(l, movies, day) }
        shelf = all.firstOrNull { it.id == id }; sorted = true
    }
    suspend fun load(force: Boolean) {
        if (!force && Mem.get<List<Item>>("libg$k", 600) != null) return
        failed = false
        val l = attempt { Api.library(k) }
        if (l != null) { lib = l; withContext(Dispatchers.Default) { Mem.set("libg$k", l) } } else failed = lib.isEmpty()
    }
    LaunchedEffect(Unit) { load(false) }
    val items = if (id == SHELF_ALL) lib else shelf?.items ?: emptyList()
    val list = rememberLazyListState()
    BoxWithConstraints {
        val wide = maxWidth
        // three across on a phone, 28 at the sides, 12 between
        val g = remember(wide) { Grid3(wide - 24.dp) }
        KeepPlace(list, g.n, 1)
        val pages = maxOf(1, (items.size + PAGE - 1) / PAGE); val cur = minOf(pageNo, pages)
        val rows = remember(items, cur, g.n) { items.drop((cur - 1) * PAGE).take(PAGE).map { it.card }.distinctBy { it.id }.chunked(g.n) }
        Page(refresh = { load(true) }, state = list) {
            item(key = "title") { Column { PageTitle(if (id == SHELF_ALL) (if (movies) "All Movies" else "All TV Shows") else shelf?.title ?: id.removePrefix("g:")); Pager(cur, pages, wide) { pageNo = it }; Spacer(Modifier.height(20.dp)) } }
            if (lib.isEmpty() || !sorted) item(key = "gate") { LoadGate(failed, { load(true) }) { Row(Modifier.padding(horizontal = 28.dp), Arrangement.spacedBy(12.dp)) { repeat(g.n) { Skeleton(Modifier.size(g.width, g.width * 1.5f), 12.dp) } } } }
            else if (rows.isEmpty()) item(key = "empty") { BrowseEmpty("Nothing here yet") }
            else itemsIndexed(rows, key = { _, r -> "g-" + r.first().id }, contentType = { _, _ -> "grid" }) { _, r ->
                Row(Modifier.padding(horizontal = 28.dp).padding(bottom = 12.dp), Arrangement.spacedBy(12.dp)) { r.forEach { BrowsePoster(it, g.width) } }
            }
        }
    }
}

@Composable
private fun CardRow(cards: List<Card>, loading: Boolean) {
    if (cards.isEmpty() && !loading) return BrowseEmpty("Nothing here yet")
    if (cards.isEmpty()) return Box(Modifier.padding(vertical = 6.dp).height(filmRowHeight() + 6.dp)) { HRowSkeleton(FILM_TILE * 1.5f, FILM_TILE, 28.dp, 10.dp, 9.dp) }
    FilmRow(filmRowHeight()) { items(cards, key = { it.id }, contentType = { "tile" }) { FilmTile(it) } }
}

// MARK: - Discover: one kind

private class DiscRow(val id: String, val title: String, val cards: List<Card>)

private fun discRows(s: List<HomeSection>?, tv: Boolean): List<DiscRow> = (s ?: emptyList()).mapNotNull { x ->
    val cards = x.items.map { it.card }.filter { it.t == if (tv) 's' else 'm' }.distinctBy { it.id }
    if (cards.isEmpty()) null else DiscRow(x.id ?: x.title, x.title, cards)
}.distinctBy { it.id }

/** Discover › Movies or TV: the server's rows for that kind only. Nearing the end of a row asks for the next page, which holds the
 *  next 20 of every row. An older server: Home's mixed rows, sorted out here. */
@Composable
fun DiscoverScreen(kind: String) {
    val tv = kind == "tv"; val path = if (tv) "tv" else "movie"
    // what the server said last time, shown at once while it is asked again
    var rows by remember { mutableStateOf(discRows(Mem.stale<List<HomeSection>>("disc.$kind") ?: Api.saved<DiscoverData>("/JellyUI/Discover/$path", mapOf("page" to 1))?.sections, tv).ifEmpty { null }) }
    var failed by remember { mutableStateOf(false) }
    var resets by remember { mutableIntStateOf(0) }
    val at = remember { object { var page = 1; var busy = false; var ended = false } }

    suspend fun load() {
        failed = false
        try {
            val d = Plugin.discover(path)
            val fresh = discRows(d.sections, tv)
            if (fresh.isNotEmpty()) Mem.set("disc.$kind", d.sections ?: emptyList())
            // coming back to the page keeps the further pages already loaded, unless the first page changed
            val old = rows
            val same = old != null && old.size == fresh.size && old.zip(fresh).all { (a, b) -> a.id == b.id && a.cards.take(b.cards.size).map { it.id } == b.cards.map { it.id } }
            if (!same) { rows = fresh; at.page = 1 }
            at.ended = d.ready == false
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            val h = if ((e as? ApiError)?.status == 404) Plugin.home() else null
            if (h == null) failed = rows == null else { rows = discRows(h.sections, tv); at.ended = true }
        }
    }
    /** the next 20 of every row, added to each row's end */
    fun more() {
        val start = rows ?: return
        if (at.busy || at.ended || at.page >= 50 || !Net.online) return
        at.busy = true
        App.main {
            try {
                val d = attempt { Plugin.discover(path, at.page + 1) } ?: return@main
                val now = rows ?: return@main
                if (now.map { it.id } != start.map { it.id }) return@main // refreshed meanwhile
                val new = discRows(d.sections, tv).associateBy { it.id }
                var added = false
                val out = now.map { r -> val have = r.cards.mapTo(HashSet()) { it.id }; val n = new[r.id]?.cards?.filter { it.id !in have } ?: emptyList(); if (n.isEmpty()) r else { added = true; DiscRow(r.id, r.title, r.cards + n) } }
                at.page++
                if (added) rows = out else at.ended = true
            } finally { at.busy = false }
        }
    }
    LaunchedEffect(Unit) { load() }

    androidx.compose.runtime.CompositionLocalProvider(LocalRowsReset provides resets) {
        Page(refresh = { load(); resets++ }) {
            item(key = "title") { PageTitle(if (tv) "TV Discovery" else "Movie Discovery") }
            val l = rows
            if (l == null) item(key = "gate") { LoadGate(failed, { load() }) { Column { repeat(3) { Skeleton(Modifier.padding(start = 28.dp, top = 36.dp).size(160.dp, 26.dp), 8.dp); Box(Modifier.padding(vertical = 6.dp)) { HRowSkeleton(FILM_TILE * 1.5f, FILM_TILE, 28.dp, 10.dp, 9.dp) } } } } }
            else if (l.isEmpty()) item(key = "none") { Box(Modifier.padding(horizontal = 12.dp).padding(top = 20.dp)) { Note(if (tv) "No shows to discover right now." else "No films to discover right now.") } }
            else items(l, key = { it.id }, contentType = { "row" }) { r ->
                Column {
                    FilmHead(r.title)
                    FilmRow(filmRowHeight()) {
                        itemsIndexed(r.cards, key = { _, c -> c.id }, contentType = { _, _ -> "tile" }) { i, c ->
                            FilmTile(c)
                            if (i == r.cards.size - 6) LaunchedEffect(r.cards.size) { more() }
                        }
                    }
                }
            }
        }
    }
}
