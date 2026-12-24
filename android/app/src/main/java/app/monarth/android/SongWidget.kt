package app.monarth.android

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider

/** What one of the widget's buttons does. It works with the app closed too: the last queue comes back first. */
enum class WidgetPress { toggle, next, previous, favourite, shuffle }

class WidgetAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val p = WidgetPress.entries.firstOrNull { it.name == parameters[WHAT] } ?: return
        DebugLog.log("widget", p.name)
        when (p) {
            WidgetPress.toggle -> Around.toggle()
            WidgetPress.next -> Around.act { PlayerModel.nextSong(); if (!PlayerModel.outsidePlays) PlayerModel.play() }
            WidgetPress.previous -> Around.act { PlayerModel.previous(); if (!PlayerModel.outsidePlays) PlayerModel.play() }
            WidgetPress.favourite -> Around.act { PlayerModel.toggleFavourite() }
            WidgetPress.shuffle -> Around.shuffle()
        }
    }
    companion object { val WHAT = ActionParameters.Key<String>("what") }
}

class SongWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget get() = SongWidget()
    override fun onUpdate(c: Context, m: android.appwidget.AppWidgetManager, ids: IntArray) { Around.widgetOut = true; super.onUpdate(c, m, ids) }
    /** the last one was taken off the home screen */
    override fun onDisabled(c: Context) { super.onDisabled(c); Around.widgetOut = false }
}

/** The home screen widget. `fixed`: shown as given (the tests' pictures) instead of what is playing. */
class SongWidget(private val fixed: NowShown? = null) : GlanceAppWidget() {
    companion object {
        val SMALL = DpSize(110.dp, 48.dp); val ROW = DpSize(200.dp, 48.dp); val WIDE = DpSize(300.dp, 48.dp); val SQUARE = DpSize(110.dp, 110.dp); val BIG = DpSize(200.dp, 110.dp)
    }
    override val sizeMode = SizeMode.Responsive(setOf(SMALL, ROW, WIDE, SQUARE, BIG))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        if (fixed == null) Around.show()
        // (a change while it is being drawn comes through the flow)
        provideContent { val now by Around.state.collectAsState(); Face(context, fixed ?: now ?: NowShown()) }
    }

    private fun tone(c: Int) = ColorProvider(Color(c))
    private val ink = ColorProvider(Color(0xFFF2F2F2)); private val faint = ColorProvider(Color(0xB3F2F2F2)); private val pink = ColorProvider(Pink)
    private fun does(p: WidgetPress): Action = actionRunCallback<WidgetAction>(actionParametersOf(WidgetAction.WHAT to p.name))
    private fun open(c: Context, s: Shortcut?): Action = actionStartActivity(Intent(c, MainActivity::class.java).setAction(s?.action ?: Intent.ACTION_MAIN))

    @Composable
    private fun Face(c: Context, s: NowShown) {
        val size = LocalSize.current
        val app = open(c, if (s.id != null) Shortcut.player else null)
        Box(GlanceModifier.fillMaxSize().background(tone(s.tone)).cornerRadius(24.dp).clickable(app), Alignment.CenterStart) {
            when {
                !s.signedIn -> Says(c, "Monarth", "Tap to sign in", size.width >= ROW.width) {}
                s.id == null -> Says(c, "Nothing playing", "Shuffle your music", size.width >= ROW.width) { Press(R.drawable.ic_shuffle, "Shuffle", 48.dp, 24.dp, does(WidgetPress.shuffle)) }
                size.height >= BIG.height && size.width >= BIG.width -> Column(GlanceModifier.fillMaxSize().padding(12.dp)) {
                    Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) { Cover(s, 52.dp); Spacer(GlanceModifier.width(12.dp)); Words(s, GlanceModifier.defaultWeight(), 16) }
                    Row(GlanceModifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalAlignment = Alignment.CenterVertically) {
                        for (b in 0..3) Box(GlanceModifier.defaultWeight(), Alignment.Center) { when (b) { 0 -> Heart(s); 1 -> Previous(); 2 -> Play(s); else -> Next() } }
                    }
                }
                size.height >= SQUARE.height -> Column(GlanceModifier.fillMaxSize().padding(12.dp)) {
                    Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) { Cover(s, 44.dp); Spacer(GlanceModifier.defaultWeight()); Play(s) }
                    Words(s, GlanceModifier.fillMaxWidth(), 14)
                }
                else -> Row(GlanceModifier.fillMaxSize().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Cover(s, 40.dp)
                    if (size.width >= ROW.width) { Spacer(GlanceModifier.width(10.dp)); Words(s, GlanceModifier.defaultWeight(), 14) } else Spacer(GlanceModifier.defaultWeight())
                    if (size.width >= WIDE.width) { Heart(s); Previous() }
                    Play(s)
                    if (size.width >= ROW.width) Next()
                }
            }
        }
    }

    @Composable private fun Heart(s: NowShown) = Press(if (s.favourite) R.drawable.ic_heart else R.drawable.ic_heart_empty, if (s.favourite) "Remove from favourites" else "Add to favourites", 40.dp, 20.dp, does(WidgetPress.favourite), s.favourite)
    @Composable private fun Previous() = Press(R.drawable.ic_previous, "Previous", 40.dp, 24.dp, does(WidgetPress.previous))
    @Composable private fun Next() = Press(R.drawable.ic_next, "Next", 40.dp, 24.dp, does(WidgetPress.next))
    @Composable private fun Play(s: NowShown) = Press(if (s.playing) R.drawable.ic_pause else R.drawable.ic_play, if (s.playing) "Pause" else "Play", 44.dp, 30.dp, does(WidgetPress.toggle))

    @Composable
    private fun Press(icon: Int, label: String, box: Dp, glyph: Dp, act: Action, lit: Boolean = false) =
        Box(GlanceModifier.size(box).cornerRadius(box / 2).clickable(act), Alignment.Center) { Image(ImageProvider(icon), label, GlanceModifier.size(glyph), colorFilter = ColorFilter.tint(if (lit) pink else ink)) }

    @Composable
    private fun Cover(s: NowShown, size: Dp) = Image(s.cover?.let { ImageProvider(it) } ?: ImageProvider(R.drawable.music_cover), null, GlanceModifier.size(size).cornerRadius(8.dp), ContentScale.Crop)

    @Composable
    private fun Words(s: NowShown, m: GlanceModifier, size: Int) = Column(m) {
        Text(s.title, style = TextStyle(ink, size.sp, FontWeight.Bold), maxLines = 1)
        if (s.artist.isNotEmpty()) Text(s.artist, style = TextStyle(faint, (size - 2).sp), maxLines = 1)
    }

    /** signed out, or no song ever played */
    @Composable
    private fun Says(c: Context, title: String, line: String, room: Boolean, end: @Composable () -> Unit) = Row(GlanceModifier.fillMaxSize().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(ImageProvider(R.drawable.app_icon), if (room) null else "$title. $line", GlanceModifier.size(40.dp), ContentScale.Fit)
        Spacer(GlanceModifier.width(10.dp))
        Column(GlanceModifier.defaultWeight()) {
            if (room) { Text(title, style = TextStyle(ink, 14.sp, FontWeight.Bold), maxLines = 1); Text(line, style = TextStyle(faint, 12.sp), maxLines = 1) }
        }
        end()
    }
}
