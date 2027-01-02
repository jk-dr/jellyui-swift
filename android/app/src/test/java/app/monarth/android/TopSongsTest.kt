package app.monarth.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TopSongsTest {
    private val queen = Item(id = "a", name = "Queen")
    private fun piece(s: String) = decode<TopPiece>(s.toByteArray())

    @Test fun `counts on by what was asked for, in the same ordering`() {
        val first = TopPlace("a").after(piece("""{"Items":[{"Id":"1","PlaysText":"259M plays"}],"Offset":0,"Total":312,"More":true,"Complete":false,"Turn":"x7"}"""))
        assertEquals(30, first.at); assertEquals("x7", first.turn); assertTrue(first.more)
        val last = first.after(piece("""{"Items":[],"More":false}"""))
        assertEquals(60, last.at); assertEquals("x7", last.turn); assertFalse(last.more)
    }

    @Test fun `a turn may be a number`() = assertEquals("42", TopPlace("a").after(piece("""{"Items":[],"Turn":42,"More":true}""")).turn)

    @Test fun `the play count is read`() = assertEquals("259M plays", piece("""{"Items":[{"Id":"1","PlaysText":"259M plays"}]}""").items[0].playsText)

    @Test fun `artists are named only when there are others`() {
        fun line(vararg names: String, plays: String? = "9M plays") = TopSongs.line(Item(id = "1", artists = names.toList(), playsText = plays), queen)
        assertEquals("9M plays", line("Queen"))
        assertEquals("9M plays", line("QUEEN"))
        assertEquals("9M plays • Queen, David Bowie", line("Queen", "David Bowie"))
        assertEquals("Queen", line("Queen", plays = null))
    }
}
