package app.monarth.android

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

private const val FIELDS = "AlbumArtist,RunTimeTicks,CanDelete"

private fun songQuery(q: Map<String, Any?>): Map<String, Any?> = mapOf("userId" to Api.uid, "IncludeItemTypes" to "Audio", "Recursive" to true, "Fields" to FIELDS) + q
suspend fun songList(q: Map<String, Any?> = emptyMap()): List<Item> = Api.get<ItemsResult>("/Items", songQuery(q)).items
/** what the same songs request answered last time, kept on the phone (null if never asked) */
private fun savedSongList(q: Map<String, Any?>): List<Item>? = Api.saved<ItemsResult>("/Items", songQuery(q))?.items
suspend fun randomList(n: Int): List<Item> = attempt { songList(mapOf("Limit" to n, "SortBy" to "Random")) } ?: emptyList()

/** The songs with the highest short-term score, in the server's order (at most 25) */
suspend fun enjoyedSongs(): List<Item> {
    val all = attempt { parseJson(Api.request("/JellyUI/ShortScores", mapOf("limit" to 300), quiet = true)) }["items"].list.mapNotNull { it["id"].str }
    if (all.isEmpty()) return emptyList()
    // the whole ranking is kept for offline, where it orders the saved songs
    Prefs.set("shortScoreIds", all.map { Scores.norm(it) })
    val ids = all.take(40)
    val by = attempt { Api.items(mapOf("Ids" to ids.joinToString(","), "Fields" to "AlbumArtist,RunTimeTicks", "EnableUserData" to true)) }?.associateBy { Scores.norm(it.id) } ?: return emptyList()
    return ids.mapNotNull { by[Scores.norm(it)] }.take(25)
}


fun slug(n: String): String = n.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')

private val LIVE = Regex("\\s*[(\\[]\\s*live\\b([^)\\]]*)[)\\]]", RegexOption.IGNORE_CASE)
private val LIVE_WORD = Regex("^(version|recording|performance)\\b\\s*", RegexOption.IGNORE_CASE)
/** "Song (Live)" -> title + a LIVE tag, as the web UI showed it. */
data class SongName(val t: String, val live: Boolean)
fun songName(name: String): SongName {
    val m = LIVE.find(name) ?: return SongName(name.trim().ifEmpty { name }, false)
    val rest = m.groupValues[1].trim().replace(LIVE_WORD, "")
    return SongName(name.replaceRange(m.range, if (rest.isEmpty()) "" else " ($rest)").trim().ifEmpty { name }, true)
}


// MARK: - Menus

/** The account's playlists, for the menus that add to one. */
object PlaylistCache {
    var list by mutableStateOf<List<Item>>(emptyList())
        private set
    private var at = 0L
    private var whose: String? = null
    fun load() {
        if (whose != Session.userId) { list = emptyList(); at = 0; whose = Session.userId }
        if (System.currentTimeMillis() - at < 60_000) return
        at = System.currentTimeMillis()
        App.main { list = Api.playlists() }
    }
    fun reset() { at = 0; load() }
    /** those songs can be put on: all but the app's own Favourites, which follows the hearts */
    val addable: List<Item> get() = list.filter { !isFavouritesList(it) }
}

/** Which playlists this account may change, asked once each as their tiles come up, so a held one's menu has its items at once. */
object PlaylistRights {
    private val may = mutableStateMapOf<String, Boolean>()
    private fun key(it: Item) = Api.uid + it.id
    fun can(it: Item) = may[key(it)] == true
    suspend fun ask(it: Item) {
        if (it.id == "favourites" || it.id.startsWith("mix-") || isFavouritesList(it) || !Net.online || can(it)) return
        val k = key(it); if (Playlists.canEdit(it.id)) may[k] = true
    }
}

/** The items that put songs on a playlist, or on a new one. `back`: this list took the place of another menu. */
@Composable
fun AddToPlaylistItems(songs: List<Item>, close: () -> Unit, back: (() -> Unit)? = null) {
    LaunchedEffect(Unit) { PlaylistCache.load() }
    if (back != null) MenuItem("Back", Ic.back, action = back)
    MenuItem("New playlist…", Ic.plus) { close(); PlaylistEditor.target = PlaylistTarget(songs = songs) }
    for (p in PlaylistCache.addable) MenuItem(p.title, Ic.playlist) { close(); Playlists.put(p, songs.map { it.id }) }
}

/** A round button that opens the playlists to add these songs to. */
@Composable
fun AddToPlaylist(songs: List<Item>, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        RoundBtn("Add all to playlist", songs.isNotEmpty(), { open = true }) { Icon("playlist", 20, Pink) }
        Menu(open, { open = false }) { AddToPlaylistItems(songs, { open = false }) }
    }
}

@Composable
private fun RoundBtn(label: String, enabled: Boolean, action: () -> Unit, icon: @Composable () -> Unit) =
    Box(Modifier.named(label).alpha(if (enabled) 1f else 0.55f).tap(enabled, action = action).size(44.dp).background(SurfaceHi, CircleShape), Alignment.Center) { icon() }

/** An album's or playlist's menu: Add all to queue, Add all to playlist (or a new one), and Favourite when `favOn` is given.
 *  `editId`: an album, for administrators. `playlist`: one this account may change. */
@Composable
fun ListMenu(songs: List<Item>, favOn: Boolean? = null, editId: String? = null, playlist: Item? = null, onFav: () -> Unit = {}) {
    var open by remember { mutableStateOf(false) }
    var lists by remember { mutableStateOf(false) }
    val close = { open = false }
    Box {
        RoundBtn("More", songs.isNotEmpty() || playlist != null, { lists = false; open = true }) { Icon("moreV", 20, Pink) }
        Menu(open, close) {
            if (lists) { AddToPlaylistItems(songs, close) { lists = false }; return@Menu }
            if (songs.isNotEmpty()) {
                MenuItem("Add all to queue", Ic.queueAdd) { close(); PlayerModel.addToQueue(songs) }
                MenuItem("Add all to playlist", Ic.playlist) { lists = true }
            }
            if (favOn != null) MenuItem(if (favOn) "Remove from favourites" else "Add to favourites", if (favOn) Ic.heartOff else Ic.heart) { close(); onFav() }
            if (editId != null && admin && Net.online) MenuItem("Edit album", Ic.edit) { close(); Editor.target = editId }
            if (playlist != null) {
                MenuItem("Edit playlist", Ic.edit) { close(); PlaylistEditor.target = PlaylistTarget(playlist) }
                MenuItem("Delete playlist", Ic.trash, danger = true) { close(); Confirm.ask(Playlists.delete(playlist)) }
            }
        }
    }
}

/** The items of a song's menu: Play next, Add to queue, Add to playlist, Favourite, Go to album and artist, Edit, the deletes. In the
 *  player without the first two, nor the two places (there the name itself opens them: SongPlaces). */
@Composable
fun SongMenuItems(it: Item, close: () -> Unit, player: Boolean = false, /** the playlist it is shown in, if it can be taken off */ takeOff: (() -> Unit)? = null, more: @Composable () -> Unit = {}) {
    var lists by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { PlaylistCache.load() }
    if (lists) return AddToPlaylistItems(listOf(it), close) { lists = false }
    // the artist's page; a song by several lists them to choose from
    var artists by remember { mutableStateOf(false) }
    val who = remember(it) { (it.artistItems ?: emptyList()).filter { a -> a.id != null } }
    fun open(a: ArtistRef) { close(); PlayerModel.showFull = false; Nav.go(Route.Artist(a.id!!)) }
    if (artists) {
        MenuItem("Back", Ic.back) { artists = false }
        for (a in who) MenuItem(a.name ?: "Artist", Ic.person) { open(a) }
        return
    }
    if (!player) { // the full screen's song is the one playing
        MenuItem("Play next", Ic.playNext) { close(); PlayerModel.playNext(it) }
        MenuItem("Add to queue", Ic.queueAdd) { close(); PlayerModel.addToQueue(listOf(it)) }
    }
    MenuItem("Start radio", Ic.radio) { close(); App.main { Plugin.startRadio(it) } }
    MenuItem("Add to playlist", Ic.playlist) { lists = true }
    if (takeOff != null) MenuItem("Remove from this playlist", Ic.minusCircle) { close(); takeOff() }
    val fav = Favs.isFav(it)
    MenuItem(if (fav) "Remove from favourites" else "Add to favourites", if (fav) Ic.heartOff else Ic.heart) { close(); Favs.toggle(it) }
    if (player) MenuItem("Equaliser", Ic.sliders) { close(); SongEq.song = it }
    if (!player) it.albumId?.let { a -> MenuItem("Go to album", Ic.album) { close(); Nav.go(Route.Album(a)) } }
    if (player) Unit
    else if (who.size > 1) MenuItem("Go to artist", Ic.person) { artists = true }
    else if (who.size == 1) MenuItem("Go to artist", Ic.person) { open(who[0]) }
    else if (it.artistLine.isNotEmpty() && Net.online && !PlayerModel.isOnline(it)) MenuItem("Go to artist", Ic.person) {
        // a list saved before artists were kept with their ids: asked for now
        close(); findArtist(it, ::open)
    }
    more()
    // only a song that is in the library
    if (admin && Net.online && !PlayerModel.isOnline(it)) MenuItem("Edit", Ic.edit) { close(); Editor.target = it.id }
    // the deletes come last, the one that can't be undone at the very bottom
    if (SongCache.isSaved(it.id)) MenuItem("Delete my download", Ic.downloadCircle, danger = true) { close(); SongCache.drop(it.id) }
    // only where the server lets this account delete it
    if (it.canDelete == true) MenuItem("Delete from storage", Ic.trash, danger = true) { close(); Confirm.ask(DeleteSong(it)) }
}

/** Asks the server who a song is by. */
private fun findArtist(it: Item, open: (ArtistRef) -> Unit) {
    App.main {
        val a = Api.freshSong(it.id)?.artistItems?.firstOrNull { a -> a.id != null }
        if (a != null) open(a) else Confirm.ask(Notice("Couldn’t open the artist", "The server has no page for ${it.artistLine}."))
    }
}

private fun artistsOf(it: Item) = (it.artistItems ?: emptyList()).filter { a -> a.id != null }
private fun canAskArtist(it: Item) = it.artistLine.isNotEmpty() && Net.online && !PlayerModel.isOnline(it)
/** the name of the playing song leads somewhere (a song that isn't in the library may have neither album nor artist) */
fun hasPlaces(it: Item) = it.albumId != null || artistsOf(it).isNotEmpty() || canAskArtist(it)

/** Where the name of the playing song leads: its album, and the page of each of its artists. */
@Composable
fun SongPlaces(it: Item, open: Boolean, modifier: Modifier = Modifier, close: () -> Unit) = Menu(open, close, modifier) {
    val who = remember(it) { artistsOf(it) }
    fun go(r: Route) { close(); PlayerModel.showFull = false; Nav.go(r) }
    fun artist(a: ArtistRef) = go(Route.Artist(a.id!!))
    it.albumId?.let { a -> MenuItem("Go to album", Ic.album) { go(Route.Album(a)) } }
    for (a in who) MenuItem(if (who.size == 1) "Go to artist" else "Go to ${a.name ?: "artist"}", Ic.person) { artist(a) }
    if (who.isEmpty() && canAskArtist(it)) MenuItem("Go to artist", Ic.person) { close(); findArtist(it, ::artist) }
}

/** A song's menu, opening where it is put (inside a Box). */
@Composable
fun SongMenu(it: Item, open: Boolean, close: () -> Unit, player: Boolean = false, takeOff: (() -> Unit)? = null) = Menu(open, close) { SongMenuItems(it, close, player, takeOff) }

/** Deleting a song's file from the server (asked first: it cannot be undone). */
fun DeleteSong(it: Item) = ConfirmRequest("Delete “${it.title}”?", "This deletes the song's file from the server's storage for everyone. It can't be undone.", "Delete") {
    try {
        Api.request("/Items/${it.id}", method = "DELETE")
        SongCache.drop(it.id)
        PlayerModel.removeEverywhere(it.id)
        Mem.clear() // pages kept in memory would show it again
        SearchStore.songDeleted(it.id)
        LibraryChanges.deleted.tryEmit(it.id) // the lists on screen drop it now
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        Confirm.ask(Notice("Couldn’t delete it", e.message ?: "Something went wrong"))
    }
}

/** The playlist the app keeps for favourite songs (named Favourites on the server) */
fun isFavouritesList(it: Item): Boolean = it.type == "Playlist" && it.title.equals("Favourites", true)

// MARK: - Rows and tiles

@Composable
fun EqBars(playing: Boolean, modifier: Modifier = Modifier) = Row(modifier.height(14.dp), Arrangement.spacedBy(2.dp), Alignment.Bottom) {
    for (h in floatArrayOf(0.55f, 1f, 0.7f)) Box(Modifier.size(3.dp, 14.dp * if (playing) h else 0.35f).background(Pink, RoundedCornerShape(1.dp)))
}

/** A mix's picture: its songs' covers drifting right to left, round and round, faded at both ends; a cover plays its song.
 *  Placeholders drift while the songs load. */
@Composable
private fun MixStrip(songs: List<Item>, onPlay: (Int) -> Unit) {
    val row = remember(songs) { val all = songs.withIndex().take(30); val r = all.toMutableList(); while (r.isNotEmpty() && r.size < 10) r += all; r.toList() }
    val clock = rememberClock(!LocalStill.current)
    val n = maxOf(1, row.size)
    Box(Modifier.fillMaxWidth().height(104.dp).clip(RoundedCornerShape(10.dp)).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        drawRect(Brush.horizontalGradient(0f to Color.Transparent, 0.07f to Color.Black, 0.93f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
    }) {
        // 5 s a cover
        Row(Modifier.wrapWide().graphicsLayer { val period = n * 5000L; translationX = -(clock.longValue % period) / period.toFloat() * n * 114.dp.toPx() }, Arrangement.spacedBy(10.dp)) {
            if (row.isEmpty()) repeat(12) { Box(Modifier.size(104.dp).background(hex(0x18181C), RoundedCornerShape(10.dp))) }
            else repeat(n + minOf(n, 12)) { k -> val (i, s) = row[k % n]; Pic_(Pic.thumb(s, 312), Modifier.named("Play ${s.title}").tap { onPlay(i) }.size(104.dp), 10.dp) }
        }
    }
}

/** A song row: cover, title over "artist • length", a heart when it is a favourite, and a menu button. Hold it for the menu too. */
@Composable
fun SongRow(it: Item, index: Int, modifier: Modifier = Modifier, showArt: Boolean = true, showIndex: Boolean = true, /** the Favourites page's red rows */ rowBg: Color? = null, takeOff: (() -> Unit)? = null, onPlay: (Int) -> Unit) {
    val now = PlayerModel.current?.id == it.id
    val n = remember(it.title) { songName(it.title) }
    val len = mmss(it.runTimeTicks)
    val can = Net.playable(it)
    var menu by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    // the row's box takes in the three dots too
    Row(modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp).fillMaxWidth().background(if (now) hex(0x1D1618) else rowBg ?: hex(0x121214), shape).then(if (now) Modifier.border(1.2.dp, Pink.copy(alpha = 0.35f), shape) else Modifier).padding(end = 4.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        // offline and not saved on the phone: it can't play, and the queue skips it
        Row(Modifier.weight(1f).alpha(if (can) 1f else 0.35f).tap(long = { menu = true }) { if (can) onPlay(index) }.padding(start = 12.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            if (showIndex) Box(Modifier.size(24.dp, 20.dp), Alignment.CenterEnd) { if (now) EqBars(PlayerModel.isPlaying) else Txt("${it.indexNumber ?: (index + 1)}", q(15, DimText), lines = 1) }
            if (showArt) Pic_(Pic.thumb(it, 120), Modifier.size(40.dp).savedEdge(it.id, 6.dp), 6.dp)
            Column(Modifier.weight(1f)) {
                Txt(n.t + if (n.live) " (Live)" else "", q(15, if (now) Pink else hex(0xD4D4D4)), lines = 1)
                Txt(it.artistLine + if (len.isEmpty()) "" else " • $len", q(12, DimText), lines = 1)
            }
            if (Favs.isFav(it)) Icon("heart", 16, Pink, Modifier.named("Favourite"))
        }
        MoreButton(it, 38.dp, hex(0xCFCFCF), menu, takeOff) { m -> menu = m }
    }
}

@Composable
private fun MoreButton(it: Item, size: Dp, color: Color, open: Boolean, takeOff: (() -> Unit)? = null, set: (Boolean) -> Unit) = Box {
    Box(Modifier.named("More for ${it.title}").tap { set(true) }.size(size), Alignment.Center) { Icon("moreV", 20, color) }
    SongMenu(it, open, { set(false) }, takeOff = takeOff)
}

/** What holding a playlist offers, wherever its tile is. Its songs are fetched when something is chosen, not when the menu opens. */
@Composable
internal fun PlaylistMenu(it: Item, open: Boolean, close: () -> Unit, /** what the page itself adds under it */ more: (@Composable () -> Unit)? = null) {
    var lists by remember { mutableStateOf(false) }
    LaunchedEffect(open) { if (open) { lists = false; PlaylistCache.load() } }
    fun with(use: (List<Item>) -> Unit) {
        close()
        App.main {
            val s = if (it.id == "favourites") Api.favouriteSongs() else if (it.id.startsWith("mix-")) Plugin.genreMix(it.title, 100) else if (Net.online) attempt { Api.playlistSongs(it.id) } else withContext(Dispatchers.IO) { KeptPlaylists.songs(it.id) }
            if (s == null) Toast.say("Couldn't load ${it.title}", Ic.warning, "Couldn’t load") else if (s.isEmpty()) Toast.say("No songs in ${it.title}", Ic.music, "No songs") else use(s)
        }
    }
    Menu(open, close) {
        if (lists) {
            MenuItem("Back", Ic.back) { lists = false }
            MenuItem("New playlist…", Ic.plus) { with { s -> PlaylistEditor.target = PlaylistTarget(songs = s) } }
            for (p in PlaylistCache.addable) if (p.id != it.id) MenuItem(p.title, Ic.playlist) { with { s -> Playlists.put(p, s.map { it.id }) } }
            return@Menu
        }
        MenuItem("Play", Ic.play) { with { s -> PlayerModel.play(s, 0) } }
        MenuItem("Shuffle", Ic.shuffle) { with { s -> PlayerModel.shuffle(s) } }
        MenuItem("Add to queue", Ic.queueAdd) { with { s -> PlayerModel.addToQueue(s); Toast.say("Added to queue", Ic.queueAdd) } }
        if (Net.online) {
            MenuItem("Add to playlist", Ic.playlist) { lists = true }
            if (PlaylistRights.can(it)) {
                MenuItem("Edit playlist", Ic.edit) { close(); PlaylistEditor.target = PlaylistTarget(it) }
                MenuItem("Delete playlist", Ic.trash, danger = true) { close(); Confirm.ask(Playlists.delete(it)) }
            }
        }
        more?.invoke()
    }
}

/** The last tile of the playlists: makes a new one. */
@Composable
private fun CreateTile(size: Dp = 150.dp) = Column(Modifier.named("Create playlist").tap { PlaylistEditor.target = PlaylistTarget() }.width(size)) {
    Box(Modifier.size(size).background(hex(0x18181B), RoundedCornerShape(12.dp)).border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(12.dp)), Alignment.Center) { Sym(Ic.plus, 45, Pink) }
    TileWords("Create playlist", "")
}

/** An album, playlist or artist tile: a square cover (round for an artist) with its name and line under it. */
@Composable
fun MusicTile(it: Item, size: Dp = 150.dp, modifier: Modifier = Modifier) {
    val sub = when (it.type) { "Audio" -> it.artistLine; "MusicAlbum" -> it.albumArtist ?: "Album"; "MusicArtist" -> "Artist"; else -> "" } // a playlist: its name is enough
    val artist = it.type == "MusicArtist"
    val fav = it.id == "favourites" || isFavouritesList(it)
    val img = if (fav) null else Pic.poster(it, 320)
    val box = remember(it.id) { ZoomBox(if (artist) size.value / 2 else 12f) }
    // with no connection a playlist opens when songs of it are on the phone (read off the main thread: it is in its saved copy)
    val kept = if (it.type != "Playlist") false else produceState(false, it.id, Net.online) { value = !Net.online && withContext(Dispatchers.IO) { Local.has(it.route) } }.value
    val list = it.type == "Playlist"
    var menu by remember { mutableStateOf(false) }
    if (list) LaunchedEffect(it.id, Net.online) { PlaylistRights.ask(it) }
    Column(modifier.offline { kept || !fav && Local.has(it) }.tap(long = if (list) ({ menu = true }) else null) { Nav.open(it.route, it.title, img, box) }.width(size), horizontalAlignment = if (artist) Alignment.CenterHorizontally else Alignment.Start) {
        Box(Modifier.size(size).zoomBox(box).clip(RoundedCornerShape(if (artist) size / 2 else 12.dp)).background(if (fav) hex(0x5C2231) else Surface), Alignment.Center) {
            if (fav) Icon("heart", size.value * 0.42f, hex(0xFF8597)) else if (img != null) Pic_(img, Modifier.fillMaxSize(), 0.dp) else Icon("music", size.value * 0.34f, hex(0x2C2C30))
        }
        if (list) PlaylistMenu(it, menu, { menu = false })
        TileWords(it.title, sub, artist)
    }
}
/** the name and line under a square tile */
@Composable
fun TileWords(title: String, sub: String, center: Boolean = false, before: (@Composable RowScope.() -> Unit)? = null) {
    val a = if (center) TextAlign.Center else TextAlign.Start
    Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 10.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) { before?.invoke(this); Txt(title, q(13, hex(0xE6E6E6), a), Modifier.weight(1f), 1) }
    if (sub.isNotEmpty()) Txt(sub, q(11, hex(0x9A9AA0), a), Modifier.fillMaxWidth().padding(horizontal = 2.dp).padding(top = 2.dp), 1)
}
/** the height of a square tile: the cover and the two lines under it */
fun musicTileHeight(size: Dp = 150.dp): Dp = size + 44.dp

/** A genre mix: a collage of the covers of its songs, tinted by a colour taken from its name. */
@Composable
fun MixTile(name: String, count: Int?, covers: List<String>, size: Dp = 150.dp) {
    // each picture once (songs of one album share a cover); laid out by how many there are
    val pics = remember(covers) { covers.distinct().take(4) }
    val cap = name.replaceFirstChar { it.uppercase() }
    val route = Route.Playlist("mix-" + slug(name))
    val box = remember(name) { ZoomBox(12f) }
    val half = size / 2
    var menu by remember { mutableStateOf(false) }
    Box(Modifier.offline { false }.tap(long = { menu = true }) { Nav.open(route, cap, pics.firstOrNull(), box) }.size(size).zoomBox(box).clip(RoundedCornerShape(12.dp)).background(Surface)) {
        PlaylistMenu(remember(name) { Item(id = "mix-" + slug(name), name = name, type = "Playlist") }, menu, { menu = false })
        @Composable fun p(i: Int, w: Dp, h: Dp) = Pic_(pics[i], Modifier.size(w, h), 0.dp)
        when (pics.size) {
            0 -> Icon("music", size.value * 0.4f, hex(0x2C2C30), Modifier.align(Alignment.Center))
            1 -> p(0, size, size)
            2 -> Row { p(0, half, size); p(1, half, size) }
            3 -> Row { p(0, half, size); Column { p(1, half, half); p(2, half, half) } }
            else -> Column { Row { p(0, half, half); p(1, half, half) }; Row { p(2, half, half); p(3, half, half) } }
        }
        // clear down to 30 %, then the genre's own colour at the bottom
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.3f to Color.Transparent, 1f to Color.hsl(genreHue(name), 0.55f, 0.22f, 0.92f))))
        Column(Modifier.align(Alignment.BottomStart).padding(start = 8.dp, end = 8.dp, bottom = 5.dp)) {
            Txt("$cap mix", q(13, hex(0xF2F2F2), shadow = WordShadow), lines = 1)
            Txt("${count ?: 0} songs", q(11, Color.White.copy(alpha = 0.7f), shadow = WordShadow), lines = 1)
        }
    }
}

/** One song of a Quick Play column: a cover, title over artist, and a menu button at its right. */
@Composable
private fun QuickRow(it: Item, width: Dp, line: String = it.artistLine, onPlay: () -> Unit) {
    var menu by remember(it.id) { mutableStateOf(false) }
    Row(Modifier.width(width), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).tap(long = { menu = true }, action = onPlay).padding(vertical = 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            val u = Pic.poster(it, 200)
            Box(Modifier.size(56.dp).savedEdge(it.id, 8.dp).clip(RoundedCornerShape(8.dp)).background(SurfaceHi), Alignment.Center) { if (u != null) Pic_(u, Modifier.fillMaxSize(), 0.dp) else Icon("music", 26, hex(0x2C2C30)) }
            Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) { Txt(remember(it.title) { songName(it.title).t }, q(16, hex(0xD4D4D4)), lines = 1); Txt(line, q(14, DimText), lines = 1) }
        }
        MoreButton(it, 40.dp, hex(0xBDBDC2), menu) { m -> menu = m }
    }
}

/** how tall a sideways row of song columns is, for its number of songs */
fun songColumnsHeight(songs: Int): Dp = minOf(songs, 5).let { 68.dp * it + 8.dp * (it - 1).coerceAtLeast(0) }

/** Songs in columns of five, side by side and paged by swiping. A refresh of the page brings the row back to its first column.
 *  `line`: what is under a song's title, when it isn't its artists. `loadMore` asks for the songs after these, when there are any:
 *  placeholders at the end call it as they come into view. */
@Composable
fun RowColumns(songs: List<Item>, line: (Item) -> String = { it.artistLine }, loadMore: (() -> Unit)? = null, onPlay: (Int) -> Unit) {
    val w = songColumn()
    val cols = remember(songs) { songs.withIndex().chunked(5) }
    HRow(songColumnsHeight(if (loadMore != null) 5 else songs.size), 12.dp, 28.dp, snap = true) {
        itemsIndexed(cols, { i, _ -> i }) { n, col -> Column(Modifier.width(w), Arrangement.spacedBy(8.dp)) {
            for ((i, s) in col) QuickRow(s, w, line(s)) { onPlay(i) }
            // the last column part-filled while more are coming: its empty places are placeholders too
            if (loadMore != null && n == cols.lastIndex && col.size < 5) { repeat(5 - col.size) { WaitingRow() }; LaunchedEffect(songs.size) { loadMore() } }
        } }
        if (loadMore != null) item("next") { Column(Modifier.width(w), Arrangement.spacedBy(8.dp)) { repeat(5) { WaitingRow() } }; LaunchedEffect(songs.size) { loadMore() } }
    }
}

/** A Quick Play column while it loads: five rows of a cover and two lines, as the rows it stands in for. */
@Composable
fun SongColumnSkeleton(modifier: Modifier = Modifier) = Column(modifier.padding(horizontal = 28.dp)) {
    for (i in 0..4) Row(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Skeleton(Modifier.size(56.dp), 8.dp)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Skeleton(Modifier.size(intArrayOf(170, 130, 190, 150, 120)[i].dp, 14.dp), 5.dp); Skeleton(Modifier.size(intArrayOf(110, 90, 120, 80, 100)[i].dp, 11.dp), 5.dp) }
    }
}
/** A row of square tiles while it loads. */
@Composable
fun TileRowSkeleton(modifier: Modifier = Modifier) = Box(modifier.height(musicTileHeight() + 6.dp)) { HRowSkeleton(150.dp, 150.dp, 28.dp) }

// MARK: - Music page

private class MusicModel {
    var ready by mutableStateOf(false)
    var playlists by mutableStateOf<List<Item>>(emptyList())
    var favCount by mutableStateOf<Int?>(null)
    var favAlbums by mutableStateOf<List<Item>>(emptyList())
    var recent by mutableStateOf<List<Item>>(emptyList())
    var mixes by mutableStateOf<Plugin.MixesData?>(null)
    var quick by mutableStateOf<List<Item>>(emptyList())
    var downloads by mutableStateOf<List<Item>>(emptyList())
    var enjoy by mutableStateOf<List<Item>>(emptyList())
    var loadedOnce by mutableStateOf(false)
    var topFailed by mutableStateOf(false)
    var resetRows by mutableIntStateOf(0)
    val said = Said(2500)
    private var at = 0L
    private var job: Job? = null

    /** asked again when the page is seen again after a while */
    fun refreshOld() {
        if (job?.isActive == true || loadedOnce && !topFailed && System.currentTimeMillis() - at < 60_000) return
        reload()
    }
    fun reload() { job?.cancel(); job = App.main { if (!ready) readSaved(); loadTop() } }

    private suspend fun readSaved() {
        withContext(Dispatchers.IO) {
            val p = Mem.stale<List<Item>>("m.pl"); val n = Mem.stale<Int>("m.favn"); val fa = Mem.stale<List<Item>>("m.fa"); val r = Mem.stale<List<Item>>("m.recent"); val m = Mem.stale<Plugin.MixesData>("m.mixes") ?: Plugin.savedMixes()
            withContext(Dispatchers.Main) { playlists = p ?: emptyList(); favCount = n; favAlbums = fa ?: emptyList(); recent = r ?: emptyList(); mixes = m }
        }
        ready = true
    }

    suspend fun loadTop(): Unit = coroutineScope {
        at = System.currentTimeMillis()
        // no connection: the rows come from the songs saved on the phone (the server ranks them when it can be reached)
        if (!Net.online) {
            val saved = SongCache.savedItems()
            quick = saved.shuffled().take(24); enjoy = Local.enjoyed(); downloads = saved.take(25)
            loadedOnce = true
            return@coroutineScope
        }
        val p = async { attempt { Api.items(mapOf("IncludeItemTypes" to "Playlist", "Recursive" to true, "SortBy" to "SortName", "Limit" to 30, "Fields" to "ChildCount")) } }
        val fa = async { attempt { Api.items(mapOf("IncludeItemTypes" to "MusicAlbum", "Recursive" to true, "Filters" to "IsFavorite", "SortBy" to "SortName", "Limit" to 60)) } }
        val r = async { Api.recentAlbums() }
        val m = async { Plugin.mixes() }
        val qk = async { randomList(24) }
        val en = async { enjoyedSongs() }
        val fc = async { attempt { Api.get<ItemsResult>("/Items", mapOf("userId" to Api.uid, "IncludeItemTypes" to "Audio", "Recursive" to true, "Filters" to "IsFavorite", "Limit" to 0)) }?.totalRecordCount }
        val dl = async { attempt { songList(mapOf("SortBy" to "DateCreated", "SortOrder" to "Descending", "Limit" to 25)) } }
        // a page that is just opening from a tile isn't changed under it
        val gotP = p.await(); Nav.settled()
        if (gotP != null) { playlists = gotP.distinctBy { it.id }; Mem.set("m.pl", gotP) }
        // the playlists request failing means no connection or a server error (the others hide their failures)
        topFailed = gotP == null
        fa.await()?.let { favAlbums = it.distinctBy { x -> x.id }; Mem.set("m.fa", it) }
        r.await().let { if (it.isNotEmpty() || !topFailed) { recent = it.distinctBy { x -> x.id }; Mem.set("m.recent", it) } }
        m.await()?.let { mixes = it; Mem.set("m.mixes", it) }
        quick = qk.await()
        dl.await()?.let { downloads = it }
        enjoy = en.await()
        fc.await()?.let { favCount = it; Mem.set("m.favn", it) }
        loadedOnce = true
    }

    fun change(f: (List<Item>) -> List<Item>) { quick = f(quick); downloads = f(downloads); enjoy = f(enjoy) }

    fun shuffleAll() { App.main {
        // five to start on, the rest behind them while the first plays
        val r = randomList(5)
        if (r.isEmpty()) said.say("No songs found") else PlayerModel.shuffleQuick(r, { randomList(300) }, QueueMore(QueueSource.Random))
    } }
    fun shuffleFavourites() { App.main {
        val r = attempt { songList(mapOf("Limit" to 5, "Filters" to "IsFavorite", "SortBy" to "Random")) }
        if (r.isNullOrEmpty()) said.say("No favourite songs yet") else PlayerModel.shuffleQuick(r, { attempt { songList(mapOf("Limit" to 3000, "Filters" to "IsFavorite")) } ?: emptyList() })
    } }
    fun shuffleDownloads() { App.main {
        val ids = attempt { parseJson(Api.request("/YtSearch/MyDownloads")) }["ids"].list.mapNotNull { it.str }.shuffled()
        if (ids.isEmpty()) return@main said.say("You have not downloaded any songs yet")
        suspend fun get(l: List<String>) = attempt { Api.items(mapOf("Ids" to l.joinToString(","), "Fields" to FIELDS)) } ?: emptyList()
        // five picked at random to start on; the others are fetched, 80 at a time, while they play
        val first = get(ids.take(5))
        if (first.isEmpty()) said.say("Your downloaded songs are no longer here") else PlayerModel.shuffleQuick(first, { ids.drop(5).chunked(80).flatMap { get(it) } })
    } }
}

/** a new queue: the tapped song first, then the rest of its row shuffled */
fun shuffledFrom(songs: List<Item>, i: Int): List<Item> = listOf(songs[i]) + songs.filterIndexed { k, _ -> k != i }.shuffled()

@Composable
fun MusicScreen() {
    val m = rememberPage("music") { MusicModel() }
    OnShown { m.refreshOld() }
    var online by remember { mutableStateOf(Net.online) }
    LaunchedEffect(Net.online) { if (Net.online != online) { online = Net.online; m.reload() } }
    OnPlaylists { m.loadTop() }
    OnDeleted { id -> m.change { l -> l.filter { it.id != id } }; m.reload() } // and the rows asked again (an album left empty goes from Recent Albums)
    OnItemEdited { e -> m.change { it.replacing(e) }; if (e.type == "MusicAlbum") m.reload() }
    val pls = remember(m.playlists, m.favCount) { listOf(Item(id = "favourites", name = "Favourites", type = "Playlist", childCount = m.favCount)) + m.playlists.filter { it.id != "favourites" } }
    // a mix names its covers by their songs' ids
    val mixes = remember(m.mixes) { val by = (m.mixes?.items ?: emptyList()).associateBy { Scores.norm(it.id) }; (m.mixes?.mixes ?: emptyList()).distinctBy { it.name }.map { x -> x to (x.covers ?: emptyList()).mapNotNull { c -> by[Scores.norm(c)]?.let { Pic.poster(it, 200) } } } }
    val top = if (LocalRootPage.current) 6.dp else 10.dp

    CompositionLocalProvider(LocalRowsReset provides m.resetRows) {
        Page(refresh = { m.resetRows++; m.loadTop() }) { // every row back to its first column
            item("chips") {
                // one dark red chip per thing to shuffle, in a row that scrolls sideways
                Row(Modifier.padding(top = top + 11.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 3.dp), Arrangement.spacedBy(6.dp)) {
                    ShuffleChip("Shuffle all", { Icon("shuffle", 18, it) }) { m.shuffleAll() }
                    ShuffleChip("Shuffle favourites", { Icon("heart", 18, it) }) { m.shuffleFavourites() }
                    ShuffleChip("Shuffle downloads", { Sym(Ic.arrowDown, 18, it) }) { m.shuffleDownloads() }
                }
            }
            if (m.said.text.isNotEmpty()) item("said") { Txt(m.said.text, q(13, DimText), Modifier.padding(horizontal = 28.dp).padding(top = 8.dp)) }
            if (!m.ready) return@Page

            fun tiles(key: String, title: String, top: Dp, l: List<Item>, last: (@Composable () -> Unit)? = null) {
                item("$key-head") { HomeHeader(title, top) }
                item(key) { Box(Modifier.padding(top = 19.dp)) { HRow(musicTileHeight(), pad = 28.dp) { items(l, { it.id }) { MusicTile(it, modifier = Modifier.animateItem()) }; if (last != null) item("last") { last() } } } }
            }
            // the same room under the title as the tiles, whose row has its own inner padding
            fun songs(key: String, title: String, l: List<Item>, play: (Int) -> Unit) {
                item("$key-head") { HomeHeader(title, 30.dp) }
                item(key) { Box(Modifier.padding(top = 14.dp)) { RowColumns(l) { i -> l.getOrNull(i)?.let { Scores.markDirect(it.id); play(i) } } } }
            }
            fun waiting(key: String, title: String, none: String, songs: Boolean, hide: Boolean = m.topFailed) {
                item("$key-head") { HomeHeader(title, 30.dp) }
                item(key) { if (m.loadedOnce && !hide) Note(none) else if (!hide) { if (songs) SongColumnSkeleton(Modifier.padding(top = 20.dp)) else TileRowSkeleton(Modifier.padding(top = 19.dp)) } }
            }

            if (m.playlists.isEmpty() && (!m.loadedOnce || m.topFailed) && Net.online) {
                item("pl-head") { HomeHeader("Playlists", 22.dp) }
                item("pl") { LoadGate(m.topFailed, { m.loadTop() }) { TileRowSkeleton(Modifier.padding(top = 19.dp)) } }
            } else tiles("pl", "Playlists", 22.dp, pls) { if (Net.online) CreateTile() }
            if (m.favAlbums.isNotEmpty()) tiles("fa", "Favourite Albums", 30.dp, m.favAlbums)
            if (m.quick.isEmpty()) waiting("quick", "Quick Play", "No songs yet.", true) else songs("quick", "Quick Play", m.quick) { PlayerModel.play(shuffledFrom(m.quick, it), 0, QueueMore.randomly(50)) }
            if (m.recent.isEmpty()) waiting("recent", "Recent Albums", "Nothing here yet.", false) else tiles("recent", "Recent Albums", 30.dp, m.recent)
            // the songs played most lately (the server's short-term score)
            if (m.enjoy.isNotEmpty()) songs("enjoy", "You’ll Enjoy", m.enjoy) { PlayerModel.play(shuffledFrom(m.enjoy, it), 0, QueueMore.enjoy(m.enjoy)) }
            if (mixes.isNotEmpty()) {
                item("mixes-head") { HomeHeader("Mixes", 30.dp) }
                item("mixes") { Box(Modifier.padding(top = 19.dp)) { HRow(150.dp, pad = 28.dp) { items(mixes, { it.first.name }) { (x, covers) -> MixTile(x.name, x.count, covers) } } } }
            }
            if (m.downloads.isEmpty()) waiting("dl", "Recently downloaded", "Nothing downloaded yet.", true, false) else songs("dl", "Recently downloaded", m.downloads) { PlayerModel.play(m.downloads, it, QueueMore.downloads(m.downloads.size)) }
        }
    }
}

@Composable
private fun ShuffleChip(title: String, icon: @Composable (Color) -> Unit, action: () -> Unit) {
    val red = hex(0xFF5C6A)
    Row(Modifier.tap(action = action).height(40.dp).background(hex(0x1F1113), RoundedCornerShape(7.dp)).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { icon(red); Txt(title, q(14, red), lines = 1) }
}

// MARK: - Album / playlist / artist

enum class ListKind { album, playlist, artist }

private class ListModel(val id: String, val kind: ListKind) {
    val mix = id.startsWith("mix-")
    // a mix or Favourites has its title at once; an album, artist or playlist shows what it showed last time while it asks again
    var head by mutableStateOf(if (id == "favourites") Item(id = id, name = "Favourites", type = "Playlist") else null)
    var songs by mutableStateOf<List<Item>>(emptyList())
    var albums by mutableStateOf<List<Item>>(emptyList())
    /** the saved copy has been looked for */
    var ready by mutableStateOf(false)
    var loading by mutableStateOf(true)
    /** looking past the library for an artist's or album's other songs, after the library's are shown */
    var lookingMore by mutableStateOf(false)
    var error by mutableStateOf(false)
    var fav by mutableStateOf<Boolean?>(null)
    /** an artist's most played songs; `songs` are then the library's, which stand in for them */
    val top = if (kind == ListKind.artist) TopSongs(id) else null
    /** the songs shown: an artist's are the top ones once they are known, and the library's while the server can't say */
    val shown: List<Item> get() = top?.songs?.takeIf { it.isNotEmpty() } ?: songs
    /** for adding all of them somewhere: the ones on the page, and the rest of the library's */
    val all: List<Item> get() { val l = shown; if (top == null) return l; val have = l.mapTo(HashSet()) { it.id }; return l + songs.filter { it.id !in have } }
    fun play(i: Int) = PlayerModel.play(shown, i, if (top == null || top.songs.isEmpty()) null else top.rest)
    /** the online songs found for this page: kept when the library's are asked again */
    private var extra: List<Item> = emptyList()

    private val albumQ = mapOf("AlbumIds" to id, "SortBy" to "ParentIndexNumber,IndexNumber,SortName")
    // `local`: the library's songs only (the plain request also looks online, which is slower); the rest are looked for once these are up
    private val artistSongsQ = mapOf("ArtistIds" to id, "SortBy" to "PlayCount,SortName", "SortOrder" to "Descending", "Limit" to 200)
    private val artistAlbumsQ = mapOf("userId" to Api.uid, "ArtistIds" to id, "IncludeItemTypes" to "MusicAlbum", "Recursive" to true, "SortBy" to "ProductionYear,SortName", "SortOrder" to "Descending")

    /** A mix's name, from the mixes list kept on the phone, else from its address. */
    private fun mixName(): String { val want = id.drop(4); return Plugin.savedMixes()?.mixes?.firstOrNull { slug(it.name) == want }?.name ?: want.replace("-", " ") }

    /** opened anew: a mix is dealt again, and a favourite is what the server says */
    fun renew() { fav = null; if (mix) songs = emptyList() }

    suspend fun open() {
        if (!ready) {
            withContext(Dispatchers.IO) {
                val h = head ?: if (mix) Item(id = id, name = mixName(), type = "Playlist") else Api.savedItem(id)
                val s = when (kind) { ListKind.album -> savedSongList(albumQ); ListKind.artist -> savedSongList(artistSongsQ + ("local" to 1)); ListKind.playlist -> if (mix || id == "favourites") null else Api.saved<ItemsResult>("/Playlists/$id/Items", Api.playlistQuery())?.items }
                val a = if (kind == ListKind.artist) Api.saved<ItemsResult>("/Items", artistAlbumsQ)?.items else null
                withContext(Dispatchers.Main) { head = h; songs = s ?: emptyList(); albums = (a ?: emptyList()).distinctBy { it.id } }
            }
            ready = true
        }
        coroutineScope {
            val ranked = async { top?.open() }
            load(); ranked.await()
        }
        // an artist's songs that are only online are among the top songs already
        if (top == null || top.failed) lookForMore()
    }

    suspend fun load() {
        loading = true; error = false
        try {
            // no connection: what was shown last time, cut to the songs on the phone (a kept playlist plays whole)
            if (!Net.online && (head != null || songs.isNotEmpty())) { songs = songs.filter { SongCache.isSaved(it.id) }; return }
            coroutineScope {
                when {
                    kind == ListKind.album -> { val h = async { Api.item(id) }; val s = async { songList(albumQ) }; head = h.await(); songs = withExtra(s.await()) }
                    kind == ListKind.artist -> {
                        // each part shows as soon as it arrives: the header and albums don't wait for the 200 songs
                        val h = async { Api.item(id) }; val a = async { attempt { Api.get<ItemsResult>("/Items", artistAlbumsQ).items } }; val s = async { songList(artistSongsQ + ("local" to 1)) }
                        head = h.await(); a.await()?.let { albums = it.distinctBy { x -> x.id } }; songs = withExtra(s.await())
                    }
                    id == "favourites" -> songs = Api.favouriteSongs()
                    mix -> {
                        // the title is already up; the name sent is the mixes list's, fetched if it wasn't kept
                        var name = head?.title ?: ""
                        if (withContext(Dispatchers.IO) { Plugin.savedMixes() } == null) Plugin.mixes()?.mixes?.firstOrNull { slug(it.name) == id.drop(4) }?.name?.let { name = it; head = Item(id = id, name = it, type = "Playlist") }
                        // a mix that is up stays as it is: coming back to the page doesn't deal it again
                        if (songs.isEmpty()) songs = Plugin.genreMix(name, 100)
                    }
                    else -> {
                        val h = async { Api.item(id) }; val s = async { Api.playlistSongs(id) }
                        head = h.await(); songs = s.await()
                        // a playlist that was opened is kept on the phone: its songs are saved for offline
                        KeptPlaylists.add(id); SongCache.keep(songs)
                    }
                }
            }
        } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; error = true } finally { loading = false }
    }

    private fun withExtra(l: List<Item>): List<Item> {
        val have = l.mapTo(HashSet()) { it.id }
        val all = l + extra.filter { it.id !in have }
        return if (kind == ListKind.album && all.size > l.size) all.sortedWith(compareBy({ it.parentIndexNumber ?: 1 }, { it.indexNumber ?: 999 })) else all
    }

    /** After the library's songs are up: the artist's or album's songs that are only online (the server adds them to the plain request),
     *  added at the end (an album's in track order). The library's songs never wait for this. */
    private suspend fun lookForMore() {
        if (kind == ListKind.playlist || error || lookingMore || !Net.online) return
        lookingMore = true
        try {
            // an album's own children, not searched recursively: the server fills the album's gaps here
            val got = attempt { if (kind == ListKind.album) Api.get<ItemsResult>("/Items", mapOf("userId" to Api.uid, "ParentId" to id, "IncludeItemTypes" to "Audio", "SortBy" to "ParentIndexNumber,IndexNumber,SortName", "Fields" to FIELDS)).items else songList(artistSongsQ) } ?: return
            val have = songs.mapTo(HashSet()) { it.id }
            val more = got.filter { it.id !in have }
            if (more.isNotEmpty()) { extra = extra + more; songs = withExtra(songs) }
        } finally { lookingMore = false }
    }

    fun toggleFav(h: Item, cur: Boolean) { fav = !cur; App.main { if (!Api.setFavourite(h.id, !cur) && fav == !cur) fav = cur } }
    fun drop(song: String) { extra = extra.filter { it.id != song }; songs = songs.filter { it.id != song }; top?.drop(song) }
    fun change(e: Item) { extra = extra.replacing(e); songs = songs.replacing(e); albums = albums.replacing(e); top?.change(e) }
}

@Composable
fun ListScreen(id: String, kind: ListKind) {
    val m = rememberPage("list-$kind-$id") { ListModel(id, kind) }
    val new = justOpened()
    LaunchedEffect(Unit) { PlaylistCache.load(); if (new) m.renew(); m.open() }
    var wasOff by remember { mutableStateOf(!Net.online) }
    LaunchedEffect(Net.online) { if (!Net.online) wasOff = true else if (wasOff) { wasOff = false; m.open() } }
    OnDeleted { m.drop(it) }
    OnItemEdited { e -> m.change(e); if (e.id == m.head?.id) m.load() }
    val head = m.head
    val width = if (LocalWide.current == Wide.expanded) split().first else pageWidth()
    val artW = if (kind == ListKind.artist) minOf(220.dp, width - 32.dp) else minOf(width * 0.7f, 340.dp)
    val art = RoundedCornerShape(if (kind == ListKind.artist) artW / 2 else 12.dp)
    val favPage = id == "favourites" || head != null && isFavouritesList(head)
    val songs = m.songs
    val shown = m.shown
    val keys = remember(songs) { rowKeys(songs) }
    // a playlist this account may change
    val real = kind == ListKind.playlist && !m.mix && !favPage && head != null
    var mine by remember { mutableStateOf(false) }
    LaunchedEffect(real, Net.online) { if (real) mine = Net.online && Playlists.canEdit(id) }
    val editable = if (real && mine) head else null
    OnPlaylists { c -> if (c.id == id) { if (c.gone) Nav.back() else m.load() } }

    // the cover, the name and the buttons: over the songs, or in a wide window beside them
    val two = LocalWide.current == Wide.expanded
    val top = @Composable { if (head != null) {
        Column(Modifier.limited(560.dp).padding(horizontal = 16.dp).padding(top = 60.dp)) {
            if (favPage) {} // the Favourites page has no picture: the title comes first
            else if (m.mix) MixStrip(songs) { PlayerModel.play(songs, it) }
            else {
                val big = Pic.poster(head, 700)
                // the tile's own copy of the cover stays up until the sharper one is in
                if (big != null) Pic_(big, Modifier.align(Alignment.CenterHorizontally).size(artW).clip(art), 0.dp, low = Pic.poster(head, 320))
                else Box(Modifier.align(Alignment.CenterHorizontally).size(artW).background(SurfaceHi, art), Alignment.Center) { Txt(head.title.take(1).uppercase(), q(artW.value * 0.3f, hex(0x5A5A62))) }
            }
            ListTitle(head.title)
            Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(10.dp)) {
                PlayWide(shown.isNotEmpty(), Modifier.weight(1f)) { m.play(0) }
                if (kind == ListKind.artist) {
                    RoundBtn("Add all to queue", shown.isNotEmpty(), { PlayerModel.addToQueue(m.all) }) { Icon("queueAdd", 20, Pink) }
                    AddToPlaylist(m.all)
                    RoundBtn("Start radio", true, { App.main { Plugin.startRadio(id) } }) { Sym(Ic.refresh, 22, Pink) }
                } else {
                    val fav = m.fav ?: head.isFavourite
                    if (kind == ListKind.playlist) RoundBtn("Shuffle", songs.isNotEmpty(), { PlayerModel.shuffle(songs) }) { Icon("shuffle", 20, Pink) }
                    if (editable != null) RoundBtn("Edit playlist", true, { PlaylistEditor.target = PlaylistTarget(editable) }) { Sym(Ic.edit, 19, Pink) }
                    ListMenu(songs, if (kind == ListKind.album) fav else null, if (kind == ListKind.album && head.type == "MusicAlbum") head.id else null, editable) { m.toggleFav(head, fav) }
                }
            }
        }
    } }
    // the same while nothing is in yet: the tile's own cover and name
    val coming = @Composable {
        val seed = remember { Nav.seeds[when (kind) { ListKind.album -> Route.Album(id); ListKind.playlist -> Route.Playlist(id); ListKind.artist -> Route.Artist(id) }] }
        Column(Modifier.limited(560.dp).padding(horizontal = 16.dp).padding(top = 60.dp)) {
            if (!m.mix) { if (seed?.img != null) Pic_(seed.img, Modifier.align(Alignment.CenterHorizontally).size(artW).clip(art), 0.dp) else if (m.ready) Skeleton(Modifier.align(Alignment.CenterHorizontally).size(artW), if (kind == ListKind.artist) artW / 2 else 12.dp) }
            if (seed != null) ListTitle(seed.title) else if (m.ready) Skeleton(Modifier.padding(top = 18.dp).size(200.dp, 26.dp), 8.dp)
            if (m.ready) Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(10.dp)) { Skeleton(Modifier.weight(1f).height(44.dp), 22.dp); Skeleton(Modifier.size(44.dp), 22.dp) }
        }
    }
    val paper = if (favPage) hex(0x170B0F) else Bg

    Panes(paper, { if (head != null) top() else if (m.loading) coming() }) { Page(bg = paper) {
        if (head == null) item("wait") {
            // nothing in yet: the tile's cover and name in their places when it was opened from one, grey blocks for the rest,
            // then the error box after 5 s or a failure
            if (m.loading || m.error) LoadGate(m.error, { m.load() }) {
                Column {
                    if (!two) coming()
                    if (m.ready) SongColumnSkeleton(Modifier.padding(top = 24.dp))
                }
            }
        } else item("head") { if (!two) top() }
        if (m.top != null && head != null) {
            val t = m.top; val waits = !t.known && !t.failed; val busy = m.loading || m.lookingMore
            if (waits || shown.isNotEmpty() || busy) {
                item("top-head") { Box {
                    HomeHeader("Top Songs", 30.dp)
                    if (t.songs.isNotEmpty()) Txt(t.count, q(14, DimText), Modifier.align(Alignment.BottomEnd).padding(end = 28.dp, bottom = 1.dp), 1)
                } }
                item("top") { Box(Modifier.padding(top = 14.dp)) {
                    if (shown.isEmpty()) SongColumnSkeleton(Modifier.padding(top = 6.dp))
                    else if (waits) SongColumnSkeleton(Modifier.padding(top = 6.dp))
                    else RowColumns(shown, { TopSongs.line(it, head) }, if (t.more) t::loadMore else null) { i -> shown.getOrNull(i)?.let { Scores.markDirect(it.id); m.play(i) } }
                } }
            } else if (m.albums.isEmpty()) item("none") { Note("Nothing here yet") }
            if (m.albums.isNotEmpty()) {
                item("albums-head") { HomeHeader("Albums", 30.dp) }
                item("albums") { Box(Modifier.padding(top = 19.dp)) { HRow(musicTileHeight(), pad = 28.dp) { items(m.albums, { it.id }) { MusicTile(it) } } } }
            }
        }
        item("gap") { Gap(16.dp) }
        if (kind == ListKind.artist) {} // its songs are the row above
        else if (songs.isEmpty()) { if (head != null) item("none") {
            if (m.loading || m.error) LoadGate(m.error, { m.load() }) { SongColumnSkeleton(Modifier.padding(top = 8.dp)) } else Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Note("Nothing here yet")
                if (editable != null) Row(Modifier.padding(top = 16.dp).named("Add songs").tap { PlaylistEditor.target = PlaylistTarget(editable, adding = true) }.height(40.dp).background(SurfaceHi, CircleShape).padding(horizontal = 18.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) { Sym(Ic.plus, 14, Pink); Txt("Add songs", q(15, Pink)) }
            }
        } } else itemsIndexed(songs, { i, _ -> keys[i] }, { _, _ -> "song" }) { i, s ->
            SongRow(s, i, Modifier.animateItem(), showIndex = false, rowBg = if (favPage) hex(0x2A1218) else null, takeOff = editable?.let { p -> { Playlists.drop(s, p) { m.songs = m.songs.filter { it !== s } } } }) { PlayerModel.play(songs, it) }
        }
        // two placeholder rows under the library's songs while the rest are looked for online
        if (m.lookingMore && songs.isNotEmpty() && kind != ListKind.artist) item("looking") {
            Column(Modifier.animateItem()) { for (i in 0..1) Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Skeleton(Modifier.size(48.dp), 6.dp)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Skeleton(Modifier.size(if (i == 0) 160.dp else 120.dp, 14.dp), 5.dp); Skeleton(Modifier.size(if (i == 0) 100.dp else 80.dp, 11.dp), 5.dp) }
            } }
        }
    } }
}

@Composable fun ArtistScreen(id: String) = ListScreen(id, ListKind.artist)

@Composable fun ColumnScope.ListTitle(t: String) = Txt(t, q(28, Pink, shadow = WordShadow), Modifier.fillMaxWidth().padding(top = 14.dp), 3)

/** the wide Play button of a list's page */
@Composable
fun PlayWide(enabled: Boolean, modifier: Modifier = Modifier, action: () -> Unit) =
    Row(modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.55f).tap(enabled, action = action).height(44.dp).background(Pink, CircleShape), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) { Icon("play", 20, Bg); Txt("Play", q(16, Bg)) }
