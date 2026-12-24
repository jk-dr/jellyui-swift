package app.monarth.android

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.serialization.Serializable

// STUB (owner: downloads).
@Serializable data class DLSub(val index: Int, val language: String? = null, val title: String? = null, val file: String = "", val forced: Boolean = false, val isDefault: Boolean = false)
@Serializable enum class DLState { queued, downloading, done, failed }
@Serializable
data class DLItem(val id: String, val kind: String = "Movie", val title: String = "", val seriesId: String? = null, val seriesName: String? = null, val season: Int? = null, val episode: Int? = null, val overview: String? = null, val year: Int? = null,
                  val runtime: Double = 0.0, /** the video's file name inside VideoDownloads.dir */ val file: String? = null, val state: DLState = DLState.queued, val progress: Double = 0.0, val bytes: Long = 0, val expected: Long = 0,
                  val added: Double = System.currentTimeMillis() / 1000.0, val position: Double = 0.0, val watched: Boolean = false, val needsSync: Boolean = false, val subs: List<DLSub> = emptyList(), val poster: String? = null,
                  val seriesPoster: String? = null, val error: String? = null, val bitrate: Int = 0, val transcoded: Boolean = false) {
    val isEpisode: Boolean get() = kind == "Episode"
    val done: Boolean get() = state == DLState.done && file != null
    val code: String get() = if (isEpisode) "S${season ?: "?"} · E${episode ?: "?"}" else ""
}
val DL_QUALITIES = listOf(0 to "Original", 10_000_000 to "High (10 Mbps)", 6_000_000 to "Good (6 Mbps)", 4_000_000 to "Medium (4 Mbps)", 2_000_000 to "Small (2 Mbps)")
object VideoDownloads {
    val items = mutableStateMapOf<String, DLItem>()
    val all: List<DLItem> get() = items.values.sortedByDescending { it.added }
    val dir: java.io.File by lazy { java.io.File(App.ctx.filesDir, "Offline").apply { mkdirs() } }
    /** the finished download of an item, if there is one */
    fun find(id: String): DLItem? = items.values.firstOrNull { it.done && Scores.norm(it.id) == Scores.norm(id) }
    fun start(it: Item) {}
    fun cancel(id: String) {}
    fun remove(id: String) {}
    /** where a downloaded title was left (seconds); sent to the server when there is a connection */
    fun place(id: String, position: Double, watched: Boolean) {}
    suspend fun sync() {}
}
@Composable fun DownloadsScreen() = Soon("Downloads")
