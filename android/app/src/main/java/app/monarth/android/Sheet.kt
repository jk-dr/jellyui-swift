package app.monarth.android

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Moves a Sheet: `close()` slides it away from wherever it is, then takes it off. */
class SheetControl(private val scope: CoroutineScope, height: Float, private val dp: Float) {
    val y = Animatable(height, 1f)
    var h = height
    var gone: () -> Unit = {}
    var free: () -> Boolean = { true }
    private var raw = 0f
    private var leaving = false

    fun begin() { raw = if (free()) y.value else 0f }
    fun by(d: Float) {
        if (leaving) return
        raw = (raw + d).coerceAtLeast(0f)
        val to = if (free()) raw else raw * 0.12f // held: it gives a little and no more
        scope.launch { if (!leaving) y.snapTo(to) }
    }
    fun letGo(speed: Float) {
        if (leaving) return
        if (free() && raw > 0f && (raw > 120 * dp || raw + speed * 0.25f > 260 * dp)) return close(speed)
        raw = 0f
        scope.launch { y.animateTo(0f, spring(1f, 438f, 1f)) }
    }
    /** carries the finger's speed, so there is no jump before it leaves */
    fun close(speed: Float = 0f) {
        if (leaving) return
        leaving = true
        scope.launch { y.animateTo(h, spring(1f, 260f, 1f), speed.coerceAtLeast(0f)); gone() }
    }

    /** for a list inside: pulled down from its top it moves the sheet */
    val scroll = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput || raw <= 0f || available.y >= 0f) return Offset.Zero
            val use = maxOf(available.y, -raw); by(use); return Offset(0f, use)
        }
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
            by(available.y); return Offset(0f, available.y)
        }
        override suspend fun onPreFling(available: Velocity): Velocity { if (raw <= 0f) return Velocity.Zero; letGo(available.y); return available }
    }
}

/** A panel over the whole app: the page behind dims, the panel slides up from the bottom. A tap on the dim, back, or a pull down
 *  closes it, even while it is still sliding in (the slide simply turns round). `free` false: it can't be pulled or tapped away;
 *  `back` is what Android's back does instead of closing it. */
@Composable
fun Sheet(name: String, gone: () -> Unit, free: () -> Boolean = { true }, back: ((SheetControl) -> Unit)? = null, content: @Composable (SheetControl) -> Unit) {
    val h = LocalWindowInfo.current.containerSize.height.toFloat()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current.density
    val c = remember { SheetControl(scope, h, density) }
    SideEffect { c.h = h; c.gone = gone; c.free = free }
    LaunchedEffect(Unit) { c.y.animateTo(0f, spring(0.9f, 273f, 1f)) }
    BackHandler { if (back != null) back(c) else c.close() }
    Box(Modifier.fillMaxSize(), Alignment.BottomCenter) {
        Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = 0.5f * (1 - c.y.value / c.h).coerceIn(0f, 1f)) }.pointerInput(Unit) { detectTapGestures { if (c.free()) c.close() } })
        Box(Modifier.padding(top = Insets.top + 8.dp).widthIn(max = 720.dp).fillMaxSize().graphicsLayer { translationY = c.y.value.coerceAtLeast(0f) }
            .semantics { paneTitle = name }
            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(Bg)
            .pointerInput(Unit) { detectTapGestures {} } // nothing falls through to the page behind
            .draggable(rememberDraggableState { c.by(it) }, Orientation.Vertical, onDragStarted = { c.begin() }, onDragStopped = { c.letGo(it) })) { content(c) }
    }
}
