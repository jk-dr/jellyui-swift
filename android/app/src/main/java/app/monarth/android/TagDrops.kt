package app.monarth.android

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Where the two capsules of `InfoTags` are, and their outline: side by side, or on the way into the sign in their middle, as one shape as
 *  soon as they touch. (The same sums as on the iPhone: TagDrops in NowPlaying.swift.) From the middle, in dp. `p`: 1 two capsules, 0 the
 *  information sign; between them both collapse straight into it, and it swallows what is in them. `a`, `b`: how wide the capsules are (0: not there). */
class TagDrops(p: Float, a: Float, b: Float) {
    class Drop(val mid: Float, val width: Float, val there: Float)
    /** what is in a capsule: where it starts, what part of it shows, and how strongly */
    class Content(val start: Float, val from: Float, val to: Float, val seen: Float)
    val left: Drop; val right: Drop; val inLeft: Content; val inRight: Content
    val width: Float; val high: Float; val neck: Float
    /** how much is seen of the sign; where the tags part, and how far around it the sign swallows what is in them */
    val one: Float; val part: Float; val hole: Float

    init {
        val q = max(0f, p); val flat = max(0f, -p) // (below 0: a spring's overshoot squashes the sign's drop)
        val ta = min(1f, a / H); val tb = min(1f, b / H); val both = ta * tb
        val all = a + b + GAP * both
        fun place(end: Float, w: Float, there: Float) = Drop(end * q, (H + (w - H) * q) * there + flat * H * 1.1f, there)
        val l = place(-all / 2 + a / 2, max(a, H), ta); val r = place(all / 2 - b / 2, max(b, H), tb)
        left = l; right = r
        high = H * (1 - min(0.3f, flat * 0.9f))
        neck = 12 * (1 - ease(0.72f, 1f, q)) * both
        val x = (a - b) / 2 * q * both; val l0 = l.mid - l.width / 2; val l1 = l.mid + l.width / 2; val r0 = r.mid - r.width / 2; val r1 = r.mid + r.width / 2
        part = x
        width = if (ta + tb > 0) 2 * max(-(if (ta > 0) l0 else r0), if (tb > 0) r1 else l1) else 0f
        // each goes in with its capsule's outer end, the side next to the sign first; one alone fades where it is
        val alone = ease(0.3f, 0.9f, q)
        inLeft = Content(l0 * both + (l.mid - a / 2) * (1 - both), l0, x + (l1 - x) * (1 - both), ta * (both + (1 - both) * alone))
        inRight = Content((r1 - b) * both + (r.mid - b / 2) * (1 - both), x + (r0 - x) * (1 - both), r1, tb * (both + (1 - both) * alone))
        hole = -SOFT + (SOFT + 18) * (1 - ease(0.3f, 1f, q))
        one = (1 - ease(0.2f, 0.7f, q)) * min(1f, ta + tb)
    }

    /** how strongly what is in them shows along the whole width (0..1): not at all at the sign, softly more away from it */
    val mask: List<Pair<Float, Float>> get() {
        if (width <= 0) return listOf(0f to 1f, 1f to 1f)
        val c = width / 2; val far = max(0f, hole)
        return listOf(0f, c + part - far - SOFT, c + part - far, c + part, c + part + far, c + part + far + SOFT, width).map { it.coerceIn(0f, width) }
            .map { it / width to ((kotlin.math.abs(it - c - part) - hole) / SOFT).coerceIn(0f, 1f) }
    }

    /** half the height of the neck at its thinnest; 0: none (apart, or one shape already) */
    val thin: Float get() {
        val half = gapHalf; val far = high / 2 + neck
        if (left.there <= 0 || right.there <= 0 || neck <= 0.1f || half <= 0.5f || half >= far) return 0f
        return (sqrt(far * far - half * half) - neck).let { if (it > 0.4f) it else 0f }
    }
    private val gapHalf get() = (right.mid - right.width / 2 - left.mid - left.width / 2 + high) / 2

    /** the outline around (x, y), `d` pixels to a dp */
    fun path(x: Float, y: Float, d: Float): Path {
        fun capsule(c: Drop) = Path().apply { addRoundRect(RoundRect(Rect(x + (c.mid - c.width / 2) * d, y - high / 2 * d, x + (c.mid + c.width / 2) * d, y + high / 2 * d), CornerRadius(high / 2 * d))) }
        if (right.there <= 0) return capsule(left)
        if (left.there <= 0) return capsule(right)
        val both = Path.combine(PathOperation.Union, capsule(left), capsule(right))
        val t = thin; if (t <= 0) return both
        // a hollow on each side that touches both drops: round, `neck` its radius
        val r = high / 2; val half = gapHalf; val far = r + neck
        val m = x + (left.mid + left.width / 2 - r + half) * d; val tx = half * (1 - r / far) * d; val ty = (t + neck) * r / far * d; val deep = 2 * t * d - ty
        val bridge = Path().apply {
            moveTo(m - tx, y - ty); quadraticTo(m, y - deep, m + tx, y - ty)
            lineTo(m + tx, y + ty); quadraticTo(m, y + deep, m - tx, y + ty); close()
        }
        return Path.combine(PathOperation.Union, both, bridge)
    }

    companion object {
        const val H = 29f
        const val GAP = 6f
        const val SOFT = 12f
        fun ease(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }
    }
}
