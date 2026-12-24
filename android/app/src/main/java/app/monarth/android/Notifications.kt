package app.monarth.android

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.HighlightOff
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.io.IOException
import java.time.OffsetDateTime
import java.util.UUID

// MARK: - Notifications (the bell in the top bar)

/** One line in the notifications panel. */
class BellItem(val id: String, val kind: Kind, val title: String, val sub: String, /** ms */ val date: Long, val img: String? = null, val route: Route? = null) {
    enum class Kind { added, jobDone, jobFailed, running, approved, declined, available, info }
}

/** What the bell shows. Admins: requests waiting for approval, titles newly added to the library, and the server's jobs.
 *  Everyone: what the plugin's /JellyUI/Notifications says (their requests approved, declined or ready), once it has it. */
object Notes {
    var items by mutableStateOf<List<BellItem>>(emptyList()); private set
    var pending by mutableStateOf<List<PendingRequest>>(emptyList()); private set
    var loaded by mutableStateOf(false); private set
    /** the panel is showing (drawn by the app over every tab) */
    var open by mutableStateOf(false)
    var closing by mutableIntStateOf(0); private set

    fun show() { open = true }
    /** asks the panel to slide away from wherever it is (the layer animates it, then takes it off) */
    fun hide() { closing++ }

    private var lastSeen by mutableLongStateOf(Prefs.long("notesSeen"))
    /** requests waiting for approval that were already on screen when the panel was last open */
    private var seenRequests by mutableStateOf(Prefs.strings("notesSeenReqs").mapNotNull { it.toIntOrNull() }.toSet())
    /** answered here: a list asked for just before the answer must not bring them back */
    private val answered = mutableSetOf<Int>()
    private var loadedAt = 0L

    /** the red count on the bell: only what is new since the panel was last opened (requests not seen yet, and new lines;
     *  a job that simply finished is listed but not counted: some run every day) */
    val unread: Int get() = pending.count { isNew(it) } + items.count { isNew(it) }
    fun isNew(n: BellItem) = n.date > lastSeen && n.kind != BellItem.Kind.jobDone && n.kind != BellItem.Kind.running
    fun isNew(r: PendingRequest) = r.id !in seenRequests

    fun markSeen() {
        lastSeen = System.currentTimeMillis(); Prefs.set("notesSeen", lastSeen)
        seenRequests = pending.map { it.id }.toSet(); Prefs.set("notesSeenReqs", seenRequests.toList())
    }
    fun drop(id: Int) { answered += id; pending = pending.filter { it.id != id } }
    /** forget the last account's (on sign out) */
    fun clear() { items = emptyList(); pending = emptyList(); loaded = false; open = false; loadedAt = 0; answered.clear() }

    @Serializable private data class Line(val id: String? = null, val kind: String? = null, val title: String? = null, val body: String? = null, val date: String? = null, val poster: String? = null, val itemId: String? = null, val mediaType: String? = null)
    @Serializable private data class Feed(val items: List<Line>? = null)
    @Serializable private data class Result(val status: String? = null, val endTimeUtc: String? = null, val errorMessage: String? = null)
    @Serializable private data class Job(val id: String? = null, val name: String? = null, val state: String? = null, val currentProgressPercentage: Double? = null, val lastExecutionResult: Result? = null)

    /** when a tab is opened: asked again unless it was only just asked */
    suspend fun loadSoon() { if (System.currentTimeMillis() - loadedAt > 10_000) load() }

    suspend fun load() = coroutineScope {
        loadedAt = System.currentTimeMillis()
        val who = Session.userId
        // asked of the server each time, not only remembered from sign-in
        attempt { parseJson(Api.request("/Users/Me", quiet = true)) }?.get("Policy")?.get("IsAdministrator")?.bool?.let { Prefs.set("admin", it) }
        val admin = Prefs.bool("admin")
        val feedJob = async { attempt { Api.get<Feed>("/JellyUI/Notifications", quiet = true) }?.items ?: emptyList() }
        val reqsJob = async { if (admin) Plugin.requests() else null }
        val addedJob = async { if (admin) attempt { Api.items(mapOf("IncludeItemTypes" to "Movie,Episode", "Recursive" to true, "SortBy" to "DateCreated", "SortOrder" to "Descending", "Limit" to 40, "Fields" to "DateCreated")) } else null }
        val jobsJob = async { if (admin) attempt { Api.get<List<Job>>("/ScheduledTasks", mapOf("isHidden" to false), quiet = true) } else null }
        val out = mutableListOf<BellItem>()
        val now = System.currentTimeMillis()
        val feed = feedJob.await()

        // the plugin's own feed (each user's requests: approved, declined, now available)
        for (n in feed) {
            val kind = when (n.kind) {
                "approved" -> BellItem.Kind.approved; "declined" -> BellItem.Kind.declined; "available" -> BellItem.Kind.available; "added" -> BellItem.Kind.added
                else -> BellItem.Kind.info // "failed" (couldn't be sent for download) and anything newer: a plain notification
            }
            out += BellItem("f" + (n.id ?: UUID.randomUUID()), kind, n.title ?: "", n.body ?: "", date(n.date) ?: now, Pic.tmdb(n.poster, "w185"), n.itemId?.let { if (n.mediaType == "tv") Route.Show(it) else Route.Movie(it) })
        }
        // a film the feed already says is ready to watch is not listed again as newly added
        val ready = feed.filter { it.kind == "available" }.mapNotNull { it.itemId?.let(::plain) }.toSet()

        // requests waiting for an admin's answer
        val r = reqsJob.await()
        val waiting = if (r?.can == true) (r.items ?: emptyList()).filter { it.id !in answered }.distinctBy { it.id } else emptyList()

        // newly in the library: films one by one, episodes gathered per show and day
        val byShow = LinkedHashMap<String, MutableList<Item>>()
        for (it in addedJob.await() ?: emptyList()) {
            val d = date(it.dateCreated) ?: continue
            if (d <= now - 7 * DAY) continue
            if (it.type == "Episode" && it.seriesId != null) byShow.getOrPut(it.seriesId + d / DAY) { mutableListOf() } += it
            else if (plain(it.id) !in ready) out += BellItem("a" + it.id, BellItem.Kind.added, it.title, "Added to Movies", d, Pic.poster(it, 180), Route.Movie(it.id))
        }
        for ((key, eps) in byShow) {
            val first = eps.first(); val s = first.seriesId ?: continue; val d = date(first.dateCreated) ?: continue
            val codes = eps.reversed().mapNotNull { e -> e.indexNumber?.let { "S${e.parentIndexNumber ?: 1}E$it" } }.joinToString(", ")
            out += BellItem("e$key", BellItem.Kind.added, first.seriesName ?: "New episodes", (if (eps.size == 1) "New episode" else "${eps.size} new episodes") + if (codes.isEmpty()) "" else " · $codes",
                d, Api.keyed("/Items/$s/Images/Primary", mapOf("fillHeight" to 180)), Route.Show(s))
        }

        // the server's jobs: running now, or finished in the last two days
        for (t in jobsJob.await() ?: emptyList()) {
            val name = t.name ?: "Task"
            val res = t.lastExecutionResult; val d = date(res?.endTimeUtc)
            if (t.state == "Running") out += BellItem("r" + (t.id ?: name), BellItem.Kind.running, name, "Running" + (t.currentProgressPercentage?.let { " · ${it.toInt()}%" } ?: ""), now)
            else if (res != null && d != null && d > now - 2 * DAY) {
                val ok = res.status == "Completed"
                out += BellItem("j" + (t.id ?: name) + d / DAY, if (ok) BellItem.Kind.jobDone else BellItem.Kind.jobFailed, name, if (ok) "Finished" else (res.status ?: "Failed") + (res.errorMessage?.let { " · $it" } ?: ""), d)
            }
        }

        if (Session.userId != who) return@coroutineScope // signed out meanwhile: another account's
        pending = waiting
        PendingRequest.byTmdb += waiting.mapNotNull { p -> p.tmdbId?.let { it to p } }
        // (the list needs each id once)
        items = out.sortedByDescending { it.date }.distinctBy { it.id }
        loaded = true
    }

    private const val DAY = 86_400_000L
    private fun plain(id: String) = id.replace("-", "").lowercase()
    private val zone = Regex("(Z|[+-]\\d\\d:?\\d\\d)$", RegexOption.IGNORE_CASE)
    /** the server's dates, in ms; one that says no zone is UTC */
    fun date(s: String?): Long? = if (s.isNullOrEmpty()) null else runCatching { OffsetDateTime.parse(if (zone.containsMatchIn(s)) s else s + "Z").toInstant().toEpochMilli() }.getOrNull()
    fun ago(d: Long): String { val s = (System.currentTimeMillis() - d).coerceAtLeast(0) / 1000; return when { s < 60 -> "now"; s < 3600 -> "${s / 60}m"; s < 86400 -> "${s / 3600}h"; else -> "${s / 86400}d" } }
}

private val NewRed = hex(0xE0404A)

/** The bell: a red count when there is something new. */
@Composable
fun BellButton() {
    val n = Notes.unread
    // something new: the bell fills and gives a short shake each time the count goes up
    val shake = remember { Animatable(0f) }
    var last by remember { mutableIntStateOf(n) }
    LaunchedEffect(n) {
        val more = n > last; last = n
        if (more) shake.animateTo(0f, keyframes { durationMillis = 800; 0f at 0; 16f at 110; -14f at 260; 11f at 400; -7f at 540; 3f at 670; 0f at 800 })
    }
    Box(Modifier.tap { Notes.show() }.semantics { contentDescription = if (n > 0) "Notifications, $n new" else "Notifications" }.size(40.dp), Alignment.Center) {
        AnimatedContent(n > 0, Modifier.graphicsLayer { rotationZ = shake.value; transformOrigin = TransformOrigin(0.5f, 0.1f) }, label = "bell",
            transitionSpec = { fadeIn(tween(180)) + scaleIn(tween(180), 0.7f) togetherWith fadeOut(tween(140)) + scaleOut(tween(140), 0.7f) }) { on -> Sym(if (on) Icons.Rounded.Notifications else Icons.Rounded.NotificationsNone, 24, Pink) }
        if (n > 0) Box(Modifier.align(Alignment.TopEnd).offset((-2).dp, 4.dp).sizeIn(minWidth = 16.dp, minHeight = 16.dp).background(NewRed, CircleShape).padding(horizontal = 4.dp), Alignment.Center) {
            Txt(if (n > 9) "9+" else "$n", TextStyle(Color.White, 10.sp, FontWeight.Bold, lineHeight = 12.sp))
        }
    }
}

/** The panel over the whole app. It also does the bell's asking: when the app opens and a tab is chosen, then every minute while
 *  the app is in front (each tab has its own bell, and one of them asking is enough). */
@Composable
fun NotificationsLayer() {
    LaunchedEffect(Nav.tab) {
        while (true) {
            Notes.loadSoon()
            delay(60_000)
            Front.wait() // music keeps the app running in the background: nothing is asked there
        }
    }
    if (Notes.open) Sheet("Notifications", gone = { Notes.markSeen(); Notes.open = false }, place = SheetPlace.side) { c ->
        val first = remember { Notes.closing }
        LaunchedEffect(Notes.closing) { if (Notes.closing != first) c.close() }
        NotificationsPanel()
    }
}

/** The list the bell opens. */
@Composable
private fun NotificationsPanel() {
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    var busy by remember { mutableStateOf<Int?>(null) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { Notes.load() }

    // the list takes the finger, so the panel's own drag never sees a swipe down: pulling the list down from its top and letting
    // go closes the panel instead
    val pull = remember { Animatable(0f) }
    val far = with(LocalDensity.current) { 60.dp.toPx() }
    val conn = remember {
        object : NestedScrollConnection {
            var raw = 0f
            fun to(v: Float) { raw = v.coerceAtLeast(0f); val at = raw * 0.55f; scope.launch { pull.snapTo(at) } }
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || raw <= 0f || available.y >= 0f) return Offset.Zero
                val use = maxOf(available.y, -raw); to(raw + use); return Offset(0f, use)
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
                to(raw + available.y); return Offset(0f, available.y)
            }
            override suspend fun onPreFling(available: Velocity): Velocity {
                if (raw <= 0f) return Velocity.Zero
                if (raw * 0.55f > far) Notes.hide() else scope.launch { pull.animateTo(0f, spring(1f, 300f)) }
                raw = 0f
                return available
            }
        }
    }

    fun decide(r: PendingRequest, verb: String) { if (busy == null) scope.launch {
        busy = r.id; error = ""
        try { Plugin.decide(r.id, verb); Notes.drop(r.id) } catch (e: Exception) {
            if (e is CancellationException) throw e
            error = "Could not ${if (verb == "approve") "approve" else "deny"} ${r.title}: ${why(e)}"
        }
        busy = null
    } }

    // the title and close button stay put; only the list under them scrolls
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().drawBehind { if (list.canScrollBackward) drawRect(Color.White, Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx()), 0.07f) } // a hairline once the list is under it
            .padding(start = 20.dp, end = 17.dp, top = 19.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt("Notifications", q(26, Pink), Modifier.weight(1f).heavy(0.8f))
            Box(Modifier.tap { Notes.hide() }.semantics { contentDescription = "Close" }.size(40.dp), Alignment.Center) { Box(Modifier.size(34.dp).background(SurfaceHi, CircleShape), Alignment.Center) { Sym(Icons.Rounded.Close, 19, MidText) } }
        }
        LazyColumn(Modifier.fillMaxSize().clipToBounds().nestedScroll(conn).graphicsLayer { translationY = pull.value }, list, PaddingValues(start = 20.dp, end = 20.dp, bottom = 40.dp + Insets.bottom)) {
            if (!Net.online) {
                // nothing can be fetched without a connection
                item(key = "offline") { Empty(Icons.Rounded.WifiOff, "Come back online to view notifications") }
                return@LazyColumn
            }
            items(Notes.pending, { "p${it.id}" }, { "request" }) { r -> RequestRow(r, busy == r.id, Modifier.animateItem()) { decide(r, it) } }
            if (error.isNotEmpty()) item(key = "error") { Txt(error, q(13, Danger), Modifier.padding(vertical = 6.dp)) }
            if (Notes.items.isNotEmpty()) {
                item(key = "gap") { Spacer(Modifier.height(if (Notes.pending.isEmpty()) 6.dp else 16.dp)) } // no heading over the rest
                items(Notes.items, { it.id }, { "note" }) { n -> NoteRow(n, Modifier.animateItem()) }
            } else if (Notes.pending.isEmpty()) item(key = "none") {
                if (Notes.loaded) Empty(Icons.Rounded.NotificationsOff, "You're all caught up") else Box(Modifier.fillMaxWidth().padding(top = 80.dp), Alignment.Center) { Spinner(DimText) }
            }
        }
    }
}

@Composable
private fun Empty(icon: ImageVector, text: String) = Column(Modifier.fillMaxWidth().padding(top = 80.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
    Sym(icon, 32, DimText); Txt(text, q(16, DimText, TextAlign.Center))
}

@Composable
private fun NewDot(modifier: Modifier = Modifier) = Box(modifier.semantics { contentDescription = "New" }.size(8.dp).background(NewRed, CircleShape))

@Composable
private fun RequestRow(r: PendingRequest, busy: Boolean, modifier: Modifier, decide: (String) -> Unit) {
    val tv = r.type == "tv"
    val seasons = if (tv) r.seasons ?: emptyList() else emptyList()
    val meta = (if (tv) "Series" else "Movie") + (if (r.year.isNullOrEmpty()) "" else " · ${r.year}") + (if (seasons.isEmpty()) "" else " · Season" + (if (seasons.size > 1) "s " else " ") + seasons.joinToString(", ")) + if (r.is4k == true) " · 4K" else ""
    val new = Notes.isNew(r)
    val shape = RoundedCornerShape(12.dp)
    // not seen before: a red dot and a thin edge
    Box(modifier.padding(bottom = 8.dp).fillMaxWidth().background(hex(0x151517), shape).then(if (new) Modifier.border(1.dp, Pink.copy(alpha = 0.35f), shape) else Modifier)) {
        Row(Modifier.padding(12.dp), Arrangement.spacedBy(12.dp)) {
            Pic_(Pic.tmdb(r.poster, "w185"), Modifier.size(54.dp, 81.dp), 8.dp)
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                Txt(r.title, q(16, Pink), Modifier.padding(end = 14.dp), 1); Txt(meta, q(12, DimText), lines = 1); Txt("Requested by ${r.requestedBy ?: "someone"}", q(12, DimText), lines = 1)
                Row(Modifier.padding(top = 5.dp).alpha(if (busy) 0.5f else 1f), Arrangement.spacedBy(8.dp)) {
                    Pill(Icons.Rounded.Check, "Approve", Color(70, 180, 110).copy(alpha = 0.25f), hex(0x8FE0AE), !busy) { decide("approve") }
                    Pill(Icons.Rounded.Close, "Deny", Color(224, 64, 64).copy(alpha = 0.2f), hex(0xFF9A9A), !busy) { decide("decline") }
                }
            }
        }
        if (new) NewDot(Modifier.align(Alignment.TopEnd).padding(10.dp))
    }
}

@Composable
private fun Pill(icon: ImageVector, label: String, bg: Color, fg: Color, on: Boolean, action: () -> Unit) =
    Row(Modifier.tap(on, action = action).height(30.dp).background(bg, CircleShape).padding(horizontal = 12.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) { Sym(icon, 15, fg); Txt(label, q(13, fg), lines = 1) }

@Composable
private fun NoteRow(n: BellItem, modifier: Modifier) {
    val (icon, tint) = when (n.kind) {
        BellItem.Kind.added, BellItem.Kind.available -> Icons.Rounded.AutoAwesome to 0x8FE0AEL
        BellItem.Kind.approved -> Icons.Rounded.CheckCircleOutline to 0x8FE0AEL
        BellItem.Kind.declined -> Icons.Rounded.HighlightOff to 0xFF9A9AL
        // the server's jobs: a server, grey when done, amber while running, red when it failed
        BellItem.Kind.jobDone -> Icons.Rounded.Dns to 0x9A9AA0L
        BellItem.Kind.jobFailed -> Icons.Rounded.Dns to 0xFF9A9AL
        BellItem.Kind.running -> Icons.Rounded.Dns to 0xF2C46DL
        BellItem.Kind.info -> Icons.Rounded.NotificationsNone to 0xF8CCCCL
    }
    val new = Notes.isNew(n)
    // a new line stands out from the ones seen before (its colour reaches a little past the words)
    Row(modifier.tap(n.route != null) { n.route?.let { Notes.hide(); Nav.go(it) } }.fillMaxWidth()
        .drawBehind { if (new) { val out = 10.dp.toPx(); drawRoundRect(Pink, Offset(-out, 0f), Size(size.width + out * 2, size.height), CornerRadius(12.dp.toPx()), alpha = 0.07f) } }.padding(vertical = 7.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Box(Modifier.size(44.dp, if (n.img == null) 44.dp else 64.dp).clip(RoundedCornerShape(8.dp)).background(hex(0x18181C)), Alignment.Center) { if (n.img != null) Pic_(n.img, Modifier.fillMaxSize(), 0.dp) else Sym(icon, 20, hex(tint)) }
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) { Txt(n.title, q(15, if (new) Pink else MidText), lines = 1); if (n.sub.isNotEmpty()) Txt(n.sub, q(12, DimText), lines = 2) }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) { Txt(Notes.ago(n.date), q(11, DimText)); if (new) NewDot() }
    }
}

/** what to tell the person when a change failed */
internal fun why(e: Exception): String = when (e) { is ApiError -> e.message; is IOException -> "The server can’t be reached. Check your connection."; else -> e.message ?: "Something went wrong" }
