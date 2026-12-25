package app.monarth.android

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaBrowser
import androidx.media3.session.SessionToken
import kotlinx.coroutines.delay
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resumeWithException

/** Debug and smoothness-test builds only: the test routes of the extras (car, cast). */
@OptIn(UnstableApi::class)
object TourExtras {
    suspend fun apply(r: String): Boolean {
        if (!BuildConfig.DOORS) return false
        when (r) { "car" -> car(); "cast" -> cast(); else -> return false }
        return true
    }
    private suspend fun <T> ListenableFuture<T>.await(): T = suspendCancellableCoroutine { c -> addListener({ runCatching { get() }.fold({ c.resume(it) { _, _, _ -> } }, c::resumeWithException) }, App.ctx.mainExecutor) }
    private fun say(s: String) = DebugLog.log("tour", s)

    /** Looks through the library as a car would, and plays from it. */
    private suspend fun car() {
        val c = App.ctx
        val b = MediaBrowser.Builder(c, SessionToken(c, Around.component(PlaybackService::class.java))).buildAsync().await()
        val root = b.getLibraryRoot(null).await().value ?: return say("car: no root")
        suspend fun list(id: String): List<MediaItem> { val l = b.getChildren(id, 0, 500, null).await(); say("car: $id has ${l.value?.size ?: "error ${l.resultCode}"}"); return l.value ?: emptyList() }
        val tabs = list(root.mediaId)
        say("car: tabs " + tabs.joinToString { it.mediaMetadata.title.toString() })
        val home = list("home")
        say("car: groups " + home.mapNotNull { it.mediaMetadata.extras?.getString("android.media.browse.CONTENT_STYLE_GROUP_TITLE_HINT") }.distinct().joinToString())
        for (t in list("library")) { val l = list(t.mediaId); l.firstOrNull { it.mediaMetadata.isBrowsable == true }?.let { list(it.mediaId) } }
        for (t in list("saved")) list(t.mediaId)
        home.firstOrNull { it.mediaMetadata.artworkUri != null }?.mediaMetadata?.artworkUri?.let { u ->
            val n = runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { c.contentResolver.openInputStream(u)!!.use { it.readBytes().size } } }.getOrDefault(0)
            say("car: cover ${if (n > 0) "read" else "missing"}, address hidden: ${Session.server !in u.toString() && Session.token.orEmpty() !in u.toString()}")
        }
        // a tapped song plays, with the rest of its row behind it
        val tapped = home.firstOrNull() ?: return say("car: nothing to play")
        b.setMediaItem(tapped); b.prepare(); b.play()
        delay(6000)
        say("car: tapped plays ${PlayerModel.current?.id == CarTree.songId(tapped.mediaId) && PlayerModel.outsidePlays}, queue ${PlayerModel.queue.size}")
        // "play …": an album's name
        val album = list("albums").firstOrNull { it.mediaMetadata.isBrowsable == true }?.mediaMetadata?.title?.toString() ?: ""
        say("car: search ${b.search(album, null).await().resultCode}, found ${b.getSearchResult(album, 0, 50, null).await().value?.size}")
        b.setMediaItem(MediaItem.Builder().setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery(album).build()).build()); b.prepare(); b.play()
        delay(6000)
        say("car: said plays ${PlayerModel.outsidePlays}, asked \"$album\", album \"${PlayerModel.current?.album}\"")
        b.release()
        say("car: done")
    }

    /** the cast framework on a phone with nothing to cast to: it starts, finds nothing, and says so */
    private suspend fun cast() {
        Television.look(); delay(8000)
        say("cast: near ${Television.near}, on ${Television.on}")
        Television.rest()
    }
}
