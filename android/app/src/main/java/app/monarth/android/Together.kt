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
        offset = middle(got.map { it.trip to it.off })
    }
    /** (trip, offset) of each answer: the offset to go by */
    fun middle(all: List<Pair<Double, Double>>): Double { val best = all.sortedBy { it.first }.take(3).map { it.second }.sorted(); return best[best.size / 2] }
}

object Together {
    @Serializable data class Line(val key: String, val playing: Boolean, val loading: Boolean? = null, val position: Double, val at: Double, val length: Double, val repeat: String? = null)
    @Serializable data class Song(val key: String, val itemId: String? = null, val title: String? = null, val artist: String? = null, val external: Boolean? = null, val length: Double? = null, val rid: String? = null)
    @Serializable data class Device(val id: String, val you: Boolean? = null, val owner: Boolean? = null, val fill: Boolean? = null)
    @Serializable data class Playing(val title: String? = null, val artist: String? = null)
    @Serializable data class Room(val id: String, val rev: Int, val queueRev: Int, val owner: Boolean, val name: String? = null, @SerialName("in") val inside: Boolean, val devices: List<Device>? = null,
                                  val may: String? = null, val timeline: Line? = null, val queue: List<Song>? = null, val song: Playing? = null)
    @Serializable private data class Answer(val room: Room? = null, val state: String? = null, val name: String? = null, val own: Boolean? = null, val secret: String? = null, val rev: Int? = null, val queueRev: Int? = null)

    var room by mutableStateOf<Room?>(null); private set
    /** this device listens along */
    val on: Boolean get() = room?.inside == true
    /** a guest in somebody else's room */
    val guest: Boolean get() = on && room?.owner == false
    val may: Boolean get() = room?.may == "control"
    /** a guest who may not touch the playback */
    val locked: Boolean get() = on && room?.may == "none"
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
    fun join(c: String) { code = mapOf("code" to c); stage = Stage.Looking; failed = null; enter("") }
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
        val now = p.now; val playing = p.isPlaying
        tagAll()
        val from = maxOf(0, p.index - 20)
        try {
            send("", "POST", mapOf("songs" to p.queue.drop(from).take(400).map(::tell), "index" to p.index - from, "position" to (now * 1000).toLong(), "playing" to playing, "repeat" to if (p.repeatMode == "off") "none" else p.repeatMode)).room?.let { enter(it) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if ((e as? ApiError)?.status == 409) attempt { send("/Join", "POST", emptyMap()) }?.room?.takeIf { it.inside }?.let { enter(it) } }
    }

    private fun enter(r: Room) {
        DebugLog.log("together", "in, ${if (r.owner) "as the host" else "as a guest"}, ${r.queue?.size ?: 0} songs")
        ServerClock.start(); SongCache.together = true
        away = false; line = null; base = emptyList()
        if (!r.owner) PlayerModel.more = null
        room = r
        PlayerModel.needPrep() // (no join from here on)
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
        room = null; line = null; base = emptyList()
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

    @Serializable private data class Told(val room: String? = null, val rev: Int? = null, val queueRev: Int? = null, val timeline: Line? = null, val want: Boolean? = null, val ended: Boolean? = null, val left: String? = null)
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
        if (m.queueRev != null && m.queueRev != r.queueRev) App.main { look() } // (its queue first: the song may not be in this one)
        else if (m.left == null) set(m.timeline)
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
        if (editing != null) { set(r.timeline); return } // (a change made here is on its way: its answer brings the queue)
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
        if (what == "seek" && may) hold = ServerClock.host() + 1500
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
    private var readied: String? = null
    /** the sound here was stopped by a call, a film or headphones coming out: only here, until it is played again */
    var away = false; private set
    /** how far off this device was when last looked at, in ms */
    private var off: Double? = null
    /** how long this phone takes from "play" to sound: learned from how far off it was after the last starts */
    private var lead = 60.0
    private var startedAt: Double? = null
    private var said = 0.0

    fun stopHere() { if (!on || applying) return; away = true; starting?.cancel(); starting = null; PlayerModel.cancelStart() }
    /** True: it goes on along with the others. */
    fun goOn(): Boolean { if (!on || applying) return false; val was = away; away = false; step(); return was || line?.playing == true }

    private fun set(l: Line?) {
        if (l != null && l == line) return
        line = l; hold = 0.0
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
        while (len > 0 && pos >= len && n++ < 1000) {
            pos -= len
            if (l.repeat == "one") continue
            val i = order.indexOf(key); if (i < 0) break
            key = if (i + 1 < order.size) order[i + 1] else if (l.repeat == "all") order[0] else return Place(order[0], 0.0, false)
            len = lengths[key] ?: 0.0
        }
        return Place(key, pos, true)
    }

    private fun step() {
        val l = line; val zero = ServerClock.offset; val p = PlayerModel
        if (!on || away || l == null || zero == null || editing != null || p.video != null || p.onTelevision) return
        val now = ServerClock.host(); val e = place(l)
        p.followRepeat(l.repeat ?: "none")
        val here = p.current?.tk
        if (here != e.key) {
            // (the change from one song to the next: the player makes it by itself, a moment before or after)
            val i = base.indexOf(here)
            if (p.isPlaying && e.playing && i >= 0) {
                if (e.key != l.key && base.getOrNull(i + 1) == e.key && e.pos < 1500) return
                if (base.getOrNull(i - 1) == e.key && (lengths[e.key] ?: 0.0).let { it > 0 && it - e.pos < 1500 }) return
            }
            val to = p.queue.indexOfFirst { it.tk == e.key }; if (to < 0) return
            starting?.cancel(); starting = null
            apply { p.go(to, e.pos / 1000) }
        } else if (p.inMix) apply { p.go(p.index, e.pos / 1000) } // (what was being mixed as this began)
        if (!e.playing) { starting?.cancel(); starting = null; apply { p.rest(e.pos / 1000) }; return }
        if (l.loading == true && readied != "${l.key}${l.at}" && p.canStart) { readied = "${l.key}${l.at}"; App.main { attempt { send("/Ready", "POST", mapOf("key" to l.key)) } } }
        if (starting != null) return
        val x = p.exact
        if (l.at - zero - now <= 0 && !holding && x != null) {
            // (looked at just now, against where it should be just now)
            val d = x * 1000 - place(l, ServerClock.host() + zero).pos
            off = d
            startedAt?.let { if (now - it < 1000) return; startedAt = null; if (abs(d) < 500) lead = (lead - d).coerceIn(0.0, 400.0); DebugLog.log("together", "started %.0f ms off, lead now %.0f".format(d, lead)) }
            if (now - said > 5000) { said = now; DebugLog.log("together", "off %.0f ms".format(d)) }
            // (a little off: a touch faster or slower until it fits, rather than a gap)
            if (abs(d) < (if (p.speed != 1f) 10 else 25)) { p.nudge(1f); return }
            if (abs(d) < 300) { val by = if (abs(d) < 60) 0.03f else 0.06f; p.nudge(if (d > 0) 1 - by else 1 + by); return }
            DebugLog.log("together", "off by %.0f ms: set again".format(d))
        }
        if (!p.canStart || holding) return // (still on its way: with the next look)
        starting = App.main {
            val ok = p.start(maxOf(now, l.at - zero), lead) { h -> place(l, h + zero).let { if (it.key == e.key) it.pos / 1000 else 0.0 } }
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
                    Txt("Manual Code", q(16, MidText), Modifier.padding(start = 16.dp).offset(y = 4.dp))
                    Tiles(code, s is Together.Stage.Looking) { c ->
                        val t = Together.clean(c, Together.digits)
                        if (t != code) { code = t; if (t.length == Together.digits || Together.digits == 0 && t.length == 6) Together.join(t) else if (t.isNotEmpty()) Together.typing() }
                    }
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
    BasicTextField(code, typed, Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.semantics { contentDescription = "Manual Code" }, singleLine = true,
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
