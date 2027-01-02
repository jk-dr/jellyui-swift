package app.monarth.android

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.round
import kotlin.random.Random

/*
 * The colours taken from the cover:
 *  - ink: the colour of all text, icons and bars on the full screen: the inverse of the cover's dominant colour, pulled toward white,
 *    with enough contrast against the backdrop;
 *  - top / bottom: the colour of the fades over the top and the bottom of the screen (the cover's own edge colours).
 */

@Immutable
data class Rgb(val r: Double, val g: Double, val b: Double) {
    fun color(k: Double = 1.0, alpha: Float = 1f) = Color((r * k / 255).toFloat().coerceIn(0f, 1f), (g * k / 255).toFloat().coerceIn(0f, 1f), (b * k / 255).toFloat().coerceIn(0f, 1f), alpha.coerceIn(0f, 1f))
    fun to(o: Rgb, k: Double) = Rgb(r + (o.r - r) * k, g + (o.g - g) * k, b + (o.b - b) * k)
}

/** `dim`: how bright the words not yet sung are, next to the sung ones: set by `CoverInk.fit` for the backdrop they are on */
@Immutable
data class Ink(val c: Rgb, val a: Double, val dim: Double = 0.3) {
    fun color(k: Double = 1.0): Color = c.color(1.0, (a * k).toFloat())
    val solid: Color get() = c.color()
    fun to(o: Ink, k: Double) = Ink(c.to(o.c, k), a + (o.a - a) * k, dim + (o.dim - dim) * k)
    companion object { val white = Ink(Rgb(240.0, 240.0, 240.0), 0.95) }
}

@Immutable
data class CoverLook(val ink: Ink = Ink.white, val top: Rgb = Rgb(38.0, 38.0, 42.0), val bottom: Rgb = Rgb(38.0, 38.0, 42.0)) {
    fun to(o: CoverLook, k: Double) = if (k >= 1) o else CoverLook(ink.to(o.ink, k), top.to(o.top, k), bottom.to(o.bottom, k))
    companion object { val monarth by lazy { CoverLook(CoverInk.fit(Ink.white, Lava.monarth), Rgb(46.0, 13.0, 18.0), Rgb(40.0, 11.0, 15.0)) } }
}

val LocalInk = compositionLocalOf { Ink.white }

/** A picture's pixels averaged down to n x n colours: every pixel counts, so no small bright spot decides a cell. */
fun shrink(px: IntArray, w: Int, h: Int, n: Int): IntArray {
    val out = IntArray(n * n)
    for (y in 0 until n) for (x in 0 until n) {
        val x0 = x * w.toDouble() / n; val x1 = (x + 1) * w.toDouble() / n; val y0 = y * h.toDouble() / n; val y1 = (y + 1) * h.toDouble() / n
        var a = 0.0; var r = 0.0; var g = 0.0; var b = 0.0; var area = 0.0
        for (j in floor(y0).toInt() until minOf(h, ceil(y1).toInt())) {
            val ky = minOf(y1, j + 1.0) - maxOf(y0, j.toDouble())
            for (i in floor(x0).toInt() until minOf(w, ceil(x1).toInt())) {
                val k = ky * (minOf(x1, i + 1.0) - maxOf(x0, i.toDouble())); if (k <= 0) continue
                val p = px[j * w + i]; val pa = (p ushr 24) * k
                a += pa; r += (p shr 16 and 255) * pa; g += (p shr 8 and 255) * pa; b += (p and 255) * pa; area += k
            }
        }
        val s = if (a > 0) a else 1.0
        out[y * n + x] = ((a / area).toInt().coerceIn(0, 255) shl 24) or (round(r / s).toInt() shl 16) or (round(g / s).toInt() shl 8) or round(b / s).toInt()
    }
    return out
}
private suspend fun cells(url: String, n: Int): IntArray? {
    val b = ImageStore.pixels(url) ?: return null
    return withContext(Dispatchers.Default) {
        runCatching { val s = if (b.width > 400) Bitmap.createScaledBitmap(b, 200, 200, true) else b; val px = IntArray(s.width * s.height); s.getPixels(px, 0, s.width, 0, 0, s.width, s.height); shrink(px, s.width, s.height, n) }.getOrNull()
    }
}

/** The cover shrunk to 6x6 colours (36 cells of r, g, b), the form the lamp reads. */
object CoverColours {
    private val cache = LinkedHashMap<String, FloatArray>()
    fun cached(url: String): FloatArray? = cache[url]
    suspend fun load(url: String): FloatArray? {
        cache[url]?.let { return it }
        val px = cells(url, 6) ?: return null
        val out = FloatArray(108) { i -> (px[i / 3] shr (16 - 8 * (i % 3)) and 255) / 255f }
        cache[url] = out
        if (cache.size > 12) cache.remove(cache.keys.first { it != url })
        return out
    }

    /** the player bar's glass: the cover's average colour, darkened, and never lighter than a dark grey (a white or grey cover gave
     *  a mid-grey bar that the grey artist name disappeared into) */
    fun bar(c: FloatArray): Color {
        val n = maxOf(1, c.size / 3)
        var r = 0f; var g = 0f; var b = 0f
        for (k in 0 until c.size / 3) { r += c[k * 3] / n; g += c[k * 3 + 1] / n; b += c[k * 3 + 2] / n }
        val dim = minOf(0.55f, 0.24f / maxOf(0.01f, 0.2126f * r + 0.7152f * g + 0.0722f * b))
        return Color((r * dim).coerceIn(0f, 1f), (g * dim).coerceIn(0f, 1f), (b * dim).coerceIn(0f, 1f))
    }
}

object CoverInk {
    private fun luma(c: Rgb) = 0.299 * c.r + 0.587 * c.g + 0.114 * c.b
    private fun lin(v: Double): Double { val s = v / 255; return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4) }
    fun relLum(c: Rgb) = 0.2126 * lin(c.r) + 0.7152 * lin(c.g) + 0.0722 * lin(c.b)
    fun contrast(a: Double, b: Double) = (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)

    private fun hueOf(c: Rgb): Double {
        val r = c.r / 255; val g = c.g / 255; val b = c.b / 255
        val mx = maxOf(r, g, b); val d = mx - minOf(r, g, b)
        if (d == 0.0) return 0.0
        val h = 60 * when (mx) { r -> ((g - b) / d).rem(6.0); g -> (b - r) / d + 2; else -> (r - g) / d + 4 }
        return if (h < 0) h + 360 else h
    }

    /** The most common colour (4 bits a channel) of rows y0 until y1, as the mean of that bucket. */
    fun dominant(px: IntArray, w: Int, y0: Int, y1: Int): Rgb {
        val count = LinkedHashMap<Int, IntArray>()
        for (k in y0 * w until y1 * w) {
            val p = px[k]; if (p ushr 24 < 16) continue
            val r = p shr 16 and 255; val g = p shr 8 and 255; val b = p and 255
            val e = count.getOrPut((r shr 4 shl 8) or (g shr 4 shl 4) or (b shr 4)) { IntArray(4) }
            e[0]++; e[1] += r; e[2] += g; e[3] += b
        }
        val best = count.values.maxByOrNull { it[0] } ?: return Rgb(38.0, 38.0, 42.0)
        return Rgb(round(best[1].toDouble() / best[0]), round(best[2].toDouble() / best[0]), round(best[3].toDouble() / best[0]))
    }

    /** The colour of a fade: the edge's dominant colour, scaled so its brightness is the edge's average brightness x .35. */
    fun edgeColour(px: IntArray, w: Int, y0: Int, y1: Int): Rgb {
        val c = dominant(px, w, y0, y1); val lc = luma(c)
        var s = 0.0
        for (k in y0 * w until y1 * w) { val p = px[k]; s += 0.299 * (p shr 16 and 255) + 0.587 * (p shr 8 and 255) + 0.114 * (p and 255) }
        val k = if (lc > 1) minOf(4.0, s / maxOf(1, (y1 - y0) * w) * 0.35 / lc) else 0.0
        return Rgb(minOf(255.0, round(c.r * k)), minOf(255.0, round(c.g * k)), minOf(255.0, round(c.b * k)))
    }

    /** A fade is never much darker than the backdrop it lies on: a cover with a black edge and light shapes made a hard black bar of it.
     *  The darker it is, the more it takes the backdrop's own colour, a little darker. */
    fun soft(c: Rgb, palette: FloatArray): Rgb {
        val n = palette.size / 3 - 1; val k = 255 * 0.62 * 0.85 / n
        fun mean(o: Int) = (1..n).sumOf { palette[it * 3 + o].toDouble() } * k
        val m = Rgb(mean(0), mean(1), mean(2)); val least = luma(m); val own = luma(c)
        if (least <= 0.5 || own >= least) return c
        val t = 1 - own / least
        return Rgb(c.r + (m.r - c.r) * t, c.g + (m.g - c.g) * t, c.b + (m.b - c.b) * t)
    }

    /** The text colour for a cover whose dominant colour is `c`. */
    fun inkFor(c: Rgb): Ink {
        val d = maxOf(c.r, c.g, c.b) - minOf(c.r, c.g, c.b)
        // a strong colour: its inverse is near white with only a hint of the tint (cyan on red is as light as the red, and turns grey
        // where it is see-through), and it is hardly see-through at all
        val vivid = ((d - 90) / 90).coerceIn(0.0, 1.0)
        var ink = if (d < 26) Rgb(255.0, 255.0, 255.0) else {
            val h = hueOf(c)
            val w = if (h in 15.0..75.0) 0.7 else if (d >= 60) 0.45 + 0.33 * vivid else 0.2
            fun f(v: Double): Double { val inv = 255 - v; return round(inv + (255 - inv) * w) }
            Rgb(f(c.r), f(c.g), f(c.b))
        }
        val l = luma(c) / 255
        var a = maxOf(if (l >= 0.5) 0.5 else minOf(1.0, 0.5 + (0.5 - l)), 0.94 * vivid)
        // what the ink sits on: the cover darkened to 35 % and lifted by the lamp's 1.75
        val bg = Rgb(minOf(255.0, c.r * 0.6), minOf(255.0, c.g * 0.6), minOf(255.0, c.b * 0.6))
        val bgL = relLum(bg)
        for (n in 0 until 10) {
            if (contrast(relLum(bg.to(ink, a)), bgL) >= 4.5) break
            if (a < 1) a = minOf(1.0, a + 0.12) else {
                val v = if (bgL < 0.4) 255.0 else 0.0
                ink = ink.to(Rgb(v, v, v), 0.3).let { Rgb(round(it.r), round(it.g), round(it.b)) }
            }
        }
        return Ink(ink, round(a * 1000) / 1000)
    }

    /** The ink made to suit the backdrop it is really on (`palette`: the lamp's colours). The sung words stand about as far from the
     *  unsung ones on every cover: with one fixed strength they were 2 times as bright on a glowing orange and 7 times on black. */
    fun fit(ink: Ink, palette: FloatArray): Ink {
        val size = doubleArrayOf(0.182, 0.150, 0.126, 0.168, 0.112, 0.080, 0.066, 0.090, 0.062, 0.074)
        val n = palette.size / 3 - 1; if (n < 1) return ink
        // the lamp's usual brightness behind the lyrics: its shapes', by their size, with the darker liquid between them
        var sum = Rgb(0.0, 0.0, 0.0); var light = 0.0; var all = 0.0
        for (i in 0 until n) {
            val c = Rgb(palette[3 + i * 3] * 255.0, palette[4 + i * 3] * 255.0, palette[5 + i * 3] * 255.0); val k = size[i % size.size]
            light += relLum(c) * k; all += k
            sum = Rgb(sum.r + c.r * k, sum.g + c.g * k, sum.b + c.b * k)
        }
        light = light / all * 0.62
        // one colour of that brightness stands for the whole backdrop
        val mean = Rgb(sum.r / all, sum.g / all, sum.b / all); val k = (light / maxOf(0.0005, relLum(mean))).pow(1 / 2.2)
        val bg = Rgb(minOf(255.0, mean.r * k), minOf(255.0, mean.g * k), minOf(255.0, mean.b * k)); val bgL = relLum(bg) + 0.05
        var c = ink.c; var a = ink.a
        fun seen(x: Double) = relLum(bg.to(c, x)) + 0.05
        // the sung words first: clear of the backdrop themselves
        // (made paler four times at most: something of the cover's tint stays)
        var paler = 0
        for (i in 0 until 12) { if (seen(a) / bgL >= 12 || paler == 4) break; if (a < 1) a = minOf(1.0, a + 0.08) else { paler++; c = c.to(Rgb(255.0, 255.0, 255.0), 0.3) } }
        val sung = seen(a)
        // then the unsung ones, far fainter (words are lit to the moment they are sung, and that has to be seen at a glance: over five
        // times as bright on every cover), but never lost in the backdrop
        val want = maxOf(sung / (7 * maxOf(1.0, sung / bgL / 12).pow(0.2)), bgL * 1.5)
        var lo = 0.04; var hi = 0.8
        repeat(12) { val m = (lo + hi) / 2; if (seen(a * m) < want) lo = m else hi = m }
        return Ink(c, a, lo)
    }

    /** The fade's alpha at each stop (top fade from the top edge down; the bottom one is the mirror image). */
    val fadeAlpha = floatArrayOf(0.96f, 0.93f, 0.85f, 0.72f, 0.55f, 0.36f, 0.19f, 0.07f, 0f)
    val fadeAt = floatArrayOf(0f, 0.08f, 0.16f, 0.26f, 0.38f, 0.52f, 0.66f, 0.82f, 1f)

    private val looks = LinkedHashMap<String, CoverLook>()
    private const val N = 40
    fun cached(u: String): CoverLook? = looks[u]
    suspend fun load(u: String): CoverLook? {
        looks[u]?.let { return it }
        val px = cells(u, N) ?: return null
        val lamp = CoverColours.load(u)?.let { Lava.palette(it) }
        fun edge(y0: Int, y1: Int) = edgeColour(px, N, y0, y1).let { c -> lamp?.let { soft(c, it) } ?: c }
        val look = CoverLook(inkFor(dominant(px, N, 0, N)).let { i -> lamp?.let { fit(i, it) } ?: i }, edge(0, 10), edge(N - 10, N))
        looks[u] = look
        if (looks.size > 20) looks.remove(looks.keys.first { it != u })
        return look
    }
}

/** The dither over the backdrop: a 128 px tile of random white and black pixels at 0-3 / 255 opacity (made once). */
object Grain {
    val image: Bitmap by lazy {
        val n = 128
        Bitmap.createBitmap(IntArray(n * n) { (Random.nextInt(4) shl 24) or if (Random.nextBoolean()) 0xFFFFFF else 0 }, n, n, Bitmap.Config.ARGB_8888)
    }
}
