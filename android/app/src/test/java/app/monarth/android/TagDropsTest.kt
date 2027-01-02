package app.monarth.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The quality and lyrics tags that run together into one sign. The widths are the iPhone's for the same two tags. */
class TagDropsTest {
    @Test fun asOnTheIPhone() {
        for ((p, w) in listOf(1f to 241f, 0.85f to 197f, 0.7f to 153f, 0.5f to 95f, 0.45f to 81f, 0.38f to 72f, 0.3f to 63f, 0.1f to 40f, 0f to 29f, -0.15f to 33f)) assertEquals("$p", w, TagDrops(p, 116f, 119f).width, 1.01f)
    }
    @Test fun theyTouchBeforeTheyAreOne() {
        assertEquals(0f, TagDrops(1f, 116f, 119f).thin, 0f); assertEquals(0f, TagDrops(0.45f, 116f, 119f).thin, 0f)
        // the neck only thickens on the way in
        val necks = listOf(0.38f, 0.34f, 0.3f, 0.26f, 0.22f).map { TagDrops(it, 116f, 119f).thin }
        assertTrue("$necks", necks.first() > 0 && necks.zipWithNext().all { (a, b) -> b > a })
    }
    @Test fun oneAloneAndNone() {
        val one = TagDrops(1f, 116f, 0f); assertEquals(116f, one.width, 0.01f); assertEquals(0f, one.neck, 0f)
        assertEquals(29f, TagDrops(0f, 0f, 119f).width, 0.01f); assertEquals(0f, TagDrops(1f, 0f, 0f).width, 0f)
    }
    @Test fun theSignAndTheIconsAreNeverBothStrong() { for (k in 0..100) TagDrops(k / 100f, 116f, 119f).let { assertTrue("$k", it.one + it.icons <= 1.01f) } }
}
