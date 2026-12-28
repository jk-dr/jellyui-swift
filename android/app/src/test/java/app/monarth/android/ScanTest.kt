package app.monarth.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.random.Random

class ScanTest {
    /** what a camera sees of a code: turned, slanted, in poor light, with noise, and lines longer than the picture */
    private fun seen(text: String, square: Double, turn: Double, slant: Double = 0.0, w: Int = 1280, h: Int = 720, row: Int = 1344): ByteArray {
        val q = Qr(text); val r = Random(7); val out = ByteArray(row * (h - 1) + w)
        for (y in 0 until h) for (x in 0 until w) {
            val dx = x - w / 2.0; val dy = y - h / 2.0; val deep = 1 + slant * dx / w
            val a = (dx * cos(turn) + dy * sin(turn)) * deep / square + q.size / 2.0; val b = (dy * cos(turn) - dx * sin(turn)) * deep / square + q.size / 2.0
            val i = floor(a).toInt(); val j = floor(b).toInt(); val edge = 4
            val light = when { i in 0 until q.size && j in 0 until q.size -> if (q.at(i, j)) 45 else 170; i in -edge until q.size + edge && j in -edge until q.size + edge -> 170; else -> 90 }
            out[y * row + x] = (light + x * 30 / w + r.nextInt(-12, 13)).coerceIn(0, 255).toByte()
        }
        return out
    }
    private val link = "https://music.example.org/Monarth/Join#abcDEF_123-abcDEF_123-abcDEF"

    @Test fun reads() {
        for (turn in listOf(0.0, 0.3, 1.5708, 2.5, 3.1416, 4.7124)) assertEquals("turned $turn", link, Scan.text(seen(link, 9.0, turn), 1344, 1280, 720))
        assertEquals("far away", link, Scan.text(seen(link, 4.0, 0.2), 1344, 1280, 720))
        assertEquals("from the side", link, Scan.text(seen(link, 9.0, 0.1, 0.35), 1344, 1280, 720))
        assertNull(Scan.text(ByteArray(1280 * 720) { 90 }, 1280, 1280, 720))
    }
    @Test fun invitations() {
        assertEquals(mapOf("secret" to "abcDEF_123-abcDEF_123-abcDEF"), Scan.invitation(link))
        assertEquals(mapOf("code" to "0427"), Scan.invitation("https://example.org/Monarth/Join?c=0427"))
        assertEquals(mapOf("code" to "AB12CD"), Scan.invitation("https://example.org/Monarth/Join#c=ab12cd"))
        assertNull(Scan.invitation("https://example.org/Monarth/Join?c=04271")); assertNull(Scan.invitation("WIFI:S:home;P:secret;;")); assertNull(Scan.invitation("https://example.org/Join#short"))
    }
}
