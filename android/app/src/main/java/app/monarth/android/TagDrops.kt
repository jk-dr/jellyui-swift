package app.monarth.android

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Where the capsules of `InfoTags` are, and their outline: side by side, or on the way into the sign in their middle, as one shape as soon
 *  as they touch. (The same sums as on the iPhone: TagDrops in NowPlaying.swift.) From the middle, in dp. `p`: 1 the capsules, 0 the information
 *  sign; between them they collapse straight into it, and it swallows what is in them. `a`, `b`, `c`: how wide they are (0: not there), `room` how wide they may be. */
class TagDrops(p: Float, a: Float, b: Float, c: Float = 0f, room: Float = Float.MAX_VALUE) {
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
    /** two that are side by side, and how far the neck between them reaches */
    val necks: List<Triple<Int, Int, Float>>
    /** how much is seen of the sign; where its middle is among the tags, and how far around it it swallows what is in them */
    val one: Float; val part: Float; val hole: Float
    /** how much smaller all of it is, to fit */
    val fit: Float

    init {
        val q = max(0f, p); val flat = max(0f, -p) // (below 0: a spring's overshoot squashes the sign's drop)
        val w = listOf(max(0f, a), max(0f, b), max(0f, c)); val t = w.map { min(1f, it / H) }
        val ab = t[0] * t[1]; val bc = t[1] * t[2]; val ac = t[0] * t[2] * (1 - t[1])
        val all = w[0] + w[1] + w[2] + GAP * (ab + bc + ac)
        val ends = listOf(-all / 2 + w[0] / 2, -all / 2 + w[0] + GAP * (ab + ac / 2) + w[1] / 2, all / 2 - w[2] / 2)
        val d = List(3) { i -> Drop(ends[i] * q, (H + (max(w[i], H) - H) * q) * t[i] + flat * H * 1.1f, t[i]) }
        drops = d
        high = H * (1 - min(0.3f, flat * 0.9f))
        val reach = 12 * (1 - ease(0.72f, 1f, q))
        necks = listOf(Triple(0, 1, reach * ab), Triple(1, 2, reach * bc), Triple(0, 2, reach * ac)).filter { it.third > 0.1f }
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

    /** half the height of a neck at its thinnest; 0: none (apart, or one shape already) */
    fun thin(n: Triple<Int, Int, Float>): Float {
        val half = half(n); val far = high / 2 + n.third
        if (half <= 0.5f || half >= far) return 0f
        return (sqrt(far * far - half * half) - n.third).let { if (it > 0.4f) it else 0f }
    }
    private fun half(n: Triple<Int, Int, Float>) = (drops[n.second].from - drops[n.first].to + high) / 2

    /** the outline around (x, y), `d` pixels to a dp */
    fun path(x: Float, y: Float, d: Float): Path {
        var all: Path? = null
        fun add(p: Path) { all = all?.let { Path.combine(PathOperation.Union, it, p) } ?: p }
        for (c in drops) if (c.there > 0) add(Path().apply { addRoundRect(RoundRect(Rect(x + c.from * d, y - high / 2 * d, x + c.to * d, y + high / 2 * d), CornerRadius(high / 2 * d))) })
        for (n in necks) {
            val t = thin(n); if (t <= 0) continue
            // a hollow on each side that touches both: round, `neck` its radius
            val r = high / 2; val far = r + n.third
            val m = x + (drops[n.first].to + drops[n.second].from) / 2 * d; val tx = half(n) * (1 - r / far) * d; val ty = (t + n.third) * r / far * d; val deep = 2 * t * d - ty
            add(Path().apply {
                moveTo(m - tx, y - ty); quadraticTo(m, y - deep, m + tx, y - ty)
                lineTo(m + tx, y + ty); quadraticTo(m, y + deep, m - tx, y + ty); close()
            })
        }
        return all ?: Path()
    }

    companion object {
        const val H = 29f
        const val GAP = 6f
        const val SOFT = 12f
        fun ease(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }
    }
}
