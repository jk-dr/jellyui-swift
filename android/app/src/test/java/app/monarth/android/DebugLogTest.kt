package app.monarth.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DebugLogTest {
    private fun hide(s: String) = DebugLog.hide(s, setOf("music.example.org"))

    @Test fun `nobody's server is in the log`() {
        assertEquals("error: Unable to resolve host \"(server)\": No address", hide("error: Unable to resolve host \"music.example.org\": No address"))
        assertEquals("Unable to resolve host \"(server)\"", hide("Unable to resolve host \"other.example.net\""))
        assertEquals("Failed to connect to (server)/(address):443", hide("Failed to connect to music.example.org/203.0.113.7:443"))
        assertEquals("Failed to connect to (server)/(address):8096", hide("Failed to connect to nas/192.168.1.20:8096"))
        assertEquals("failed to connect to /[(address)]:443", hide("failed to connect to /[2001:db8::7]:443").replace("connect to (server)", "connect to "))
        assertEquals("GET https://(server)/Items/1?api_key=(hidden)&x=1", hide("GET https://home.example.com:8920/Items/1?api_key=abc123&x=1"))
        assertEquals("wss://(server)/Monarth/Live", hide("wss://MUSIC.example.org/Monarth/Live"))
    }
    @Test fun `the rest is left as it is`() {
        for (s in listOf("playing 50000000000000000000000000000007 at 12 s (saved)", "heard from 12.3 to 45.6 s of the clip (planned 12.3 to 45.6)", "off by -319 ms: set again", "12:48:07.123 [app] active",
            "at androidx.compose.ui.platform.AndroidComposeView.dispatchDraw(SourceFile:12)", "at a.b.c\$d::e(F.kt:7)", "Monarth 1.0.0 (23)", "2026-12-29 12:48:07 +11:00")) assertEquals(s, hide(s))
    }
    @Test fun `what a frozen app was doing`() {
        val report = """
            ----- pid 1 at 2026-12-29 -----
            "Signal Catcher" daemon prio=10 tid=6 Runnable
              at not.this.One(X.java:1)

            "main" prio=5 tid=1 Sleeping
              | group="main" sCount=1
              at java.lang.Thread.sleep(Native method)
              - sleeping on <0x0123> (a java.lang.Object)
              at app.monarth.android.Tour.apply(Tour.kt:80)

            "other" prio=5 tid=2 Waiting
              at nor.this.One(X.java:1)
        """.trimIndent()
        assertEquals("  at java.lang.Thread.sleep(Native method)\n  - sleeping on <0x0123> (a java.lang.Object)\n  at app.monarth.android.Tour.apply(Tour.kt:80)", DebugLog.stuck(report.lineSequence()))
        assertNull(DebugLog.stuck(sequenceOf("nothing")))
    }
}
