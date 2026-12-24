package app.monarth.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BookFileTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun zip(vararg files: Pair<String, ByteArray>): File = tmp.newFile().also { f ->
        ZipOutputStream(f.outputStream()).use { z -> for ((n, d) in files) { z.putNextEntry(ZipEntry(n)); z.write(d); z.closeEntry() } }
    }
    private fun book(vararg files: Pair<String, String>): File = tmp.newFolder().also { d -> for ((n, t) in files) File(d, n).apply { parentFile!!.mkdirs() }.writeText(t) }
    private val container = "META-INF/container.xml" to """<?xml version="1.0"?><container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OPS/book.opf"/></rootfiles></container>"""
    private fun opf(manifest: String, spine: String, meta: String = "") = "OPS/book.opf" to
        """<opf:package xmlns:opf="http://www.idpf.org/2007/opf" xmlns:dc="http://purl.org/dc/elements/1.1/"><opf:metadata><dc:title>A  Title</dc:title><dc:creator>Ann B</dc:creator><dc:creator>C D</dc:creator>$meta</opf:metadata><opf:manifest>$manifest</opf:manifest>$spine</opf:package>"""

    @Test fun unpacks() {
        val big = ByteArray(300_000) { (it % 251).toByte() }
        val out = tmp.newFolder()
        Zip.unpack(zip("a.txt" to "hello".toByteArray(), "in/b.bin" to big, "empty" to ByteArray(0)), out)
        assertEquals("hello", File(out, "a.txt").readText())
        assertTrue(big.contentEquals(File(out, "in/b.bin").readBytes()))
        assertEquals(0L, File(out, "empty").length())
    }

    @Test fun staysInItsFolder() {
        val top = tmp.newFolder(); val out = File(top, "book").apply { mkdirs() }
        Zip.unpack(zip("../out.txt" to "x".toByteArray(), "in/../../out.txt" to "x".toByteArray(), "/abs.txt" to "x".toByteArray(), "ok.txt" to "y".toByteArray(), "../book2/z" to "x".toByteArray()), out)
        assertEquals(listOf("book"), top.list()!!.toList())
        assertEquals("y", File(out, "ok.txt").readText())
        assertFalse(File("/abs.txt").exists())
    }

    @Test fun refusesDamageAndLies() {
        val f = zip("a.txt" to ByteArray(5000) { 7 })
        val whole = f.readBytes()
        assertThrows(BookError.Bad::class.java) { Zip.unpack(tmp.newFile().apply { writeBytes(whole.copyOf(whole.size / 2)) }, tmp.newFolder()) }
        assertThrows(BookError.Bad::class.java) { Zip.unpack(tmp.newFile().apply { writeText("not a book") }, tmp.newFolder()) }
        assertThrows(BookError.Bad::class.java) { Zip.unpack(tmp.newFile(), tmp.newFolder()) }
        // the list says 10 bytes, or half a gigabyte
        val at = (0..whole.size - 4).last { whole[it] == 0x50.toByte() && whole[it + 1] == 0x4b.toByte() && whole[it + 2] == 1.toByte() && whole[it + 3] == 2.toByte() }
        for (n in listOf(10, 500_000_000)) {
            val lie = whole.copyOf(); for (k in 0..3) lie[at + 24 + k] = (n shr (8 * k)).toByte()
            assertThrows(BookError.Bad::class.java) { Zip.unpack(tmp.newFile().apply { writeBytes(lie) }, tmp.newFolder()) }
        }
    }

    @Test fun readsAnEpub3() {
        val e = Epub(book(container, opf("""<item id="n" href="nav.xhtml" properties="nav"/><item id="a" href="text/one%20a.xhtml"/><item id="b" href="text/two.xhtml"/><item id="x" href="notes.xhtml"/><item id="c" href="../../../etc/passwd"/>
            <item id="i" href="c.png" media-type="image/png" properties="cover-image"/>""", """<spine><itemref idref="a"/><itemref idref="c"/><itemref idref="x" linear="no"/><itemref idref="b"/></spine>"""),
            "OPS/text/one a.xhtml" to "x".repeat(300), "OPS/text/two.xhtml" to "x".repeat(100), "OPS/notes.xhtml" to "x",
            "OPS/nav.xhtml" to """<!DOCTYPE html><html xmlns:epub="e"><body><nav epub:type="landmarks"><ol><li><a href="text/two.xhtml">No</a></li></ol></nav>
                <nav epub:type="toc"><ol><li><a href="text/one%20a.xhtml">The <i>first</i></a><ol><li><a href="text/one%20a.xhtml#s%201">In it</a></li></ol></li><li><a href="gone.xhtml">Gone</a></li><li><a href="text/two.xhtml">Two</a></li></ol></nav></body></html>"""))
        assertEquals("A Title", e.title); assertEquals("Ann B, C D", e.author)
        assertEquals(listOf("one a.xhtml", "two.xhtml"), e.parts.map { it.name })
        assertEquals("c.png", e.cover?.name)
        assertEquals(listOf(Epub.Mark(0, "The first", 0, null, 0), Epub.Mark(1, "In it", 0, "s 1", 1), Epub.Mark(2, "Two", 1, null, 0)), e.marks)
        // places
        assertEquals(0.375, e.whole(0, 0.5), 1e-9); assertEquals(0.875, e.whole(1, 0.5), 1e-9)
        assertEquals(1 to 0.5, e.place(0.875)); assertEquals(0 to 0.5, e.place(0.375)); assertEquals(1 to 1.0, e.place(3.0)); assertEquals(0 to 0.0, e.place(-1.0))
    }

    @Test fun readsAnEpub2List() {
        val e = Epub(book(container, opf("""<item id="t" href="toc.ncx" media-type="application/x-dtbncx+xml"/><item id="a" href="a.html"/><item id="cov" href="c.jpg" media-type="image/jpeg"/>""", """<spine toc="t"><itemref idref="a"/></spine>""", """<opf:meta name="cover" content="cov"/>"""),
            "OPS/a.html" to "a", "OPS/toc.ncx" to """<ncx><navMap><navPoint><navLabel><text>Start</text></navLabel><content src="a.html#top"/><navPoint><navLabel><text>Deeper</text></navLabel><content src="a.html"/></navPoint></navPoint></navMap></ncx>"""))
        assertEquals(listOf("Start" to "top", "Deeper" to null), e.marks.map { it.title to it.anchor })
        assertEquals(listOf(0, 1), e.marks.map { it.depth }); assertEquals("c.jpg", e.cover?.name)
    }

    @Test fun saysWhatIsWrong() {
        assertThrows(BookError.Locked::class.java) { Epub(book(container, "META-INF/rights.xml" to "<r/>")) }
        assertThrows(BookError.Bad::class.java) { Epub(book("a" to "b")) }
        assertThrows(BookError.Bad::class.java) { Epub(book(container, opf("", "<spine/>"))) }
    }

    @Test fun keepsWhatCameBeforeASlip() {
        val f = tmp.newFile().apply { writeText("<a><b x:id='1'>one</b><c>two</a>") }
        assertEquals("one", XNode.read(f)?.first("b")?.words); assertEquals("1", XNode.read(f)?.first("b")?.attrs?.get("id"))
        assertNull(XNode.read(tmp.newFile().apply { writeText("nothing") }))
        assertTrue(XNode.clean("<!DOCTYPE html PUBLIC \"-//W3C//DTD XHTML 1.1//EN\" \"http://www.w3.org/TR/xhtml11/DTD/xhtml11.dtd\"><p>a&nbsp;b</p>".toByteArray()))
        assertFalse(XNode.clean("<p>a<br></p>".toByteArray()))
    }

    @Test fun comicPagesInOrder() {
        val d = book("b/Page10.jpg" to "", "b/page2.PNG" to "", "a/z.jpg" to "", "b/notes.txt" to "", "b/page 1.webp" to "")
        assertEquals(listOf("z.jpg", "page 1.webp", "page2.PNG", "Page10.jpg"), Comic.pages(d).map { it.name })
        assertTrue(compareNumeric("a007", "a7") != 0); assertTrue(compareNumeric("x99999999999999999999", "x100000000000000000000") < 0)
    }
}
