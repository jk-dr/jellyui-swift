package app.monarth.android

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.text.DecimalFormat
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt

// The full-screen photo viewer.

/** Shows or hides the system's bars while this is on screen; both are back when it goes. `light`: dark marks, for a light page. */
@Composable
fun SystemBars(status: Boolean, nav: Boolean, light: Boolean = false) {
    val a = LocalActivity.current ?: return
    val free = Nav.play == null // the film over it has its own way with them
    LaunchedEffect(status, nav, light, free) {
        if (!free) return@LaunchedEffect
        val c = WindowCompat.getInsetsController(a.window, a.window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (status) c.show(WindowInsetsCompat.Type.statusBars()) else c.hide(WindowInsetsCompat.Type.statusBars())
        if (nav) c.show(WindowInsetsCompat.Type.navigationBars()) else c.hide(WindowInsetsCompat.Type.navigationBars())
        c.isAppearanceLightNavigationBars = light
    }
    DisposableEffect(a) { onDispose { WindowCompat.getInsetsController(a.window, a.window.decorView).apply { show(WindowInsetsCompat.Type.systemBars()); isAppearanceLightNavigationBars = false } } }
}

/** A picture's file on the phone, fetched if it isn't there (its pixels are not read). */
private suspend fun pictureFile(url: String): File? = withContext(Dispatchers.IO) {
    val f = File(Disk.pics, Disk.name(url))
    if (f.length() > 0) { Disk.touch(Disk.pics, url); return@withContext f }
    fetchTo(url, f)?.let { f }
}

/** Downloads one of the server's files; the answer's Content-Disposition, or null when it failed. */
private suspend fun fetchTo(url: String, to: File): String? = withContext(Dispatchers.IO) {
    val part = File(to.path + ".part")
    attempt {
        Api.client.newCall(Request.Builder().url(url).header("Authorization", Session.authHeader()).build()).await().use { r ->
            if (r.code != 200) return@use null
            part.outputStream().use { o -> r.body.byteStream().copyTo(o) }
            if (part.renameTo(to)) r.header("Content-Disposition") ?: "" else null
        }
    }.also { part.delete() }
}

@Composable
fun PhotoViewer(show: PhotoShow, close: () -> Unit) {
    val list = show.feed.items
    var index by remember { mutableIntStateOf(show.index) }
    var slide by remember { mutableStateOf(show.auto) }
    var chrome by remember { mutableStateOf(!show.auto) }
    var info by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var sharing by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    val cur = list.getOrNull(index)
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val activity = LocalActivity.current
    val density = LocalDensity.current.density
    val pages = remember { PagerPages() }
    val pull = remember { Animatable(0f) } // dp
    var view by remember { mutableStateOf(Size.Zero) }

    // it grows out of its square in the grid, and shrinks back into the one it is on then
    val from = remember { list.getOrNull(show.index)?.let { it0 -> show.feed.boxes[it0.id]?.rect() } }
    var hero by remember { mutableStateOf(if (from != null) list.getOrNull(show.index)?.let { cachedThumb(it) } else null) }
    var start by remember { mutableStateOf(from) }
    var end by remember { mutableStateOf<Rect?>(null) } // null: the whole picture, in the middle
    val move = remember { Animatable(0f) }
    val back = remember { Animatable(if (hero != null) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (hero == null) return@LaunchedEffect
        launch { back.animateTo(1f, tween(240)) }
        move.animateTo(1f, tween(280, easing = FastOutSlowInEasing))
        if (!leaving) hero = null
    }
    fun leave() {
        if (leaving) return
        leaving = true
        val z = pages.at[index]; val b = z?.bmp
        val to = list.getOrNull(index)?.let { show.feed.boxes[it.id]?.rect() }?.takeIf { it.overlaps(Rect(Offset.Zero, view)) }
        scope.launch { back.animateTo(0f, tween(200)) }
        if (b != null && to != null) {
            val k = 1 - minOf(0.25f, pull.value / 1600); val m = Offset(view.width / 2, view.height / 2); val r = z.rect
            start = Rect(m + (r.topLeft - m) * k + Offset(0f, pull.value * density), r.size * k); end = to; hero = b
            scope.launch { move.snapTo(0f); move.animateTo(1f, tween(230, easing = FastOutSlowInEasing)) }
        } else { hero = null; scope.launch { pull.animateTo(maxOf(pull.value, if (pull.value > 0) 300f else 0f), tween(200)) } }
        close()
    }

    fun heart(it: Item) {
        val on = !it.isFavourite
        show.feed.favourite(it.id, on)
        haptic.performHapticFeedback(if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
        App.main { if (!Api.setFavourite(it.id, on)) show.feed.favourite(it.id, !on) }
    }

    BackHandler(!leaving && Nav.play == null) { if (info != null) info = null else leave() }
    SystemBars(chrome || leaving, chrome || leaving)
    // pictures turn with the phone, whatever the rest of the app does
    DisposableEffect(activity) {
        val was = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER
        onDispose { if (was != null) activity.requestedOrientation = was }
    }
    LaunchedEffect(index) { DebugLog.log("photos", "at ${index + 1} of ${list.size}"); info = null; if (index > list.size - 20) App.main { show.feed.more() } }
    LaunchedEffect(slide, index, Settings.slideDelay, Nav.play == null) {
        if (!slide || Nav.play != null) return@LaunchedEffect
        delay(Settings.slideDelay.coerceIn(2, 60) * 1000L); Front.wait()
        index = if (index + 1 < show.feed.items.size) index + 1 else 0
    }

    val glass = rememberGlass()
    val c = LocalConfiguration.current
    val wide = c.screenWidthDp > c.screenHeightDp
    CompositionLocalProvider(LocalGlass provides glass) {
        Box(Modifier.fillMaxSize().onSizeChanged { view = it.toSize() }.pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }.then(if (slide) Modifier.keepScreenOn() else Modifier)) {
            Box(Modifier.fillMaxSize().hazeSource(glass)) {
                Canvas(Modifier.fillMaxSize()) { drawRect(Color.Black, alpha = back.value * (1 - minOf(0.7f, pull.value / 500))) }
                PhotoPager(remember(list) { source(list) }, index, { index = it }, Modifier.graphicsLayer {
                    val k = 1 - minOf(0.25f, pull.value / 1600)
                    scaleX = k; scaleY = k; translationY = pull.value * density
                    alpha = if (hero != null) 0f else if (leaving) back.value else 1f
                }, pages, onTap = { if (info != null) info = null else chrome = !chrome }, onPull = { y, ended, speed ->
                    if (leaving) return@PhotoPager
                    if (!ended) scope.launch { pull.snapTo(y) }
                    else if (y > 130 || (y > 20 && speed > 900)) leave()
                    else scope.launch { pull.animateTo(0f, spring(0.8f, 385f)) }
                }, onPlay = { i -> list.getOrNull(i)?.let { Nav.play = PlayRequest(it.id) } })
                hero?.let { b -> Hero(b, { start }, { end }) { move.value } }
            }
            val up = chrome && !leaving
            val still = pull.value == 0f
            val a by animateFloatAsState(if (up && still) 1f else 0f, tween(if (still) 200 else 150), label = "chrome")
            if (up || a > 0f) Column(Modifier.fillMaxSize().graphicsLayer { alpha = a }.padding(horizontal = if (wide) 60.dp else 16.dp).padding(top = if (wide) 16.dp else Insets.top + 4.dp, bottom = if (wide) 14.dp else Insets.bottom + 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.tap(up, label = "Close") { leave() }.size(44.dp).glass(RoundedCornerShape(22.dp), Bg.copy(alpha = 0.35f)), Alignment.Center) { Sym(Icons.Rounded.KeyboardArrowDown, 28) }
                    val sh = Shadow(Color.Black.copy(alpha = 0.7f), blurRadius = 4 * density)
                    Column(Modifier.weight(1f), Arrangement.spacedBy(1.dp), Alignment.CenterHorizontally) {
                        Txt(day(cur), q(16, hex(0xF2F2F2), TextAlign.Center, sh), lines = 1)
                        Txt(if (slide) "${Settings.slideDelay} s each" else cur?.title ?: "", q(12, hex(0xC4C4C4), TextAlign.Center, sh), lines = 1)
                    }
                    Spacer(Modifier.size(44.dp))
                }
                Spacer(Modifier.weight(1f))
                var rows by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
                info?.let { rows = it }
                AnimatedVisibility(info != null, enter = fadeIn(tween(200)), exit = fadeOut(tween(200))) { InfoPanel(rows) }
                Row(Modifier.glass(RoundedCornerShape(26.dp), Bg.copy(alpha = 0.45f)).padding(horizontal = 8.dp)) {
                    Tool(if (sharing) Icons.Rounded.MoreHoriz else Icons.Rounded.Share, "Share", false, up) { if (cur != null && !sharing && activity != null) App.main { sharing = true; try { share(activity, cur) } finally { sharing = false } } }
                    val on = cur?.isFavourite == true
                    Tool(if (on) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Favourite", on, up) { cur?.let { heart(it) } }
                    Tool(if (slide) Icons.Rounded.Pause else Icons.Rounded.Slideshow, if (slide) "Pause" else "Slideshow", slide, up) { slide = !slide; if (slide) { chrome = false; info = null } }
                    Tool(Icons.Outlined.Info, "Info", info != null, up) { if (info != null) info = null else if (cur != null) scope.launch { val r = details(cur); if (list.getOrNull(index)?.id == cur.id) info = r } }
                }
            }
        }
    }
}

/** The picture on its way from (or to) its square: cut to the square there, whole at the other end. */
@Composable
private fun Hero(b: Bitmap, start: () -> Rect?, end: () -> Rect?, at: () -> Float) {
    val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG) }
    Canvas(Modifier.fillMaxSize()) {
        val k = minOf(size.width / b.width, size.height / b.height)
        val whole = Rect(Offset((size.width - b.width * k) / 2, (size.height - b.height * k) / 2), Size(b.width * k, b.height * k))
        val r = androidx.compose.ui.geometry.lerp(start() ?: whole, end() ?: whole, at())
        if (r.width < 1 || r.height < 1) return@Canvas
        val s = maxOf(r.width / b.width, r.height / b.height); val w = b.width * s / 2; val h = b.height * s / 2
        drawIntoCanvas { c ->
            val n = c.nativeCanvas
            n.save(); n.clipRect(r.left, r.top, r.right, r.bottom)
            n.drawBitmap(b, null, RectF(r.center.x - w, r.center.y - h, r.center.x + w, r.center.y + h), paint); n.restore()
        }
    }
}

private fun source(list: List<Item>) = PagerSource(list.size, low = { i -> list.getOrNull(i)?.let { cachedThumb(it) } },
    load = { i -> list.getOrNull(i)?.let { it0 ->
        // with no connection, or for a video, the small one is better than nothing
        photoFull(it0, 2000)?.let { ImageStore.load(it) } ?: cachedThumb(it0) ?: listOf(360, 540, 240, 720).firstNotNullOfOrNull { s -> photoThumb(it0, s)?.let { ImageStore.load(it) } }
    } },
    fine = { i -> list.getOrNull(i)?.let { photoFull(it, 4400) }?.let { pictureFile(it) }?.let { FineFile.open(it) } },
    video = { i -> list.getOrNull(i)?.let { isVideoItem(it) } ?: false }, name = { i -> list.getOrNull(i)?.title ?: "" })

private fun day(it: Item?): String = serverTime(it?.premiereDate ?: it?.dateCreated)?.let { DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withZone(ZoneId.systemDefault()).format(it) } ?: it?.title ?: ""

/** the original file, not the smaller copy on screen */
private suspend fun share(a: Activity, it: Item) {
    val dir = File(App.ctx.cacheDir, "Shared")
    val file = withContext(Dispatchers.IO) {
        Disk.empty(dir); dir.mkdirs() // the last one shared has been read by now
        val tmp = File(dir, "photo.tmp")
        val named = Api.url("/Items/${it.id}/Download")?.let { fetchTo(it, tmp) }
        if (named != null) File(dir, sharedName(named, it.title + ".jpg")).takeIf { to -> tmp.renameTo(to) }
        else if (!isVideoItem(it)) photoFull(it, 4400)?.let { u -> pictureFile(u) }?.let { f ->
            val b = ByteArray(12).also { h -> f.inputStream().use { s -> s.read(h) } }
            f.copyTo(File(dir, if (b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte()) "Photo.png" else if (b[8] == 'W'.code.toByte()) "Photo.webp" else "Photo.jpg"), true)
        } else null
    }
    if (file == null) { Confirm.ask(Notice("Couldn’t get the photo", "Check the connection and try again.")); return }
    val u = FileProvider.getUriForFile(a, "${App.ctx.packageName}.files", file)
    val i = Intent(Intent.ACTION_SEND).setType(MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: if (isVideoItem(it)) "video/*" else "image/*")
        .putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    i.clipData = ClipData.newRawUri(file.name, u)
    runCatching { a.startActivity(Intent.createChooser(i, null)) }
}

private suspend fun details(it: Item): List<Pair<String, String>> {
    val o = attempt { Api.request("/Items", mapOf("userId" to Api.uid, "Ids" to it.id, "Fields" to "Path,Width,Height,DateCreated,PremiereDate,Overview")) }?.let { b -> parseJson(b)["Items"].list.firstOrNull() }
    val r = mutableListOf<Pair<String, String>>()
    serverTime(it.premiereDate)?.let { t -> r += "Taken" to DateTimeFormatter.ofLocalizedDateTime(FormatStyle.LONG, FormatStyle.SHORT).withZone(ZoneId.systemDefault()).format(t) }
    r += "Camera" to listOfNotNull(o["CameraMake"].str, o["CameraModel"].str).joinToString(" ")
    val n = DecimalFormat("0.#"); val lens = mutableListOf<String>()
    o["Aperture"].num?.let { x -> lens += "ƒ/" + n.format(x) }
    o["ExposureTime"].num?.takeIf { x -> x > 0 }?.let { x -> lens += if (x < 1) "1/${(1 / x).roundToInt()} s" else "${n.format(x)} s" }
    o["IsoSpeedRating"].int?.let { x -> lens += "ISO $x" }
    o["FocalLength"].num?.let { x -> lens += "${x.roundToInt()} mm" }
    r += "Settings" to lens.joinToString("  ")
    val w = o["Width"].int ?: 0; val h = o["Height"].int
    if (w > 0 && h != null) r += "Size" to "$w × $h"
    r += "Name" to it.title
    r += "Folder" to (o["Path"].str?.replace("\\", "/")?.split("/")?.filter { p -> p.isNotEmpty() }?.dropLast(1)?.lastOrNull() ?: "")
    return r.filter { p -> p.second.isNotEmpty() }
}

@Composable
private fun InfoPanel(rows: List<Pair<String, String>>) =
    Column(Modifier.padding(bottom = 10.dp).widthIn(max = 420.dp).fillMaxWidth().glass(RoundedCornerShape(26.dp), Bg.copy(alpha = 0.6f)).padding(18.dp), Arrangement.spacedBy(9.dp)) {
        for ((k, v) in rows) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Txt(k, q(14, hex(0xB8B8B8)), Modifier.width(66.dp).alignByBaseline(), 1); Txt(v, q(14, hex(0xF2F2F2)), Modifier.weight(1f).alignByBaseline(), 2)
        }
    }

@Composable
private fun Tool(icon: ImageVector, label: String, on: Boolean, enabled: Boolean, action: () -> Unit) = (if (on) Pink else hex(0xF2F2F2)).let { c ->
    Column(Modifier.tap(enabled, action = action).size(78.dp, 54.dp), Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Box(Modifier.height(22.dp), Alignment.Center) { Sym(icon, 23, c) }
        Txt(label, q(12, c), lines = 1)
    }
}
