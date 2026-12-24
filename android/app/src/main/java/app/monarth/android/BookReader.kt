package app.monarth.android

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
}

private enum class ReadPanel { contents, look }

@Composable
fun BookReader(saved: SavedBook, close: () -> Unit) {
    val theme = ReadPrefs.theme; val font = ReadPrefs.font; val size = ReadPrefs.size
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

    val pages = doc?.count ?: comic.size
    val isComic = saved.kind == "cbz"
    val ink = hex(if (isComic) ReadTheme.night.ink else theme.ink)
    val dark = isComic || theme == ReadTheme.night
    val light = if (dark) hex(0xF2F2F2) else ink
    val accent = if (dark) Pink else hex(theme.link)
    fun place(): Double = pager?.let { if (opened || it.ready) it.place else saved.place } ?: if (pages > 1) page / (pages - 1.0) else 0.0

    fun moved() {
        val p = pager
        if (p == null && pages == 0) return
        if (p != null) BookStore.moved(saved.id, if (p.atEnd) 1.0 else p.place, p.part, p.partPlace, null)
        else BookStore.moved(saved.id, if (pages > 1) place() else 1.0, page, 0.0, pages)
        if (panel == null && chrome && drag == null && opened) chrome = false
        // the server hears once the pages have stopped turning
        send[0]?.cancel()
        send[0] = App.main { delay(8000); BookStore.sync() }
    }
    fun to(p: Int) { val n = p.coerceIn(0, maxOf(0, pages - 1)); if (n != page) { page = n; moved() } }
    fun tapped() { if (panel != null) panel = null else chrome = !chrome }
    val nowMoved by rememberUpdatedState(::moved); val nowTapped by rememberUpdatedState(::tapped)

    LaunchedEffect(tries) {
        val dir = BookStore.dir(saved.id); val book = File(dir, "book")
        // (opened again after the system took the pages away: from where it had got to)
        val b = BookStore.books[saved.id] ?: saved
        when (saved.kind) {
            "epub" -> {
                val e = withContext(Dispatchers.IO) { runCatching { Epub(book) }.getOrNull() }
                if (e == null || activity == null) { failed = BookError.Bad().message; return@LaunchedEffect }
                val p = runCatching { EpubPager(activity, e) }.getOrNull() ?: run { failed = "Android’s web view, which shows the pages, isn’t working on this phone"; return@LaunchedEffect }
                p.onTap = { nowTapped() }; p.onMove = { nowMoved() }
                p.onGone = { pager = null; p.close(); if (tries < 3) tries++ else failed = BookError.Bad().message }
                p.style(ReadPrefs.theme, ReadPrefs.font, ReadPrefs.size)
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
    LaunchedEffect(pager, theme, font, size) { pager?.style(theme, font, size) }
    DisposableEffect(Unit) { onDispose { send[0]?.cancel(); pager?.close(); doc?.close(); App.main { BookStore.sync() } } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { App.main { BookStore.sync() } }
    BackHandler { if (panel != null) panel = null else close() }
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
                val t = if (p != null) { val left = p.pages - p.page - 1; "${(p.place * 100).roundToInt()}%  ·  " + if (left == 0) "last page of this part" else "$left ${if (left == 1) "page" else "pages"} left in this part" }
                else if (pages > 0) "${page + 1} of $pages" else ""
                Txt(t, q(12, ink.copy(alpha = 0.5f)), lines = 1)
            }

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
                        if (isComic) Spacer(Modifier.size(44.dp)) else Disc(Icons.Rounded.FormatSize, "Text and colours", 22, panel == ReadPanel.look) { panel = if (panel == ReadPanel.look) null else ReadPanel.look }
                    }

                    AnimatedContent(panel, Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp).padding(bottom = Insets.bottom + 6.dp).widthIn(max = 560.dp).fillMaxWidth().sheet(26)
                        .pointerInput(Unit) { detectTapGestures { } }, // a tap between the buttons isn't one on the page
                        transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) using SizeTransform(true) { _, _ -> spring(0.88f, 341f) } }, contentAlignment = Alignment.BottomCenter, label = "panel") { which ->
                        val p = pager
                        if (which == ReadPanel.contents && p != null) Contents(p, high * 0.55f, accent, if (dark) hex(0xE6E6E6) else ink) { m -> p.open(m); panel = null; chrome = false }
                        else if (which == ReadPanel.look) Look(theme, font, size, saved.kind == "epub", dark, light, accent)
                        else Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(58.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                            if (p != null && p.book.marks.isNotEmpty()) Box(Modifier.tap(label = "Contents") { panel = ReadPanel.contents }.size(40.dp, 54.dp), Alignment.Center) { Sym(Icons.AutoMirrored.Rounded.FormatListBulleted, 24, light) }
                            ReadSlider(drag ?: place().toFloat(), accent, light.copy(alpha = 0.22f), Modifier.weight(1f), { drag = it }) {
                                val f = drag
                                drag = null
                                if (f != null) { if (p != null) p.go(minOf(f.toDouble(), 0.9999)) else to((f * maxOf(0, pages - 1)).roundToInt()) }
                            }
                            Txt(if (p != null) "${((drag?.toDouble() ?: place()) * 100).roundToInt()}%" else "${(drag?.let { (it * maxOf(0, pages - 1)).roundToInt() } ?: page) + 1}/$pages", q(14, light, TextAlign.End), Modifier.widthIn(min = 44.dp), 1)
                        }
                    }
                }
            }
        }
    }
}

/** How far through the book: dragged, or tapped anywhere along it. */
@Composable
private fun ReadSlider(value: Float, color: Color, track: Color, modifier: Modifier, onChange: (Float) -> Unit, onDone: () -> Unit) {
    val change by rememberUpdatedState(onChange); val done by rememberUpdatedState(onDone); val now by rememberUpdatedState(value)
    Box(modifier.height(48.dp).semantics {
        contentDescription = "Place in the book"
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
private fun Contents(p: EpubPager, most: androidx.compose.ui.unit.Dp, on: Color, ink: Color, open: (Epub.Mark) -> Unit) {
    val marks = p.book.marks
    val here = remember { marks.lastOrNull { it.part <= p.part }?.id }
    val st = rememberLazyListState(maxOf(0, (here ?: 0) - 4))
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = most), st, PaddingValues(vertical = 8.dp)) {
        items(marks, { it.id }) { m ->
            Box(Modifier.fillMaxWidth().tap { open(m) }.heightIn(min = 44.dp).padding(start = 20.dp + 16.dp * minOf(3, m.depth), end = 20.dp, top = 11.dp, bottom = 11.dp), Alignment.CenterStart) { Txt(m.title, q(16, if (m.id == here) on else ink), lines = 2) }
        }
    }
}

@Composable
private fun Look(theme: ReadTheme, font: ReadFont, size: Int, text: Boolean, dark: Boolean, ink: Color, accent: Color) = Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(14.dp)) {
    val soft = (if (dark) Color.White else ink).copy(alpha = 0.1f)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (t in ReadTheme.entries) Box(Modifier.weight(1f).tap { ReadPrefs.theme = t }.height(44.dp).background(hex(t.bg), CircleShape).border(if (t == theme) 2.dp else 1.dp, if (t == theme) hex(t.link) else hex(t.ink, 0.2f), CircleShape), Alignment.Center) { Txt(t.label, q(15, hex(t.ink)), lines = 1) }
    }
    if (!text) return@Column
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (f in ReadFont.entries) Box(Modifier.weight(1f).tap { ReadPrefs.font = f }.height(44.dp).background(if (f == font) accent else soft, CircleShape), Alignment.Center) {
            val s = q(15, if (f == font) (if (dark) Bg else hex(theme.bg)) else ink)
            Txt(f.label, when (f) { ReadFont.serif -> s.copy(fontFamily = FontFamily.Serif); ReadFont.sans -> s.copy(fontFamily = FontFamily.SansSerif); ReadFont.book -> s }, lines = 1)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        @Composable fun Step(icon: ImageVector, label: String, by: Int) = Box(Modifier.weight(1f).tap(label = label) { ReadPrefs.size = (ReadPrefs.size + by).coerceIn(70, 220) }.height(44.dp).background(soft, CircleShape), Alignment.Center) { Sym(icon, 22, ink) }
        Step(Icons.Rounded.TextDecrease, "Smaller text", -10)
        Txt("$size%", q(15, ink, TextAlign.Center), Modifier.width(70.dp), 1)
        Step(Icons.Rounded.TextIncrease, "Larger text", 10)
    }
}
