package app.monarth.perf

import android.graphics.Point
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.Socket
import kotlin.concurrent.thread

private const val APP = "app.monarth.android.perf"

/** Uses Monarth with a finger, part by part, and writes down how many of each part's pictures came late (`dumpsys gfxinfo`). */
@RunWith(AndroidJUnit4::class)
class SmoothTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val dev = UiDevice.getInstance(inst)
    private val out = File(inst.targetContext.getExternalFilesDir(null), "smooth").apply { deleteRecursively(); mkdirs() }
    private val size: Point by lazy { Point(dev.displayWidth, dev.displayHeight) }
    private var bad = 0

    private fun sh(c: String) = dev.executeShellCommand(c)
    private fun nap(ms: Long) = Thread.sleep(ms)
    private fun say(t: String) { Log.i("Smooth", t); File(out, "results.txt").appendText(t + "\n") }

    /** the pretend server, in this process: Monarth is another one */
    private fun serve() {
        val c = inst.targetContext
        val media = File(c.filesDir, "media").apply { mkdirs() }
        for (n in c.assets.list("media").orEmpty()) c.assets.open("media/$n").use { i -> File(media, n).outputStream().use { i.copyTo(it) } }
        if (!Python.isStarted()) Python.start(AndroidPlatform(c))
        thread(isDaemon = true) { Python.getInstance().getModule("on_phone").callAttr("run", media.path) }
        repeat(60) { if (runCatching { Socket("127.0.0.1", 8770).close() }.isSuccess) return; nap(500) }
        error("the pretend server did not start")
    }

    private fun open(route: String, vararg more: String, wait: Long = 9000) {
        sh("am force-stop $APP"); nap(800)
        val r = sh("am start -W -n $APP/app.monarth.android.MainActivity -e route $route -e server http://127.0.0.1:8770 -e user demo -e pass demo ${more.joinToString(" ")}")
        assertTrue("it did not start on $route: $r", "Status: ok" in r)
        Regex("TotalTime: (\\d+)").find(r)?.let { say("start $route ${it.groupValues[1]} ms") }
        nap(wait)
    }

    /** measures the pictures drawn during `use` */
    private fun part(name: String, use: () -> Unit) {
        sh("dumpsys gfxinfo $APP reset"); use(); nap(300)
        val g = sh("dumpsys gfxinfo $APP")
        fun n(k: String) = Regex(Regex.escape(k) + ":\\s*(\\d+)").find(g)?.groupValues?.get(1)?.toInt() ?: -1
        val all = n("Total frames rendered"); val late = n("Number Frame deadline missed")
        say("%-26s frames %5d  late %5.1f%%  p50 %3d  p90 %3d  p95 %3d  p99 %3d ms".format(name, all, if (all > 0) late * 100.0 / all else -1.0, n("50th percentile"), n("90th percentile"), n("95th percentile"), n("99th percentile")))
        File(out, "$name.txt").writeText(g)
        dev.takeScreenshot(File(out, "$name.png"), 0.4f, 80)
        if (all <= 0 || dev.currentPackageName != APP) { bad++; say("  ! $name: Monarth was not on the screen") }
    }

    private fun swipe(x1: Double, y1: Double, x2: Double, y2: Double, ms: Int) =
        dev.swipe((size.x * x1).toInt(), (size.y * y1).toInt(), (size.x * x2).toInt(), (size.y * y2).toInt(), maxOf(2, ms / 5))
    private fun scroll() { repeat(4) { swipe(.5, .75, .5, .25, 120); nap(700) }; repeat(4) { swipe(.5, .3, .5, .75, 120); nap(700) } }

    private fun pages(tag: String, vararg more: String) {
        for (r in listOf("home", "music", "movies")) {
            open(r, *more)
            part("$r-first$tag") { scroll() }   // pictures and code met for the first time
            part("$r-again$tag") { scroll() }
        }
    }
    private fun full(tag: String, vararg more: String) {
        fun song(n: Int) = "50%030d".format(n)
        // (afresh for the second half: on a slow phone the minute-long song with lyrics would be over)
        fun song20() = open("play", "-e", "songs", listOf(20, 9, 4, 3, 1, 2, 6, 12, 13, 14).joinToString(",") { song(it) }, "-e", "show", "full", *more, wait = 14_000)
        song20()
        part("lyrics$tag") { nap(12_000) }
        part("drag-art$tag") { repeat(3) { swipe(.15, .12, .6, .4, 500); nap(1200); swipe(.5, .35, .1, .1, 500); nap(1200) } }
        song20()
        part("queue$tag") { swipe(.5, .92, .5, .5, 250); nap(1200); swipe(.5, .8, .5, .15, 250); nap(1200); repeat(2) { swipe(.4, .7, .4, .4, 150); nap(700) }; dev.pressBack(); nap(1200) }
        part("close-and-open$tag") { repeat(3) { swipe(.7, .09, .7, .8, 300); nap(1300); swipe(.3, .84, .3, .3, 300); nap(1300) } }
    }

    @Test fun smooth() {
        say("${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE}, ${size.x}x${size.y}, ${"%.0f".format(inst.targetContext.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(0).refreshRate)} Hz")
        serve()
        sh("pm grant $APP android.permission.POST_NOTIFICATIONS")
        dev.wakeUp()
        if (InstrumentationRegistry.getArguments().getString("plain") != null) { pages("-plain", "-e", "plain", "1"); full("-plain", "-e", "plain", "1") } // a simulated phone: only to see that it runs
        else {
            pages(""); full("")
            full("-plain", "-e", "plain", "1")  // without glass: how much of it the glass costs
        }
        say("done, $bad parts not measured")
        assertTrue("$bad parts were not measured", bad == 0)
    }
}
