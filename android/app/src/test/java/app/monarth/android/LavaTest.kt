package app.monarth.android

import org.junit.Assert.assertEquals
import org.junit.Test

/** The lamp's shapes and colours, against the numbers the iPhone app's own functions print for the same input. */
class LavaTest {
    private fun near(want: FloatArray, got: FloatArray) { assertEquals(want.size, got.size); want.indices.forEach { assertEquals("$it", want[it], got[it], 2e-4f) } }
    private fun cells(f: (Int) -> List<Float>) = (0 until 36).flatMap(f).toFloatArray()

    @Test fun shapes() {
        val b = Lava.blobs(12.5, 0.46)
        near(floatArrayOf(0.265498f, 0.25007942f, 0.18151692f, 0.1844122f, 1.1009512f, -0.060136393f, 5.25f), b.copyOfRange(0, 7))
        near(floatArrayOf(0.45076215f, 0.88445556f, 0.066f, 5.04942f, 1.2247761f, -0.09131175f, 19.455f), b.copyOfRange(42, 49))
        assertEquals(221.07315f, b.sum(), 1e-3f)
    }
    @Test fun aBrightCover() = near(floatArrayOf(0.11263015f, 0.2833123f, 0.5264847f, 0.031255458f, 0.31808385f, 0.7846708f, 0.41565862f, 0.4813036f, 0.43676424f, 0.046873216f, 0.39604926f, 0.3355389f, 0.45296153f, 0.2988349f, 0.6298173f, 0.20713295f, 0.38053066f, 0.54338175f, 0.046873216f, 0.39604926f, 0.3355389f, 0.031255458f, 0.31808385f, 0.7846708f, 0.41565862f, 0.4813036f, 0.43676424f, 0.20713295f, 0.38053066f, 0.54338175f, 0.45296153f, 0.2988349f, 0.6298173f),
        Lava.palette(cells { i -> listOf(i % 6 / 6f, 0.3f + i / 6 / 12f, 0.8f - i / 60f) }))
    @Test fun aNightCover() = near(floatArrayOf(0.11510051f, 0.061556578f, 0.048399314f, 0.5280519f, 0.29151025f, 0.08628672f, 0.101969026f, 0.046445332f, 0.10164782f, 0.25763616f, 0.0384106f, 0.17912087f, 0.065680325f, 0.043082096f, 0.123003446f, 0.065680325f, 0.043082096f, 0.123003446f, 0.25763616f, 0.0384106f, 0.17912087f, 0.101969026f, 0.046445332f, 0.10164782f, 0.11690081f, 0.07392075f, 0.36539647f, 0.065680325f, 0.043082096f, 0.123003446f, 0.21373765f, 0.038790554f, 0.2923017f),
        Lava.palette(cells { i -> if (i % 9 == 0) listOf(0.9f, 0.5f, 0.1f) else listOf(0.05f + i % 4 / 40f, 0.04f, 0.1f + i % 5 / 50f) }))
}
