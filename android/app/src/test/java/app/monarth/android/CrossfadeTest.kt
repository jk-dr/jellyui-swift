package app.monarth.android

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random

class CrossfadeTest {
    private val ready = """{"v":1,"status":"ready","kind":"beat","key":"9f2c","clip":"/Monarth/Mix/Clip/9f2c.flac","clipBytes":6938534,"rate":48000,"clipLen":32.538,"outA":115.63,"joinB":31.538,"inB":30.01,
        "switchAt":10.841,"map":[[0,"A",115.63],[1.4751,"B",0.0359],[20.207,"B",18.703],[29.59,"B",28.069],[31.538,"B",30.01]],"sizeA":5120344,"sizeB":4801022}"""

    @Test fun `reads a join`() {
        val j = MixJoin.read(ready).first!!
        assertEquals(115.63 + 5, j.first(5.0), 1e-9)
        assertEquals(0.0359, j.second(1.4751), 1e-9)
        assertEquals((0.0359 + 18.703) / 2, j.second((1.4751 + 20.207) / 2), 1e-6)
        assertEquals(30.01, j.second(31.538), 1e-9)
        assertEquals(40.01, j.second(41.538), 1e-9)
        assertEquals(0.0, j.second(0.0), 1e-9)
        assertEquals(5120344L, j.sizeA)
    }
    @Test fun `the first song repeats its last bar`() {
        val j = MixJoin.read(ready.dropLast(1) + ""","mapA":[[0,115.63],[2,117.63],[2.001,115.63],[4,117.629],[4.001,115.63]],"low":{"clipBytes":690000}}""").first!!
        assertEquals(116.63, j.first(1.0), 1e-9)
        assertEquals(115.63 + 0.999, j.first(3.0), 1e-6)
        assertEquals(115.63 + 0.999, j.first(5.0), 1e-6)
        assertEquals(115.63 + 10.841 - 4.001, j.lastA, 1e-6)
        assertTrue(j.small)
        assertFalse(MixJoin.read(ready).first!!.small)
        assertEquals(115.63 + 10.841, MixJoin.read(ready).first!!.lastA, 1e-9)
    }
    @Test fun `asks again, or not`() {
        assertEquals(null to 15.0, MixJoin.read("""{"v":1,"status":"pending","retryIn":15}"""))
        assertEquals(null to 0.0, MixJoin.read("""{"v":1,"status":"none"}"""))
        assertNull(MixJoin.read(ready.replace("\"inB\":30.01,", "")).first)
        assertNull(MixJoin.read(ready.replace("9f2c\",\"clip\"", "../x\",\"clip\"")).first)
    }

    private val r = Random(7)
    private fun noise(n: Int) = ShortArray(n * 2) { (r.nextGaussian() * 5000).toInt().coerceIn(-32768, 32767).toShort() }
    private fun Joiner.put(x: ShortArray): ShortArray {
        val out = ArrayList<Short>()
        for (p in x.toList().chunked(1000 * 2)) {
            val b = ByteBuffer.allocateDirect(p.size * 2).order(ByteOrder.nativeOrder()); b.asShortBuffer().put(p.toShortArray())
            queueInput(b); out += drain().toList()
        }
        return out.toShortArray()
    }
    private fun Joiner.drain(): ShortArray { val o = getOutput().order(ByteOrder.nativeOrder()); val x = ShortArray(o.remaining() / 2); o.asShortBuffer().get(x); o.position(o.limit()); return x }
    private fun joiner() = Joiner().apply { configure(AudioProcessor.AudioFormat(44100, 2, C.ENCODING_PCM_16BIT)); flush() }

    @Test fun `finds a place`() {
        val x = noise(9000)
        assertEquals(1234, align(x.copyOfRange(2468, 2468 + 4096), x, 5000, 0))
        assertNull(align(noise(2048), x, 5000, 0))
        assertEquals(77, align(ShortArray(4096), ShortArray(18000), 5000, 77))
    }

    /** the first song cut 700 frames before or after where it was meant to be, with silence behind it or not: nothing is lost or doubled */
    @Test fun `carries on from the very sample`() {
        for (cut in listOf(-700, 0, 700)) {
            val whole = noise(120_000); val start = 60_000; val end = start + 11_025 + cut
            val j = joiner(); val out = ArrayList<Short>()
            out += j.put(whole.copyOf(30_000 * 2)).toList()
            j.armed = true
            out += j.put(whole.copyOfRange(30_000 * 2, end * 2)).toList()
            // what the player does between two songs: the end, told again and again, then twice over (a new format, then a new place in time)
            repeat(2) { repeat(3) { j.queueEndOfStream(); out += j.drain().toList() }; j.flush() }
            out += j.put(whole.copyOfRange(start * 2, whole.size)).toList()
            assertArrayEquals(whole, out.toShortArray())
            assertEquals((11_025 + cut - Joiner.HOLD).toLong(), j.skipped)
        }
    }
    @Test fun `passes everything on without a join`() {
        val x = noise(40_000); val j = joiner(); val out = ArrayList<Short>()
        out += j.put(x.copyOf(20_000 * 2)).toList()
        j.armed = true; out += j.put(x.copyOfRange(20_000 * 2, 30_000 * 2)).toList()
        j.armed = false; out += j.put(x.copyOfRange(30_000 * 2, x.size)).toList()
        assertArrayEquals(x, out.toShortArray())
        assertNotNull(j)
    }
}
