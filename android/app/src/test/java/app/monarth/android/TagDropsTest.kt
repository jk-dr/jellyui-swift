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
        fun joined(g: TagDrops) = g.thin > 0 || g.right.mid - g.right.width / 2 <= g.left.mid + g.left.width / 2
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
        val one = TagDrops(1f, 116f, 0f); assertEquals(116f, one.width, 0.01f); assertEquals(0f, one.neck, 0f)
        assertEquals(-58f, one.inLeft.from, 0.01f); assertEquals(58f, one.inLeft.to, 0.01f); assertEquals(1f, one.inLeft.seen, 0f)
        assertEquals(29f, TagDrops(0f, 0f, 119f).width, 0.01f); assertEquals(0f, TagDrops(1f, 0f, 0f).width, 0f); assertEquals(0f, TagDrops(0f, 0f, 0f).one, 0f)
    }
}
