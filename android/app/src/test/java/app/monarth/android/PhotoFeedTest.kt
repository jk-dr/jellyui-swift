package app.monarth.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class PhotoFeedTest {
    private fun p(id: String, d: String?) = Item(id = id, premiereDate = d)

    @Test fun monthNames() {
        assertEquals("December 2014", monthTitle("2014-12", Locale.ENGLISH)); assertEquals("No date", monthTitle("none")); assertEquals("Dates that look wrong", monthTitle("future")); assertEquals("0001-13", monthTitle("0001-13"))
    }
    @Test fun picturesUnderTheirMonths() {
        var s = addToSections(emptyList(), listOf(p("a", "2024-05-02T1"), p("b", "2024-05-01T1"), p("c", "2024-03-01T1")), false) { it.premiereDate }
        assertEquals(listOf("2024-05" to 2, "2024-03" to 1), s.map { it.id to it.items.size })
        // the next page goes on in the month the last one ended in
        s = addToSections(s, listOf(p("d", "2024-03-01T0"), p("e", null), p("f", "2023-01-01")), false) { it.premiereDate }
        assertEquals(listOf("2024-05", "2024-03", "none", "2023-01"), s.map { it.id }); assertEquals(listOf("c", "d"), s[1].items.map { it.id })
        s = addToSections(s, listOf(p("g", "2090-01-01")), true) { it.premiereDate }
        assertEquals("future", s.last().id)
    }
    @Test fun previewSteps() { assertEquals(360, thumbStep(358)); assertEquals(360, thumbStep(268)); assertEquals(540, thumbStep(539)); assertEquals(1080, thumbStep(4000)) }
    @Test fun times() { assertNotNull(serverTime("2014-12-24T10:00:00.0000000Z")); assertNotNull(serverTime("2014-12-24T10:00:00")); assertNull(serverTime("soon")); assertNull(serverTime(null)) }
    @Test fun fileNames() {
        assertEquals("a b.jpg", sharedName("attachment; filename=\"a b.jpg\"", "x.jpg")); assertEquals("é1.jpg", sharedName("attachment; filename=\"e1.jpg\"; filename*=UTF-8''%C3%A91.jpg", "x.jpg"))
        assertEquals("x.jpg", sharedName(null, "x.jpg")); assertEquals("-..-etc-pw", sharedName("attachment; filename=\"/../etc/pw\"", "x")); assertEquals("x-y.jpg", sharedName("inline", "x/y.jpg"))
    }
}
