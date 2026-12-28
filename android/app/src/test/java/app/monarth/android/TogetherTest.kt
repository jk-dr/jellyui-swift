package app.monarth.android

import org.junit.Assert.*
import org.junit.Test

class TogetherTest {
    private val order = listOf("a", "b", "c")
    private val lengths = mapOf("a" to 1000.0, "b" to 2000.0, "c" to 3000.0)
    private fun at(t: Double, repeat: String = "none", playing: Boolean = true) =
        Together.placeOf(Together.Line("a", playing, null, 100.0, 5000.0, 1000.0, repeat), t, order, lengths).let { Triple(it.key, it.pos, it.playing) }

    @Test fun songsFollowEachOther() {
        assertEquals(Triple("a", 100.0, true), at(4000.0)) // not begun yet: it waits at its place
        assertEquals(Triple("a", 600.0, true), at(5500.0))
        assertEquals(Triple("b", 100.0, true), at(6000.0))
        assertEquals(Triple("c", 0.0, true), at(7900.0))
        assertEquals(Triple("a", 0.0, false), at(10_900.0)) // the end: back at the start, still
        assertEquals(Triple("a", 0.0, true), at(10_900.0, "all"))
        assertEquals(Triple("a", 100.0, true), at(9000.0, "one"))
        assertEquals(Triple("a", 100.0, false), at(9000.0, playing = false))
    }
    @Test fun aMixIsPartOfTheFirstSong() {
        val m = Together.Mixed("1", true, "a", "b", "clip", 600.0, 300.0, 250.0, 100.0)
        fun at(t: Double, m: Together.Mixed) = Together.placeOf(Together.Line("a", true, null, 100.0, 5000.0, 1000.0, "none", m), t, order, lengths).let { it.key to it.pos }
        assertEquals("a" to 850.0, at(5750.0, m)) // in the mix: still the first song's time
        assertEquals("b" to 260.0, at(5810.0, m)) // after it: the second from where it is by then
        assertEquals("c" to 10.0, at(5800.0 + 1750 + 10, m))
        assertEquals("a" to 950.0, at(5850.0, m.copy(on = false))) // not everybody has it: as without one
    }
    @Test fun theQuickestAnswersSetTheClock() {
        assertEquals(20.0, ServerClock.middle(listOf(400.0 to 180.0, 5.0 to 19.0, 6.0 to 20.0, 7.0 to 21.0, 90.0 to -40.0)), 0.0)
        assertEquals(7.0, ServerClock.middle(listOf(30.0 to 7.0)), 0.0)
    }
    @Test fun codesOldAndNew() {
        assertEquals("0427", Together.clean(" 04 27\n9", 4))
        assertEquals("04", Together.clean("0a4", 4))
        assertEquals("8HFVCG", Together.clean("8hf-vcgx", 0))
    }
    @Test fun twoChangesAtOnceAreBothKept() {
        val had = setOf("a", "b", "c")
        assertEquals(listOf("c", "a", "n", "x"), Together.merged(had, listOf("c", "a", "b", "n"), listOf("a", "c", "x"))) // they took b out and put x in; I moved c up and put n in
        assertEquals(listOf("a", "c"), Together.merged(had, listOf("a", "c"), listOf("a", "b", "c"))) // I took b out
    }
}
