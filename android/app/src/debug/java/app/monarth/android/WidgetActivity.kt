package app.monarth.android

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.os.Bundle
import android.util.SizeF
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.compose.ui.unit.DpSize
import androidx.glance.appwidget.compose
import kotlinx.coroutines.Job

/** Debug builds only. The real widget at the top, hosted as a home screen hosts it, and under it a picture of each size and state.
 *  Needs `adb shell appwidget grantbind --package PACKAGE --user 0` first. */
class WidgetActivity : Activity() {
    private val host by lazy { AppWidgetHost(applicationContext, 7) }
    private var job: Job? = null
    private fun dp(n: Float) = (n * resources.displayMetrics.density).toInt()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(56f), 0, dp(40f)) }
        setContentView(ScrollView(this).apply { setBackgroundColor(0xFF405060.toInt()); addView(col) })
        fun add(v: View, w: Float, h: Float) = col.addView(v, LinearLayout.LayoutParams(dp(w), dp(h)).apply { bottomMargin = dp(12f) })
        real()?.let { add(it, 320f, 64f) }
        val l = FrameLayout(this).also { col.addView(it, LinearLayout.LayoutParams(-1, -2)) }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }.also { l.addView(it, FrameLayout.LayoutParams(-1, -2)) }
        job = App.main {
            val s = Around.show()
            suspend fun pic(x: NowShown, size: DpSize, w: Float = size.width.value, h: Float = size.height.value) {
                val v = SongWidget(x).compose(this@WidgetActivity, size = size).apply(applicationContext, list)
                list.addView(v, LinearLayout.LayoutParams(dp(w), dp(h)).apply { bottomMargin = dp(12f) })
            }
            pic(s, SongWidget.SMALL, 130f, 60f); pic(s, SongWidget.ROW, 230f, 60f); pic(s, SongWidget.SQUARE, 140f, 140f); pic(s, SongWidget.BIG, 260f, 140f)
            pic(NowShown(true), SongWidget.ROW, 260f, 60f); pic(NowShown(false), SongWidget.ROW, 260f, 60f)
            DebugLog.log("widget", "drawn")
        }
    }

    private fun real(): View? {
        val m = AppWidgetManager.getInstance(this)
        val c = Around.component(SongWidgetReceiver::class.java)
        host.appWidgetIds.forEach { host.deleteAppWidgetId(it) }
        val id = host.allocateAppWidgetId()
        val o = Bundle().apply { putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 320); putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 320); putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 64); putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 64)
            putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(SizeF(320f, 64f))) }
        if (!m.bindAppWidgetIdIfAllowed(id, c, o)) { DebugLog.log("widget", "may not be hosted"); return null }
        val info: AppWidgetProviderInfo = m.getAppWidgetInfo(id) ?: return null
        DebugLog.log("widget", "hosted, updates every ${info.updatePeriodMillis} ms")
        return host.createView(applicationContext, id, info)
    }
    override fun onStart() { super.onStart(); runCatching { host.startListening() } }
    override fun onStop() { super.onStop(); runCatching { host.stopListening() } }
    override fun onDestroy() { job?.cancel(); super.onDestroy() }
}
