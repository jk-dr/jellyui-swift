package app.monarth.android

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Where the capsules of `InfoTags` are, and their outline: side by side, or on the way into the sign in their middle, flowing into one
 *  another like jelly. (The same sums as on the iPhone: TagDrops in NowPlaying.swift.) From the middle, in dp. `p`: 1 the capsules, 0 the information
 *  sign; between them they collapse straight into it, and it swallows what is in them. `a`, `b`, `c`: how wide they are (0: not there), `room` how wide they may be,
 *  `loose` how far one of them is from having its size (0..1). */
class TagDrops(p: Float, a: Float, b: Float, c: Float = 0f, room: Float = Float.MAX_VALUE, loose: Float = 0f) {
    class Drop(val mid: Float, val width: Float, val there: Float) { val from get() = mid - width / 2; val to get() = mid + width / 2 }
    /** what is in a capsule: where it starts, what part of it shows, and how strongly */
    class Content(val start: Float, val from: Float, val to: Float, val seen: Float, /** how softly it ends at the two sides, where it goes under its neighbours */ val soft0: Float, val soft1: Float) {
        val mask: List<Pair<Float, Float>> get() {
            val w = to - from
            if (w <= 0) return listOf(0f to 1f, 1f to 1f)
            return listOf(0f to (if (soft0 > 0) 0f else 1f), min(0.5f, soft0 / w) to 1f, max(0.5f, 1 - soft1 / w) to 1f, 1f to (if (soft1 > 0) 0f else 1f))
        }
    }
    val drops: List<Drop>; val inside: List<Content>; val width: Float; val high: Float
    /** from how far away they flow together, and how wide the sign's drop is squashed (1: round) */
    val flow: Float; val across: Float
    /** how much is seen of the sign; where its middle is among the tags, and how far around it it swallows what is in them */
    val one: Float; val part: Float; val hole: Float
    /** how much smaller all of it is, to fit */
    val fit: Float

    init {
        // (a spring's overshoot: below 0 they have run into one another and are pressed upwards, over 1 they are a little too long, and thinner)
        val over = max(0f, p - 1); val q = p.coerceIn(0f, 1f) + 0.35f * over; val press = min(0.25f, 1.6f * max(0f, -p))
        val apart = ease(0f, 0.3f, q) * (1 - ease(0.7f, 1f, q))
        val w = listOf(max(0f, a), max(0f, b), max(0f, c)); val t = w.map { min(1f, it / H) }
        val ab = t[0] * t[1]; val bc = t[1] * t[2]; val ac = t[0] * t[2] * (1 - t[1])
        val all = w[0] + w[1] + w[2] + GAP * (ab + bc + ac)
        val ends = listOf(-all / 2 + w[0] / 2, -all / 2 + w[0] + GAP * (ab + ac / 2) + w[1] / 2, all / 2 - w[2] / 2)
        val d = List(3) { i -> Drop(ends[i] * q, (H * (1 - press) + (max(w[i], H) - H) * q) * t[i], t[i]) }
        drops = d
        high = H * (1 + press - min(0.2f, 1.2f * over) - 0.06f * apart); across = 1 - press
        flow = 28 * max(apart, min(1f, loose))
        width = 2 * max(0f, d.filter { it.there > 0 }.maxOfOrNull { max(-it.from, it.to) } ?: 0f)
        // where two of them part. Of two, the sign swallows there; of three, in the middle one
        val x = listOf((d[0].to + d[1].from) / 2, (d[1].to + d[2].from) / 2)
        part = x[0] * ab * (1 - t[2]) + x[1] * bc * (1 - t[0]) + (d[0].to + d[2].from) / 2 * ac
        // the outer ones go in with their outer ends, the side next to the sign first; one in the middle, or alone, fades where it is
        val still = ease(0.75f, 1f, q); val soft = 14 * (1 - ease(0.8f, 1f, q))
        inside = List(3) { i ->
            val l = if (i == 0) 0f else if (i == 1) t[0] else 1 - (1 - t[0]) * (1 - t[1]); val r = if (i == 2) 0f else if (i == 1) t[2] else 1 - (1 - t[1]) * (1 - t[2])
            val first = r * (1 - l); val last = l * (1 - r); val mid = 1 - first - last; val e = d[i]
            Content(e.from * first + (e.to - w[i]) * last + (e.mid - w[i] / 2) * mid,
                if (i == 0) e.from else e.from + (x[i - 1] - e.from) * l, if (i == 2) e.to else e.to + (x[i] - e.to) * r, t[i] * (first + last + mid * still), soft * l, soft * r)
        }
        hole = -SOFT + (SOFT + 18) * (1 - ease(0.3f, 1f, q))
        one = (1 - ease(0.2f, 0.7f, q)) * min(1f, t[0] + t[1] + t[2])
        fit = 1 - (1 - min(1f, room / max(1f, all))) * min(1f, q)
    }

    /** how strongly what is in them shows along the whole width (0..1): not at all at the sign, softly more away from it */
    val mask: List<Pair<Float, Float>> get() {
        if (width <= 0) return listOf(0f to 1f, 1f to 1f)
        val c = width / 2; val far = max(0f, hole)
        return listOf(0f, c + part - far - SOFT, c + part - far, c + part, c + part + far, c + part + far + SOFT, width).map { it.coerceIn(0f, width) }
            .map { it / width to ((kotlin.math.abs(it - c - part) - hole) / SOFT).coerceIn(0f, 1f) }
    }

    /** half the height of the outline at `x`; 0: nothing there. Every capsule draws the others' edges towards it (a smooth smallest distance),
     *  so that they reach for one another, and bulge where they have run together. */
    fun half(x: Float): Float {
        val r = high / 2
        fun far(y: Float): Float {
            var s = Float.MAX_VALUE
            for (d in drops) {
                if (d.there <= 0) continue
                // (a drop that is just coming is small and round)
                val t = r * d.there; val c = min(d.width / 2, t); val u = abs(x - d.mid) - (d.width / 2 - c); val v = y - (t - c)
                val e = sqrt(max(u, 0f) * max(u, 0f) + max(v, 0f) * max(v, 0f)) + min(max(u, v), 0f) - c
                val h = if (flow > 0 && s < Float.MAX_VALUE) max(0f, flow - abs(s - e)) / flow else 0f
                s = min(s, e) - h * h * h * flow / 6
            }
            return s
        }
        if (far(0f) >= 0) return 0f
        var a = 0f; var b = r + flow
        repeat(14) { val m = (a + b) / 2; if (far(m) < 0) a = m else b = m }
        return a
    }

    /** the outline around (x, y), `d` pixels to a dp */
    fun path(x: Float, y: Float, d: Float): Path = Path().apply {
        val there = drops.filter { it.there > 0 }
        if (flow < 0.1f) {
            for (c in there) addRoundRect(RoundRect(Rect(x + c.from * d, y - high / 2 * c.there * d, x + c.to * d, y + high / 2 * c.there * d), CornerRadius(min(high, c.width) / 2 * d)))
            return@apply
        }
        // those that hang together are one outline
        val groups = mutableListOf<MutableList<Drop>>()
        for (c in there) { val l = groups.lastOrNull()?.last(); if (l != null && half((l.to + c.from) / 2) > 0) groups.last() += c else groups += mutableListOf(c) }
        for (g in groups) {
            fun end(inside: Float, outside: Float): Float { var a = inside; var b = outside; repeat(14) { val m = (a + b) / 2; if (half(m) > 0) a = m else b = m }; return a }
            val l = end(g.first().mid, g.first().from - flow); val e = end(g.last().mid, g.last().to + flow); val n = 150
            // (closer together at the round ends)
            val xs = FloatArray(n + 1) { k -> (l + e) / 2 - (e - l) / 2 * cos(Math.PI * k / n).toFloat() }; val ys = FloatArray(n + 1) { k -> if (k == 0 || k == n) 0f else half(xs[k]) }
            moveTo(x + l * d, y)
            for (k in 1..n) lineTo(x + xs[k] * d, y - ys[k] * d)
            for (k in n - 1 downTo 1) lineTo(x + xs[k] * d, y + ys[k] * d)
            close()
        }
    }

    companion object {
        const val H = 29f
        const val GAP = 6f
        const val SOFT = 12f
        fun ease(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }
    }
}
