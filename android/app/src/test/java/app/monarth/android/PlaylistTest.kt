package app.monarth.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PlaylistTest {
    private fun done(now: List<String>, want: List<String>): Int {
        val cur = now.toMutableList(); val m = Playlists.moves(now, want)
        for ((id, to) in m) { cur.remove(id); cur.add(to, id) }
        assertEquals(want, cur)
        return m.size
    }
    private fun l(s: String) = s.map { it.toString() }

    @Test fun fewestMoves() {
        assertEquals(1, done(l("abcdef"), l("fabcde")))
        assertEquals(1, done(l("abcdef"), l("bcdefa")))
        assertEquals(5, done(l("abcdef"), l("fedcba")))
        assertEquals(0, done(l("abcdef"), l("abcdef")))
        assertEquals(0, done(emptyList(), emptyList()))
    }
    @Test fun anyOrder() {
        val r = Random(7)
        repeat(300) { val a = (0 until r.nextInt(1, 60)).map { "s$it" }; assertTrue(done(a, a.shuffled(r)) < a.size) }
    }
}
