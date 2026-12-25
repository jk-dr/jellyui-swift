package app.monarth.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingTest {
    private val e = SavedBook("1", "A", kind = "epub", place = 0.4, part = 2, partPlace = 0.5)
    private val p = SavedBook("2", "B", kind = "pdf", place = 0.5, part = 4)

    @Test fun placesForTheServer() { assertEquals(4_000_000L, bookTicks(e)); assertEquals(40_000L, bookTicks(p)) }
    @Test fun catchesUpWithAnotherDevice() {
        val far = caughtUp(e, UserData(playbackPositionTicks = 7_000_000)); assertEquals(0.7, far.place, 1e-9); assertEquals(-1, far.part)
        // about the same place: this phone's exact one stays
        assertEquals(e, caughtUp(e, UserData(playbackPositionTicks = 4_050_000)))
        assertEquals(9, caughtUp(p, UserData(playbackPositionTicks = 90_000)).part)
        assertTrue(caughtUp(p, UserData(played = true, playbackPositionTicks = 0)).done)
        // read here since the server last heard
        val own = e.copy(needsSync = true); assertEquals(own, caughtUp(own, UserData(playbackPositionTicks = 9_000_000)))
        assertEquals(e, caughtUp(e, null))
    }
    @Test fun kinds() { assertEquals("epub", bookKind("C:\\Books\\v1.2\\A Title.EPUB")); assertEquals("", bookKind("/books.d/none")); assertEquals("", bookKind(null)) }
    @Test fun pages() {
        // four columns of 411 less the last one's margin, then one page, then nothing at all
        assertEquals(4, pageCount(411.0 * 4 - 26, 411.0)); assertEquals(1, pageCount(411.0, 411.0)); assertEquals(1, pageCount(0.0, 411.0)); assertEquals(5, pageCount(411.43 * 5 - 26, 411.43))
        assertEquals(0, pageAt(0.0, 10)); assertEquals(5, pageAt(0.5, 10)); assertEquals(9, pageAt(1.0, 10)); assertEquals(0, pageAt(0.7, 1))
        for (n in 1..60) for (k in 0 until n) assertEquals(k, pageAt(k / n.toDouble(), n)) // reopening lands on the same page
    }
    @Test fun charsets() {
        assertEquals("iso-8859-1", pageCharset("<?xml version='1.0' encoding='iso-8859-1'?><html/>".toByteArray())); assertEquals("windows-1252", pageCharset("<html><head><meta charset=windows-1252>".toByteArray())); assertEquals("utf-8", pageCharset("<p>x".toByteArray()))
    }
    @Test fun styles() {
        assertTrue("font-family:serif!important" in readerCss(SEPIA, 28, 24)); assertTrue("padding:82px 26px 64px" in readerCss(SEPIA, 28, 24))
        assertTrue("#3f3222" in readerCss(SEPIA, 28, 24)); assertFalse("inherit!important;background" in readerCss(ReadLook(font = ReadFont.book), 28, 24))
    }
    private val SEPIA = ReadLook(ReadTheme.sepia)
    @Test fun looks() {
        val c = readerCss(ReadLook(lines = 2, margin = 2, bold = true, justify = true), 28, 24)
        assertTrue("padding:82px 42px 64px" in c); assertTrue("line-height:1.85!important" in c); assertTrue("text-align:justify" in c); assertTrue("font-weight:700" in c); assertTrue("column-width:560px" in c)
        assertFalse("text-align:justify" in readerCss(SEPIA, 28, 24))
    }
    @Test fun wordsOfAPage() {
        val t = Epub.text("<html><head><title>No</title></head><body class='x'><h1>One</h1>\n<p>Tom &amp; Ann&#8217;s <i>red</i> hat&#x2014;gone.</p><!-- not <b>this</b> --></body></html>")
        assertEquals("One\uE000\nTom & Ann’s red hat—gone.\uE000", t); assertEquals("One Tom & Ann’s…", Epub.tidy(t, 15))
    }
    @Test fun finds() {
        fun n(q: String, t: String) = Epub.finder(q).findAll(t).count()
        assertEquals(1, n("ann's  RED", "Tom & Ann’s\n red hat")); assertEquals(1, n("\"hello\"", "“Hello” he said")); assertEquals(0, n("a.c", "abc")); assertEquals(1, n("(what?)", "so (What?) then")); assertEquals(2, n("été", "Été, été"))
        assertEquals(0, n("one tom", "One\uE000Tom")) // paragraphs with nothing between them don't run together
    }
    @Test fun downloadedAgain() {
        val b = resumed(SavedBook("1", "A"), e.copy(needsSync = true)); assertEquals(0.4, b.place, 1e-9); assertEquals(2, b.part); assertTrue(b.needsSync); assertEquals("A", b.title)
    }
    @Test fun bookSearch() {
        val a = Item(id = "1", name = "The Sea", people = listOf(Person(name = "Iris Vale", type = "Author"))); val b = Item(id = "2", name = "Sea"); val c = Item(id = "3", name = "Seaside Walks")
        val who = { it: Item -> it.people?.firstOrNull()?.name }
        assertEquals(listOf("2", "3", "1"), rankBooks(listOf(a, b, c), "sea", who).map { it.id }); assertEquals(listOf("1"), rankBooks(listOf(a, b, c), "vale sea", who).map { it.id }); assertTrue(rankBooks(listOf(a), " ", who).isEmpty())
    }
    @Test fun samples() { assertEquals(1, sampleFor(4000, 4000f, 1000)); assertEquals(2, sampleFor(4000, 2000f, 1000)); assertEquals(4, sampleFor(8000, 2100f, 1000)); assertTrue(8000L * 6000 / sampleFor(8000, 8000f, 48_000_000).let { it * it } <= 9_000_000) }
}
