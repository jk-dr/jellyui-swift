package app.monarth.android

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random

class CrossfadeTest {
    @Test fun `several pairs at once`() {
        val a = Mixes.Ahead.read("""{"v":1,"ahead":4,"retryIn":5,"pairs":[${ready.dropLast(1)},"a":"AB-1","b":"c2"},{"a":"c2","b":"d3","status":"pending","retryIn":7},{"a":"d3","b":"e4","status":"none"},{"b":"x"}]}""")!!
        assertEquals(MixJoin.read(ready).first!!.key, a.plan("ab1", "c2")!!.first!!.key)
        assertEquals(null to 7.0, a.plan("c2", "d3"))
        assertEquals(null to 0.0, a.plan("d3", "e4"))
        assertEquals(null, a.plan("e4", "f5"))
        assertEquals(null, a.holds) // (an older server)
    }
    @Test fun `songs the server has fetched but not filed`() {
        val a = Mixes.Ahead.read("""{"v":1,"holds":2,"pairs":[{"a":"a1","b":"B-2","status":"pending","retryIn":3,"heldB":"/Monarth/Mix/Held/b2","sizeB":720000},
            {"a":"b2","b":"c3","status":"pending","retryIn":3,"heldA":"/Monarth/Mix/Held/b2","sizeA":720000},{"a":"c3","b":"d4","status":"none","heldB":"https://elsewhere/x","sizeB":5}]}""")!!
        assertEquals(2, a.holds)
        assertEquals(Mixes.Held("/Monarth/Mix/Held/b2", 720000), a.held("b2"))
        assertEquals(null, a.held("c3")); assertEquals(null, a.held("d4"))
        assertEquals(null to 3.0, a.plan("a1", "b2"))
    }

    private val ready = """{"v":1,"status":"ready","kind":"beat","key":"9f2c","clip":"/Monarth/Mix/Clip/9f2c.flac","clipBytes":6938534,"rate":48000,"clipLen":32.538,"outA":115.63,"joinB":31.538,"inB":30.01,
        "switchAt":10.841,"map":[[0,"A",115.63],[1.4751,"B",0.0359],[20.207,"B",18.703],[29.59,"B",28.069],[31.538,"B",30.01]],"sizeA":5120344,"sizeB":4801022}"""

    @Test fun `reads a join`() {
        val j = MixJoin.read(ready).first!!
        assertEquals(115.63 + 5, j.first(5.0), 1e-9)
        assertEquals(0.0359, j.second(1.4751), 1e-9)
        assertEquals((0.0359 + 18.703) / 2, j.second((1.4751 + 20.207) / 2), 1e-6)
        assertEquals(30.01, j.second(31.538), 1e-9)
        assertEquals(40.01, j.second(41.538), 1e-9)
        assertEquals(0.0, j.second(0.0), 1e-9)
        assertEquals(5120344L, j.sizeA)
        assertEquals(null, j.effectLabel) // (made before the server gave them names)
        val named = MixJoin.read(ready.dropLast(1) + ""","effect":"swap","effectLabel":"Bass swap 64"}""").first!!
        assertEquals("swap", named.effect); assertEquals("Bass swap 64", named.effectLabel)
    }
    @Test fun `the first song repeats its last bar`() {
        val j = MixJoin.read(ready.dropLast(1) + ""","mapA":[[0,115.63],[2,117.63],[2.001,115.63],[4,117.629],[4.001,115.63]],"low":{"clipBytes":690000}}""").first!!
        assertEquals(116.63, j.first(1.0), 1e-9)
        assertEquals(115.63 + 0.999, j.first(3.0), 1e-6)
        assertEquals(115.63 + 0.999, j.first(5.0), 1e-6)
        assertEquals(115.63 + 10.841 - 4.001, j.lastA, 1e-6)
        assertTrue(j.small)
        assertFalse(MixJoin.read(ready).first!!.small)
        assertEquals(115.63 + 10.841, MixJoin.read(ready).first!!.lastA, 1e-9)
    }
    @Test fun `asks again, or not`() {
        assertEquals(null to 15.0, MixJoin.read("""{"v":1,"status":"pending","retryIn":15}"""))
        assertEquals(null to 0.0, MixJoin.read("""{"v":1,"status":"none"}"""))
        assertNull(MixJoin.read(ready.replace("\"inB\":30.01,", "")).first)
        assertNull(MixJoin.read(ready.replace("9f2c\",\"clip\"", "../x\",\"clip\"")).first)
    }

    private val r = Random(7)
    private fun noise(n: Int) = ShortArray(n * 2) { (r.nextGaussian() * 5000).toInt().coerceIn(-32768, 32767).toShort() }
    private fun Joiner.put(x: ShortArray): ShortArray {
        val out = ArrayList<Short>()
        for (p in x.toList().chunked(1000 * 2)) {
            val b = ByteBuffer.allocateDirect(p.size * 2).order(ByteOrder.nativeOrder()); b.asShortBuffer().put(p.toShortArray())
            queueInput(b); out += drain().toList()
        }
        return out.toShortArray()
    }
    private fun Joiner.drain(): ShortArray { val o = getOutput().order(ByteOrder.nativeOrder()); val x = ShortArray(o.remaining() / 2); o.asShortBuffer().get(x); o.position(o.limit()); return x }
    private fun joiner() = Joiner().apply { configure(AudioProcessor.AudioFormat(44100, 2, C.ENCODING_PCM_16BIT)); flush() }

    private fun levelled(levels: String) = MixJoin.read("""{"status":"ready","key":"k","clip":"/c.flac","rate":44100,"clipLen":11.2,"outA":25.5,"joinB":10,"inB":9,"switchAt":5,
        "map":[[1,"A",26],[2,"B",1.0]],"mapA":[[0,25.5],[6,31.5]],"sizeA":1,"sizeB":2$levels}""").first!!
    private val blend = ""","levels":[[0,1,0,1,0],[1,1,0,1,0],[4,1,0.5,1,0],[6,0.5,1,0,1],[8,0,1,0,1],[10,0,1,0,1]]"""
    @Test fun `how much of each song is heard`() {
        for (l in listOf("", blend)) {
            val j = levelled(l)
            assertEquals(0.0, j.share(0.0), 1e-9); assertEquals(1.0, j.share(10.0), 1e-9); assertEquals(0.5, j.share(5.0), 1e-6)
            for (f in listOf<(Double) -> Double>({ j.share(it) }, { j.slowShare(it) })) {
                val v = (0..200).map { f(it / 20.0) }
                assertEquals(0.0, v.first(), 1e-9); assertEquals(1.0, v.last(), 1e-9)
                assert(v.zipWithNext().all { (a, b) -> b >= a - 0.02 && b - a < 0.1 })
            }
        }
        val j = levelled(blend); assertEquals(1.0, j.heardFrom, 1e-9); assertEquals(8.0, j.heardTo, 1e-9); assert(!j.quick)
        val s = levelled(""","levels":[[0,1,0,1,0],[4.5,1,0,1,0],[5.5,0,1,0,1],[10,0,1,0,1]]""")
        assertEquals(4.5, s.heardFrom, 1e-9); assertEquals(5.5, s.heardTo, 1e-9); assert(s.quick)
        val none = levelled(""); assertEquals(0.0, none.heardFrom, 1e-9); assertEquals(10.0, none.heardTo, 1e-9)
    }
    @Test fun `words show only while they are heard sung`() {
        val j = levelled(blend)
        val sung = MixJoin.sung(listOf(LyricLine("a", t = 26.0, e = 28.0), LyricLine("", t = 28.0, brk = true), LyricLine("b", t = 40.0)))
        assertEquals(listOf(26.0..28.0, 40.0..44.0), sung)
        assertEquals(1.0, j.glow(sung, false, 1.5), 1e-9)
        assertEquals(0.0, j.glow(sung, false, 5.0), 1e-9)          // half a second after its last word
        assertEquals(0.0, j.glow(listOf(0.0..60.0), true, 3.0), 1e-9) // sung, but not heard yet
        assertEquals(1.0, j.glow(listOf(0.0..60.0), true, 7.0), 1e-9)
    }
    @Test fun `the screen goes over once, as a whole`() {
        val on = listOf(0.0..60.0); val off = listOf(500.0..501.0)
        for (levels in listOf(blend, "", ""","levels":[[0,1,0,1,0],[4.5,1,0,1,0],[5.5,0,1,0,1],[10,0,1,0,1]]""")) {
            val j = levelled(levels)
            for (a in listOf(on, off, emptyList(), listOf(20.0..27.0, 29.0..29.5))) for (b in listOf(on, off, emptyList())) {
                val c = j.course(a, b); var was = 0.0
                assertEquals(0.0, c.at(j.heardFrom), 1e-9); assertEquals(1.0, c.at(j.shownTo), 1e-9)
                var t = 0.0; while (t < 11) { val k = c.at(t); assert(k >= was - 1e-9) { "back at $t" }; assert(k - was < if (j.quick || a != on) 0.25 /* (never sung at once: quickly) */ else 0.06) { "a jump at $t" }; was = k; t += 0.1 }
            }
        }
        for (l in listOf(blend, "")) { val j = levelled(l); assertEquals(0.5, j.atSwitch.at(j.switchAt), 1e-9); assertEquals(0.0, j.atSwitch.at(j.heardFrom), 1e-9); assertEquals(1.0, j.atSwitch.at(j.heardTo), 1e-9) }
        val j = levelled(blend)
        assert(j.course(on, off).at(4.0) < 0.3)   // only the first is sung: it stays
        assertEquals(0.0, j.course(off, on).at(4.0), 1e-9) // the first is done, but the second isn't sung yet: it stays
        assert(j.course(off, on).at(7.0) > 0.99)
        // "early": the second one's voice over the first one's music. The words change over as it comes in, whatever the levels say
        val early = MixJoin("k", "/c", 44100, 11.0, 50.0, 10.0, 14.0, 5.0, listOf(0.0 to 4.0), 1, 1, listOf(0.0 to 50.0), effect = "early", solo = 2.0,
            levels = listOf(listOf(0.0, 1.0, 0.0, 1.0, 0.0), listOf(2.0, 0.6, 0.4, 0.8, 0.8), listOf(8.0, 0.4, 0.6, 0.8, 0.8), listOf(10.0, 0.0, 1.0, 0.0, 1.0)))
        val e = early.course(on, listOf(7.0..60.0)) // (sung from 3 s of the clip on)
        assertEquals(0.0, e.at(2.5), 1e-9); assertEquals(1.0, e.at(3.4), 1e-6); assertEquals(3.0, e.middle, 0.15)
        // a snare thrown: the first song is caught at 4 s, the second plays from 5 s on. Its words come then, not before
        val hit = MixJoin("k", "/c", 44100, 11.0, 50.0, 10.0, 14.0, 5.0, listOf(5.0 to 9.0), 1, 1, listOf(0.0 to 50.0, 4.0 to 54.0),
            levels = listOf(listOf(0.0, 1.0, 0.0, 1.0, 0.0), listOf(4.9, 1.0, 0.0, 1.0, 0.0), listOf(5.0, 0.0, 1.0, 0.0, 1.0), listOf(10.0, 0.0, 1.0, 0.0, 1.0)))
        val h = hit.course(on, listOf(9.0..60.0))
        assertEquals(4.0, hit.chop!!, 1e-9); assertEquals(0.0, h.at(4.9), 1e-9); assertEquals(1.0, h.at(5.7), 1e-6); assertEquals(5.3, h.middle, 0.1)
    }
    @Test fun `instruments handed over, said or known`() {
        fun read(more: String) = MixJoin.read(ready.dropLast(1) + ",$more}").first!!
        read(""""effect":"new one","stems":true,"solo":9.5""").let { assertTrue(it.stems); assertEquals(9.5, it.solo!!, 0.0) }
        for (e in listOf("leads", "guest", "scratchin", "first")) read(""""effect":"$e"""").let { assertTrue(it.stems); assertEquals(10.841, it.solo!!, 0.0) }
        read(""""effect":"leads","stems":false""").let { assertTrue(!it.stems); assertEquals(null, it.solo) }
        read(""""effect":"layers"""").let { assertTrue(!it.stems); assertEquals(null, it.solo) }
    }
    /** the second song's drums and tune play for seconds before it is sung: the colours go ahead of the lyrics, and no other mix's do */
    @Test fun `colours follow instruments handed over`() {
        val levels = listOf(listOf(0.0, 1.0, 0.0, 1.0, 0.0), listOf(3.0, 1.0, 0.02, 1.0, 0.0), listOf(5.0, 0.9, 0.35, 0.9, 0.0), listOf(10.9, 0.7, 0.6, 0.8, 0.0), listOf(11.3, 0.3, 0.8, 0.0, 0.8), listOf(12.5, 0.0, 1.0, 0.0, 1.0), listOf(16.5, 0.0, 1.0, 0.0, 1.0))
        fun join(e: String) = MixJoin("k", "/c", 44100, 17.5, 100.0, 16.5, 20.0, 11.0, listOf(9.0 to 12.5), 1, 1, listOf(0.0 to 100.0, 11.0 to 111.0), levels = levels, effect = e, solo = 11.0, stems = e != "layers")
        val a = listOf(95.0..98.0, 101.0..104.0, 105.0..108.5); val b = listOf(14.8..17.0, 17.5..19.5, 21.0..24.0)
        val j = join("leads"); val way = j.course(a, b); val tone = j.tone(way); val t = List(330) { it * 0.05 }
        assertEquals(0.0, way.at(9.0), 0.01); assertTrue(tone.at(7.0) > 0.1); assertTrue(tone.at(10.0) in 0.4..0.7)
        assertTrue(t.zipWithNext().all { (x, y) -> tone.at(y) >= tone.at(x) && tone.at(y) - tone.at(x) < 0.055 }); assertTrue(t.all { tone.at(it) >= way.at(it - 1) - 0.03 })
        assertEquals(1.0, tone.at(j.shownTo - 0.2), 0.001)
        // the second song is heard from the first moment on, and both sing to the end: no jump at either end
        val loud = MixJoin("k", "/c", 44100, 11.0, 50.0, 10.2, 9.4, 5.2, listOf(1.2 to 0.4, 9.2 to 8.4), 1, 1, listOf(0.0 to 26.0), effect = "kit", solo = 5.5, stems = true,
            levels = listOf(listOf(0.0, 0.9, 0.5, 1.0, 0.0), listOf(1.0, 0.9, 0.5, 1.0, 0.0), listOf(8.0, 0.0, 1.0, 0.0, 1.0), listOf(10.2, 0.0, 1.0, 0.0, 1.0)))
        for (w in listOf(loud.course(listOf(20.0..40.0), listOf(0.0..30.0)), loud.course(emptyList(), emptyList()))) for (at in listOf(0.0, 0.8, 4.0)) loud.tone(w, at).let { c ->
            assertEquals(0.0, c.at(at), 1e-9); assertEquals(1.0, c.at(loud.shownTo - 0.2), 0.001)
            assertTrue(t.zipWithNext().all { (x, y) -> c.at(y) - c.at(x) in -1e-9..0.055 })
        }
        // (the first song sings no more, and the second one's drums are the louder: the lyrics, the name and the cover still wait for its voice)
        for (sung in listOf(listOf(95.0..98.0, 99.0..103.0), emptyList())) assertEquals(11.3, j.course(sung, b).middle, 0.35)
        val blend = join("layers"); blend.course(a, b).let { assertTrue(blend.tone(it) === it) }
    }
    @Test fun `chopped up songs`() {
        // the first song's time stops at 2 s, the second comes in as cuts and plays through from 6 s on
        val j = MixJoin("k", "/c", 44100, 11.0, 50.0, 10.0, 24.0, 5.0, listOf(2.0 to 20.0, 2.8 to 20.8, 2.801 to 20.0, 5.999 to 23.198, 6.0 to 20.0), 1, 1, listOf(0.0 to 50.0, 2.0 to 52.0))
        assertEquals(2.0, j.chop!!, 1e-9); assertEquals(6.0, j.starts, 1e-9)
        assertEquals(52.0, j.wordsFirst(4.0), 1e-9)
        assertEquals(54.0, j.steadyFirst(4.0), 1e-9) // (the bar goes on)
        assertEquals(17.0, j.wordsSecond(3.0), 1e-9); assertEquals(20.0, j.wordsSecond(6.0), 1e-9); assertEquals(21.0, j.wordsSecond(7.0), 1e-9)
        assertEquals(0.0, j.glow(listOf(0.0..100.0), true, 4.0), 0.0); assertEquals(0.0, j.glow(listOf(0.0..100.0), false, 4.0), 0.0)
        assertTrue(j.spanFrom <= 2.0 && j.spanTo >= 6.0)
        val l = levelled(""); assertEquals(26.5, l.wordsFirst(1.0), 1e-9); assertEquals(31.5, l.wordsFirst(8.0), 1e-9)
        // an ordinary join has none of it
        val plain = MixJoin("k", "/c", 44100, 11.0, 50.0, 10.0, 24.0, 5.0, listOf(0.0 to 14.0), 1, 1)
        assertEquals(null, plain.chop); assertEquals(0.0, plain.starts, 1e-9); assertEquals(57.0, plain.steadyFirst(7.0), 1e-9)
    }
    @Test fun `when a mix is really heard`() {
        // ten seconds at 8 kHz: the first song's own sound for 4 s, an echo from there on, the second song's own from 7 s on
        val rate = 8000; val w = rate / 20; val r = java.util.Random(4)
        fun song() = ShortArray(rate * 12 * 2).also { x -> var l = 0.0; for (i in 0 until x.size / 2) { l = 0.8 * l + r.nextGaussian() * 1500; x[2 * i] = l.toInt().toShort(); x[2 * i + 1] = l.toInt().toShort() } }
        val a = song(); val b = song()
        val clip = ShortArray(rate * 10 * 2) { i -> val t = i / 2.0 / rate; when { t < 4 -> a[i + 2 * 100]; t < 7 -> (a[i + 2 * 100] * 0.7 + a[i + 2 * 100 - 2 * 2000] * 0.5).toInt().toShort(); else -> b[i + 2 * 300] } }
        assertEquals(4.0, firstChange(unlike(clip, a, 100, w))!! / 20.0, 0.051)
        assertEquals(7.0, (lastChange(unlike(clip, b, 300, w))!! + 1) / 20.0, 0.051)
        // a clip that is the song all along has no such moment; a song that is over before its end can't tell
        assertEquals(null, firstChange(unlike(a.copyOf(rate * 10 * 2), a, 0, w))); assertEquals(null, lastChange(unlike(clip, b.copyOf(rate * 9 * 2), 300, w)))
    }
    @Test fun `a course moved to another moment`() {
        val c = MixCourse(2.0, 1.0, doubleArrayOf(0.0, 0.5, 1.0)); val m = c.moved(7.0)
        assertEquals(3.0, c.middle, 1e-9); assertEquals(7.0, m.middle, 1e-9)
        assertEquals(0.5, m.turn(7.0), 1e-9); assertEquals(0.5, m.at(7.0), 1e-9); assertEquals(1.0, m.at(8.5), 1e-9)
    }
    @Test fun `the lines wait where the song will be sung from`() {
        val lines = (0 until 8).map { LyricLine("line $it", 10.0 + it * 3, words = listOf(LyricWord(10.0 + it * 3, 11.0 + it * 3, "line"))) }
        var at = 14.0; var lead: Double? = 22.0
        val c = LyricsClock({ at }, { true }, { 0.0 }, lead = { lead })
        c.set(lines)
        val w = c.sidx
        assertTrue("$w", w in 4..5)
        assertTrue(c.idx < w)
        at = 18.0; c.step(); assertEquals(w, c.sidx)
        lead = null; at = 22.5; c.step(); assertTrue(c.sidx >= 4 && c.sidx <= w)
        at = 29.0; c.step(); assertEquals(6, c.sidx)
    }
    @Test fun `no line comes once the singer has gone`() {
        val lines = (0 until 8).map { LyricLine("line $it", 10.0 + it * 3, words = listOf(LyricWord(10.0 + it * 3, 11.0 + it * 3, "line"))) }
        var at = 14.0; var hush: Double? = 18.9
        val c = LyricsClock({ at }, { true }, { 0.0 }, hush = { hush })
        c.set(lines); assertEquals(1, c.idx)
        at = 16.5; c.step(); assertEquals(2, c.idx) // (he still sings: as always)
        for (t in listOf(18.3, 18.9, 19.0, 25.0)) { at = t; c.step(); assertEquals("$t", 2, c.idx); assertEquals("$t", 2, c.sidx) }
        hush = null; c.step(); assertEquals(5, c.idx)
    }
    @Test fun `when the first singer is silent`() {
        fun read(more: String) = MixJoin.read(ready.dropLast(1) + ",$more}").first!!
        val late = read(""""effect":"leads","solo":9.5"""); val early = read(""""effect":"leads","solo":9.5,"quietA":2.1""")
        assertEquals(late.first(9.5), late.hush!!, 1e-9); assertEquals(early.first(2.1), early.hush!!, 1e-9)
        assertEquals(late.hush!!, read(""""effect":"leads","solo":9.5,"quietA":null""").hush!!, 1e-9)
        assertEquals(null, read(""""effect":"layers"""").hush)
    }
    @Test fun `finds a place`() {
        val x = noise(9000)
        assertEquals(1234, align(x.copyOfRange(2468, 2468 + 4096), x, 5000, 0))
        assertNull(align(noise(2048), x, 5000, 0))
        assertEquals(77, align(ShortArray(4096), ShortArray(18000), 5000, 77))
    }

    /** the first song cut 700 frames before or after where it was meant to be, with silence behind it or not: nothing is lost or doubled */
    @Test fun `carries on from the very sample`() {
        for (cut in listOf(-700, 0, 700)) {
            val whole = noise(120_000); val start = 60_000; val end = start + 11_025 + cut
            val j = joiner(); val out = ArrayList<Short>()
            out += j.put(whole.copyOf(30_000 * 2)).toList()
            j.armed = true
            out += j.put(whole.copyOfRange(30_000 * 2, end * 2)).toList()
            // what the player does between two songs: the end, told again and again, then twice over (a new format, then a new place in time)
            repeat(2) { repeat(3) { j.queueEndOfStream(); out += j.drain().toList() }; j.flush() }
            out += j.put(whole.copyOfRange(start * 2, whole.size)).toList()
            assertArrayEquals(whole, out.toShortArray())
            assertEquals((11_025 + cut - Joiner.HOLD).toLong(), j.skipped)
        }
    }
    @Test fun `passes everything on without a join`() {
        val x = noise(40_000); val j = joiner(); val out = ArrayList<Short>()
        out += j.put(x.copyOf(20_000 * 2)).toList()
        j.armed = true; out += j.put(x.copyOfRange(20_000 * 2, 30_000 * 2)).toList()
        j.armed = false; out += j.put(x.copyOfRange(30_000 * 2, x.size)).toList()
        assertArrayEquals(x, out.toShortArray())
        assertNotNull(j)
    }

    /** the new singer comes in as soon as the old one is done, long before the middle of the join */
    @Test fun `an early new singer changes the screen then`() {
        val levels = listOf(listOf(0.0, 0.9, 0.1, 0.9, 0.0), listOf(12.4, 0.7, 0.3, 0.9, 0.0), listOf(12.5, 0.7, 0.3, 0.0, 0.9), listOf(27.0, 0.5, 0.5, 0.0, 0.9), listOf(32.0, 0.0, 1.0, 0.0, 1.0))
        val sungA = listOf(0.0..111.0); val sungB = listOf(0.0..200.0)
        for (e in listOf("kit", "turns", "riff", "breather", "duet")) for ((a, b) in listOf(sungA to sungB, emptyList<ClosedFloatingPointRange<Double>>() to sungB, sungA to emptyList(), emptyList<ClosedFloatingPointRange<Double>>() to emptyList())) {
            val j = MixJoin("k", "/c", 44100, 33.0, 100.0, 32.0, 40.0, 12.5, emptyList(), 1, 1, listOf(0.0 to 100.0, 12.5 to 112.5), levels = levels, effect = e, solo = 12.5, stems = true)
            val w = j.course(a, b); val what = "$e, ${a.size} ${b.size}"
            assertEquals(what, 0.0, w.at(12.3), 0.02); assertEquals(what, 1.0, w.at(13.4), 0.02)
        }
    }
}
