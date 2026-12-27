package app.monarth.android

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin

/** The equaliser, measured: tones go through it and come out as loud as its bands say. */
class EqTest {
    private val rate = 48000
    private fun made(b: List<Double>, next: List<Double>? = null) = EqSound().apply { set(b, next); configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT)); flush(AudioProcessor.StreamMetadata.DEFAULT) }
    private fun EqSound.run(x: ShortArray): ShortArray {
        val out = ArrayList<Short>(x.size)
        for (i in x.indices step 4096) {
            val p = x.copyOfRange(i, minOf(x.size, i + 4096)); val b = ByteBuffer.allocateDirect(p.size * 2).order(ByteOrder.nativeOrder())
            for (v in p) b.putShort(v); b.flip(); queueInput(b)
            val o = output.order(ByteOrder.nativeOrder()); while (o.hasRemaining()) out += o.getShort()
        }
        return out.toShortArray()
    }
    private fun tone(f: Double, secs: Double, loud: Double = 8000.0) = ShortArray((secs * rate).toInt() * 2) { (loud * sin(2 * PI * f * (it / 2) / rate)).toInt().toShort() }
    private fun db(x: List<Short>) = 10 * log10(x.sumOf { it.toDouble() * it } / x.size + 1e-9)

    @Test fun `every band is as loud as it says`() {
        for ((name, b) in Eq.presets + ("own" to listOf(12.0, -12.0, 6.0, -6.0, 3.0, 12.0))) for (f in listOf(60.0, 150.0, 400.0, 1000.0, 3000.0, 10000.0)) {
            val x = tone(f, 1.0); val got = db(made(b).run(x).drop(rate)) - db(x.drop(rate))
            assertEquals("$name at $f", Eq.gain(b, f, rate.toDouble()) + Eq.headroom(b), got, 0.1)
        }
        assertEquals(6.0, Eq.gain(Eq.presets[1].second, 20.0), 0.6) // (as on iPhone)
    }
    @Test fun `flat leaves every sample as it is`() { val r = java.util.Random(7); val x = ShortArray(96000) { r.nextInt(65536).minus(32768).toShort() }; assertArrayEquals(x, made(Eq.flat).run(x)) }
    @Test fun `more bass leaves the rest as loud as it was`() {
        val b = Eq.presets[1].second
        assertEquals(0.0, Eq.headroom(b), 0.35)
        val x = tone(3000.0, 1.0); assertEquals(0.0, db(made(b).run(x).drop(rate)) - db(x.drop(rate)), 0.4)
    }
    @Test fun `a full song never distorts`() {
        for ((_, b) in Eq.presets) for (f in listOf(40.0, 60.0, 1000.0, 9000.0)) assertTrue(made(b).run(tone(f, 0.5, 32000.0)).drop(rate / 2).all { abs(it.toInt()) <= 32400 })
    }
    @Test fun `a change glides in, and back to flat is exact again`() {
        val e = made(Eq.flat); val x = tone(100.0, 1.0)
        fun bend(y: ShortArray) = (4 until y.size step 2).maxOf { abs(y[it] - 2 * y[it - 2] + y[it - 4]) }
        e.run(x); e.set(Eq.presets[1].second); val y = e.run(x)
        assertTrue("${bend(y)} against ${bend(x)}", bend(y) < bend(x) + 40)
        e.set(Eq.flat); e.run(x); e.run(x)
        assertArrayEquals(x, e.run(x))
    }
    @Test fun `the next song begins with its own bands`() {
        val e = made(Eq.flat, Eq.presets[2].second); val x = tone(60.0, 1.0)
        assertArrayEquals(x, e.run(x))
        e.queueEndOfStream(); e.flush(AudioProcessor.StreamMetadata.DEFAULT)
        assertEquals(Eq.gain(Eq.presets[2].second, 60.0), db(e.run(x).drop(rate)) - db(x.drop(rate)), 0.1)
    }

    @Test fun `the curve goes through the dots and never past them`() {
        val b = listOf(7.5, 0.0, -9.0, 9.5, 7.5, -6.0)
        for (i in b.indices) assertEquals(b[i], Eq.curve(b, i.toDouble()), 1e-9)
        for (n in 0..500) {
            val u = n / 100.0; val i = u.toInt().coerceAtMost(4); val v = Eq.curve(b, u)
            assertTrue("$u: $v", v >= minOf(b[i], b[i + 1]) - 1e-9 && v <= maxOf(b[i], b[i + 1]) + 1e-9)
        }
        assertEquals(7.5, Eq.curve(b, -0.5), 0.0); assertEquals(-6.0, Eq.curve(b, 5.5), 0.0)
    }
}
