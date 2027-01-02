package app.monarth.android

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Where the two drops of `InfoTags` are, and their outline: two capsules, with a neck between them while they are about to touch.
 *  (The same sums as on the iPhone: TagDrops in NowPlaying.swift.) From the middle, in dp. `p`: 1 two capsules, 0 one drop; between them
 *  they draw in to drops, then run into one another (a spring's overshoot squashes the one drop). `a`, `b`: how wide the capsules are (0: not there). */
class TagDrops(p: Float, a: Float, b: Float) {
    class Drop(val mid: Float, val width: Float, val there: Float)
    val left: Drop; val right: Drop
    val width: Float; val high: Float; val neck: Float
    /** how much is seen of the information sign, of the two icons, and of the words */
    val one: Float; val icons: Float; val texts: Float; val grown: Float

    init {
        val q = max(0f, p); val flat = max(0f, -p)
        val ta = min(1f, a / H); val tb = min(1f, b / H); val both = ta * tb
        val all = a + b + GAP * both
        // first they draw in to drops, a little apart; then those meet
        val out = (q - 0.45f) / 0.55f; val near = 26 * both
        fun place(end: Float, w: Float, side: Int, there: Float): Drop {
            val mid = if (q < 0.45f) side * near * q / 0.45f else side * near + (end - side * near) * out
            return Drop(mid, (if (q < 0.45f) H else H + (w - H) * out) * there + flat * H * 1.1f, there)
        }
        left = place(-all / 2 + a / 2, max(a, H), -1, ta); right = place(all / 2 - b / 2, max(b, H), 1, tb)
        high = H * (1 - min(0.3f, flat * 0.9f))
        neck = 12 * (1 - ease(0.45f, 0.72f, q)) * both
        val l = if (ta > 0) left.mid - left.width / 2 else right.mid - right.width / 2
        val r = if (tb > 0) right.mid + right.width / 2 else left.mid + left.width / 2
        width = if (ta + tb > 0) 2 * max(-l, r) else 0f
        one = 1 - ease(0.02f, 0.26f, q); icons = ease(0.14f, 0.38f, q); texts = ease(0.66f, 0.98f, q); grown = max(0f, out)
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
        fun ease(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }
    }
}
