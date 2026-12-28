package app.monarth.android

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class QrTest {
    private fun rows(t: String) = Qr(t).let { q -> (0 until q.size).joinToString("\n") { y -> (0 until q.size).joinToString("") { x -> if (q.at(x, y)) "#" else "." } } }

    /** (QR_OUT names a folder: the codes are written there, to be read back by a real reader) */
    @Test fun codes() {
        val made = listOf(1, 14, 26, 42, 62, 84, 106, 122, 152, 180, 213).map { n -> "https://example.org/Monarth/Join#".padEnd(n, 'k').take(n) }
        val sizes = made.map { Qr(it).size }
        assertEquals(listOf(21, 21, 25, 29, 33, 37, 41, 45, 49, 53, 57), sizes)
        System.getenv("QR_OUT")?.let { d -> made.forEachIndexed { i, t -> File(d, "$i.txt").writeText(t + "\n" + rows(t)) } }
    }

    @Test(expected = IllegalStateException::class) fun tooLong() { Qr("k".repeat(214)) }
}
