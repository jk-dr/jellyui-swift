package app.monarth.android

import android.content.Intent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File

/** Debug and smoothness-test builds only: signs in and opens one screen from launch extras (route, server, user, pass), for the GitHub tests. */
object Tour {
    private var route: String? = null
    private var server: String? = null
    private var user = ""
    private var pass = ""
    /** extras a screen can look at: "queue" opens the queue over the full player */
    var openQueue = false
    /** route "play": songs=ID,ID (played in that order), more=random|downloads|enjoy, seek=SECONDS (gone to 3 s in), show=full|queue (then the full screen, or its queue) */
    private var songs: List<String> = emptyList()
    private var more: String? = null
    private var seek = 0.0
    private var show: String? = null

    /** tests on a phone without a graphics chip: plain panels, as the glass takes it seconds to draw */
    var plainGlass = false; private set

    /** tests of folding phones, which the emulator is not: "table" or "book", as if half open there */
    var fold: String? = null; private set

    fun read(i: Intent) {
        if (!BuildConfig.DOORS) return
        plainGlass = i.hasExtra("plain"); fold = i.getStringExtra("fold")
        route = i.getStringExtra("route"); server = i.getStringExtra("server"); user = i.getStringExtra("user") ?: ""; pass = i.getStringExtra("pass") ?: ""
        songs = i.getStringExtra("songs")?.split(",") ?: emptyList(); more = i.getStringExtra("more"); seek = i.getStringExtra("seek")?.toDoubleOrNull() ?: 0.0; show = i.getStringExtra("show")
        if (i.hasExtra("tap")) PlayerModel.tap(java.io.File(App.ctx.filesDir, "heard.pcm").outputStream().let { f ->
            { x, _ -> f.write(java.nio.ByteBuffer.allocate(x.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply { asShortBuffer().put(x) }.array()) } })
    }
    suspend fun signIn() {
        val s = server
        if (!BuildConfig.DOORS || Session.isSignedIn || s.isNullOrEmpty()) return
        attempt { Api.login(s, user, pass) } ?: DebugLog.log("tour", "sign-in failed")
    }
    private suspend fun first(kind: String) = attempt { Api.items(mapOf("IncludeItemTypes" to kind, "Recursive" to true, "SortBy" to "SortName", "Limit" to 1)) }?.firstOrNull()

    suspend fun apply() {
        val r = route ?: return
        if (!BuildConfig.DOORS) return
        route = null
        delay(800)
        DebugLog.log("tour", r)
        if (TourExtras.apply(r)) return
        when (r) {
            "home" -> Nav.tab = RootTab.home
            "movies" -> Nav.root(Lib.movies); "shows" -> Nav.root(Lib.shows); "music" -> Nav.root(Lib.music); "live" -> Nav.root(Lib.live); "downloads" -> Nav.root(Lib.downloads)
            "search" -> Nav.tab = RootTab.search
            "settings" -> Nav.tab = RootTab.settings
            "discover-music" -> Nav.go(Route.Discover("music")); "discover-movies" -> Nav.go(Route.Discover("movie")); "discover-tv" -> Nav.go(Route.Discover("tv"))
            "movie" -> first("Movie")?.let { Nav.go(Route.Movie(it.id)) }
            "show" -> first("Series")?.let { Nav.go(Route.Show(it.id)) }
            "video" -> first("Movie")?.let { Nav.play = PlayRequest(it.id) }
            "episode" -> first("Episode")?.let { Nav.play = PlayRequest(it.id) }
            "album" -> first("MusicAlbum")?.let { Nav.go(Route.Album(it.id)) }
            "artist" -> first("MusicArtist")?.let { Nav.go(Route.Artist(it.id)) }
            "playlist" -> first("Playlist")?.let { Nav.go(Route.Playlist(it.id)) }
            "genre" -> attempt { Api.get<ItemsResult>("/Genres", mapOf("userId" to Api.uid, "Limit" to 1)) }?.items?.firstOrNull()?.let { Nav.go(Route.Genre(it.name ?: "")) }
            "photos", "books" -> attempt { Api.views() }?.firstOrNull { it.collectionType == if (r == "books") "books" else "homevideos" }?.let { Nav.other(it.id) }
            "book" -> first("Book")?.let { Nav.go(Route.Book(it.id)) }
            "play" -> {
                val by = attempt { Api.items(mapOf("Ids" to songs.joinToString(","), "Fields" to "AlbumArtist,RunTimeTicks")) }?.associateBy { it.id } ?: return
                PlayerModel.play(songs.mapNotNull { by[it] }, 0, when (more) { "random" -> QueueMore(QueueSource.Random); "downloads" -> QueueMore(QueueSource.Downloads); "enjoy" -> QueueMore(QueueSource.Enjoy); else -> null })
                if (seek > 0) { delay(3000); PlayerModel.seek(seek) }
                if (show != null) { delay(1500); PlayerModel.showFull = true; DebugLog.log("tour", "full screen"); if (show == "queue") { delay(1500); openQueue = true } }
            }
            "mini", "nowplaying", "lyrics", "queue" -> {
                val songs = attempt { Api.items(mapOf("IncludeItemTypes" to "Audio", "Recursive" to true, "SortBy" to "SortName", "Limit" to 12)) } ?: return
                val s = (if (r == "lyrics") attempt { Api.items(mapOf("IncludeItemTypes" to "Audio", "Recursive" to true, "Limit" to 1, "HasLyrics" to true)) }?.firstOrNull() else null) ?: songs.firstOrNull() ?: return
                PlayerModel.play(listOf(s) + songs.filter { it.id != s.id })
                if (r != "mini") { delay(1000); PlayerModel.showFull = true }
                if (r == "queue") { delay(1500); openQueue = true }
            }
            "notifications" -> Notes.show()
            // the log's tests: an app that is busy for longer than Android allows, and one short hold-up
            "freeze" -> { DebugLog.log("tour", "freezes"); Thread.sleep(60_000) }
            "holdup" -> { Nav.tab = RootTab.settings; delay(3000); Thread.sleep(700) }
            "edit-movie", "edit-show", "edit-episode", "edit-song", "edit-album" -> first(mapOf("movie" to "Movie", "show" to "Series", "episode" to "Episode", "song" to "Audio", "album" to "MusicAlbum").getValue(r.drop(5)))?.let { Editor.open(it.id) }
            else -> if (r.startsWith("play-")) Nav.play = PlayRequest(r.drop(5)) // an item's id
            else if (r.startsWith("tmdb-")) Nav.play = PlayRequest(tmdb = r.drop(5))
            else if (r.startsWith("kept-")) keptVideo(r.drop(5))
            else if (r.startsWith("server-")) { Nav.tab = RootTab.settings; ServerPage.entries.firstOrNull { it.name == r.drop(7) }?.let { Nav.go(Route.Server(it)) } }
            else if (r.startsWith("settings-")) { Nav.tab = RootTab.settings; SettingsPage.entries.firstOrNull { it.name == r.drop(9) }?.let { Nav.go(Route.SettingsPage(it)) } }
        }
    }

    /** puts a film or episode (and its subtitles) in the downloads as if it had been saved, then plays it once the server is gone */
    private suspend fun keptVideo(id: String) {
        val it = attempt { Api.item(id) } ?: return
        val dir = VideoDownloads.dir
        suspend fun save(path: String, name: String) = withContext(Dispatchers.IO) { attempt { Api.client.newCall(Request.Builder().url(Api.keyed(path)!!).build()).await().use { r -> File(dir, name).outputStream().use { o -> r.body.byteStream().copyTo(o) } } } }
        for (n in 1..5) { save("/Videos/$id/stream?static=true", "$id.mp4"); if (File(dir, "$id.mp4").length() > 0) break; delay(1000) }
        save("/Videos/$id/$id/Subtitles/3/0/Stream.vtt", "$id.3.vtt")
        VideoDownloads.items[id] = DLItem(id, it.type ?: "Movie", it.title, it.seriesId, it.seriesName, it.parentIndexNumber, it.indexNumber, runtime = it.seconds, file = "$id.mp4", state = DLState.done, progress = 1.0,
            position = 30.0, needsSync = true, subs = listOf(DLSub(3, "eng", "English", "$id.3.vtt", isDefault = true)))
        DebugLog.log("tour", "kept")
        while (Net.online) delay(500)
        Nav.play = PlayRequest(id)
    }
}
