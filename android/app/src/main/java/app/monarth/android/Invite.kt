@file:OptIn(ExperimentalMaterial3Api::class)

package app.monarth.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.geometry.Size
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.*
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.*
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// "Invite to queue": guests without an account can ask for songs through a page on the server: a link, and a code that changes. This is the
// host's half. Nothing a guest asks for is played or fetched before the server has answered with an item of its own.

object Invite {
    @Serializable data class Guest(val id: String, val name: String, val state: String, val added: Int = 0, val account: Boolean = false) { val inside get() = state == "in" }
    @Serializable data class Ask(val rid: String, val name: String, val title: String, val artist: String? = null, val cover: String? = null, val seconds: Double? = null,
                                 val external: Boolean = false, val state: String? = null, val itemId: String? = null) {
        /** it waits for the host (an accepted one waits for this phone to take it) */
        val open get() = if (state != null) state == "waiting" else itemId == null
        /** (only a picture from the person's own server is loaded) */
        val picture: String? get() = cover?.takeIf { it.startsWith("/") && !it.startsWith("//") }?.let { Session.server + it }
    }
    @Serializable data class Live(val url: String, val code: String, val codeEnds: String, val ends: String, val rotate: Int, val askGuests: Boolean, val askSongs: Boolean,
                                  val guests: List<Guest> = emptyList(), val requests: List<Ask> = emptyList(), /** new guests are kept out until then: too many wrong codes */ val paused: String? = null)
    @Serializable private data class Answer(val live: Live? = null)
    @Serializable private data class Got(val itemId: String? = null)

    var live by mutableStateOf<Live?>(null); private set
    /** false: this server has no such thing, or its owner doesn't want it. As last heard from it */
    var can by Pref("inviteCan", false); private set
    private var shown by mutableStateOf(false)
    var open: Boolean get() = shown; set(v) { shown = v; seen() }

    // the notice at the top: who and what waits for the host, and the songs that came in by themselves since the host last looked. It stays until then

    private class Note(val id: String, val text: String)
    private var news by mutableStateOf(emptyList<Note>())
    private var putAway by mutableStateOf(emptySet<String>())
    private var newest by mutableStateOf<String?>(null)
    private val notes: List<Note> get() = live?.let { l -> l.guests.filter { !it.inside }.map { Note(it.id, "${it.name} wants to join") } + l.requests.filter { it.open }.map { Note(it.rid, "${it.name} asks for ${it.title}") } + news } ?: emptyList()
    /** the newest of them, and how many more there are */
    val note: Pair<String, Int>? get() {
        val n = notes
        if (open || n.all { it.id in putAway }) return null
        return (n.firstOrNull { it.id == newest } ?: n.last()).text to n.size - 1
    }
    /** looked at, or swiped away: it comes back with the next one */
    fun seen() { news = emptyList(); putAway = notes.map { it.id }.toSet(); newest = null; outside() }

    /** what the phone's notification opens the app with */
    const val OPEN = "app.monarth.android.INVITE"
    private const val CHANNEL = "invite"
    private var posted: String? = null
    /** With the app away: one notification of the phone's, replaced each time with the newest and the count. */
    fun outside() {
        val m = App.ctx.getSystemService(NotificationManager::class.java)
        val n = note
        if (!Front.away || n == null) { if (posted != null) { posted = null; m.cancel(71) }; return }
        val body = if (n.second > 0) "+${n.second} more" else "Tap to answer"
        if (posted == n.first + body) return
        posted = n.first + body
        // (over what is on screen, but without a sound: music is playing)
        m.createNotificationChannel(NotificationChannel(CHANNEL, "Invitations", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null) })
        val go = PendingIntent.getActivity(App.ctx, 71, Intent(App.ctx, MainActivity::class.java).setAction(OPEN).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        runCatching { m.notify(71, Notification.Builder(App.ctx, CHANNEL).setSmallIcon(R.drawable.ic_playing).setContentTitle(n.first).setContentText(body).setNumber(n.second + 1).setColor(0xFFF8CCCC.toInt()).setContentIntent(go).setAutoCancel(true).build()) }
    }

    var failed by mutableStateOf<String?>(null); private set
    /** guests and songs that wait for the host */
    val waiting: Int get() = live?.let { l -> l.guests.count { !it.inside } + l.requests.count { it.open } } ?: 0

    private var polling: Job? = null
    private var told: String? = null
    /** songs that are to be added, by request, until they are: an answer must not be lost with the connection, nor a song added twice */
    private var owed: Map<String, String> = runCatching { json.decodeFromString<Map<String, String>>(Prefs.string("inviteOwed") ?: "{}") }.getOrDefault(emptyMap())
        set(v) { field = v; Prefs.set("inviteOwed", json.encodeToString(v)) }
    private var done: Set<String> = Prefs.strings("inviteDone").toSet()
        set(v) { field = v; Prefs.set("inviteDone", json.encodeToString(v.toList())) }
    private val busy = mutableSetOf<String>()
    private var adding = false
    private var whose: String? = null
    private const val AGAIN = "That didn't work. Check the connection and try again."

    fun time(s: String?): Long? = s?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() }
    fun show() { failed = null; open = true; nudge() }
    fun nudge() { App.main { look() } }

    suspend fun look() {
        if (whose != Session.userId) { live = null; whose = Session.userId }
        val me = whose ?: run { polling?.cancel(); polling = null; return }
        try {
            val d = Api.request("/Monarth/Invite", quiet = true, keep = false)
            if (me == Session.userId) { take(decode<Answer>(d).live); can = true }
        } catch (e: CancellationException) { throw e } catch (e: ApiError) { if (e.status == 404) { can = false; take(null) } } catch (_: Exception) {}
    }

    private fun take(l: Live?) {
        val was = live
        live = l
        if (l == null) {
            polling?.cancel(); polling = null; told = null
            if (was != null) { done = emptySet(); news = emptyList(); putAway = emptySet(); PlayerModel.doneWaiting() }
            outside(); return
        }
        // who or what is new since: said, unless the window shows it
        if (was != null) {
            val g = l.guests.lastOrNull { g -> !g.inside && was.guests.none { it.id == g.id } }; val r = l.requests.lastOrNull { r -> r.open && was.requests.none { it.rid == r.rid } }
            (r?.rid ?: g?.id)?.let { newest = it }
        }
        // library songs that need no OK wait in the list until this phone has taken them
        for (r in l.requests) if (r.state == "accepted" || r.state == null && r.itemId != null) {
            if (r.rid !in done) { byThemselves[r.rid] = "${r.name} added ${r.title}"; answer(r, true) } else if (r.rid !in owed && r.rid !in busy) taken(r.rid) // (added, and the server hasn't heard)
        }
        if (polling == null) polling = App.main { while (true) { delay(if (open && !LiveSocket.connected) 5000 else 15000); App.main { look() }.join() } }
        PlayerModel.stayUp(); now(); pay(); outside()
    }
    /** songs that needed no OK, and what is said of each once it is in the queue */
    private val byThemselves = HashMap<String, String>()

    /** What guests see as playing: its name, artist and cover, nothing else. */
    fun now() {
        if (live == null) return
        val c = PlayerModel.current; val id = c?.id ?: ""
        if (told == id) return
        told = id
        App.main {
            try { Api.request("/Monarth/Invite/Now", method = "PUT", body = if (c == null) emptyMap<String, Any?>() else mapOf("title" to c.title, "artist" to c.artistLine, "cover" to c.id), quiet = true, keep = false) }
            catch (e: CancellationException) { throw e } catch (_: Exception) { if (told == id) told = null }
        }
    }

    private suspend fun send(path: String, method: String, body: Map<String, Any?>? = null) {
        failed = null
        try { take(decode<Answer>(Api.request("/Monarth/Invite$path", method = method, body = body, quiet = true, keep = false)).live) }
        catch (e: CancellationException) { throw e } catch (_: Exception) { failed = AGAIN; look() }
    }
    suspend fun start(hours: Int, rotate: Int, askGuests: Boolean, askSongs: Boolean, empty: Boolean = false) {
        told = null; done = emptySet()
        send("", "POST", mapOf("hours" to hours, "rotate" to rotate, "askGuests" to askGuests, "askSongs" to askSongs))
        if (empty && failed == null) PlayerModel.emptyForGuests()
    }
    fun change(what: String, v: Any) { App.main { send("", "PATCH", mapOf(what to v)) } }
    suspend fun stop() = send("", "DELETE")
    fun guest(g: Guest, yes: Boolean) { App.main { if (g.inside) send("/Guests/${g.id}", "DELETE") else send("/Guests/${g.id}", "POST", mapOf("accept" to yes)) } }

    fun answer(r: Ask, yes: Boolean) {
        if (r.rid in done) return
        done = done + r.rid; busy += r.rid
        live = live?.let { l -> l.copy(requests = l.requests.filter { it.rid != r.rid }) }
        App.main {
            try {
                val id = decode<Got>(Api.request("/Monarth/Invite/Requests/${r.rid}", method = "POST", body = mapOf("accept" to yes), quiet = true, keep = false)).itemId
                if (yes && id != null) { owed = owed + (r.rid to id); pay() }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                if ((e as? ApiError)?.status == 410) failed = "${r.title} can't be found any more." else { done = done - r.rid; failed = AGAIN }
                look()
            } finally { busy -= r.rid }
        }
    }

    /** Tells the server that a song is in the queue, so it leaves its list. */
    private fun taken(rid: String) { App.main { try { Api.request("/Monarth/Invite/Requests/$rid", method = "POST", body = mapOf("accept" to true), quiet = true, keep = false) } catch (e: CancellationException) { throw e } catch (_: Exception) {} } }

    /** Adds what is owed to the end of the queue, in the order it was asked for. */
    private fun pay() {
        if (adding || owed.isEmpty()) return
        adding = true
        App.main {
            try {
                for ((rid, id) in owed) {
                    try {
                        val it = Api.item(id)
                        owed = owed - rid; PlayerModel.addToQueue(listOf(it)); taken(rid)
                        byThemselves.remove(rid)?.let { s -> if (!open) { news = news + Note(rid, s); newest = rid; outside() } }
                    } catch (e: ApiError) { if (e.status == 404) owed = owed - rid else break } catch (e: CancellationException) { throw e } catch (_: Exception) { break } // (tried again with the next look)
                }
            } finally { adding = false }
        }
    }
}

/** Who asks for what, at the top over everything, until it is looked at (a tap) or put away (a swipe up). */
@Composable
fun InviteNote() {
    val pull = remember { Animatable(0f) }; val scope = rememberCoroutineScope()
    AnimatedContent(Invite.note, Modifier.fillMaxWidth().padding(top = Insets.top + 4.dp), contentKey = { it != null }, contentAlignment = Alignment.TopCenter, label = "note",
        transitionSpec = { slideInVertically { -2 * it } + fadeIn() togetherWith slideOutVertically { -2 * it } + fadeOut() using SizeTransform(false) }) { n ->
        if (n != null) Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp), Alignment.Center) {
            Row(Modifier.offset { IntOffset(0, pull.value.toInt()) }
                .pointerInput(Unit) { detectVerticalDragGestures(onDragEnd = { if (pull.value < -14.dp.toPx()) Invite.seen(); scope.launch { pull.animateTo(0f) } }) { _, y -> scope.launch { pull.snapTo((pull.value + y).coerceAtMost(0f)) } } }
                .semantics { liveRegion = LiveRegionMode.Polite }.tap(label = "Open the invitation") { Invite.show() }
                .height(46.dp).background(hex(0x26262A), CircleShape).border(0.5.dp, Color.White.copy(alpha = 0.1f), CircleShape).padding(horizontal = 18.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Sym(Ic.people, 18, Pink)
                Txt(n.first, q(15, hex(0xF2F2F2)), Modifier.weight(1f, false), lines = 1)
                if (n.second > 0) Box(Modifier.height(22.dp).background(Pink, CircleShape).padding(horizontal = 8.dp), Alignment.Center) { Txt("+${n.second}", q(13, Bg)) }
            }
        }
    }
}

@Composable
fun InviteSheet() {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true); val scope = rememberCoroutineScope()
    val l = Invite.live
    var hours by remember { mutableStateOf(4) }; var rotate by remember { mutableStateOf(20) }
    var guests by remember { mutableStateOf(true) }; var songs by remember { mutableStateOf(true) }
    var empty by remember { mutableStateOf(Prefs.bool("inviteEmpty", true)) }
    var busy by remember { mutableStateOf(false) }; var removed by remember { mutableStateOf(false) }
    ModalBottomSheet({ Invite.open = false }, sheetState = state, containerColor = hex(0x121214), shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        Column(Modifier.fillMaxHeight(0.92f)) {
            Row(Modifier.fillMaxWidth().padding(start = 36.dp, end = 36.dp, bottom = 14.dp)) {
                val ends = Invite.time(l?.ends)
                Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                    Txt(if (l == null) "Invite to queue" else "Invitation", q(22, Pink))
                    Txt(if (ends == null) "Friends can ask for songs without an account" else "Ends at " + android.text.format.DateFormat.getTimeFormat(LocalContext.current).format(java.util.Date(ends)), q(14, DimText))
                }
                Box(Modifier.tap(label = "Close") { scope.launch { state.hide(); Invite.open = false } }.size(40.dp), Alignment.Center) { Box(Modifier.size(34.dp).background(SurfaceHi, CircleShape), Alignment.Center) { Sym(Ic.close, 19, MidText) } }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 6.dp).navigationBarsPadding()) {
                Invite.failed?.let { Txt(it, q(14, Danger), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) }
                val every = { n: Double -> "${n.toInt()} min" }
                if (l == null) {
                    SGroup(note = "The link works anywhere. Guests can search, ask for songs and see what's playing. They can't play, download or browse your library.") {
                        row { SelectRow("Ends after", listOf(1, 2, 4, 8, 12).map { it to if (it == 1) "1 hour" else "$it hours" }, hours) { hours = it } }
                        row { StepperRow("New code every", rotate.toDouble(), 5.0..30.0, 5.0, every) { rotate = it.toInt() } }
                    }
                    SGroup(note = "Songs from outside your library always need your OK. They are downloaded only after that.") {
                        row { ToggleRow("Approve guests", guests) { guests = it } }
                        row { ToggleRow("Approve songs", songs) { songs = it } }
                    }
                    SGroup(note = "Clears what is queued now. The song that is playing finishes, then the player waits for your guests' songs.") {
                        row { ToggleRow("Start with an empty queue", empty) { empty = it; Prefs.set("inviteEmpty", it) } }
                    }
                    Big("Start inviting", Pink) { if (!busy) scope.launch { busy = true; Invite.start(hours, rotate, guests, songs, empty); busy = false } }
                } else {
                    Going(l)
                    val at = l.guests.filter { !it.inside }; val inside = l.guests.filter { it.inside }; val asks = l.requests.filter { it.open }
                    if (at.isNotEmpty()) SGroup("Wants to join") { for (g in at) row { Person(g) {} } }
                    if (asks.isNotEmpty()) SGroup("Requests") {
                        for (r in asks) row {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                                Pic_(r.picture, Modifier.size(44.dp), 6.dp)
                                Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                                    Txt(r.title, q(16, hex(0xECECEC)), lines = 1); Txt(listOfNotNull(r.artist, r.name).joinToString(" · "), q(13, DimText), lines = 1)
                                    if (r.external) Txt("Not in your library: adding it downloads it", q(12, Pink))
                                }
                                YesNo("Add ${r.title}") { Invite.answer(r, it) }
                            }
                        }
                    }
                    if (inside.isNotEmpty()) SGroup(if (inside.size == 1) "1 guest" else "${inside.size} guests") { for (g in inside) row { Person(g) { removed = true } } }
                    SGroup(note = "Changing the time makes a new code. Guests who are in stay in.") {
                        row { StepperRow("New code every", l.rotate.toDouble(), 5.0..30.0, 5.0, every) { Invite.change("rotate", it.toInt()) } }
                        row { ToggleRow("Approve guests", l.askGuests) { Invite.change("askGuests", it) } }
                        row { ToggleRow("Approve songs", l.askSongs) { Invite.change("askSongs", it) } }
                    }
                    if (removed) SGroup(note = "Someone you removed can still ask to come back with the old link. A new one keeps them out; every guest needs it again.") {
                        row { ActRow("Make a new link", disabled = busy) { scope.launch { busy = true; Invite.start(hours, l.rotate, l.askGuests, l.askSongs); busy = false; removed = false } } }
                    }
                    var stopping by remember { mutableStateOf(false) }
                    Big("Stop inviting", Danger) { stopping = true }
                    if (stopping) AlertDialog({ stopping = false }, containerColor = SurfaceHi, title = { Txt("Stop inviting?", q(20, Color.White)) },
                        text = { Txt("The link stops working and every guest is out. Songs already in the queue stay.", q(15, MidText)) },
                        confirmButton = { TextButton({ stopping = false; scope.launch { Invite.stop() } }) { Txt("Stop", q(16, Danger)) } }, dismissButton = { TextButton({ stopping = false }) { Txt("Cancel", q(16, Pink)) } })
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

/** The way in: a picture for a camera, the code, and the link to send. */
@Composable
private fun Going(l: Invite.Live) = Column(Modifier.fillMaxWidth().padding(bottom = 28.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
    val ctx = LocalContext.current
    val text = l.url + "&c=" + l.code
    val code = remember(text) { runCatching { Qr(text) }.getOrNull() }
    if (code != null) Canvas(Modifier.size(190.dp).background(Color.White, RoundedCornerShape(20.dp)).padding(16.dp).semantics { contentDescription = "QR code of the invitation" }) {
        // (whole pixels: a hairline between two squares confuses a camera)
        val s = kotlin.math.floor(size.width / code.size); val o = kotlin.math.floor((size.width - s * code.size) / 2)
        for (y in 0 until code.size) for (x in 0 until code.size) if (code.at(x, y)) drawRect(Color.Black, Offset(o + x * s, o + y * s), Size(s, s))
    }
    Txt(l.code, q(34, Color.White).copy(letterSpacing = 7.sp), Modifier.semantics { contentDescription = "Code " + l.code.toList().joinToString(" ") })
    val left by produceState(0L, l.codeEnds) { while (true) { value = (((Invite.time(l.codeEnds) ?: 0) - System.currentTimeMillis()) / 1000).coerceAtLeast(0); if (value == 0L) { Invite.nudge(); delay(4000) }; delay(1000) } }
    Txt("New code in %d:%02d".format(left / 60, left % 60), q(14, DimText))
    if ((Invite.time(l.paused) ?: 0) > System.currentTimeMillis()) Txt("Too many wrong codes: nobody new can join for a minute", q(14, Pink))
    Box(Modifier.tap(label = "Send the link") { runCatching { ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, l.url), null)) } }
        .fillMaxWidth().height(48.dp).background(Color.White, CircleShape), Alignment.Center) { Txt("Send the link", q(16, Color.Black)) }
}

@Composable
private fun Person(g: Invite.Guest, removed: () -> Unit) = Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) { Txt(g.name, q(16, hex(0xECECEC)), lines = 1); if (g.account) Txt("Signed in", q(13, DimText)) }
    if (g.inside) {
        if (g.added > 0) Txt(if (g.added == 1) "1 song" else "${g.added} songs", q(14, DimText))
        Box(Modifier.tap(label = "Remove ${g.name}") { Invite.guest(g, false); removed() }.heightIn(min = 44.dp), Alignment.Center) { Txt("Remove", q(15, Danger)) }
    } else YesNo("Let ${g.name} in") { Invite.guest(g, it) }
}

@Composable
private fun YesNo(what: String, f: (Boolean) -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    for (yes in listOf(false, true)) Box(Modifier.tap(label = if (yes) what else "No") { f(yes) }.height(44.dp), Alignment.Center) {
        Box(Modifier.size(40.dp, 36.dp).background(if (yes) Color.White else Color.White.copy(alpha = 0.09f), CircleShape), Alignment.Center) { Sym(if (yes) Ic.check else Ic.close, 19, if (yes) Color.Black else MidText) }
    }
}

@Composable
private fun Big(t: String, c: Color, f: () -> Unit) = Box(Modifier.tap(label = t, action = f).fillMaxWidth().height(48.dp).background(SurfaceHi, CircleShape), Alignment.Center) { Txt(t, q(16, c)) }
