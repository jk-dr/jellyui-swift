package app.monarth.android

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.TextureView
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// The top of a title's page

private val YT = Regex("(?:v=|youtu\\.be/|embed/)([A-Za-z0-9_-]{11})")
/** the YouTube id of a trailer link (the header can only play YouTube trailers) */
fun ytId(trailer: String?): String? = trailer?.let { YT.find(it)?.groupValues?.get(1) }

@Composable
fun DetailHero(poster: String?, title: String, preview: Pair<String, Double>?, trailer: String?, modifier: Modifier = Modifier, onTap: () -> Unit) =
    Box(Modifier.padding(top = 12.dp).fillMaxWidth().aspectRatio(16f / 9).then(modifier).clipToBounds(), Alignment.Center) {
        // nothing plays under another page, the player, or in a tab in the back
        val seen = !LocalStill.current && Nav.play == null
        // the poster's colours, blurred, while the video loads (and behind a trailer's letterbox)
        if (poster != null) SoftPic(poster) else Box(Modifier.fillMaxSize().background(hex(0x181818)))
        val yt = ytId(trailer)
        if (preview != null && (Net.online || VideoDownloads.find(preview.first) != null)) { if (seen) ItemPreview(preview.first, preview.second) }
        else {
            // the poster stays under the trailer: one YouTube refuses, or one slow to start, still shows a picture
            if (poster != null) Pic_(poster, Modifier.fillMaxSize().padding(vertical = 14.dp), 6.dp, fit = true)
            else if (yt == null) Txt(title.take(1), q(44, hex(0x6A6A70)))
            if (yt != null && seen && Net.online) TrailerPreview(yt)
        }
        // over the pictures and the web page, which would keep the taps
        Box(Modifier.fillMaxSize().tap(press = false, action = onTap).called("Play $title"))
    }

/** A picture's colours, softly: a tiny blurred copy drawn large (blurring the whole picture on every frame costs too much), a little darker. */
@Composable
fun SoftPic(url: String, modifier: Modifier = Modifier) {
    val b by produceState(soft[url], url) {
        if (value == null) value = ImageStore.pixels(url)?.let { p -> withContext(Dispatchers.Default) { runCatching { softened(p) }.getOrNull() } }?.also { if (soft.size > 24) soft.clear(); soft[url] = it }
    }
    Box(modifier.fillMaxSize().background(Surface)) {
        b?.let { Image(remember(it) { it.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, filterQuality = FilterQuality.High) }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)))
    }
}
private val soft = java.util.concurrent.ConcurrentHashMap<String, Bitmap>()

private fun softened(src: Bitmap): Bitmap {
    val w = 48; val h = (48f * src.height / src.width).toInt().coerceIn(8, 96)
    val s = Bitmap.createScaledBitmap(src, w, h, true).copy(Bitmap.Config.ARGB_8888, true)
    var a = IntArray(w * h); var b = IntArray(w * h)
    s.getPixels(a, 0, w, 0, 0, w, h)
    // three passes of a plain average each way: as good as a real blur
    repeat(3) { for (across in listOf(true, false)) {
        for (y in 0 until h) for (x in 0 until w) {
            var r = 0; var g = 0; var l = 0
            for (d in -3..3) { val c = if (across) a[y * w + (x + d).coerceIn(0, w - 1)] else a[(y + d).coerceIn(0, h - 1) * w + x]; r += c shr 16 and 255; g += c shr 8 and 255; l += c and 255 }
            b[y * w + x] = (255 shl 24) or (r / 7 shl 16) or (g / 7 shl 8) or (l / 7)
        }
        val t = a; a = b; b = t
    } }
    s.setPixels(a, 0, w, 0, 0, w, h)
    return s
}

/** A library episode or film, muted and looping, from where it was left (a low bitrate: it is only a preview) */
@OptIn(UnstableApi::class)
@Composable
private fun ItemPreview(id: String, start: Double) {
    val ctx = LocalContext.current
    var shown by remember(id) { mutableStateOf(false) }
    var ratio by remember(id) { mutableFloatStateOf(16f / 9) }
    val player = remember(id) {
        // (the sign-in goes with every request, the pieces of a converted stream included; a download is read from the phone)
        val net = OkHttpDataSource.Factory(Api.client).setDefaultRequestProperties(mapOf("Authorization" to Session.authHeader()))
        ExoPlayer.Builder(ctx).setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(ctx, net))).build().apply {
            trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
            repeatMode = Player.REPEAT_MODE_ONE
            addListener(object : Player.Listener {
                override fun onVideoSizeChanged(v: VideoSize) { if (v.width > 0 && v.height > 0) ratio = v.width * v.pixelWidthHeightRatio / v.height }
                override fun onRenderedFirstFrame() { shown = true }
                override fun onPlayerError(e: PlaybackException) { shown = false }
            })
        }
    }
    val conv = remember(id) { arrayOfNulls<String>(1) }
    androidx.compose.runtime.DisposableEffect(player) {
        onDispose {
            player.release()
            // the server stops converting for it
            conv[0]?.let { s -> App.io { attempt { Api.request("/Videos/ActiveEncodings", mapOf("deviceId" to Session.deviceId, "playSessionId" to s), "DELETE", quiet = true) } } }
        }
    }
    LifecycleStartEffect(player) { player.play(); onStopOrDispose { player.pause() } }
    LaunchedEffect(player) {
        val file = VideoDownloads.ready(id)?.file
        val url = if (file != null) android.net.Uri.fromFile(VideoDownloads.abs(file)).toString() else attempt {
            val body = mapOf("DeviceProfile" to DownloadProfile.of(3_000_000) + ("TranscodingProfiles" to listOf(mapOf("Container" to "ts", "Type" to "Video", "VideoCodec" to "h264", "AudioCodec" to "aac", "Protocol" to "hls", "Context" to "Streaming"))))
            val pi = parseJson(Api.request("/Items/$id/PlaybackInfo", mapOf("userId" to Api.uid, "maxStreamingBitrate" to 3_000_000), "POST", body, quiet = true))
            val ms = pi["MediaSources"].list.firstOrNull()
            val t = ms["TranscodingUrl"].str
            if (t != null) { conv[0] = pi["PlaySessionId"].str; Session.server + t }
            else if (ms["SupportsDirectPlay"].bool == true) Api.url("/Videos/$id/stream", mapOf("static" to true, "mediaSourceId" to ms["Id"].str, "deviceId" to Session.deviceId, "Tag" to ms["ETag"].str)) else null
        } ?: return@LaunchedEffect
        player.setMediaItem(MediaItem.fromUri(url), (start * 1000).toLong())
        player.prepare()
    }
    val a by animateFloatAsState(if (shown) 1f else 0f, tween(400), label = "preview")
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(), Alignment.Center) {
        val w = maxOf(maxWidth, maxHeight * ratio)
        // (a TextureView: it moves, fades and is cut with the page, as a plain video surface can't)
        AndroidView({ TextureView(it).also(player::setVideoTextureView) }, Modifier.requiredSize(w, w / ratio).graphicsLayer { alpha = a })
    }
}

/** The trailer from YouTube, muted and looping. YouTube draws its own buttons, title and captions over the picture whenever it is not
 *  plainly playing, so the picture is only shown once it has played a few seconds (those have faded by then), and is hidden again while
 *  it pauses, buffers or loops back to the start. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun TrailerPreview(id: String) {
    var clean by remember(id) { mutableStateOf(false) }
    val a by animateFloatAsState(if (clean) 1f else 0f, tween(if (clean) 600 else 200), label = "trailer")
    var view by remember { mutableStateOf<WebView?>(null) }
    LifecycleStartEffect(view) { view?.onResume(); onStopOrDispose { view?.onPause() } }
    AndroidView({ c ->
        WebView(c).apply {
            settings.javaScriptEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            isVerticalScrollBarEnabled = false; isHorizontalScrollBarEnabled = false; isFocusable = false
            addJavascriptInterface(TrailerSays { b -> post { clean = b } }, "monarth")
            // a real https origin: YouTube refuses an embed with no referrer
            loadDataWithBaseURL("https://jellyui.app/", trailerPage(id), "text/html", "utf-8", null)
            view = this
        }
    }, Modifier.fillMaxSize().graphicsLayer { alpha = a }, onRelease = { it.removeJavascriptInterface("monarth"); it.loadUrl("about:blank"); it.destroy() })
}
private class TrailerSays(val f: (Boolean) -> Unit) { @JavascriptInterface fun clean(b: Boolean) = f(b) }

private fun trailerPage(id: String) = """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}#p{position:absolute;top:50%;left:50%;width:100%;height:100%;transform:translate(-50%,-50%) scale(1.04);border:0;pointer-events:none}</style></head>
<body><div id="p"></div><script>
var t = null, P = null;
function say(b) { try { monarth.clean(b) } catch (e) {} }
function onYouTubeIframeAPIReady() {
  P = new YT.Player('p', { host: 'https://www.youtube-nocookie.com', videoId: '$id',
    playerVars: { autoplay: 1, mute: 1, controls: 0, playsinline: 1, rel: 0, modestbranding: 1, iv_load_policy: 3, cc_load_policy: 0, disablekb: 1, fs: 0, showinfo: 0, origin: location.origin },
    events: {
      onError: function () { say(false) },
      onReady: function (e) { e.target.mute(); try { e.target.unloadModule('captions'); e.target.unloadModule('cc') } catch (x) {} e.target.playVideo() },
      onStateChange: function (e) {
        clearTimeout(t)
        if (e.data === 1) { try { P.unloadModule('captions'); P.unloadModule('cc') } catch (x) {} t = setTimeout(function () { say(true) }, 3200) }
        else { say(false) }
        // the end: hidden, back to the start and on again (YouTube's own loop shows its end screen)
        if (e.data === 0) { P.seekTo(0, true); P.playVideo() }
      }
    } })
}
</script><script src="https://www.youtube.com/iframe_api"></script></body></html>"""
