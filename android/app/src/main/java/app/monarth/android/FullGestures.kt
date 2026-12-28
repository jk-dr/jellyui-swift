package app.monarth.android

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// What the full screen's swipes mean, worked out from numbers alone (in dp), apart from the drawing.

/** A swipe that opens or closes the full screen had turned round when the finger let go: moving back, or already a good part of the
 *  way back. `speed`: how much further it would have gone on its way (negative: back). */
fun turnedBack(now: Float, peak: Float, speed: Float): Boolean = speed < -30 || (speed < 90 && now < peak * 0.7f)
/** where a finger let go of at this speed (dp a second) would have ended up, past where it is */
fun coast(v: Float): Float = v / 4

/** The queue's geometry: how far the controls have risen at a level (0 closed, 1 small, 2 full), and where the list sits. */
class QGeo(val H: Float, val top: Float, val bottom: Float, /** the height of the controls, and where the lyrics end above them */ val foot: Float = 222f) {
    // (in a very low window no further than the header)
    val lift = min(H * 0.27f, H - foot - bottom - top - 66).coerceAtLeast(1f)
    /** the progress bar's end, over the controls' own bottom */
    val bar = foot - 91
    val qtop = top + 12
    val range = max(1f, H - qtop - lift - 4 - bottom)
    /** how far the controls have risen at level p */
    fun lifted(p: Float): Float = if (p <= 1) lift * max(0f, p) else lift + range * min(1f, p - 1)
    /** the level for a rise of l */
    fun level(l: Float): Float = if (l <= lift) max(0f, l / lift) else min(2f, 1 + (l - lift) / range)
    /** the list's offset from its full-queue place */
    fun listY(p: Float): Float = if (p <= 1) range + lift * (1 - max(0f, p)) else range * (2 - min(2f, p))
}

/** The cover's two places: small in the header over the lyrics, large in the middle without them. */
class Places(val small: Rect, val large: Rect) {
    companion object {
        fun side(W: Float, room: Float) = max(72f, min(420f, min(W * 0.82f, room - 90)))
        fun of(W: Float, g: QGeo, qp: Float, nameH: Float) = of(W, g, qp.coerceIn(0f, 1f), max(0f, g.lifted(qp) - g.lift), nameH)
        /** `low`: how much of the way to the small queue has been gone, `up`: how far it all rides up past that */
        fun of(W: Float, g: QGeo, low: Float, up: Float, nameH: Float): Places {
            val room = g.H - (g.top + 64) - (g.foot + g.bottom + low * g.lift)
            val side = side(W, room); val x = (W - side) / 2; val y = g.top + 64 + (room - nameH - side) / 2 - up
            return Places(Rect(16f, g.top + 14 - up, 60f, g.top + 58 - up), Rect(x, y, x + side, y + side))
        }
    }
}

/** Where a drag takes the small cover: twice its size, from the screen's left edge to the first letters of the name, down to the lyrics. */
fun reach(small: Rect) = Rect(0f, small.top - 14, small.right + 28, small.bottom + 22)

/** The cover held by a finger. `v`: from its small place (0) to its large one (1); `drift`: how far off the line between them. */
class Held(val v: Float, val drift: Offset)
class Grab(val from: Rect, val to: Rect, val wasLarge: Boolean, start: Offset) {
    /** the spot of the cover the finger has hold of: its own, or the nearest on the cover when it set off beside it */
    private val at = Offset(start.x.coerceIn(from.left, from.right), start.y.coerceIn(from.top, from.bottom))
    private val gx = (at.x - from.left) / from.width
    private val gy = (at.y - from.top) / from.height

    /** how much of the way to the cover's other place a movement of the finger is (1: all of it) */
    fun along(t: Offset): Float {
        val x = to.left + gx * to.width - at.x; val y = to.top + gy * to.height - at.y
        return (t.x * x + t.y * y) / max(1f, x * x + y * y)
    }

    /** with the finger moved this far: along the way to its other place, the same spot of the cover stays under it */
    fun hold(t: Offset, canLyrics: Boolean): Held {
        var done = along(t).coerceIn(0f, 1f)
        val stuck = wasLarge && !canLyrics
        // no lyrics to go to: it sets off that way, but on a short rubber band, and springs back when let go of
        if (stuck) done = 0.14f * (1 - 1 / (1 + done * 0.5f / 0.14f))
        val side = from.width + (to.width - from.width) * done
        val c = Offset(at.x + t.x + (0.5f - gx) * side, at.y + t.y + (0.5f - gy) * side)
        // off the line between its two places it pulls back like a rubber band: the further the finger strays, the less the cover
        // goes with it, never more than 56 (24 with no lyrics to go to)
        val dx = c.x - (from.center.x + (to.center.x - from.center.x) * done); val dy = c.y - (from.center.y + (to.center.y - from.center.y) * done)
        val give = 0.55f / (1 + hypot(dx, dy) * 0.55f / (if (stuck) 24f else 56f))
        return Held(if (wasLarge) 1 - done else done, Offset(dx * give, dy * give))
    }

    /** A third of the way is enough, and a flick counts for where it would have gone; moving back as it is let go, it goes back.
     *  Says whether the cover ends large. */
    fun endsLarge(t: Offset, v: Offset): Boolean {
        val now = along(t); val then = along(Offset(t.x + coast(v.x), t.y + coast(v.y)))
        return if (then > 0.35f && then > now - 0.1f) !wasLarge else wasLarge
    }
}

/** The level the queue settles on when a swipe is let go. `base`: where it began, `peak`: the highest it was pulled, `at`: where it
 *  is, `speed`: how much further the finger would have gone (down is positive), `high`: the finger is near the top of the screen. */
class QueueEnd(val level: Float, val elastic: Boolean)
fun queueEnd(base: Float, peak: Float, at: Float, speed: Float, high: Boolean = false): QueueEnd {
    val flick = abs(speed) > 90
    // a flick goes on the way the finger was moving as it let go (not by where the drag began: pulled up from the small queue and
    // flicked back down, it still opened the full one)
    val up = speed < 0
    var to = at.roundToInt().toFloat()
    if (flick) to = if (up) min(2f, min(base + 1, ceil(at))) else max(0f, max(base - 1, floor(at)))
    // one long swipe, from no queue to near the top of the screen: the full queue, not only the next level
    if (base == 0f && (at >= 1.5f || (high && at > 1.1f))) to = 2f
    // a really quick swipe up from no queue goes all the way too, however short it was (about 2400 dp a second)
    if (base == 0f && speed < -600) to = 2f
    // let go while moving back to where it came from: it goes there, at any speed
    if ((at > base + 0.02f && speed > 30) || (at < base - 0.02f && speed < -30)) to = base
    // on the way to the full queue and brought back: the small queue, however far down the finger ends
    if (base == 1f && peak > 1.08f && !(flick && up)) to = max(1f, to)
    return QueueEnd(to, to == 1f && ((flick && up) || (base == 1f && peak > 1.08f)))
}

/** What the swipes read and move on the full screen. */
interface FullStage {
    val W: Float
    val geo: QGeo
    val qp: Float
    val atRest: Boolean
    val showsLyrics: Boolean
    val canLyrics: Boolean
    fun places(): Places
    /** the cover can be dragged between two places */
    val carries: Boolean get() = true
    /** a layout with its own rule for where a swipe may begin */
    fun ownZone(p: Offset): Zone? = null
    /** the queue follows the finger to this level; it springs back to a level. (`holds`: pulled up from no queue, the page above the
     *  controls stops at the small queue's height) */
    fun dragQueue(level: Float, holds: Boolean)
    fun returnQueue(level: Float)
    fun setQueue(level: Float, elastic: Boolean)
    fun dragSheet(y: Float)
    fun endSheet(close: Boolean)
    /** true while a finger rests on the large cover or carries it */
    fun lift(on: Boolean)
    fun carry(h: Held)
    fun settle(large: Boolean)
}

/** Where a touch may begin a swipe of the screen (rather than scroll the lyrics or the songs). */
enum class Zone { none, all, /** the cover is not taken from here */ noCover, /** only a swipe down, which closes the screen */ down }
fun zoneAt(p: Offset, s: FullStage): Zone {
    s.ownZone(p)?.let { return it }
    val g = s.geo; val L = g.lifted(s.qp); val low = min(L, g.lift); val up = max(0f, L - g.lift)
    if (s.qp >= 1.5f) return if (p.y in g.qtop + g.listY(s.qp)..g.qtop + g.listY(s.qp) + 52) Zone.noCover else Zone.none
    val floor = g.H - L - 4 - g.bottom // the controls end here, and the small queue's list begins
    if (p.y > floor) return Zone.none
    if (p.y > floor - g.foot) {
        // the progress bar keeps its own touches
        val bar = g.H - L - g.bar - g.bottom - BAR_FOOT
        return if (p.y in bar - 40..bar) Zone.none else Zone.all
    }
    if (!s.showsLyrics) return Zone.all
    if (reach(s.places().small).contains(p)) return Zone.all
    if (p.y < g.top + 64 - up) return if (p.y > g.top + 8 - up) Zone.all else Zone.none
    // the strip down the right edge: the lines stop 92 from it, so the strip takes all of that empty margin
    // (and what is beside the column, in a window wider than it)
    return if ((p.x > s.W - 88 || p.x < 0) && p.y < g.H - g.foot - g.bottom - low) Zone.all else Zone.none
}
/** what stands under the progress bar's own 40: its times */
const val BAR_FOOT = 8f

/** One finger's swipe over the full screen. A swipe DOWN drags the whole screen down (queue closed) or lowers the queue a level; a
 *  swipe UP raises the queue a level; a drag of the cover carries it to its other place. Everything follows the finger; letting go
 *  settles on the nearest level (a flick goes on to the next one). */
class FullSwipe(private val s: FullStage, private val start: Offset, private val zone: Zone) {
    enum class Mode { undecided, sheet, queue, cover, /** the cover's song changed under the finger */ over }
    var mode = Mode.undecided; private set
    private val base = s.qp.coerceIn(0f, 2f).roundToInt().toFloat()
    private var qPeak = base
    private var pull = 0f
    private var grab: Grab? = null
    private var armed = false
    private val edge = start.y > s.geo.H - 44
    /** the finger is this swipe's: nothing under it hears of it any more */
    val taken: Boolean get() = mode != Mode.undecided || armed

    /** A finger resting on the large cover picks it up: any way it moves now takes the cover along (a quick swipe there still raises
     *  the queue or closes the screen). */
    fun rests(): Boolean {
        if (mode != Mode.undecided || zone != Zone.all || !s.carries || s.showsLyrics || s.qp >= 1.2f || !s.atRest || !s.places().large.contains(start)) return false
        armed = true; s.lift(true)
        return true
    }

    /** the song on the cover changed while it was held: it is let go of */
    fun songChanged() { if (mode == Mode.cover) { mode = Mode.over; s.lift(false) } }

    private fun takesCover(t: Offset): Boolean {
        if (zone != Zone.all || !s.carries || s.qp >= 1.2f || !s.atRest) return false
        if (s.showsLyrics) return reach(s.places().small).contains(start) && t.y > -abs(t.x)
        if (!s.places().large.contains(start)) return false
        // anything that leans left; only a clear swipe up (within 14 degrees of straight, or leaning right) is the queue, straight
        // down closes the screen
        return armed || (t.x < 0 && (if (t.y < 0) -t.x > 0.25f * -t.y else -t.x > 1.5f * t.y))
    }
    /** a swipe up on the large cover that has not come far enough to tell which way it goes (its first few points are unsteady) */
    private fun unsure(t: Offset) = zone == Zone.all && s.carries && !armed && !s.showsLyrics && s.qp < 1.2f && t.y < 0 && t.getDistance() < 16 && s.places().large.contains(start)

    private fun carry(t: Offset) {
        val g = grab ?: s.places().let { p -> if (s.showsLyrics) Grab(p.small, p.large, false, start) else Grab(p.large, p.small, true, start) }.also { grab = it; s.lift(true) }
        s.carry(g.hold(t, s.canLyrics))
    }

    fun move(t: Offset) {
        if (mode == Mode.over) return
        if (mode == Mode.undecided) {
            if (!armed && t.getDistance() < 8) return
            if (unsure(t)) return
            if (takesCover(t)) mode = Mode.cover
        } else if (mode == Mode.queue && t.y < 0 && t.y > -110 && -t.x > 0.4f * -t.y && takesCover(t)) {
            // it set off as a swipe up and turned towards the corner: the queue goes back down, the cover comes along
            mode = Mode.cover; s.returnQueue(base)
        }
        if (mode == Mode.cover) { carry(t); return }
        if (mode == Mode.undecided) {
            if (abs(t.x) > abs(t.y) * 1.5f) return
            if (zone == Zone.down) { if (t.y <= 0) return; mode = Mode.sheet }
            // over the small queue, only a swipe down from the very top (above the large cover, beside the small one) closes the
            // player; from the cover, the lyrics or lower, it puts the queue away
            else mode = if (t.y > 0 && (base == 0f || (base == 1f && start.y < s.geo.top + 64))) Mode.sheet else if (t.y < 0 && edge) return else Mode.queue
        }
        if (mode == Mode.sheet) { pull = max(pull, t.y); s.dragSheet(max(0f, t.y)) }
        else { val l = s.geo.level(s.geo.lifted(base) - t.y); qPeak = max(qPeak, l); s.dragQueue(l, base == 0f) }
    }

    /** let go, `v` dp a second */
    fun end(t: Offset, v: Offset) {
        val speed = coast(v.y)
        when (mode) {
            Mode.cover -> { s.lift(false); grab?.let { s.settle(it.endsLarge(t, v)) } }
            // brought back up before letting go: it stays open, however far down it had been
            Mode.sheet -> s.endSheet(!turnedBack(t.y, pull, speed) && (t.y > 90 || (abs(speed) > 90 && t.y > 30)))
            Mode.queue -> { val e = queueEnd(base, qPeak, s.geo.level(s.geo.lifted(base) - t.y), speed, start.y + t.y < s.geo.H * 0.25f); s.setQueue(e.level, e.elastic) }
            else -> if (armed) s.lift(false)
        }
    }
    /** (a drag the system cut short: everything goes back) */
    fun cancel() {
        when (mode) { Mode.cover -> { s.lift(false); grab?.let { s.settle(it.wasLarge) } }; Mode.sheet -> s.endSheet(false); Mode.queue -> s.setQueue(base, false); else -> if (armed) s.lift(false) }
    }
}
