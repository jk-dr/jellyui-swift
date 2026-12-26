package app.monarth.android

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class SavedSourceTest {
    private fun file(b: ByteArray) = File.createTempFile("song", ".mp3").apply { deleteOnExit(); writeBytes(b) }
    /** an MP3 of 128 kbit/s, 44.1 kHz, stereo: tags, then a first frame of 417 bytes with a table */
    private fun song(mark: String, flags: Int): ByteArray {
        val b = ByteArray(9000) { 7 }
        byteArrayOf(0x49, 0x44, 0x33, 4, 0, 0, 0, 0, 1, 0).copyInto(b) // 128 bytes of tags
        for (i in 10 until 138) b[i] = 0
        byteArrayOf(-1, -5, -112, 0).copyInto(b, 138)
        mark.toByteArray().copyInto(b, 174); byteArrayOf(0, 0, 0, flags.toByte()).copyInto(b, 178)
        for (i in 0 until 8) b[182 + i] = (50 + i).toByte() // frames, bytes
        for (i in 0 until 100) b[190 + i] = 99
        for (i in 0 until 40) b[290 + i] = (100 + i).toByte() // quality, encoder
        return b
    }

    @Test fun leavesTheTableOut() {
        for (m in listOf("Xing", "Info")) {
            val (at, x) = SavedSource.untabled(file(song(m, 15)))!!
            assertEquals(174, at); assertEquals(138 + 417 - 174, x.size)
            assertEquals("Xing", String(x, 0, 4)); assertEquals(11, x[7].toInt())
            assertArrayEquals(ByteArray(8) { (50 + it).toByte() }, x.copyOfRange(8, 16))
            assertArrayEquals(ByteArray(40) { (100 + it).toByte() }, x.copyOfRange(16, 56))
            assertEquals(0, x.last().toInt())
        }
    }
    @Test fun leavesOthersAlone() {
        assertNull(SavedSource.untabled(file(song("Xing", 11))))
        assertNull(SavedSource.untabled(file(song("None", 15))))
        assertNull(SavedSource.untabled(file("fLaC".toByteArray() + ByteArray(9000))))
        assertNull(SavedSource.untabled(file(ByteArray(20))))
    }
}
