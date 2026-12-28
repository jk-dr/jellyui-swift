package app.monarth.android

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The swipes of the full screen, on a 400 x 900 one. */
class FullGesturesTest {
    private class Stage : FullStage {
        override val W = 400f
        override val geo = QGeo(900f, 40f, 24f)
        override var qp = 0f
        override var atRest = true
        override var showsLyrics = true
        override var canLyrics = true
        var sheet = 0f; var closed: Boolean? = null; var set: Float? = null; var elastic = false; var held: Held? = null; var large: Boolean? = null; var up = false
        override fun places() = Places.of(W, geo, qp, 81f)
        override fun dragQueue(level: Float, holds: Boolean) { qp = level }
        override fun returnQueue(level: Float) { qp = level }
        override fun setQueue(level: Float, elastic: Boolean) { set = level; this.elastic = elastic }
        override fun dragSheet(y: Float) { sheet = y }
        override fun endSheet(close: Boolean) { closed = close }
        override fun lift(on: Boolean) { up = on }
        override fun carry(h: Held) { held = h }
        override fun settle(large: Boolean) { this.large = large }
    }
    /** a drag through these points, let go at this speed */
    private fun Stage.drag(from: Offset, a: Offset, b: Offset? = null, v: Offset = Offset.Zero, rest: Boolean = false): FullSwipe {
        val s = FullSwipe(this, from, zoneAt(from, this))
        if (rest) s.rests()
        s.move(a); b?.let(s::move); s.end(b ?: a, v)
        return s
    }
    private val strip = Offset(380f, 400f); private val controls = Offset(200f, 800f); private val small = Offset(30f, 70f)

    @Test fun geometry() { // the iPhone app's numbers
        val g = QGeo(900f, 40f, 24f)
        for ((want, got) in listOf(243f to g.lift, 577f to g.range, 121.5f to g.lifted(0.5f), 531.5f to g.lifted(1.5f), 0.41152263f to g.level(100f), 1.4454073f to g.level(500f), 747.1f to g.listY(0.3f), 230.8f to g.listY(1.6f))) assertEquals(want, got, 0.001f)
    }

    @Test fun turnedRound() {
        assertTrue(turnedBack(100f, 100f, -40f)); assertTrue(turnedBack(60f, 100f, 0f)); assertFalse(turnedBack(60f, 100f, 100f)); assertFalse(turnedBack(80f, 100f, 0f))
    }

    @Test fun whereTheQueueSettles() {
        fun e(base: Float, peak: Float, at: Float, speed: Float) = queueEnd(base, peak, at, speed).let { it.level to it.elastic }
        assertEquals(1f to true, e(0f, 0.3f, 0.3f, -200f)) // a flick up: the small queue, with a bounce
        assertEquals(0f to false, e(0f, 0.3f, 0.3f, 0f)); assertEquals(1f to false, e(0f, 0.6f, 0.6f, 0f))
        assertEquals(0f to false, e(0f, 0.6f, 0.6f, 60f)) // moving back as it was let go
        assertEquals(1f to true, e(1f, 1.4f, 1.2f, 200f)) // pulled up and flicked back down: small, not full
        assertEquals(1f to true, e(1f, 1.4f, 0.6f, 300f)); assertEquals(2f to false, e(1f, 1.3f, 1.3f, -200f))
        assertEquals(0f to false, e(1f, 1f, 0.7f, 200f)); assertEquals(1f to false, e(2f, 2f, 1.4f, 100f))
        // one long swipe from no queue, slow or fast, reaches the full queue; brought back down it does not
        assertEquals(2f to false, e(0f, 1.7f, 1.7f, -300f)); assertEquals(2f to false, e(0f, 1.6f, 1.6f, 0f))
        assertEquals(QueueEnd(2f, false).level, queueEnd(0f, 1.4f, 1.4f, -300f, high = true).level, 0f)
        // however quick, a swipe that isn't long stops at the small queue
        assertEquals(1f, queueEnd(0f, 0.6f, 0.6f, -700f).level, 0f)
        assertEquals(1f, queueEnd(0f, 1.2f, 1.2f, -2000f, high = true).level, 0f)
        assertEquals(1f, queueEnd(0f, 1.45f, 1.45f, -2000f).level, 0f)
        assertEquals(1f, queueEnd(0f, 0.6f, 0.6f, -400f).level, 0f)
        assertEquals(0f, queueEnd(1f, 1f, 0.5f, 700f).level, 0f)
        assertEquals(1f to true, e(0f, 1.2f, 1.2f, -300f)); assertEquals(0f to false, e(0f, 1.7f, 1.6f, 200f))
    }

    @Test fun zones() {
        val s = Stage()
        assertEquals(Zone.none, zoneAt(Offset(150f, 400f), s)) // the lyrics scroll
        assertEquals(Zone.all, zoneAt(strip, s)); assertEquals(Zone.all, zoneAt(small, s)); assertEquals(Zone.all, zoneAt(controls, s))
        assertEquals(Zone.none, zoneAt(Offset(200f, 900f - 24 - 131 - 8 - 20), s)) // the progress bar
        s.showsLyrics = false; assertEquals(Zone.all, zoneAt(Offset(150f, 400f), s))
        s.qp = 1f; assertEquals(Zone.none, zoneAt(Offset(200f, 700f), s)) // the small queue's songs
        s.qp = 2f; assertEquals(Zone.none, zoneAt(Offset(200f, 400f), s)); assertEquals(Zone.noCover, zoneAt(Offset(200f, 70f), s))
    }

    @Test fun downClosesUpOpensTheQueue() {
        Stage().run { drag(strip, Offset(0f, 40f), Offset(0f, 120f)); assertEquals(120f, sheet, 0f); assertEquals(true, closed) }
        Stage().run { drag(strip, Offset(0f, 40f), v = Offset(0f, 800f)); assertEquals(true, closed) }
        Stage().run { drag(strip, Offset(0f, 300f), Offset(0f, 100f)); assertEquals(false, closed) } // brought back up
        Stage().run { drag(strip, Offset(0f, 200f), v = Offset(0f, -400f)); assertEquals(false, closed) }
        Stage().run { drag(controls, Offset(0f, -60f), v = Offset(0f, -1000f)); assertEquals(1f, set!!, 0f); assertTrue(elastic) }
        Stage().run { drag(controls, Offset(0f, 100f - controls.y), v = Offset(0f, -1500f)); assertEquals(2f, set!!, 0f) } // all the way up
        Stage().run { qp = 1f; drag(Offset(200f, 300f), Offset(0f, 60f), v = Offset(0f, 900f)); assertEquals(0f, set!!, 0f); assertEquals(null, closed) } // only the queue
        Stage().run { qp = 1f; drag(Offset(300f, 70f), Offset(0f, 60f), v = Offset(0f, 900f)); assertEquals(true, closed) }
        Stage().run { assertFalse(drag(strip, Offset(3f, 4f)).taken); assertEquals(null, set) } // a tap
    }

    @Test fun theCoverFollowsTheFinger() {
        val s = Stage(); val p = s.places(); val way = p.large.center - p.small.center
        val g = Grab(p.small, p.large, false, p.small.center)
        val h = g.hold(way, true); assertEquals(1f, h.v, 0.001f); assertEquals(0f, h.drift.getDistance(), 0.01f)
        val half = g.hold(way * 0.5f, true); assertEquals(0.5f, half.v, 0.001f); assertEquals(0f, half.drift.getDistance(), 0.01f)
        assertTrue(g.hold(Offset(way.y, -way.x) * 3f, true).drift.getDistance() < 56f) // off the path: a rubber band
        assertTrue(g.endsLarge(way * 0.4f, Offset.Zero)); assertFalse(g.endsLarge(way * 0.3f, Offset.Zero)); assertTrue(g.endsLarge(way * 0.2f, way))
        assertFalse(g.endsLarge(way * 0.6f, way * -1f)) // moving back
        // no lyrics to go to: a short way, and no further
        val b = Grab(p.large, p.small, true, p.large.center); val stuck = b.hold(way * -1f, false)
        assertTrue(stuck.v > 0.86f); assertTrue(stuck.drift.getDistance() < 24f)
    }

    @Test fun whoTakesTheCover() {
        Stage().run { drag(small, Offset(20f, 30f), Offset(80f, 140f)); assertEquals(true, large); assertFalse(up) }
        Stage().run { drag(small, Offset(0f, -30f), v = Offset(0f, -900f)); assertEquals(null, large); assertEquals(1f, set!!, 0f) } // a clear swipe up
        val mid = Offset(200f, 350f)
        Stage().run { showsLyrics = false; drag(mid, Offset(-30f, -30f), Offset(-120f, -200f)); assertEquals(false, large) }
        Stage().run { showsLyrics = false; drag(mid, Offset(-2f, -40f), v = Offset(0f, -900f)); assertEquals(null, large); assertEquals(1f, set!!, 0f) }
        Stage().run { showsLyrics = false; drag(mid, Offset(0f, 40f), Offset(0f, 120f)); assertEquals(true, closed) }
        // held still first: any way it goes, the cover comes along
        Stage().run { showsLyrics = false; drag(mid, Offset(0f, 40f), rest = true); assertEquals(true, large); assertEquals(null, closed) }
        // set off as a swipe up, then turned to the corner
        Stage().run { showsLyrics = false; drag(mid, Offset(0f, -40f), Offset(-60f, -90f)); assertTrue(large != null); assertEquals(0f, qp, 0f) }
        Stage().run { val z = FullSwipe(this, small, Zone.all); z.move(Offset(40f, 80f)); assertTrue(up); z.cancel(); assertEquals(false, large); assertFalse(up) }
    }

    @Test fun besideThePlayerOnlyDownCloses() {
        fun Stage.down(a: Offset, b: Offset? = null) { val s = FullSwipe(this, Offset(200f, 350f), Zone.down); assertFalse(s.rests()); s.move(a); b?.let(s::move); s.end(b ?: a, Offset.Zero) }
        Stage().run { down(Offset(0f, 40f), Offset(0f, 120f)); assertEquals(true, closed) }
        Stage().run { down(Offset(0f, -60f), Offset(-20f, -200f)); assertEquals(null, set); assertEquals(0f, qp, 0f); assertEquals(null, large); assertEquals(null, closed) }
    }

    @Test fun queueRows() {
        assertEquals(3, carriedTo(1, 1.6f, 10)); assertEquals(0, carriedTo(1, -5f, 10)); assertEquals(9, carriedTo(8, 5f, 10))
        assertEquals(listOf(0, 0, -1, -1, 0), (0..4).map { if (it == 1) 0 else stepAside(it, 1, 3) }); assertEquals(listOf(0, 1, 1, 0), (0..3).map { if (it == 3) 0 else stepAside(it, 3, 1) })
        assertTrue(rubber(110f, 800f) < 60f); assertTrue(rubber(130f, 800f) > 60f); assertEquals(-rubber(50f, 800f), rubber(-50f, 800f), 0f)
    }
}
