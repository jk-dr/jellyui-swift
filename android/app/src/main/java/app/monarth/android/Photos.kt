package app.monarth.android

import androidx.compose.runtime.SideEffect
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.math.roundToInt

// The photo library: every photo by date, the videos, the folders and the favourites.

private object PhotoPrefs {
    var columns by Pref("photoColumns", 3)
    private var orderName by Pref("photoOrder", PhotoOrder.oldest.name)
    var order: PhotoOrder get() = PhotoOrder.entries.firstOrNull { it.name == orderName } ?: PhotoOrder.oldest; set(v) { orderName = v.name }
}

/** A library with no section of its own, or a folder in one: books, or photos and home videos. */
@Composable
fun OtherLibrary(id: String) {
    // null: the libraries aren't known yet; "": a folder in one of them
    fun kind(): String? = Mem.stale<List<Item>>("views")?.let { v -> v.firstOrNull { it.id == id }?.let { it.collectionType ?: "other" } ?: "" }
    var kind by remember { mutableStateOf(if (Mem.store.containsKey("views")) kind() else null) }
    if (kind == null) LaunchedEffect(Unit) {
        kind = withContext(Dispatchers.IO) { kind() }?.takeIf { it.isNotEmpty() } ?: attempt { Api.views() }?.let { Mem.set("views", it); kind() } ?: ""
    }
    when (kind) {
        null -> Page { }
        "books" -> BooksScreen(id)
        else -> PhotosScreen(id, root = kind == "homevideos" || kind == "photos")
    }
}

private enum class PhotoMode(val label: String) { photos("Photos"), videos("Videos"), folders("Folders"), favourites("Favourites") }

/** What a page has fetched. Kept beside the page, so coming back to it from a few folders down finds the same place. */
private class PhotosState(val id: String, val root: Boolean) {
    var mode by mutableStateOf(if (root) PhotoMode.photos else PhotoMode.folders)
    val feeds = mutableStateMapOf<PhotoMode, PhotoFeed>()
    var folders by mutableStateOf(emptyList<Item>())
    var foldersLoaded by mutableStateOf(false)
    var foldersFailed by mutableStateOf(false)
    var title by mutableStateOf("")
    var year by mutableStateOf<Int?>(null)
    var years by mutableStateOf(emptyList<Int>())
    var busy by mutableStateOf(false)

    suspend fun refresh() { feeds.remove(mode); load(); if (mode == PhotoMode.folders) loadFolders() }

    suspend fun load() {
        if (mode == PhotoMode.folders && !foldersLoaded) loadFolders()
        if (mode == PhotoMode.folders && root || feeds[mode] != null) return
        val m = mode
        val f = PhotoFeed(when (m) { PhotoMode.photos -> PhotoFeed.Kind.timeline; PhotoMode.videos -> PhotoFeed.Kind.videos; PhotoMode.favourites -> PhotoFeed.Kind.favourites; PhotoMode.folders -> PhotoFeed.Kind.folder }, id, PhotoPrefs.order, year)
        feeds[m] = f
        f.more()
        // a library of home videos only
        if (root && m == PhotoMode.photos && mode == PhotoMode.photos && f.total == 0) mode = PhotoMode.videos
    }

    suspend fun loadFolders() {
        foldersFailed = false
        val got = attempt { Api.items(mapOf("ParentId" to id, "IncludeItemTypes" to "Folder,PhotoAlbum", "SortBy" to "SortName", "SortOrder" to "Ascending", "Limit" to 2000, "EnableImageTypes" to "Primary", "ImageTypeLimit" to 1)) }
        if (got != null) folders = got
        foldersFailed = got == null
        foldersLoaded = true
    }

    /** the first and last years with photos (the server can't list them all quickly; an empty one lands on the year before it) */
    suspend fun loadYears() {
        if (years.isNotEmpty()) return
        suspend fun edge(o: String): Int? = attempt { Api.items(mapOf("ParentId" to id, "Recursive" to true, "IncludeItemTypes" to "Photo", "SortBy" to "PremiereDate", "SortOrder" to o, "Limit" to 1, "Fields" to "PremiereDate",
            "MinPremiereDate" to "1950-01-01T00:00:00Z", "MaxPremiereDate" to Instant.now().plusSeconds(86_400).truncatedTo(ChronoUnit.DAYS).toString())) }?.firstOrNull()?.premiereDate?.take(4)?.toIntOrNull()
        val a = edge("Ascending") ?: return; val b = edge("Descending") ?: return
        if (a < b) years = (a..b).reversed().toList()
    }
    fun go(y: Int?) { year = y; feeds.remove(PhotoMode.photos); App.main { load() } }

    suspend fun shuffle() {
        busy = true
        try {
            val f = PhotoFeed(PhotoFeed.Kind.random, id)
            f.more()
            if (f.items.isNotEmpty()) Nav.photos = PhotoShow(f, 0, true)
        } finally { busy = false }
    }

    companion object {
        private val kept = object : LinkedHashMap<String, PhotosState>(16, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, PhotosState>?) = size > 8 }
        fun of(key: String, id: String, root: Boolean): PhotosState = kept.getOrPut("$key $id ${Session.userId}") { PhotosState(id, root) }
    }
}

private const val GAP = 2

@Composable
fun PhotosScreen(id: String, /** the library's own page, not a folder in it */ root: Boolean) {
    val key = rememberSaveable { UUID.randomUUID().toString() }
    val s = remember(id) { PhotosState.of(key, id, root) }
    val list = rememberLazyListState()
    val columns = PhotoPrefs.columns.coerceIn(2, 6)
    val h = LocalHapticFeedback.current
    val d = LocalDensity.current

    LaunchedEffect(s.mode) { App.main { s.load() } }
    LaunchedEffect(Unit) { if (root) s.loadYears() else if (s.title.isEmpty()) attempt { Api.item(id) }?.let { s.title = it.title } }

    BoxWithConstraints {
        val wide = maxWidth
        // twice as wide a screen shows twice as many, so a square stays about the size it is on a phone
        fun acrossFor(n: Int) = if (wide < 600.dp) n else (n * (wide / 400.dp)).roundToInt()
        val across = acrossFor(columns)
        // whole pixels, so the lines between are all as thin
        val px = with(d) { (wide.roundToPx() - GAP.dp.roundToPx() * (across - 1)) / across }
        val feed = s.feeds[s.mode]
        val rows = remember(feed?.items, feed?.sections, across) { feed?.let { photoRows(it, across) } ?: emptyList() }
        val nowRows by rememberUpdatedState(rows); val nowAcross by rememberUpdatedState(across)

        // the window became wider or narrower: the photo at the top stays at the top
        val before = remember { arrayOf(wide to rows) }
        SideEffect {
            val (w, old) = before[0]; before[0] = wide to rows
            if (w == wide) return@SideEffect
            val v = list.layoutInfo.visibleItemsInfo.firstOrNull { (it.key as? String)?.startsWith("r|") == true } ?: return@SideEffect
            val i = old.indexOfFirst { it.key == v.key }
            if (i <= 0 || list.firstVisibleItemIndex < v.index - i) return@SideEffect
            val top = (old[i] as PhotoRow.Pics).items[0].id
            val to = rows.indexOfFirst { r -> r is PhotoRow.Pics && r.items.any { it.id == top } }
            if (to >= 0) list.requestScrollToItem(v.index - i + to)
        }

        // the next page, asked for near the end
        if (feed != null) LaunchedEffect(feed) {
            snapshotFlow { val l = list.layoutInfo; Triple(l.visibleItemsInfo.lastOrNull()?.index ?: 0, l.totalItemsCount, feed.items.size) }.collect { (last, all, n) ->
                if (n > 0 && !feed.failed && !feed.done && last >= all - 60 / nowAcross - 2) App.main { feed.more() }
            }
        }

        // two fingers: more or fewer photos across
        val grow = remember { Animatable(1f) }
        fun pinched(more: Int) {
            val n = (PhotoPrefs.columns + more).coerceIn(2, 6)
            if (n == PhotoPrefs.columns) return
            h.performHapticFeedback(HapticFeedbackType.SegmentTick)
            val was = PhotoPrefs.columns
            // the photo at the top stays at the top
            val v = list.layoutInfo.visibleItemsInfo.firstOrNull { (it.key as? String)?.startsWith("r|") == true }
            val i = v?.let { x -> nowRows.indexOfFirst { it.key == x.key } } ?: -1
            if (feed != null && v != null && i > 0 && list.firstVisibleItemIndex >= v.index - i) {
                val top = (nowRows[i] as PhotoRow.Pics).items[0].id
                val to = photoRows(feed, acrossFor(n)).indexOfFirst { r -> r is PhotoRow.Pics && r.items.any { it.id == top } }
                if (to >= 0) list.requestScrollToItem(v.index - i + to, -v.offset)
            }
            PhotoPrefs.columns = n
            App.main { grow.snapTo(n / was.toFloat()); grow.animateTo(1f, tween(250, easing = FastOutSlowInEasing)) }
        }
        val pinch by rememberUpdatedState<(Int) -> Unit> { pinched(it) }
        Box(Modifier.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(false, PointerEventPass.Initial)
                var zoom = 1f; var done = false
                while (true) {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    val n = e.changes.count { it.pressed }
                    if (n == 0) break
                    if (n < 2) { if (done) e.changes.forEach { it.consume() }; continue }
                    zoom *= e.calculateZoom()
                    e.changes.forEach { it.consume() }
                    if (!done && (zoom > 1.25f || zoom < 0.8f)) { done = true; pinch(if (zoom > 1) -1 else 1) }
                }
            }
        }) {
            Page({ s.refresh() }, state = list) {
                item(key = "head") {
                    if (root) Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) { SegmentedBar(PhotoMode.entries.map { Triple(it, it.label, null) }, s.mode, top = 8.dp) { s.mode = it } }
                    else Txt(s.title.ifEmpty { " " }, q(28, Pink), Modifier.padding(horizontal = 20.dp).padding(top = 44.dp).heavy(0.8f), 2)
                }
                item(key = "tools") { Tools(s) }
                if (s.mode == PhotoMode.folders) folderGrid(s, wide)
                // a folder with only folders in it has nothing more to say
                if (s.mode != PhotoMode.folders || (!root && feed != null && (feed.items.isNotEmpty() || s.folders.isEmpty() && s.foldersLoaded && !s.foldersFailed))) {
                    if (feed != null) photoGrid(feed, rows, across, px, { grow.value }) { it0 -> Nav.photos = PhotoShow(feed, feed.items.indexOfFirst { it.id == it0.id }.coerceAtLeast(0)) }
                    else item(key = "wait") { GridSkeleton(across, with(d) { px.toDp() }) }
                }
            }
        }
    }
}

// MARK: - The squares

private sealed interface PhotoRow {
    val key: String
    class Head(val title: String, id: String) : PhotoRow { override val key = "h|$id" }
    class Pics(val items: List<Item>) : PhotoRow { override val key = "r|${items.size}|${items[0].id}" }
}
private fun photoRows(f: PhotoFeed, across: Int): List<PhotoRow> =
    if (f.sections.isEmpty()) f.items.chunked(across).map { PhotoRow.Pics(it) }
    else f.sections.flatMap { s -> listOf(PhotoRow.Head(s.title, s.id)) + s.items.chunked(across).map { PhotoRow.Pics(it) } }

private fun LazyListScope.photoGrid(feed: PhotoFeed, rows: List<PhotoRow>, across: Int, px: Int, grow: () -> Float, open: (Item) -> Unit) {
    if (feed.items.isEmpty()) {
        item(key = "empty") {
            if (feed.loading || feed.failed || feed.total == null) LoadGate(feed.failed, { feed.reload() }) { GridSkeleton(across, with(LocalDensity.current) { px.toDp() }) }
            else Note(when (feed.kind) { PhotoFeed.Kind.favourites -> "Tap the heart on a photo to keep it here"; PhotoFeed.Kind.videos -> "No videos here"; else -> "No photos here" })
        }
        return
    }
    items(rows.size, { rows[it].key }, { if (rows[it] is PhotoRow.Head) 0 else 1 }) { i ->
        when (val r = rows[i]) {
            is PhotoRow.Head -> Txt(r.title, q(19, Pink), Modifier.fillMaxWidth().padding(start = 20.dp, top = 18.dp, bottom = 8.dp).heavy(0.4f), 1)
            is PhotoRow.Pics -> {
                val side = with(LocalDensity.current) { px.toDp() }
                val step = thumbStep(px)
                Row(Modifier.padding(bottom = GAP.dp).graphicsLayer { val g = grow(); if (g != 1f) { transformOrigin = TransformOrigin(0f, 0f); scaleX = g; scaleY = g; alpha = 1f - minOf(0.5f, kotlin.math.abs(1f - g)) } }, Arrangement.spacedBy(GAP.dp)) {
                    for (it in r.items) androidx.compose.runtime.key(it.id) { PhotoCell(it, side, step, feed) { open(it) } }
                }
            }
        }
    }
    if (!feed.done) item(key = "more") {
        Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), Alignment.Center) { if (feed.failed) Btn("Load more", Modifier.width(200.dp)) { App.main { feed.more() } } else Spinner() }
    }
}

@Composable
private fun GridSkeleton(across: Int, side: Dp) = Column(verticalArrangement = Arrangement.spacedBy(GAP.dp)) { repeat(5) { Row(horizontalArrangement = Arrangement.spacedBy(GAP.dp)) { repeat(across) { Skeleton(Modifier.size(side), 0.dp) } } } }

private val dark = Shadow(Color.Black, Offset.Zero, 6f)

@Composable
private fun PhotoCell(it: Item, side: Dp, step: Int, feed: PhotoFeed, open: () -> Unit) {
    val box = remember(it.id) { ZoomBox(0f) }
    DisposableEffect(it.id, feed) { feed.boxes[it.id] = box; onDispose { if (feed.boxes[it.id] === box) feed.boxes.remove(it.id) } }
    val video = isVideoItem(it)
    Box(Modifier.tap(label = it.title, action = open).size(side).zoomBox(box).background(hex(0x18181C))) {
        val u = remember(it.id, it.imageTags, step) { photoThumb(it, step) }
        // another number of columns: the copy at hand is shown until the right one is in
        if (u != null) Pic_(u, Modifier.fillMaxSize(), 0.dp, low = remember(it.id, step) { LOWER.firstNotNullOfOrNull { s -> photoThumb(it, s)?.takeIf { l -> l != u && ImageStore.cached(l) != null } } })
        else Sym(if (video) Icons.Rounded.Videocam else Icons.Rounded.Photo, 26, hex(0x6A6A70), Modifier.align(Alignment.Center))
        if (video) Row(Modifier.align(Alignment.BottomEnd).padding(5.dp), Arrangement.spacedBy(3.dp), Alignment.CenterVertically) {
            Sym(Icons.Rounded.PlayArrow, 14)
            if (it.seconds > 0) Txt(clock(it.seconds), q(11, Color.White, shadow = dark), Modifier.heavy(0.3f), 1)
        }
        if (it.isFavourite) Box(Modifier.align(Alignment.BottomStart).padding(6.dp)) { Sym(Icons.Rounded.Favorite, 15, Color.Black.copy(alpha = 0.4f)); Sym(Icons.Rounded.Favorite, 13, modifier = Modifier.align(Alignment.Center)) }
    }
}
private val LOWER = listOf(1080, 720, 540, 360, 240, 160)

// MARK: - The folders

private fun LazyListScope.folderGrid(s: PhotosState, wide: Dp) {
    val n = if (wide < 600.dp) 2 else (wide / 200.dp).toInt()
    val w = (wide - 32.dp - 12.dp * (n - 1)) / n
    if (s.folders.isEmpty()) {
        if (!s.foldersLoaded || s.foldersFailed) item(key = "folders") { LoadGate(s.foldersFailed, { s.loadFolders() }) { Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp)) { repeat(n) { Skeleton(Modifier.size(w, w * 0.78f), 14.dp) } } } }
        else if (s.root) item(key = "folders") { Note("No folders here") }
        return
    }
    val rows = s.folders.chunked(n)
    items(rows.size, { "f|" + rows[it][0].id }, { 2 }) { i ->
        Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = if (i == rows.lastIndex) 18.dp else 16.dp), Arrangement.spacedBy(12.dp)) { for (f in rows[i]) FolderTile(f, w) { Nav.go(Route.Photos(f.id)) } }
    }
}

@Composable
private fun FolderTile(it: Item, w: Dp, open: () -> Unit) = Column(Modifier.tap(action = open).width(w), Arrangement.spacedBy(6.dp)) {
    val u = photoThumb(it, thumbStep(with(LocalDensity.current) { w.roundToPx() }))
    if (u != null) Pic_(u, Modifier.size(w, w * 0.78f), 14.dp)
    else Box(Modifier.size(w, w * 0.78f).background(SurfaceHi, RoundedCornerShape(14.dp)), Alignment.Center) { Sym(Icons.Rounded.Folder, 42, hex(0x5A5A62)) }
    Txt(it.title, q(15, hex(0xE6E6E6)), lines = 1)
}

// MARK: - Year, order, shuffle

@Composable
private fun Tools(s: PhotosState) = Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    var years by remember { mutableStateOf(false) }
    var orders by remember { mutableStateOf(false) }
    if (s.root && s.mode == PhotoMode.photos && s.years.isNotEmpty()) Box {
        Chip(Icons.Rounded.CalendarMonth, s.year?.toString() ?: "Year") { years = true }
        Menu(years, { years = false }) {
            MenuItem("Newest", checked = s.year == null) { years = false; s.go(null) }
            for (y in s.years) MenuItem("$y", checked = s.year == y) { years = false; s.go(y) }
        }
    }
    if (!s.root && s.feeds[PhotoMode.folders]?.items?.isNotEmpty() == true) Box {
        Chip(Icons.Rounded.SwapVert, PhotoPrefs.order.label) { orders = true }
        Menu(orders, { orders = false }) { for (o in PhotoOrder.entries) MenuItem(o.label, checked = o == PhotoPrefs.order) { orders = false; if (o != PhotoPrefs.order) { PhotoPrefs.order = o; s.feeds.remove(PhotoMode.folders); App.main { s.load() } } } }
    }
    if (s.mode != PhotoMode.videos && s.mode != PhotoMode.favourites) Chip(Icons.Rounded.Shuffle, "Shuffle", !s.busy) { App.main { s.shuffle() } }
    Spacer(Modifier.weight(1f))
    val n = s.feeds[s.mode]?.total ?: 0
    if (s.mode != PhotoMode.folders && n > 0) Txt(NumberFormat.getIntegerInstance().format(n), q(14, DimText), lines = 1) else Spacer(Modifier.height(1.dp))
}

@Composable
private fun Chip(icon: ImageVector, label: String, enabled: Boolean = true, action: () -> Unit) =
    Row(Modifier.tap(enabled, action = action).height(40.dp).padding(vertical = 2.dp).background(SurfaceHi, CircleShape).padding(horizontal = 14.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) { Sym(icon, 17, Pink); Txt(label, q(15, Pink), lines = 1) }
