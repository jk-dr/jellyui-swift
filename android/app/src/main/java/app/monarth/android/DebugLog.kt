package app.monarth.android

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.FrameMetrics
import android.view.Window
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** A small log kept on the phone: Settings > About > Share debug log sends it. It never leaves the phone by itself. */
object DebugLog {
    private val lines = ArrayDeque<String>()
    private var prev = ""
    private var started = false
    /** a crash has been written: nothing goes over it */
    private var crashed = false
    private var saving = false
    private val file by lazy { File(App.ctx.filesDir, "debug.log") }
    private val queue = Executors.newSingleThreadScheduledExecutor()
    private val clock = DateTimeFormatter.ofPattern("HH:mm:ss.SSS", Locale.ROOT).withZone(ZoneId.systemDefault())
    private val day = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss xxx", Locale.ROOT).withZone(ZoneId.systemDefault())

    fun start() {
        if (started) return
        started = true
        prev = runCatching { file.readText() }.getOrDefault("")
        log("app", "start, ${day.format(Instant.now())}")
        queue.execute { runCatching { exits() } }
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            // a crash is in the next launch's log
            runCatching { queue.submit { put("crash", e.stackTraceToString()); write(); crashed = true }.get(2, TimeUnit.SECONDS) }
            old?.uncaughtException(t, e)
        }
        Front.onLeave { Frames.sum(); log("app", "background"); flush() }
        Front.onReturn { log("app", "active") }
    }
    fun log(tag: String, msg: String = "") {
        if (BuildConfig.DEBUG) android.util.Log.i("Monarth", "[$tag] $msg")
        val at = Instant.now()
        queue.execute {
            put(tag, msg, at)
            // (the phone can end the app without a word: what was last logged is kept by then)
            if (started && !saving) { saving = true; queue.schedule({ saving = false; write() }, 10, TimeUnit.SECONDS) }
        }
    }
    private fun put(tag: String, msg: String, at: Instant = Instant.now()) {
        lines.addLast("${clock.format(at)} [$tag] ${hide(msg, own())}"); while (lines.size > 1500) lines.removeFirst()
    }
    private fun write() { if (!crashed) runCatching { file.writeText(lines.joinToString("\n")) } }
    fun flush() { queue.execute { write() } }
    fun text(): String = queue.submit<String> {
        listOf(runCatching { phone() }.getOrDefault(""), if (prev.isEmpty()) "" else "---- the run before this one ----\n" + hide(prev.lines().takeLast(500).joinToString("\n"), own()),
            "---- this run ----\n" + lines.takeLast(900).joinToString("\n")).filter { it.isNotEmpty() }.joinToString("\n\n")
    }.get()
    fun clear() { queue.execute { lines.clear(); prev = "" }; flush() }

    /** what the app and the phone are: nothing that tells whose it is */
    private fun phone(): String {
        val c = App.ctx; val m = c.resources.displayMetrics; val f = c.resources.configuration
        val mem = ActivityManager.MemoryInfo().also { c.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        return listOf("Monarth ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}, ${BuildConfig.COMMIT}), installed ${day.format(Instant.ofEpochMilli(c.packageManager.getPackageInfo(c.packageName, 0).lastUpdateTime))}",
            "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT}), ${Build.SUPPORTED_ABIS.firstOrNull()}",
            "Screen ${m.widthPixels} x ${m.heightPixels}, ${f.smallestScreenWidthDp} dp, text x${f.fontScale}, ${c.display0()} Hz",
            "Memory ${mem.totalMem / 1_000_000} MB, free ${mem.availMem / 1_000_000} MB; storage free ${c.filesDir.usableSpace / 1_000_000} MB",
            "Shared ${day.format(Instant.now())}").joinToString("\n")
    }
    private fun android.content.Context.display0() = getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(android.view.Display.DEFAULT_DISPLAY)?.refreshRate?.toInt()

    /** how the app ended the last times (Android keeps it): a freeze, no memory left, stopped by the person */
    private fun exits() {
        val all = App.ctx.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 5)
        val told = Prefs.long("exitsTold")
        for (x in all.filter { it.timestamp > told }.reversed()) {
            put("ended", "${day.format(Instant.ofEpochMilli(x.timestamp))}: ${reason(x.reason, x.status)}, ${if (x.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) "on screen or playing" else "in the background"}, ${x.pss / 1000} MB. ${x.description ?: ""}")
            if (x.reason == ApplicationExitInfo.REASON_ANR) runCatching { x.traceInputStream?.bufferedReader()?.use { stuck(it.lineSequence()) } }.getOrNull()?.let { put("ended", "it was stuck in\n$it") }
        }
        all.firstOrNull()?.let { Prefs.set("exitsTold", it.timestamp) }
        write()
    }
    internal fun reason(r: Int, status: Int) = when (r) {
        ApplicationExitInfo.REASON_ANR -> "froze"
        ApplicationExitInfo.REASON_CRASH -> "crashed"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "crashed in native code"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "the phone ran out of memory"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "stopped for using too much"
        ApplicationExitInfo.REASON_SIGNALED -> "killed (signal $status)"
        ApplicationExitInfo.REASON_EXIT_SELF -> "ended itself ($status)"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "closed by the person, or updated"
        ApplicationExitInfo.REASON_USER_STOPPED -> "its user was stopped"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "a permission was changed"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "something it needs ended"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "did not start"
        else -> "ended by the phone ($r)"
    }
    /** what the main thread was doing, out of Android's report of a freeze */
    internal fun stuck(report: Sequence<String>): String? =
        report.dropWhile { !it.startsWith("\"main\"") }.takeWhile { it.isNotBlank() }.filter { it.trimStart().startsWith("at ") || it.trimStart().startsWith("- ") || it.trimStart().startsWith("native:") }.take(40).joinToString("\n").ifEmpty { null }

    private val servers = mutableSetOf<String>()
    /** the servers this phone has been signed in to since the app was opened */
    private fun own(): Set<String> {
        if (started) runCatching { Prefs.string("server")?.let { s -> s.substringAfter("://").substringBefore('/').substringBefore('?').let { if (it.startsWith("[")) it.substringBefore(']') + "]" else it.substringBefore(':') } }?.takeIf { it.length > 3 }?.let { servers += it } }
        return servers
    }
    private val address = Regex("(?i)\\b(https?|wss?)://[^\\s/\"'<>,()]+")
    private val key = Regex("(?i)\\b(api_key|apikey|token|secret|password|pw)(\"?\\s*[=:]\\s*\"?)[^\\s&\"',}]+")
    private val v4 = Regex("(?<![\\d.])\\d{1,3}(\\.\\d{1,3}){3}(?![\\d.])")
    private val v6 = Regex("(?i)(?<![0-9a-f:.])(?=[a-f:]*[0-9])(?=[0-9a-f:]*::|(?:[0-9a-f]{1,4}:){7})[0-9a-f:]{3,}(?:%\\w+)?(?![0-9a-z:.])")
    private val named = Regex("(?i)(resolve host \"|connect to |Hostname |host=)[^\\s\"/,:]+")
    /** without the address of anybody's server, or what signs in to it */
    internal fun hide(s: String, servers: Set<String>): String {
        var o = s
        for (h in servers) o = o.replace(h, "(server)", ignoreCase = true)
        o = address.replace(o) { "${it.groupValues[1]}://(server)" }
        o = named.replace(o) { "${it.groupValues[1]}(server)" }
        o = key.replace(o) { "${it.groupValues[1]}${it.groupValues[2]}(hidden)" }
        return v6.replace(v4.replace(o, "(address)"), "(address)")
    }
}

/** Slow screens: what Android itself measured of each picture drawn. Nothing runs while nothing is drawn. */
object Frames : Window.OnFrameMetricsAvailableListener {
    private const val SLOW = 100L // ms: a hold-up anybody sees
    private var drawn = 0; private var late = 0; private var slow = 0; private var worst = 0L
    private var said = 0L; private var unsaid = 0
    private val handler by lazy { Handler(HandlerThread("frames").apply { start() }.looper) }
    fun watch(w: Window) { runCatching { w.addOnFrameMetricsAvailableListener(this, handler) } }
    override fun onFrameMetricsAvailable(w: Window, m: FrameMetrics, dropped: Int) {
        val ms = m.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000
        val first = m.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L
        drawn++; if (m.getMetric(FrameMetrics.TOTAL_DURATION) > m.getMetric(FrameMetrics.DEADLINE)) late++
        if (ms < SLOW || first) return
        slow++; worst = maxOf(worst, ms)
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - said < 1000) { unsaid++; return } // (no more than one line a second)
        said = now
        DebugLog.log("slow", "$ms ms on ${place()}${if (unsaid > 0) ", and $unsaid more before it" else ""}"); unsaid = 0
    }
    fun sum() { handler.post {
        if (drawn > 0) DebugLog.log("slow", "$drawn pictures drawn, ${"%.1f".format(Locale.ROOT, late * 100.0 / drawn)} % late, $slow over $SLOW ms, the worst $worst ms")
        drawn = 0; late = 0; slow = 0; worst = 0; unsaid = 0
        DebugLog.flush()
    } }
    /** the kind of page only, never which one */
    private fun place(): String = runCatching {
        if (Nav.play != null) "the video" else if (Nav.photos != null) "photos" else if (Nav.reading != null) "a book" else if (PlayerModel.showFull) "the full screen player"
        else Nav.path.lastOrNull()?.toString()?.substringBefore('(') ?: Nav.tab.name
    }.getOrDefault("?")
}
