package app.monarth.android

import android.net.Uri
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.automirrored.rounded.LibraryBooks
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

// MARK: - The server's dashboard (administrators only)

/** The pages under Settings › Server. */
enum class ServerPage(val title: String) { home("Server"), users("Users"), user("User"), libraries("Libraries"), tasks("Tasks"), activity("Activity"), logs("Logs"), log("Log"), monarth("Monarth features") }

private val CARD = hex(0x161618)
private val WORDS = hex(0xECECEC)
private val AMBER = hex(0xE0A04A)

/** The server's admin calls. Nothing they answer is kept on the phone (logs and activity name people and addresses), and a refusal
 *  never signs this account out. */
internal object Admin {
    suspend fun raw(path: String, q: Map<String, Any?> = emptyMap(), method: String = "GET", body: Any? = null): ByteArray =
        try { Api.request(path, q, method, body, quiet = true, keep = false) }
        catch (e: ApiError) { throw if (e.status == 401 || e.status == 403) ApiError(e.status, "The server says this account may not do that.") else e }
    suspend inline fun <reified T> get(path: String, q: Map<String, Any?> = emptyMap()): T { val d = raw(path, q); return withContext(Dispatchers.Default) { decode<T>(d) } }
    suspend fun dict(path: String): JsonElement? = parseJson(raw(path))
    suspend fun post(path: String, q: Map<String, Any?> = emptyMap(), body: Any? = null) { raw(path, q, "POST", body) }
    suspend fun delete(path: String) { raw(path, method = "DELETE") }

    @Serializable class Info(val serverName: String? = null, val version: String? = null, val hasPendingRestart: Boolean? = null)
    @Serializable class Counts(val movieCount: Int? = null, val seriesCount: Int? = null, val episodeCount: Int? = null, val songCount: Int? = null)
    @Serializable data class Play(val positionTicks: Long? = null, val isPaused: Boolean? = null, val playMethod: String? = null)
    @Serializable data class Trans(val videoCodec: String? = null, val bitrate: Long? = null, val height: Int? = null, val isVideoDirect: Boolean? = null, val transcodeReasons: List<String>? = null, val audioCodec: String? = null)
    @Serializable data class Watching(val id: String = "", val userName: String? = null, val client: String? = null, val deviceName: String? = null, val supportsRemoteControl: Boolean? = null, val deviceId: String? = null,
        val applicationVersion: String? = null, val remoteEndPoint: String? = null, val playState: Play? = null, val nowPlayingItem: Item? = null, val transcodingInfo: Trans? = null) {
        val mine: Boolean get() = deviceId == Session.deviceId
        /** this phone's keeps one name, so its open page isn't lost when the server first lists it */
        val key: String get() = if (mine) "mine" else id
    }
    @Serializable class Policy(val isAdministrator: Boolean? = null, val isDisabled: Boolean? = null)
    @Serializable class User(val id: String = "", val name: String? = null, val lastActivityDate: String? = null, val policy: Policy? = null)
    @Serializable class Folder(val name: String? = null, val collectionType: String? = null, val locations: List<String>? = null, val itemId: String? = null, val refreshProgress: Double? = null, val refreshStatus: String? = null) { val scanning: Boolean get() = refreshStatus == "Active" }
    @Serializable class Result(val status: String? = null, val endTimeUtc: String? = null)
    @Serializable class Task(val id: String = "", val name: String? = null, val state: String? = null, val currentProgressPercentage: Double? = null, val category: String? = null, val lastExecutionResult: Result? = null) { val on: Boolean get() = state != null && state != "Idle" }
    @Serializable class Event(val id: Long = 0, val name: String? = null, val shortOverview: String? = null, val date: String? = null, val severity: String? = null)
    @Serializable class Events(val items: List<Event>? = null, val totalRecordCount: Int? = null)
    @Serializable class LogFile(val name: String = "", val dateModified: String? = null, val size: Long? = null)
    /** the Monarth plugin's own answer (missing until the server has it) */
    @Serializable class Drive(val name: String? = null, val free: Long? = null, val total: Long? = null)
    @Serializable class Health(val cpu: Double? = null, val memoryUsed: Long? = null, val memoryTotal: Long? = null, val disks: List<Drive>? = null)

    fun ago(s: String?): String {
        val d = Notes.date(s) ?: return "Never"; val now = System.currentTimeMillis()
        return if (now - d < 60_000) "Just now" else DateUtils.getRelativeTimeSpanString(d, now, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()
    }
    fun bytes(b: Long): String = Formatter.formatFileSize(App.ctx, b)
    fun clock(t: Double): String { val s = t.coerceAtLeast(0.0).toInt(); return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) else String.format(Locale.US, "%d:%02d", s / 60, s % 60) }
    /** "VideoCodecNotSupported" as "Video codec not supported" */
    fun words(s: String): String = s.replace(Regex("([a-z])([A-Z])"), "$1 $2").lowercase().replaceFirstChar { it.uppercase() }

    /** Who is watching or listening: what the server last said, with this phone's own song taken straight from its player. */
    fun shown(list: List<Watching>, song: Item?, playing: Boolean): List<Watching> {
        val out = list.toMutableList(); val i = out.indexOfFirst { it.mine }
        // a queue only brought back from last time, never started, is not a session: paused counts once the server knows it
        if (song != null && (playing || i >= 0)) {
            var w = if (i >= 0) out[i] else Watching("this-phone", Session.userName, "Monarth", "Android", deviceId = Session.deviceId)
            if (w.nowPlayingItem?.id != song.id) w = w.copy(playState = null, transcodingInfo = null) // what the server said was about the song before
            w = w.copy(nowPlayingItem = song)
            if (i >= 0) out[i] = w else out += w
        } else if (song == null && i >= 0 && out[i].nowPlayingItem?.type == "Audio") out.removeAt(i) // stopped here; the server hasn't noticed yet
        return out.sortedWith(compareBy({ !it.mine }, { it.userName ?: "" }, { it.id }))
    }
}

/** Runs one admin action and says so when it fails. */
private suspend fun tried(failed: String, work: suspend () -> Unit): Boolean =
    try { work(); true } catch (e: CancellationException) { throw e } catch (e: Exception) { Confirm.ask(Notice(failed, why(e))); false }

/** Runs `load`, giving the reason it failed ("" when it worked). */
private suspend fun reason(load: suspend () -> Unit): String = try { load(); "" } catch (e: CancellationException) { throw e } catch (e: Exception) { why(e) }

/** Runs `f` every few seconds while this page is the one on screen. */
@Composable
private fun Every(ms: Long, page: ServerPage, f: suspend () -> Unit) {
    val now by rememberUpdatedState(f)
    LaunchedEffect(Unit) { while (true) { delay(ms); Front.wait(); if (Nav.tab == RootTab.settings && Nav.path.lastOrNull() == Route.Server(page)) attempt { now() } } }
}

@Composable
fun ServerScreen(page: ServerPage, id: String) {
    // the account may have lost its rights since the page was opened
    if (!admin) return Page { item { SettingsTitle(page.title) }; item { Note("Only administrators can open this.") } }
    when (page) {
        ServerPage.home -> ServerHome(); ServerPage.users -> UsersPage(); ServerPage.user -> UserPage(id); ServerPage.libraries -> LibrariesPage(); ServerPage.tasks -> TasksPage()
        ServerPage.activity -> ActivityPage(); ServerPage.logs -> LogsPage(); ServerPage.log -> LogPage(id); ServerPage.monarth -> MonarthPage()
    }
}

/** The frame every Server page shares: its title, its rows, a spinner before the first answer, and the reason when there is none. */
@Composable
private fun Frame(title: String, ready: Boolean, error: String, load: suspend () -> Unit, more: LazyListScope.() -> Unit = {}, content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { load() }
    Page(refresh = load) {
        item(key = "title") { Box(Modifier.limited()) { SettingsTitle(title) } }
        item(key = "body") {
            Column(Modifier.limited().padding(horizontal = 20.dp).padding(top = 18.dp)) {
                if (ready) content()
                else if (error.isNotEmpty()) { Txt(error, q(16, DimText, TextAlign.Center), Modifier.fillMaxWidth().padding(top = 30.dp, bottom = 18.dp)); Btn("Try again") { scope.launch { load() } } }
                else Box(Modifier.fillMaxWidth().padding(top = 40.dp), Alignment.Center) { Spinner(DimText) }
            }
        }
        if (ready) more()
    }
}

@Composable
private fun Tile(icon: ImageVector, tint: Color) = Box(Modifier.size(30.dp).background(Brush.verticalGradient(listOf(lerp(tint, Color.White, 0.16f), tint)), RoundedCornerShape(8.dp)), Alignment.Center) { Sym(icon, 19) }

/** A row that opens another page: words on the left, a smaller line under them, a value and an arrow on the right. */
@Composable
internal fun PageRow(label: String, sub: String? = null, value: String? = null, icon: ImageVector? = null, tint: Color = hex(0x5A5A62), modifier: Modifier = Modifier, action: () -> Unit) =
    Row(Modifier.rowTap(name = label, state = listOfNotNull(value, sub).joinToString(", ").ifEmpty { null }, action = action).then(modifier).fillMaxWidth().heightIn(min = 54.dp).padding(start = 16.dp, end = 12.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Tile(icon, tint); Spacer(Modifier.size(14.dp)) }
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) { Txt(label, q(16, WORDS), lines = 1); if (sub != null) Txt(sub, q(13, DimText), lines = 2) }
        if (value != null) Txt(value, q(15, DimText), Modifier.padding(start = 8.dp), 1)
        Spacer(Modifier.size(8.dp)); Chevron()
    }

@Composable
private fun Line(part: Double, modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f))) { Box(Modifier.fillMaxWidth(part.toFloat().coerceIn(0f, 1f)).fillMaxHeight().background(Pink, CircleShape)) }

// MARK: Overview

@Composable
private fun ServerHome() {
    var info by remember { mutableStateOf<Admin.Info?>(null) }
    var counts by remember { mutableStateOf<Admin.Counts?>(null) }
    var health by remember { mutableStateOf<Admin.Health?>(null) }
    var list by remember { mutableStateOf(emptyList<Admin.Watching>()) }
    var heard by remember { mutableStateOf(0L) }
    var monarth by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var restarting by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    val live = Admin.shown(list, PlayerModel.current, PlayerModel.isPlaying)

    suspend fun look() {
        attempt { Admin.get<List<Admin.Watching>>("/Sessions", mapOf("activeWithinSeconds" to 960)) }?.let { l -> heard = System.currentTimeMillis(); list = l.filter { it.nowPlayingItem != null } }
        health = attempt { Admin.get<Admin.Health>("/JellyUI/Admin/Health") }
    }
    suspend fun load() = coroutineScope {
        val n = async { attempt { Admin.get<Admin.Counts>("/Items/Counts") } }
        val m = async { attempt { Admin.raw("/JellyUI/Admin/Settings") } != null }
        val e = reason { info = Admin.get("/System/Info") }
        error = if (info == null) e else ""
        look()
        n.await()?.let { counts = it }
        monarth = m.await()
    }
    suspend fun restart() {
        if (!tried("Couldn't restart") { Admin.post("/System/Restart") }) return
        restarting = true; note = "Waiting for the server to come back…"
        delay(6000)
        repeat(60) {
            if (attempt { Admin.raw("/System/Info") } != null) { restarting = false; note = "The server is back."; load(); return }
            delay(3000)
        }
        restarting = false; note = "The server hasn't come back yet. It may need a look at the computer it runs on."
    }
    // who is watching, asked again every five seconds
    Every(5000, ServerPage.home) { if (!restarting && info != null) look() }

    Frame("Server", info != null, error, ::load) {
        Head(info, counts, restarting)
        Sessions(live, heard) { look() }
        health?.let { Machine(it) }
        SGroup(inset = 60.dp) {
            row { PageRow("Users", icon = Icons.Rounded.Group, tint = hex(0xB8606C)) { Nav.go(Route.Server(ServerPage.users)) } }
            row { PageRow("Libraries", icon = Icons.AutoMirrored.Rounded.LibraryBooks, tint = hex(0x4F6FC4)) { Nav.go(Route.Server(ServerPage.libraries)) } }
            row { PageRow("Tasks", icon = Icons.Rounded.Schedule, tint = hex(0x3F8F6B)) { Nav.go(Route.Server(ServerPage.tasks)) } }
            row { PageRow("Activity", icon = Icons.AutoMirrored.Rounded.FormatListBulleted, tint = hex(0xC47A45)) { Nav.go(Route.Server(ServerPage.activity)) } }
            row { PageRow("Logs", icon = Icons.Rounded.Description, tint = hex(0x77777F)) { Nav.go(Route.Server(ServerPage.logs)) } }
            if (monarth) row { PageRow("Monarth features", icon = Icons.Rounded.Tune, tint = hex(0xC4475F)) { Nav.go(Route.Server(ServerPage.monarth)) } }
        }
        SGroup(note = note.ifEmpty { "A restart stops everyone's film or song for a minute or two." }) {
            row { ActRow(if (restarting) "Restarting…" else "Restart server", true, restarting) {
                val n = live.map { it.userName ?: it.id }.toSet().size // one person on two devices is one person
                Confirm.ask(ConfirmRequest("Restart the server?", if (n == 0) "Monarth won't work for anyone until it is back, usually in a minute or two." else "${if (n == 1) "1 person is" else "$n people are"} watching or listening now and will be cut off.", "Restart") { restart() })
            } }
        }
    }
}

@Composable
private fun Head(info: Admin.Info?, counts: Admin.Counts?, restarting: Boolean) = Column(Modifier.padding(bottom = 28.dp).fillMaxWidth().background(CARD, RoundedCornerShape(20.dp)).padding(16.dp), Arrangement.spacedBy(14.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(if (restarting) AMBER else hex(0x58B987), CircleShape))
        Txt(info?.serverName ?: "Server", q(20, hex(0xF2F2F2)), Modifier.weight(1f).heavy(0.4f), 1)
        Txt(info?.version ?: "", q(14, DimText))
    }
    if (info?.hasPendingRestart == true && !restarting) Txt("Waiting for a restart to finish an update or a change.", q(14, AMBER))
    if (counts != null) Row {
        for ((name, n) in listOf("Films" to counts.movieCount, "Shows" to counts.seriesCount, "Episodes" to counts.episodeCount, "Songs" to counts.songCount))
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(2.dp)) { Txt(NumberFormat.getIntegerInstance().format(n ?: 0), q(20, Pink), lines = 1); Txt(name, q(13, DimText), lines = 1) }
    }
}

@Composable
private fun Machine(h: Admin.Health) = Column(Modifier.padding(bottom = 28.dp), Arrangement.spacedBy(8.dp)) {
    Txt("Computer", q(14, DimText), Modifier.padding(start = 16.dp).semantics { heading() })
    val all = buildList {
        h.cpu?.let { add(Triple("Processor", "In use", it / 100)) }
        val u = h.memoryUsed; val t = h.memoryTotal
        if (u != null && t != null && t > 0) add(Triple("Memory", "${Admin.bytes(t - u)} free", u.toDouble() / t))
        for (d in h.disks ?: emptyList()) if (d.free != null && d.total != null && d.total > 0) add(Triple(d.name ?: "Disk", "${Admin.bytes(d.free)} free", 1 - d.free.toDouble() / d.total))
    }
    Column(Modifier.fillMaxWidth().background(CARD, RoundedCornerShape(20.dp)).padding(horizontal = 12.dp, vertical = 22.dp), Arrangement.spacedBy(24.dp)) {
        for (two in all.chunked(2)) Row { for (r in two) Ring(r.first, r.second, r.third, Modifier.weight(1f)); if (two.size == 1) Spacer(Modifier.weight(1f)) }
    }
}

/** How full something is, as a circle: pink, then amber from 85% and red from 95%. */
@Composable
private fun Ring(name: String, sub: String, part: Double, modifier: Modifier) {
    val p = part.toFloat().coerceIn(0f, 1f); val ink = if (p >= 0.95f) Danger else if (p >= 0.85f) AMBER else Pink
    val t = animateFloatAsState(p, if (LocalStill.current) snap() else tween(600), label = "ring")
    val pct = "${(p * 100).roundToInt()}%"
    Column(modifier.clearAndSetSemantics { contentDescription = "$name, $pct used, $sub" }, Arrangement.spacedBy(3.dp), Alignment.CenterHorizontally) {
        Box(Modifier.padding(bottom = 8.dp).size(88.dp), Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val w = 9.dp.toPx(); val at = Offset(w / 2, w / 2); val box = Size(size.width - w, size.height - w)
                drawArc(Color.White.copy(alpha = 0.1f), 0f, 360f, false, at, box, style = Stroke(w))
                if (t.value > 0f) drawArc(ink, -90f, 360f * t.value, false, at, box, style = Stroke(w, cap = StrokeCap.Round))
            }
            Txt(pct, q(21, hex(0xF2F2F2)).copy(fontFeatureSettings = "tnum"), lines = 1)
        }
        Txt(name, q(15, WORDS), lines = 1); Txt(sub, q(13, DimText), lines = 1)
    }
}

// MARK: Sessions

private fun local(w: Admin.Watching) = w.mine && PlayerModel.current != null
private fun paused(w: Admin.Watching) = if (local(w)) !PlayerModel.isPlaying else w.playState?.isPaused == true
private fun length(w: Admin.Watching) = if (local(w) && PlayerModel.duration > 0) PlayerModel.duration else w.nowPlayingItem?.seconds ?: 0.0
/** seconds in: this phone's own, or the server's last answer carried on by the clock */
private fun place(w: Admin.Watching, heard: Long): Double {
    if (local(w)) return PlayerModel.now
    val p = (w.playState?.positionTicks ?: 0) / 10_000_000.0
    return if (paused(w)) p else minOf(p + (System.currentTimeMillis() - heard) / 1000.0, length(w))
}
private val Admin.Watching.where: String get() = if (mine) "This phone" else deviceName ?: ""

/** The bar and, if asked, the times: moves on its own every second between the server's answers. */
@Composable
private fun SessionBar(w: Admin.Watching, heard: Long, modifier: Modifier = Modifier, times: Boolean = false) {
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); Front.wait(); tick++ } }
    val at = remember(tick, w, heard) { place(w, heard) }; val all = length(w)
    if (all > 0) Column(modifier, Arrangement.spacedBy(6.dp)) {
        Line(at / all)
        if (times) Row { val s = q(13, DimText).copy(fontFeatureSettings = "tnum"); Txt(Admin.clock(at), s, Modifier.weight(1f)); Txt(Admin.clock(all), s) }
    }
}

@Composable
private fun Sessions(all: List<Admin.Watching>, heard: Long, changed: suspend () -> Unit) {
    var open by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Column(Modifier.padding(bottom = 28.dp), Arrangement.spacedBy(10.dp)) {
        Txt(if (all.isEmpty()) "No Sessions Active" else if (all.size == 1) "1 Session Active" else "${all.size} Sessions Active", q(20, Pink), Modifier.padding(start = 16.dp).semantics { heading() }.heavy(0.4f))
        if (all.isEmpty()) Txt("Nobody is watching or listening.", q(15, DimText), Modifier.padding(start = 16.dp))
        else Box(if (LocalWide.current == Wide.compact) Modifier.requiredWidth(pageWidth()) else Modifier) { // to the screen's edges
            HRow(236.dp, 14.dp, if (LocalWide.current == Wide.compact) 20.dp else 0.dp) { items(all, { it.key }) { w -> SessionTile(w, heard) { open = w.key } } }
        }
    }
    open?.let { k -> SessionSheet(all.firstOrNull { it.key == k }, heard, { open = null }) { scope.launch { changed() } } }
}

@Composable
private fun SessionTile(w: Admin.Watching, heard: Long, action: () -> Unit) {
    val it = w.nowPlayingItem
    Column(Modifier.width(156.dp).tap(action = action).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(3.dp)) {
        Box(Modifier.size(156.dp).clip(RoundedCornerShape(14.dp)).background(hex(0x26262B))) {
            if (it != null) Pic_(Pic.poster(it, 480), Modifier.fillMaxSize(), 0.dp)
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(46.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f)))))
            SessionBar(w, heard, Modifier.align(Alignment.BottomCenter).padding(10.dp))
            if (paused(w)) Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(26.dp).background(Color.Black.copy(alpha = 0.6f), CircleShape).semantics { contentDescription = "Paused" }, Alignment.Center) { Sym(Icons.Rounded.Pause, 15) }
        }
        Row(Modifier.padding(top = 7.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) { Avatar(w.userName ?: "?", 20.dp); Txt(w.userName ?: "Someone", q(15, Pink), lines = 1) }
        Txt(it?.seriesName ?: it?.title ?: "", q(14, WORDS), lines = 1)
        Txt(w.where, q(12, DimText), lines = 1)
    }
}

/** One session in full, kept up to date while it is open. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SessionSheet(w: Admin.Watching?, heard: Long, close: () -> Unit, changed: () -> Unit) {
    val scope = rememberCoroutineScope(); val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var messaging by remember { mutableStateOf(false) }
    fun send(s: Admin.Watching, what: String, body: Any? = null) { scope.launch { if (tried("That didn't work") { Admin.post("/Sessions/${s.id}/$what", body = body) }) { delay(700); changed() } } }
    ModalBottomSheet(close, sheetState = state, containerColor = hex(0x0E0E10), shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        if (w == null) { Txt("This session has ended.", q(16, DimText, TextAlign.Center), Modifier.fillMaxWidth().padding(vertical = 80.dp)); return@ModalBottomSheet }
        val it = w.nowPlayingItem; val song = it?.type == "Audio"; val here = local(w)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.padding(top = 10.dp).size(if (song) 220.dp else 160.dp, if (song) 220.dp else 240.dp).clip(RoundedCornerShape(14.dp)).background(hex(0x26262B))) { if (it != null) Pic_(Pic.poster(it, 700), Modifier.fillMaxSize(), 0.dp) }
            Txt(it?.seriesName ?: it?.title ?: "", q(22, hex(0xF2F2F2), TextAlign.Center), Modifier.padding(top = 18.dp).heavy(0.4f))
            val under = if (it?.seriesName != null) it.title else if (song) it.artistLine else it?.productionYear?.toString() ?: ""
            if (under.isNotEmpty()) Txt(under, q(16, MidText, TextAlign.Center), Modifier.padding(top = 4.dp))
            SessionBar(w, heard, Modifier.padding(top = 20.dp), true)
            if (here || w.supportsRemoteControl == true) Row(Modifier.padding(top = 20.dp), Arrangement.spacedBy(10.dp)) {
                Btn(if (paused(w)) "Resume" else "Pause", Modifier.weight(1f), kind = BtnKind.primary) { if (here) PlayerModel.toggle() else send(w, "Playing/PlayPause") }
                if (!here) Btn("Message", Modifier.weight(1f)) { messaging = true }
                Btn("Stop", Modifier.weight(1f), kind = BtnKind.danger) {
                    Confirm.ask(ConfirmRequest("Stop this?", "It stops on ${if (w.mine) "this phone" else w.deviceName ?: "their device"}.", "Stop") { if (here) { PlayerModel.stop(); close() } else send(w, "Playing/Stop") })
                }
            }
            Column(Modifier.padding(top = 30.dp)) {
                SGroup("Who") {
                    row { InfoRow("User", w.userName ?: "Unknown") }
                    row { InfoRow("Device", (w.deviceName ?: "Unknown") + if (w.mine) " (this one)" else "") }
                    if (w.client != null) row { InfoRow("App", listOfNotNull(w.client, w.applicationVersion).joinToString(" ")) }
                    if (!w.remoteEndPoint.isNullOrEmpty()) row { InfoRow("Address", w.remoteEndPoint) }
                }
                val how = w.playState?.playMethod; val t = w.transcodingInfo
                if (how != null) SGroup("Playback") {
                    val conv = how == "Transcode"
                    row { InfoRow("File", if (!conv) "Playing the original" else if (t?.isVideoDirect == true) "Converting the sound" else "Converting") }
                    if (conv && t != null) {
                        if ((t.height ?: 0) > 0) row { InfoRow("Picture", "${t.height}p" + (t.videoCodec?.let { c -> " · ${c.uppercase()}" } ?: "")) }
                        if (t.audioCodec != null) row { InfoRow("Sound", t.audioCodec.uppercase()) }
                        if ((t.bitrate ?: 0) > 0) row { InfoRow("Speed", String.format(Locale.US, "%.1f Mbps", t.bitrate!! / 1e6)) }
                        if (!t.transcodeReasons.isNullOrEmpty()) row { InfoRow("Why", t.transcodeReasons.joinToString("\n", transform = Admin::words)) }
                    }
                }
            }
        }
    }
    if (messaging && w != null) Ask("Message to ${w.userName ?: "this device"}", "It shows on their screen for a few seconds, if their app supports it.", "Message", "", "Send", { messaging = false }) { t -> if (t.isNotBlank()) send(w, "Message", mapOf("Header" to "Message", "Text" to t.trim(), "TimeoutMs" to 8000)) }
}

/** A question answered by typing. */
@Composable
private fun Ask(title: String, message: String, hint: String, start: String, button: String, close: () -> Unit, done: (String) -> Unit) {
    var text by remember { mutableStateOf(start) }
    val focus = remember { FocusRequester() }
    fun go() { close(); done(text) }
    AlertDialog(close, containerColor = hex(0x1D1D20), shape = RoundedCornerShape(28.dp), title = { Txt(title, q(20, Pink)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { if (message.isNotEmpty()) Txt(message, q(15, MidText)); Field(hint, text, { text = it }, null, KeyboardType.Text, ImeAction.Done, Modifier.focusRequester(focus)) { go() } }
            LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        },
        dismissButton = { TextButton(close) { Txt("Cancel", q(16, MidText)) } }, confirmButton = { TextButton({ go() }) { Txt(button, q(16, Pink)) } })
}

// MARK: Users

@Composable
private fun UsersPage() {
    var users by remember { mutableStateOf<List<Admin.User>?>(null) }
    var error by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    suspend fun load() { val e = reason { users = Admin.get<List<Admin.User>>("/Users").sortedBy { (it.name ?: "").lowercase() } }; error = if (users == null) e else "" }
    val top = Nav.path.lastOrNull()
    LaunchedEffect(top) { if (users != null && top == Route.Server(ServerPage.users)) load() } // back from a user that was changed or removed
    Frame("Users", users != null, error, ::load) {
        SGroup { for (u in users ?: emptyList()) row {
            PageRow(u.name ?: "", "Last Active: " + Admin.ago(u.lastActivityDate), if (u.policy?.isDisabled == true) "Turned off" else if (u.policy?.isAdministrator == true) "Admin" else null) { Nav.go(Route.Server(ServerPage.user, u.id)) }
        } }
        SGroup { row { ActRow("Add a user") { adding = true } } }
    }
    if (adding) NameSheet("Add a user", "Add", true, { adding = false }) { name, pw -> Admin.post("/Users/New", body = mapOf("Name" to name, "Password" to pw)); load() }
}

/** A new user's name and password, or (no name asked) only a new password. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NameSheet(title: String, action: String, named: Boolean, close: () -> Unit, save: suspend (String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope(); val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val second = remember { FocusRequester() }; val third = remember { FocusRequester() }
    fun leave() { scope.launch { state.hide() }.invokeOnCompletion { close() } }
    fun go() {
        err = if (named && name.isBlank()) "Enter a name" else if (pw.isEmpty()) "Enter a password" else if (pw != again) "The passwords do not match" else ""
        if (err.isNotEmpty() || busy) return
        busy = true
        scope.launch {
            try { save(name.trim(), pw); leave() } catch (e: CancellationException) { throw e } catch (e: Exception) { err = if (e is ApiError && e.status == 400) "The server refused that name or password. The name may be taken." else why(e) }
            busy = false
        }
    }
    ModalBottomSheet(close, sheetState = state, containerColor = hex(0x121214), dragHandle = null, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        Column(Modifier.padding(20.dp).navigationBarsPadding().imePadding(), Arrangement.spacedBy(10.dp)) {
            Txt(title, q(20, Pink), Modifier.padding(bottom = 4.dp))
            if (named) Field("Name", name, { name = it }, null, KeyboardType.Text, ImeAction.Next) { second.requestFocus() }
            Field("Password", pw, { pw = it }, null, KeyboardType.Password, ImeAction.Next, Modifier.focusRequester(second), true) { third.requestFocus() }
            Field("Repeat password", again, { again = it }, null, KeyboardType.Password, ImeAction.Done, Modifier.focusRequester(third), true) { go() }
            if (err.isNotEmpty()) Txt(err, q(14, Danger))
            Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(10.dp)) { Btn("Cancel", Modifier.weight(1f)) { leave() }; Btn(action, Modifier.weight(1f), kind = BtnKind.primary, busy = busy, disabled = busy) { go() } }
        }
    }
}

private val LIMITS = listOf(0 to "No limit", 20_000_000 to "20 Mbps", 10_000_000 to "10 Mbps", 6_000_000 to "6 Mbps", 4_000_000 to "4 Mbps", 2_000_000 to "2 Mbps")
private fun norm(s: String) = s.replace("-", "").lowercase()

@Composable
private fun UserPage(id: String) {
    var name by remember { mutableStateOf("") }
    var seen by remember { mutableStateOf("") }
    /** everything the server keeps about what this user may do: sent back whole, with only the one thing changed */
    var policy by remember { mutableStateOf<JsonObject?>(null) }
    var folders by remember { mutableStateOf(emptyList<Admin.Folder>()) }
    var error by remember { mutableStateOf("") }
    var changing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val me = norm(id) == norm(Api.uid)
    suspend fun load() = coroutineScope {
        val f = async { attempt { Admin.get<List<Admin.Folder>>("/Library/VirtualFolders") } }
        val e = reason {
            val u = Admin.dict("/Users/$id"); val l = f.await()
            val p = (u["Policy"] as? JsonObject)?.takeIf { it.isNotEmpty() } ?: throw ApiError(0, "The server didn't say what this user may do.")
            name = u["Name"].str ?: ""; seen = Admin.ago(u["LastActivityDate"].str); if (l != null) folders = l
            if (!saving) policy = p
        }
        error = if (policy == null) e else ""
    }
    /** shows the change at once, sends it, and puts the old value back if the server says no. One at a time: two sent together would
     *  each carry the other's old value. */
    fun set(vararg v: Pair<String, Any?>) {
        val old = policy ?: return
        if (saving) return
        val p = JsonObject(old + v.associate { it.first to toJson(it.second) })
        policy = p; saving = true
        App.main { if (!tried("Couldn't save that") { Admin.post("/Users/$id/Policy", body = p) }) policy = old; saving = false }
    }
    Frame(name.ifEmpty { "User" }, policy != null, error, ::load) {
        val p = policy
        @Composable fun Toggle(label: String, key: String, flip: Boolean = false, fixed: Boolean = false) = Box(Modifier.alpha(if (fixed) 0.4f else 1f)) { ToggleRow(label, (p[key].bool ?: false) != flip) { if (!fixed) set(key to (it != flip)) } }
        SGroup(note = if (me) "This is your own account, so it can't be turned off or lose its admin rights here." else null) {
            row { InfoRow("Last Active", seen) }
            row { Toggle("Administrator", "IsAdministrator", fixed = me) }
            row { Toggle("Can sign in", "IsDisabled", true, me) }
        }
        SGroup("What they can do") {
            row { Toggle("Watch away from home", "EnableRemoteAccess") }
            row { Toggle("Download", "EnableContentDownloading") }
            row { Toggle("Delete from the library", "EnableContentDeletion") }
            row { Toggle("Watch Live TV", "EnableLiveTvAccess") }
            row { Toggle("Let the server convert video", "EnableVideoPlaybackTranscoding") }
            val v = p["RemoteClientBitrateLimit"].int ?: 0
            row { SelectRow("Speed limit away", if (LIMITS.any { it.first == v }) LIMITS else LIMITS + (v to String.format(Locale.US, "%.1f Mbps", v / 1e6)), v) { set("RemoteClientBitrateLimit" to it) } }
        }
        val all = p["EnableAllFolders"].bool ?: true; val chosen = p["EnabledFolders"].list.mapNotNull { it.str }
        SGroup("Libraries they can see") {
            // choosing starts from what they could see until now: every library, not none
            row { ToggleRow("All libraries", all) { on -> if (!on && chosen.isEmpty()) set("EnableAllFolders" to false, "EnabledFolders" to folders.mapNotNull { it.itemId }) else set("EnableAllFolders" to on) } }
            if (!all) for (f in folders) { val i = f.itemId ?: continue
                row { ToggleRow(f.name ?: "", chosen.any { norm(it) == norm(i) }) { on -> val rest = chosen.filter { norm(it) != norm(i) }; set("EnabledFolders" to if (on) rest + i else rest) } }
            }
        }
        SGroup(note = note.ifEmpty { null }) {
            row { ActRow("Set a new password") { changing = true } }
            if (!me) row { ActRow("Delete user", true) { Confirm.ask(ConfirmRequest("Delete $name?", "Their account, watch history, favourites and settings are removed for good. This can't be undone.", "Delete") {
                if (tried("Couldn't delete the user") { Admin.delete("/Users/$id") } && Nav.path.lastOrNull() == Route.Server(ServerPage.user, id)) Nav.back()
            }) } }
        }
    }
    // the server asks an administrator for the old password only when it is their own: that is changed under Settings › Account
    if (changing) NameSheet("New password for $name", "Save", false, { changing = false }) { _, pw -> Admin.post("/Users/$id/Password", body = mapOf("NewPw" to pw)); note = "Password changed." }
}

// MARK: Libraries

private val KINDS = mapOf("movies" to Icons.Rounded.Movie, "tvshows" to Icons.Rounded.Tv, "music" to Icons.Rounded.MusicNote, "books" to Icons.Rounded.Book, "homevideos" to Icons.Rounded.Photo)

@Composable
private fun LibrariesPage() {
    var all by remember { mutableStateOf<List<Admin.Folder>?>(null) }
    var error by remember { mutableStateOf("") }
    var asked by remember { mutableStateOf(emptySet<String>()) }
    val scope = rememberCoroutineScope()
    suspend fun load() { val e = reason { all = Admin.get("/Library/VirtualFolders") }; error = if (all == null) e else "" }
    fun scan(i: String) { scope.launch {
        if (tried("Couldn't start the scan") { Admin.post("/Items/$i/Refresh", mapOf("Recursive" to true, "ImageRefreshMode" to "Default", "MetadataRefreshMode" to "Default")) }) { asked = asked + i; load(); delay(20_000); asked = asked - i }
    } }
    Every(4000, ServerPage.libraries) { if (asked.isNotEmpty() || all?.any { it.scanning } == true) load() }
    Frame("Libraries", all != null, error, ::load) {
        SGroup(note = "A scan looks for files that were added, changed or removed.", inset = 60.dp) { for (f in all ?: emptyList()) row {
            Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Tile(KINDS[f.collectionType] ?: Icons.Rounded.Folder, hex(0x4F6FC4))
                Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) { Txt(f.name ?: "", q(16, WORDS), lines = 1); if (!f.locations.isNullOrEmpty()) Txt(f.locations.joinToString("\n"), q(12, DimText), lines = 3) }
                val i = f.itemId
                if (f.scanning) Txt(f.refreshProgress?.let { "${it.toInt()}%" } ?: "Scanning", q(15, DimText))
                else if (i != null) Box(Modifier.tap(i !in asked, label = "Scan ${f.name ?: ""}") { scan(i) }.heightIn(min = 44.dp), Alignment.Center) { Box(Modifier.height(34.dp).background(Color.White.copy(alpha = 0.07f), CircleShape).padding(horizontal = 14.dp), Alignment.Center) { Txt(if (i in asked) "Asked" else "Scan", q(15, Pink), lines = 1) } }
            }
        } }
        SGroup { row { ActRow(if ("*" in asked) "Scan started" else "Scan all libraries", disabled = "*" in asked) { scope.launch { if (tried("Couldn't start the scan") { Admin.post("/Library/Refresh") }) { asked = asked + "*"; load() } } } } }
    }
}

// MARK: Tasks

@Composable
private fun TasksPage() {
    var all by remember { mutableStateOf<List<Admin.Task>?>(null) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    suspend fun load() { val e = reason { all = Admin.get("/ScheduledTasks", mapOf("isHidden" to false)) }; error = if (all == null) e else "" }
    Every(3000, ServerPage.tasks) { if (all?.any { it.on } == true) load() }
    Frame("Tasks", all != null, error, ::load) {
        val (run, rest) = (all ?: emptyList()).partition { it.on }
        val groups = (if (run.isEmpty()) emptyList() else listOf("Running now" to run)) + rest.groupBy { it.category ?: "Other" }.toSortedMap().map { (k, v) -> k to v.sortedBy { it.name } }
        for ((title, jobs) in groups) SGroup(title) { for (j in jobs) row {
            val r = j.lastExecutionResult; val bad = !j.on && r?.status == "Failed"
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                        Txt(j.name ?: "Task", q(16, WORDS))
                        Txt(if (j.state == "Cancelling") "Stopping…" else if (j.on) "Running" + (j.currentProgressPercentage?.let { " · ${it.toInt()}%" } ?: "") else if (r == null) "Never run"
                            else (if (bad) "Failed " else if (r.status == "Cancelled") "Stopped " else "Last run ") + Admin.ago(r.endTimeUtc), q(13, if (bad) Danger else DimText))
                    }
                    Box(Modifier.tap(j.state != "Cancelling", label = (if (j.on) "Stop " else "Run ") + (j.name ?: "task")) { scope.launch {
                        if (tried(if (j.on) "Couldn't stop it" else "Couldn't start it") { if (j.on) Admin.delete("/ScheduledTasks/Running/${j.id}") else Admin.post("/ScheduledTasks/Running/${j.id}") }) { delay(500); load() }
                    } }.size(44.dp), Alignment.Center) { Box(Modifier.size(36.dp).background(Color.White.copy(alpha = 0.07f), CircleShape), Alignment.Center) { Sym(if (j.on) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, 20, Pink) } }
                }
                if (j.on && j.currentProgressPercentage != null) Line(j.currentProgressPercentage / 100)
            }
        } }
    }
}

// MARK: Activity and logs

@Composable
private fun ActivityPage() {
    var all by remember { mutableStateOf<List<Admin.Event>?>(null) }
    var total by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    suspend fun load(from: Int) {
        busy = true
        val e = reason {
            val r = Admin.get<Admin.Events>("/System/ActivityLog/Entries", mapOf("startIndex" to from, "limit" to 50))
            all = ((if (from == 0) emptyList() else all ?: emptyList()) + (r.items ?: emptyList())).distinctBy { it.id }; total = r.totalRecordCount ?: 0
        }
        busy = false; error = if (all == null) e else ""
        if (from > 0 && e.isNotEmpty()) Confirm.ask(Notice("Couldn't load more", e))
    }
    Frame("Activity", all != null, error, { load(0) }) {
        val l = all ?: emptyList()
        if (l.isEmpty()) Txt("Nothing has happened yet.", q(15, DimText), Modifier.padding(start = 16.dp))
        else SGroup {
            for (e in l) row { Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp), Arrangement.spacedBy(3.dp)) {
                Txt(e.name ?: "", q(15, if (e.severity == "Error") Danger else WORDS))
                if (!e.shortOverview.isNullOrEmpty()) Txt(e.shortOverview, q(13, DimText), lines = 3)
                Txt(Admin.ago(e.date), q(12, DimText))
            } }
            if (l.size < total) row { ActRow(if (busy) "Loading…" else "Show more", disabled = busy) { scope.launch { load(l.size) } } }
        }
    }
}

@Composable
private fun LogsPage() {
    var all by remember { mutableStateOf<List<Admin.LogFile>?>(null) }
    var error by remember { mutableStateOf("") }
    suspend fun load() { val e = reason { all = Admin.get<List<Admin.LogFile>>("/System/Logs").sortedByDescending { it.dateModified ?: "" } }; error = if (all == null) e else "" }
    Frame("Logs", all != null, error, ::load) { SGroup { for (l in all ?: emptyList()) row { PageRow(l.name, Admin.ago(l.dateModified), Admin.bytes(l.size ?: 0)) { Nav.go(Route.Server(ServerPage.log, l.name)) } } } }
}

private const val MOST = 600
private fun bad(l: String) = "[ERR]" in l || "[FTL]" in l
/** The end of one log, newest line first, with only the problems if asked. */
@Composable
private fun LogPage(name: String) {
    var lines by remember { mutableStateOf<List<String>?>(null) }
    var problems by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    suspend fun load() {
        val e = reason {
            val d = Admin.raw("/System/Logs/Log", mapOf("name" to name))
            // a day's log can be tens of megabytes: only its end is read
            lines = withContext(Dispatchers.Default) { val from = maxOf(0, d.size - 1_500_000); String(d, from, d.size - from).lineSequence().filter { it.isNotEmpty() }.toList().takeLast(6000).asReversed().map { it.take(600) } }
        }
        error = if (lines == null) e else ""
    }
    val shown = remember(lines, problems) { (lines ?: emptyList()).filter { !problems || bad(it) || "[WRN]" in it }.take(MOST) }
    Frame("Log", lines != null, error, ::load, { items(shown.size) { i ->
        val l = shown[i]
        SelectionContainer(Modifier.limited().padding(horizontal = 20.dp, vertical = 4.dp)) { Txt(l, TextStyle(if (bad(l)) Danger else if ("[WRN]" in l) AMBER else hex(0xB8B8BC), 11.sp, fontFamily = FontFamily.Monospace, lineHeight = 14.sp), Modifier.fillMaxWidth()) }
    } }) {
        SGroup(name, "Newest first, up to $MOST lines.") { row { ToggleRow("Only problems", problems) { problems = it } } }
        if (shown.isEmpty()) Txt(if (problems) "No problems in this log." else "This log is empty.", q(15, DimText), Modifier.padding(start = 16.dp))
    }
}

// MARK: Monarth features

/** One setting as the server describes it. */
private data class AdminField(val key: String, val label: String, val type: String, val value: Any?, val options: List<Pair<String, String>>, val min: Double, val max: Double, val step: Double, val unit: String, val confirm: String)
private data class AdminPart(val title: String?, val note: String?, val fields: List<AdminField>)
private fun fieldOf(d: JsonElement): AdminField? {
    val v = d["value"]
    return AdminField(d["key"].str ?: return null, d["label"].str ?: return null, d["type"].str ?: return null, v.bool ?: v.str, d["options"].list.mapNotNull { o -> o["value"].str?.let { it to (o["label"].str ?: it) } },
        d["min"].num ?: 0.0, d["max"].num ?: 100.0, d["step"].num ?: 1.0, d["unit"].str ?: "", d["confirm"].str ?: "")
}

/** Settings the server describes itself (GET /JellyUI/Admin/Settings), so a new one there shows here without a new app. */
@Composable
private fun MonarthPage() {
    var parts by remember { mutableStateOf<List<AdminPart>?>(null) }
    var error by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<AdminField?>(null) }
    /** a stepper pressed several times sends only where it ends */
    val waiting = remember { mutableMapOf<String, Job>() }
    suspend fun load() {
        val e = reason { parts = Admin.dict("/JellyUI/Admin/Settings")["sections"].list.map { s -> AdminPart(s["title"].str, s["note"].str, s["fields"].list.mapNotNull(::fieldOf)) } }
        error = if (parts == null) e else ""
    }
    fun put(key: String, v: Any, wait: Boolean = false) {
        parts = parts?.map { p -> p.copy(fields = p.fields.map { if (it.key == key) it.copy(value = v) else it }) }
        waiting[key]?.cancel()
        waiting[key] = App.main {
            if (wait) delay(600)
            if (!tried("Couldn't save that") { Admin.post("/JellyUI/Admin/Settings", body = mapOf(key to v)) }) load() // shows what the server still has
        }
    }
    @Composable fun Field(f: AdminField) = when {
        f.type == "toggle" -> ToggleRow(f.label, f.value as? Boolean ?: false) { on ->
            // turning on the storage limit can delete titles; the server may mark other switches the same way
            val warn = f.confirm.ifEmpty { if (f.key == "storage.enabled") "The server may delete the oldest titles of anyone who is over their limit. Deleted titles can't be brought back." else "" }
            if (on && warn.isNotEmpty()) Confirm.ask(ConfirmRequest("Turn on “${f.label}”?", warn, "Turn on") { put(f.key, true) }) else put(f.key, on)
        }
        f.type == "choice" && f.options.isNotEmpty() -> SelectRow(f.label, f.options, f.value?.toString() ?: "") { put(f.key, it) }
        f.type == "number" -> StepperRow(f.label, f.value?.toString()?.toDoubleOrNull() ?: f.min, f.min..f.max, f.step, { NumberFormat.getInstance().format(it) + if (f.unit.isEmpty()) "" else " ${f.unit}" }) { put(f.key, it, true) }
        f.type == "text" -> PageRow(f.label, value = f.value?.toString()) { editing = f }
        f.type == "action" -> ActRow(f.label) { Confirm.ask(ConfirmRequest("${f.label}?", f.confirm, "Do it") { if (tried("Couldn't do that") { Admin.post("/JellyUI/Admin/Action/${Uri.encode(f.key)}") }) { Confirm.ask(Notice(f.label, "Started on the server.")); load() } }) }
        else -> InfoRow(f.label, f.value?.toString() ?: "")
    }
    Frame("Monarth features", parts != null, error, ::load) { for (p in parts ?: emptyList()) SGroup(p.title, p.note) { for (f in p.fields) row { Field(f) } } }
    editing?.let { f -> Ask(f.label, "", f.label, f.value?.toString() ?: "", "Save", { editing = null }) { put(f.key, it) } }
}
