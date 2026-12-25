package app.monarth.android

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.delay

sealed interface Route {
    data class Movie(val id: String) : Route
    data class Show(val id: String) : Route
    data class Album(val id: String) : Route
    data class Playlist(val id: String) : Route
    data class Artist(val id: String) : Route
    data class Genre(val id: String) : Route
    data class Service(val id: String) : Route
    /** one category of the films or shows library (Shelves.kt), or all of it by name */
    data class Shelf(val movies: Boolean, val id: String) : Route
    /** a library with no section of its own (home videos, photos, books), or a folder in one */
    data class Photos(val id: String) : Route
    data class Book(val id: String) : Route
    data object Settings : Route
    data class SettingsPage(val page: app.monarth.android.SettingsPage) : Route
    /** the server's dashboard, for administrators; `id`: whose page, or which log */
    data class Server(val page: ServerPage, val id: String = "") : Route
    /** Discover › Music: an artist / album not in the library, by Deezer id */
    data class DiscoverArtist(val id: Int) : Route
    data class DiscoverAlbum(val id: Int) : Route
    /** "movie", "tv" or "music" */
    data class Discover(val kind: String) : Route
    /** a library's page opened from Home */
    data class Library(val lib: Lib) : Route
}

/** a page of Settings: beside its list in a wide window */
val Route?.ofSettings: Boolean get() = this is Route.SettingsPage || this is Route.Server

/** What to play in the video player: a library item, or an on-demand title by its TMDB id. */
data class PlayRequest(val itemId: String? = null, val tmdb: String? = null, val live: Boolean = false) { val id: String get() = itemId ?: "tmdb-$tmdb" }

enum class RootTab { home, libraries, search, settings }

enum class Lib(val title: String) { shows("TV Shows"), movies("Movies"), music("Music"), live("Live TV"), downloads("Downloads") }

/** Where a tile is on the screen now, so its page can grow out of it (and shrink back into it). Use with Modifier.zoomBox. */
class ZoomBox(val radius: Float = 10f) {
    var at: LayoutCoordinates? = null
    fun rect(): Rect? = at?.takeIf { it.isAttached }?.boundsInWindow()?.takeIf { it.width > 1 && it.height > 1 }
}
fun Modifier.zoomBox(b: ZoomBox): Modifier = onGloballyPositioned { b.at = it }

object Nav {
    var tab by mutableStateOf(RootTab.home)
    private var libS by mutableStateOf(Lib.entries.firstOrNull { it.name == Prefs.string("nav.lib") } ?: Lib.music)
    var lib: Lib get() = libS; set(v) { libS = v; Prefs.set("nav.lib", v.name) }
    private var otherS by mutableStateOf(Prefs.string("nav.other")?.takeIf { it.isNotEmpty() })
    /** the library open in the Libraries tab when it is one with no section of its own (books, home videos…), by id: it is the
     *  tab's first page like any other library, so tapping Libraries again stays in it */
    var other: String? get() = otherS; set(v) { otherS = v; Prefs.set("nav.other", v ?: "") }
    val paths: Map<RootTab, SnapshotStateList<Route>> = RootTab.entries.associateWith { mutableStateListOf() }
    val path: SnapshotStateList<Route> get() = paths.getValue(tab)

    /** over everything: the film playing, the photo viewer, the book being read */
    var play by mutableStateOf<PlayRequest?>(null)
    var photos by mutableStateOf<PhotoShow?>(null)
    var reading by mutableStateOf<SavedBook?>(null)

    /** pages opened from a tile grow out of it */
    val zoomed = mutableMapOf<Route, ZoomBox>()
    /** what the tile already showed (its name and picture): the page's loading state draws them instead of grey blocks */
    class Seed(val title: String, val img: String?)
    val seeds = mutableMapOf<Route, Seed>()
    /** a page's own colour (a genre's), which the header takes on while that page is on top */
    val tints = mutableStateMapOf<Route, Color>()

    private var openedAt = 0L
    fun open(r: Route, title: String? = null, img: String? = null, from: ZoomBox? = null) {
        // a second tap while the first page is still opening is dropped
        val now = System.currentTimeMillis()
        if (now - openedAt < 600) return
        openedAt = now
        if (from != null) zoomed[r] = from else zoomed.remove(r)
        if (title != null) seeds[r] = Seed(title, img)
        go(r)
    }
    /** Waits out a page that is just opening from its tile, so new data doesn't replace the tile under it. */
    suspend fun settled() { while (true) { val left = 700 - (System.currentTimeMillis() - openedAt); if (left <= 0) return; delay(left) } }

    fun go(r: Route) {
        if (r == Route.Settings) { tab = RootTab.settings; paths.getValue(RootTab.settings).clear(); return }
        if (path.lastOrNull() != r) path.add(r)
    }
    /** open a library in the Libraries tab, at its root */
    fun root(l: Lib) { lib = l; other = null; paths.getValue(RootTab.libraries).clear(); tab = RootTab.libraries }
    /** the same for a library with no section of its own */
    fun other(id: String) { other = id; paths.getValue(RootTab.libraries).clear(); tab = RootTab.libraries }
    fun back() { if (path.isNotEmpty()) path.removeAt(path.lastIndex) }
    fun select(t: RootTab) { if (t == tab) paths.getValue(t).clear(); tab = t }
}

val Item.route: Route get() = when (type) {
    "Movie" -> Route.Movie(id); "Series" -> Route.Show(id); "Episode" -> Route.Show(seriesId ?: id); "MusicAlbum" -> Route.Album(id)
    "Playlist" -> Route.Playlist(id); "Audio" -> Route.Album(albumId ?: id); "MusicArtist" -> Route.Artist(id); "Book" -> Route.Book(id)
    else -> Route.Photos(id)
}

/** true where nothing can be seen (under the full screen, in the closed queue, a tab in the back): endless animations stop */
val LocalStill = compositionLocalOf { false }
/** true on a tab's first page (no back button above it) */
val LocalRootPage = compositionLocalOf { false }
/** set on a page that grew out of a tile: a pull down from its top closes it */
val LocalCloseOnPull = compositionLocalOf<(() -> Unit)?> { null }
/** goes up by one when a page is refreshed: its sideways rows scroll back to their first column */
val LocalRowsReset = compositionLocalOf { 0 }
