package app.monarth.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SoundToneTest {
    private fun say(mime: String?, hz: Int, rate: Int) = SoundTone.of(mime, hz, rate)?.text

    @Test fun losslessSaysSo() {
        assertEquals("Lossless", say("audio/flac", 44_100, 0))
        assertEquals("Lossless", say("audio/alac", 48_000, 0))
        assertEquals("Hi-Res Lossless", say("audio/flac", 96_000, 2_900_000))
    }
    @Test fun compressedSaysItsRate() {
        assertEquals("320 kbps", say("audio/mpeg", 44_100, 320_000))
        assertEquals("256 kbps", say("audio/mp4a-latm", 44_100, 259_300)) // measured: a little off
        assertEquals("117 kbps", say("audio/mpeg", 44_100, 116_774))
    }
    @Test fun unknownSaysNothing() {
        assertNull(say("audio/mpeg", 44_100, 0))
        assertNull(say(null, 44_100, 320_000))
    }
}
