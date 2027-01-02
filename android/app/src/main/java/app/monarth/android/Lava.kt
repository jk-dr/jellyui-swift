package app.monarth.android

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** The lava lamp behind the full-screen player: where each blob is, how big, and its colour. Worked out once a frame here;
 *  the shader (AGSL, below) only draws them.
 *  Lengths are in screen heights: x runs 0...aspect, y runs 0 (top)...1 (bottom). */
object Lava {
    const val bigs = 5
    const val smalls = 5
    const val count = bigs + smalls

    private fun smooth(a: Double, b: Double, x: Double): Double { val t = ((x - a) / (b - a)).coerceIn(0.0, 1.0); return t * t * (3 - 2 * t) }

    private val R = doubleArrayOf(0.182, 0.150, 0.126, 0.168, 0.112)
    private val S = doubleArrayOf(0.080, 0.066, 0.090, 0.062, 0.074)
    // the large ones: slow, rising and sinking past each other and past the screen's ends; the small ones wander across them
    private fun placeX(i: Int, t: Double, aspect: Double): Double {
        if (i < bigs) { val k = i.toDouble(); val rise = t * (0.30 + 0.047 * k) + k * 2.4; return aspect * (0.5 + 0.40 * sin(t * (0.19 + 0.031 * k) + k * 1.9 + 0.6 * sin(rise * 0.5))) }
        val k = (i - bigs).toDouble(); return aspect * (0.5 + 0.48 * sin(t * (0.37 + 0.043 * k) + k * 2.71))
    }
    private fun placeY(i: Int, t: Double): Double {
        if (i < bigs) { val k = i.toDouble(); val rise = t * (0.30 + 0.047 * k) + k * 2.4; return 0.5 + 0.50 * sin(rise) + 0.05 * sin(rise * 2.3 + k) }
        val k = (i - bigs).toDouble(); return 0.5 + 0.54 * sin(t * (0.52 + 0.061 * k) + k * 1.37)
    }

    /** x, y, radius, angle, stretch, taper and phase for every shape at time `t` */
    fun blobs(t: Double, aspect: Double, out: FloatArray = FloatArray(count * 7)): FloatArray {
        val x = DoubleArray(count) { placeX(it, t, aspect) }; val y = DoubleArray(count) { placeY(it, t) }
        val r = DoubleArray(count) { i -> if (i < bigs) R[i] * (1 + 0.08 * sin(t * (0.5 + 0.06 * i) + i * 3.0)) else S[i - bigs] }
        val stretch = DoubleArray(count)
        for (i in 0 until count) {
            val k = i.toDouble(); val vx = (placeX(i, t + 0.05, aspect) - x[i]) / 0.05; val vy = (placeY(i, t + 0.05) - y[i]) / 0.05
            // drawn out by its speed
            stretch[i] = 1.10 + 0.20 * sin(t * (0.31 + 0.027 * k) + k * 1.7) + minOf(0.25, sqrt(vx * vx + vy * vy) * 0.9)
        }
        // a small one that drifts into a large one is swallowed: it shrinks to nothing as it sinks in, and the large one swells by as
        // much and bulges. On its way out the other side it buds off again.
        for (s in bigs until count) {
            val mine = r[s]; var eaten = 0.0
            for (b in 0 until bigs) {
                val d = sqrt((x[s] - x[b]) * (x[s] - x[b]) + (y[s] - y[b]) * (y[s] - y[b]))
                val k = 1 - smooth(0.20, 1.10, d / r[b])
                if (k > 0) { r[b] = sqrt(r[b] * r[b] + k * mine * mine * 1.6); stretch[b] += 0.10 * k * (1 - k) * 4 }
                eaten = maxOf(eaten, k)
            }
            r[s] = mine * (1 - eaten)
        }
        for (i in 0 until count) {
            val k = i.toDouble(); val o = i * 7
            out[o] = x[i].toFloat(); out[o + 1] = y[i].toFloat(); out[o + 2] = r[i].toFloat()
            // (turned by a slow sway of its own, not by its direction: that would flip as it turns round)
            out[o + 3] = (0.7 * sin(t * (0.23 + 0.03 * k) + k * 2.2) + k * 0.9).toFloat()
            out[o + 4] = stretch[i].toFloat()
            out[o + 5] = (0.26 * sin(t * (0.27 + 0.021 * k) + k * 2.9)).toFloat()
            out[o + 6] = (t * (0.42 + 0.035 * k) + k * 1.93).toFloat()
        }
        return out
    }

    /** Monarth's own colours (the logo's deep red, the app's pink, near black): for a song without a cover */
    val monarth: FloatArray = run {
        val red = floatArrayOf(0.46f, 0.06f, 0.09f); val wine = floatArrayOf(0.30f, 0.04f, 0.07f); val rose = floatArrayOf(0.62f, 0.27f, 0.29f); val pink = floatArrayOf(0.72f, 0.47f, 0.47f); val dark = floatArrayOf(0.07f, 0.03f, 0.04f)
        floatArrayOf(0.11f, 0.025f, 0.035f) + listOf(red, wine, rose, dark, red, pink, dark, wine, rose, red).flatMap { it.toList() }
    }

    private class C(val r: Float, val g: Float, val b: Float) {
        val lum get() = 0.299f * r + 0.587f * g + 0.114f * b
        val max get() = maxOf(r, g, b)
        val sat get() = max - minOf(r, g, b)
        operator fun times(k: Float) = C(r * k, g * k, b * k)
        fun to(o: C, k: Float) = C(r + (o.r - r) * k, g + (o.g - g) * k, b + (o.b - b) * k)
        fun dist(o: C): Float { val x = r - o.r; val y = g - o.g; val z = b - o.b; return sqrt(x * x * 0.9f + y * y * 1.4f + z * z * 0.7f) }
    }

    /** A cover's colours for the lamp: the background first, then one per blob (r, g, b each).
     *  `cells`: the cover shrunk to 36 colours. */
    fun palette(cells: FloatArray): FloatArray {
        val c = List(cells.size / 3) { C(cells[it * 3], cells[it * 3 + 1], cells[it * 3 + 2]) }
        if (c.isEmpty()) return FloatArray((count + 1) * 3) { 0.15f }
        val n = c.size.toFloat()
        val mean = C(c.fold(0f) { a, x -> a + x.r } / n, c.fold(0f) { a, x -> a + x.g } / n, c.fold(0f) { a, x -> a + x.b } / n)
        // five colours of the cover, as unlike each other as it has: the strongest first, then always the furthest from those taken
        // (Swift's max keeps the last of equals)
        fun best(score: (C) -> Float): C { var b = c[0]; var v = score(b); for (x in c) { val s = score(x); if (s >= v) { b = x; v = s } }; return b }
        val picked = mutableListOf(best { it.sat * 1.4f + it.lum * 0.5f })
        while (picked.size < 5) picked += best { x -> picked.minOf { it.dist(x) } * (0.6f + x.sat + 0.5f * x.lum) }
        // the colour that holds the lamp together: the cover's average, leaning to its strongest colour
        val tone = mean.to(picked[0] * (mean.lum / maxOf(0.02f, picked[0].lum)), 0.5f)
        // the liquid: that colour, a good way down but not black, so the wax sits in it instead of standing out hard
        var base = tone * minOf(1.6f, 0.26f / maxOf(0.02f, tone.lum))
        if (base.max > 0.58f) base *= 0.58f / base.max
        // how much of the cover is black: from none (a third of it) to nearly all. A mostly black cover keeps a dark lamp, with only
        // what really is bright in it glowing; its near-blacks used to be lifted to the same grey as any other colour
        val black = smooth(0.33, 0.80, c.count { it.lum < 0.15f }.toDouble() / c.size).toFloat()
        // the wax: bright enough to stand off the liquid, never so bright that the lyrics on it are hard to read
        val wax = picked.map { x ->
            val l = maxOf(0.02f, x.lum)
            val want = minOf(0.50f - 0.10f * black, maxOf(0.36f - 0.24f * black, l * 1.05f))
            var y = x * minOf(want / l, 6f)
            // a pale cover averages out to grey: what colour there is, is brought up
            val k = 1 + 1.1f * maxOf(0f, 1 - y.sat / 0.45f)
            y = C(maxOf(0f, want + (y.r - want) * k), maxOf(0f, want + (y.g - want) * k), maxOf(0f, want + (y.b - want) * k))
            // colours far from the lamp's tone (blue wax in an orange lamp) are drawn towards it: related, not clashing
            val near = tone * (want / maxOf(0.02f, tone.lum))
            y = y.to(near, 0.10f + 0.28f * minOf(1f, y.dist(near) / 0.6f))
            if (y.max > 0.95f) y *= 0.95f / y.max
            // and never so luminous that near-white text is hard to read on it (as the eye sees it: a full red or orange glared)
            fun lin(v: Float) = maxOf(0f, v).pow(2.2f)
            val seen = 0.2126f * lin(y.r) + 0.7152f * lin(y.g) + 0.0722f * lin(y.b)
            val most = 0.085f - 0.015f * minOf(1f, y.sat / 0.5f)
            if (seen > most) y *= (most / seen).pow(1 / 2.2f)
            y
        }
        // how much of a night scene the cover is: 0 with few dark parts, 1 when most of it is dark
        val night = smooth(0.12, 0.48, c.count { it.lum < 0.27f }.toDouble() / c.size).toFloat()
        // then some of the shapes are its shadows: its own dark colours (black takes a little of the lamp's tone), up to three in ten
        // (more and the whole screen goes dark), so the bright ones glow against them as the lights do in the picture. A bright cover has none.
        val darks = c.filter { it.lum < 0.27f }.sortedByDescending { it.sat }
        val shade = listOf(0, darks.size / 2).mapNotNull { darks.getOrNull(it) }.map { x ->
            val l = x.lum; val want = maxOf(0.08f - 0.045f * black, minOf(0.15f, l))
            val t = tone * (want / maxOf(0.02f, tone.lum)); val y = (if (l > 0.02f) x * (want / l) else t).to(t, 0.4f)
            if (y.max > 0.4f) y * (0.4f / y.max) else y
        }
        base *= (1 - 0.35f * night) * (1 - 0.4f * black)
        val shadows = listOf(3, 6, 8, 1, 4).take(if (shade.isEmpty()) 0 else (night * 3 + black * 2).roundToInt())
        val order = intArrayOf(0, 1, 2, 3, 4, 2, 0, 1, 4, 3, 0, 1)
        val out = FloatArray((count + 1) * 3)
        fun put(i: Int, w: C) { out[i * 3] = w.r; out[i * 3 + 1] = w.g; out[i * 3 + 2] = w.b }
        put(0, base)
        for (i in 0 until count) { val s = shadows.indexOf(i); put(i + 1, if (s >= 0) shade[s % shade.size] else wax[order[i]]) }
        return out
    }

    fun mix(a: FloatArray, b: FloatArray, k: Float): FloatArray = if (k <= 0 || a.size != b.size) a else if (k >= 1) b else FloatArray(a.size) { a[it] + (b[it] - a[it]) * k }

    /** The shader: each shape has its own outline, which keeps changing: it stretches, tapers and bends as it drifts, and shapes that
     *  meet flow into one. b: x, y, radius, angle, stretch, taper, phase each; c: the liquid's colour, then one per blob. */
    const val AGSL = """
uniform float2 size;
uniform float b[70];
uniform float c[33];

half4 main(float2 position) {
    float2 p = position / size.y;
    float3 liquid = float3(c[0], c[1], c[2]);
    float F = 0.0;
    float W = 0.0;
    float A = 0.0;
    float3 wax = float3(0.0);
    float3 around = float3(0.0);
    for (int i = 0; i < 10; i++) {
        float2 at = float2(b[i * 7], b[i * 7 + 1]);
        float r = max(b[i * 7 + 2], 0.001);
        float2 d = (p - at) / r;
        float cs = cos(b[i * 7 + 3]);
        float sn = sin(b[i * 7 + 3]);
        float2 u = float2(cs * d.x + sn * d.y, cs * d.y - sn * d.x); // along the shape is y
        // its own slow bends: waves about as long as the shape, so it leans and bulges but never breaks into streaks
        float ph = b[i * 7 + 6];
        u += 0.27 * float2(sin(u.y * 1.25 + ph), sin(u.x * 1.10 + ph * 1.31 + 2.0));
        u.y /= b[i * 7 + 4];
        u.x *= b[i * 7 + 4] * (1.0 + b[i * 7 + 5] * clamp(u.y, -1.3, 1.3)); // narrower at one end: a drop
        float q = min(dot(u, u), 80.0);
        F += exp(1.05 * (1.0 - q)) * smoothstep(0.0, 0.03, r);
        float w = r * r * exp(-0.85 * q) + 1e-6; // colours bleed into each other over a wide band
        W += w;
        float3 col = float3(c[3 + i * 3], c[4 + i * 3], c[5 + i * 3]);
        wax += w * col;
        // the liquid has no colour of its own to speak of: every place takes on the colours of the shapes round it, over about a
        // third of the screen, so the whole background shifts from one to the next
        float2 away = p - at;
        float a = (0.05 + r) * exp(-dot(away, away) * 11.0) + 1e-5;
        A += a;
        around += a * col;
    }
    wax /= W;
    around /= A;
    liquid = mix(liquid, around * 0.74, 0.80) * (0.92 + 0.16 * p.y); // a little lighter towards the lamp below
    float body = smoothstep(0.05, 2.25, F); // a wide, soft edge: a shape, but no outline
    float core = smoothstep(1.4, 4.2, F);   // a little brighter towards the middle
    float3 o = mix(liquid, wax * (0.90 + 0.22 * core), body);
    // a pale spot is held down so light lyrics stand out
    float L = dot(o, float3(0.299, 0.587, 0.114));
    o /= 1.0 + max(L - 0.44, 0.0) * 2.2;
    return half4(half3(o), 1.0);
}
"""

    /** The same picture worked out here, for Android 12, which has no shaders of an app's own: w x h pixels, small, to be stretched. */
    fun paint(b: FloatArray, c: FloatArray, w: Int, h: Int, out: IntArray) {
        val cs = FloatArray(count) { cos(b[it * 7 + 3]) }; val sn = FloatArray(count) { sin(b[it * 7 + 3]) }
        for (y in 0 until h) for (x in 0 until w) out[y * w + x] = pixel((x + 0.5f) / h, (y + 0.5f) / h, b, c, cs, sn)
    }
    private fun step(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }
    private fun pixel(px: Float, py: Float, b: FloatArray, c: FloatArray, cs: FloatArray, sn: FloatArray): Int {
        var f = 0f; var w = 0f; var a = 0f
        var wr = 0f; var wg = 0f; var wb = 0f; var ar = 0f; var ag = 0f; var ab = 0f
        for (i in 0 until count) {
            val o = i * 7; val r = maxOf(b[o + 2], 0.001f)
            val fx = px - b[o]; val fy = py - b[o + 1]
            val dx = fx / r; val dy = fy / r
            var ux = cs[i] * dx + sn[i] * dy; var uy = cs[i] * dy - sn[i] * dx
            val ph = b[o + 6]; val sx = sin(uy * 1.25f + ph); val sy = sin(ux * 1.10f + ph * 1.31f + 2f)
            ux += 0.27f * sx; uy += 0.27f * sy
            uy /= b[o + 4]
            ux *= b[o + 4] * (1 + b[o + 5] * uy.coerceIn(-1.3f, 1.3f))
            val q = minOf(ux * ux + uy * uy, 80f)
            val e = exp(-0.85f * q)
            f += exp(1.05f * (1 - q)) * step(0f, 0.03f, r)
            val k = r * r * e + 1e-6f; w += k
            val cr = c[3 + i * 3]; val cg = c[4 + i * 3]; val cb = c[5 + i * 3]
            wr += k * cr; wg += k * cg; wb += k * cb
            val m = (0.05f + r) * exp(-(fx * fx + fy * fy) * 11f) + 1e-5f; a += m
            ar += m * cr; ag += m * cg; ab += m * cb
        }
        val body = step(0.05f, 2.25f, f); val glow = (0.90f + 0.22f * step(1.4f, 4.2f, f)) / w; val low = 0.92f + 0.16f * py
        fun mix(l: Float, near: Float, wax: Float): Float { val q = (l + (near / a * 0.74f - l) * 0.80f) * low; return q + (wax * glow - q) * body }
        val r = mix(c[0], ar, wr); val g = mix(c[1], ag, wg); val bl = mix(c[2], ab, wb)
        val s = 255f / (1 + maxOf(0.299f * r + 0.587f * g + 0.114f * bl - 0.44f, 0f) * 2.2f)
        fun q(v: Float) = (v * s + 0.5f).toInt().coerceIn(0, 255)
        return (255 shl 24) or (q(r) shl 16) or (q(g) shl 8) or q(bl)
    }
}
