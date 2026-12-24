package app.monarth.android

import android.content.ComponentName
import android.graphics.Bitmap
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

/** What the widget and the tile show. `song`: the one playing, else the one the last queue was left on. */
data class NowShown(val signedIn: Boolean = false, val id: String? = null, val title: String = "", val artist: String = "", val playing: Boolean = false, val favourite: Boolean = false,
                 val cover: Bitmap? = null, val tone: Int = PLAIN_TONE)

const val PLAIN_TONE = 0xFF1A1A1E.toInt()

/** The player outside the app: the home screen's widget and the quick settings tile. They are told only when the song, play or the
 *  heart changes, and only if the person has put one of them out; there is no timer. */
object Around {
    val state = MutableStateFlow<NowShown?>(null)
    private var key: List<Any?>? = null
    private var job: Job? = null

    var widgetOut: Boolean get() = Prefs.bool("widgetOut"); set(v) { if (v != widgetOut) Prefs.set("widgetOut", v) }
    var tileOut: Boolean get() = Prefs.bool("tileOut"); set(v) { if (v != tileOut) Prefs.set("tileOut", v) }

    /** the player, the heart or the sign-in may have changed (called often: it must cost next to nothing) */
    fun told() { if (widgetOut || tileOut) look() }

    private fun now(): List<Any?> { val s = PlayerModel.current; return listOf(Session.isSignedIn, s?.id, s?.title, s?.artistLine, PlayerModel.outsidePlays, s?.let { Favs.isFav(it) }, s?.let { Pic.square(it, 300) }) }
    private fun look() {
        val k = now()
        if (k == key) return
        key = k
        job?.cancel()
        job = App.main {
            show()
            if (tileOut) PlayTile.changed()
            if (widgetOut) runCatching { SongWidget().updateAll(App.ctx) }.onFailure { DebugLog.log("widget", "not drawn: $it") }
        }
    }

    /** Reads what there is to show (also when the widget or the tile asks, in an app that was closed). */
    suspend fun show(): NowShown {
        val on = Session.isSignedIn
        val s = if (on) PlayerModel.current ?: PlayerModel.savedSong() else null
        val base = NowShown(on, s?.id, s?.title ?: "", s?.artistLine ?: "", s != null && PlayerModel.outsidePlays, s != null && Favs.isFav(s))
        val was = state.value
        // the song's name doesn't wait for its cover; the same song keeps the one it has
        val kept = if (was?.id == s?.id) was else null
        state.value = base.copy(cover = kept?.cover, tone = kept?.tone ?: PLAIN_TONE)
        if (s != null && kept?.cover == null && widgetOut) Pic.square(s, 300)?.let { url -> attempt { ImageStore.pixels(url) } }?.let { pic ->
            val (small, tone) = withContext(Dispatchers.Default) { val b = Bitmap.createScaledBitmap(pic, 256, 256, true); b to coverTone(b) }
            if (state.value?.id == s.id) state.value = state.value?.copy(cover = small, tone = tone)
        }
        return state.value ?: base
    }

    // MARK: what they can do (also in an app that was closed)

    /** Plays or pauses; with no queue up, the last one goes on where it was left. False: there is nothing to play. */
    suspend fun toggle(): Boolean = act { PlayerModel.toggle() }
    suspend fun act(f: () -> Unit): Boolean = withContext(Dispatchers.Main.immediate) {
        if (!Session.isSignedIn) return@withContext false
        PlayerModel.restoreNow()
        if (PlayerModel.current == null) return@withContext false
        f(); true
    }
    /** All the music, mixed (with no connection: what is saved on the phone). False: there is none. */
    suspend fun shuffle(): Boolean = withContext(Dispatchers.Main.immediate) {
        if (!Session.isSignedIn) return@withContext false
        val first = if (Net.online) randomList(5) else emptyList()
        if (first.isNotEmpty()) { PlayerModel.shuffleQuick(first, { randomList(300) }, QueueMore(QueueSource.Random)); return@withContext true }
        val saved = SongCache.savedItems()
        if (saved.isEmpty()) return@withContext false
        PlayerModel.shuffle(saved); true
    }

    fun component(c: Class<*>) = ComponentName(App.ctx, c)

    private fun coverTone(b: Bitmap): Int { val t = Bitmap.createScaledBitmap(b, 16, 16, true); val px = IntArray(256); t.getPixels(px, 0, 16, 0, 0, 16, 16); return coverTone(px) }
}

/** A cover's colour as a dark background that light text reads well on: its average, the colourful parts counting for more. */
fun coverTone(px: IntArray): Int {
    var r = 0.0; var g = 0.0; var b = 0.0; var n = 0.0
    for (p in px) {
        val x = (p shr 16 and 255) / 255.0; val y = (p shr 8 and 255) / 255.0; val z = (p and 255) / 255.0
        val w = 0.08 + max(x, max(y, z)) - min(x, min(y, z))
        r += x * w; g += y * w; b += z * w; n += w
    }
    if (n == 0.0) return PLAIN_TONE
    r /= n; g /= n; b /= n
    val hi = max(r, max(g, b)); val lo = min(r, min(g, b))
    val light = 0.17; val sat = if (hi == lo) 0.0 else min(0.5, (hi - lo) / hi)
    // the same hue at a fixed darkness
    fun c(v: Double): Int { val t = if (hi == lo) 0.0 else (v - lo) / (hi - lo); return ((light * (1 - sat) + 2 * light * sat * t).coerceIn(0.0, 1.0) * 255).toInt() }
    return 0xFF shl 24 or (c(r) shl 16) or (c(g) shl 8) or c(b)
}
