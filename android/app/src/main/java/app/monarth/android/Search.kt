package app.monarth.android

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.text.Normalizer

// MARK: - Search

/** what the box asks, and the library types each line needs */
private val HINTS = listOf("What do you want to watch?" to emptyList(), "What do you want to listen to?" to listOf("music"), "What do you want to read?" to listOf("books"),
    "What do you want to stream?" to listOf("livetv"), "What do you want to reminisce on?" to listOf("homevideos", "photos"))
private val EASE = CubicBezierEasing(0.22f, 0.61f, 0.36f, 1f)
private const val CLOUD_D = "M7 18.5h10.5a4 4 0 0 0 .6-7.95A5.5 5.5 0 0 0 7.4 9.1 4.75 4.75 0 0 0 7 18.5z"
private const val PLUS_D = "M12 10.4v4.4M9.8 12.6h4.4"

private data class Results(val movies: List<Item> = emptyList(), val shows: List<Item> = emptyList(), val artists: List<Item> = emptyList(), val albums: List<Item> = emptyList(), val songs: List<Item> = emptyList(), val playlists: List<Item> = emptyList(), val books: List<Item> = emptyList()) {
    val total: Int get() = movies.size + shows.size + artists.size + albums.size + songs.size + playlists.size + books.size
}

/** these, in their places, with the others behind them */
private fun Results.joined(o: Results): Results {
    fun both(a: List<Item>, b: List<Item>) = (a + b).distinctBy { it.id }
    return Results(both(movies, o.movies), both(shows, o.shows), both(artists, o.artists), both(albums, o.albums), both(songs, o.songs), both(playlists, o.playlists), both(books, o.books))
}
/** every row in the web's order for `term`: the closest names first, songs this person listens to above ones they don't */
private fun Results.ranked(term: String, slips: Map<String, Double> = emptyMap()): Results {
    fun r(l: List<Item>) = Scores.ranked(l, term, slips)
    return Results(r(movies), r(shows), r(artists), r(albums), r(songs), r(playlists), books)
}
/** the kinds that found something, the one with the closest name first (the web's order of its groups) */
private fun Results.best(term: String, slips: Map<String, Double> = emptyMap()): List<String> {
    val rows = mapOf("movies" to movies, "shows" to shows, "books" to books, "music" to songs, "artists" to artists, "albums" to albums, "playlists" to playlists)
    return kinds.sortedByDescending { k -> rows[k]?.maxOfOrNull { Scores.points(it, term, slips) } ?: 0.0 }
}
/** the ones that have every word of `term` too */
private fun Results.fitting(term: String): Results {
    fun f(l: List<Item>): List<Item> = if (l.isEmpty()) l else nearest(l, term).first
    return Results(f(movies), f(shows), f(artists), f(albums), f(songs), f(playlists), f(books))
}
private val Results.kinds: List<String> get() = listOf("movies" to movies, "shows" to shows, "books" to books, "music" to songs, "artists" to artists, "albums" to albums, "playlists" to playlists).filter { it.second.isNotEmpty() }.map { it.first }

/** what a cloud tile found past the library for `term`: `pool` was fetched, `shown` of it is in the row */
private data class Disc<T>(val term: String = "", val pool: List<T> = emptyList(), val shown: Int = 0, val page: Int = 0, val busy: Boolean = false, val done: Boolean = false) {
    val visible: List<T> get() = pool.take(shown)
}

@Serializable private data class HintsAnswer(val searchHints: List<Item>? = null)
@Serializable private data class ShowsAnswer(val items: List<SeerrTile>? = null, val more: Boolean? = null)
/** `fz`: how many typing mistakes away a find is, by id */
@Serializable private data class FindAnswer(val items: List<Item> = emptyList(), val fz: Map<String, Double>? = null)
@Serializable private data class SuggestAnswer(val suggestion: String? = null)

/** lower case, without apostrophes or accents, every other mark a space: for comparing what was typed with names */
fun looseText(t: String): String {
    val out = StringBuilder()
    for (ch in Normalizer.normalize(t.lowercase(), Normalizer.Form.NFD)) {
        if (ch in "'\u2019\u2018`" || Character.getType(ch) == Character.NON_SPACING_MARK.toInt()) continue
        out.append(if (ch.isLetterOrDigit()) ch else ' ')
    }
    return out.split(' ').filter { it.isNotEmpty() }.joinToString(" ")
}

/** best match first: the exact name, then names starting with it, then names containing it */
fun rankCards(cards: List<Card>, t: String): List<Card> {
    val low = t.lowercase()
    return cards.sortedByDescending { c -> val n = c.title.lowercase(); if (n == low) 3 else if (n.startsWith(low)) 2 else if (low in n) 1 else 0 }
}

/** The search tab's state: it stays as it was while other tabs and pages are open. */
object SearchStore {
    /** what was opened from a search, newest first */
    var recent by mutableStateOf(Prefs.string("recentSearchItems")?.let { runCatching { json.decodeFromString<List<Item>>(it) }.getOrNull() } ?: emptyList()); private set
    /** songs deleted from the server: they leave the results and the recent rows at once */
    var gone by mutableStateOf<Set<String>>(emptySet()); private set

    private fun save(l: List<Item>) { recent = l; Prefs.set("recentSearchItems", json.encodeToString(l)) }
    fun opened(it: Item) = save((listOf(it) + recent.filter { r -> r.id != it.id }).take(20))
    fun forget(it: Item) = save(recent.filter { r -> r.id != it.id })
    fun replace(it: Item) { if (recent.any { r -> r.id == it.id }) save(recent.map { r -> if (r.id == it.id) it else r }) }
    /** to be called when a song is deleted from the server */
    fun songDeleted(id: String) { gone = gone + id; if (recent.any { it.id == id }) save(recent.filter { it.id != id }) }
    fun words(term: String) { if (term.isNotEmpty()) Prefs.set("recentSearches", (listOf(term) + Prefs.strings("recentSearches").filter { !it.equals(term, true) }).take(8)) }
}

private enum class Shape { poster, square, round }
private const val K = 0.72f // tiles smaller than Home's; names and row titles keep their size
private fun wide(s: Shape): Dp = (if (s == Shape.poster) 130 else 140).dp * K
private fun high(s: Shape): Dp = (if (s == Shape.poster) 195 else 140).dp * K
private fun shapeOf(it: Item) = when (it.type) { "Movie", "Series", "Book" -> Shape.poster; "MusicArtist" -> Shape.round; else -> Shape.square }
private val MUSIC = setOf("Audio", "MusicAlbum", "MusicArtist", "Playlist")
private fun yr(it: Item) = it.productionYear?.let { y -> " · $y" } ?: ""
private fun songSub(it: Item) = it.artistLine.ifEmpty { "Song" }
private fun recentSub(it: Item) = when (it.type) { "Movie" -> "Movie" + yr(it); "Series" -> "Show" + yr(it); "MusicArtist" -> "Artist"; "MusicAlbum" -> it.albumArtist ?: "Album"; "Playlist" -> "Playlist"; "Book" -> bookAuthor(it) ?: "Book"; else -> songSub(it) }

@Composable
fun SearchScreen() {
    var q by remember { mutableStateOf("") }
    var res by remember { mutableStateOf(Results()) }
    /** the kinds with a row of finds, from the top */
    var order by remember { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var dym by remember { mutableStateOf("") }
    // what the cloud tiles found past the library, per kind
    var dMovies by remember { mutableStateOf(Disc<Card>()) }
    var dShows by remember { mutableStateOf(Disc<Card>()) }
    var dMusic by remember { mutableStateOf(Disc<Item>()) }
    var types by remember { mutableStateOf<List<String>>(emptyList()) }
    var home by remember { mutableStateOf(Mem.stale<HomeData>("home") ?: Api.saved<HomeData>("/JellyUI/Home")) }
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val term = q.trim()
    val now = rememberUpdatedState(term)
    // with no connection: only what is on this phone (no Discover, no looking online, no trending)
    val offline = !Net.online

    // One search per change of the box. A slow answer for old words can't be shown for new ones: the run ends when the box changes.
    LaunchedEffect(term, offline) {
        if (term.isEmpty()) { res = Results(); loading = false; dym = ""; error = ""; return@LaunchedEffect }
        // what is saved on this phone shows at once, before the server answers (on slow Wi-Fi that can take a while)
        // with what the last words found that still fits: typing on doesn't empty the page and fill it again
        val was = res
        val (mine, first) = withContext(Dispatchers.Default) { localHits(term).let { m -> if (offline) m else m.joined(was.fitting(term)).ranked(term) }.let { it to it.best(term) } }
        res = mine; error = ""; dym = ""
        order = first
        if (offline) { loading = false; return@LaunchedEffect }
        loading = true
        delay(250)
        try {
            // the library's own films, shows, artists, albums, songs and playlists, searched on the server with nothing online.
            // (Jellyfin's own search is what the YouTube / SoundCloud plugin hooks into: it went online on every search)
            val plain = term.filter { it !in "\u2019\u2018'`" } // "don't" also as "dont"
            val ask = mapOf("q" to term, "limit" to 80, "alt" to plain.takeIf { it != term })
            val (found, books) = coroutineScope { val shelf = async { findBooks(term) }; attempt { Api.get<FindAnswer>("/JellyUI/Find", ask) } to shelf.await() }
            // (nothing at all: asked once more, to say what went wrong)
            val r = (found ?: if (books.isEmpty()) Api.get<FindAnswer>("/JellyUI/Find", ask) else FindAnswer()).items.filter { !it.isVirtual }.distinctBy { it.id }
            fun by(t: String) = r.filter { it.type == t }
            // what is showing stays exactly where it is: the server's other finds go in behind it, and rows it adds go under the ones there
            // (its finds in the web's order: the closest names, and the songs listened to)
            App.main { Scores.loadScores() } // never waited for: the ones there now order these
            val slips = found?.fz ?: emptyMap()
            val (finds, next) = withContext(Dispatchers.Default) {
                Results(by("Movie"), by("Series"), by("MusicArtist"), by("MusicAlbum"), by("Audio"), by("Playlist"), books).ranked(term, slips).let { it to it.best(term, slips) }
            }
            val all = mine.joined(finds)
            order = order + (next - order.toSet())
            res = all
            if (res.total == 0) dym = attempt { Api.get<SuggestAnswer>("/JellyUI/Suggest", mapOf("q" to term), quiet = true) }?.suggestion ?: ""
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { if (res.total == 0) error = if (e is java.io.IOException) "The server can’t be reached" else e.message ?: "Something went wrong" }
        loading = false
    }
    LaunchedEffect(focused) { if (focused) Scores.loadScores() } // there before the first letter is typed
    LaunchedEffect(offline) {
        if (offline) return@LaunchedEffect
        if (home == null) Plugin.home()?.let { home = it; Mem.set("home", it) }
        attempt { Api.views() }?.let { v -> types = v.mapNotNull { it.collectionType } }
    }
    // a song edited from its menu: its new name and picture
    LaunchedEffect(Unit) {
        while (true) {
            val t = snapshotFlow { Editor.target }.first { it != null } ?: continue
            snapshotFlow { Editor.target }.first { it == null }
            if (res.songs.none { it.id == t } && SearchStore.recent.none { it.id == t }) continue
            val n = Api.freshSong(t) ?: continue
            res = res.copy(songs = res.songs.map { if (it.id == t) n else it }); SearchStore.replace(n)
        }
    }

    fun remember() = SearchStore.words(now.value)
    fun cancel() { focus.clearFocus(); q = "" }

    /** A tap on a cloud tile: shows 10 more of what was already fetched, or asks the server for the next page. */
    fun <T> more(get: () -> Disc<T>, set: (Disc<T>) -> Unit, id: (T) -> String, have: Set<String>, fetch: suspend (String, Int) -> Pair<List<T>, Boolean?>) {
        focus.clearFocus(); remember()
        val t = now.value
        val d = get().let { if (it.term == t) it else Disc(term = t) }
        if (d.busy || d.done) return
        if (d.pool.size > d.shown) { set(d.copy(shown = minOf(d.pool.size, d.shown + 10))); return }
        set(d.copy(busy = true))
        App.main {
            val (got, more) = fetch(t, d.page)
            if (get().term != t) return@main // typed again meanwhile
            // what is new (not in the library's row, not found before) is added
            val seen = d.pool.mapTo(HashSet(have)) { id(it) }
            val new = got.filter { seen.add(id(it)) }
            val pool = d.pool + new; val shown = minOf(pool.size, d.shown + 10)
            // the server says when there is no more (shows); otherwise a page with nothing new is the end
            set(Disc(t, pool, shown, d.page + 1, false, if (more != null) !more && shown == pool.size else new.isEmpty()))
        }
    }
    val tapFilms = { more({ dMovies }, { dMovies = it }, { it.id }, res.movies.mapTo(HashSet()) { it.id }, ::fetchMovies) }
    val tapShows = { more({ dShows }, { dShows = it }, { it.id }, res.shows.mapTo(HashSet()) { it.id }, ::fetchShows) }
    val tapMusic = { more({ dMusic }, { dMusic = it }, { it.id }, res.songs.mapTo(HashSet()) { it.id }, ::fetchMusic) }

    /** a tile was tapped */
    fun tapped(it: Item, box: ZoomBox, fromRecent: Boolean) {
        remember(); focus.clearFocus()
        if (!fromRecent) SearchStore.opened(it) // the recent row keeps its order
        if (it.type == "Audio") { Scores.markSearched(it.id); PlayerModel.playNow(it) }
        else Nav.open(it.route, it.title, Pic.poster(it), box)
    }

    val editing = focused || q.isNotEmpty()
    BackHandler(Nav.tab == RootTab.search && Nav.path.isEmpty() && editing) { cancel() }
    val list = rememberLazyListState()
    // a wide window: the results are in rows of as many as fit, three rows of each kind until the rest is asked for
    val room = if (LocalWide.current == Wide.compact) null else pageWidth() - 36.dp
    var whole by rememberSaveable(term) { mutableStateOf("") }
    // scrolling the results puts the keyboard away
    LaunchedEffect(list) { snapshotFlow { list.isScrollInProgress }.drop(1).collect { if (it) focus.clearFocus() } }
    // new words: from the top
    LaunchedEffect(term.isEmpty()) { list.scrollToItem(0) }

    Column(Modifier.fillMaxSize().background(Bg)) {
        Box(Modifier.limited()) { SearchBox(q, focused, { q = it }, { focused = it }, types, ::cancel) { remember(); focus.clearFocus() } }
        LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(bottom = Insets.foot + 24.dp + if (PlayerModel.current != null) Insets.mini else 0.dp)) {
            // (first, always: the rows can change their order under it without the list moving to follow one of them)
            item(key = "top") { Spacer(Modifier.height(6.dp)) }
            if (term.isEmpty()) {
                if (!offline) item(key = "doors") { Box(Modifier.atMost(TEXT)) { Doors(home) { focus.clearFocus() } } }
                // what was opened from a search, in two rows: music, then films and shows (offline, only what is saved here)
                val rec = if (offline) SearchStore.recent.filter { Local.has(it) } else SearchStore.recent
                val act = { it: Item, b: ZoomBox -> tapped(it, b, true) }
                carousel("Recent music", rec.filter { it.type in MUSIC }, null, term, headTop = if (offline) 8.dp else 30.dp, recent = true, sub = ::recentSub, tap = act)
                carousel(if (rec.any { it.type == "Book" }) "Recent movies, TV & books" else "Recent movies & TV", rec.filter { it.type !in MUSIC }, null, term, headTop = 30.dp, recent = true, sub = ::recentSub, tap = act)
                // under an empty search: the trending and popular rows, from Home's data
                val secs = home?.takeIf { it.ready == true && !offline }?.sections ?: emptyList()
                secs.forEachIndexed { i, s ->
                    val cards = s.items.map { it.card }.distinctBy { it.id }
                    if (cards.isNotEmpty()) item(key = "trend$i", contentType = "trend") { Column { FilmHead(s.title, 32.dp); FilmRow(filmRowHeight()) { items(cards, key = { it.id }, contentType = { "tile" }) { FilmTile(it) { focus.clearFocus() } } } } }
                }
            } else {
                if (loading && res.total == 0) item(key = "wait") { Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { Spinner(DimText) } }
                if (error.isNotEmpty()) item(key = "error") { Txt(error, q(15, Danger, TextAlign.Center), Modifier.fillMaxWidth().padding(horizontal = 26.dp, vertical = 12.dp)) }
                if (!loading && res.total == 0 && error.isEmpty() && dym.isNotEmpty()) item(key = "dym") { DidYouMean(dym) { q = dym } }
                // one row per kind; the first three end in a cloud tile that looks past the library, 10 at a time. Rows that found something
                // come first, in their usual order. Only the library's own finds count: a row filled from its cloud tile stays where it was tapped
                val songs = res.songs.filter { it.id !in SearchStore.gone }
                val rows = listOf("movies" to res.movies, "shows" to res.shows, "books" to res.books, "music" to songs, "artists" to res.artists, "albums" to res.albums, "playlists" to res.playlists)
                val act = { it: Item, b: ZoomBox -> tapped(it, b, false) }
                fun grid(t: String) = room?.let { Grid(it, t in whole.split('|')) { whole += "|$t" } }
                fun <T> cur(d: Disc<T>) = if (d.term == term) d else Disc()
                // (not before the server has answered: they would be pushed along by what it finds)
                fun <T> cloud(d: Disc<T>, f: () -> Unit) = if (offline || loading && d.term != term) null else cur(d).let { Cloud(it.busy, it.done, it.shown, f) }
                val pick = { r: Route, c: Card, b: ZoomBox -> remember(); focus.clearFocus(); Nav.open(r, c.title, c.img, b) }
                for (key in order + (rows.map { it.first } - order.toSet())) when (key) {
                    "movies" -> carousel("Movies", res.movies, Shape.poster, term, cur(dMovies).visible, cloud(dMovies, tapFilms), pick = pick, sub = { "Movie" + yr(it) }, grid = grid("Movies"), tap = act)
                    "shows" -> carousel("TV Shows", res.shows, Shape.poster, term, cur(dShows).visible, cloud(dShows, tapShows), pick = pick, sub = { "Show" + yr(it) }, grid = grid("TV Shows"), tap = act)
                    "music" -> carousel("Music", (songs + cur(dMusic).visible).distinctBy { it.id }, Shape.square, term, cloud = cloud(dMusic, tapMusic), sub = ::songSub, grid = grid("Music"), tap = act)
                    "books" -> carousel("Books", res.books, Shape.poster, term, sub = ::recentSub, grid = grid("Books"), tap = act)
                    "artists" -> carousel("Artists", res.artists, Shape.round, term, sub = { "Artist" }, grid = grid("Artists"), tap = act)
                    "albums" -> carousel("Albums", res.albums, Shape.square, term, sub = { it.albumArtist ?: "Album" }, grid = grid("Albums"), tap = act)
                    else -> carousel("Playlists", res.playlists.filter { it.id !in SearchStore.gone }, Shape.square, term, sub = { "Playlist" }, grid = grid("Playlists"), tap = act)
                }
            }
        }
    }
}

// MARK: The box

@Composable
private fun SearchBox(q: String, focused: Boolean, change: (String) -> Unit, onFocus: (Boolean) -> Unit, types: List<String>, cancel: () -> Unit, done: () -> Unit) {
    val editing = focused || q.isNotEmpty()
    val open by animateFloatAsState(if (editing) 1f else 0f, tween(300, easing = EASE), label = "cancel")
    val texts = remember(types) { HINTS.filter { h -> h.second.isEmpty() || h.second.any { it in types } }.map { it.first } }
    var n by remember { mutableIntStateOf(0) }
    val quiet = LocalStill.current || editing
    // the empty box's line changes every 5 s, but never while it is being typed in
    LaunchedEffect(texts, quiet) { while (!quiet && texts.size > 1) { delay(5000); Front.wait(); n++ } }
    val want = remember { FocusRequester() }
    Box(Modifier.padding(horizontal = 16.dp).padding(top = Insets.top + Insets.head + 8.dp, bottom = 4.dp).fillMaxWidth()) {
        Box(Modifier.padding(end = 78.dp * open).fillMaxWidth().height(48.dp).clip(CircleShape).background(hex(0x1A1A1C)).border(if (focused) 2.dp else 1.dp, if (focused) hex(0xE6E6E6) else hex(0x2A2A2D), CircleShape)
            .tap(press = false) { want.requestFocus() }) {
            Box(Modifier.align(Alignment.CenterStart).offset(13.dp)) { Sym(Ic.search, 22, hex(0x8A5A5A)) }
            // the old line rises out of the top while the new one rises in from below; what is typed starts at the left
            if (q.isEmpty()) AnimatedContent(texts[n % texts.size], Modifier.fillMaxSize().padding(horizontal = 44.dp),
                { (slideInVertically(tween(500, easing = EASE)) { it / 2 } + fadeIn(tween(500))) togetherWith (slideOutVertically(tween(500, easing = EASE)) { -it / 2 } + fadeOut(tween(500))) }, label = "hint") { t ->
                Box(Modifier.fillMaxSize(), if (focused) Alignment.CenterStart else Alignment.Center) { Txt(t, q(16, hex(0x8A5A5A)), lines = 1) }
            }
            BasicTextField(q, change, Modifier.fillMaxSize().padding(horizontal = 44.dp).focusRequester(want).onFocusChanged { onFocus(it.isFocused) }.called("Search"), textStyle = q(16, if (focused) hex(0xD4D4D4) else hex(0x6F6262)), singleLine = true,
                cursorBrush = SolidColor(Pink), keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search), keyboardActions = KeyboardActions { done() },
                decorationBox = { f -> Box(Modifier.fillMaxSize(), Alignment.CenterStart) { f() } })
        }
        if (editing || open > 0f) Box(Modifier.align(Alignment.CenterEnd).graphicsLayer { alpha = open; translationX = (1 - open) * 28.dp.toPx() }.tap(editing, action = cancel).size(70.dp, 48.dp), Alignment.CenterEnd) { Txt("Cancel", q(16, Pink), lines = 1) }
    }
}

// MARK: Looking past the library (the cloud tiles)

private class Cloud(val busy: Boolean, val done: Boolean, val shown: Int, val tap: () -> Unit)

/** films that are not in the library (the On-Demand plugin adds them to the server's own search with no length yet) */
private suspend fun fetchMovies(t: String, page: Int): Pair<List<Card>, Boolean?> {
    val r = attempt { Api.get<HintsAnswer>("/Search/Hints", mapOf("userId" to Api.uid, "searchTerm" to t, "startIndex" to page * 30, "limit" to 30, "includeItemTypes" to "Movie")) }
    return rankCards((r?.searchHints ?: emptyList()).filter { (it.runTimeTicks ?: 0L) == 0L }.map { it.card }, t) to null
}
/** the shows that are not in the library, 10 a page (the server's pages start at 1) */
private suspend fun fetchShows(t: String, page: Int): Pair<List<Card>, Boolean?> {
    val r = attempt { Api.get<ShowsAnswer>("/JellyUI/Shows", mapOf("q" to t, "page" to page + 1), quiet = true) }
    return rankCards((r?.items ?: emptyList()).map { it.card }, t) to r?.more
}
/** songs from YouTube / SoundCloud (the YtSearch plugin answers the server's own search) */
private suspend fun fetchMusic(t: String, page: Int): Pair<List<Item>, Boolean?> {
    val r = attempt { Api.get<HintsAnswer>("/Search/Hints", mapOf("userId" to Api.uid, "searchTerm" to t, "startIndex" to page * 30, "limit" to 30, "includeItemTypes" to "Audio")) }
    return (r?.searchHints ?: emptyList()).filter { it.type == "Audio" } to null
}

/** Saved songs and downloaded films whose name (or a song's artist or album) holds every word typed. */
private fun localHits(query: String): Results {
    val words = looseText(query).split(' ').filter { it.isNotEmpty() }
    if (words.isEmpty()) return Results()
    fun hit(text: String): Boolean { val t = looseText(text); return words.all { it in t } }
    val songs = SongCache.savedItems().filter { it.type == "Audio" && hit("${it.title} ${it.artistLine} ${it.album ?: ""}") }
    val films = VideoDownloads.all.filter { it.done && it.kind == "Movie" && hit(it.title) }.map { Item(id = it.id, name = it.title, type = "Movie", productionYear = it.year) }
    val books = BookStore.books.values.filter { hit("${it.title} ${it.author ?: ""}") }.sortedBy { it.title }.map { Item(id = it.id, name = it.title, type = "Book") }
    return Results(movies = films, songs = Scores.ranked(songs, query).distinctBy { it.id }.take(30), books = books)
}

private fun bookAuthor(it: Item): String? = BookStore.books[it.id]?.author ?: it.people?.firstOrNull { p -> p.type == "Author" }?.name

/** every book on the server, asked for at most every five minutes (the server's own search looks at titles only, and goes online) */
private var shelf: Triple<Long, String, List<Item>>? = null
private suspend fun findBooks(term: String): List<Item> {
    val now = android.os.SystemClock.elapsedRealtime()
    if (shelf?.let { now - it.first > 300_000 || it.second != Api.uid } != false)
        attempt { Api.items(mapOf("Recursive" to true, "IncludeItemTypes" to "Book", "SortBy" to "SortName", "Limit" to 5000, "Fields" to "Path,People", "EnableImageTypes" to "Primary", "ImageTypeLimit" to 1)) }?.let { l -> shelf = Triple(now, Api.uid, l.filter { it.type == "Book" }) }
    return withContext(Dispatchers.Default) { rankBooks(shelf?.takeIf { it.second == Api.uid }?.third ?: emptyList(), term, ::bookAuthor) }
}
/** the books whose title and author hold every word typed: the exact title, then titles starting with it, then containing it */
fun rankBooks(all: List<Item>, term: String, author: (Item) -> String?): List<Item> {
    val whole = looseText(term); val words = whole.split(' ').filter { it.isNotEmpty() }
    if (words.isEmpty()) return emptyList()
    fun rel(it: Item): Int { val t = looseText(it.title); return if (t == whole) 3 else if (t.startsWith(whole)) 2 else if (whole in t) 1 else 0 }
    return all.filter { val t = looseText("${it.title} ${author(it) ?: ""}"); words.all { w -> w in t } }.sortedByDescending(::rel).take(60)
}

// MARK: Rows of tiles

/** One section of results as a row of tiles that scrolls sideways, titled like Home's rows. With no shape given, each tile takes
 *  its own kind's (the recent rows mix films, songs and artists). */
private fun LazyListScope.carousel(title: String, items: List<Item>, shape: Shape?, term: String, cards: List<Card> = emptyList(), cloud: Cloud? = null, headTop: Dp = 10.dp, recent: Boolean = false,
                                   pick: (Route, Card, ZoomBox) -> Unit = { _, _, _ -> }, sub: (Item) -> String, grid: Grid? = null, tap: (Item, ZoomBox) -> Unit) {
    if (items.isEmpty() && cards.isEmpty() && cloud == null) return
    if (grid != null && shape != null) return resultGrid(title, items.take(60), shape, term, cards, cloud, headTop, grid, pick, sub, tap)
    item(key = "row-$title", contentType = "row") {
        val shown = remember(items) { items.take(60) }
        val tall = shape == Shape.poster || (shape == null && shown.any { shapeOf(it) == Shape.poster })
        // with the cloud in the row: the results that have every word typed (in their name or artist) first, then the cloud and what it
        // found, then the looser ones. Nothing close puts the cloud first; everything close puts it last
        val (close, loose) = remember(shown, term, cloud == null) { if (cloud == null) shown to emptyList() else nearest(shown, term) }
        Column {
            FilmHead(title, headTop)
            Box(Modifier.padding(vertical = 6.dp)) { HRow(high(if (tall) Shape.poster else Shape.square) + 38.dp * fontScale(), 10.dp, 18.dp) {
                // (a first item that never changes: tiles put in front of the ones showing don't scroll the row)
                item(key = "start") { Spacer(Modifier.size(0.dp)) }
                items(close, key = { it.id }, contentType = { "tile" }) { ResultTile(it, shape, term, recent, sub, tap) }
                items(cards, key = { "c-" + it.id }, contentType = { "card" }) { CardFound(it, term, pick) }
                if (cloud != null) {
                    if (cloud.busy) items(4, key = { "wait$it" }, contentType = { "wait" }) { CloudWait(shape ?: Shape.square) }
                    // (another key after every page: the row would follow the cloud to the end, past what it just found)
                    else item(key = "cloud${cloud.shown}", contentType = "cloud") { CloudTile(cloud, shape ?: Shape.square, title) }
                }
                items(loose, key = { it.id }, contentType = { "tile" }) { ResultTile(it, shape, term, recent, sub, tap) }
            } }
        }
    }
}

/** the results with every word typed in their name or artist, and the looser ones */
private fun nearest(l: List<Item>, term: String): Pair<List<Item>, List<Item>> { val words = looseText(term).split(' ').filter { it.isNotEmpty() }
    return l.partition { val hay = looseText(listOf(it.title, it.artistLine, it.album ?: "", it.albumArtist ?: "", it.seriesName ?: "", if (it.type == "Book") bookAuthor(it) ?: "" else "").joinToString(" ")); words.all { w -> w in hay } } }

private class Grid(val room: Dp, val whole: Boolean, val all: () -> Unit)

/** One section of results in a wide window: as many tiles to a row as fit, in the order of the sideways row. */
private fun LazyListScope.resultGrid(title: String, items: List<Item>, shape: Shape, term: String, cards: List<Card>, cloud: Cloud?, headTop: Dp, grid: Grid,
                                     pick: (Route, Card, ZoomBox) -> Unit, sub: (Item) -> String, tap: (Item, ZoomBox) -> Unit) {
    val n = ((grid.room + 10.dp) / (wide(shape) + 10.dp)).toInt().coerceAtLeast(3)
    val (close, loose) = if (cloud == null) items to emptyList() else nearest(items, term)
    val end = cloud?.let { if (it.busy) List(4) { null } else listOf(it) } ?: emptyList()
    val every: List<Any?> = close + cards + end + loose
    // (the cloud is always among the ones shown)
    val some = if (grid.whole || every.size <= n * 3) every else every.take(n * 3).let { if (cloud == null || close.size + cards.size < it.size) it else it.dropLast(1) + (if (cloud.busy) null else cloud) }
    item(key = "row-$title", contentType = "grid-head") { FilmHead(title, headTop); Spacer(Modifier.height(6.dp)) }
    some.chunked(n).forEachIndexed { i, r -> item(key = "row-$title-$i", contentType = "grid") {
        Row(Modifier.padding(horizontal = 18.dp).padding(bottom = 12.dp), Arrangement.spacedBy(10.dp)) {
            for (x in r) when (x) { is Item -> androidx.compose.runtime.key(x.id) { ResultTile(x, shape, term, false, sub, tap) }; is Card -> androidx.compose.runtime.key("c-" + x.id) { CardFound(x, term, pick) }; is Cloud -> CloudTile(x, shape, title); else -> CloudWait(shape) }
        }
    } }
    if (some.size < every.size) item(key = "all-$title", contentType = "all") { Box(Modifier.padding(horizontal = 18.dp).tap(action = grid.all).height(44.dp).padding(horizontal = 10.dp), Alignment.Center) { Txt("Show all ${every.size}", q(15, Pink)) } }
}

@Composable
private fun ResultTile(it: Item, shape: Shape?, term: String, recent: Boolean, sub: (Item) -> String, tap: (Item, ZoomBox) -> Unit) {
    val s = shape ?: shapeOf(it); val w = wide(s); val h = high(s)
    val r = if (s == Shape.round) w / 2 else 8.dp
    val box = remember(it.id) { ZoomBox(r.value) }
    var menu by remember { mutableStateOf(false) }
    val song = it.type == "Audio"
    val list = it.type == "Playlist"
    if (list) LaunchedEffect(it.id, Net.online) { PlaylistRights.ask(it) }
    val hold = if (song || list || recent) ({ menu = true }) else null
    val dim = song && !Net.playable(it)
    Column(Modifier.graphicsLayer { alpha = if (dim) 0.35f else 1f }.tap(long = hold) { tap(it, box) }.width(w), horizontalAlignment = if (s == Shape.round) Alignment.CenterHorizontally else Alignment.Start) {
        Box(Modifier.size(w, h).zoomBox(box).then(if (song) Modifier.savedEdge(it.id, r) else Modifier).clip(RoundedCornerShape(r)).background(hex(0x18181C)), Alignment.Center) {
            val u = if (s == Shape.poster) VideoDownloads.entry(it.id)?.poster?.let(VideoDownloads::pic).takeIf { _ -> !Net.online } ?: Pic.poster(it, 240) else Pic.thumb(it, 170)
            if (it.type == "Book") BookCover(it, w, radius = 0.dp) // its own cover, or the one inside the file
            else if (u != null) Pic_(u, Modifier.fillMaxSize(), 0.dp) else Txt(it.title.take(1), q(18, Pink))
        }
        Mark(it.title, term)
        Txt(sub(it), q(10.5f, DimText), Modifier.padding(top = 1.dp), 1)
        val forget: @Composable () -> Unit = { if (recent) MenuItem("Remove from recent", Ic.close, danger = true) { menu = false; SearchStore.forget(it) } }
        if (list) PlaylistMenu(it, menu, { menu = false }, forget)
        else if (hold != null) Menu(menu, { menu = false }) {
            if (song) SongMenuItems(it, { menu = false })
            forget()
        }
    }
}

/** films and shows found past the library, each with a small cloud */
@Composable
private fun CardFound(c: Card, term: String, pick: (Route, Card, ZoomBox) -> Unit) {
    val w = wide(Shape.poster); val box = remember(c.id) { ZoomBox(8f) }
    Column(Modifier.tap { pick(c.route, c, box) }.width(w)) {
        Box(Modifier.size(w, high(Shape.poster)).zoomBox(box).clip(RoundedCornerShape(8.dp)).background(hex(0x18181C)), Alignment.Center) {
            if (c.img != null) Pic_(c.img, Modifier.fillMaxSize(), 0.dp) else Txt(c.title.take(1), q(18, Pink))
            Box(Modifier.align(Alignment.TopEnd).padding(4.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape).padding(3.dp)) { Svg(CLOUD_D, 10.dp, Color.White, stroke = 2f) }
        }
        Mark(c.title, term)
        Txt(c.sub, q(10.5f, DimText), Modifier.padding(top = 1.dp), 1)
    }
}

/** the cloud at the end (or start) of a row; named like the tiles beside it, so its row lines up with the others */
@Composable
private fun CloudTile(c: Cloud, s: Shape, title: String) {
    val w = wide(s); val h = high(s); val ink = if (c.done) DimText else Pink
    Column(Modifier.tap(!c.done, action = c.tap).called(if (c.done) "Nothing more" else "Look for more $title online").width(w), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(w, h).background(hex(0x16161A), RoundedCornerShape(8.dp)).drawBehind {
            val t = 1.5.dp.toPx()
            drawRoundRect(Color.White.copy(alpha = 0.09f), Offset(t / 2, t / 2), Size(size.width - t, size.height - t), CornerRadius(8.dp.toPx()), Stroke(t, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))))
        }, Alignment.Center) {
            val z = minOf(w, h) * 0.55f
            Svg(CLOUD_D, z, ink, stroke = 1.5f)
            // a plus inside it while there is more to ask for
            if (!c.done) Svg(PLUS_D, z, ink, stroke = 1.5f) else Txt("Nothing more", q(10, DimText), Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp), 1)
        }
        Row(Modifier.padding(top = 5.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) { Sym(Ic.server, 13, Pink); Txt("External", q(14, Pink), lines = 1) }
    }
}
/** placeholders the size of the tiles while it looks */
@Composable
private fun CloudWait(s: Shape) = Column { val w = wide(s)
    Skeleton(Modifier.size(w, high(s)), 8.dp); Skeleton(Modifier.padding(top = 8.dp).size(w * 0.75f, 12.dp), 5.dp); Skeleton(Modifier.padding(top = 5.dp).size(w * 0.45f, 9.dp), 4.dp)
}

/** a name with what was typed picked out in pink */
@Composable
private fun Mark(name: String, term: String) {
    val i = if (term.isEmpty()) -1 else name.indexOf(term, ignoreCase = true)
    val t = if (i < 0) androidx.compose.ui.text.AnnotatedString(name) else buildAnnotatedString { append(name.take(i)); withStyle(SpanStyle(Pink)) { append(name.substring(i, i + term.length)) }; append(name.drop(i + term.length)) }
    BasicText(t, Modifier.padding(top = 5.dp), q(14, hex(0xD4D4D4)), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** "Did you mean": the library name closest to what was typed */
@Composable
private fun DidYouMean(t: String, tap: () -> Unit) = Row(Modifier.padding(horizontal = 14.dp).tap(action = tap).fillMaxWidth().background(SurfaceHi, RoundedCornerShape(12.dp)).padding(horizontal = 8.dp, vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Box(Modifier.size(38.dp).background(Pink, RoundedCornerShape(8.dp)), Alignment.Center) { Txt("?", q(16, Bg)) }
    Txt("Did you mean “$t”?", q(16, Pink), Modifier.weight(1f), 1)
}

// MARK: The doors to Discover

/** Three doors, each with what is behind it: posters of what is trending, covers of music picked for the person. */
@Composable
private fun Doors(home: HomeData?, before: () -> Unit) {
    val tiles = remember(home) { home?.takeIf { it.ready == true }?.sections?.flatMap { it.items }?.distinctBy { it.key } ?: emptyList() }
    fun posters(t: String) = tiles.filter { it.t == t && it.poster != null }.take(3).mapNotNull { Pic.tmdb(it.poster, "w154") }
    val films = remember(tiles) { posters("m") }; val shows = remember(tiles) { posters("s") }
    var covers by remember { mutableStateOf(Mem.stale<List<String>>("doors.music") ?: emptyList()) }
    LaunchedEffect(Unit) {
        val l = withContext(Dispatchers.Default) {
            Plugin.savedSections()?.sections?.flatMap { s -> s.songs.map { it.art } + s.albums.map { it.artwork } }?.filterNotNull()?.distinct()?.take(3)?.takeIf { it.size == 3 }
        } ?: attempt { Api.recent("MusicAlbum", 6) }?.mapNotNull { Pic.poster(it) }?.distinct()?.take(3) // Discover not opened yet: the newest albums
        if (l != null && l != covers) { covers = l; Mem.set("doors.music", l) }
    }
    Column(Modifier.padding(horizontal = 28.dp).padding(bottom = 14.dp)) {
        Txt("Discover", q(20, Pink), Modifier.padding(top = 8.dp, bottom = 12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Door("Movies", Ic.film, 0xE0507A, 0x5A1C42, films, false, Modifier.weight(1f)) { before(); Nav.go(Route.Discover("movie")) }
            Door("TV", Ic.tv, 0x4F7BE0, 0x1C2A62, shows, false, Modifier.weight(1f)) { before(); Nav.go(Route.Discover("tv")) }
            Door("Music", Ic.music, 0x3FB58A, 0x124638, covers, true, Modifier.weight(1f)) { before(); Nav.go(Route.Discover("music")) }
        }
    }
}

/** A door: three pictures held like a hand of cards over its colour, its icon and name under them. Without pictures its icon stands there. */
@Composable
private fun Door(name: String, icon: ImageVector, a: Long, b: Long, art: List<String>, square: Boolean, modifier: Modifier, tap: () -> Unit) =
    Box(modifier.tap(label = "Discover $name", action = tap).height(136.dp).clip(RoundedCornerShape(18.dp)).background(Brush.linearGradient(listOf(hex(a), hex(b))))) {
        Box(Modifier.fillMaxWidth().height(94.dp), Alignment.Center) {
            if (art.size < 3) Sym(icon, 48, Color.White.copy(alpha = 0.9f))
            else for (k in intArrayOf(1, 2, 0)) { // the first in front, one leaning out on each side
                val w = if (square) (if (k == 0) 58.dp else 46.dp) else if (k == 0) 48.dp else 40.dp
                val side = if (k == 1) -1f else if (k == 2) 1f else 0f
                Box(Modifier.offset(x = 27.dp * side, y = if (k == 0) 4.dp else 6.dp).graphicsLayer { rotationZ = 11f * side }.shadow(6.dp, RoundedCornerShape(7.dp)).size(w, if (square) w else w * 1.5f).clip(RoundedCornerShape(7.dp)).background(hex(b))) {
                    Pic_(art[k], Modifier.fillMaxSize(), 0.dp)
                    if (k > 0) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.22f)))
                }
            }
        }
        // the colour comes up behind the name
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(62.dp).background(Brush.verticalGradient(0f to hex(b).copy(alpha = 0f), 0.55f to hex(b).copy(alpha = 0.92f), 1f to hex(b))))
        Row(Modifier.align(Alignment.BottomStart).padding(start = 11.dp, end = 6.dp, bottom = 10.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Sym(icon, 18, Color.White); Txt(name, q(16, Color.White), lines = 1)
        }
    }
