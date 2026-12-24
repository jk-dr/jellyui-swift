package app.monarth.android

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import kotlin.math.max
import kotlin.math.min

// Where the parts of the full screen stand in a window of any size, worked out from numbers alone (in dp, from the window's top left).

/** `phone`: the iPhone's layout over the whole window. `column`: the same in the middle of a wider one. `two`: the cover, name and buttons on
 *  the left, the lyrics or the queue on the right. `book`: the same, parted at the fold. `table`: the cover, the lyrics or the queue above
 *  the fold, the name and the buttons below it. */
enum class FullKind { phone, column, two, book, table }

/** the buttons with the bar over them, in two rows, and in one */
const val KEYS = 162f
const val KEYS_ROW = 106f
/** the name under the cover, as it usually is */
const val NAME = 81f

/** The cover, the name and the buttons where they don't move with the queue: the cover, the name's top (its own margin included), and the
 *  buttons' bottom. */
class Stand(val art: Rect, val name: Float, val keys: Float)

data class FullPlan(val kind: FullKind, val winW: Float, val h: Float, val top: Float, val bottom: Float,
    /** the column the phone's layout stands in; in the others, the part with the buttons */
    val x: Float, val W: Float,
    /** where the lyrics and the queue are (not in the phone's layout) */
    val pane: Rect = Rect.Zero,
    /** between these the cover, name and buttons stand (`table`: the name and buttons, the cover is above) */
    val from: Float = 0f, val to: Float = 0f,
    /** a window with little height: the cover stays small, beside the name */
    val small: Boolean = false,
    /** and the buttons are in one row */
    val row: Boolean = false) {
    /** the phone's layout: its queue rises from the bottom, its cover is dragged between two places */
    val phone get() = kind == FullKind.phone || kind == FullKind.column
    /** the cover's place when it has only one: 0 small, 1 large */
    val pinned: Float? get() = if (small) 0f else if (phone) null else 1f
    val keysHigh get() = if (row) KEYS_ROW else KEYS
    /** the part with the buttons, its middle */
    val mid get() = x + W / 2
    /** the buttons and the bar are no wider than this */
    val keysW get() = min(W, 460f)
    /** how far the left part moves to stand in the middle when nothing is beside it (not off its side of a fold) */
    val toMiddle get() = if (kind == FullKind.two) winW / 2 - mid else 0f

    fun stand(nameH: Float): Stand {
        if (kind == FullKind.table) {
            val s = min(400f, min(W - 48, pane.height)); val y = pane.top + (pane.height - s) / 2
            val n = max(from, from + (to - from - nameH - GAP - keysHigh) / 2)
            return Stand(Rect(mid - s / 2, y, mid + s / 2, y + s), n, min(to, n + nameH + GAP + keysHigh))
        }
        val s = if (small) 44f else artSide(W, to - from, nameH)
        val all = s + (if (small) 16f else nameH + GAP) + keysHigh
        val y = max(from, from + (to - from - all) / 2)
        val l = if (small) mid - keysW / 2 + 16 else mid - s / 2
        return Stand(Rect(l, y, l + s, y + s), y + s, min(to, y + all))
    }

    /** Where a touch may begin a swipe, in the layouts with two parts: down from anywhere but the lyrics, the songs and the progress bar.
     *  `open`: something is in the pane; `moved`: how far the left part stands from its place. */
    fun zone(p: Offset, open: Boolean, moved: Float, nameH: Float): Zone {
        if (open && pane.contains(p)) return Zone.none
        val bar = stand(nameH).keys - (keysHigh - 49) - BAR_FOOT; val x = p.x - moved
        return if (p.y in bar - 40..bar && x in mid - keysW / 2..mid + keysW / 2) Zone.none else Zone.down
    }

    companion object {
        const val GAP = 12f
        const val PANE = 680f
        private fun artSide(W: Float, high: Float, nameH: Float) = min(400f, min(W - 40, high - nameH - GAP - KEYS))

        /** `cutL`, `cutR`: a camera in the window's side */
        fun of(w: Float, h: Float, top: Float, bottom: Float, cutL: Float, cutR: Float, wide: Wide, fold: Fold?): FullPlan {
            val from = top + 8; val to = h - bottom - 8; val body = h - top - bottom; val use = w - cutL - cutR
            fun pane(l: Float, r: Float, t: Float, b: Float): Rect { val n = min(PANE, r - l); val x = l + (r - l - n) / 2; return Rect(x, t, x + n, b) }
            fun parts(kind: FullKind, l: Float, r: Float, p: Rect) = FullPlan(kind, w, h, top, bottom, l, r - l, p, from, to, small = artSide(r - l, to - from, NAME) < 110)
            // half open like a laptop (unless one half has no room for its things)
            if (fold != null && fold.table && fold.top.value - from >= 150 && to - fold.bottom.value >= NAME + GAP + KEYS_ROW)
                return FullPlan(FullKind.table, w, h, top, bottom, cutL, use, pane(cutL + 16, w - cutR - 16, from, fold.top.value - 8), fold.bottom.value, to, row = to - fold.bottom.value < NAME + GAP + KEYS)
            if (fold != null && fold.book && fold.left.value - cutL >= 260 && w - cutR - fold.right.value >= 260)
                return parts(FullKind.book, cutL, fold.left.value, pane(fold.right.value + 12, w - cutR - 12, from, h - bottom))
            // (a wide window with little height too: the phone's layout stands on its height)
            if (wide == Wide.expanded || (wide == Wide.medium && body < 600)) {
                val l = min((use * 0.42f).coerceIn(360f, 480f), max(use / 2, min(320f, use * 0.54f)))
                return parts(FullKind.two, cutL, cutL + l, pane(cutL + l + 16, w - cutR - 16, from, h - bottom))
            }
            if (wide == Wide.medium) { val c = min(560f, use); return FullPlan(FullKind.column, w, h, top, bottom, cutL + (use - c) / 2, c) }
            // a phone's part of a split screen; no phone alone is this low
            val low = body < 470
            return FullPlan(FullKind.phone, w, h, top, bottom, 0f, w, small = low, row = low)
        }
    }
}

/** the plan for the window as it is */
@Composable
fun fullPlan(w: Float, h: Float): FullPlan =
    FullPlan.of(w, h, Insets.top.value, Insets.bottom.value, Insets.left.value - if (Insets.rail) RAIL.value else 0f, Insets.right.value, LocalWide.current, LocalFold.current)
@Composable
fun fullPlan(): FullPlan { val s = LocalWindowInfo.current.containerSize; val d = LocalDensity.current.density; return fullPlan(s.width / d, s.height / d) }
