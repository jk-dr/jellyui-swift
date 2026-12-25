package app.monarth.android

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.BrightnessLow
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import kotlinx.coroutines.launch
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.TextDecrease
import androidx.compose.material.icons.rounded.TextIncrease
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

// Reading a book: EPUBs a page at a time in the reader's own type and colours, PDFs and comics page by page.

private object ReadPrefs {
    private var themeName by Pref("readTheme", ReadTheme.night.name)
    private var fontName by Pref("readFont", ReadFont.serif.name)
    var theme: ReadTheme get() = ReadTheme.entries.firstOrNull { it.name == themeName } ?: ReadTheme.night; set(v) { themeName = v.name }
    var font: ReadFont get() = ReadFont.entries.firstOrNull { it.name == fontName } ?: ReadFont.serif; set(v) { fontName = v.name }
    var size by Pref("readSize", 115)
    var lines by Pref("readLines", 1)
    var margin by Pref("readMargin", 1)
    var bold by Pref("readBold", false)
    var justify by Pref("readJustify", false)
    var fades by Pref("readFade", false)
    /** at the bottom of a page: the time left in the part, not the pages */
    var footTime by Pref("readFoot", true)
    val look: ReadLook get() = ReadLook(theme, font, size, lines, margin, bold, justify)
    fun reset() { theme = ReadTheme.night; font = ReadFont.serif; size = 115; lines = 1; margin = 1; bold = false; justify = false; fades = false; footTime = true }
}

private enum class ReadPanel { contents, look, find }
private enum class ReadTab(val label: String) { contents("Contents"), marks("Bookmarks"), lights("Highlights") }
/** where a jump was made from */
private class Spot(val part: Int, val f: Double, val place: Double, val turns: Int = 0)
private class Hit(val id: Int, val part: Int, val nth: Int, val before: String, val word: String, val after: String, val place: String)
/** the reader's colours */
private class Inks(val light: Color, val accent: Color, val paper: Color)

@Composable
fun BookReader(saved: SavedBook, close: () -> Unit) {
    val theme = ReadPrefs.theme; val look = ReadPrefs.look
    val activity = LocalActivity.current
    var pager by remember { mutableStateOf<EpubPager?>(null) }
    var doc by remember { mutableStateOf<PdfBook?>(null) }
    var comic by remember { mutableStateOf(emptyList<File>()) }
    var page by remember { mutableIntStateOf(0) } // PDFs and comics
    var failed by remember { mutableStateOf("") }
    var chrome by remember { mutableStateOf(true) }
    var panel by remember { mutableStateOf<ReadPanel?>(null) }
    var drag by remember { mutableStateOf<Float?>(null) }
    var opened by remember { mutableStateOf(false) }
    var tries by remember { mutableIntStateOf(0) }
    val send = remember { arrayOfNulls<Job>(1) }
    var tab by remember { mutableStateOf(ReadTab.contents) }
    var back by remember { mutableStateOf<Spot?>(null) }
    var noted by remember { mutableStateOf<BookNote?>(null) }
    var landed by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf(emptyList<Hit>()) }
    var looking by remember { mutableStateOf(false) }
    val keys = LocalFocusManager.current; val haptic = LocalHapticFeedback.current; val clip = LocalClipboard.current; val scope = rememberCoroutineScope()

    val pages = doc?.count ?: comic.size
    val isComic = saved.kind == "cbz"
    val ink = hex(if (isComic) ReadTheme.night.ink else theme.ink)
    val dark = isComic || theme.dark
    val light = if (dark) hex(0xF2F2F2) else ink
    val accent = if (dark) Pink else hex(theme.link)
    val inks = Inks(light, accent, if (isComic) Bg else hex(theme.bg))
    val notes = BookStore.notes[saved.id] ?: emptyList()
    fun place(): Double = pager?.let { if (opened || it.ready) it.place else saved.place } ?: if (pages > 1) page / (pages - 1.0) else 0.0

    fun moved() {
        val p = pager
        if (p == null && pages == 0) return
        // opening it only lands where it was left
        val landing = !landed && (p != null || page == maxOf(0, saved.part))
        landed = true
        if (landing) BookStore.landed(saved.id, p?.part ?: page, p?.partPlace ?: 0.0, if (p == null) pages else null)
        else if (p != null) BookStore.moved(saved.id, if (p.atEnd) 1.0 else p.place, p.part, p.partPlace, null)
        else BookStore.moved(saved.id, if (pages > 1) place() else 1.0, page, 0.0, pages)
        // the way back is offered until a few pages have been read here
        back?.let { b -> back = if (b.turns >= 3) null else Spot(b.part, b.f, b.place, b.turns + 1) }
        if (panel == null && chrome && drag == null && opened) chrome = false
        // the server hears once the pages have stopped turning
        send[0]?.cancel()
        send[0] = App.main { delay(8000); BookStore.sync() }
    }
    fun to(p: Int) { val n = p.coerceIn(0, maxOf(0, pages - 1)); if (n != page) { page = n; moved() } }
    fun leave() { back = pager?.let { Spot(it.part, it.partPlace, it.place) } ?: Spot(page, 0.0, place()) }
    fun shut() { keys.clearFocus(); panel = null; chrome = false }
    fun jump(n: BookNote) { leave(); val p = pager; if (p != null) p.open(n) else to(n.part); shut() }
    /** the bookmarks on the page being read */
    val here = notes.filter { n -> !n.isLight && (pager?.let { p -> n.part == p.part && (n.partPlace * p.pages).roundToInt() == p.page } ?: (n.part == page)) }
    fun ribbon() {
        if (here.isNotEmpty()) return BookStore.drop(here.mapTo(HashSet()) { it.id }, saved.id)
        haptic.performHapticFeedback(HapticFeedbackType.ToggleOn)
        val p = pager; val d = doc
        val n = if (p != null) BookNote(part = p.part, partPlace = p.partPlace, place = p.place) else BookNote(part = page, partPlace = 0.0, place = place())
        App.main { BookStore.add(n.copy(text = p?.opening() ?: d?.let { Epub.tidy(it.text(n.part), 90) } ?: ""), saved.id) }
    }
    fun tapped() { keys.clearFocus(); if (panel != null) panel = null else chrome = !chrome }
    val nowMoved by rememberUpdatedState(::moved); val nowTapped by rememberUpdatedState(::tapped); val nowLeave by rememberUpdatedState(::leave)

    LaunchedEffect(tries) {
        val dir = BookStore.dir(saved.id); val book = File(dir, "book")
        // (opened again after the system took the pages away: from where it had got to)
        val b = BookStore.books[saved.id] ?: saved
        when (saved.kind) {
            "epub" -> {
                val e = withContext(Dispatchers.IO) { runCatching { Epub(book) }.getOrNull() }
                if (e == null || activity == null) { failed = BookError.Bad().message; return@LaunchedEffect }
                val p = runCatching { EpubPager(activity, e) }.getOrNull() ?: run { failed = "Android’s web view, which shows the pages, isn’t working on this phone"; return@LaunchedEffect }
                p.onTap = { nowTapped() }; p.onMove = { nowMoved() }; p.onJump = { nowLeave() }
                p.onLight = { BookStore.add(it, saved.id) }; p.onNote = { noted = it }
                p.onGone = { pager = null; p.close(); if (tries < 3) tries++ else failed = BookError.Bad().message }
                p.style(ReadPrefs.look)
                pager = p
                // finished: from the start again
                if (b.done || b.part >= e.parts.size) p.open(0, 0.0)
                else if (b.part < 0) { val (i, f) = e.place(b.place); p.open(i, f) }
                else p.open(b.part, b.partPlace)
            }
            "pdf" -> {
                val d = runCatching { PdfBook.open(File(dir, "book.pdf")) }.getOrNull()
                if (d == null || d.count == 0) { failed = BookError.Locked().message; return@LaunchedEffect }
                page = if (b.done) 0 else b.part.coerceIn(0, d.count - 1)
                doc = d
            }
            else -> {
                val c = withContext(Dispatchers.IO) { Comic.pages(book) }
                if (c.isEmpty()) { failed = BookError.Bad().message; return@LaunchedEffect }
                page = if (b.done) 0 else b.part.coerceIn(0, c.size - 1)
                comic = c
            }
        }
        DebugLog.log("book", "open ${saved.kind} at ${page + 1}/${doc?.count ?: comic.size}")
        delay(1600)
        opened = true
        if (panel == null) chrome = false
    }
    LaunchedEffect(pager, look) { pager?.style(look) }
    LaunchedEffect(pager, ReadPrefs.fades) { pager?.fades = ReadPrefs.fades }
    LaunchedEffect(pager, notes) { pager?.lights = notes }
    // finding
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2) { hits = emptyList(); looking = false; return@LaunchedEffect }
        looking = true
        delay(300)
        val re = Epub.finder(q); val p = pager; val d = doc; val out = mutableListOf<Hit>()
        for (i in 0 until (p?.book?.parts?.size ?: pages)) {
            val text = if (p != null) withContext(Dispatchers.IO) { Epub.words(p.book.parts[i]) } else d?.text(i) ?: ""
            val title = if (p != null) markAt(p.book.marks, i)?.title ?: "Part ${i + 1}" else "Page ${i + 1}"
            withContext(Dispatchers.Default) { re.findAll(text).take(300 - out.size).forEachIndexed { k, m ->
                val a = maxOf(0, m.range.first - 50); val e = m.range.last + 1
                val tidy = { t: String -> t.replace(Regex("[\\s\\u00a0\\ue000]+"), " ") }
                out += Hit(out.size, i, k, (if (a > 0) "…" else "") + tidy(text.substring(a, m.range.first)), tidy(m.value), tidy(text.substring(e, minOf(text.length, e + 80))) + "…", title)
            } }
            if (out.size >= 300) break
        }
        hits = out; looking = false
        DebugLog.log("book", "found ${out.size}")
    }
    // the brightness chosen here is only for reading: Android's own comes back with the screen before
    fun bright(v: Float?) { activity?.window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = v ?: -1f } } }
    DisposableEffect(Unit) { onDispose { bright(null); send[0]?.cancel(); pager?.close(); doc?.close(); App.main { BookStore.sync() } } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { App.main { BookStore.sync() } }
    BackHandler { if (noted != null) noted = null else if (panel != null) { keys.clearFocus(); panel = null } else close() }
    SystemBars(false, chrome, !dark)

    val paper by animateColorAsState(if (isComic) Color.Black else hex(theme.bg), tween(200), label = "paper")
    val glass = rememberGlass()
    // over a page of text the bars are plain: there is nothing in the dark behind them to blur, and it would redraw the page each time
    CompositionLocalProvider(LocalGlass provides if (saved.kind == "epub") null else glass) {
        BoxWithConstraints(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } }.keepScreenOn()) {
            val high = maxHeight; val room = constraints
            Box(Modifier.fillMaxSize().then(if (saved.kind == "epub") Modifier else Modifier.hazeSource(glass)).drawBehind { drawRect(paper) }) {
                val p = pager; val d = doc
                if (p != null) key(p) { AndroidView({ p.host }, Modifier.fillMaxSize()) }
                else if (d != null) {
                    val w = room.maxWidth; val h = room.maxHeight
                    key(w, h) { PhotoPager(remember(d) { PagerSource(d.count, { null }, { i -> d.page(i, (w * 1.25f).toInt(), (h * 1.25f).toInt()) }, { i -> d.fine(i) }, name = { "Page ${it + 1}" }) }, page, { to(it) },
                        Modifier.padding(top = Insets.top, bottom = Insets.bottom), onTap = { tapped() }) }
                } else if (comic.isNotEmpty()) {
                    val c = comic
                    PhotoPager(remember(c) { PagerSource(c.size, { null }, { i -> withContext(Dispatchers.IO) { decodeSmall(c[i], 2600) } }, { i -> FineFile.open(c[i]) }, name = { "Page ${it + 1}" }) }, page, { to(it) },
                        onTap = { x -> if (x < 0.22f) to(page - 1) else if (x > 0.78f) to(page + 1) else tapped() })
                }
            }
            if (failed.isNotEmpty()) Column(Modifier.align(Alignment.Center).padding(40.dp), Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally) {
                Txt(failed, q(16, ink, TextAlign.Center)); Btn("Back", Modifier.widthIn(max = 200.dp), kind = BtnKind.primary, action = close)
            }

            // always there, quietly: how far through
            val quiet = panel == null && !chrome && failed.isEmpty()
            AnimatedVisibility(quiet, Modifier.align(Alignment.BottomCenter).padding(bottom = Insets.bottom + 6.dp), fadeIn(tween(200)), fadeOut(tween(200))) {
                val p = pager
                val t = if (p != null) { val left = p.pages - p.page - 1; "${(p.place * 100).roundToInt()}%  ·  " + if (left == 0) "last page of this part" else (if (ReadPrefs.footTime) p.minutesLeft?.let { "${maxOf(1, it)} min left in this part" } else null) ?: "$left ${if (left == 1) "page" else "pages"} left in this part" }
                else if (pages > 0) "${page + 1} of $pages" else ""
                Txt(t, q(12, ink.copy(alpha = 0.5f)), lines = 1)
            }

            // a ribbon on a bookmarked page
            AnimatedVisibility(!chrome && here.isNotEmpty(), Modifier.align(Alignment.TopEnd).padding(top = Insets.top + 8.dp, end = 22.dp), fadeIn(tween(200)), fadeOut(tween(200))) { Box(Modifier.called("Bookmarked")) { Sym(Icons.Rounded.Bookmark, 24, accent) } }
            AnimatedVisibility(chrome && failed.isEmpty(), Modifier.fillMaxSize(), fadeIn(tween(200)), fadeOut(tween(200))) {
                Box(Modifier.fillMaxSize()) {
                    val backing = (if (isComic) Color.Black else hex(theme.bg)).copy(alpha = 0.94f)
                    fun Modifier.sheet(r: Int): Modifier { val s = RoundedCornerShape(r.dp)
                        // glass at night; on a light page (where glass turns a dull grey) a sheet of the same paper
                        return if (dark && saved.kind == "epub") background(hex(0x1A1A1C).copy(alpha = 0.96f), s).border(1.dp, Color.White.copy(alpha = 0.12f), s) // (over text: nearly solid, or it can't be read)
                        else if (dark) glass(s, Bg.copy(alpha = 0.5f)) else dropShadow(s, androidx.compose.ui.graphics.shadow.Shadow(12.dp, Color.Black.copy(alpha = 0.14f), offset = androidx.compose.ui.unit.DpOffset(0.dp, 3.dp))).background(hex(theme.bg), s).border(1.dp, ink.copy(alpha = 0.14f), s)
                    }
                    @Composable fun Disc(icon: ImageVector, label: String, sz: Int, on: Boolean = false, action: () -> Unit) =
                        Box(Modifier.tap(label = label, action = action).size(44.dp).sheet(22), Alignment.Center) { Sym(icon, sz, if (on) accent else if (dark) Color.White else ink) }

                    Row(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(backing, backing, backing.copy(alpha = 0f)))).padding(horizontal = 16.dp).padding(top = Insets.top + 4.dp, bottom = 14.dp),
                        Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        Disc(Icons.Rounded.KeyboardArrowDown, "Close", 28, action = close)
                        Column(Modifier.weight(1f), Arrangement.spacedBy(1.dp), Alignment.CenterHorizontally) {
                            Txt(saved.title, q(16, light, TextAlign.Center), lines = 1)
                            saved.author?.let { Txt(it, q(12, light.copy(alpha = 0.7f), TextAlign.Center), lines = 1) }
                        }
                        Disc(if (here.isEmpty()) Icons.Rounded.BookmarkBorder else Icons.Rounded.Bookmark, if (here.isEmpty()) "Bookmark this page" else "Remove the bookmark", 22, here.isNotEmpty()) { ribbon() }
                        Disc(Icons.Rounded.FormatSize, "Reading settings", 22, panel == ReadPanel.look) { panel = if (panel == ReadPanel.look) null else ReadPanel.look }
                    }

                    if (panel == ReadPanel.find) Box(Modifier.align(Alignment.TopCenter).padding(horizontal = 16.dp).padding(top = Insets.top + 66.dp).widthIn(max = 560.dp).fillMaxWidth().sheet(26).pointerInput(Unit) { detectTapGestures { } }) {
                        Finder(query, { query = it }, hits, looking, high * 0.36f, inks, { keys.clearFocus(); panel = null }) { h -> leave(); val p = pager; if (p != null) p.open(Epub.pattern(query.trim()), h.nth, h.part) else to(h.part); shut() }
                    } else Column(Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp).padding(bottom = Insets.bottom + 6.dp).widthIn(max = 560.dp).fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
                        val b = back
                        if (b != null && panel == null) Row(Modifier.tap { val p = pager; if (p != null) p.open(BookNote(part = b.part, partPlace = b.f, place = b.place)) else to(b.part); back = null }.sheet(20).padding(horizontal = 16.dp).height(40.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                            Sym(Icons.AutoMirrored.Rounded.Undo, 18, light); Txt("Back to " + if (pager != null) "${(b.place * 100).roundToInt()}%" else "page ${b.part + 1}", q(14, light), lines = 1)
                        }
                        AnimatedContent(panel, Modifier.fillMaxWidth().sheet(26).pointerInput(Unit) { detectTapGestures { } }, // a tap between the buttons isn't one on the page
                            transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) using SizeTransform(true) { _, _ -> spring(0.88f, 341f) } }, contentAlignment = Alignment.BottomCenter, label = "panel") { which ->
                            val p = pager
                            if (which == ReadPanel.contents) Contents(p, page, notes, tab, { tab = it }, high * 0.52f, inks, { m -> leave(); p?.open(m); shut() }, ::jump) { BookStore.drop(setOf(it.id), saved.id) }
                            else if (which == ReadPanel.look) Look(saved.kind, high * 0.5f, dark, inks, ::bright)
                            else Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(58.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                                @Composable fun Tool(icon: ImageVector, label: String, action: () -> Unit) = Box(Modifier.tap(label = label, action = action).size(40.dp, 54.dp), Alignment.Center) { Sym(icon, 24, light) }
                                Tool(Icons.AutoMirrored.Rounded.FormatListBulleted, "Contents, bookmarks and highlights") { tab = if (p == null || p.book.marks.isEmpty()) ReadTab.marks else ReadTab.contents; panel = ReadPanel.contents }
                                if (p != null || (doc != null && PdfBook.READS)) Tool(Icons.Rounded.Search, "Search in the book") { panel = ReadPanel.find }
                                ReadSlider(drag ?: place().toFloat(), accent, light.copy(alpha = 0.22f), Modifier.weight(1f).padding(start = 4.dp), { drag = it }) {
                                    val f = drag
                                    drag = null
                                    if (f != null) { leave(); if (p != null) p.go(minOf(f.toDouble(), 0.9999)) else to((f * maxOf(0, pages - 1)).roundToInt()) }
                                }
                                Txt(if (p != null) "${((drag?.toDouble() ?: place()) * 100).roundToInt()}%" else "${(drag?.let { (it * maxOf(0, pages - 1)).roundToInt() } ?: page) + 1}/$pages", q(14, light, TextAlign.End), Modifier.widthIn(min = 44.dp), 1)
                            }
                        }
                    }
                }
            }
            noted?.let { n ->
                AlertDialog({ noted = null }, containerColor = hex(0x1D1D20), shape = RoundedCornerShape(28.dp), text = { Txt(n.text, q(16, hex(0xD4D4D4)), lines = 8) },
                    dismissButton = { Txt("Remove highlight", q(16, Danger), Modifier.tap { BookStore.drop(setOf(n.id), saved.id); noted = null }.padding(12.dp)) },
                    confirmButton = { Txt("Copy", q(16, Pink), Modifier.tap { scope.launch { clip.setClipEntry(ClipEntry(android.content.ClipData.newPlainText("Highlight", n.text))) }; noted = null }.padding(12.dp)) })
            }
        }
    }
}

/** How far through the book: dragged, or tapped anywhere along it. */
@Composable
private fun ReadSlider(value: Float, color: Color, track: Color, modifier: Modifier, onChange: (Float) -> Unit, name: String = "Place in the book", onDone: () -> Unit) {
    val change by rememberUpdatedState(onChange); val done by rememberUpdatedState(onDone); val now by rememberUpdatedState(value)
    Box(modifier.height(48.dp).semantics {
        contentDescription = name
        progressBarRangeInfo = ProgressBarRangeInfo(now.coerceIn(0f, 1f), 0f..1f)
        setProgress { change(it.coerceIn(0f, 1f)); done(); true }
    }.pointerInput(Unit) {
        val r = 11.dp.toPx()
        fun at(x: Float) = ((x - r) / (size.width - 2 * r)).coerceIn(0f, 1f)
        awaitEachGesture {
            val d = awaitFirstDown(); d.consume()
            // the knob is taken along from where it is; a tap elsewhere brings it there
            val knob = r + now * (size.width - 2 * r); val lead = if (abs(d.position.x - knob) < 24.dp.toPx()) knob - d.position.x else 0f
            change(at(d.position.x + lead))
            while (true) { val c = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break; if (!c.pressed) break; if (c.positionChange() != Offset.Zero) { change(at(c.position.x + lead)); c.consume() } }
            done()
        }
    }.drawBehind {
        val r = 11.dp.toPx(); val h = 4.dp.toPx(); val y = this.size.height / 2; val x = r + value.coerceIn(0f, 1f) * (this.size.width - 2 * r); val c = CornerRadius(h / 2)
        drawRoundRect(track, Offset(0f, y - h / 2), Size(this.size.width, h), c)
        drawRoundRect(color, Offset(0f, y - h / 2), Size(x, h), c)
        drawCircle(Color.Black.copy(alpha = 0.18f), r + 1.dp.toPx(), Offset(x, y + 1.dp.toPx())); drawCircle(Color.White, r, Offset(x, y))
    })
}

@Composable
private fun Pill(t: String, on: Boolean, inks: Inks, modifier: Modifier = Modifier, style: (TextStyle) -> TextStyle = { it }, action: () -> Unit) =
    Box(modifier.semantics { selected = on }.tap(action = action).height(42.dp).background(if (on) inks.accent else inks.light.copy(alpha = 0.1f), CircleShape).padding(horizontal = 8.dp), Alignment.Center) { Txt(t, style(q(15, if (on) inks.paper else inks.light, TextAlign.Center)), lines = 1) }

/** The book's contents, its bookmarks and its highlights. */
@Composable
private fun Contents(p: EpubPager?, page: Int, notes: List<BookNote>, tab: ReadTab, pick: (ReadTab) -> Unit, high: androidx.compose.ui.unit.Dp, inks: Inks, open: (Epub.Mark) -> Unit, jump: (BookNote) -> Unit, drop: (BookNote) -> Unit) = Column(Modifier.fillMaxWidth().height(high)) {
    val marks = p?.book?.marks ?: emptyList()
    Row(Modifier.padding(horizontal = 14.dp).padding(top = 14.dp, bottom = 4.dp), Arrangement.spacedBy(8.dp)) {
        for (t in ReadTab.entries) if (t == ReadTab.marks || (if (t == ReadTab.contents) marks.isNotEmpty() else p != null)) Pill(t.label, t == tab, inks, Modifier.weight(1f)) { pick(t) }
    }
    if (tab == ReadTab.contents) {
        val at = remember { markAt(marks, p?.part ?: page)?.id }
        LazyColumn(Modifier.fillMaxSize(), rememberLazyListState(maxOf(0, (at ?: 0) - 3)), PaddingValues(vertical = 8.dp)) {
            items(marks, { it.id }) { m ->
                Box(Modifier.fillMaxWidth().tap { open(m) }.heightIn(min = 44.dp).padding(start = 20.dp + 16.dp * minOf(3, m.depth), end = 20.dp, top = 11.dp, bottom = 11.dp), Alignment.CenterStart) { Txt(m.title, q(16, if (m.id == at) inks.accent else inks.light), lines = 2) }
            }
        }
        return@Column
    }
    val mine = notes.filter { it.isLight == (tab == ReadTab.lights) }
    if (mine.isEmpty()) Box(Modifier.fillMaxSize().padding(30.dp), Alignment.Center) { Txt(if (tab == ReadTab.marks) "Tap the ribbon at the top to bookmark a page." else "Hold a word, choose the passage, then tap Highlight.", q(15, inks.light.copy(alpha = 0.7f), TextAlign.Center)) }
    else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 6.dp)) {
        items(mine, { it.id }) { n ->
            Row(Modifier.animateItem().fillMaxWidth().padding(start = 20.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f).tap { jump(n) }, Arrangement.spacedBy(3.dp)) {
                    Txt(n.text.ifEmpty { "Bookmark" }, q(15, inks.light), lines = 3)
                    Txt(if (p != null) listOfNotNull(markAt(marks, n.part)?.title, "${(n.place * 100).roundToInt()}%").joinToString(" · ") else "Page ${n.part + 1}", q(12, inks.light.copy(alpha = 0.6f)), lines = 1)
                }
                Box(Modifier.tap(label = "Remove") { drop(n) }.size(44.dp), Alignment.Center) { Sym(Icons.Rounded.Close, 18, inks.light.copy(alpha = 0.6f)) }
            }
        }
    }
}

/** the chapter a part belongs to: the first heading in it, not one further down */
private fun markAt(marks: List<Epub.Mark>, part: Int) = marks.firstOrNull { it.part == part } ?: marks.lastOrNull { it.part < part }

/** Looking for words in the book. */
@Composable
private fun Finder(query: String, type: (String) -> Unit, hits: List<Hit>, looking: Boolean, most: androidx.compose.ui.unit.Dp, inks: Inks, close: () -> Unit, open: (Hit) -> Unit) = Column(Modifier.fillMaxWidth()) {
    val want = remember { FocusRequester() }; val keys = LocalFocusManager.current
    LaunchedEffect(Unit) { want.requestFocus() }
    Row(Modifier.height(56.dp).padding(start = 18.dp, end = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Sym(Icons.Rounded.Search, 22, inks.light.copy(alpha = 0.6f))
        BasicTextField(query, type, Modifier.weight(1f).focusRequester(want).called("Search in this book"), textStyle = q(16, inks.light), singleLine = true, cursorBrush = SolidColor(inks.accent),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search), keyboardActions = KeyboardActions { keys.clearFocus() },
            decorationBox = { f -> Box(contentAlignment = Alignment.CenterStart) { if (query.isEmpty()) Txt("Search in this book", q(16, inks.light.copy(alpha = 0.5f)), lines = 1); f() } })
        if (looking) Spinner(inks.light)
        Box(Modifier.tap(label = "Close the search", action = close).size(40.dp, 44.dp), Alignment.Center) { Sym(Icons.Rounded.Close, 20, inks.light) }
    }
    if (query.trim().length < 2 || (hits.isEmpty() && looking)) return@Column
    if (hits.isEmpty()) { Txt("Nothing found", q(15, inks.light.copy(alpha = 0.7f), TextAlign.Center), Modifier.fillMaxWidth().padding(bottom = 18.dp)); return@Column }
    val st = rememberLazyListState()
    LaunchedEffect(st) { snapshotFlow { st.isScrollInProgress }.collect { if (it) keys.clearFocus() } }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = most), st, PaddingValues(bottom = 8.dp)) {
        items(hits, { it.id }) { h ->
            Column(Modifier.fillMaxWidth().tap { open(h) }.padding(horizontal = 20.dp, vertical = 9.dp), Arrangement.spacedBy(3.dp)) {
                BasicText(buildAnnotatedString { append(h.before); withStyle(SpanStyle(inks.accent)) { append(h.word) }; append(h.after) }, style = q(15, inks.light), maxLines = 3, overflow = TextOverflow.Ellipsis)
                Txt(h.place, q(12, inks.light.copy(alpha = 0.6f)), lines = 1)
            }
        }
    }
}

/** Reading settings. */
@Composable
private fun Look(kind: String, high: androidx.compose.ui.unit.Dp, dark: Boolean, inks: Inks, bright: (Float?) -> Unit) = Column(Modifier.fillMaxWidth().heightIn(max = high).verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(14.dp)) {
    val theme = ReadPrefs.theme; val soft = (if (dark) Color.White else inks.light).copy(alpha = 0.1f)
    val win = LocalActivity.current?.window; val res = LocalContext.current.contentResolver
    var level by remember { mutableFloatStateOf(win?.attributes?.screenBrightness?.takeIf { it >= 0 } ?: runCatching { android.provider.Settings.System.getInt(res, android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f }.getOrDefault(0.5f)) }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Sym(Icons.Rounded.BrightnessLow, 22, inks.light)
        ReadSlider(level, inks.accent, inks.light.copy(alpha = 0.22f), Modifier.weight(1f), { level = it; bright(it.coerceAtLeast(0.01f)) }, "Brightness") {}
        Sym(Icons.Rounded.BrightnessHigh, 22, inks.light)
    }
    if (kind != "cbz") Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (t in ReadTheme.entries) Box(Modifier.weight(1f).semantics { selected = t == theme }.tap { ReadPrefs.theme = t }.height(44.dp).background(hex(t.bg), CircleShape).border(if (t == theme) 2.dp else 1.dp, if (t == theme) hex(t.link) else hex(t.ink, 0.2f), CircleShape), Alignment.Center) { Txt(t.label, q(15, hex(t.ink)), lines = 1) }
    }
    if (kind != "epub") return@Column
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        @Composable fun Step(icon: ImageVector, label: String, by: Int) = Box(Modifier.weight(1f).tap(label = label) { ReadPrefs.size = (ReadPrefs.size + by).coerceIn(70, 220) }.height(44.dp).background(soft, CircleShape), Alignment.Center) { Sym(icon, 22, inks.light) }
        Step(Icons.Rounded.TextDecrease, "Smaller text", -10)
        Txt("${ReadPrefs.size}%", q(15, inks.light, TextAlign.Center), Modifier.width(70.dp), 1)
        Step(Icons.Rounded.TextIncrease, "Larger text", 10)
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        for (f in ReadFont.entries) Pill(f.label, f == ReadPrefs.font, inks, Modifier.widthIn(min = 76.dp), { if (f.face.isEmpty()) it else it.copy(fontFamily = FontFamily(android.graphics.Typeface.create(f.face, android.graphics.Typeface.NORMAL))) }) { ReadPrefs.font = f }
    }
    @Composable fun Choice(title: String, names: List<String>, now: Int, set: (Int) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Txt(title, q(13, inks.light.copy(alpha = 0.65f)), lines = 1)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { names.forEachIndexed { i, n -> Pill(n, i == now, inks, Modifier.weight(1f)) { set(i) } } }
    }
    Choice("Line spacing", listOf("Close", "Normal", "Open"), ReadPrefs.lines) { ReadPrefs.lines = it }
    Choice("Margins", listOf("Narrow", "Normal", "Wide"), ReadPrefs.margin) { ReadPrefs.margin = it }
    Choice("Page turn", listOf("Slide", "Fade"), if (ReadPrefs.fades) 1 else 0) { ReadPrefs.fades = it == 1 }
    Choice("At the bottom", listOf("Time left", "Pages left"), if (ReadPrefs.footTime) 0 else 1) { ReadPrefs.footTime = it == 0 }
    Choice("Bold text", listOf("Off", "On"), if (ReadPrefs.bold) 1 else 0) { ReadPrefs.bold = it == 1 }
    Choice("Even right edge", listOf("Off", "On"), if (ReadPrefs.justify) 1 else 0) { ReadPrefs.justify = it == 1 }
    Box(Modifier.fillMaxWidth().tap { ReadPrefs.reset() }.height(44.dp), Alignment.Center) { Txt("Reset", q(15, inks.accent)) }
}
