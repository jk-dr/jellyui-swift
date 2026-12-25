package app.monarth.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelvesTest {
    private fun film(n: Int, genres: List<String>?, score: Double? = null, year: Int = 2020, mins: Int = 120, played: Boolean = false) =
        Item(id = "f$n", name = "Film $n", type = "Movie", genres = genres, communityRating = score, productionYear = year, runTimeTicks = mins * 600_000_000L, userData = UserData(played = played))

    private val lib = (1..30).map { film(it, if (it <= 12) listOf("Drama", "Crime") else if (it <= 20) listOf("Comedy") else if (it <= 23) listOf("War") else null,
        score = if (it % 5 == 0) 7.5 + it / 30.0 else 6.0, year = if (it <= 4) 1980 else 2015, mins = if (it > 25) 80 else 120, played = it % 2 == 0) }

    @Test fun rowsInOrder() = assertEquals(listOf("Not Watched Yet", "Top Rated", "Crime", "Drama", "Comedy", "Under 90 Minutes", "Classics"), shelves(lib, true, 1).map { it.title })
    @Test fun showsHaveNoLengthRow() = assertTrue(shelves(lib, false, 1).none { it.id == "short" })
    @Test fun bestFirst() { val t = shelves(lib, true, 1).first { it.id == "top" }.items.map { it.communityRating!! }; assertEquals(t.sortedDescending(), t); assertEquals(6, t.size) }
    @Test fun sameAllDayNewOrderTomorrow() {
        fun drama(day: Long) = shelves(lib, true, day).first { it.id == "g:Drama" }.items.map { it.id }
        assertEquals(drama(5), drama(5)); assertEquals(drama(5).sorted(), drama(6).sorted()); assertTrue(drama(5) != drama(6))
    }
    @Test fun nothingKnownNothingShown() { assertTrue(shelves((1..9).map { film(it, null) }, true, 1).isEmpty()); assertTrue(shelves(emptyList(), true, 1).isEmpty()) }
    @Test fun aWholeLibraryRowIsLeftOut() = assertTrue(shelves((1..9).map { film(it, listOf("Drama")) }, true, 1).map { it.id } == listOf("g:Drama"))
}
