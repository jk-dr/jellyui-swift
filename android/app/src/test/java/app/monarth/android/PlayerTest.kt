package app.monarth.android

import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.random.Random

class PlayClockTest {
    @Test fun runsSmoothlyBetweenReadings() {
        val c = PlayClock(); var last = -1.0
        // 60 looks a second at a player whose reading moves in steps of 10 ms, up to 6 ms late
        val r = Random(1)
        for (i in 0..600) {
            val t = i / 60.0
            val raw = maxOf(0.0, Math.floor((t - r.nextDouble() * 0.006) * 100) / 100)
            val p = c.read(raw, (t * 1e9).toLong(), true)
            assertTrue("went back at $t", p >= last); assertTrue("off by ${p - t} at $t", abs(p - t) < 0.03)
            last = p
        }
    }
    @Test fun runsSmoothlyWhenReadingsAreRare() {
        // a reading only every 0.28 s: it moves at every look, evenly, and stays with the song
        val c = PlayClock(); var last = 0.0
        for (i in 0..600) {
            val t = i / 60.0
            val p = c.read(Math.floor(t / 0.28) * 0.28, (t * 1e9).toLong(), true)
            if (t > 1) { assertTrue("a step of ${p - last} at $t", p - last in 0.008..0.03); assertTrue("off by ${p - t} at $t", abs(p - t) < 0.05) }
            last = p
        }
    }
    @Test fun stopsSoonAfterAReadingThatStopsMoving() {
        val c = PlayClock(); for (i in 0..60) c.read(i / 60.0, i * 16_666_667L, true)
        for (i in 61..100) assertTrue(c.read(1.0, i * 16_666_667L, true) <= 1.6 + 1e-9)
        assertEquals(1.0, c.read(1.0, 3_000_000_000, true), 1e-9)
    }
    @Test fun takesASeekAtOnce() { val c = PlayClock(); c.read(10.0, 0, true); assertEquals(70.0, c.read(70.0, 16_000_000, true), 1e-9); assertEquals(5.0, c.read(5.0, 32_000_000, true), 1e-9) }
    @Test fun doesNotRunAheadOfASongJustStarting() { val c = PlayClock(); for (i in 0..12) assertTrue(c.read(3.0, i * 16_000_000L, true) <= 3.05 + 1e-9) }
    @Test fun stopsWithThePlayer() {
        val c = PlayClock(); c.read(10.0, 0, true)
        assertEquals(10.0, c.read(10.0, 1_000_000_000, true), 1e-9) // said to be moving, but its reading is stuck
        assertEquals(12.0, c.read(12.0, 1_100_000_000, false), 1e-9)
    }
}

class QueueSourceTest {
    @Test fun isKeptWithTheQueue() {
        for (s in listOf(QueueSource.Random, QueueSource.RandomOf(50), QueueSource.Enjoy, QueueSource.EnjoyLeft(listOf("a", "b")), QueueSource.Downloads, QueueSource.DownloadsFrom(75), QueueSource.Radio("x", 25)))
            assertEquals(s, json.decodeFromString<QueueSource>(json.encodeToString<QueueSource>(s)))
    }
}

/** StreamTee against a small server on this computer. */
class StreamTeeTest {
    private val song = Random(7).nextBytes(1_500_000)
    private val asked = CopyOnWriteArrayList<Int>()
    /** bytes a second, the most of one answer before it is cut, whether it starts part way in, and how it says its length */
    @Volatile private var speed = 0
    @Volatile private var cut = 0
    @Volatile private var cutAhead = false
    @Volatile private var ranges = true
    @Volatile private var length = "known"
    @Volatile private var status = 200
    private val socket = ServerSocket(0)
    private val dir = File.createTempFile("tee", "").let { it.delete(); it.mkdirs(); it }
    @Volatile private var kept: ByteArray? = null
    @Volatile private var ended = 0
    @Volatile private var unsure = false

    init { thread(isDaemon = true) { while (true) { val s = try { socket.accept() } catch (e: IOException) { break }; thread(isDaemon = true) { try { s.use(::answer) } catch (e: IOException) {} } } } }
    @After fun close() { socket.close(); dir.deleteRecursively() }

    private fun answer(s: Socket) {
        val lines = generateSequence { s.getInputStream().readLine0() }.takeWhile { it.isNotEmpty() }.toList()
        val from = lines.firstOrNull { it.startsWith("Range:", true) }?.let { Regex("bytes=(\\d+)-").find(it)!!.groupValues[1].toInt() } ?: 0
        asked += from
        val at = if (ranges) from else 0; val o = s.getOutputStream()
        val code = if (status != 200) status else if (at > 0) 206 else 200
        o.write(("HTTP/1.1 $code X\r\nConnection: close\r\nContent-Type: audio/flac\r\n" + when (length) { "known" -> "Content-Length: ${song.size - at}\r\n"; "chunked" -> "Transfer-Encoding: chunked\r\n"; else -> "" }
            + (if (code == 206) "Content-Range: bytes $at-${song.size - 1}/${song.size}\r\n" else "") + "\r\n").toByteArray())
        if (status != 200) return
        var p = at
        while (p < song.size) {
            if (cut in 1..(p - at) && (!cutAhead || at > 0)) return
            val n = minOf(16_384, song.size - p)
            if (length == "chunked") o.write("${n.toString(16)}\r\n".toByteArray())
            o.write(song, p, n)
            if (length == "chunked") o.write("\r\n".toByteArray())
            o.flush(); p += n
            if (speed > 0) Thread.sleep(n * 1000L / speed)
        }
        if (length == "chunked") o.write("0\r\n\r\n".toByteArray())
    }
    private fun java.io.InputStream.readLine0(): String? { val b = StringBuilder(); while (true) { val c = read(); if (c < 0) return null; if (c == 10) return b.toString().trimEnd('\r'); b.append(c.toChar()) } }

    private fun tee() = StreamTee("http://127.0.0.1:${socket.localPort}/a", File(dir, "t${System.nanoTime()}"), OkHttpClient(), {}, { f, _ -> kept = f.readBytes(); f.renameTo(File(dir, "kept")) }, { ended++; unsure = unsure || it })
    private fun StreamTee.all(from: Int = 0, to: Int = song.size): ByteArray {
        open(from.toLong())
        val out = java.io.ByteArrayOutputStream(); val b = ByteArray(10_000); var p = from.toLong()
        while (p < to) { val n = read(p, b, 0, minOf(b.size, (to - p).toInt())); if (n < 0) break; out.write(b, 0, n); p += n }
        return out.toByteArray()
    }
    private fun until(what: String, f: () -> Boolean) { repeat(500) { if (f()) return; Thread.sleep(20) }; fail(what) }

    @Test fun playsAndKeepsTheSong() {
        val t = tee()
        assertEquals(song.size.toLong(), t.open(0))
        assertArrayEquals(song, t.all())
        assertEquals(-1, t.read(song.size.toLong(), ByteArray(10), 0, 10))
        until("not saved") { kept != null }
        assertArrayEquals(song, kept)
        assertArrayEquals(song, t.all()) // still readable where it was moved to
        t.cancel()
        assertEquals(1, asked.size); assertEquals(0, ended)
    }

    @Test fun aSeekAheadIsFetchedOnItsOwnAndNothingTwice() {
        speed = 1_500_000
        val t = tee(); t.all(0, 30_000)
        val before = System.nanoTime()
        assertArrayEquals(song.copyOfRange(1_000_000, 1_040_000), t.all(1_000_000, 1_040_000))
        assertTrue("waited for the whole song", System.nanoTime() - before < 500_000_000)
        assertArrayEquals(song, t.all())
        until("not saved") { kept != null }
        assertArrayEquals(song, kept)
        assertEquals(listOf(0, 1_000_000), asked.toList())
        t.cancel()
    }

    @Test fun aServerThatOnlyStartsAtTheBeginningIsWaitedFor() {
        ranges = false; speed = 5_000_000
        val t = tee(); t.all(0, 1000)
        assertArrayEquals(song.copyOfRange(1_200_000, 1_500_000), t.all(1_200_000))
        until("not saved") { kept != null }
        assertArrayEquals(song, kept); t.cancel()
    }

    @Test fun aCutSongPlaysWhatItHasAndIsNotKept() {
        cut = 400_000
        val t = tee()
        try { t.all(); fail("played to the end") } catch (e: IOException) {}
        assertTrue(t.isBroken); assertTrue(t.received >= 380_000)
        assertArrayEquals(song.copyOf(300_000), t.all(0, 300_000))
        assertNull(kept); t.cancel()
        assertTrue(dir.list()!!.isEmpty()); assertTrue(ended > 0)
    }

    @Test fun aSecondDownloadThatIsCutGoesOnFromThere() {
        speed = 1_000_000; cut = 200_000; cutAhead = true
        val t = tee(); t.all(0, 1000)
        assertArrayEquals(song.copyOfRange(900_000, 1_250_000), t.all(900_000, 1_250_000))
        t.cancel()
    }

    @Test fun aConvertedSongHasNoLengthButIsKept() {
        length = "chunked"
        val t = tee()
        assertEquals(-1, t.open(0)); assertTrue(t.noLength)
        assertArrayEquals(song, t.all(0, Int.MAX_VALUE))
        until("not saved") { kept != null }
        assertArrayEquals(song, kept); t.cancel()
    }

    @Test fun aSongThatMayNotBeWholeIsNotKept() {
        length = "none"
        val t = tee()
        assertArrayEquals(song, t.all(0, Int.MAX_VALUE))
        until("not over") { ended > 0 }
        assertNull(kept); assertTrue(unsure); t.cancel()
    }

    @Test fun aRefusalSaysSo() {
        status = 404
        try { tee().open(0); fail("opened") } catch (e: StreamTee.Refused) { assertEquals(404, e.status) }
    }

    @Test fun droppedWhileThePlayerWaits() {
        speed = 20_000
        val t = tee(); var error: IOException? = null
        val r = thread { try { t.all() } catch (e: IOException) { error = e } }
        Thread.sleep(300); t.cancel(); r.join(3000)
        assertFalse(r.isAlive); assertTrue(error is java.io.InterruptedIOException)
        assertTrue(dir.list()!!.isEmpty())
    }
}
