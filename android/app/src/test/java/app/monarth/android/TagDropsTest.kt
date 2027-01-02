package app.monarth.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The quality and lyrics tags that run together into one sign. The widths are the iPhone's for the same two tags. */
class TagDropsTest {
    private fun at(p: Float) = TagDrops(p, 116f, 119f)
    @Test fun asOnTheIPhone() {
        for ((p, w) in listOf(1f to 241f, 0.9f to 219.8f, 0.68f to 173.16f, 0.5f to 135f, 0.3f to 92.6f, 0.14f to 58.68f, 0f to 29f, -0.1f to 32.19f)) assertEquals("$p", w, at(p).width, 0.02f)
        assertEquals(-10.3f, at(0.9f).hole, 0.06f); assertEquals(12.1f, at(0.5f).hole, 0.06f)
    }
    /** straight into the sign: always smaller, never apart again once they touch */
    @Test fun oneMovement() {
        val steps = (100 downTo 0).map { at(it / 100f) }
        assertTrue(steps.zipWithNext().all { (a, b) -> b.width < a.width })
        fun joined(g: TagDrops) = g.necks.all { g.thin(it) > 0 || g.drops[it.second].from <= g.drops[it.first].to } && g.necks.isNotEmpty()
        val first = steps.indexOfFirst(::joined); assertTrue("touch at $first", first in 1..15)
        assertTrue(steps.drop(first).all(::joined))
    }
    /** what is in them is gone by the time the sign is whole, and never lies over it */
    @Test fun theSignSwallowsThem() {
        for (k in 0..100) { val g = at(k / 100f); if (g.one > 0.5f) assertTrue("$k: ${g.hole}", g.hole >= 12f) }
        val end = at(0f); assertEquals(1f, end.one, 0f); assertTrue(end.mask.all { it.second == 0f })
        val open = at(1f); assertEquals(0f, open.one, 0f); assertTrue(open.mask.all { it.second == 1f })
    }
    @Test fun oneAloneAndNone() {
        val one = TagDrops(1f, 116f, 0f); assertEquals(116f, one.width, 0.01f); assertTrue(one.necks.isEmpty())
        assertEquals(-58f, one.inside[0].from, 0.01f); assertEquals(58f, one.inside[0].to, 0.01f); assertEquals(1f, one.inside[0].seen, 0f)
        assertEquals(29f, TagDrops(0f, 0f, 119f).width, 0.01f); assertEquals(0f, TagDrops(1f, 0f, 0f).width, 0f); assertEquals(0f, TagDrops(0f, 0f, 0f).one, 0f)
    }
    /** with a mix ready, three: as far apart as two are, in order, into the same sign, and smaller if there is no room */
    @Test fun threeOfThem() {
        val open = TagDrops(1f, 116f, 119f, 127f); assertEquals(374f, open.width, 0.01f); assertEquals(1f, open.fit, 0f)
        open.inside.zip(listOf(116f, 119f, 127f)).forEach { (c, w) -> assertEquals(1f, c.seen, 0.001f); assertTrue(c.to - c.from >= w - 0.01f) }
        assertEquals(6f, open.drops[1].from - open.drops[0].to, 0.01f); assertEquals(6f, open.drops[2].from - open.drops[1].to, 0.01f)
        val steps = (100 downTo 0).map { TagDrops(it / 100f, 116f, 119f, 127f) }
        assertTrue(steps.zipWithNext().all { (a, b) -> b.width < a.width })
        for (g in steps) { assertTrue(g.inside[0].to <= g.inside[1].from + 0.01f && g.inside[1].to <= g.inside[2].from + 0.01f); if (g.one > 0.5f) assertTrue(g.hole >= 12f) }
        assertEquals(29f, steps.last().width, 0.01f)
        assertEquals(0.8f, TagDrops(1f, 116f, 119f, 127f, 299.2f).fit, 0.001f); assertEquals(1f, TagDrops(0f, 116f, 119f, 127f, 299.2f).fit, 0f)
        // without the one in the middle they are two
        assertEquals(TagDrops(0.6f, 116f, 127f).width, TagDrops(0.6f, 116f, 0f, 127f).width, 0.01f)
    }
    /** the middle one's words are gone before its neighbours reach them: 12 dp are free on either side of them */
    @Test fun nothingIsCutOff() {
        for (k in 0..100) { val g = TagDrops(k / 100f, 116f, 119f, 127f); val c = g.inside[1]; if (c.seen > 0.02f) assertTrue("$k", c.from <= c.start + 12 && c.to >= c.start + 119 - 12) }
        val open = TagDrops(1f, 116f, 119f, 127f); assertTrue(open.inside.all { c -> c.mask.all { it.second == 1f } })
    }
}
