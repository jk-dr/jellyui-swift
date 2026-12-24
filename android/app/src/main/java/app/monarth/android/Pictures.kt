package app.monarth.android

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap

/** Pictures: memory, then the phone (Disk.pics), then the network. One load per address at a time. */
object ImageStore {
    private val limit = (Runtime.getRuntime().maxMemory() / 4).coerceAtMost(160L * 1_048_576).toInt()
    private val mem = object : LruCache<String, Bitmap>(limit) { override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount }
    private val loading = ConcurrentHashMap<String, Deferred<Bitmap?>>()
    private val absent: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(10))

    init {
        App.ctx.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onConfigurationChanged(c: Configuration) {}
            @Deprecated("Deprecated in Java") override fun onLowMemory() = mem.evictAll()
            override fun onTrimMemory(level: Int) { if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) mem.trimToSize(30 * 1_048_576) }
        })
    }

    /** the server answered, but has no picture there (as opposed to not being reached) */
    fun isAbsent(url: String) = url in absent
    fun cached(url: String): Bitmap? = mem.get(url)
    fun put(url: String, b: Bitmap) { mem.put(url, b) }
    fun forget(url: String) { mem.remove(url); absent -= url; java.io.File(Disk.pics, Disk.name(url)).delete() }

    suspend fun load(url: String): Bitmap? = cached(url) ?: loading.computeIfAbsent(url) { scope.async { try { fetch(url) } finally { loading.remove(url) } } }.await()

    /** The picture's own bytes (for sharing, or a notification). */
    suspend fun bytes(url: String): ByteArray? { Disk.read(Disk.pics, url)?.let { return it }; load(url); return Disk.read(Disk.pics, url) }

    /** Pixels that can be read (colours); the shown copies live in graphics memory. */
    suspend fun pixels(url: String): Bitmap? = load(url)?.let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it }

    fun decode(d: ByteArray): Bitmap? = runCatching { ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(d))) }.getOrNull()

    private suspend fun fetch(url: String): Bitmap? {
        cached(url)?.let { return it }
        Disk.read(Disk.pics, url)?.let { d -> decode(d) }?.let { Disk.touch(Disk.pics, url); mem.put(url, it); return it }
        // a download's own picture, from the phone
        if (url.startsWith("file:")) return runCatching { decode(java.io.File(android.net.Uri.parse(url).path!!).readBytes()) }.getOrNull()?.also { mem.put(url, it) }
        val u = url.toHttpUrlOrNull() ?: return null
        val r = Request.Builder().url(u)
        // the sign-in token goes only to the person's own server, never to a picture host elsewhere (Deezer, Apple, TMDB)
        val own = Session.server.toHttpUrlOrNull()
        if (own != null && u.host == own.host && u.port == own.port) r.header("Authorization", Session.authHeader())
        val d: ByteArray; val code: Int
        try { Api.client.newCall(r.build()).await().use { code = it.code; d = it.body.bytes() } } catch (e: Exception) { absent -= url; return null }
        val i = decode(d) ?: run { absent += url; return null }
        absent -= url
        if (code < 300) Disk.write(Disk.pics, url, d)
        mem.put(url, i)
        return i
    }
}

/** a picture that has not loaded yet: the no-network mark with a light sweeping across it */
@Composable
fun PicRetryMark(size: Dp) {
    val x = if (LocalStill.current) 0f else rememberInfiniteTransition(label = "sweep").animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart), label = "x").value
    Sym(Icons.Rounded.WifiOff, size.value, Color.White.copy(alpha = 0.18f), Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val w = this.size.width * 0.6f; val s = -w + x * this.size.width * 1.6f
        drawRect(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.6f), Color.Transparent), Offset(s, 0f), Offset(s + w, 0f)), blendMode = BlendMode.SrcAtop)
    })
}

/** A picture from an address, filling the modifier's size. `fit`: shown whole over what is under it (a logo). `low`: a smaller copy
 *  of the same picture, shown (when in memory) until this one is in. */
@Composable
fun Pic_(url: String?, modifier: Modifier = Modifier, radius: Dp = 8.dp, fit: Boolean = false, low: String? = null) {
    val path = url?.substringBefore('?')
    // the same item's picture (its address only gained a new version tag) stays until the new one is in; another item's doesn't
    var image by remember(path) { mutableStateOf(url?.let { ImageStore.cached(it) }) }
    var failed by remember(path) { mutableStateOf(false) }
    val fade = remember(path) { Animatable(if (image != null) 1f else 0f) }
    val online = Net.online
    LaunchedEffect(url, online && failed) {
        if (url == null) { image = null; return@LaunchedEffect }
        ImageStore.cached(url)?.let { image = it; failed = false; fade.snapTo(1f); return@LaunchedEffect }
        var n = 0
        while (true) {
            val wait = intArrayOf(0, 1, 3, 8, 20)[minOf(n, 4)] + if (n > 4) 10 else 0
            if (wait > 0) { delay(wait * 1000L); Front.wait() }
            val i = ImageStore.load(url)
            if (i != null) { image = i; failed = false; if (fade.value < 1f) fade.animateTo(1f, tween(200)); return@LaunchedEffect }
            if (n == 0) failed = true
            n++
        }
    }
    Box(modifier.clip(RoundedCornerShape(radius)).background(if (fit) Color.Transparent else Surface)) {
        val scale = if (fit) ContentScale.Fit else ContentScale.Crop
        val small = if (image == null || fade.value < 1f) low?.let { ImageStore.cached(it) } else null
        if (small != null) Image(small.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = scale, filterQuality = FilterQuality.Medium)
        val i = image
        if (i != null) Image(remember(i) { i.asImageBitmap() }, null, Modifier.fillMaxSize().graphicsLayer { alpha = fade.value }, contentScale = scale, filterQuality = FilterQuality.Medium)
        else if (failed && small == null && url != null) BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) {
            // there is no picture (a song without art): a plain note, not the no-network mark
            if (ImageStore.isAbsent(url)) Sym(if ("fillWidth" in url) Icons.Rounded.MusicNote else Icons.Rounded.Photo, min(90.dp, maxWidth * 0.36f).value, Color.White.copy(alpha = 0.22f))
            else PicRetryMark(min(40.dp, maxWidth * 0.3f))
        }
    }
}
