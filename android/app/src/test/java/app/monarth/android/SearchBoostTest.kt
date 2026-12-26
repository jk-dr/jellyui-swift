package app.monarth.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchBoostTest {
    private val b = SearchBoost()

    @Test fun closerNamesFirst() {
        val p = listOf("blessings", "blessings two", "my blessings", "blessingsfall now it is", "countless").map { SearchBoost.fit(it, "", "blessings") }
        assertEquals(1000.0, p[0], 0.0); assertEquals(796.0, p[1], 0.0); assertEquals(697.0, p[2], 0.0); assertEquals(100.0, p[4], 0.0)
        assertEquals(850.0, SearchBoost.fit("hello", "calvin harris", "calvin harris"), 0.0) // its artist
        assertEquals(700.0, SearchBoost.fit("hello", "", "hello", video = true), 0.0)
        assertEquals(420.0, SearchBoost.fit("hello", "", "helol", slips = 1.0), 0.0)
    }

    @Test fun listenedToSongsRise() {
        assertEquals(0.0, b.points(0.0), 0.0)
        assertEquals(250.0, b.points(1.0), 0.0); assertEquals(500.0, b.points(30.0), 0.0)
        assertEquals(-50.0, b.points(-0.5), 0.0); assertEquals(-200.0, b.points(-20.0), 0.0)
        assertEquals(0.0, SearchBoost(on = false).points(5.0), 0.0)
        // a listened-to longer title passes the exact one; a weak match never does
        assertTrue(SearchBoost.fit("blessings two", "", "blessings") + b.points(3.0) > SearchBoost.fit("blessings", "", "blessings"))
        assertTrue(SearchBoost.fit("countless", "", "blessings") + b.points(99.0) < SearchBoost.fit("blessings", "", "blessings"))
    }
}
