package app.monarth.android

import java.io.File
import java.util.concurrent.Executors

/** A small log kept on the phone: Settings > About > Share log sends it. */
object DebugLog {
    private val lines = ArrayDeque<String>()
    private val t0 = System.currentTimeMillis()
    private var prev = ""
    private var started = false
    private val file by lazy { File(App.ctx.filesDir, "debug.log") }
    private val queue = Executors.newSingleThreadExecutor()

    fun start() {
        if (started) return
        started = true
        prev = runCatching { file.readText() }.getOrDefault("")
        log("app", "start")
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            // a crash is in the next launch's log
            runCatching { file.writeText((lines.toList() + "CRASH ${e.stackTraceToString()}").joinToString("\n")) }
            old?.uncaughtException(t, e)
        }
        Front.onLeave { log("app", "background"); flush() }
        Front.onReturn { log("app", "active") }
    }
    fun log(tag: String, msg: String = "") {
        if (BuildConfig.DEBUG) android.util.Log.i("Monarth", "[$tag] $msg")
        val at = (System.currentTimeMillis() - t0) / 1000.0
        queue.execute { lines.addLast("%7.2f [%s] %s".format(at, tag, msg)); while (lines.size > 1500) lines.removeFirst() }
    }
    fun flush() { queue.execute { runCatching { file.writeText(lines.joinToString("\n")) } } }
    fun text(): String = queue.submit<String> {
        listOf(if (prev.isEmpty()) "" else "---- the run before this one ----\n" + prev.lines().takeLast(500).joinToString("\n"), "---- this run ----", lines.takeLast(900).joinToString("\n")).filter { it.isNotEmpty() }.joinToString("\n\n")
    }.get()
    fun clear() { queue.execute { lines.clear(); prev = "" }; flush() }
}
