package app.monarth.android

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.min
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

// Preparing the stream (the on-demand gate), and what is shown when nothing plays.

@Composable
fun PlayError(pb: VideoModel, onExit: () -> Unit) = Column(Modifier.fillMaxSize().padding(24.dp), Arrangement.spacedBy(10.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
    if (pb.title.isNotEmpty()) Txt(pb.title, q(22, align = TextAlign.Center))
    Txt(pb.error, q(15, DimText, TextAlign.Center))
    Btn("Back", Modifier.padding(top = 16.dp).widthIn(max = 200.dp), action = onExit)
}

/** The web's colours for the stream checklist */
private object PrepInk {
    val blue = hex(0x2F8CFF); val lightBlue = hex(0x6DB3FF); val head = hex(0xF8CCCC)
    val track = hex(0x232327); val idle = hex(0x868686); val ok = hex(0xF2F2F2); val cur = hex(0xD6E6FF); val ring = hex(0x3A3A40)
}
/** figures all as wide as each other, so a count does not shake */
val TextStyle.tabular: TextStyle get() = copy(fontFeatureSettings = "tnum")

private fun DrawScope.arc(c: Color, from: Float, sweep: Float, inset: Dp, width: Dp, cap: StrokeCap = StrokeCap.Butt) {
    val i = inset.toPx()
    drawArc(c, from, sweep, false, Offset(i, i), Size(size.width - 2 * i, size.height - 2 * i), style = Stroke(width.toPx(), cap = cap))
}

/** The web's ring: a blue fill over a dark track, and while it waits a short white arc going round and the track pulsing. */
@Composable
private fun PrepRing(pct: Double, waiting: Boolean) {
    val t = if (waiting) rememberInfiniteTransition(label = "ring") else null
    val pulse = t?.animateFloat(1f, 0.75f, infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), androidx.compose.animation.core.RepeatMode.Reverse), label = "pulse")
    val turn = t?.animateFloat(0f, 360f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "turn")
    val full by animateFloatAsState((pct / 100).toFloat(), tween(600), label = "pct")
    Box(Modifier.size(150.dp).drawBehind {
        arc(PrepInk.track.copy(alpha = pulse?.value ?: 1f), 0f, 360f, 4.dp, 7.dp)
        turn?.let { arc(Color.White, it.value - 90, 49f, 1.5.dp, 3.dp, StrokeCap.Round) }
        if (full > 0) arc(PrepInk.blue, -90f, 360 * full, 4.dp, 7.dp, StrokeCap.Round)
    }, Alignment.Center) { Txt("${pct.roundToInt()}%", q(42, PrepInk.ok).tabular, Modifier.graphicsLayer { alpha = pulse?.value ?: 1f }, 1) }
}

/** One line of the checklist: a blue tick once done, a spinning ring on the step under way. */
@Composable
private fun PrepRow(r: GateRow, cur: Boolean) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
    val turn = if (cur) rememberInfiniteTransition(label = "row").animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "turn") else null
    val tick by animateFloatAsState(if (r.ok) 1f else 0f, spring(0.55f, 247f), label = "tick")
    Box(Modifier.size(20.dp).drawBehind {
        if (r.ok) drawCircle(PrepInk.blue) else { arc(PrepInk.ring, 0f, 360f, 1.dp, 2.dp); turn?.let { arc(PrepInk.blue, it.value - 90, 90f, 1.dp, 2.dp) } }
    }, Alignment.Center) { if (tick > 0.01f) Icon("check", 14, modifier = Modifier.graphicsLayer { scaleX = tick; scaleY = tick; alpha = tick.coerceAtMost(1f) }) }
    Txt(r.label, q(15, if (r.ok) PrepInk.ok else if (cur) PrepInk.cur else PrepInk.idle), Modifier.weight(1f), 1)
    if (r.extra.isNotEmpty()) Txt(r.extra, q(15, PrepInk.lightBlue).tabular, lines = 1)
}

@Composable
fun PrepScreen(pb: VideoModel, onLeave: () -> Unit) {
    var pctShown by remember { mutableDoubleStateOf(0.0) }
    var waitSince by remember { mutableLongStateOf(0) }
    val gateStart = remember { System.currentTimeMillis() }
    var eta by remember { mutableStateOf<List<Pair<Long, Double>>>(emptyList()) }
    val gate = if (pb.phase == VideoModel.Phase.gate || pb.hadGate) pb.gate else null
    /** 0 waiting on the server, 1 opening the stream here, 2 the picture has started */
    val client = if (pb.clientStarted) 2 else if (pb.phase == VideoModel.Phase.gate) 0 else if (pb.hadGate) 1 else 0
    val st = gateSteps(gate, client)
    val pct = maxOf(st.pct, pctShown)
    // (read so the waits below are looked at again every second)
    val elapsed = pb.elapsed
    val now = remember(elapsed, pct, gate) { System.currentTimeMillis() }
    val anyway = gate != null && gate.fraction && gate.headerTail && !gate.speed
    LaunchedEffect(anyway) { waitSince = if (anyway) System.currentTimeMillis() else 0 }
    LaunchedEffect(pct) { pctShown = maxOf(pctShown, pct); val t = System.currentTimeMillis(); eta = (eta + (t to pct)).filter { t - it.first < 20_000 } }

    Box(Modifier.fillMaxSize().background(Bg)) {
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout)) {
            val wide = maxWidth > maxHeight; val tall = maxHeight
            Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = tall).padding(horizontal = 24.dp, vertical = 28.dp), Alignment.Center) {
                if (gate == null) Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
                    if (pb.poster != null) VPic(pb.poster, Modifier.size(120.dp, 180.dp), 14.dp)
                    PrepTitle(pb.title)
                    Spinner(Color.White, 26.dp)
                    // (a stream that is slow to open says what it waits for)
                    if (elapsed > 6 && pb.message.isNotEmpty()) Txt(pb.message, q(14, PrepInk.idle))
                } else if (wide) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(36.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                    // the web's wide layout: the poster on the left, the checklist beside it
                    val h = min(tall - 60.dp, 330.dp)
                    if (pb.poster != null) VPic(pb.poster, Modifier.size(h * 2 / 3, h), 14.dp)
                    Column(Modifier.widthIn(max = 420.dp).weight(1f, false)) { Details(pb, st, pct, gate, client, gateEta(eta, pct, gate.open), client == 0 && anyway && waitSince > 0 && now - waitSince > 15_000, elapsed > 30 && now - gateStart > 30_000, TextAlign.Start, onLeave) }
                } else Column(Modifier.widthIn(max = 420.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    PrepTitle(pb.title, Modifier.padding(bottom = 6.dp))
                    Details(pb, st, pct, gate, client, gateEta(eta, pct, gate.open), client == 0 && anyway && waitSince > 0 && now - waitSince > 15_000, elapsed > 30 && now - gateStart > 30_000, TextAlign.Center, onLeave)
                }
            }
            Box(Modifier.padding(start = 16.dp, top = 12.dp).tap(action = onLeave).size(44.dp).background(Color.Black.copy(alpha = 0.45f), CircleShape).described("Back"), Alignment.Center) { Icon("back", 22) }
        }
    }
}

@Composable private fun PrepTitle(t: String, modifier: Modifier = Modifier) = Txt(t.uppercase(), q(13, PrepInk.idle).copy(letterSpacing = 0.14.em), modifier, 1)

@Composable
private fun ColumnScope.Details(pb: VideoModel, st: GateSteps, pct: Double, gate: GateInfo, client: Int, eta: String, showAnyway: Boolean, long: Boolean, align: TextAlign, onLeave: () -> Unit) {
    var forcing by remember { mutableStateOf("") }
    var discarding by remember { mutableStateOf(false) }
    val leave by rememberUpdatedState(onLeave)
    val side = if (align == TextAlign.Center) Alignment.CenterHorizontally else Alignment.Start
    val slow = client == 0 && !gate.open && long
    val first = st.rows.indexOfFirst { !it.ok }
    Txt("Preparing your stream", q(26, PrepInk.head), Modifier.align(side).padding(bottom = 20.dp))
    Box(Modifier.align(side).padding(bottom = 20.dp)) { PrepRing(pct, client < 2) }
    Txt(eta.ifEmpty { " " }, q(15, PrepInk.lightBlue).tabular, Modifier.align(side).padding(bottom = 12.dp))
    Column(Modifier.align(side).widthIn(max = 380.dp).fillMaxWidth().padding(bottom = 16.dp), Arrangement.spacedBy(9.dp)) { st.rows.forEachIndexed { i, r -> PrepRow(r, !r.ok && i == first) } }
    Txt(gateMessage(gate, client), q(14, hex(0xA9A9A9), align), Modifier.align(side))
    if (client >= 2) return
    Txt("Elapsed ${filmTime(pb.elapsed.toDouble())}", q(13, hex(0x8A8A90)).tabular, Modifier.align(side).padding(top = 4.dp))
    Txt(if (slow) "This download is taking awhile, you might want to come back later." else if (pb.busy) "Multiple people have requested different movies, it’s recommended that you come back later since stutter may occur"
        else "This won’t take long, you can either come back or wait for the loading to conclude.", q(14, if (slow || pb.busy) hex(0xFFCF7A) else hex(0xC9C9C9), align), Modifier.align(side).widthIn(max = 380.dp).padding(top = 10.dp))
    if (gate.quality in listOf("720p", "576p", "480p") && client == 0)
        Txt(forcing.ifEmpty { "Downloading in ${gate.quality}. Tap to force 1080p (this will take longer)" }, q(13, PrepInk.lightBlue, align).copy(textDecoration = TextDecoration.Underline),
            Modifier.align(side).widthIn(max = 380.dp).tap(forcing.isEmpty() && pb.tmdb.isNotEmpty()) { App.main {
                forcing = "Looking for a 1080p release…"
                forcing = try {
                    val o = parseJson(Api.request("/OnDemand/Force1080/${pb.tmdb}", method = "POST", quiet = true))
                    "Switching to 1080p" + (o.low("sizeGb").str?.let { " ($it GB)" } ?: "") + "…"
                } catch (e: Exception) { when ((e as? ApiError)?.status) { 404 -> "No 1080p release was found"; 403 -> "You can’t change the quality"; else -> "Couldn’t switch to 1080p" } }
                delay(6000); forcing = ""
            } }.padding(vertical = 10.dp))
    Column(Modifier.align(side).widthIn(max = 420.dp).padding(top = 20.dp), Arrangement.spacedBy(8.dp)) {
        if (showAnyway) Btn("Play anyway", kind = BtnKind.primary) { pb.playAnyway() }
        Btn("Leave and download", action = onLeave)
        if (pb.tmdb.isNotEmpty()) Btn(if (discarding) "Discarding…" else "Leave and discard", kind = BtnKind.danger, busy = discarding) {
            discarding = true
            App.main { attempt { Api.request("/JellyUI/Discard/${pb.tmdb}", method = "POST", quiet = true) }; leave() }
        }
    }
}
