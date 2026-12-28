@file:OptIn(ExperimentalMaterial3Api::class)

package app.monarth.android

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.abs

// MARK: - Listening together: several devices play the same queue at the same moment. The server keeps the room (what plays, from when, and
// the queue); every device follows it by itself, and what is pressed is asked of the server first.

/** The server's clock, measured over the live connection. */
object ServerClock {
    /** this phone's own clock, in ms, which is never set */
    fun host(): Double = SystemClock.elapsedRealtimeNanos() / 1e6
    /** what to add to it for the server's time; null: not known yet */
    var offset: Double? = null; private set
    private class Got(val at: Double, val trip: Double, val off: Double)
    private var got = listOf<Got>()
    private var task: Job? = null
    val now: Double? get() = offset?.let { host() + it }

    /** Asks a dozen times, then a few times every ten seconds, until `stop`: over mobile data most answers are slow one way, and only
     *  the odd quick one tells the time well. */
    fun start() {
        task?.cancel()
        task = App.main { while (true) { // (close together: the first one wakes a sleeping mobile radio, which holds it up on its way out only, and the rest go straight through)
            repeat(if (got.size < 24) 24 else 8) { LiveSocket.askTime(); delay(if (it % 8 == 7) 150 else 12) }; delay(if (got.isEmpty()) 1000 else 10_000) } }
    }
    fun stop() { task?.cancel(); task = null; got = listOf(); offset = null }
    /** another network, or back from sleep: what was measured before no longer counts */
    fun again() { if (task != null) { got = listOf(); start() } }

    /** The answers that were quickest on their way say it best: the middle one of the three quickest of the last minutes. */
    fun take(sent: Double, came: Double, left: Double, back: Double) {
        if (task == null || back < sent) return
        got = got.filter { back - it.at < 400_000 } + Got(back, (back - sent) - (left - came), ((came - sent) + (left - back)) / 2)
        // (not by the first answers alone: over mobile data they are the slowest, and everything started from them was off)
        if (offset != null || got.size >= 12 || back - got[0].at > 2500) offset = middle(got.map { it.trip to it.off })
    }
    /** answers take so long that this phone can't tell the server's time well */
    val slow: Boolean get() { if (got.size < 12) return false; val t = got.takeLast(24).map { it.trip }.sorted(); return t[0] > 160 || t[t.size / 2] > 500 }
    /** (trip, offset) of each answer: the offset to go by */
    fun middle(all: List<Pair<Double, Double>>): Double { val best = all.sortedBy { it.first }.take(3).map { it.second }.sorted(); return best[best.size / 2] }
}

object Together {
    @Serializable data class Line(val key: String, val playing: Boolean, val loading: Boolean? = null, val position: Double, val at: Double, val length: Double, val repeat: String? = null, val mix: Mixed? = null)
    /** The mix from the song that plays into the next, for everybody. Only once every device has said that it has it is it `on`: then the
     *  first song counts as `out` + `length` long, and the second goes on from `from` (all in ms). */
    @Serializable data class Mixed(val id: String, val on: Boolean, val from: String, val to: String, val clip: String, val out: Double, val length: Double, @SerialName("in") val into: Double, val switch: Double = 0.0)
    @Serializable data class Song(val key: String, val itemId: String? = null, val title: String? = null, val artist: String? = null, val external: Boolean? = null, val length: Double? = null, val rid: String? = null)
    @Serializable data class Device(val id: String, val you: Boolean? = null, val owner: Boolean? = null, val fill: Boolean? = null, val lead: Boolean? = null)
    @Serializable data class Playing(val title: String? = null, val artist: String? = null)
    @Serializable data class Room(val id: String, val rev: Int, val queueRev: Int, val owner: Boolean, val name: String? = null, @SerialName("in") val inside: Boolean, val devices: List<Device>? = null,
                                  val mixing: Boolean? = null, val may: String? = null, val timeline: Line? = null, val queue: List<Song>? = null, val song: Playing? = null)
    @Serializable private data class Answer(val room: Room? = null, val state: String? = null, val name: String? = null, val own: Boolean? = null, val secret: String? = null, val rev: Int? = null, val queueRev: Int? = null)

    var room by mutableStateOf<Room?>(null); private set
    /** this device listens along */
    val on: Boolean get() = room?.inside == true
    /** the queue is shared: others listen along, or have come in to add songs */
    val sharing: Boolean get() = on || Invite.hosting && Invite.live?.guests?.isNotEmpty() == true
    /** a guest in somebody else's room */
    val guest: Boolean get() = on && room?.owner == false
    val may: Boolean get() = room?.may == "control"
    /** a guest who may not touch the playback */
    val locked: Boolean get() = on && room?.may == "none" && !host
    /** this device is the host by now: the one that made the invitation or, while that one is lost, the one that stands in for it */
    val host: Boolean get() { val d = room?.devices; return on && if (d != null && d.any { it.lead == true }) d.any { it.lead == true && it.you == true } else leads }
    /** the person's other device has a room, and this one isn't in it */
    val other: Room? get() = room?.takeIf { !it.inside && it.owner }

    // MARK: joining

    sealed interface Stage { data object Typing : Stage; data object Looking : Stage; data class Found(val name: String, val own: Boolean) : Stage; data class Waiting(val name: String) : Stage }
    var stage by mutableStateOf<Stage>(Stage.Typing); private set
    var failed by mutableStateOf<String?>(null); private set
    private var openS by mutableStateOf(false)
    var open: Boolean get() = openS; set(v) {
        openS = v
        if (stage !is Stage.Waiting) stage = Stage.Typing
        if (v) { failed = null; if (digits == 0) digits = Prefs.int("joinDigits"); App.main { look() } }
    }
    private var code: Map<String, Any?> = emptyMap()
    private var joinJob: Job? = null

    @Serializable private data class Codes(val digits: Int = 0)
    suspend fun askDigits() { attempt { decode<Codes>(Api.request("/Monarth/Together/Active", quiet = true, keep = false)) }?.let { if (digits != it.digits) { digits = it.digits; Prefs.set("joinDigits", digits) } } }
    /** how many digits a code has; 0: a server from before, with six letters and numbers (kept, for the page to open as it will be) */
    var digits by mutableIntStateOf(0); private set
    /** what of a text is a code */
    fun clean(c: String, digits: Int): String = c.uppercase().filter { it in '0'..'9' || digits == 0 && it in 'A'..'Z' }.take(if (digits > 0) digits else 6)

    /** Whose invitation it is, before anything here changes (a link that was opened). */
    fun find(c: Map<String, Any?>) {
        joinJob?.cancel(); failed = null; code = c; stage = Stage.Looking
        joinJob = App.main {
            try { val a = send("/Join", "POST", c + ("look" to true)); stage = Stage.Found(a.name ?: "your friend", a.own == true) }
            catch (e: CancellationException) { throw e } catch (e: Exception) { stage = Stage.Typing; failed = why(e) }
        }
    }
    fun typing() { joinJob?.cancel(); stage = Stage.Typing; failed = null }
    /** Typed: straight in. */
    fun join(c: String) = joinWith(mapOf("code" to c))
    /** Scanned: the same. */
    fun joinWith(c: Map<String, Any?>) { code = c; stage = Stage.Looking; failed = null; enter("") }
    fun join() { val s = stage as? Stage.Found ?: return; stage = Stage.Waiting(s.name); failed = null; enter(s.name) }
    /** the person's other device plays: this one joins it */
    fun joinOther() { code = emptyMap(); stage = Stage.Waiting(""); failed = null; enter("") }
    fun cancel() { joinJob?.cancel(); stage = Stage.Typing }
    /** At once, or once the host's app has begun. */
    private fun enter(name: String) {
        joinJob?.cancel()
        joinJob = App.main {
            var with = code
            while (true) {
                try {
                    val a = send("/Join", "POST", with)
                    a.secret?.let { with = mapOf("secret" to it) }
                    val r = a.room
                    if (r != null && r.inside) { enter(r); stage = Stage.Typing; open = false; PlayerModel.showFull = true; return@main }
                    stage = Stage.Waiting(a.name ?: name)
                } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    stage = Stage.Typing; failed = why(e)
                    return@main
                }
                delay(2000)
            }
        }
    }
    private fun why(e: Exception): String = when ((e as? ApiError)?.message) {
        "no_code" -> "That code doesn’t work. It may have changed."
        "removed" -> "The host didn’t let you in."
        "ended", "no_room" -> "That invitation has ended."
        "host_away" -> "The host’s app isn’t open."
        "full" -> "That invitation is full."
        else -> if ((e as? ApiError)?.status == 429) "Too many tries. Wait a moment, then try again." else "That didn’t work. Check the connection and try again."
    }

    // MARK: the room

    private suspend fun send(path: String, method: String, body: Map<String, Any?>? = null): Answer = decode(Api.request("/Monarth/Together$path".substringBefore('?'),
        if ('?' in path) mapOf("all" to "true") else emptyMap(), method = method, body = body, quiet = true, keep = false))

    /** As the app opens, or something changed: what the server has. */
    suspend fun look() {
        if (!Session.isSignedIn) return
        val a = attempt { send("", "GET") } ?: return
        val r = a.room
        if (r != null && r.inside) { if (on) take(r) else enter(r); return }
        if (on) {
            // (dropped while the phone slept: back in, without asking anybody)
            attempt { send("/Join", "POST", emptyMap()) }?.room?.takeIf { it.inside }?.let { take(it); return }
            left()
        }
        room = r
    }

    /** Begins one with what plays here (a guest wants to listen along). */
    private suspend fun begin() {
        val p = PlayerModel
        if (on || p.queue.isEmpty() || p.onTelevision) return
        // (the server's time first: what plays here is what the others come in to, and doesn't move itself)
        ServerClock.start()
        for (i in 0 until 60) { if (ServerClock.offset != null) break; delay(50) }
        if (on || p.queue.isEmpty()) return
        tagAll()
        val now = if (p.rides == null) p.exact ?: p.now else p.now; val playing = p.isPlaying; val at = ServerClock.now
        val from = maxOf(0, p.index - 20)
        try {
            send("", "POST", mapOf("songs" to p.queue.drop(from).take(400).map(::tell), "index" to p.index - from, "position" to Math.round(now * 10_000) / 10.0, "at" to (at?.let { Math.round(it * 10) / 10.0 } ?: 0), "playing" to playing, "mixing" to Settings.crossfade, "repeat" to if (p.repeatMode == "off") "none" else p.repeatMode)).room?.let { enter(it) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if ((e as? ApiError)?.status == 409) attempt { send("/Join", "POST", emptyMap()) }?.room?.takeIf { it.inside }?.let { enter(it) } }
    }

    private fun enter(r: Room) {
        DebugLog.log("together", "in, ${if (r.owner) "as the host" else "as a guest"}, ${r.queue?.size ?: 0} songs")
        ServerClock.start(); SongCache.together = true
        away = false; line = null; base = emptyList()
        if (!r.owner) PlayerModel.more = null
        room = r
        rode.clear(); refused.clear(); answered.clear(); offered = null; offerAfter = 0.0; stoppedAll = null; plays = null
        PlayerModel.needPrep() // (no join of its own from here on)
        take(r)
        ticking?.cancel()
        ticking = App.main {
            var n = 0
            while (on) {
                // (the first moments: as soon as the server's clock is known)
                delay(if (ServerClock.offset == null) 50 else 500)
                if (!on) break
                step()
                if (++n % 60 == 0) here()
            }
        }
    }

    /** Over, or left: what is queued stays; a guest's music stops. */
    private fun left() {
        if (!on) return
        val was = !leads
        DebugLog.log("together", "out")
        ticking?.cancel(); ticking = null; editing?.cancel(); editing = null
        room = null; line = null; base = emptyList(); plays = null
        starting?.cancel(); starting = null
        ServerClock.stop(); SongCache.together = false
        PlayerModel.cancelStart(); PlayerModel.nudge(1f)
        if (was) PlayerModel.pause()
        PlayerModel.needPrep()
        if (Front.away && !Invite.hosting) LiveSocket.stop()
    }
    /** this phone is the one the others joined, not only one more with the same account: leaving ends it for everybody */
    val leads: Boolean get() = on && room?.owner == true && (Invite.hosting || Invite.live == null)
    fun leave() { val all = leads; left(); App.main { attempt { send(if (all) "?all" else "", "DELETE") } } }

    private suspend fun here() {
        try {
            val a = send("/Here", "POST", off?.let { mapOf("off" to Math.round(it * 10) / 10.0) } ?: emptyMap())
            val r = room
            if (r != null && (a.queueRev != null && a.queueRev != r.queueRev || (a.rev ?: r.rev) > r.rev)) look()
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if ((e as? ApiError)?.status in listOf(404, 410)) look() }
    }

    @Serializable private data class Told(val room: String? = null, val rev: Int? = null, val queueRev: Int? = null, val timeline: Line? = null, val want: Boolean? = null, val ended: Boolean? = null, val left: String? = null, val lead: String? = null, val mixing: Boolean? = null)
    /** The server's live message. */
    fun told(text: String) {
        val m = runCatching { decode<Told>(text.toByteArray()) }.getOrNull() ?: return
        if (m.want == true) { if (Invite.hosting) App.main { begin() }; return }
        val r = room
        if (!on || r == null || m.room != r.id) return
        if (m.ended == true || m.left != null && m.left == r.devices?.firstOrNull { it.you == true }?.id) {
            val g = guest; val n = r.name ?: "The host"
            left()
            if (g) { if (m.ended == true) Toast.say("$n stopped listening together", Ic.people, "$n stopped") else Toast.say("You’re out of the invitation", Ic.people, "Removed") }
            return
        }
        if (m.rev != null) { if (m.rev < r.rev) return; room = r.copy(rev = m.rev) }
        m.lead?.let { led(it) }
        m.mixing?.let { if (it != room?.mixing) { room = room?.copy(mixing = it); if (it) { refused.clear(); offerAfter = 0.0 }; PlayerModel.needPrep() } }
        if (m.queueRev != null && m.queueRev != r.queueRev) App.main { look() } // (its queue first: the song may not be in this one)
        else if (m.left == null) set(m.timeline)
    }

    /** Who the host is changed: its phone lost its connection, and another stands in until it is back. */
    private fun led(by: String) {
        val r = room ?: return; val d = r.devices ?: return
        if (d.firstOrNull { it.lead == true }?.id == by) return
        if (d.none { it.id == by }) { App.main { look() }; return } // (somebody who came in just now)
        room = r.copy(devices = d.map { it.copy(lead = it.id == by) })
        DebugLog.log("together", if (host) "this device is the host" else "another device is the host")
        PlayerModel.needPrep()
    }

    // MARK: the queue

    /** the songs by key: as they were put in here, or as fetched */
    private val known = HashMap<String, Item>()
    /** the server's order, as last heard */
    private var base = listOf<String>()
    private var applying = false
    private inline fun apply(f: () -> Unit) { val was = applying; applying = true; try { f() } finally { applying = was } }
    private var editing: Job? = null
    private var editRev = 0
    /** the songs that weren't in the library when last heard of: the server files those that are soon to play */
    private val outside = mutableSetOf<String>()

    private fun tell(s: Item): Map<String, Any?> = buildMap {
        put("key", s.tk ?: ""); put("itemId", s.id)
        if (s.seconds > 0) put("length", (s.seconds * 1000).toLong())
        s.guest?.split("/")?.getOrNull(1)?.let { put("rid", it) }
    }
    fun key(): String = java.util.UUID.randomUUID().toString().replace("-", "").take(12)

    /** Every song in the queue gets a key of its own (a copy of one that has a key: another). */
    private fun tagAll() {
        val seen = HashSet<String>()
        val q = PlayerModel.queue.map { s -> if (s.tk != null && seen.add(s.tk)) s else s.copy(tk = key()).also { seen += it.tk!! } }
        for (s in q) known[s.tk!!] = s
        if (q != PlayerModel.queue) apply { PlayerModel.queue = q }
    }

    /** Takes the server's room as it is. */
    private fun take(r: Room) {
        room?.let { if (on && it.id == r.id && r.rev < it.rev) return }
        room = r
        if (editing?.isActive == true) { set(r.timeline); return } // (a change made here is on its way: its answer brings the queue)
        val songs = r.queue.orEmpty(); val lost = ArrayList<String>()
        base = songs.map { it.key }
        val q = songs.map { s ->
            known[s.key]?.takeIf { it.id == s.itemId || s.itemId == null } ?: Item(id = s.itemId ?: "none", name = s.title, artists = s.artist?.let { listOf(it) }, type = "Audio", mediaType = "Audio", runTimeTicks = s.length?.let { (it * 10_000).toLong() }, tk = s.key).also {
                if (s.itemId != null) { lost += s.itemId; if (s.external == true) PlayerModel.markDiscover(listOf(s.itemId)) }
                known[s.key] = it
            }
        }
        lengths = songs.associate { it.key to (it.length ?: 0.0) }
        val cur = PlayerModel.current?.tk
        if (q.map { it.tk } != PlayerModel.queue.map { it.tk }) apply { PlayerModel.follow(q, q.indexOfFirst { it.tk == cur }.takeIf { it >= 0 }) }
        set(r.timeline)
        for (s in songs) {
            val id = s.itemId ?: continue
            if (s.external == true) outside += id
            else if (outside.remove(id) && PlayerModel.queue.firstOrNull { it.id == id }?.let { PlayerModel.isOnline(it) } == true) { DebugLog.log("together", "a song has been filed"); PlayerModel.serverSaved(id) }
        }
        if (lost.isNotEmpty()) fill(lost)
    }
    /** The names, pictures and artists of songs that were put in elsewhere. */
    private fun fill(ids: List<String>) = App.main {
        for (part in ids.distinct().chunked(80)) {
            val got = attempt { Api.items(mapOf("Ids" to part.joinToString(","))) } ?: continue
            if (!on) return@main
            val by = got.associateBy { it.id }
            for ((k, v) in known.toMap()) by[v.id]?.let { known[k] = it.copy(tk = k, guest = v.guest) }
            apply { PlayerModel.applyFresh(got) }
        }
    }

    /** The queue changed on this device: the server gets it, and with it the others. */
    fun changed() {
        if (!on || applying) return
        if (editing?.isActive != true && PlayerModel.queue.map { it.tk } == base) return // (the same songs in the same order: only what is known about one is new)
        val mine = ++editRev
        editing?.cancel()
        editing = App.main { delay(150); push(mine, null) }
    }
    private suspend fun push(mine: Int, play: String?) {
        tagAll()
        var had = base.toSet(); var q = PlayerModel.queue
        // a guest's new songs go by the host's rules (Add), never in with a change of the order
        if (guest) q = q.filter { it.tk in had }
        for (n in 0 until 3) {
            val b = buildMap<String, Any?> {
                put("rev", room?.queueRev ?: 0); put("songs", q.map { if (it.tk in had) mapOf("key" to it.tk) else tell(it) })
                if (play != null) { put("play", play); put("playing", true) }
            }
            try {
                val a = send("/Queue", "PUT", b)
                if (mine != editRev) return
                editing = null
                a.room?.let { take(it) }
                return
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                if (mine != editRev || !on) return
                if ((e as? ApiError)?.status != 409 || n == 2) break
                // somebody else changed it first: the same change is made to theirs
                val r = attempt { send("", "GET") }?.room?.takeIf { it.inside } ?: break
                if (mine != editRev) return
                val theirs = r.queue.orEmpty()
                val keys = merged(had, q.map { it.tk!! }, theirs.map { it.key })
                val mineBy = q.associateBy { it.tk }; val ids = theirs.associate { it.key to it.itemId }
                q = keys.map { k -> mineBy[k] ?: known[k] ?: Item(id = ids[k] ?: "none", tk = k) }
                had = ids.keys; base = theirs.map { it.key }
                room = room?.copy(queueRev = r.queueRev, rev = r.rev)
            }
        }
        // refused, or no connection: as the server has it
        editing = null
        if (guest && !may) no()
        room = room?.copy(rev = -1)
        look()
    }
    /** My change (from `had` to `mine`) made to a queue somebody else changed meanwhile (`theirs`): what they took out is out, what they
     *  put in comes last, what I took out stays out. */
    fun merged(had: Set<String>, mine: List<String>, theirs: List<String>): List<String> {
        val there = theirs.toSet(); val now = mine.toSet()
        return mine.filter { it in there || it !in had } + theirs.filter { it !in had && it !in now }
    }

    /** Other songs are to play instead of this queue. */
    fun replace(songs: List<Item>, at: Int, more: QueueMore?) {
        if (guest) { songs.getOrNull(at)?.let { add(it, if (may) "now" else "last") }; return }
        val q = songs.map { it.copy(tk = key()) }
        for (s in q) known[s.tk!!] = s
        editing?.cancel()
        val mine = ++editRev
        apply { PlayerModel.more = more; PlayerModel.follow(q, at); PlayerModel.go(at, 0.0) }
        editing = App.main { push(mine, q[at].tk) }
    }

    /** A guest's song: by the host's rules, as from the page. */
    fun add(s: Item, place: String) { App.main {
        try {
            val a = send("/Add", "POST", mapOf("itemId" to s.id, "place" to place, "once" to key()))
            val n = room?.name ?: "the host"
            if (a.state == "waiting") Toast.say("$n has to approve it", Ic.clock, "Waiting for $n") else Toast.say("Added to queue", Ic.queueAdd)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { Toast.say("That song couldn’t be added", Ic.warning, "Couldn’t add") }
    } }

    // MARK: what is pressed

    /** (the buttons are dimmed; a song or a line that was tapped is not) */
    private fun no() = Toast.say("Only ${room?.name ?: "the host"} can do that", Ic.lock)
    private var doing: Job? = null
    /** a place was chosen here and the server hasn't said when: not put back meanwhile */
    private var hold = 0.0
    val holding: Boolean get() = ServerClock.host() < hold
    /** Play or pause, for everybody; sound stopped only here goes on. */
    fun toggle(): Boolean {
        if (!on || applying) return false
        if (away) { PlayerModel.play(); return true }
        return press(if (line?.let { place(it).playing } == true) "pause" else "play")
    }
    /** A place in the song on the screen. (That can be the second one of a mix, while the first is still the one that counts.) */
    fun seek(s: Double): Boolean {
        if (!on || applying) return false
        val at = (maxOf(0.0, s) * 1000).toLong(); val l = line; val m = l?.mix; val k = PlayerModel.current?.tk
        if (m != null && m.on && k == m.to && place(l).key == m.from) return press("jump", mapOf("key" to k, "position" to at))
        return press("seek", mapOf("position" to at))
    }
    fun jump(to: Int): Boolean {
        if (!on || applying) return false
        tagAll()
        return press("jump", mapOf("key" to (PlayerModel.queue.getOrNull(to)?.tk ?: return false)))
    }
    /** whether this device is the one that adds similar songs as the queue runs out */
    val fills: Boolean get() = !on || room?.devices?.firstOrNull { it.you == true }?.fill == true
    /** Asks it of the server, one after the other. False: not listening along, so it is done here as always. */
    fun press(what: String, more: Map<String, Any?> = emptyMap()): Boolean {
        if (!on || applying) return false
        if (locked) { no(); return true }
        if ((what == "seek" || "position" in more) && (may || host)) hold = ServerClock.host() + 1500
        val before = doing
        doing = App.main {
            before?.join()
            editing?.join() // (a song just put in: the server has to know it first)
            if (!on) return@main
            val from = line?.let { place(it).key } ?: PlayerModel.current?.tk
            try {
                val a = send("/Do", "POST", more + mapOf("do" to what) + (if (from != null) mapOf("from" to from) else emptyMap()))
                if (a.room != null) take(a.room) else if (a.state == "voted") Toast.say("Voted", Ic.check)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                val s = (e as? ApiError)?.status
                if (s == 403) no() else if (s != 409) DebugLog.log("together", "$what: ${s ?: 0}")
                look()
            }
        }
        return true
    }

    // MARK: keeping to it

    private var line: Line? = null
    private var lengths = mapOf<String, Double>()
    private var ticking: Job? = null
    private var starting: Job? = null
    /** how often it was set anew without being there */
    private var sets = 0
    /** (looked at itself: a start that ends at once is over before `starting` is set, and nothing was ever started again) */
    private val starts: Boolean get() = starting?.isActive == true
    private var readied: String? = null
    /** the sound here was stopped by a call, a film or headphones coming out: only here, until it is played again */
    var away = false; private set
    /** how far off this device was when last looked at, in ms */
    private var off: Double? = null
    /** how long this phone takes from "play" to sound: learned from how far off it was after the last starts */
    private var lead = 60.0
    private var startedAt: Double? = null
    private var said = 0.0

    /** what the play button shows: whether it plays for everybody, not what this device's player does while the next song gets ready */
    var plays by mutableStateOf<Boolean?>(null); private set
    /** the host's sound was stopped by something else, and with it everybody's: when that was */
    private var stoppedAll: Double? = null

    /** The sound here was stopped by a call, another app, a film or headphones coming out. The host's stops it for everybody, anyone else's only here. */
    fun stopHere() {
        if (!on || applying) return
        if (host && !away && line?.let { place(it).playing } == true) {
            stoppedAll = ServerClock.host()
            DebugLog.log("together", "stopped here, as the host: for everybody")
            press("pause")
        }
        away = true; plays = null; starting?.cancel(); starting = null; PlayerModel.cancelStart()
    }
    /** True: it goes on along with the others. */
    fun goOn(): Boolean { if (!on || applying) return false; val was = away; away = false
        // (stopped for everybody by this device: on again for everybody, unless somebody has done that already)
        stoppedAll?.let { stoppedAll = null; if (line?.playing != true || ServerClock.host() - it < 2000) return press("play") }
        step(); return was || line?.playing == true
    }

    private fun set(l: Line?) {
        if (l != null && l == line) return
        val was = line
        line = l
        if (!away) plays = l?.playing
        // everybody is somewhere else now: a mix that went with it, or that nobody had time for, is offered anew from there
        val moved = was != null && l != null && was.copy(mix = l.mix) != l
        if (moved) { refused.clear(); offered = null }
        if (was?.mix != l?.mix) mixChanged(was?.mix, l?.mix, moved) else if (moved && l?.mix == null) PlayerModel.needPrep()
        // (only the mix is new, not where everybody is: nothing is set anew)
        if (was != null && l != null && !moved) return
        hold = 0.0; sets = 0
        starting?.cancel(); starting = null
        PlayerModel.cancelStart()
        step()
    }

    class Place(val key: String, val pos: Double, val playing: Boolean)
    private fun place(l: Line, t: Double? = ServerClock.now) = placeOf(l, t, base, lengths)
    /** Which song it is by now, and where in it (ms): songs follow each other without a word from the server. */
    fun placeOf(l: Line, t: Double?, order: List<String>, lengths: Map<String, Double>): Place {
        if (!l.playing || t == null) return Place(l.key, l.position, l.playing)
        var key = l.key; var pos = l.position + maxOf(0.0, t - l.at); var len = l.length; var n = 0
        val m = l.mix?.takeIf { it.on && l.repeat != "one" }
        if (m != null && m.from == key) len = m.out + m.length
        while (len > 0 && pos >= len && n++ < 1000) {
            pos -= len
            if (m != null && m.from == key) pos += m.into
            if (l.repeat == "one") continue
            val i = order.indexOf(key); if (i < 0) break
            key = if (i + 1 < order.size) order[i + 1] else if (l.repeat == "all") order[0] else return Place(order[0], 0.0, false)
            len = if (m != null && m.from == key) m.out + m.length else lengths[key] ?: 0.0
        }
        return Place(key, pos, true)
    }

    // MARK: songs that run into one another, on every device at the same moment

    /** the mixes played here, by their clip: a mix goes on being what plays until the song after it */
    private val rode = HashMap<String, Mixed>()
    /** not offered again for the same songs and devices: somebody couldn't */
    private val refused = HashSet<String>()
    private val answered = HashSet<String>()
    private var offered: String? = null
    private var offerAfter = 0.0
    /** songs are mixed here: one switch for everybody, where the server has it, else the host's own */
    val mixing: Boolean get() = room?.mixing ?: Settings.crossfade
    /** this device's DJ button does something */
    val mayMix: Boolean get() = on && (host || room?.mixing != null && (room?.owner == true || may))
    /** The DJ button. */
    fun switchMixing() {
        val m = room?.mixing
        if (m == null) { Settings.crossfade = !Settings.crossfade; djChanged(); return }
        room = room?.copy(mixing = !m)
        if (!m) { refused.clear(); offerAfter = 0.0 }
        press("mixing", mapOf("on" to !m))
        PlayerModel.needPrep()
    }
    /** this device is the one whose DJ button counts */
    val mixes: Boolean get() = host
    private fun pairKey(a: String, b: String) = (listOf(a, b) + room?.devices.orEmpty().map { it.id }.sorted()).joinToString("|")
    /** a mix is wanted from `a` to `b`: this device may offer it, or one was offered */
    fun wantsMix(a: Item, b: Item): Boolean {
        val x = a.tk; val y = b.tk
        if (!on || away || x == null || y == null) return false
        line?.mix?.let { if (it.from == x && it.to == y) return true }
        return mixes && mixing && pairKey(x, y) !in refused
    }
    fun agreed(clip: String) = on && line?.mix?.let { it.on && it.clip == clip } == true
    /** The DJ button was switched off: the mix that was offered is taken back. */
    fun djChanged() { if (mixes && !mixing && line?.mix != null) { offered = null; App.main { attempt { send("/Mix", "DELETE") } } } }

    /** This device has the mix ready to play (or, `clip` null, can't): said to the server, which waits for all of them. */
    fun ready(a: Item, b: Item, clip: String?, out: Double = Double.MAX_VALUE) {
        // (their keys in the queue as it is now: the mix may have been begun before anybody listened along)
        val p = PlayerModel; val u = p.queue.getOrNull(p.index); val v = p.queue.getOrNull(p.index + 1)
        if (!on || u?.id != a.id || v?.id != b.id) return
        val x = u.tk ?: return; val y = v.tk ?: return
        val m = line?.mix
        if (m != null && m.from == x && m.to == y) {
            if (!answered.add(m.id)) return
            val yes = clip == m.clip
            DebugLog.log("together", "mix ${if (yes) "ready here" else if (clip == null) "not possible here" else "is another clip here"}")
            App.main {
                try { val r = send("/Mix/Ready", "POST", mapOf("id" to m.id, "ready" to yes)); if ((r.rev ?: 0) > (room?.rev ?: 0)) look() }
                catch (e: CancellationException) { throw e } catch (e: Exception) { if (((e as? ApiError)?.status ?: 0) == 0) answered -= m.id else look() }
            }
            return
        }
        if (clip == null || !mixes || !mixing) return
        val pair = pairKey(x, y)
        // (while the mix before is still under way the song before counts: this one is offered once its own first song does)
        if (offered == pair || pair in refused || ServerClock.host() < offerAfter || line?.let { place(it) }?.let { it.key == x && out * 1000 - it.pos > 8000 } != true) return // (sooner than that the others can't have it in time)
        offered = pair
        App.main {
            try {
                val r = send("/Mix", "PUT", mapOf("from" to x, "to" to y, "clip" to clip)).room
                DebugLog.log("together", "mix offered")
                r?.timeline?.mix?.let { answered += it.id }
                r?.let { take(it) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                val why = (e as? ApiError)?.message
                DebugLog.log("together", "mix not taken: ${why ?: "no connection"}")
                offered = null; offerAfter = ServerClock.host() + 3000
                val s = (e as? ApiError)?.status ?: 0
                if (why in listOf("changed", "late", "off") || s == 0 || s >= 500) return@main // (changed meanwhile, or no answer: tried again)
                refused += pair
                if (why == "other_clip") p.forgetMixes()
                p.needPrep()
            }
        }
    }
    private fun mixChanged(was: Mixed?, m: Mixed?, moved: Boolean) {
        if (m != null && m.on) rode[m.clip] = m
        if (m != null && (was?.on != m.on || was.id != m.id)) DebugLog.log("together", if (m.on) "mix: everybody has it" else "mix: waiting for everybody")
        if (was != null && m == null && line?.key == was.from) { DebugLog.log("together", if (moved) "mix: dropped, moved" else "mix: dropped"); offered = null; if (!moved) refused += pairKey(was.from, was.to) }
        PlayerModel.needPrep()
    }

    /** Where that is in what plays here (ms): in a mix that is its own time, not a song's. Null: something else plays. */
    private fun spot(e: Place): Double? {
        val p = PlayerModel; val clip = p.rides ?: return if (p.current?.tk == e.key) e.pos else null
        val m = rode[clip] ?: return if (p.current?.tk == e.key) p.within(e.pos / 1000) * 1000 else null
        return if (e.key == m.from && e.pos >= m.out - 60) maxOf(0.0, e.pos - m.out) else if (e.key == m.to && e.pos >= m.into) m.length + e.pos - m.into else null
    }

    private var silent: Double? = null
    private var toldSlow = -1e9
    /** This device can't keep up (its song isn't there yet, or its connection is slow): it is told so itself, now and then, and nobody else is. */
    private fun watchSlow(waits: Boolean, now: Double) {
        silent = if (!waits) null else silent ?: now
        val late = silent?.let { now - it > 3000 } ?: false
        if (!late && !ServerClock.slow || now - toldSlow < 120_000 || Front.away) return
        toldSlow = now
        DebugLog.log("together", if (late) "slow: the song isn't in" else "slow: answers take long")
        Toast.say(if (late) "Your connection is slow. Still loading the song" else "Your connection is slow. This phone may be a little off", Ic.warning, "Slow connection")
    }

    private fun step() {
        val l = line; val zero = ServerClock.offset; val p = PlayerModel
        if (!on || away || l == null || zero == null || editing?.isActive == true || p.video != null || p.onTelevision) return
        val now = ServerClock.host(); val e = place(l)
        p.followRepeat(l.repeat ?: "none")
        plays = e.playing
        watchSlow(e.playing && l.at - zero < now && l.loading != true && p.exact == null && !starts, now)
        // (in the middle of a mix that isn't played here, as for a device that came later: silent until the next song, and in with it)
        val m = l.mix
        if (m != null && m.on && e.key == m.from && e.pos >= m.out && p.rides != m.clip && !p.mixBegins(m.clip)) {
            if (p.current?.tk == m.from && p.isPlaying && e.playing) return
            val i = p.queue.indexOfFirst { it.tk == m.to }; if (i < 0) return
            if (p.current?.tk != m.to) apply { p.go(i, m.into / 1000) }
            if (!e.playing || starts || !p.canStart) return
            starting = App.main {
                val ok = p.start(now + m.out + m.length - e.pos, lead) { h -> place(l, h + zero).let { if (it.key == m.to) it.pos else m.into } / 1000 }
                starting = null
                if (ok) { startedAt = ServerClock.host(); DebugLog.log("together", "in after the mix") }
            }
            return
        }
        val here = p.current?.tk
        if (p.adrift || spot(e) == null) {
            // (the change from one song to the next: the player makes it by itself, a moment before or after)
            val i = base.indexOf(here)
            if (!p.adrift && p.isPlaying && e.playing && i >= 0) {
                if (e.key != l.key && base.getOrNull(i + 1) == e.key && e.pos < 1500) return
                if (base.getOrNull(i - 1) == e.key && (lengths[e.key] ?: 0.0).let { it > 0 && it - e.pos < 1500 }) return
            }
            val to = p.queue.indexOfFirst { it.tk == e.key }; if (to < 0) return
            starting?.cancel(); starting = null
            apply { p.go(to, e.pos / 1000) }
        }
        if (!e.playing) { starting?.cancel(); starting = null; apply { p.rest((spot(e) ?: e.pos) / 1000) }; return }
        if (l.loading == true && readied != "${l.key}${l.at}" && p.canStart) { readied = "${l.key}${l.at}"; App.main { attempt { send("/Ready", "POST", mapOf("key" to l.key)) } } }
        if (starts) return
        val x = p.exact
        // (it plays already, and is on its way to be there at that moment: only what is counted from is new, and nothing is set anew)
        val ahead = l.at - zero - now
        if (ahead > 0 && !holding && !p.adrift && x != null) spot(Place(l.key, l.position, true))?.let { if (abs(x * 1000 - (it - ahead)) < 25) return }
        if (ahead <= 0 && !holding && x != null) {
            // (looked at just now, against where it should be just now)
            val d = x * 1000 - place(l, ServerClock.host() + zero).let { spot(it) ?: it.pos }
            off = d
            startedAt?.let { if (now - it < 1000) return; startedAt = null; if (abs(d) < 1500) lead = (lead - d).coerceIn(0.0, 1500.0); DebugLog.log("together", "started %.0f ms off, lead now %.0f".format(d, lead)) }
            if (now - said > 5000) { said = now; DebugLog.log("together", "off %.0f ms%s".format(d, if (p.rides != null) ", in a mix" else "")) }
            // (a little off: a touch faster or slower until it fits, rather than a gap)
            if (abs(d) < (if (p.speed != 1f) 10 else 25)) { p.nudge(1f); return }
            if (abs(d) < 100) sets = 0
            // (a phone that starts its sound late each time isn't set again for ever, with a gap every time: it catches up)
            if (abs(d) < 300 || sets >= 3 && abs(d) < 2500) { val by = if (abs(d) < 60) 0.03f else 0.06f; p.nudge(if (d > 0) 1 - by else 1 + by); return }
            sets++
            DebugLog.log("together", "off by %.0f ms: set again".format(d))
        }
        if (!p.canStart || holding) return // (still on its way: with the next look)
        starting = App.main {
            val ok = p.start(maxOf(now, l.at - zero), lead) { h -> place(l, h + zero).let { spot(it) ?: if (it.key == e.key) it.pos else 0.0 } / 1000 }
            starting = null
            if (ok) startedAt = ServerClock.host()
        }
    }
}

/** Joining somebody's invitation, with its code. */
@Composable
fun JoinSheet() {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true); val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    val context = androidx.compose.ui.platform.LocalContext.current; val camera = remember { Scan.camera(context) }
    // (the boxes for the code, in place of the camera)
    var manual by remember { mutableStateOf(camera == null) }
    // (what was last read: a picture held before the camera is read many times a second)
    var seen by remember { mutableStateOf<Pair<Map<String, Any?>, Long>?>(null) }
    LaunchedEffect(Unit) { Together.askDigits() }
    LaunchedEffect(Together.failed) { if (Together.failed != null) code = "" }
    ModalBottomSheet({ Together.open = false }, sheetState = state, containerColor = hex(0x121214), shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 20.dp).navigationBarsPadding().imePadding(), Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt("Join Invitation", q(22, Pink), Modifier.weight(1f))
                Box(Modifier.tap(label = "Close") { scope.launch { state.hide(); Together.open = false } }.size(40.dp), Alignment.Center) { Box(Modifier.size(34.dp).background(SurfaceHi, CircleShape), Alignment.Center) { Sym(Ic.close, 18, MidText) } }
            }
            when (val s = Together.stage) {
                is Together.Stage.Found -> { Who(if (s.own) "Your other device" else s.name, "Listen together"); Wide("Join", Color.Black, Color.White) { Together.join() } }
                is Together.Stage.Waiting -> { Who(s.name.ifEmpty { "Your other device" }, "Connecting"); Wide("Cancel", Danger, SurfaceHi) { Together.cancel(); code = "" } }
                else -> {
                    if (camera == null) Txt("Manual Code", q(16, MidText), Modifier.padding(start = 16.dp).offset(y = 4.dp))
                    if (camera != null && !manual) {
                        Finder(camera, s is Together.Stage.Typing) { t ->
                            val c = Scan.invitation(t); val now = SystemClock.elapsedRealtime()
                            if (c != null && seen.let { it == null || it.first != c || now - it.second > 4000 }) { seen = c to now; DebugLog.log("scan", "an invitation"); Together.joinWith(c) }
                        }
                        Wide("Manual Code", Color.White, SurfaceHi) { Together.typing(); manual = true }
                    } else Tiles(code, s is Together.Stage.Looking) { c ->
                        val t = Together.clean(c, Together.digits)
                        if (t != code) { code = t; if (t.length == Together.digits || Together.digits == 0 && t.length == 6) Together.join(t) else if (t.isNotEmpty()) Together.typing() }
                    }
                    if (camera != null && manual) Wide("Scan QR Code", Color.White, SurfaceHi) { manual = false; code = ""; Together.typing() }
                    if (Together.other != null) { Wide("Join Your Other Device", Color.Black, Color.White) { Together.joinOther() } }
                }
            }
            Together.failed?.let { Txt(it, q(14, Danger), Modifier.align(Alignment.CenterHorizontally)) }
        }
    }
}
@Composable
private fun Tiles(code: String, busy: Boolean, typed: (String) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    // (there is nothing else to do here: the keyboard comes with the boxes)
    val here = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { delay(350); runCatching { here.requestFocus() } }
    BasicTextField(code, typed, Modifier.fillMaxWidth().focusRequester(here).onFocusChanged { focused = it.isFocused }.semantics { contentDescription = "Manual Code" }, singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = if (Together.digits > 0) KeyboardType.Number else KeyboardType.Ascii)) { field ->
        Box(contentAlignment = Alignment.Center) {
            Box(Modifier.size(1.dp)) { field() }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally)) {
                for (i in 0 until if (Together.digits > 0) Together.digits else 6) Box(Modifier.weight(1f, false).widthIn(max = 46.dp).fillMaxWidth().height(56.dp).background(SurfaceHi, RoundedCornerShape(14.dp))
                    .then(if (focused && i == code.length) Modifier.border(1.5.dp, Pink, RoundedCornerShape(14.dp)) else Modifier), Alignment.Center) { Txt(code.getOrNull(i)?.toString() ?: "", q(28, if (busy) DimText else Color.White)) }
            }
        }
    }
}
@Composable
private fun Who(name: String, sub: String) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
    Box(Modifier.padding(bottom = 8.dp).size(64.dp).background(SurfaceHi, CircleShape), Alignment.Center) { Sym(Ic.people, 30, Pink) }
    Txt(name, q(22, Color.White), lines = 1); Txt(sub, q(15, DimText))
}
@Composable
private fun Wide(t: String, c: Color, back: Color, f: () -> Unit) = Box(Modifier.tap(label = t, action = f).fillMaxWidth().height(48.dp).background(back, CircleShape).padding(horizontal = 16.dp), Alignment.Center) { Txt(t, q(16, c), lines = 1) }
