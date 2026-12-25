package app.monarth.android

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil

// MARK: - Colours and fonts

val Pink = Color(0xFFF8CCCC)
val Bg = Color(0xFF0C0C0E)
val Surface = Color(0xFF181818)
val SurfaceHi = Color(0xFF1D1D20)
val MidText = Color(0xFFBABABA)
val DimText = Color(0xFF868686)
val Danger = Color(0xFFFF8A8A)
/** Swift's Color(hex: 0x..., alpha:) */
fun hex(v: Long, alpha: Float = 1f): Color = Color(0xFF000000 or v).copy(alpha = alpha)

val Questrial = FontFamily(Font(R.font.questrial))
val LatoBlack = FontFamily(Font(R.font.lato_black, FontWeight.Black))

/** Swift's .font(.q(size)): Questrial. */
fun q(size: Number, color: Color = Color.White, align: TextAlign = TextAlign.Start, shadow: Shadow? = null) =
    TextStyle(fontFamily = Questrial, fontSize = size.toFloat().sp, color = color, textAlign = align, shadow = shadow)
/** Swift's .font(.lato(size)); with the font's joined f+i letters kept apart, for the lyrics. */
fun lato(size: Number, color: Color = Color.White, align: TextAlign = TextAlign.Start) =
    TextStyle(fontFamily = LatoBlack, fontWeight = FontWeight.Black, fontSize = size.toFloat().sp, color = color, textAlign = align, fontFeatureSettings = "liga 0, clig 0")

@Composable
fun Txt(text: String, style: TextStyle, modifier: Modifier = Modifier, lines: Int = Int.MAX_VALUE) =
    BasicText(text, modifier, style, overflow = TextOverflow.Ellipsis, maxLines = lines)

/** Bold for Questrial, which has no bold of its own: drawn again a fraction to the right and down (Swift's .heavy()). */
fun Modifier.heavy(by: Float = 0.7f): Modifier = drawWithContent {
    drawContent()
    drawContext.canvas.save(); drawContext.transform.translate(by.dp.toPx(), 0f); drawContent(); drawContext.canvas.restore()
    drawContext.canvas.save(); drawContext.transform.translate(by.dp.toPx() / 2, by.dp.toPx() / 3); drawContent(); drawContext.canvas.restore()
}

// MARK: - Icons

private val pathCache = ConcurrentHashMap<String, Path>()
/** an SVG path (parsed once, kept) */
fun svg(d: String): Path = pathCache.getOrPut(d) { runCatching { PathParser().parsePathString(d).toPath() }.getOrDefault(Path()) }

/** One SVG path at `size`; `stroke` above 0 draws its line (in the path's own units) instead of filling it. */
@Composable
fun Svg(d: String, size: Dp, color: Color, modifier: Modifier = Modifier, box: Float = 24f, stroke: Float = 0f) =
    Box(modifier.size(size).drawBehind { scale(this.size.minDimension / box, Offset.Zero) { drawPath(svg(d), color, style = if (stroke > 0) Stroke(stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round) else androidx.compose.ui.graphics.drawscope.Fill) } })

/** One of the app's glyphs (Ic) at `size`. */
@Composable fun Icon(name: String, size: Number = 24, color: Color = Color.White, modifier: Modifier = Modifier) = Sym(Ic.named(name) ?: Ic.info, size, color, modifier)

/** An icon as Icons.kt has it: a part drawn as a line, a solid part (traced, so its corners are soft) and one with holes. */
fun glyph(name: String, line: String, solid: String, holed: String): ImageVector = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
    val ink = androidx.compose.ui.graphics.SolidColor(Color.Black); val cap = androidx.compose.ui.graphics.StrokeCap.Round; val join = androidx.compose.ui.graphics.StrokeJoin.Round
    if (holed.isNotEmpty()) addPath(androidx.compose.ui.graphics.vector.addPathNodes(holed), androidx.compose.ui.graphics.PathFillType.EvenOdd, fill = ink)
    if (solid.isNotEmpty()) addPath(androidx.compose.ui.graphics.vector.addPathNodes(solid), fill = ink, stroke = ink, strokeLineWidth = 2f, strokeLineCap = cap, strokeLineJoin = join)
    if (line.isNotEmpty()) addPath(androidx.compose.ui.graphics.vector.addPathNodes(line), stroke = ink, strokeLineWidth = 2f, strokeLineCap = cap, strokeLineJoin = join)
}.build()

/** One of the app's icons (Ic.*). */
@Composable
fun Sym(v: ImageVector, size: Number = 20, color: Color = Color.White, modifier: Modifier = Modifier) {
    val p = rememberVectorPainter(v)
    Box(modifier.size(size.toFloat().dp).drawBehind { with(p) { draw(this@drawBehind.size, colorFilter = ColorFilter.tint(color)) } })
}

// MARK: - Taps

/** A plain tap with the app's own press look (a little see-through while held), no ripple. `long`: press and hold. */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.tap(enabled: Boolean = true, long: (() -> Unit)? = null, press: Boolean = true, label: String? = null, action: () -> Unit): Modifier = composed {
    val src = remember { MutableInteractionSource() }
    val down by src.collectIsPressedAsState()
    val h = LocalHapticFeedback.current
    graphicsLayer { alpha = if (press && down) 0.75f else 1f; compositingStrategy = CompositingStrategy.ModulateAlpha }
        .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier) // the name a screen reader says
        .combinedClickable(src, null, enabled, null, Role.Button, onLongClick = long?.let { f -> { h.performHapticFeedback(HapticFeedbackType.LongPress); f() } }, onClick = action)
}

/** greyed out and untappable when offline, unless `ok` (something on the phone) */
fun Modifier.offline(ok: () -> Boolean): Modifier = composed {
    if (Net.online || ok()) this else graphicsLayer { alpha = 0.35f }.drawWithContent {
        drawIntoCanvas { c ->
            c.saveLayer(Rect(0f, 0f, size.width, size.height), Paint().apply { colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) })
            drawContent(); c.restore()
        }
    }.pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial).changes.forEach { it.consume() } } }
}

// MARK: - Text and buttons

@Composable
fun H2(text: String, first: Boolean = false, modifier: Modifier = Modifier) =
    Txt(text, q(20, Pink, shadow = Shadow(Color.Black, Offset(0f, 2f), 10f)), modifier.padding(start = 28.dp, top = if (first) 70.dp else 36.dp).fillMaxWidth().heavy())

@Composable
fun Note(text: String, error: Boolean = false) = Txt(text, q(15, if (error) Danger else DimText), Modifier.padding(horizontal = 16.dp).padding(top = 16.dp).fillMaxWidth())

@Composable fun Spinner(color: Color = Pink, size: Dp = 20.dp, width: Dp = 2.dp) = CircularProgressIndicator(Modifier.size(size), color, width)

enum class BtnKind { primary, alt, danger }
private fun fg(k: BtnKind) = when (k) { BtnKind.primary -> Bg; BtnKind.danger -> hex(0x2A0A0A); else -> Pink }
private fun bg(k: BtnKind) = when (k) { BtnKind.primary -> Pink; BtnKind.danger -> Danger; else -> SurfaceHi }

@Composable
fun Btn(label: String, modifier: Modifier = Modifier, icon: String? = null, kind: BtnKind = BtnKind.alt, busy: Boolean = false, disabled: Boolean = false, action: () -> Unit = {}) =
    Row(modifier.fillMaxWidth().alpha(if (disabled) 0.55f else 1f).tap(!disabled && !busy, action = action).clip(CircleShape).background(bg(kind)).heightIn(min = 44.dp).padding(horizontal = 20.dp),
        Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        if (busy) Spinner(fg(kind)) else if (icon != null) Icon(icon, 20, fg(kind))
        if (label.isNotEmpty()) Txt(label, q(16, fg(kind)), lines = 1)
    }

/** One of a row of buttons that share the line; one whose words do not fit shows only its icon. `menu` opens from it instead of a tap. */
class Act(val id: String, val icon: String, val label: String, val kind: BtnKind = BtnKind.alt, val iconOnly: Boolean = false, val keep: Boolean = false,
          val disabled: Boolean = false, val busy: Boolean = false, val menu: (@Composable (close: () -> Unit) -> Unit)? = null, val action: () -> Unit = {})

@Composable
fun ActionRow(items: List<Act>, modifier: Modifier = Modifier, gap: Dp = 10.dp) = BoxWithConstraints(modifier.fillMaxWidth()) {
    val m = rememberTextMeasurer(); val d = LocalDensity.current
    val total = maxWidth
    val small = remember(items.map { it.id + it.label + it.iconOnly }, total) {
        val out = items.filter { it.iconOnly }.map { it.id }.toMutableSet()
        fun need(x: Act) = 60.dp + with(d) { ceil(m.measure(x.label, q(16)).size.width.toFloat()).toDp() }
        for (n in 0..items.size) {
            val open = items.filter { it.id !in out }
            val share = (total - gap * (items.size - 1) - 44.dp * out.size) / maxOf(1, open.size)
            out += (open.firstOrNull { !it.keep && need(it) > share } ?: break).id
        }
        out
    }
    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
        for (x in items) {
            val ico = x.id in small
            var open by remember(x.id) { mutableStateOf(false) }
            Box(if (ico) Modifier.width(44.dp) else Modifier.weight(1f)) {
                Row(Modifier.fillMaxWidth().alpha(if (x.disabled) 0.55f else 1f).tap(!x.disabled && !x.busy, label = x.label) { if (x.menu != null) open = true else x.action() }
                    .clip(CircleShape).background(bg(x.kind)).height(44.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                    if (x.busy) Spinner(fg(x.kind)) else Icon(x.icon, 20, fg(x.kind))
                    if (!ico) Txt(x.label, q(16, fg(x.kind)), lines = 1)
                }
                x.menu?.let { menu -> Menu(open, { open = false }) { menu { open = false } } }
            }
        }
    }
}

// MARK: - Menus (a dark rounded list; iPhone's context menus and pull-down buttons)

@Composable
fun Menu(open: Boolean, close: () -> Unit, modifier: Modifier = Modifier, offset: androidx.compose.ui.unit.DpOffset = androidx.compose.ui.unit.DpOffset.Zero, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) =
    androidx.compose.material3.DropdownMenu(open, close, modifier, offset, containerColor = hex(0x222226), shape = RoundedCornerShape(18.dp), content = content)

@Composable
fun MenuItem(label: String, icon: ImageVector? = null, checked: Boolean = false, danger: Boolean = false, enabled: Boolean = true, action: () -> Unit) {
    val c = if (danger) Danger else hex(0xECECEC)
    androidx.compose.material3.DropdownMenuItem(text = { Txt(label, q(16, c), lines = 2) }, onClick = action, enabled = enabled,
        leadingIcon = icon?.let { v -> { Sym(v, 20, c) } }, trailingIcon = if (checked) { { Icon("check", 18, Pink) } } else null)
}

// MARK: - Loading and errors

/** A load that failed (no connection, or an error from the server), or one still going after 5 seconds. */
@Composable
fun ErrorBox(retry: suspend () -> Unit) {
    var busy by remember { mutableStateOf(false) }
    val s = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().padding(vertical = 30.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
        val off = !Net.online
        Sym(if (off) Ic.wifiOff else Ic.warning, 30, DimText)
        Txt(if (off) "You're offline" else "An error has occurred", q(18, DimText))
        Btn(if (busy) "Reloading…" else "Reload", Modifier.width(170.dp), busy = busy) { s.launch { busy = true; retry(); busy = false } }
        if (off) Btn("Open downloads", Modifier.width(210.dp)) { Nav.root(Lib.downloads) }
    }
}

/** What a section shows until its content is in: the skeleton while it loads, and ErrorBox once it failed or took 5 seconds. */
@Composable
fun LoadGate(failed: Boolean, retry: suspend () -> Unit, skeleton: @Composable () -> Unit) {
    var slow by remember { mutableStateOf(false) }
    if (failed || slow) ErrorBox { slow = false; retry() } else { skeleton(); LaunchedEffect(Unit) { delay(5000); slow = true } }
}

@Composable
fun Skeleton(modifier: Modifier, radius: Dp = 12.dp) {
    val a = if (LocalStill.current) 0.7f else rememberInfiniteTransition(label = "skeleton").animateFloat(0.5f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "a").value
    Box(modifier.graphicsLayer { alpha = a }.background(SurfaceHi, RoundedCornerShape(radius)))
}

/** A row of placeholder cards, cut at the screen's edge. */
@Composable
fun HRowSkeleton(height: Dp, width: Dp, pad: Dp = 11.dp, gap: Dp = 12.dp, radius: Dp = 12.dp) =
    Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(height).clipToBounds()) {
        Row(Modifier.wrapWide().padding(start = pad), Arrangement.spacedBy(gap)) { repeat(8) { Skeleton(Modifier.size(width, height), radius) } }
    }
/** lets a child be as wide as it likes without widening its parent */
fun Modifier.wrapWide(): Modifier = layout { m, c -> val p = m.measure(c.copy(minWidth = 0, maxWidth = androidx.compose.ui.unit.Constraints.Infinity)); layout(c.maxWidth, p.height) { p.place(0, 0) } }

// MARK: - Confirm (one dialog for the whole app)

open class ConfirmRequest(val title: String, val message: String, val button: String = "OK", val notice: Boolean = false, val cancel: String = "Cancel", val run: suspend () -> Unit = {})
class Notice(title: String, message: String) : ConfirmRequest(title, message, notice = true)
object Confirm {
    var pending by mutableStateOf<ConfirmRequest?>(null)
    fun ask(r: ConfirmRequest) { App.main { pending = r } }
}

@Composable
fun ConfirmHost() {
    val r = Confirm.pending ?: return
    AlertDialog(onDismissRequest = { Confirm.pending = null }, containerColor = hex(0x1D1D20), shape = RoundedCornerShape(28.dp),
        title = { Txt(r.title, q(20, Pink)) }, text = if (r.message.isEmpty()) null else { { Txt(r.message, q(15, MidText)) } },
        dismissButton = if (r.notice) null else { { TextButton({ Confirm.pending = null }) { Txt(r.cancel, q(16, MidText)) } } },
        confirmButton = { TextButton({ Confirm.pending = null; if (!r.notice) App.main { r.run() } }) { Txt(r.button, q(16, if (r.notice) Pink else Danger)) } })
}

// MARK: - A song saved on this phone: a blue edge inside the cover's corners, with a white glint running round it

fun Modifier.savedEdge(id: String, radius: Dp = 8.dp): Modifier = composed {
    if (!SongCache.isSaved(id)) return@composed this
    val x = if (LocalStill.current) null else rememberInfiniteTransition(label = "glint").animateFloat(-1.9f, 1.4f, infiniteRepeatable(tween(3200, easing = LinearEasing)), label = "x")
    drawWithContent {
        drawContent()
        val w = 2.dp.toPx(); val r = androidx.compose.ui.geometry.CornerRadius(radius.toPx() - w / 2)
        val tl = Offset(w / 2, w / 2); val sz = androidx.compose.ui.geometry.Size(size.width - w, size.height - w)
        drawRoundRect(hex(0x3D7CF0), tl, sz, r, Stroke(w))
        x?.let { v -> val s = v.value * size.width
            drawRoundRect(Brush.linearGradient(0f to Color.Transparent, 0.5f to Color.White.copy(alpha = 0.85f), 1f to Color.Transparent, start = Offset(s, 0f), end = Offset(s + size.width * 0.5f, size.height * 0.2f)), tl, sz, r, style = Stroke(w)) }
    }
}

// MARK: - Titles that slide when they don't fit

@Composable
fun MarqueeText(text: String, style: TextStyle, modifier: Modifier = Modifier, center: Boolean = false, bold: Float = 0f, hidden: Boolean = false) {
    val still = LocalStill.current || hidden
    // held 3 s, then one slide of its own length at 38 dp a second
    Box(modifier.fillMaxWidth().clipToBounds(), if (center) Alignment.Center else Alignment.CenterStart) {
        BasicText(text, Modifier.then(if (still) Modifier else Modifier.androidMarquee()).then(if (bold > 0) Modifier.heavy(bold) else Modifier), style, maxLines = 1, softWrap = false)
    }
}
@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.androidMarquee() = basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 3000, repeatDelayMillis = 3000, velocity = 38.dp, spacing = androidx.compose.foundation.MarqueeSpacing(36.dp))

// MARK: - Cards

data class Card(val id: String, val title: String, val sub: String, val img: String?, val t: Char, val route: Route) // t: m movie, s show, a audio, o other

val Item.card: Card get() {
    val i = itemId ?: id
    return when (type) {
        "Movie" -> Card(i, title, productionYear?.toString() ?: "Movie", Pic.poster(this), 'm', route)
        "Series" -> Card(i, title, productionYear?.toString() ?: "Show", Pic.poster(this), 's', route)
        "MusicAlbum" -> Card(i, title, albumArtist ?: "Album", Pic.poster(this), 'a', route)
        "Playlist" -> Card(i, title, "Playlist", Pic.poster(this), 'o', route)
        "Audio" -> Card(i, title, artistLine.ifEmpty { "Song" }, Pic.poster(this), 'a', route)
        else -> Card(i, title, type ?: "", Pic.poster(this), 'o', route)
    }
}


@Composable
fun TypeBadge(t: Char, modifier: Modifier = Modifier) {
    if (t == 'm' || t == 's') Box(modifier.padding(5.dp).background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(8.dp)).padding(4.dp)) { Sym(if (t == 'm') Ic.film else Ic.tv, 22, hex(0xF2F2F2)) }
}

@Composable
fun PosterCard(card: Card, width: Dp, badge: Boolean = false) {
    val box = remember(card.id) { ZoomBox(10f) }
    Box(Modifier.offline { Local.has(card.route) }.tap { Nav.open(card.route, card.title, card.img, box) }.size(width, width * 1.5f).zoomBox(box).clip(RoundedCornerShape(10.dp))) {
        if (card.img != null) Pic_(card.img, Modifier.fillMaxSize(), 10.dp) else Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(hex(0x1D1D20), hex(0x111113)))).padding(8.dp), Arrangement.spacedBy(6.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Txt(card.title.trim().take(1).uppercase(), q(42, Pink)); Txt(card.title, q(12, hex(0xD4D4D4), TextAlign.Center), lines = 3)
        }
        if (badge) TypeBadge(card.t, Modifier.align(Alignment.TopEnd))
    }
}

/** the web's cover fade: dark at the top, clear about a third down, dark again toward the name */
val LibFade = Brush.verticalGradient(0f to Bg.copy(alpha = .8f), .21f to Bg.copy(alpha = .45f), .37f to Bg.copy(alpha = .07f), .54f to Bg.copy(alpha = .33f), .71f to Bg.copy(alpha = .68f), 1f to Bg.copy(alpha = .86f))

/** The cover with a dark fade, the name and a line under it. */
@Composable
fun TileCard(card: Card, width: Dp, badge: Boolean = false) {
    val sub = if (card.t == 'm' || card.t == 's') card.sub.replace(Regex("^(Movie|Show)( · )?"), "") else card.sub
    val box = remember(card.id) { ZoomBox(9.6f) }
    Box(Modifier.offline { Local.has(card.route) }.tap { Nav.open(card.route, card.title, card.img, box) }.size(width, width * 1.5f).zoomBox(box).clip(RoundedCornerShape(9.6.dp)).background(Brush.verticalGradient(listOf(hex(0x181818), hex(0x0F0F11))))) {
        if (card.img != null) { Pic_(card.img, Modifier.fillMaxSize(), 0.dp); Box(Modifier.fillMaxSize().background(LibFade)) }
        else Txt(card.title.take(1), q(56, hex(0x2C2C30)), Modifier.align(Alignment.TopCenter).padding(top = 64.dp))
        Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 9.dp).padding(bottom = 15.dp), Arrangement.spacedBy(1.dp)) {
            Txt(card.title, q(16, MidText), lines = 2); if (sub.isNotEmpty()) Txt(sub, q(11, DimText), lines = 1)
        }
        if (badge) TypeBadge(card.t, Modifier.align(Alignment.TopEnd))
    }
}

/** A horizontal row of cards: 11 before the first, 12 between. Goes back to its start when the page is refreshed. */
@Composable
fun HRow(height: Dp, gap: Dp = 12.dp, pad: Dp = 11.dp, snap: Boolean = false, content: LazyListScope.() -> Unit) {
    val st = rememberLazyListState()
    val reset = LocalRowsReset.current
    val first = remember { reset }
    var done by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(reset) }
    // a row that was off the screen when the page was refreshed is back at its start when it is scrolled to
    LaunchedEffect(reset) { if (reset != done) { done = reset; if (reset != first) st.animateScrollToItem(0) else st.scrollToItem(0) } }
    LazyRow(Modifier.padding(top = 6.dp).fillMaxWidth().height(height), st, PaddingValues(horizontal = pad), horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.Top,
        flingBehavior = if (snap) androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior(st, androidx.compose.foundation.gestures.snapping.SnapPosition.Start) else androidx.compose.foundation.gestures.ScrollableDefaults.flingBehavior(), content = content)
}

@Composable
fun <T> SegmentedBar(options: List<Triple<T, String, Int?>>, value: T, modifier: Modifier = Modifier, top: Dp = 10.dp, onChange: (T) -> Unit) =
    Row(modifier.padding(start = 16.dp, top = top).background(hex(0x16161A), CircleShape).padding(4.dp), Arrangement.spacedBy(2.4.dp)) {
        for ((v, label, n) in options) { val on = v == value
            Row(Modifier.tap(press = false) { onChange(v) }.background(if (on) Pink else Color.Transparent, CircleShape).padding(horizontal = 16.dp, vertical = 6.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Txt(label, q(14, if (on) Bg else MidText), lines = 1); if (n != null) Txt("$n", q(11, if (on) hex(0x6A4A4A) else hex(0x6A6A70)))
            } }
    }

/** How many posters across: three on a phone, more on a tablet or an unfolded phone. Width of each with 16 at the sides, 12 between. */
class Grid3(total: Dp, min: Dp = 124.dp) {
    val n: Int = if (total < 576.dp) 3 else ((total - 32.dp + 12.dp) / (min + 12.dp)).toInt().coerceAtLeast(4)
    val width: Dp = (total - 32.dp - 12.dp * (n - 1)) / n
}

fun mmss(ticks: Long?): String { val s = (ticks ?: 0) / 10_000_000; return if (s <= 0) "" else clock(s.toDouble()) }
fun clock(sec: Double): String { val s = sec.coerceAtLeast(0.0).toLong(); val h = s / 3600; return if (h > 0) "%d:%02d:%02d".format(h, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }
