package app.monarth.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// Search › Discover › Music: music the server doesn't have yet, picked from what the person plays.
// The server chooses the rows: songs, artists to try and full albums, each row paged on its own. Kept apart from the library.

private typealias DSong = Plugin.Song

/** what a tile knew when it was tapped, so the page it opens has a title and picture at once */
object DiscoverCache {
    val artists = mutableMapOf<Int, Plugin.DiscoverArtist>()
    val albums = mutableMapOf<Int, Plugin.DiscoverAlbum>()
    /** how long to wait (ms) before asking again for songs still being looked up (the server says up to 60 s; a page asks sooner) */
    fun wait(r: Double?): Long = ((r ?: 7.0).coerceIn(3.0, 20.0) * 1000).toLong()

    /** Plays songs from a Discover list: the tapped one, then the rest of its row in order (the server pre-fetches the next 3 of the
     *  row). The note about the wait shows only when the song isn't ready on the server yet. */
    fun play(s: Plugin.Song, row: List<Plugin.Song>, say: (String) -> Unit) {
        val queue = row.mapNotNull { it.item }
        val at = queue.indexOfFirst { it.id == s.id }
        if (!s.playable || at < 0) return
        PlayerModel.markDiscover(row.filter { it.inLibrary != true }.mapNotNull { it.id })
        PlayerModel.play(queue, at)
        if (!s.instant) say("Finding it online: the first play can take up to a minute")
    }
}

/** Collects the songs that come into view and asks the server to download them first: one call every 4 s at most, up to 60 songs. Songs
 *  already ready are left out. */
object DiscoverWarm {
    private val keys = LinkedHashSet<String>()
    private val sent = HashSet<String>()
    private var scheduled = false
    fun saw(s: Plugin.Song) {
        if (s.instant || s.status == "notfound" || s.key in sent || !keys.add(s.key)) return
        schedule()
    }
    private fun schedule() {
        if (scheduled || keys.isEmpty()) return
        scheduled = true
        App.main {
            delay(4000)
            val batch = keys.take(60)
            keys -= batch.toSet(); sent += batch
            scheduled = false
            schedule() // anything past the first 60 goes in the next round
            Plugin.warmDiscover(batch)
        }
    }
}

/** Plays a suggestion's 30 s clip straight from its address (nothing is saved on the server). The song playing is paused while the clip
 *  plays. */
class DiscoverPreview {
    var key by mutableStateOf<String?>(null)
        private set
    private var player: ExoPlayer? = null

    fun toggle(s: Plugin.Song) {
        if (key == s.key) return stop()
        val u = s.preview ?: return
        stop()
        PlayerModel.pause()
        val p = ExoPlayer.Builder(App.ctx).setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true).setHandleAudioBecomingNoisy(true).build()
        player = p; key = s.key
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED && player === p) stop() }
            override fun onPlayerError(e: PlaybackException) { DebugLog.log("preview", e.errorCodeName); if (player === p) stop() }
            // the music (or another app) took the sound back: the clip is over
            override fun onPlayWhenReadyChanged(on: Boolean, reason: Int) { if (!on && player === p) stop() }
        })
        p.setMediaItem(MediaItem.fromUri(u)); p.prepare(); p.play()
    }
    fun stop() { val p = player; player = null; key = null; p?.release() }
}
/** a page's clip player: silent once the page can't be seen */
@Composable
private fun rememberPreview(): DiscoverPreview {
    val p = remember { DiscoverPreview() }
    val still = LocalStill.current
    LaunchedEffect(still) { if (still) p.stop() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { p.stop() }
    DisposableEffect(Unit) { onDispose { p.stop() } }
    return p
}

// MARK: - The page

private class DiscoverModel {
    var ready by mutableStateOf(false)
    var sections by mutableStateOf<List<Plugin.DiscoverSection>>(emptyList())
    var building by mutableStateOf(false)
    var failed by mutableStateOf(false)
    var asked by mutableStateOf(false)
    val said = Said()
    private val paging = HashSet<String>()

    suspend fun readSaved() { if (!ready) { if (sections.isEmpty()) sections = withContext(Dispatchers.IO) { Plugin.savedSections() }?.sections?.distinctBy { it.id } ?: emptyList(); ready = true } }

    /** Asks for the rows once; gives the wait before they should be asked for again (null: they are complete). */
    suspend fun ask(refresh: Boolean = false): Long? {
        failed = false
        val r = Plugin.discoverSections(refresh)
        if (r == null) { failed = sections.isEmpty(); return null }
        asked = true
        building = r.building == true
        // a list being rebuilt has no rows yet: the old ones stay up until the new ones come
        if (r.sections.isNotEmpty()) { val old = sections.associateBy { it.id }; sections = r.sections.distinctBy { it.id }.map { s -> s.copy(songs = s.songs.distinctBy { it.key }, artists = s.artists.distinctBy { it.key }, albums = s.albums.distinctBy { it.key }) }.map { old[it.id]?.refreshed(it) ?: it } }
        // the server sends retryAfter while it is building, looking songs up, or downloading ahead
        return if (building || (r.pending ?: 0) > 0 || r.retryAfter != null) DiscoverCache.wait(r.retryAfter) else null
    }
    /** asked again while the server says to; the songs' state is updated in place */
    suspend fun follow(first: Long?) { var w = first; var n = 0; while (w != null && n++ < 40) { delay(w); w = ask() } }

    /** a row's next page; goes on when the placeholder that asked is swiped away again */
    fun more(id: String) {
        val sec = sections.firstOrNull { it.id == id } ?: return
        if (paging.add(id)) App.main { try {
            val got = Plugin.discoverSection(id, sec.count)
            // nothing more came: stop asking
            sections = sections.map { if (it.id != id) it else { val n = if (got != null) it.adding(got) else it; if (n.count == it.count) it.copy(total = it.count) else n } }
        } finally { paging -= id } }
    }
    fun dismiss(key: String) {
        sections = sections.map { it.removing(key) }
        App.main { Plugin.dismissDiscover(key) }
        said.say("You won’t see that ${if (key.startsWith("artist:")) "artist" else if (key.startsWith("album:")) "album" else "song"} again")
    }
}

/** rows shown as a list of songs in pages (like You'll Enjoy); the rest as big tiles (like Recent Albums) */
private fun listed(id: String) = id == "sounds-like" || id == "more-from" || id == "popular-now" || id.startsWith("genre-") || id.startsWith("top-")

@Composable
fun MusicDiscoverScreen() {
    val m = rememberPage("discover-music") { DiscoverModel() }
    val preview = rememberPreview()
    var again by remember { mutableStateOf<Pair<Long?, Int>?>(null) } // a pull starts the following anew
    LaunchedEffect(Unit) { m.readSaved(); again = m.ask() to 0 }
    LaunchedEffect(again) { again?.let { m.follow(it.first) } }
    fun play(s: DSong, row: List<DSong>) { preview.stop(); DiscoverCache.play(s, row, m.said::say) }
    fun dismiss(key: String) { if (preview.key == key) preview.stop(); m.dismiss(key) }

    // a pull rebuilds the list (the server keeps it 6 hours otherwise)
    Page(refresh = { val w = m.ask(refresh = true); again = w to (again?.second ?: 0) + 1 }) {
        item("title") { BigTitle("Music Discovery") }
        if (m.said.text.isNotEmpty()) item("said") { Txt(m.said.text, q(13, DimText), Modifier.padding(horizontal = 28.dp).padding(top = 8.dp)) }
        if (!m.ready) return@Page
        if (m.sections.isEmpty()) item("wait") {
            if (m.failed) LoadGate(true, { again = m.ask() to (again?.second ?: 0) + 1 }) {}
            else if (m.asked && !m.building) Box(Modifier.padding(horizontal = 12.dp).padding(top = 20.dp)) { Note("Nothing to suggest yet.") }
            else Column {
                // the first build for a person takes a couple of minutes (the server reads every artist's releases)
                if (m.building) Box(Modifier.padding(horizontal = 12.dp).padding(top = 14.dp)) { Note("Finding music for you. The first time takes a couple of minutes.") }
                repeat(3) { Skeleton(Modifier.padding(start = 28.dp, top = 34.dp).size(170.dp, 24.dp), 8.dp); TileRowSkeleton(Modifier.padding(top = 14.dp)) }
            }
        }
        m.sections.forEachIndexed { i, sec ->
            item("${sec.id}-head", "head") { HomeHeader(sec.title, if (i == 0) 36.dp else 30.dp) }
            if (listed(sec.id) && sec.kind != "artists" && sec.kind != "albums") item(sec.id, "columns") {
                Box(Modifier.padding(top = 14.dp)) { DiscoverColumns(sec.songs, sec.count < sec.total, preview, { play(it, sec.songs) }, { dismiss(it.key) }) { m.more(sec.id) } }
            } else item(sec.id, "tiles") {
                Box(Modifier.padding(top = 19.dp)) { HRow(musicTileHeight(), pad = 28.dp) {
                    items(sec.songs, { it.key }) { s -> DiscoverTile(s, preview, Modifier.animateItem(), { play(s, sec.songs) }) { dismiss(s.key) } }
                    items(sec.artists, { it.key }) { a -> DiscoverArtistTile(a, Modifier.animateItem()) { dismiss(a.key) } }
                    items(sec.albums, { it.key }) { a -> DiscoverAlbumTile(a, Modifier.animateItem()) { dismiss(a.key) } }
                    // the row's next page loads as it comes into view
                    if (sec.count < sec.total) item("next") { Skeleton(Modifier.size(150.dp), if (sec.kind == "artists") 75.dp else 12.dp); LaunchedEffect(sec.count) { m.more(sec.id) } }
                } }
            }
        }
        item("end") { Gap(40.dp) }
    }
}

// MARK: - Tiles

/** the songs' menu: why it is suggested, Preview, Play, Not interested */
@Composable
private fun DiscoverMenu(open: Boolean, close: () -> Unit, reason: String?, song: DSong? = null, preview: DiscoverPreview? = null, play: (() -> Unit)? = null, dismiss: (() -> Unit)? = null) = Menu(open, close) {
    if (reason != null) Txt(reason, q(13, DimText), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    if (song?.preview != null && preview != null) { val on = preview.key == song.key; MenuItem(if (on) "Stop preview" else "Preview", if (on) Ic.stop else Ic.playCircle) { close(); preview.toggle(song) } }
    if (song?.playable == true && play != null) MenuItem("Play", Ic.play) { close(); play() }
    if (dismiss != null) MenuItem("Not interested", Ic.thumbDown, danger = true) { close(); dismiss() }
}

/** the E of a song with explicit words */
@Composable
private fun Explicit() = Box(Modifier.named("Explicit").size(13.dp).background(hex(0x9A9AA0), RoundedCornerShape(3.dp)), Alignment.Center) { Txt("E", TextStyle(hex(0x0E0E0E), 9.sp, FontWeight.Bold, lineHeight = 10.sp)) }

/** A cover, with a speaker over it while its clip plays. */
@Composable
private fun DiscoverArt(url: String?, size: Dp, radius: Dp, previewing: Boolean = false, note: Float = size.value * 0.34f, modifier: Modifier = Modifier) = Box(modifier.size(size).clip(RoundedCornerShape(radius)).background(Surface), Alignment.Center) {
    if (url != null) Pic_(url, Modifier.fillMaxSize(), 0.dp) else Icon("music", note, hex(0x2C2C30))
    if (previewing) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)), Alignment.Center) { Sym(Ic.volume, size.value * if (size > 100.dp) 0.24f else 0.36f) }
}

/** A song the server doesn't have yet. A tap plays it (the server fetches it the first time); hold for a 30 s preview, the reason, or
 *  Not interested. While the server is still looking it up it is dimmed and can't be played. */
@Composable
private fun DiscoverTile(song: DSong, preview: DiscoverPreview, modifier: Modifier, play: () -> Unit, dismiss: () -> Unit) {
    val ready = song.playable
    var menu by remember { mutableStateOf(false) }
    LaunchedEffect(song.key, song.ready) { DiscoverWarm.saw(song) }
    Column(modifier.alpha(if (ready) 1f else 0.5f).tap(long = { menu = true }) { if (ready) play() }.width(150.dp)) {
        Box {
            DiscoverArt(song.art, 150.dp, 12.dp, preview.key == song.key)
            if (!ready) Box(Modifier.align(Alignment.TopEnd).padding(8.dp)) { Spinner(Color.White, 16.dp) } else if (song.fetching) FetchMark(Modifier.align(Alignment.TopEnd))
            DiscoverMenu(menu, { menu = false }, song.reason, song, preview, play, dismiss)
        }
        TileWords(song.title ?: "", "", before = if (song.explicit == true) ({ Explicit() }) else null)
        DiscoverLine(song, 11, hex(0x9A9AA0), Modifier.padding(horizontal = 2.dp).padding(top = 2.dp))
    }
}

/** On a Discover song's cover while the server downloads it. */
@Composable
private fun FetchMark(modifier: Modifier) = Box(modifier.named("Downloading").padding(5.dp).size(22.dp).background(Color.Black.copy(alpha = 0.6f), CircleShape), Alignment.Center) { Sym(Ic.download, 14, Color.White) }

/** Under a Discover song's title: its artist, and how often it is played. A long artist is cut, never the count. */
@Composable
private fun DiscoverLine(song: DSong, size: Int, color: Color, modifier: Modifier = Modifier) = Row(modifier) {
    val plays = song.playsText.orEmpty()
    Txt(song.artist ?: "", q(size, color), Modifier.weight(1f, fill = false), 1)
    if (plays.isNotEmpty()) Txt(if (song.artist.isNullOrEmpty()) plays else " • $plays", q(size, color), lines = 1)
}

/** Songs in columns of five, paged by swiping (the look of You'll Enjoy and Quick Play on Music). A column of placeholders at the end
 *  loads the row's next page as it comes into view. */
@Composable
private fun DiscoverColumns(songs: List<DSong>, more: Boolean, preview: DiscoverPreview, play: (DSong) -> Unit, dismiss: (DSong) -> Unit, loadMore: () -> Unit) {
    val w = songColumn()
    val cols = remember(songs) { songs.chunked(5) }
    HRow(songColumnsHeight(if (more) 5 else songs.size), 12.dp, 28.dp, snap = true) {
        itemsIndexed(cols, { i, _ -> i }, { _, _ -> "column" }) { i, col ->
            Column(Modifier.width(w), Arrangement.spacedBy(8.dp)) {
                for (s in col) androidx.compose.runtime.key(s.key) { DiscoverListRow(s, preview, { play(s) }, { dismiss(s) }) }
                // the last column part-filled while more are coming: its empty places are placeholders too
                if (more && i == cols.lastIndex && col.size < 5) { repeat(5 - col.size) { WaitingRow() }; LaunchedEffect(songs.size) { loadMore() } }
            }
        }
        if (more) item("next") { Column(Modifier.width(w), Arrangement.spacedBy(8.dp)) { repeat(5) { WaitingRow() } }; LaunchedEffect(songs.size) { loadMore() } }
    }
}

@Composable
fun WaitingRow() = Row(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    Skeleton(Modifier.size(56.dp), 8.dp)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Skeleton(Modifier.size(150.dp, 13.dp), 4.dp); Skeleton(Modifier.size(100.dp, 11.dp), 4.dp) }
}

/** One song in a Discover list: its cover, name and artist, and a menu (Preview, Play, Not interested). */
@Composable
private fun DiscoverListRow(song: DSong, preview: DiscoverPreview, play: () -> Unit, dismiss: () -> Unit) {
    val ready = song.playable
    var menu by remember { mutableStateOf(false) }
    LaunchedEffect(song.key, song.ready) { DiscoverWarm.saw(song) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).alpha(if (ready) 1f else 0.5f).tap(long = { menu = true }) { if (ready) play() }.padding(vertical = 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Box { DiscoverArt(song.art, 56.dp, 8.dp, preview.key == song.key, 26f); if (song.fetching) FetchMark(Modifier.align(Alignment.BottomEnd)) }
            Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) { if (song.explicit == true) Explicit(); Txt(song.title ?: "", q(16, hex(0xD4D4D4)), lines = 1) }
                DiscoverLine(song, 14, DimText)
            }
        }
        Box(Modifier.size(40.dp), Alignment.Center) {
            if (ready) Box(Modifier.named("More for ${song.title}").tap { menu = true }.size(40.dp), Alignment.Center) { Icon("moreV", 22, hex(0xBDBDC2)) } else Spinner(DimText, 16.dp)
            DiscoverMenu(menu, { menu = false }, song.reason, song, preview, play, dismiss)
        }
    }
}

/** An artist to try: a round picture, their name and why. */
@Composable
private fun DiscoverArtistTile(a: Plugin.DiscoverArtist, modifier: Modifier, dismiss: () -> Unit) {
    val box = remember(a.key) { ZoomBox(75f) }
    var menu by remember { mutableStateOf(false) }
    Column(modifier.tap(long = { menu = true }) { DiscoverCache.artists[a.deezerId] = a; Nav.open(Route.DiscoverArtist(a.deezerId), a.artist, a.picture, box) }.width(150.dp)) {
        Box { DiscoverArt(a.picture, 150.dp, 75.dp, modifier = Modifier.zoomBox(box)); DiscoverMenu(menu, { menu = false }, null, dismiss = dismiss) }
        TileWords(a.artist ?: "", a.reason ?: "", center = true)
    }
}

/** An album or EP the server lacks: its cover, title, and artist with the year and kind. */
@Composable
private fun DiscoverAlbumTile(a: Plugin.DiscoverAlbum, modifier: Modifier, dismiss: () -> Unit) {
    val box = remember(a.key) { ZoomBox(12f) }
    var menu by remember { mutableStateOf(false) }
    // grows out of its cover, like a library album
    Column(modifier.tap(long = { menu = true }) { DiscoverCache.albums[a.deezerId] = a; Nav.open(Route.DiscoverAlbum(a.deezerId), a.title, a.artwork, box) }.width(150.dp)) {
        Box { DiscoverArt(a.artwork, 150.dp, 12.dp, modifier = Modifier.zoomBox(box)); DiscoverMenu(menu, { menu = false }, a.reason, dismiss = dismiss) }
        TileWords(a.title ?: "", albumLine(a))
    }
}

/** "fakemink · 2023 · EP" */
private fun albumLine(a: Plugin.DiscoverAlbum): String = listOfNotNull(a.artist?.ifEmpty { null }, a.year?.toString(), when (a.recordType) { "ep" -> "EP"; "single" -> "Single"; else -> null }).joinToString(" · ")

/** One song in an artist's or album's list: art (or the track number), name, and a spinner while it is looked up. */
@Composable
private fun DiscoverSongRow(song: DSong, number: Int?, preview: DiscoverPreview, modifier: Modifier, play: () -> Unit) {
    val ready = song.playable; val previewing = preview.key == song.key
    var menu by remember { mutableStateOf(false) }
    LaunchedEffect(song.key, song.ready) { DiscoverWarm.saw(song) }
    val sub = listOfNotNull(if (number == null && !song.album.isNullOrEmpty()) song.album else song.artist, song.playsText?.takeIf { it.isNotEmpty() }, song.seconds?.takeIf { it > 0 }?.let { clock(it.toDouble()) }).joinToString(" · ")
    Box(modifier) {
        Row(Modifier.fillMaxWidth().tap(long = { if (ready || song.preview != null) menu = true }) { if (ready) play() }.height(62.dp).padding(horizontal = 28.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            if (number != null) Txt("$number", q(14, DimText, TextAlign.Center), Modifier.width(26.dp), 1) else DiscoverArt(song.art, 48.dp, 6.dp, previewing)
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) { if (song.explicit == true) Explicit(); Txt(song.title ?: "", q(15, hex(0xE6E6E6)), lines = 1) }
                Txt(sub, q(12, DimText), lines = 1)
            }
            // still being found: a spinner on the row (it is not dimmed)
            if (song.inLibrary == true) Txt("In library", q(11, DimText)) else if (!ready) Spinner(Pink, 16.dp) else if (song.fetching) Sym(Ic.download, 17, DimText) else if (previewing && number != null) Sym(Ic.volume, 17, Pink)
        }
        Box(Modifier.align(Alignment.BottomEnd).padding(end = 28.dp)) { DiscoverMenu(menu, { menu = false }, null, song, preview, play) }
    }
}

// MARK: - Artist and album pages

/** What both pages share: a picture, a title, a line under it, Play, and the songs. The same page as a library artist or album. */
@Composable
private fun DiscoverListPage(picture: String?, round: Boolean, title: String, line: String, songs: List<DSong>, numbered: Boolean, loading: Boolean, failed: Boolean, retry: suspend () -> Unit) {
    val preview = rememberPreview()
    val said = remember { Said() }
    val two = LocalWide.current == Wide.expanded
    val width = if (two) split().first else pageWidth()
    val artW = if (round) minOf(220.dp, width - 32.dp) else minOf(width * 0.7f, 340.dp)
    val rows = remember(songs) { songs.distinctBy { it.key } }
    fun play(s: DSong) { preview.stop(); DiscoverCache.play(s, rows, said::say) }
    val top = @Composable {
        Column(Modifier.limited(560.dp).padding(horizontal = 16.dp).padding(top = 60.dp)) {
            Pic_(picture, Modifier.align(Alignment.CenterHorizontally).size(artW).clip(if (round) CircleShape else RoundedCornerShape(12.dp)), 0.dp)
            ListTitle(title)
            if (line.isNotEmpty()) Txt(line, q(13, DimText), Modifier.padding(top = 4.dp))
            PlayWide(rows.any { it.playable }, Modifier.padding(top = 12.dp)) { rows.firstOrNull { it.playable }?.let(::play) }
            if (said.text.isNotEmpty()) Txt(said.text, q(12, DimText), Modifier.padding(top = 10.dp))
        }
    }
    Panes(side = { top() }) { Page(refresh = retry) {
        item("head") { if (!two) top() }
        item("gap") { Gap(30.dp) }
        if (rows.isEmpty()) item("wait") {
            if (failed) LoadGate(true, retry) {} else if (loading) SongColumnSkeleton() else Box(Modifier.padding(horizontal = 12.dp)) { Note("No songs found.") }
        } else itemsIndexed(rows, { _, s -> s.key }, { _, _ -> "song" }) { i, s -> DiscoverSongRow(s, if (numbered) i + 1 else null, preview, Modifier.animateItem()) { play(s) } }
        item("end") { Gap(40.dp) }
    } }
}

/** an artist's or album's page: asked again while songs are still being looked up */
private abstract class DiscoverPageModel {
    var loading by mutableStateOf(true)
    var failed by mutableStateOf(false)
    /** one question to the server: the wait before the next one, or null when complete; throws nothing, false in `failed` when it didn't answer */
    protected abstract suspend fun ask(): Long?
    /** each load starts the asking again anew */
    var round by mutableStateOf(0)
        private set
    private var wait: Long? = null
    suspend fun load() { failed = false; wait = ask(); round++ }
    /** asked again while songs are still being found (apart from `load`, so a pull's circle doesn't turn for minutes) */
    suspend fun follow() { var n = 0; while (n++ < 24) { delay(wait ?: return); wait = ask() } }
    protected fun next(pending: Int?, retry: Double?): Long? { loading = false; return if ((pending ?: 0) > 0 || retry != null) DiscoverCache.wait(retry) else null }
}
private fun List<DSong>?.found(): List<DSong> = (this ?: emptyList()).filter { it.status != "notfound" }

private class DiscoverArtistModel(val id: Int) : DiscoverPageModel() {
    private val seed = DiscoverCache.artists[id]
    val picture = seed?.picture; val reason = seed?.reason ?: ""
    var name by mutableStateOf(seed?.artist ?: "")
    var songs by mutableStateOf(seed?.topSongs.found())
    override suspend fun ask(): Long? {
        val r = Plugin.discoverArtist(id) ?: run { failed = songs.isEmpty(); loading = false; return null }
        r.artist?.takeIf { it.isNotEmpty() }?.let { name = it }
        songs = r.items.found()
        return next(r.pending, r.retryAfter)
    }
}
private class DiscoverAlbumModel(val id: Int) : DiscoverPageModel() {
    var album by mutableStateOf(DiscoverCache.albums[id])
    override suspend fun ask(): Long? {
        val r = Plugin.discoverAlbum(id) ?: run { failed = album?.tracks.found().isEmpty(); loading = false; return null }
        album = r
        return next(r.pending, r.retryAfter)
    }
}

/** An artist not in the library: their songs, each playable once found. */
@Composable
fun DiscoverArtistScreen(id: Int) {
    val m = rememberPage("discover-artist-$id") { DiscoverArtistModel(id) }
    LaunchedEffect(Unit) { m.load() }
    LaunchedEffect(m.round) { m.follow() }
    DiscoverListPage(m.picture, true, m.name, m.reason, m.songs, false, m.loading, m.failed) { m.load() }
}

/** An album or EP not in the library: its whole track list. */
@Composable
fun DiscoverAlbumScreen(id: Int) {
    val m = rememberPage("discover-album-$id") { DiscoverAlbumModel(id) }
    LaunchedEffect(Unit) { m.load() }
    LaunchedEffect(m.round) { m.follow() }
    val a = m.album
    val tracks = remember(a) { a?.tracks.found() }
    val line = listOfNotNull(a?.let { albumLine(it).ifEmpty { null } }, a?.trackCount?.takeIf { it > 0 }?.let { "$it song${if (it == 1) "" else "s"}" }).joinToString(" · ")
    DiscoverListPage(a?.artwork, false, a?.title ?: "", line, tracks, true, m.loading, m.failed) { m.load() }
}
