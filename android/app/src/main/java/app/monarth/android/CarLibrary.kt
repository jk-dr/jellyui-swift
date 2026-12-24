package app.monarth.android

import android.content.ContentResolver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The app's own lists for the car (CarTree): the server's while there is a connection, the phone's without one. */
private object CarLists : CarSource {
    private const val FIELDS = "AlbumArtist,RunTimeTicks"
    /** the rows are kept a while: the song tapped must come from the row that was shown */
    private val kept = HashMap<String, Pair<Long, List<Item>>>()
    private suspend fun keep(k: String, minutes: Int, f: suspend () -> List<Item>): List<Item> {
        val key = "$k ${Net.online} ${Session.userId}"
        kept[key]?.let { (at, l) -> if (System.currentTimeMillis() - at < minutes * 60_000L) return l }
        val l = f()
        if (l.isNotEmpty()) { if (kept.size > 40) kept.clear(); kept[key] = System.currentTimeMillis() to l }
        return l
    }
    private suspend fun local(f: () -> List<Item>): List<Item> = withContext(Dispatchers.IO) { f() }
    private fun Item.isBy(who: String) = who == title || albumArtist == who || who in (artists ?: emptyList())

    override suspend fun quick() = keep("quick", 30) { if (Net.online) randomList(24) else savedSongs().shuffled().take(24) }
    override suspend fun enjoy() = keep("enjoy", 30) { if (Net.online) enjoyedSongs() else local { Local.enjoyed() } }
    override suspend fun recent() = keep("recent", 5) { if (Net.online) attempt { songList(mapOf("SortBy" to "DateCreated", "SortOrder" to "Descending", "Limit" to 25)) } ?: emptyList() else savedSongs().take(25) }
    override suspend fun favourites() = keep("favourites", 1) {
        if (Net.online) Api.favouriteSongs().ifEmpty { attempt { songList(mapOf("Filters" to "IsFavorite", "SortBy" to "SortName", "Limit" to 1000)) } ?: emptyList() } else savedSongs().filter { Favs.isFav(it) }
    }
    override suspend fun playlists(saved: Boolean) = keep("playlists $saved", 5) { if (saved || !Net.online) local { KeptPlaylists.available() } else Api.playlists().filter { !isFavouritesList(it) } }
    override suspend fun albums(saved: Boolean) = keep("albums $saved", 10) {
        if (!saved && Net.online) Api.albums()
        else savedSongs().filter { it.albumId != null }.groupBy { it.albumId!! }.map { (id, l) -> val s = l[0]; Item(id = id, name = s.album ?: "", type = "MusicAlbum", albumArtist = s.albumArtist ?: s.artistLine, cover = Pic.square(s, 600)) }.sortedBy { it.title.lowercase() }
    }
    override suspend fun artists(saved: Boolean) = keep("artists $saved", 10) {
        if (!saved && Net.online) attempt { Api.get<ItemsResult>("/Artists/AlbumArtists", mapOf("userId" to Api.uid, "SortBy" to "SortName", "SortOrder" to "Ascending", "Limit" to 5000, "EnableImageTypes" to "Primary", "ImageTypeLimit" to 1)).items } ?: emptyList()
        // (an artist on the phone goes by the name: the saved songs know no id for one)
        else savedSongs().groupBy { it.albumArtist ?: it.artists?.firstOrNull() ?: "" }.filterKeys { it.isNotEmpty() }.map { (n, l) -> Item(id = n, name = n, type = "MusicArtist", cover = Pic.square(l[0], 600)) }.sortedBy { it.title.lowercase() }
    }
    override suspend fun savedSongs(): List<Item> = local { SongCache.savedItems() }
    override suspend fun playlistSongs(id: String, saved: Boolean) = keep("playlist $id $saved", 2) { if (saved || !Net.online) local { KeptPlaylists.songs(id) } else attempt { Api.playlistSongs(id) } ?: emptyList() }
    override suspend fun albumSongs(id: String, saved: Boolean) = keep("album $id $saved", 2) {
        if (saved || !Net.online) savedSongs().filter { it.albumId == id }.sortedWith(compareBy({ it.parentIndexNumber ?: 0 }, { it.indexNumber ?: 0 }, { it.title }))
        else attempt { songList(mapOf("AlbumIds" to id, "SortBy" to "ParentIndexNumber,IndexNumber,SortName")) } ?: emptyList()
    }
    override suspend fun artistSongs(id: String, saved: Boolean) = keep("artist $id $saved", 2) {
        // (`local`: the library's songs only; without it the server also looks online)
        if (saved) savedSongs().filter { it.isBy(id) } else if (!Net.online) savedSongs().filter { s -> Api.savedItem(id)?.let { s.isBy(it.title) } ?: s.isBy(id) }
        else attempt { songList(mapOf("ArtistIds" to id, "SortBy" to "PlayCount,SortName", "SortOrder" to "Descending", "Limit" to 200, "local" to 1)) } ?: emptyList()
    }
    override suspend fun search(q: String) = keep("search $q", 5) {
        if (Net.online) attempt { Api.items(mapOf("searchTerm" to q, "Recursive" to true, "Limit" to 60, "IncludeItemTypes" to "MusicAlbum,Audio,Playlist,MusicArtist", "Fields" to FIELDS, "EnableImageTypes" to "Primary", "local" to 1)) } ?: emptyList()
        else { val w = CarTree.plain(q); (savedSongs().filter { w in CarTree.plain("${it.title} ${it.artistLine} ${it.album ?: ""}") }.map { it.copy(type = "Audio") } + playlists(true).filter { w in CarTree.plain(it.title) }) }
    }
    override fun picture(it: Item): String? = it.cover ?: Pic.square(it, 600)
}

/** Playing from the car's lists, and from what is said ("play …"), here or on the phone. */
@OptIn(UnstableApi::class)
object CarMusic {
    val tree = CarTree(CarLists)

    /** The song tapped, and after it what the app's own page would play on with. */
    suspend fun play(id: String): Boolean {
        val list = CarTree.list(id) ?: return false
        val l = tree.songs(list) ?: return false
        val want = CarTree.songId(id)
        val i = l.indexOfFirst { it.id == want }
        if (i < 0) { // the row is another one by now: the song itself, then more like it
            val s = SongCache.savedItems().firstOrNull { it.id == want } ?: attempt { songList(mapOf("Ids" to want)) }?.firstOrNull() ?: return false
            PlayerModel.play(listOf(s), 0, QueueMore.randomly(50)); return true
        }
        Scores.markDirect(want)
        when (list) {
            "quick" -> PlayerModel.play(shuffledFrom(l, i), 0, QueueMore.randomly(50))
            "enjoy" -> PlayerModel.play(shuffledFrom(l, i), 0, QueueMore.enjoy(l))
            "recent" -> PlayerModel.play(l, i, QueueMore.downloads(l.size))
            else -> if (list.startsWith("search|")) PlayerModel.play(listOf(l[i]), 0, QueueMore.randomly(50)) else PlayerModel.play(l, i)
        }
        return true
    }
    /** a whole list, from its start */
    private suspend fun playList(list: String, mixed: Boolean = false): Boolean {
        val l = tree.songs(list)?.takeIf { it.isNotEmpty() } ?: return false
        if (mixed) PlayerModel.shuffle(l) else PlayerModel.play(l, 0)
        return true
    }

    /** the kind of thing the voice said it wants, with its name */
    class Focus(val type: String, val name: String, val artist: String?)
    fun focus(x: Bundle?): Focus? {
        fun s(k: String) = x?.getString(k)?.takeIf { it.isNotBlank() }
        val artist = s(MediaStore.EXTRA_MEDIA_ARTIST)
        return when (x?.getString(MediaStore.EXTRA_MEDIA_FOCUS)) {
            MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE -> artist?.let { Focus("MusicArtist", it, null) }
            MediaStore.Audio.Albums.ENTRY_CONTENT_TYPE -> s(MediaStore.EXTRA_MEDIA_ALBUM)?.let { Focus("MusicAlbum", it, artist) }
            @Suppress("DEPRECATION") MediaStore.Audio.Playlists.ENTRY_CONTENT_TYPE -> @Suppress("DEPRECATION") s(MediaStore.EXTRA_MEDIA_PLAYLIST)?.let { Focus("Playlist", it, null) }
            "vnd.android.cursor.item/audio" -> s(MediaStore.EXTRA_MEDIA_TITLE)?.let { Focus("Audio", it, artist) }
            else -> null
        }
    }

    /** "Play X". Nothing said ("play some music"): the last queue goes on, or everything is shuffled. */
    suspend fun say(said: String, focus: Focus? = null): Boolean {
        val q = focus?.name ?: said.trim()
        DebugLog.log("car", "asked to play something")
        if (q.isEmpty()) return Around.act { PlayerModel.play() } || Around.shuffle()
        if (CarTree.plain(q) in setOf("favourites", "favorites", "my favourites", "my favorites")) return playList("favourites", mixed = true)
        val split = CarTree.by(q)
        val whole = CarLists.search(q)
        val by = focus?.artist ?: split?.second
        // "song by artist": looked for as one name first, as some songs have a "by" of their own
        val hit = if (whole.isNotEmpty()) CarTree.best(q, narrowed(whole, focus?.artist), focus?.type) else split?.let { (t, _) -> CarTree.best(t, narrowed(CarLists.search(t), by), focus?.type) }
        if (hit == null) return false
        return when (hit.type) {
            "MusicArtist" -> playList("artist|${hit.id}", mixed = true); "MusicAlbum" -> playList("album|${hit.id}"); "Playlist" -> playList("playlist|${hit.id}")
            else -> { Scores.markDirect(hit.id); PlayerModel.play(listOf(hit), 0, QueueMore.randomly(50)); true }
        }
    }
    /** those by that artist, if there are any */
    private fun narrowed(l: List<Item>, artist: String?): List<Item> { val a = CarTree.plain(artist ?: return l); return l.filter { a in CarTree.plain("${it.artistLine} ${it.albumArtist ?: ""}") }.ifEmpty { l } }
}

/** What a car (or a watch) may browse, search and play. */
@OptIn(UnstableApi::class)
class CarLibrary : PlaybackService.Library() {
    private val cars = mutableSetOf<MediaSession.ControllerInfo>()

    // MARK: who may look

    /** The library is shown to the system, to this app, and to Google's own car, watch and voice apps, known by the certificates they are signed
     *  with (as in Google's own sample player). Any other app gets the play controls and nothing of what is in the library. */
    private fun knows(c: MediaSession.ControllerInfo): Boolean {
        if (c.isTrusted) return true
        val certs = KNOWN[c.packageName] ?: return false
        if (!c.isPackageNameVerified) return false
        val pm = App.ctx.packageManager
        return certs.any { x -> runCatching { pm.hasSigningCertificate(c.packageName, x.hexToByteArray(), android.content.pm.PackageManager.CERT_INPUT_SHA256) }.getOrDefault(false) }
    }

    override fun onConnect(s: MediaSession, c: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
        val r = super.onConnect(s, c)
        val known = knows(c)
        if (!known) {
            DebugLog.log("car", "${c.packageName}: controls only")
            val b = r.availableSessionCommands.buildUpon()
            for (x in MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.commands) if (x !in MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.commands) b.remove(x)
            return MediaSession.ConnectionResult.AcceptedResultBuilder(s).setAvailableSessionCommands(b.build()).build()
        }
        if (s.isAutoCompanionController(c) || s.isAutomotiveController(c)) { DebugLog.log("car", "connected"); cars += c; later { PlaybackService.inCar = cars.isNotEmpty() } }
        return r
    }
    override fun onDisconnected(s: MediaSession, c: MediaSession.ControllerInfo) { if (cars.remove(c)) later { PlaybackService.inCar = cars.isNotEmpty() } }
    /** (not while the session is still answering) */
    private fun later(f: () -> Unit) { Handler(Looper.getMainLooper()).post(f) }

    // MARK: looking

    private fun <T : Any> answer(p: LibraryParams?, f: suspend () -> LibraryResult<T>): ListenableFuture<LibraryResult<T>> {
        if (!Session.isSignedIn) return Futures.immediateFuture(LibraryResult.ofError(SessionError(SessionError.ERROR_SESSION_AUTHENTICATION_EXPIRED, "Sign in to Monarth on your phone"), p ?: LibraryParams.Builder().build()))
        val r = SettableFuture.create<LibraryResult<T>>()
        App.main { r.set(try { f() } catch (e: Exception) { DebugLog.log("car", "failed: $e"); LibraryResult.ofError(SessionError.ERROR_IO) }) }
        return r
    }

    override fun onGetLibraryRoot(s: MediaLibrarySession, c: MediaSession.ControllerInfo, p: LibraryParams?): ListenableFuture<LibraryResult<MediaItem>> =
        // (the root is given signed out too: what is in it says why there is nothing)
        Futures.immediateFuture(LibraryResult.ofItem(item(CarNode(CarTree.ROOT, "Monarth", folder = true)), LibraryParams.Builder().setExtras(style(false).apply { putBoolean("android.media.browse.SEARCH_SUPPORTED", true) }).build()))

    override fun onGetItem(s: MediaLibrarySession, c: MediaSession.ControllerInfo, id: String): ListenableFuture<LibraryResult<MediaItem>> = answer(null) {
        val list = CarTree.list(id)
        if (list == null) CarMusic.tree.folder(id)?.let { LibraryResult.ofItem(item(it), null) } ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        else CarMusic.tree.songs(list)?.firstOrNull { it.id == CarTree.songId(id) }?.let { LibraryResult.ofItem(item(CarMusic.tree.row(list, it, null)), null) } ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
    }

    override fun onGetChildren(s: MediaLibrarySession, c: MediaSession.ControllerInfo, parent: String, page: Int, size: Int, p: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = answer(p) {
        val l = CarMusic.tree.children(parent, Net.online) ?: return@answer LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        DebugLog.log("car", "$parent: ${l.size}")
        LibraryResult.ofItemList(CarTree.page(l, page, size).map(::item), p)
    }

    override fun onSearch(s: MediaLibrarySession, c: MediaSession.ControllerInfo, q: String, p: LibraryParams?): ListenableFuture<LibraryResult<Void>> = answer(p) {
        s.notifySearchResultChanged(c, q, CarMusic.tree.found(q).size, p)
        LibraryResult.ofVoid(p)
    }
    override fun onGetSearchResult(s: MediaLibrarySession, c: MediaSession.ControllerInfo, q: String, page: Int, size: Int, p: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
        answer(p) { LibraryResult.ofItemList(CarTree.page(CarMusic.tree.found(q), page, size).map(::item), p) }

    // MARK: playing

    /** A song tapped in one of the lists, or "play …": the app's own player starts it, and the session is told what plays now. */
    override fun onSetMediaItems(s: MediaSession, c: MediaSession.ControllerInfo, l: List<MediaItem>, start: Int, ms: Long): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        val it = l.getOrNull(if (start == C.INDEX_UNSET) 0 else start)
        val said = it?.requestMetadata?.searchQuery
        if (it == null || said == null && CarTree.list(it.mediaId) == null) return super.onSetMediaItems(s, c, l, start, ms)
        val r = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
        App.main {
            try {
                if (!Session.isSignedIn || !knows(c)) throw UnsupportedOperationException("not signed in, or not known")
                val ok = if (said != null) CarMusic.say(said, CarMusic.focus(it.requestMetadata.extras)) else CarMusic.play(it.mediaId)
                val now = PlayerModel.current
                if (!ok || now == null) throw UnsupportedOperationException("nothing found")
                DebugLog.log("car", "plays")
                r.set(MediaSession.MediaItemsWithStartPosition(listOf(PlayerFace.mediaItem(now)), 0, C.TIME_UNSET))
            } catch (e: Exception) { DebugLog.log("car", "not played: ${e.message}"); r.setException(e) }
        }
        return r
    }

    // MARK: as the car wants them

    private fun style(grid: Boolean) = Bundle().apply {
        putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, if (grid) MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM else MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
        putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
    }
    private fun item(n: CarNode): MediaItem {
        val x = if (n.folder) style(n.grid) else Bundle()
        n.group?.let { x.putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, it) }
        val glyph = when (n.icon) { "home" -> R.drawable.ic_home; "library" -> R.drawable.ic_library; "phone" -> R.drawable.ic_phone; "heart" -> R.drawable.ic_heart; "music" -> R.drawable.ic_playing; else -> null }
        val art = glyph?.let { Uri.parse("${ContentResolver.SCHEME_ANDROID_RESOURCE}://${App.ctx.packageName}/$it") } ?: CoverProvider.uri(n.picture)
        val kind = when (n.kind) {
            CarNode.Kind.mixed -> MediaMetadata.MEDIA_TYPE_FOLDER_MIXED; CarNode.Kind.song -> MediaMetadata.MEDIA_TYPE_MUSIC; CarNode.Kind.album -> MediaMetadata.MEDIA_TYPE_ALBUM
            CarNode.Kind.artist -> MediaMetadata.MEDIA_TYPE_ARTIST; CarNode.Kind.playlist -> MediaMetadata.MEDIA_TYPE_PLAYLIST; CarNode.Kind.albums -> MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS
            CarNode.Kind.artists -> MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS; CarNode.Kind.playlists -> MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS
        }
        return MediaItem.Builder().setMediaId(n.id).setMediaMetadata(MediaMetadata.Builder().setTitle(n.title).setArtist(n.line.ifEmpty { null }).setSubtitle(n.line.ifEmpty { null }).setArtworkUri(art)
            .setIsBrowsable(n.folder).setIsPlayable(!n.folder).setMediaType(kind).setExtras(x).build()).build()
    }

    private companion object {
        /** (public certificates of Google's apps, SHA-256) */
        val KNOWN = mapOf(
            "com.google.android.projection.gearhead" to listOf("fdb00c43dbde8b51cb312aa81d3b5fa17713adb94b28f598d77f8eb89daceedf", "1ca8dcc0bed3cbd872d2cb791200c0292ca9975768a82d676b8b424fb65b5295"),
            "com.google.android.wearable.app" to listOf("85cd5973541be6f477d847a0bcc6aa2527684b819cd5968529664cb07157b6fe"),
            "com.google.android.googlequicksearchbox" to listOf("f0fd6c5b410f25cb25c3b53346c8972fae30f8ee7411df910480ad6b2d60db83"),
        )
    }
}
