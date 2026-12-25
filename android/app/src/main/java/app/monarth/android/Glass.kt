package app.monarth.android

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.hazeGlass

/** What a glass bar blurs: the nearest `Modifier.hazeSource(state)` around the content behind it. Null: nothing to blur (plain panel). */
val LocalGlass = compositionLocalOf<HazeState?> { null }

/** iPhone's Liquid Glass: what is behind, blurred and bent at the rim, under a tint. Put it first, before the padding of the bar. */
fun Modifier.glass(shape: RoundedCornerShape, tint: Color = Bg.copy(alpha = 0.45f)): Modifier = composed {
    val state = LocalGlass.current
    if (state == null || Tour.plainGlass) return@composed glassPlain(shape, tint, 0.93f)
    val t = rememberUpdatedState(tint)
    val style = remember(shape) { GlassStyle.regular.then(GlassStyle { shape(shape); tint(t.value); fallbackColor(Color(0xE61A1A1C)) }) }
    clip(shape).hazeGlass(HazeInput.Sources(state), style)
}

/** The same bar where nothing can be blurred (over a film's surface): a dark see-through panel with a light rim. */
fun Modifier.glassPlain(shape: RoundedCornerShape, tint: Color = Bg.copy(alpha = 0.45f), solid: Float = 0.72f): Modifier =
    clip(shape).background(Color(0xFF1A1A1C).copy(alpha = solid)).background(tint.copy(alpha = tint.alpha * 0.5f)).border(0.7.dp, Color.White.copy(alpha = 0.12f), shape)

@Composable fun rememberGlass(): HazeState = remember { HazeState() }
