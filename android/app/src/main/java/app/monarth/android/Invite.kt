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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.geometry.Size
import android.content.Intent
import android.os.SystemClock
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
    @Serializable data class Guest(val id: String, val name: String, val state: String, val added: Int = 0, val account: Boolean = false,
                                   /** this guest's own permissions; null: what holds for everybody */ val approval: String? = null, val playback: String? = null) { val inside get() = state == "in" }
    @Serializable data class Ask(val rid: String, val name: String, val title: String, val artist: String? = null, val cover: String? = null, val seconds: Double? = null,
                                 val external: Boolean = false, val state: String? = null, val itemId: String? = null,
                                 /** where the guest wants it: "next", "last" or "now" */ val place: String? = null) {
        /** it waits for the host (an accepted one waits for this phone to take it) */
        val open get() = if (state != null) state == "waiting" else itemId == null
        /** (only a picture from the person's own server is loaded) */
        val picture: String? get() = cover?.takeIf { it.startsWith("/") && !it.startsWith("//") }?.let { Session.server + it }
    }
    @Serializable data class Live(/** its own name, the same however often the code changes; an older server has none */ val id: String? = null, val url: String, val code: String, val codeEnds: String, val ends: String, val rotate: Int, val askGuests: Boolean, val askSongs: Boolean,
                                  val guests: List<Guest> = emptyList(), val requests: List<Ask> = emptyList(), /** new guests are kept out until then: too many wrong codes */ val paused: String? = null,
                                  /** the link was made on this device: the songs come here, and to no other of the account's */ val here: Boolean = false, /** the server's clock */ val now: String? = null,
                                  /** which songs need the host's OK: "none", "external" or "all". An older server only knows askSongs */ val approval: String? = null,
                                  /** what guests may do to the player: "none", "vote" or "control" */ val playback: String? = null, val commands: List<Command> = emptyList()) {
        val mode get() = approval ?: if (askSongs) "external" else "none"
    }
    @Serializable data class Command(val cid: String, @SerialName("do") val act: String, val key: String? = null, val index: Int? = null, /** (seek) seconds of the song on the screen */ val position: Double? = null)
    @Serializable private data class Answer(val live: Live? = null)
    @Serializable private data class Got(val itemId: String? = null)

    var live by mutableStateOf<Live?>(null); private set
    val hosting get() = live?.here == true
    /** how far the server's clock is ahead of this phone's (ms): the times it gives are counted from its own */
    private var ahead by mutableLongStateOf(0L)
    /** a time of the server's, by this phone's clock */
    fun time(s: String?): Long? = clock(s)?.minus(ahead)
    private fun clock(s: String?): Long? = s?.let { runCatching { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }
    /** false: this server has no such thing, or its owner doesn't want it. As last heard from it */
    var can by Pref("inviteCan", false); private set
    /** songs the host has to answer: what the server lets wait (an older one holds all or outside ones: only the latter are asked about, if wanted) */
    val asks: List<Ask> get() = live?.let { l -> l.requests.filter { it.open && (l.approval != null || l.askSongs && it.external) } } ?: emptyList()
    private var shown by mutableStateOf(false)
    var open: Boolean get() = shown; set(v) { shown = v; seen() }

    // the notice at the top

    /** Who and what waits for the host's OK. It stays until it is answered, looked at or put away; what goes in by itself is not mentioned. */
    data class Note(val guest: Guest? = null, val ask: Ask? = null) {
        val id get() = ask?.rid ?: guest?.id ?: ""
        val title get() = ask?.title ?: guest?.name ?: ""
        val sub get() = ask?.let { listOfNotNull(it.name, it.artist).joinToString(" · ") } ?: "Wants to join"
        val text get() = ask?.let { "${it.name} asks for ${it.title}" } ?: "$title wants to join"
    }
    private var putAway by mutableStateOf(emptySet<String>())
    private var newest by mutableStateOf<String?>(null)
    private val notes: List<Note> get() = asks.map { Note(ask = it) }
    /** the newest of them, and how many more there are */
    val note: Pair<Note, Int>? get() {
        if (open) return null
        val n = notes; val new = n.filter { it.id !in putAway }
        return (new.firstOrNull { it.id == newest } ?: new.lastOrNull())?.let { it to n.size - 1 }
    }
    /** looked at, or swiped away: it comes back with the next one */
    fun seen() { putAway = notes.map { it.id }.toSet(); newest = null; outside() }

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
        if (posted == n.first.text + body) return
        posted = n.first.text + body
        // (over what is on screen, but without a sound: music is playing)
        m.createNotificationChannel(NotificationChannel(CHANNEL, "Invitations", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null) })
        val go = PendingIntent.getActivity(App.ctx, 71, Intent(App.ctx, MainActivity::class.java).setAction(OPEN).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        runCatching { m.notify(71, Notification.Builder(App.ctx, CHANNEL).setSmallIcon(R.drawable.ic_playing).setContentTitle(n.first.text).setContentText(body).setNumber(n.second + 1).setColor(0xFFF8CCCC.toInt()).setContentIntent(go).setAutoCancel(true).build()) }
    }

    var failed by mutableStateOf<String?>(null); private set
    /** guests and songs that wait for the host */
    val waiting: Int get() = asks.size

    private var polling: Job? = null
    private var told: String? = null
    /** songs that are to be added, by request, until they are: an answer must not be lost with the connection, nor a song added twice */
    private var owed: Map<String, Owed> = runCatching { json.decodeFromString<Map<String, Owed>>(Prefs.string("inviteOwes") ?: "{}") }.getOrDefault(emptyMap())
        set(v) { field = v; Prefs.set("inviteOwes", json.encodeToString(v)) }
    @Serializable private data class Owed(val id: String, val title: String, val artist: String? = null, val seconds: Double? = null, val external: Boolean = false,
                                          /** to come next, not last; and when it was asked for */ val next: Boolean = false, val at: Long = 0, /** to play at once */ val now: Boolean = false) {
        /** A song that isn't in the library yet can't be looked up there: it is made as an online search result is, whose picture tag says so.
         *  The server fetches it when it is played, and the player takes its details over once it is filed. */
        val online get() = Item(id = id, name = title, type = "Audio", mediaType = "Audio", runTimeTicks = seconds?.let { (it * 10_000_000).toLong() }, imageTags = mapOf("Primary" to "yt"), artists = artist?.let { listOf(it) })
    }
    /** requests whose song is in the queue: from then on the server is only told so again, until it has heard it */
    private var added: Set<String> = Prefs.strings("inviteAdded").toSet()
        set(v) { field = v; Prefs.set("inviteAdded", json.encodeToString(v.toList())) }
    /** the invitation those two belong to */
    private var link: String = Prefs.string("inviteLink") ?: ""
        set(v) { field = v; Prefs.set("inviteLink", v) }
    /** this invitation's own word in its songs' tags: a song left over from another one is nobody's */
    private var mark: String = Prefs.string("inviteMark") ?: ""
        set(v) { field = v; Prefs.set("inviteMark", v) }
    /** when each request was first seen (ms), always later than the one before it: the order they were asked for in */
    private val seenAt = HashMap<String, Long>()
    private var lastSeen = 0L
    private fun order(rid: String): Long = seenAt.getOrPut(rid) { lastSeen = maxOf(lastSeen + 1, System.currentTimeMillis()); lastSeen }
    /** What a guest's song carries in the queue: invitation / request / when, with "next" if it was to come next. */
    private fun tag(rid: String, o: Owed) = "$mark/$rid/${if (o.next) "next" else ""}${o.at}"
    /** the request a queued song came from, if it was made with this invitation */
    private fun rid(s: Item): String? = s.guest?.split("/")?.takeIf { it.size == 3 && mark.isNotEmpty() && it[0] == mark }?.get(1)
    /** both of the same invitation and to come next, and `a` was asked for first */
    fun before(a: Item, b: Item): Boolean {
        fun parts(s: Item) = s.guest?.split("/")?.takeIf { it.size == 3 && it[2].startsWith("next") }?.let { p -> p[2].drop(4).toLongOrNull()?.let { p[0] to it } }
        val x = parts(a) ?: return false; val y = parts(b) ?: return false
        return x.first == y.first && x.second < y.second
    }
    /** goes up with everything that is changed: a look that began before it tells of the time before it */
    private var turn = 0
    /** looks can overlap (guests who act at the same moment), and their answers come in any order: how many were asked, and the newest that was shown */
    private var asking = 0; private var heardOf = 0
    private val busy = mutableSetOf<String>()
    private var adding = false
    private var whose: String? = null
    private const val AGAIN = "That didn't work. Check the connection and try again."

    fun show() { failed = null; open = true; nudge() }
    fun nudge() { App.main { look() } }

    suspend fun look() {
        if (whose != Session.userId) { if (whose != null) { owed = emptyMap(); added = emptySet(); link = "" }; live = null; whose = Session.userId }
        val me = whose ?: run { polling?.cancel(); polling = null; return }
        val t = turn; val n = ++asking
        try {
            val d = Api.request("/Monarth/Invite", quiet = true, keep = false)
            if (me != Session.userId || n < heardOf) return // (asked before the one already shown: older)
            if (t != turn) nudge() else { heardOf = n; take(decode<Answer>(d).live); can = true }
        } catch (e: CancellationException) { throw e } catch (e: ApiError) { if (e.status == 404) { can = false; take(null) } } catch (_: Exception) {}
    }

    private val letIn = HashSet<String>()
    private fun take(new: Live?) {
        val was = live
        clock(new?.now)?.let { val a = it - System.currentTimeMillis(); if (abs(a - ahead) > 1500) ahead = a }
        // (whoever has the code may come in. An invitation from before, or a server that still holds them back: let in)
        if (new != null) {
            if (new.askGuests) change("askGuests", false)
            for (g in new.guests) if (!g.inside && letIn.add(g.id)) guest(g, true)
        }
        // (answered here, and the answer is on its way)
        val l = new?.copy(now = null, requests = new.requests.filter { !(it.rid in busy && it.open) }, guests = new.guests.filter { it.inside })
        live = l
        if (l == null) {
            polling?.cancel(); polling = null; told = null
            if (was != null) { putAway = emptySet(); PlayerModel.doneWaiting() }
            pay(); outside(); return
        }
        if (link != l.url) { // another invitation: its requests may be numbered from the start again. What was accepted before still comes
            link = l.url; added = emptySet(); seenAt.clear(); saidTaken.clear(); mark = java.util.UUID.randomUUID().toString().take(8)
            owed = owed.entries.associate { (k, v) -> (if (k.startsWith("old ")) k else "old ${java.util.UUID.randomUUID()} $k") to v }
        }
        if (was?.here == true && !l.here) PlayerModel.doneWaiting()
        // another of the person's devices has the invitation: this one can join it, not make its own
        if (open && !l.here) { open = false; Toast.say("Your other device already has an invitation", Ic.people, "Already hosting") }
        for (r in l.requests) order(r.rid)
        // who or what is new since: said, unless the window shows it
        if (was != null) {
            val r = asks.lastOrNull { r -> was.requests.none { it.rid == r.rid } }
            r?.rid?.let { newest = it }
        }
        // songs that need no OK wait in the list until this phone has taken them, also those the server would ask about
        // (so do those accepted on another device, and those whose answer was lost on its way here)
        val ask = asks.map { it.rid }
        if (l.here) for (r in l.requests) if (r.rid !in ask && r.rid !in busy && r.rid !in owed) {
            if (r.rid in added) taken(r.rid) else answer(r, true, asked = false)
        }
        if (polling == null) polling = App.main { while (true) { delay(if (open && !LiveSocket.connected) 5000 else 15000); App.main { look() }.join() } }
        if (l.here) for (c in l.commands) obey(c)
        PlayerModel.stayUp(); follow(); pay(); outside()
    }

    // what guests see and do

    private val obeyed = mutableSetOf<String>()
    /** A guest pressed a button, or enough of them voted for it: done once, whatever happens to the answer. */
    fun obey(c: Command) {
        if (!hosting) return
        val new = obeyed.add(c.cid)
        if (new) DebugLog.log("invite", "a guest: ${c.act}${if (PlayerModel.video == null) "" else ", not during a video"}")
        if (new && PlayerModel.video == null) when (c.act) {
            "next" -> PlayerModel.nextSong()
            "previous" -> PlayerModel.previous()
            "play" -> if (!PlayerModel.isPlaying) PlayerModel.play()
            "pause" -> if (PlayerModel.isPlaying) PlayerModel.pause()
            "seek" -> c.position?.let { s -> if (PlayerModel.current != null) PlayerModel.seek(s.coerceIn(0.0, maxOf(0.0, (PlayerModel.duration.takeIf { it > 1 } ?: (s + 0.5)) - 0.5))) }
            "jump" -> (c.key ?: c.index?.let { sent?.keys?.getOrNull(it) }).let { k -> upcoming().firstOrNull { it.key == k } }?.let { PlayerModel.jump(it.at) }
        }
        App.main { try { Api.request("/Monarth/Invite/Commands/${c.cid}", method = "POST", body = emptyMap<String, Any?>(), quiet = true, keep = false) } catch (e: CancellationException) { throw e } catch (_: Exception) {}
            // (until it is confirmed the server doesn't listen to where the song is: it is told once more now)
            if (c.act == "seek") sent = sent?.copy(song = "?") }
    }

    private class Next(val song: Item, val key: String, val rid: String?, val at: Int)
    /** What comes next, each with a key of its own: its request, or for the host's songs the item and which of its copies (counted from the end, so
     *  that it stays the same while the queue plays on). A copy the host made of a guest's song is the host's. */
    private fun upcoming(): List<Next> {
        if (PlayerModel.awaiting) return emptyList()
        val q = PlayerModel.queue; val from = PlayerModel.index + 1
        counted?.let { if (it.queue === q && it.from == from && it.mark == mark) return it.out } // (looked at several times a second)
        val copies = HashMap<String, Int>(); val n = HashMap<Int, Int>(); val said = mutableSetOf<String>()
        for (i in q.lastIndex downTo from) { copies[q[i].id] = (copies[q[i].id] ?: 0) + 1; n[i] = copies.getValue(q[i].id) }
        return (from..q.lastIndex).map { i ->
            val r = rid(q[i])?.takeIf { said.add(it) }
            Next(q[i], if (r != null) "g $r" else "${q[i].id} ${n[i]}", r, i)
        }.also { counted = Counted(q, from, mark, it) }
    }
    private class Counted(val queue: List<Item>, val from: Int, val mark: String, val out: List<Next>)
    private var counted: Counted? = null

    /** what the server was last told of the player */
    private data class Told(val keys: List<String>, val on: Boolean, val song: String, val duration: Double, val position: Double, val mix: Double?, val at: Long = SystemClock.elapsedRealtime()) {
        /** where the song would be now if it just went on from there */
        private val gone get() = if (on) (SystemClock.elapsedRealtime() - at) / 1000.0 else 0.0
        val expected get() = position + gone
        /** the same, but for the time that has gone by since */
        fun still(t: Told) = keys == t.keys && on == t.on && song == t.song && abs(duration - t.duration) < 1 && (song.isEmpty() || abs(expected - t.position) < 1.5) && (mix == null) == (t.mix == null) && abs((mix ?: 0.0) - gone - (t.mix ?: 0.0) + (if (mix == null) gone else 0.0)) < 1.5
    }
    private var following: Job? = null
    private var sent: Told? = null
    /** after a failure: not before then */
    private var rest = 0L
    /** Tells the server what plays, how far it is and what comes next: another song, play and pause at once, the rest when it has stayed so for a second. */
    private fun follow() {
        if (!hosting || following != null) return
        sent = null
        following = App.main {
            var last: Told? = null; var steady = 0L
            try {
                while (hosting) {
                    val next = upcoming().take(50); val song = if (PlayerModel.awaiting) "" else PlayerModel.current?.id ?: ""
                    val t = Told(next.map { it.key }, PlayerModel.isPlaying, song, PlayerModel.duration.takeIf { it > 0 } ?: PlayerModel.current?.seconds ?: 0.0, maxOf(0.0, PlayerModel.now), PlayerModel.mixComing()?.first)
                    if (last?.still(t) != true) steady = t.at
                    val quick = sent.let { it == null || it.on != t.on || it.song != t.song }
                    if (System.currentTimeMillis() > rest && now() && (quick || SystemClock.elapsedRealtime() - steady >= 1000) && sent?.still(t) != true) {
                        val b = mutableMapOf<String, Any?>("playing" to t.on, "jump" to true, "seek" to true)
                        if (song.isNotEmpty() && t.duration > 0) { b["position"] = PlayerModel.now.coerceIn(0.0, t.duration); b["duration"] = t.duration }
                        // (where the bar shimmers and "Mixing" shows here)
                        if ("position" in b) PlayerModel.mixComing()?.let { (at, long) -> b["mix"] = mapOf("in" to at, "length" to long) }
                        if (sent?.keys != t.keys) b["next"] = next.map { s ->
                            mapOf("title" to s.song.title.take(200), "artist" to s.song.artistLine.take(200), "cover" to s.song.id, "key" to s.key) + (s.rid?.let { mapOf("rid" to it) } ?: emptyMap())
                        }
                        try { Api.request("/Monarth/Invite/Queue", method = "PUT", body = b, quiet = true, keep = false); sent = t }
                        catch (e: CancellationException) { throw e } catch (e: Exception) { rest = System.currentTimeMillis() + if ((e as? ApiError)?.status == 404) 300_000 else 10_000 }
                    }
                    last = t
                    delay(250)
                }
            } finally { following = null }
        }
    }

    /** What guests see as playing: its name, artist and cover, nothing else. False: the server doesn't know yet. */
    private suspend fun now(): Boolean {
        val c = PlayerModel.current.takeIf { !PlayerModel.awaiting }; val id = c?.id ?: ""
        if (told == id) return true
        return try {
            Api.request("/Monarth/Invite/Now", method = "PUT", body = if (c == null) emptyMap<String, Any?>() else mapOf("title" to c.title, "artist" to c.artistLine, "cover" to c.id), quiet = true, keep = false)
            told = id; sent = sent?.copy(song = "?"); true // (another song clears how far the last one was: that is to be told again)
        } catch (e: CancellationException) { throw e } catch (_: Exception) { rest = System.currentTimeMillis() + 10_000; false }
    }

    private suspend fun send(path: String, method: String, body: Map<String, Any?>? = null) {
        failed = null; turn++
        try {
            val d = Api.request("/Monarth/Invite$path", if (path.isEmpty() && method == "POST") emptyMap() else mapOf("id" to live?.id), method = method, body = body, quiet = true, keep = false)
            turn++
            // (a guest let in or removed: more changes than that guest, the code too)
            if (path.isEmpty() && method != "DELETE") take(decode<Answer>(d).live) else look()
        } catch (e: CancellationException) { throw e } catch (e: Exception) { turn++; failed = why(e); look() }
    }
    private fun why(e: Exception): String = when ((e as? ApiError)?.message) {
        "no_address" -> "Connect with the server's public address first. Guests can't reach the one you use at home."
        "already_refused", "already_accepted" -> "That was already answered on another device."
        "changed" -> "That invitation has ended."
        "other_device" -> "Your other device already has an invitation."
        "sign_in" -> "Sign in again first."
        else -> if ((e as? ApiError)?.status == 429) "Too many tries. Wait a moment, then try again." else AGAIN
    }
    suspend fun start(hours: Int, rotate: Int, approval: String, playback: String, empty: Boolean = false) {
        told = null; sent = null; rest = 0
        look()
        if (live?.here == false) return // (one device of an account at a time)
        send("", "POST", mapOf("hours" to hours, "rotate" to rotate, "askGuests" to false, "approval" to approval, "askSongs" to (approval != "none"), "playback" to playback))
        if (empty && failed == null) PlayerModel.emptyForGuests()
    }
    fun change(what: String, v: Any) { App.main { send("", "PATCH", mapOf(what to v)) } }
    suspend fun stop() = send("", "DELETE")
    fun guest(g: Guest, yes: Boolean) { App.main { if (g.inside) send("/Guests/${g.id}", "DELETE") else send("/Guests/${g.id}", "POST", mapOf("accept" to yes)) } }

    /** this guest's own permissions, or "default" again */
    fun allow(g: Guest, what: String, v: String) { App.main { send("/Guests/${g.id}", "PATCH", mapOf(what to v)) } }

    /** `asked`: by the host, who is told if it fails; the others are simply tried again with the next look */
    fun answer(r: Ask, yes: Boolean, asked: Boolean = true) {
        if (r.rid in busy) return
        busy += r.rid; turn++
        if (asked) { failed = null; live = live?.let { l -> l.copy(requests = l.requests.filter { it.rid != r.rid }) } }
        App.main {
            try {
                // (no item: the link was made on another device, which adds it)
                val id = decode<Got>(Api.request("/Monarth/Invite/Requests/${r.rid}", method = "POST", body = mapOf("accept" to yes), quiet = true, keep = false)).itemId
                if (yes && id != null && r.rid !in added) owed = owed + (r.rid to Owed(id, r.title, r.artist, r.seconds, r.external, r.place == "next" || r.place == "now", order(r.rid), r.place == "now"))
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                if ((e as? ApiError)?.status == 410) failed = "${r.title} can't be found any more." else if (asked) failed = why(e)
            } finally { busy -= r.rid; turn++ }
            pay()
            if (asked) look()
        }
    }

    /** Tells the server that a song is in the queue: only then does it leave its list. */
    private fun taken(rid: String) {
        val t = System.currentTimeMillis()
        if (t - (saidTaken[rid] ?: 0) < 5000) return // (said just now: the list that still has it is older)
        saidTaken[rid] = t
        App.main { try { Api.request("/Monarth/Invite/Requests/$rid", method = "POST", body = mapOf("accept" to true, "taken" to true), quiet = true, keep = false) } catch (e: CancellationException) { throw e } catch (_: Exception) { saidTaken -= rid } }
    }
    private val saidTaken = HashMap<String, Long>()

    /** Adds what is owed to the queue, next or last, in the order it was asked for (so not while an answer is still on its way). */
    private fun pay() {
        if (adding || busy.isNotEmpty() || owed.isEmpty()) return
        adding = true
        App.main {
            var lost = false
            try {
                for ((rid, o) in owed.entries.sortedBy { it.value.at }.map { it.key to it.value }) {
                    val it = try { Api.item(o.id) } catch (e: CancellationException) { throw e } catch (e: Exception) { if ((e as? ApiError)?.status == 404) o.online.takeIf { o.external } else { lost = true; break } } // (tried again with the next look)
                    if (rid !in owed) continue // (another invitation meanwhile: it comes with the next look)
                    val old = rid.startsWith("old ")
                    if (!old) added = added + rid
                    owed = owed - rid
                    if (it != null) { if (old) PlayerModel.addToQueue(listOf(it)) else it.copy(guest = tag(rid, o)).let { s -> if (o.now && PlayerModel.video == null) PlayerModel.playNow(s) else if (o.next) PlayerModel.guestNext(s) else PlayerModel.addToQueue(listOf(s)) } }
                    if (!old) taken(rid)
                }
            } finally { adding = false }
            if (!lost) pay() // (accepted meanwhile)
        }
    }
}

/** Who or what waits for the host's OK, at the top over everything, like a notification: answered there, looked at (a tap) or put away (a swipe up). */
@Composable
fun InviteNote() {
    val pull = remember { Animatable(0f) }; val scope = rememberCoroutineScope()
    AnimatedContent(Invite.note, Modifier.fillMaxWidth().padding(top = Insets.top + 4.dp), contentKey = { it?.first?.id }, contentAlignment = Alignment.TopCenter, label = "note",
        // (from one to the next only a fade: it stays where it is)
        transitionSpec = { (if (initialState == null) slideInVertically { -2 * it } + fadeIn() else fadeIn()) togetherWith (if (targetState == null) slideOutVertically { -2 * it } + fadeOut() else fadeOut()) using SizeTransform(false) }) { p ->
        if (p != null) Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp), Alignment.Center) {
            val n = p.first; val shape = RoundedCornerShape(24.dp)
            Row(Modifier.offset { IntOffset(0, pull.value.toInt()) }.widthIn(max = 480.dp).fillMaxWidth()
                .pointerInput(Unit) { detectVerticalDragGestures(onDragEnd = { if (pull.value < -14.dp.toPx()) Invite.seen(); scope.launch { pull.animateTo(0f) } }) { _, y -> scope.launch { pull.snapTo((pull.value + y).coerceAtMost(0f)) } } }
                .shadow(16.dp, shape).background(hex(0x232327), shape).border(0.5.dp, Color.White.copy(alpha = 0.1f), shape).heightIn(min = 72.dp).padding(start = 12.dp, end = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Row(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }.tap(label = n.text + if (p.second > 0) ", and ${p.second} more" else "") { Invite.show() }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    if (n.ask != null) Pic_(n.ask.picture, Modifier.size(48.dp), 10.dp)
                    else Box(Modifier.size(48.dp).background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(10.dp)), Alignment.Center) { Sym(Ic.people, 22, Pink) }
                    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Txt(n.title, q(16, hex(0xF2F2F2)), Modifier.weight(1f, false), lines = 1)
                            if (p.second > 0) Box(Modifier.height(19.dp).background(Pink, CircleShape).padding(horizontal = 7.dp), Alignment.Center) { Txt("+${p.second}", q(12, Bg)) }
                        }
                        Txt(n.sub, q(13, MidText), lines = 1)
                    }
                }
                YesNo(if (n.ask != null) "Add ${n.title}" else "Let ${n.title} in") { yes -> if (n.ask != null) Invite.answer(n.ask, yes) else n.guest?.let { Invite.guest(it, yes) } }
            }
        }
    }
}

private val APPROVALS = listOf("none" to "None", "external" to "Not in library", "all" to "All")
private val AS_ALL = listOf("default" to "Same as everyone")
private val PLAYBACKS = listOf("none" to "Off", "vote" to "By vote", "control" to "On")

@Composable
fun InviteSheet() {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true); val scope = rememberCoroutineScope()
    val l = Invite.live
    var hours by remember { mutableStateOf(4) }; var rotate by remember { mutableStateOf(20) }
    var approval by remember { mutableStateOf("none") }; var playback by remember { mutableStateOf("none") }
    var empty by remember { mutableStateOf(Prefs.bool("inviteEmpty", true)) }
    var busy by remember { mutableStateOf(false) }
    ModalBottomSheet({ Invite.open = false }, sheetState = state, containerColor = hex(0x121214), shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        // (only as tall as what is in it; past that it scrolls)
        Column(Modifier.heightIn(max = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.92f).dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 36.dp, end = 36.dp, bottom = 14.dp), verticalAlignment = if (l == null) Alignment.CenterVertically else Alignment.Top) {
                val ends = Invite.time(l?.ends)
                Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                    Txt(if (l == null) "Create Invitation" else "Invitation", q(22, Pink))
                    if (ends != null) Txt("Ends at " + android.text.format.DateFormat.getTimeFormat(LocalContext.current).format(java.util.Date(ends)), q(14, DimText))
                }
                Box(Modifier.tap(label = "Close") { scope.launch { state.hide(); Invite.open = false } }.size(40.dp), Alignment.Center) { Box(Modifier.size(34.dp).background(SurfaceHi, CircleShape), Alignment.Center) { Sym(Ic.close, 19, MidText) } }
            }
            Column(Modifier.weight(1f, false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 6.dp).navigationBarsPadding()) {
                Invite.failed?.let { Txt(it, q(14, Danger), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) }
                val every = { n: Double -> "${n.toInt()} min" }
                if (l == null) {
                    SGroup {
                        row { SelectRow("Ends after", listOf(1, 2, 4, 8, 12).map { it to if (it == 1) "1 hour" else "$it hours" }, hours) { hours = it } }
                        row { StepperRow("New code every", rotate.toDouble(), 5.0..30.0, 5.0, every) { rotate = it.toInt() } }
                    }
                    SGroup {
                        row { SelectRow("Approve songs", APPROVALS, approval) { approval = it } }
                        row { SelectRow("Skip and pause", PLAYBACKS, playback) { playback = it } }
                        row { ToggleRow("Start with an empty queue", empty) { empty = it; Prefs.set("inviteEmpty", it) } }
                    }
                    Big("Start inviting", Pink) { if (!busy) scope.launch { busy = true; Invite.start(hours, rotate, approval, playback, empty); busy = false } }
                } else {
                    Going(l)
                    var opened by remember { mutableStateOf<String?>(null) } // the guest whose permissions are shown
                    val inside = l.guests.filter { it.inside }; val asks = Invite.asks
                    if (!l.here) Txt("Made on another device: songs go to the queue there. You can still answer here.", q(14, DimText), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 20.dp))
                    if (asks.isNotEmpty()) Head("Requests")
                    if (asks.isNotEmpty()) SGroup {
                        for (r in asks) row {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                                Pic_(r.picture, Modifier.size(44.dp), 6.dp)
                                Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                                    Txt(r.title, q(16, hex(0xECECEC)), lines = 1); Txt(listOfNotNull(r.artist, r.name).joinToString(" · "), q(13, DimText), lines = 1)
                                    if (r.external) Txt("Not in your library", q(12, Pink))
                                }
                                YesNo("Add ${r.title}") { Invite.answer(r, it) }
                            }
                        }
                    }
                    if (inside.isNotEmpty()) { Head("Guests"); SGroup { for (g in inside) {
                        row { Person(g, opened == g.id) { opened = if (opened == g.id) null else g.id } }
                        if (opened == g.id) {
                            row { SelectRow("Approve songs", AS_ALL + APPROVALS, g.approval ?: "default", follows = APPROVALS.firstOrNull { it.first == l.mode }?.second) { Invite.allow(g, "approval", it) } }
                            row { SelectRow("Skip and pause", AS_ALL + PLAYBACKS, g.playback ?: "default", follows = PLAYBACKS.firstOrNull { it.first == (l.playback ?: "none") }?.second) { Invite.allow(g, "playback", it) } }
                            row { Box(Modifier.seen().rowTap(name = "Remove ${g.name}") { opened = null; Invite.guest(g, false) }.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp), Alignment.CenterStart) { Txt("Remove ${g.name}", q(16, Danger), lines = 1) } }
                        }
                    } } }
                    var settings by remember { mutableStateOf(false) }
                    SGroup {
                        row { SRow("Settings for everyone", Modifier.rowTap(name = "Settings for everyone", state = if (settings) "Shown" else "Hidden") { settings = !settings }) { Arrow(settings) } }
                        if (settings) {
                            row { SelectRow("Approve songs", APPROVALS.filter { l.approval != null || it.first != "all" }, l.mode) { if (l.approval != null) Invite.change("approval", it) else Invite.change("askSongs", it != "none") } }
                            l.playback?.let { p -> row { SelectRow("Skip and pause", PLAYBACKS, p) { Invite.change("playback", it) } } }
                            row { Box(Modifier.seen()) { StepperRow("New code every", l.rotate.toDouble(), 5.0..30.0, 5.0, every) { Invite.change("rotate", it.toInt()) } } }
                        }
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
    if (code != null) Canvas(Modifier.size(240.dp).background(Color.White, RoundedCornerShape(24.dp)).padding(16.dp).semantics { contentDescription = "QR code of the invitation" }) {
        // (whole pixels: a hairline between two squares confuses a camera)
        val s = kotlin.math.floor(size.width / code.size); val o = kotlin.math.floor((size.width - s * code.size) / 2)
        for (y in 0 until code.size) for (x in 0 until code.size) if (code.at(x, y)) drawRect(Color.Black, Offset(o + x * s, o + y * s), Size(s, s))
    }
    Row(Modifier.clearAndSetSemantics { contentDescription = "Code " + l.code.toList().joinToString(" ") }, Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally)) {
        for (c in l.code) Box(Modifier.weight(1f, false).widthIn(max = 46.dp).fillMaxWidth().height(56.dp).background(SurfaceHi, RoundedCornerShape(14.dp)), Alignment.Center) { Txt(c.toString(), q(28, Color.White)) }
    }
    val left by produceState(0L, l.codeEnds) { while (true) { value = (((Invite.time(l.codeEnds) ?: 0) - System.currentTimeMillis()) / 1000).coerceAtLeast(0); if (value == 0L) { Invite.nudge(); delay(4000) }; delay(1000) } }
    Txt("New code in %d:%02d".format(left / 60, left % 60), q(14, DimText))
    if ((Invite.time(l.paused) ?: 0) > System.currentTimeMillis()) Txt("Too many wrong codes: nobody new can join for a minute", q(14, Pink))
    Box(Modifier.tap(label = "Send the link") { runCatching { ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, l.url), null)) } }
        .fillMaxWidth().height(48.dp).background(Color.White, CircleShape), Alignment.Center) { Txt("Send the link", q(16, Color.Black)) }
}

/** Brought into view as it appears: what opens at the bottom of the screen opened unseen. */
@Composable
private fun Modifier.seen(): Modifier { val r = remember { BringIntoViewRequester() }; LaunchedEffect(Unit) { delay(60); r.bringIntoView() }; return bringIntoViewRequester(r) }

@Composable
private fun Arrow(open: Boolean) = Sym(Ic.chevronDown, 18, DimText, Modifier.rotate(animateFloatAsState(if (open) 180f else 0f, label = "open").value))

@Composable
private fun Head(t: String) = Txt(t, q(20, Color.White), Modifier.padding(start = 16.dp, bottom = 12.dp).semantics { heading() })

@Composable
private fun Person(g: Invite.Guest, shown: Boolean = false, tap: (() -> Unit)? = null) = Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Row((if (tap != null) Modifier.tap(label = "${g.name}'s permissions", action = tap) else Modifier).weight(1f).heightIn(min = 44.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f, false)) { Txt(g.name, q(16, hex(0xECECEC)), lines = 1); Txt(if (g.account) "Signed in" else "No account", q(13, if (g.account) Pink else DimText)) }
        if (tap != null) { Spacer(Modifier.weight(1f)); if (g.added > 0) Txt(if (g.added == 1) "1 song" else "${g.added} songs", q(14, DimText), lines = 1); Arrow(shown) }
    }
    if (!g.inside) YesNo("Let ${g.name} in") { Invite.guest(g, it) }
}

@Composable
private fun YesNo(what: String, f: (Boolean) -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    for (yes in listOf(false, true)) Box(Modifier.tap(label = if (yes) what else "No") { f(yes) }.height(44.dp), Alignment.Center) {
        Box(Modifier.size(40.dp, 36.dp).background(if (yes) Color.White else Color.White.copy(alpha = 0.09f), CircleShape), Alignment.Center) { Sym(if (yes) Ic.check else Ic.close, 19, if (yes) Color.Black else MidText) }
    }
}

@Composable
private fun Big(t: String, c: Color, f: () -> Unit) = Box(Modifier.tap(label = t, action = f).fillMaxWidth().height(48.dp).background(SurfaceHi, CircleShape), Alignment.Center) { Txt(t, q(16, c)) }
