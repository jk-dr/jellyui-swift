package app.monarth.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp

/** the loop: two rounded halves, each the other turned half a turn, with matching arrowheads */
const val LOOP_D = "M4 12V9.5A3.5 3.5 0 0 1 7.5 6H19M16 3l3 3-3 3M20 12v2.5a3.5 3.5 0 0 1-3.5 3.5H5M8 21l-3-3 3-3"
/** repeat one: the loop with a small 1 inside */
const val LOOP_ONE_D = LOOP_D + "M11 10.6l1.4-1V14.4"
/** shuffle in the loop's style: two lines that cross in soft curves, each ending in the same arrowhead */
const val SHUFFLE_ROUND_D = "M4 7h2.5c2 0 3.2 1 4.3 2.7l2.4 4.6c1.1 1.7 2.3 2.7 4.3 2.7H19M16 14l3 3-3 3M4 17h2.5c1.5 0 2.5-.6 3.4-1.6M14.1 8.6c.9-1 1.9-1.6 3.4-1.6H19M16 4l3 3-3 3"
/** two lines of words in a speech bubble */
const val BUBBLE_D = "M7 3.5h10a4 4 0 0 1 4 4v6a4 4 0 0 1-4 4h-5.2L8.1 20.6c-.5.42-1.1.1-1.1-.5v-2.6a4 4 0 0 1-4-4v-6a4 4 0 0 1 4-4z"
const val WORDS_D = "M7.4 8.8h9.2M7.4 12.3h5"
const val HEART_D = "M16.5 3c-1.74 0-3.41.81-4.5 2.09C10.91 3.81 9.24 3 7.5 3 4.42 3 2 5.42 2 8.5c0 3.78 3.4 6.86 8.55 11.54L12 21.35l1.45-1.32C18.6 15.36 22 12.28 22 8.5 22 5.42 19.58 3 16.5 3z"

/** One part of a glyph: filled, or drawn as a round-ended line this thick (in the glyph's own 24 units). */
class Part(val d: String, val line: Float = 0f)

/** A glyph of several parts. Its colour is read as it is drawn, so a fading colour redraws it and nothing else; see-through as one
 *  picture, so parts that overlap don't show. */
@Composable
fun Glyph(size: Dp, parts: List<Part>, modifier: Modifier = Modifier, color: () -> Color) = Box(modifier.size(size).graphicsLayer { alpha = color().alpha; compositingStrategy = if (parts.size > 1) CompositingStrategy.Offscreen else CompositingStrategy.ModulateAlpha }.drawBehind {
    val c = color().copy(alpha = 1f)
    scale(this.size.minDimension / 24f, Offset.Zero) { for (p in parts) drawPath(svg(p.d), c, style = if (p.line > 0) Stroke(p.line, cap = StrokeCap.Round, join = StrokeJoin.Round) else Fill) }
})

/** The player's play / pause / previous / next drawn with rounded corners (a filled shape traced with a round-joined line), to sit
 *  with the loop and shuffle; the other controls keep their own drawing. */
fun roundIcon(name: String): List<Part> {
    val (fill, line) = when (name) {
        "play" -> "M8.5 5.8v12.4l9.8-6.2z" to ""
        "pause" -> "M7.5 5.5h2.6v13H7.5zM13.9 5.5h2.6v13h-2.6z" to ""
        "skipPrev" -> "M17.5 6.8v10.4L9.6 12z" to "M6.5 6.5v11"
        "skipNext" -> "M6.5 6.8v10.4l7.9-5.2z" to "M17.5 6.5v11"
        else -> return listOf(Part(iconPaths[name] ?: ""))
    }
    return listOf(Part(fill), Part(fill, 2.2f)) + if (line.isEmpty()) emptyList() else listOf(Part(line, 2.4f))
}
