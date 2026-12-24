package app.monarth.android

import androidx.compose.foundation.lazy.rememberLazyListState
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FilterNone
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.HighlightOff
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.PeopleOutline
import androidx.compose.material.icons.rounded.PersonOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.VerticalAlignBottom
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Locale
import kotlin.math.roundToInt

/** One shape for a library item and a title that is only on the request service. */
data class DModel(
    val jf: String?, val tmdb: String?, val title: String, val year: String?, /** films: minutes; shows: "3 seasons" */ val runtime: String?, val age: String?, val score: Double?, val genres: List<String>, val overview: String?,
    val tagline: String? = null, val director: String?, val dirLabel: String, val cast: List<CastPerson>, val poster: String?, val pct: Double = 0.0, val left: Int = 0, val trailer: String?, val fav: Boolean = false, val inLib: Boolean = false,
    val canDelete: Boolean = false, val canPlayNow: Boolean? = null, val status: Int? = null, val hasSeerr: Boolean? = null, val seasons: List<TitleData.TSeason>? = null,
)
data class CastPerson(val name: String, val role: String?, val img: String?)

fun runtimeText(min: Int): String = if (min >= 60) "${min / 60}h ${min % 60}m" else "${min}m"
fun isoDate(s: String?): Instant? = s?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }

private fun Item.tmdbId(): String? = providerIds?.entries?.firstOrNull { it.key.equals("tmdb", true) }?.value
private fun seasonsText(n: Int) = if (n > 0) "$n ${if (n == 1) "season" else "seasons"}" else ""

private fun fromJf(it: Item, show: Boolean): DModel {
    val ppl = it.people ?: emptyList()
    val pos = it.userData?.playbackPositionTicks ?: 0L; val total = it.runTimeTicks ?: 0L
    val pct = if (total > 0 && pos > 0) pos * 100.0 / total else 0.0
    val mins = (total / 600_000_000.0).roundToInt()
    return DModel(jf = it.id, tmdb = it.tmdbId(), title = it.title, year = it.productionYear?.toString(), runtime = if (show) seasonsText(it.childCount ?: 0) else if (mins > 0) "$mins" else null, age = it.officialRating, score = it.communityRating,
        genres = it.genres ?: emptyList(), overview = it.overview, director = ppl.filter { p -> p.type == "Director" || p.type == "Creator" }.mapNotNull { p -> p.name }.take(2).joinToString(", "), dirLabel = if (show) "Created by" else "Director",
        cast = ppl.filter { p -> p.type == "Actor" }.take(14).map { p -> CastPerson(p.name ?: "", p.role, Pic.person(p)) }, poster = Pic.poster(it, 600), pct = if (pct > 1 && pct < 95) pct else 0.0,
        left = if (total > 0 && pos > 0) ((total - pos) / 600_000_000.0).roundToInt() else 0, trailer = it.remoteTrailers?.firstOrNull()?.url?.takeIf { u -> u.startsWith("http", true) }, fav = it.isFavourite, inLib = true, canDelete = it.canDelete ?: false)
}

private fun fromSeerr(t: TitleData, show: Boolean) = DModel(jf = t.jellyfinId, tmdb = t.tmdb, title = t.title ?: "", year = t.year, runtime = if (show) seasonsText(t.seasons?.size ?: 0) else t.runtime, age = t.age, score = t.score, genres = t.genres ?: emptyList(),
    overview = t.overview, tagline = t.tagline, director = t.director, dirLabel = if (show) "Created by" else "Director", cast = (t.cast ?: emptyList()).map { CastPerson(it.name ?: "", it.role, Pic.tmdb(it.photo, "w185")) }, poster = Pic.tmdb(t.poster, "w342"),
    trailer = t.trailer?.let { "https://www.youtube.com/watch?v=$it" }, canPlayNow = t.canPlayNow, status = t.seerrStatus, hasSeerr = t.hasSeerrUser, seasons = t.seasons)

fun Pic.person(p: Person): String? = p.primaryImageTag?.let { Api.url("/Items/${p.id}/Images/Primary", mapOf("maxHeight" to 240, "quality" to 85, "tag" to it)) }
fun Pic.episodeThumb(it: Item, h: Int = 240): String? = it.imageTag("Primary")?.let { t -> Api.url("/Items/${it.id}/Images/Primary", mapOf("maxHeight" to h, "quality" to 85, "tag" to t)) }

/** One row of a season. `jf` null: the episode is not on the server. */
class Ep(val id: String, val jf: String?, val n: Int?, val name: String, val overview: String?, val min: Int?, val pct: Double, val img: String?, val item: Item? = null)
class SeasonRef(val id: String, val name: String, val n: Int?)

fun epCode(ep: Item): String = "S${ep.parentIndexNumber ?: "?"} · E${ep.indexNumber ?: "?"}"
private fun playLabel(ep: Item?): String = if (ep == null) "Play" else (if ((ep.userData?.playbackPositionTicks ?: 0) > 0) "Resume " else "Play ") + epCode(ep)

/** What a title's page knows. Kept in memory for a while, so going back to the page shows it at once and in its place. */
private class DetailState(val id: String, val show: Boolean) {
    var item by mutableStateOf<Item?>(null)
    var title by mutableStateOf<TitleData?>(null)
    var error by mutableStateOf<String?>(null)
    var fav by mutableStateOf<Boolean?>(null)
    var asked by mutableStateOf(false)
    var asking by mutableStateOf(false)
    var problem by mutableStateOf("")
    var deleting by mutableStateOf(false)
    var next by mutableStateOf<Item?>(null)
    var first by mutableStateOf<Item?>(null)
    var nextLoaded by mutableStateOf(false)
    var waiting by mutableStateOf(false)

    var seasons by mutableStateOf<List<SeasonRef>>(emptyList())
    var picked by mutableStateOf<Int?>(null)
    var start by mutableIntStateOf(0)
    var eps by mutableStateOf<List<Ep>>(emptyList())
    var epsLoading by mutableStateOf(true)
    var epsError by mutableStateOf<String?>(null)
    var noSeasons by mutableStateOf(false)
    /** the season being watched, for "Download Season" */
    var seasonIds by mutableStateOf<List<String>>(emptyList())
    var seasonName by mutableStateOf("")

    val model: DModel? by derivedStateOf { item?.let { fromJf(it, show) } ?: title?.takeIf { it.jellyfinId == null }?.let { fromSeerr(it, show) } }
    val route: Route get() = if (show) Route.Show(id) else Route.Movie(id)
    val season: Int get() = picked ?: start

    /** what the top plays muted: the episode up next when the show is under way, the film when it was started */
    val preview: Pair<String, Double>? by derivedStateOf {
        val m = model
        if (m == null || !m.inLib) null
        else if (show) next?.let { n ->
            val pos = (n.userData?.playbackPositionTicks ?: 0L) / 1e7
            if (pos > 0 || (n.parentIndexNumber ?: 1) > 1 || (n.indexNumber ?: 1) > 1) n.id to pos else null
        }
        else if (m.pct > 0) item?.let { it.id to (it.userData?.playbackPositionTicks ?: 0L) / 1e7 } else null
    }

    /** Replaces this page with another copy of the same title, where it is (nothing if it was left meanwhile). */
    private suspend fun redirect(dest: Route) {
        Nav.settled()
        for (p in Nav.paths.values) { val i = p.lastIndexOf(route); if (i < 0) continue
            Nav.seeds[route]?.let { Nav.seeds[dest] = it }; Nav.zoomed[route]?.let { Nav.zoomed[dest] = it }
            p[i] = dest; return }
    }

    suspend fun load() {
        error = null
        if (id.startsWith("tmdb-")) {
            try {
                val t = Plugin.title(if (show) "tv" else "movie", id.drop(5))
                // a title that is in the library after all: the library's page instead
                if (t.jellyfinId != null) return redirect(if (show) Route.Show(t.jellyfinId) else Route.Movie(t.jellyfinId))
                Nav.settled()
                title = t
                if (seasons.isEmpty()) { seasons = (t.seasons ?: emptyList()).map { SeasonRef("${it.n}", it.name ?: "Season ${it.n}", it.n) }; noSeasons = seasons.isEmpty() }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { if (title == null) error = if ((e as? ApiError)?.status == 404) "Not found" else why(e) }
            return
        }
        try {
            val it = Api.item(id)
            val tm = it.tmdbId()
            // a library film that is only an on-demand stub: the title's page
            if (!show && it.mediaSources == null && tm != null) return redirect(Route.Movie("tmdb-$tm"))
            Nav.settled()
            item = it
            if (show) loadShow(it.id)
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            // removed from the library: its own title page (from the last copy's TMDB id), where it can be streamed or requested again
            val tm = if ((e as? ApiError)?.status == 404) Api.savedItem(id)?.tmdbId() else null
            if (tm != null) return redirect(if (show) Route.Show("tmdb-$tm") else Route.Movie("tmdb-$tm"))
            if (item == null) error = why(e)
        }
    }

    private fun why(e: Exception): String = if (e is java.io.IOException) (if (Net.online) "The server can’t be reached" else "You're offline") else e.message ?: "Something went wrong"

    /** where the show was left, its seasons, and the first episode when there is nothing "up next" */
    private suspend fun loadShow(show: String) {
        val up = attempt { Api.get<ItemsResult>("/Shows/NextUp", mapOf("userId" to Api.uid, "seriesId" to show, "limit" to 1)) }?.items?.firstOrNull()
        next = up
        val s = attempt { Api.seasons(show) } ?: emptyList()
        // (specials come after the real seasons as a place to begin)
        val begin = s.firstOrNull { (it.indexNumber ?: 0) > 0 } ?: s.firstOrNull()
        val watching = s.firstOrNull { it.id == up?.seasonId } ?: begin
        start = maxOf(0, s.indexOfFirst { it.id == watching?.id })
        if (s.isNotEmpty() || seasons.isEmpty()) seasons = s.map { SeasonRef(it.id, it.title, it.indexNumber) }
        noSeasons = seasons.isEmpty()
        if (watching != null) {
            val e = attempt { Api.episodes(show, watching.id) } ?: emptyList()
            seasonName = watching.indexNumber?.takeIf { it > 0 }?.let { "Season $it" } ?: watching.title
            seasonIds = e.map { it.id }
            if (up == null || preview == null) first = if (watching.id == begin?.id) e.firstOrNull() else begin?.let { b -> attempt { Api.episodes(show, b.id) }?.firstOrNull() }
        }
        nextLoaded = true
    }

    /** `quiet`: the rows stay up while they are asked for again */
    suspend fun loadEpisodes(quiet: Boolean = false) {
        val m = model ?: return
        val s = seasons.getOrNull(season) ?: return
        if (!quiet) { epsLoading = true; epsError = null }
        if (m.inLib && m.jf != null) {
            try {
                eps = Api.episodes(m.jf, s.id).map { e ->
                    val pos = e.userData?.playbackPositionTicks ?: 0L; val total = e.runTimeTicks ?: 0L
                    Ep(e.id, e.id, e.indexNumber, e.title, e.overview, if (total > 0) (total / 600_000_000.0).roundToInt() else null, if (e.userData?.played == true) 100.0 else if (total > 0 && pos > 0) pos * 100.0 / total else 0.0, Pic.episodeThumb(e), e)
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { if (!quiet) epsError = why(e) }
        } else if (m.tmdb != null && s.n != null) {
            eps = Plugin.season(m.tmdb, s.n).map { e -> val n = e["n"].int ?: 0; Ep("$n", null, n, e["name"].str ?: "", e["overview"].str, e["runtime"].int, 0.0, Pic.tmdb(e["still"].str, "w300")) }.distinctBy { it.id }
        }
        epsLoading = false
    }

    /** an on-demand film on its way: the button says to wait until it can start */
    suspend fun pollDownload() {
        val m = model ?: return
        if (show || m.tmdb == null || !(m.inLib || m.canPlayNow == true)) return
        val names = listOf("Requested", "Grabbing", "Preparing", "Streaming", "Downloading", "InLibrary", "Failed", "Cancelled")
        while (true) {
            Plugin.onDemandStatus(m.tmdb)?.let { r ->
                fun low(e: Any?) = (e as? JsonObject)?.entries?.associate { it.key.lowercase() to it.value } ?: emptyMap()
                val o = low(r); val st = o["status"].let { s -> s.int?.let(names::getOrNull) ?: s.str } ?: ""
                waiting = st in names.take(5) && low(o["gate"])["open"].bool != true
                // finished, failed or cancelled: nothing more to wait for
                if (st in names.drop(5)) return
            }
            delay(5000)
            Front.wait()
        }
    }

    companion object {
        fun of(id: String, show: Boolean): DetailState = "detail.${Api.uid}.$id".let { k -> Mem.get<DetailState>(k) ?: DetailState(id, show).also { Mem.keep(k, it) } }
    }
}

private class Flash(val icon: ImageVector, val text: String)

@Composable
fun DetailScreen(id: String, show: Boolean) {
    val st = remember(id) { DetailState.of(id, show) }
    val ctx = LocalContext.current; val h = LocalHapticFeedback.current; val scope = rememberCoroutineScope()
    var toast by remember { mutableStateOf<Flash?>(null) }
    var said by remember { mutableStateOf<Flash?>(null) } // (still there while it fades out)
    fun flash(i: ImageVector, t: String) { val f = Flash(i, t); toast = f; said = f; scope.launch { delay(3500); if (toast === f) toast = null } }

    LaunchedEffect(st) { st.load() }
    LaunchedEffect(st) {
        // back from the player: where it was left, and what is next
        while (true) { snapshotFlow { Nav.play }.first { it != null }; snapshotFlow { Nav.play }.first { it == null }; if (st.item != null) { delay(400); st.load(); st.loadEpisodes(quiet = true) } }
    }
    LaunchedEffect(st) {
        // edited here (the title, or one of its episodes): asked for again
        while (true) {
            val t = snapshotFlow { Editor.target }.first { it != null }
            snapshotFlow { Editor.target }.first { it == null }
            if (t == st.item?.id) st.load() else if (st.eps.any { it.jf == t }) st.loadEpisodes(quiet = true)
        }
    }
    LaunchedEffect(st, st.model?.tmdb, st.model?.inLib) { st.pollDownload() }
    LaunchedEffect(st, st.seasons.getOrNull(st.season)?.id) { if (st.seasons.isNotEmpty()) st.loadEpisodes(quiet = st.eps.isNotEmpty() && st.eps.firstOrNull()?.item?.seasonId == st.seasons.getOrNull(st.season)?.id) }

    Box(Modifier.fillMaxSize()) {
        val m = st.model
        val n = rowsAcross(); val list = rememberLazyListState()
        if (m != null) KeepPlace(list, n, if (m.cast.isEmpty()) 6 else 7)
        Page(state = list) {
            if (m != null) content(st, m, ctx, h, ::flash, n)
            else if (st.error != null) item(key = "error") { Box(Modifier.padding(horizontal = 12.dp).padding(top = 50.dp)) { Note(st.error ?: "", error = true) } }
            else item(key = "skeleton") { DetailSkeleton(Nav.seeds[st.route]) }
        }
        AnimatedVisibility(toast != null, Modifier.align(Alignment.BottomCenter).padding(horizontal = 24.dp).padding(bottom = Insets.foot + 14.dp + if (PlayerModel.current != null) Insets.mini else 0.dp),
            enter = slideInVertically(spring(0.85f, 320f)) { it } + fadeIn(), exit = slideOutVertically(tween(250)) { it } + fadeOut(tween(250))) {
            val t = said ?: return@AnimatedVisibility
            Row(Modifier.shadow(12.dp, RoundedCornerShape(16.dp)).background(hex(0x232327), RoundedCornerShape(16.dp)).tap { toast = null }.padding(horizontal = 18.dp, vertical = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Sym(t.icon, 20, Pink); Txt(t.text, q(14, hex(0xF2F2F2)), Modifier.weight(1f, false))
            }
        }
    }
}

private fun openLink(ctx: Context, u: String) { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
private val isAdmin: Boolean get() = Prefs.bool("admin")

// MARK: - The page

private fun LazyListScope.content(st: DetailState, m: DModel, ctx: Context, h: HapticFeedback, flash: (ImageVector, String) -> Unit, across: Int) {
    val show = st.show
    // the top: the episode or film being watched (muted, from where it was left), else the trailer, else the poster; edge to edge,
    // square corners. A tap plays from where the person was, or from the start (a show's first episode)
    item(key = "hero") { Beside({ Head(m, show); Buttons(st, m, h, flash) }) {
        DetailHero(m.poster, m.title, st.preview, m.trailer, it) {
            if (m.inLib && m.jf != null) (if (show) st.preview?.first ?: (st.first ?: st.next)?.id else m.jf)?.let { Nav.play = PlayRequest(it) }
            else if (!show && m.canPlayNow == true && m.tmdb != null) Nav.play = PlayRequest(tmdb = m.tmdb)
            else if (m.trailer != null) openLink(ctx, m.trailer)
        }
    } }
    item(key = "head") { if (LocalWide.current != Wide.expanded) Head(m, show) }
    item(key = "buttons") { if (LocalWide.current != Wide.expanded) Buttons(st, m, h, flash) }
    item(key = "below") {
        Column(Modifier.atMost(TEXT + 56.dp).padding(horizontal = 28.dp)) {
            // a film under way: how far, with the time left beside the bar
            if (!show && m.pct > 0) Row(Modifier.fillMaxWidth().padding(top = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Box(Modifier.weight(1f).height(6.dp).progressLine(Color.White.copy(alpha = 0.2f), Pink) { (m.pct / 100).toFloat() })
                Txt(runtimeText(m.left) + " left", q(14, hex(0xF2F2F2)), Modifier.heavy(0.5f))
            }
            val hint = if (!m.inLib && m.hasSeerr == false) "Sign in to Seerr once with this account to request titles." else ""
            if (st.problem.isNotEmpty() || hint.isNotEmpty()) Txt(st.problem.ifEmpty { hint }, q(14, if (st.problem.isEmpty()) hex(0xA9A9A9) else Danger), Modifier.padding(top = 10.dp))
            // the quieter actions: under a divider, no backgrounds, the words under the icons
            Box(Modifier.padding(top = 18.dp).fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.1f)))
            Actions(st, m, h, flash)
            // no Trailer button when the title has a trailer playing at the top
            if (st.preview == null && ytId(m.trailer) == null && m.trailer != null) Btn("Trailer", Modifier.padding(top = 12.dp), "trailer") { openLink(ctx, m.trailer) }
            (m.overview ?: m.tagline)?.takeIf { it.isNotEmpty() }?.let { MoreText(it, Modifier.padding(top = 18.dp)) }
        }
    }
    // the cast (the director is named above, not here), then a show's seasons
    if (m.cast.isNotEmpty()) item(key = "cast") {
        Column {
            Txt("Cast & Crew", q(20, Pink, shadow = Shadow(Color.Black, Offset(0f, 2f), 10f)), Modifier.padding(start = 28.dp, top = 28.dp))
            HRow(150.dp * fontScale(), pad = 28.dp) { itemsIndexed(m.cast, key = { i, _ -> i }) { _, c -> CastCard(c) } }
        }
    }
    if (show) seasons(st, m, across)
}

/** the picture at the top and, beside it in a wide window, what the title is and its buttons */
@Composable
private fun Beside(facts: @Composable () -> Unit, picture: @Composable (Modifier) -> Unit) {
    val two = LocalWide.current == Wide.expanded
    val (left, gap) = if (two) split(0.54f, 380.dp, 720.dp) else 0.dp to 0.dp
    Row {
        Box(if (two) Modifier.width(left).padding(start = 28.dp) else Modifier.weight(1f)) { picture(if (two) Modifier.clip(RoundedCornerShape(16.dp)) else Modifier) }
        if (two) Column(Modifier.padding(start = gap).weight(1f)) { facts() }
    }
}

/** what the title is: its name, year, length, genres, who made it */
@Composable
private fun Head(m: DModel, show: Boolean) =
    Column(Modifier.padding(horizontal = 28.dp)) {
        Title(m.title)
        Facts(m, show)
        if (m.genres.isNotEmpty()) Txt(m.genres.joinToString(" · "), q(13, DimText), Modifier.padding(top = 8.dp))
        if (!m.director.isNullOrEmpty()) BasicText(buildAnnotatedString { withStyle(SpanStyle(DimText)) { append("${m.dirLabel}: ") }; append(m.director) }, Modifier.padding(top = 8.dp), q(13, MidText))
        m.tmdb?.let { PendingRequest.byTmdb[it] }?.let { RequestInfo(it) }
    }

@Composable
private fun Buttons(st: DetailState, m: DModel, h: HapticFeedback, flash: (ImageVector, String) -> Unit) {
    Column(Modifier.atMost(536.dp).padding(horizontal = 28.dp).padding(top = 20.dp), Arrangement.spacedBy(10.dp)) {
        // Play, then Download (or Request), each the full width
        PlayButton(st, m, h, flash)
        // always there from the start: greyed out ("Cannot Download") when there is nothing to download
        // (not in the library, a show with no episodes, or offline with no copy yet)
        if (st.show) {
            val nu = st.next ?: st.first
            if (nu != null) WideDownload(nu.id, "Download " + epCode(nu), item = nu)
            // the episodes are still loading: the button is in place, and takes taps once it knows which one
            else WideDownload(null, "Download", blocked = !m.inLib || st.nextLoaded)
        } else WideDownload(if (m.inLib) m.jf else null, "Download", blocked = !m.inLib, item = st.item)
    }
}

@Composable
private fun Title(t: String) = Txt(t, q(30, Pink, shadow = Shadow(Color.Black, Offset(0f, 2f), 10f)), Modifier.padding(top = 16.dp).heavy(1.9f))

/** year, length, rating, score and the kind, all on the left */
@Composable
private fun Facts(m: DModel, show: Boolean) = FlowRow(Modifier.padding(top = 8.dp), Arrangement.spacedBy(10.dp), Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
    if (m.year != null) Txt(m.year, q(14, MidText))
    if (!m.runtime.isNullOrEmpty()) Txt(if (show) m.runtime else m.runtime.toIntOrNull()?.let(::runtimeText) ?: m.runtime, q(14, MidText))
    if (!m.age.isNullOrEmpty()) Txt(m.age, q(12, MidText), Modifier.border(1.dp, hex(0x4A4A50), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
    if (m.score != null && m.score > 0) Txt("★ " + "%.1f".format(Locale.getDefault(), m.score), q(14, Pink))
    Row(Modifier.background(Color.White.copy(alpha = 0.1f), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
        Icon(if (show) "tv" else "reel", 14, hex(0xF2F2F2))
        Txt(if (show) "TV SHOW" else "MOVIE", TextStyle(hex(0xF2F2F2), 11.sp, FontWeight.Bold, letterSpacing = 0.9.sp))
    }
}

@Composable
private fun PlayButton(st: DetailState, m: DModel, h: HapticFeedback, flash: (ImageVector, String) -> Unit) {
    if (m.inLib && m.jf != null) {
        if (st.show) { val nu = st.next ?: st.first; Btn(playLabel(nu), icon = "play", kind = BtnKind.primary, disabled = nu == null) { if (nu != null) Nav.play = PlayRequest(nu.id) } }
        else Btn(if (st.waiting) "Wait for download" else if (m.pct > 0) "Resume" else "Play", icon = "play", kind = BtnKind.primary) { Nav.play = PlayRequest(m.jf) }
    } else if (!st.show && m.canPlayNow == true && m.tmdb != null) Btn(if (st.waiting) "Wait for download" else "Play now", icon = "play", kind = BtnKind.primary) { Nav.play = PlayRequest(tmdb = m.tmdb) }
    else {
        val asked = st.asked || m.status in 2..4
        Btn(if (asked) "Requested" else "Request", icon = "cloudDown", kind = BtnKind.primary, busy = st.asking, disabled = asked || m.hasSeerr == false || m.tmdb == null) {
            val n = m.tmdb?.toIntOrNull() ?: return@Btn
            App.main {
                st.asking = true; st.problem = ""
                try {
                    val ok = Plugin.request(if (st.show) "tv" else "movie", n) || isAdmin
                    st.asked = true
                    h.performHapticFeedback(if (ok) HapticFeedbackType.Confirm else HapticFeedbackType.Reject)
                    if (ok) flash(Icons.Rounded.CheckCircle, if (st.show) "Series will begin downloading" else "Movie will begin downloading")
                    else flash(Icons.Rounded.HourglassTop, "An Administrator will need to manually approve your request")
                } catch (e: Exception) { st.problem = if (e is java.io.IOException) "The server can’t be reached" else e.message ?: "Something went wrong"; h.performHapticFeedback(HapticFeedbackType.Reject) }
                st.asking = false
            }
        }
    }
}

/** a film's fit on one row; a show's (season, favourite, share, watch party, edit, delete) take two rows of three */
@Composable
private fun Actions(st: DetailState, m: DModel, h: HapticFeedback, flash: (ImageVector, String) -> Unit) {
    fun soon(what: String) { h.performHapticFeedback(HapticFeedbackType.ContextClick); flash(Icons.Rounded.AutoAwesome, "$what is coming soon") }
    val acts = buildList<@Composable (Modifier) -> Unit> {
        if (st.show && m.inLib) add { SeasonDownloadAction(st, it) }
        if (m.inLib && m.jf != null) add {
            val fav = st.fav ?: m.fav
            IconAction(if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Favourite", it, if (fav) Pink else hex(0xE6E6E6)) {
                st.fav = !fav
                App.main { if (!Api.setFavourite(m.jf, !fav) && st.fav == !fav) st.fav = fav }
            }
        }
        add { IconAction(Icons.Rounded.IosShare, "Share", it) { soon("Sharing") } }
        add { IconAction(Icons.Rounded.PeopleOutline, "Watch Party", it) { soon("Watch parties") } }
        if (isAdmin && m.inLib) {
            if (m.jf != null) add { IconAction(Icons.Rounded.Edit, "Edit", it) { if (Net.online) Editor.target = m.jf else flash(Icons.Rounded.WifiOff, "Come back online to edit") } }
            if (m.canDelete) add { IconAction(Icons.Rounded.DeleteOutline, if (st.deleting) "Deleting…" else "Delete", it, Danger) { if (!st.deleting) askDelete(st, m) } }
        }
    }
    val cols = if (st.show) minOf(3, acts.size) else acts.size
    Column(Modifier.padding(top = 12.dp), Arrangement.spacedBy(14.dp)) {
        for (row in acts.chunked(cols)) Row(Modifier.fillMaxWidth()) { row.forEach { it(Modifier.weight(1f)) }; repeat(cols - row.size) { Spacer(Modifier.weight(1f)) } }
    }
}

private fun askDelete(st: DetailState, m: DModel) = Confirm.ask(ConfirmRequest("Delete “${m.title}”?",
    "This removes ${if (st.show) "the show and all its episodes" else "the movie"} and its files for everyone, stops any download, and stops anyone who is watching it right now.", "Delete") {
    val jf = m.jf ?: return@ConfirmRequest
    st.deleting = true; st.problem = ""
    try { Plugin.deleteItem(jf); Mem.clear(); if (Nav.path.lastOrNull() == st.route) Nav.back() } catch (e: Exception) { st.problem = if (e is java.io.IOException) "The server can’t be reached" else e.message ?: "Something went wrong" }
    st.deleting = false
})

/** A full-width download button: the words, and the download's progress as a bar along its bottom edge. */
@Composable
fun WideDownload(id: String?, label: String, blocked: Boolean = false, item: Item? = null) {
    val e = dlEntry(id).value
    val ctx = LocalContext.current; val h = LocalHapticFeedback.current
    val base = Modifier.fillMaxWidth().clip(CircleShape)
    // nothing to download: a greyed-out button that says so; offline, only a download already made is shown
    if (blocked || (e == null && id != null && !Net.online)) return Row(base.background(SurfaceHi.copy(alpha = 0.5f)).heightIn(min = 44.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        val c = hex(0xF2F2F2, 0.4f); Sym(Icons.Rounded.HighlightOff, 20, c); Txt("Cannot Download", q(16, c), lines = 1)
    }
    val c = if (e?.state == DLState.failed) Danger else hex(0xF2F2F2)
    val live = id?.let { VideoDownloads.live(it) }
    Row(Modifier.tap {
        when (e?.state) {
            null -> if (id != null) { DownloadWork.askNotices(ctx); h.performHapticFeedback(HapticFeedbackType.ContextClick); if (item != null) VideoDownloads.start(item) else VideoDownloads.start(id) } // (null: the episode isn't known yet)
            DLState.failed -> VideoDownloads.retry(e.id)
            else -> askRemove(e)
        }
    }.then(base).background(SurfaceHi).drawWithContent {
        drawContent()
        if (e?.going == true && live != null) { val t = 3.dp.toPx(); drawRect(Pink, Offset(0f, size.height - t), Size(size.width * maxOf(0.02f, live.progress), t)) }
    }.heightIn(min = 44.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        Sym(when (e?.state) { DLState.done -> Icons.Rounded.CheckCircleOutline; DLState.failed -> Icons.Rounded.Refresh; else -> Icons.Rounded.VerticalAlignBottom }, 20, c)
        WideText(e, live, label, c)
    }
}

/** by itself: it changes with every percent */
@Composable
private fun WideText(e: DLItem?, live: VideoDownloads.Live?, label: String, c: Color) {
    val t by remember(e, live, label) { derivedStateOf {
        when (e?.state) {
            null -> label
            DLState.queued -> if (wifiWait) "Waiting for Wi-Fi" else "Preparing…"
            DLState.downloading -> if (wifiWait) "Waiting for Wi-Fi" else if (live == null || live.bytes == 0L) "Starting…" else "Downloading ${live.percent}%"
            DLState.failed -> "Download failed, try again"
            DLState.done -> "Downloaded"
        }
    } }
    Txt(t, q(16, c).copy(fontFeatureSettings = "tnum"), lines = 1)
}

/** One of the quiet actions under the divider: an icon with its word under it, no background. */
@Composable
fun IconAction(icon: ImageVector, label: String, modifier: Modifier = Modifier, tint: Color = hex(0xE6E6E6), action: () -> Unit) =
    Column(modifier.tap(action = action).padding(vertical = 6.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        Box(Modifier.height(24.dp), Alignment.Center) { Sym(icon, 23, tint) }
        Txt(label, q(11, tint), lines = 1)
    }

/** "Download Season": every episode of the season that is up next (or the first), as one of the quiet actions. */
@Composable
private fun SeasonDownloadAction(st: DetailState, modifier: Modifier) {
    val ids = st.seasonIds
    val h = LocalHapticFeedback.current; val ctx = LocalContext.current
    val have by remember(ids) { derivedStateOf { ids.count { VideoDownloads.items[it] != null } } }
    val done by remember(ids) { derivedStateOf { ids.count { VideoDownloads.items[it]?.done == true } } }
    val all = ids.isNotEmpty() && have == ids.size; val finished = all && done == ids.size
    val c = if (finished) Pink else hex(0xE6E6E6)
    val name = st.seasonName.ifEmpty { "Season" }
    Column(modifier.graphicsLayer { alpha = if (ids.isEmpty()) 0.4f else 1f }.tap(ids.isNotEmpty()) {
        if (finished) Confirm.ask(ConfirmRequest("Remove this season's downloads?", "", "Remove ${ids.size} episodes") { ids.forEach(VideoDownloads::remove) })
        else { DownloadWork.askNotices(ctx); h.performHapticFeedback(HapticFeedbackType.ContextClick); VideoDownloads.startAll(ids) }
    }.called("Download $name").padding(vertical = 6.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        Box(Modifier.height(24.dp), Alignment.Center) {
            Sym(if (finished) Icons.Rounded.CheckCircleOutline else Icons.Rounded.VerticalAlignBottom, 23, c)
            if (all && !finished) Box(Modifier.align(Alignment.BottomCenter).graphicsLayer { translationY = 5.dp.toPx() }.size(22.dp, 2.5.dp).progressLine(Color.White.copy(alpha = 0.2f), Pink) { done.toFloat() / ids.size })
        }
        Txt(if (all && !finished) "$done of ${ids.size}" else name, q(11, c), lines = 1)
    }
}

/** A long description: ten lines, then "...more" to show the rest. */
@Composable
fun MoreText(text: String, modifier: Modifier = Modifier, lines: Int = 10) {
    var open by rememberSaveable(text) { mutableStateOf(false) }
    var cut by remember(text) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().animateContentSize(tween(250)), Arrangement.spacedBy(4.dp)) {
        BasicText(text, style = q(15, hex(0xD4D4D4)).copy(lineHeight = 19.5.sp), maxLines = if (open) Int.MAX_VALUE else lines, overflow = TextOverflow.Ellipsis, onTextLayout = { if (!open) cut = it.hasVisualOverflow })
        if (cut && !open) Txt("...more", q(15, Pink), Modifier.tap { open = true }.padding(vertical = 8.dp).heavy(0.4f))
    }
}

/** The shape of a title's page while it loads. `seed`: the tile's name and poster, when the page was opened from one: shown at once, in their places. */
@Composable
private fun DetailSkeleton(seed: Nav.Seed?) = Column {
    val hero = Modifier.padding(top = 12.dp).fillMaxWidth().aspectRatio(16f / 9)
    // the poster as the page's header will show it: its colours blurred behind, the poster in the middle
    Beside({ if (seed != null) Box(Modifier.padding(horizontal = 28.dp)) { Title(seed.title) } }) { if (seed?.img != null) Box(hero.then(it).clipToBounds()) { SoftPic(seed.img); Pic_(seed.img, Modifier.fillMaxSize().padding(vertical = 14.dp), 6.dp, fit = true) } else Skeleton(hero.then(it), 0.dp) }
    val beside = LocalWide.current == Wide.expanded
    Column(Modifier.atMost(TEXT + 56.dp).padding(horizontal = 28.dp)) {
        if (seed != null) { if (!beside) Title(seed.title) } else Skeleton(Modifier.padding(top = 18.dp).size(240.dp, 30.dp), 8.dp)
        Skeleton(Modifier.padding(top = 12.dp).size(200.dp, 14.dp), 5.dp)
        Skeleton(Modifier.padding(top = 10.dp).size(150.dp, 12.dp), 5.dp)
        Skeleton(Modifier.padding(top = 22.dp).fillMaxWidth().height(44.dp), 22.dp)
        Skeleton(Modifier.padding(top = 10.dp).fillMaxWidth().height(44.dp), 22.dp)
        Row(Modifier.padding(top = 30.dp).fillMaxWidth(), Arrangement.SpaceAround) { repeat(4) { Skeleton(Modifier.size(40.dp), 10.dp) } }
        Column(Modifier.padding(top = 24.dp), Arrangement.spacedBy(8.dp)) { repeat(4) { i -> Skeleton((if (i == 3) Modifier.width(180.dp) else Modifier.fillMaxWidth()).height(13.dp), 5.dp) } }
    }
}

@Composable
private fun CastCard(c: CastPerson) = Column(Modifier.width(92.dp).padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    if (c.img != null) Pic_(c.img, Modifier.size(64.dp), 32.dp) else Box(Modifier.size(64.dp).background(SurfaceHi, CircleShape), Alignment.Center) { Txt(c.name.take(1), q(26, Pink)) }
    Txt(c.name, q(12, hex(0xD4D4D4), TextAlign.Center), Modifier.padding(top = 10.dp), 2)
    if (!c.role.isNullOrEmpty()) Txt(c.role, q(11, DimText, TextAlign.Center), lines = 1)
}

/** on a title opened from a pending request: who asked for it, which seasons, when */
@Composable
private fun RequestInfo(r: PendingRequest) = Column(Modifier.padding(top = 18.dp).fillMaxWidth().background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(12.dp)).padding(14.dp), Arrangement.spacedBy(6.dp)) {
    val s = r.seasons ?: emptyList()
    Txt("Pending request", q(13, Pink))
    InfoRow(Icons.Rounded.PersonOutline, "Requested by", r.requestedBy ?: "Someone")
    if (r.type == "tv") InfoRow(Icons.Rounded.FilterNone, if (s.size == 1) "Season" else "Seasons", if (s.isEmpty()) "All" else s.joinToString(", "))
    if (r.is4k == true) InfoRow(Icons.Rounded.HighQuality, "Quality", "4K")
    isoDate(r.created)?.let { InfoRow(Icons.Rounded.Schedule, "Asked", DateUtils.getRelativeTimeSpanString(it.toEpochMilli(), System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()) }
}
@Composable
private fun InfoRow(icon: ImageVector, k: String, v: String) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    Box(Modifier.width(18.dp), Alignment.Center) { Sym(icon, 15, DimText) }
    Txt(k, q(14, DimText)); Txt(v, q(14, hex(0xD4D4D4), TextAlign.End), Modifier.weight(1f))
}

// MARK: - Seasons and episodes

private fun LazyListScope.seasons(st: DetailState, m: DModel, across: Int) {
    if (st.seasons.isEmpty()) {
        if (st.noSeasons && m.inLib) item(key = "noseasons") { Box(Modifier.padding(horizontal = 12.dp)) { Note("No seasons in the library yet.") } }
        return
    }
    item(key = "seasons") { SeasonPicker(st) }
    if (st.epsLoading) item(key = "epload") { Column(Modifier.padding(horizontal = 28.dp), Arrangement.spacedBy(12.dp)) { repeat(3) { Skeleton(Modifier.fillMaxWidth().height(84.dp)) } } }
    else if (st.epsError != null) item(key = "eperr") { Box(Modifier.padding(horizontal = 12.dp)) { Note(st.epsError ?: "", error = true) } }
    else if (st.eps.isEmpty()) item(key = "noeps") { Box(Modifier.padding(horizontal = 12.dp)) { Note("No episodes listed.") } }
    else items(st.eps.chunked(across), key = { "ep-" + it.first().id }, contentType = { "ep" }) { r -> SideBySide(r, across, { it.id }) { EpisodeRow(it, m.inLib) } }
}

@Composable
private fun SeasonPicker(st: DetailState) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.padding(horizontal = 28.dp).padding(top = 26.dp, bottom = 12.dp)) {
        Row(Modifier.tap { open = true }.background(SurfaceHi, CircleShape).height(40.dp).padding(start = 16.dp, end = 10.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Txt(st.seasons.getOrNull(st.season)?.name ?: "", q(15, Pink), Modifier.weight(1f, false), 1); Icon("chevronDown", 20, Pink)
        }
        Menu(open, { open = false }) { st.seasons.forEachIndexed { i, s -> MenuItem(s.name, checked = i == st.season) { open = false; st.picked = i } } }
    }
}

/** grey, for something that is not on the server */
private fun Modifier.greyed(): Modifier = drawWithContent {
    drawIntoCanvas { c -> c.saveLayer(Rect(0f, 0f, size.width, size.height), Paint().apply { alpha = 0.45f; colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) }); drawContent(); c.restore() }
}

@Composable
private fun EpisodeRow(ep: Ep, download: Boolean) = Column(Modifier.padding(horizontal = 20.dp).padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 16.dp)) {
    val on = ep.jf != null
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).tap(on, label = if (on) "Play" else "Not on the server") { Nav.play = PlayRequest(ep.jf) }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Box(Modifier.size(128.dp, 72.dp).clip(RoundedCornerShape(8.dp)).background(hex(0x18181C)), Alignment.Center) {
                // not on the server: the still in grey, with a "can't play" mark where the play button would be
                if (ep.img != null) Pic_(ep.img, Modifier.fillMaxSize().then(if (on) Modifier else Modifier.greyed()), 0.dp)
                Box(Modifier.size(34.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape), Alignment.Center) { if (on) Icon("play", 22) else Sym(Icons.Rounded.Block, 20, hex(0xB0B0B6)) }
                // the part already watched, along the still's bottom edge
                if (ep.pct > 0) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp).progressLine(Color.Black.copy(alpha = 0.5f), Pink, round = false) { (ep.pct / 100).toFloat() })
            }
            Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                Txt((ep.n?.let { "$it. " } ?: "") + ep.name, q(15, if (on) hex(0xE6E6E6) else hex(0x7A7A80)), lines = 2)
                if (ep.min != null && ep.min > 0) Txt(runtimeText(ep.min), q(12, DimText))
                if (download && ep.jf != null) DownloadStatus(ep.jf)
            }
        }
        if (download && ep.jf != null) Column(verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            DownloadButton(ep.jf, 34.dp, ep.item)
            if (isAdmin && Net.online) Box(Modifier.tap { Editor.target = ep.jf }.called("Edit episode").size(40.dp), Alignment.Center) { Sym(Icons.Rounded.Edit, 18, MidText) }
        }
    }
    // the description under the still
    if (!ep.overview.isNullOrEmpty()) Txt(ep.overview, q(13, DimText).copy(lineHeight = 15.5.sp), Modifier.padding(top = 8.dp), 4)
}

/** what the phone's own text size makes a row of fixed height need */
@Composable
fun fontScale(): Float = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceIn(1f, 1.6f)
