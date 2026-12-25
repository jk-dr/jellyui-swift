package app.monarth.android

import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowCircleDown
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

// The book library and a book's own page.

private object BookPrefs { var order by Pref("bookOrder", "title") }

private val Item.author: String? get() = people?.firstOrNull { it.type == "Author" }?.name

// MARK: - A cover

@Composable
fun BookCover(it: Item, w: Dp, modifier: Modifier = Modifier, radius: Dp = 8.dp) = Box(modifier.size(w, w * 1.5f).clip(RoundedCornerShape(radius))) {
    if (it.imageTag("Primary") != null) { Pic_(Pic.poster(it, 600), Modifier.fillMaxSize(), 0.dp); return@Box }
    val kept = BookStore.has(it.id)
    var own by remember(it.id, kept) { mutableStateOf(if (kept) BookStore.coverNow(it.id) else null) }
    LaunchedEffect(it.id, kept) { if (kept && own == null) own = BookStore.cover(it.id) }
    val c = own
    if (c != null) Image(remember(c) { c.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    else {
        // no cover anywhere: one of its own
        val hue = genreHue(it.title.ifEmpty { "x" })
        Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color.hsl(hue, 0.30f, 0.30f), Color.hsl(hue, 0.34f, 0.16f))))) {
            Box(Modifier.width(maxOf(3.dp, w * 0.05f)).fillMaxHeight().background(Color.Black.copy(alpha = 0.22f)))
            Txt(it.title, q(maxOf(11f, w.value * 0.125f), Color.White.copy(alpha = 0.92f)), Modifier.padding(start = w * 0.13f, end = w * 0.07f, top = w * 0.14f).heavy(0.4f), 6)
        }
    }
}

/** How far through a book is: the phone's own place, else the server's. */
private class ReadPart(val f: Double, val done: Boolean) { val going: Boolean get() = f > 0 && !done; val pct: String get() = "${(f * 100).roundToInt()}% read" }
private fun readPart(it: Item): ReadPart {
    BookStore.books[it.id]?.let { b -> if (b.opened != null || b.needsSync) return ReadPart(b.place, b.done) }
    val t = (it.userData?.playbackPositionTicks ?: 0).toDouble()
    return ReadPart(if (BookStore.kind(it) == "epub") minOf(1.0, t / 1e7) else if (t > 0) 0.02 else 0.0, it.userData?.played ?: false)
}

@Composable
private fun ReadBar(f: Double, modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().height(4.dp).drawBehind {
    val r = CornerRadius(size.height / 2)
    drawRoundRect(Color.White.copy(alpha = 0.28f), cornerRadius = r); drawRoundRect(Pink, size = Size(size.width * f.toFloat().coerceIn(0f, 1f), size.height), cornerRadius = r)
})

// MARK: - The library

@Composable
fun BooksScreen(id: String) {
    val query = remember(id) { mapOf("ParentId" to id, "Recursive" to true, "IncludeItemTypes" to "Book", "SortBy" to "SortName", "Limit" to 5000, "Fields" to "Path,People,Overview,DateCreated", "EnableImageTypes" to "Primary", "ImageTypeLimit" to 1) }
    var list by remember { mutableStateOf(@Suppress("UNCHECKED_CAST") (Mem.store["books-$id"]?.value as? List<Item>) ?: emptyList()) }
    var loaded by remember { mutableStateOf(list.isNotEmpty()) }
    var failed by remember { mutableStateOf(false) }

    suspend fun load() {
        if (list.isEmpty()) withContext(Dispatchers.IO) { Api.saved<ItemsResult>("/Items", query + ("userId" to Api.uid)) }?.let { list = it.items; loaded = true }
        failed = false
        BookStore.sync()
        val asked = System.nanoTime()
        val got = attempt { Api.items(query) }
        // (an old answer read with no connection knows nothing of what was read since: the places kept here stand)
        if (got != null) { list = got; Mem.keep("books-$id", got); if (Api.oldAt < asked) BookStore.catchUp(got) }
        failed = got == null && list.isEmpty()
        loaded = true
        // the server has no cover for some: a few are fetched on Wi-Fi, for the cover inside them (and they then open at once)
        if (got == null || !Net.online || Net.metered) return
        for (it in got.filter { it.imageTag("Primary") == null && !BookStore.has(it.id) && BookStore.kind(it) == "epub" }.take(12)) attempt { BookStore.get(it) }
    }
    LaunchedEffect(Unit) { load() }

    val place = rememberLazyListState()
    BoxWithConstraints {
        val n = if (maxWidth < 600.dp) 3 else ((maxWidth - 24.dp) / 146.dp).toInt()
        val w = (maxWidth - 40.dp - 16.dp * (n - 1)) / n
        val reading = list.map { it to readPart(it) }.filter { it.second.going }.sortedByDescending { BookStore.books[it.first.id]?.opened ?: 0 }.map { it.first }
        val order = BookPrefs.order
        val rows = remember(list, order, n) { (if (order == "added") list.sortedByDescending { it.dateCreated ?: "" } else list).chunked(n) }
        KeepPlace(place, n, if (reading.isEmpty()) 2 else 4)
        Page({ load() }, state = place) {
            if (list.isEmpty()) item(key = "empty") {
                if (!loaded || failed) LoadGate(failed, { load() }) { Row(Modifier.padding(horizontal = 20.dp).padding(top = 2.dp), Arrangement.spacedBy(16.dp)) { repeat(n) { Skeleton(Modifier.size(w, w * 1.5f), 8.dp) } } }
                else Box(Modifier.padding(top = 18.dp)) { Note("No books here yet") }
                return@item
            }
            if (reading.isNotEmpty()) {
                item(key = "reading-head") { Head("Continue reading", true) }
                item(key = "reading") { LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { items(reading, { it.id }) { Keep(it) } } }
            }
            if (list.isNotEmpty()) item(key = "all-head") {
                var open by remember { mutableStateOf(false) }
                Row(verticalAlignment = Alignment.Bottom) {
                    Head("All books", reading.isEmpty())
                    Spacer(Modifier.weight(1f))
                    Box(Modifier.padding(end = 10.dp)) {
                        Box(Modifier.tap(label = "Order") { open = true }.size(44.dp), Alignment.Center) { Sym(Icons.Rounded.SwapVert, 21, Pink) }
                        Menu(open, { open = false }) {
                            MenuItem("By title", checked = order != "added") { open = false; BookPrefs.order = "title" }
                            MenuItem("Newest first", checked = order == "added") { open = false; BookPrefs.order = "added" }
                        }
                    }
                }
            }
            items(rows.size, { rows[it][0].id }, { "row" }) { i ->
                Row(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 20.dp), Arrangement.spacedBy(16.dp)) { for (it in rows[i]) androidx.compose.runtime.key(it.id) { Tile(it, w) } }
            }
        }
    }
}

@Composable
private fun Head(t: String, first: Boolean) = Txt(t, q(20, Pink), Modifier.padding(start = 20.dp, top = if (first) 10.dp else 32.dp, bottom = 12.dp).heavy(0.4f), 1)

@Composable
private fun Tile(it: Item, w: Dp) {
    val r = readPart(it)
    var menu by remember { mutableStateOf(false) }
    val has = BookStore.has(it.id)
    Column(Modifier.offline { BookStore.has(it.id) }.tap(long = { menu = true }) { Nav.go(Route.Book(it.id)) }.width(w), Arrangement.spacedBy(5.dp)) {
        Menu(menu, { menu = false }) {
            MenuItem("Read", Icons.AutoMirrored.Rounded.MenuBook) { menu = false; App.main { Nav.read(it) } }
            if (has) MenuItem("Remove download", Icons.Rounded.Delete, danger = true) { menu = false; BookStore.remove(it.id) }
            else if (it.id in BookStore.getting) MenuItem("Stop the download", Icons.Rounded.StopCircle) { menu = false; BookStore.stop(it.id) }
            else MenuItem("Download", Icons.Rounded.ArrowCircleDown) { menu = false; BookStore.download(it) }
        }
        Box {
            BookCover(it, w)
            if (r.going) ReadBar(r.f, Modifier.align(Alignment.BottomCenter).width(w).padding(6.dp))
            val g = BookStore.getting[it.id]
            if (g != null && it.id in BookStore.fetching) Txt("${(g * 100).toInt()}%", q(12, Color.White), Modifier.padding(6.dp).background(Color.Black.copy(alpha = 0.65f), CircleShape).padding(horizontal = 7.dp, vertical = 3.dp), 1)
            else if (has) Box(Modifier.padding(6.dp).size(20.dp).background(Color.Black.copy(alpha = 0.65f), CircleShape).called("Downloaded"), Alignment.Center) { Sym(Icons.Rounded.ArrowDownward, 14, Color.White) }
            if (r.done) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp), Alignment.Center) { Box(Modifier.size(16.dp).background(Bg, CircleShape)); Sym(Icons.Rounded.CheckCircle, 22, Pink) }
        }
        Txt(it.title, q(13, hex(0xE6E6E6)), lines = 2)
        (BookStore.books[it.id]?.author ?: it.author)?.let { a -> Txt(a, q(12, DimText), lines = 1) }
    }
}

/** one being read: straight back into it */
@Composable
private fun Keep(it: Item) {
    val r = readPart(it)
    Row(Modifier.offline { BookStore.has(it.id) }.tap { App.main { Nav.read(it) } }.background(Surface, RoundedCornerShape(16.dp)).padding(12.dp), Arrangement.spacedBy(14.dp)) {
        BookCover(it, 62.dp, radius = 6.dp)
        Column(Modifier.size(150.dp, 93.dp), Arrangement.spacedBy(5.dp)) {
            Txt(it.title, q(16, hex(0xF2F2F2)), lines = 2)
            BookStore.books[it.id]?.author?.let { a -> Txt(a, q(13, DimText), lines = 1) }
            Spacer(Modifier.weight(1f))
            ReadBar(r.f)
            Txt(BookStore.getting[it.id]?.let { g -> "Getting the book… ${(g * 100).toInt()}%" } ?: r.pct, q(12, DimText), lines = 1)
        }
    }
}

// MARK: - One book

@Composable
fun BookScreen(id: String) {
    // what the library page already knows, shown until the rest is in
    var item by remember { mutableStateOf(Mem.store.entries.firstNotNullOfOrNull { (k, e) -> if (k.startsWith("books-")) (e.value as? List<*>)?.firstOrNull { (it as? Item)?.id == id } as? Item else null }) }
    var failed by remember { mutableStateOf(false) }
    var fav by remember { mutableStateOf(item?.isFavourite ?: false) }
    var done by remember { mutableStateOf(item?.userData?.played ?: false) }
    var whole by remember { mutableStateOf(false) }

    fun take(it: Item) { item = it; fav = it.isFavourite; done = it.userData?.played ?: false }
    suspend fun load() {
        if (item == null) withContext(Dispatchers.IO) { Api.savedItem(id) }?.let { take(it) }
        failed = false
        BookStore.sync()
        val asked = System.nanoTime()
        val got = attempt { Api.item(id) }
        if (got != null) { if (Api.oldAt < asked) BookStore.catchUp(listOf(got)); take(got) } else if (item == null) failed = true
    }
    LaunchedEffect(Unit) { load() }
    val kept = BookStore.books[id]
    LaunchedEffect(kept?.done) { kept?.let { if (it.opened != null || it.needsSync) done = it.done } }

    Page {
        val it = item
        if (it == null) { item(key = "wait") { LoadGate(failed, { load() }) { Box(Modifier.fillMaxWidth().padding(top = 54.dp), Alignment.Center) { Skeleton(Modifier.size(170.dp, 255.dp), 10.dp) } } }; return@Page }
        item(key = "book") {
            val r = readPart(it)
            Column(Modifier.limited(620.dp).fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                BookCover(it, 170.dp, Modifier.padding(top = 54.dp).shadow(18.dp, RoundedCornerShape(10.dp)), 10.dp)
                Txt(it.title, q(25, Pink, TextAlign.Center), Modifier.padding(top = 22.dp).heavy(0.7f))
                (kept?.author ?: it.author)?.let { a -> Txt(a, q(16, MidText, TextAlign.Center), Modifier.padding(top = 6.dp)) }
                Txt((listOfNotNull(BookStore.kind(it).uppercase().ifEmpty { null }, it.productionYear?.toString()) + if (done) listOf("Finished") else if (r.f > 0) listOf(r.pct) else emptyList()).joinToString("  ·  "),
                    q(14, DimText, TextAlign.Center), Modifier.padding(top = 8.dp))
                val g = BookStore.getting[id]
                Btn(if (g != null) "Getting the book… ${(g * 100).toInt()}%" else if (done) "Read again" else if (r.f > 0) "Continue" else "Read",
                    Modifier.padding(top = 22.dp).widthIn(max = 300.dp), kind = BtnKind.primary, disabled = g != null) { App.main { Nav.read(it) } }
                Row(Modifier.padding(top = 20.dp), Arrangement.spacedBy(30.dp, Alignment.CenterHorizontally)) {
                    Small(if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Favourite", fav) { fav = !fav; val on = fav; App.main { if (!Api.setFavourite(id, on)) fav = !on } }
                    Small(if (done) Icons.Rounded.CheckCircle else Icons.Outlined.CheckCircle, if (done) "Finished" else "Mark finished", done) {
                        done = !done; val on = done
                        App.main { if (attempt { Api.request("/UserItems/$id/UserData", mapOf("userId" to Api.uid), "POST", mapOf("Played" to on, "PlaybackPositionTicks" to 0)) } == null) done = !on else BookStore.setDone(id, on) }
                    }
                    if (kept != null) Small(Icons.Rounded.DownloadDone, "Downloaded", true) { askRemove(id) }
                    else if (g != null) Small(Icons.Rounded.StopCircle, "${(g * 100).toInt()}%", true) { BookStore.stop(id) }
                    else Small(Icons.Rounded.ArrowCircleDown, "Download", false) { BookStore.download(it) }
                }
                it.overview?.takeIf { o -> o.isNotEmpty() }?.let { o ->
                    Txt(o, q(16, hex(0xD4D4D4)).copy(lineHeight = androidx.compose.ui.unit.TextUnit(23f, androidx.compose.ui.unit.TextUnitType.Sp)), Modifier.padding(top = 26.dp).fillMaxWidth().animateContentSize(tween(200)).tap(press = false) { whole = !whole }, if (whole) Int.MAX_VALUE else 6)
                }
            }
        }
    }
}

@Composable
private fun Small(icon: ImageVector, label: String, on: Boolean, action: () -> Unit) = (if (on) Pink else hex(0xD4D4D4)).let { c ->
    Column(Modifier.tap(action = action).widthIn(min = 72.dp, max = 110.dp).heightIn(min = 50.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) { Sym(icon, 24, c); Txt(label, q(12, c, TextAlign.Center), lines = 2) }
}

fun askRemove(id: String) = Confirm.ask(ConfirmRequest("Remove this book from the phone?", "Your place, bookmarks and highlights are kept.", "Remove download") { BookStore.remove(id) })

/** A book on the Downloads page. */
@Composable
fun BookRow(b: SavedBook) = Row(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    val size by androidx.compose.runtime.produceState(0L, b.id) { value = withContext(Dispatchers.IO) { Disk.size(BookStore.dir(b.id)) } }
    Row(Modifier.weight(1f).tap(label = "Read ${b.title}") { Nav.reading = b }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        BookCover(Item(id = b.id, name = b.title, type = "Book"), 46.dp, radius = 6.dp)
        Words(b.title, listOfNotNull(b.author, if (b.done) "Finished" else if (b.place > 0) "${(b.place * 100).roundToInt()}% read" else null, if (size > 0) sizeText(size) else null).joinToString(" · "))
    }
    Box(Modifier.tap(label = "Downloaded, remove ${b.title}") { askRemove(b.id) }.size(44.dp), Alignment.Center) { Sym(Icons.Rounded.CheckCircle, 24, Pink) }
}
@Composable
fun BookComing(it: Item) = Row(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    BookCover(it, 46.dp, radius = 6.dp)
    Row(Modifier.weight(1f)) { Words(it.title, "Downloading ${((BookStore.getting[it.id] ?: 0.0) * 100).toInt()}%") }
    Box(Modifier.tap(label = "Stop the download") { BookStore.stop(it.id) }.size(44.dp), Alignment.Center) { Sym(Icons.Rounded.StopCircle, 24, Pink) }
}
@Composable
private fun Words(a: String, b: String) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(3.dp)) { Txt(a, q(15, hex(0xE6E6E6)), lines = 2); Txt(b, q(12, DimText).copy(fontFeatureSettings = "tnum"), lines = 1) }

/** Opens a book, fetching it first if it isn't on the phone. */
suspend fun Nav.read(it: Item) {
    if (reading != null) return
    try { reading = BookStore.get(it) } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        Confirm.ask(Notice("Couldn’t open the book", (e as? ApiError)?.message ?: (e as? BookError)?.message ?: "Check the connection and try again."))
    }
}
