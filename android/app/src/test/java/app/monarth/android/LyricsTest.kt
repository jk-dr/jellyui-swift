package app.monarth.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The lyrics' timing and the cover's ink. The numbers were printed by the iPhone app's own functions, given the same input. */
class LyricsTest {
    private fun w(t: Double, e: Double, w: String) = LyricWord(t, e, w)
    private val lines = Lyr.prep(listOf(
        LyricLine("hello there", 12.0, 14.0, listOf(w(12.0, 12.5, "hel"), w(12.5, 13.0, "lo "), w(13.0, 14.0, "there"))),
        LyricLine("", 14.0),
        LyricLine("“second line", 14.4, 17.0, listOf(w(14.4, 15.0, "“second "), w(15.0, 17.0, "line"))),
        LyricLine("third", 30.0)), 60.0)
    private fun near(want: DoubleArray, got: DoubleArray) { assertEquals(want.size, got.size); want.indices.forEach { assertEquals("$it", want[it], got[it], 1e-6) } }

    @Test fun linesGetTheirDotsAndLeads() {
        assertEquals(listOf("", "Hello there", "“Second line", "", "Third", ""), lines.map { it.text })
        assertEquals(listOf(true, false, false, true, false, true), lines.map { it.brk })
        assertEquals(listOf(0.5, 12.0, 14.4, 18.0, 30.0, 34.0), lines.map { it.t })
        assertEquals(11.35, lines[0].until!!, 1e-6); assertEquals(29.75, lines[3].until!!, 1e-6); assertEquals(59.5, lines[5].until!!, 1e-6)
        assertEquals("“Second ", lines[2].words!![0].w); assertEquals(0.35, lines[2].lead!!, 1e-6)
        near(doubleArrayOf(0.5, 11.35, 14.05, 18.0, 29.75, 34.0), Lyr.activeStarts(lines))
        near(doubleArrayOf(0.5, 11.15, 13.55, 18.0, 29.75, 34.0), Lyr.scrollStarts(lines))
    }

    @Test fun syllablesBecomeOneWord() {
        val j = Lyr.joinSyllables(listOf(w(1.0, 1.5, "ev"), w(1.5, 2.0, "ery "), w(2.0, 3.0, "well-"), w(3.0, 3.5, "known "), w(4.0, 5.0, "day")))
        assertEquals(listOf("every ", "well-", "known ", "day"), j.map { it.w })
        assertEquals(listOf(0, 2), j[0].pt!!.map { it.c }); assertEquals(2.0, j[0].e!!, 0.0)
    }

    @Test fun theLightCrossesAWordThroughItsSyllables() {
        val s = Sweep(LyricWord(10.0, 11.2, "everything", listOf(LyricPiece(0, 10.0, 10.3), LyricPiece(5, 10.5, 10.8), LyricPiece(7, 10.8, 11.2))), 100.0, 1.2) { it * 10.0 }
        for ((at, want) in listOf(0.0 to 0.0, 0.15 to 25.0, 0.4 to 50.0, 0.65 to 60.0, 1.0 to 85.0, 1.2 to 100.0, 1.25 to 103.75)) assertEquals("$at", want, s.mid(at, 27.0), 1e-6)
        assertEquals(Double.NEGATIVE_INFINITY, s.mid(-0.1, 27.0), 0.0); assertEquals(Double.POSITIVE_INFINITY, s.mid(2.0, 27.0), 0.0)
        assertEquals(0.15, s.time(25.0), 1e-6); assertEquals(0.65, s.time(60.0), 1e-6); assertEquals(1.0, s.time(85.0), 1e-6)
        val p = Sweep(w(0.0, 0.4, "word"), 60.0, 0.4) { it * 15.0 }
        assertEquals(-13.5, p.mid(-0.09, 27.0), 1e-6); assertEquals(30.0, p.mid(0.2, 27.0), 1e-6); assertEquals(67.5, p.mid(0.45, 27.0), 1e-6)
    }

    @Test fun lettersRise() {
        assertEquals(0.36, jumpNeed(3), 1e-9); assertEquals(0.64, jumpNeed(10), 1e-9)
        assertEquals(0.8665259359, letterRise(0.2, 0.3, 1.2, 8), 1e-9); assertEquals(1.0, letterRise(0.3, 0.3, 1.2, 8), 1e-9)
        assertEquals(0.5373650468, letterRise(0.45, 0.3, 1.2, 8), 1e-9); assertEquals(0.5, letterRise(1.15, 1.1, 1.2, 8), 1e-9)
        assertEquals(0.0540535013, jumpHeight(8, 1.2), 1e-9); assertEquals(0.075, jumpHeight(3, 9.0), 1e-9)
        assertTrue(isJumpy(w(0.0, 0.5, "long "))); assertFalse(isJumpy(w(0.0, 0.3, "long "))); assertFalse(isJumpy(w(0.0, 3.0, "oh "))); assertFalse(isJumpy(LyricWord(0.0, null, "long")))
        assertEquals(0.0, wordRise(-0.15, 0.4), 0.0); assertEquals(1.0, wordRise(0.2, 0.4), 0.0); assertEquals(0.0, wordRise(0.6, 0.4), 1e-9)
    }

    @Test fun onlyMovingWordsAreDrawnAgain() {
        val ws = listOf(w(10.0, 10.4, "a "), w(14.0, 15.0, "b"))
        assertEquals(false to 0.5, stirring(ws, 9.0)); assertTrue(stirring(ws, 9.6).first); assertFalse(stirring(ws, 11.0).first); assertFalse(stirring(ws, 20.0).first)
    }

    private class Play { var t = 0.0; var wall = 100.0; val clock = LyricsClock({ t }, { true }, { wall }) }

    @Test fun theClockFollowsTheSong() {
        val p = Play(); val c = p.clock
        c.set(lines); assertEquals(-1, c.idx)
        fun at(t: Double) { p.wall += t - p.t; p.t = t; c.step() }
        at(0.6); assertEquals(0, c.idx); assertFalse(c.jumped)
        // the column moves a little before the line lights up
        at(11.2); assertEquals(0, c.idx); assertEquals(1, c.sidx)
        at(11.4); assertEquals(1, c.idx)
        // to its next boundary, never longer than a quarter of a second
        at(14.0); assertEquals(0.05, c.step(), 1e-6); at(12.0); assertEquals(0.25, c.step(), 1e-6)
        // on past more than one line, or back: a jump
        at(30.0); assertEquals(4, c.idx); assertTrue(c.jumped); at(0.6); assertTrue(c.jumped)
    }

    @Test fun aRepeatedBarKeepsTheLinesStill() {
        val l = Lyr.prep(listOf(LyricLine("a", 1.0, 5.0, listOf(w(1.0, 4.0, "aaaa"))), LyricLine("b", 5.0, 9.0, listOf(w(5.0, 8.0, "bbbb"))), LyricLine("c", 9.2, 12.0, listOf(w(9.2, 12.0, "cccc")))), 0.0)
        fun run(from: Double, to: Double): Set<Triple<Int, Int, Int>> {
            var t = from; var on = false
            val c = LyricsClock({ t }, { true }, { 0.0 }, { 0.04 }, { MixJoin.Loop(0.0, from, to) to on })
            c.set(l); while (t < to) { c.step(); assertTrue(c.idx < 2 && c.sidx < 2); t += 0.05 } // the line after the bar never comes
            on = true; val seen = mutableSetOf<Triple<Int, Int, Int>>()
            repeat(3) { t = from; while (t < to) { c.step(); seen += Triple(c.idx, c.sidx, c.fill); t += 0.05 } }
            return seen
        }
        assertEquals(setOf(Triple(1, 1, -1)), run(6.0, 9.0))
        assertEquals(setOf(Triple(1, 0, 0)), run(3.0, 6.0))
    }

    @Test fun aLineKeepsFillingUnderTheNext() {
        val two = Lyr.prep(listOf(LyricLine("a", 1.0, 5.0, listOf(w(1.0, 5.0, "aaaa"))), LyricLine("b", 4.0, 6.0, listOf(w(4.0, 6.0, "bbbb")))), 0.0)
        val p = Play(); p.clock.set(two)
        for (t in listOf(1.0, 4.0)) { p.t = t; p.clock.step() }
        assertEquals(1, p.clock.idx); assertEquals(0, p.clock.fill)
        p.t = 5.1; p.clock.step(); assertEquals(-1, p.clock.fill); assertEquals(0, p.clock.filled)
    }

    @Test fun aTappedLineIsTheSungOneAtOnce() {
        val p = Play(); p.clock.set(lines); p.t = 0.6; p.clock.step()
        p.clock.hold(2, 13.4); p.clock.step(); assertEquals(2, p.clock.idx); assertEquals(2, p.clock.sidx)
        p.t = 13.5; p.wall += 0.1; p.clock.step(); assertEquals(2, p.clock.idx) // still the line above's time
        p.t = 14.5; p.wall += 1.0; p.clock.step(); assertEquals(2, p.clock.idx)
        // moved somewhere else before it was reached: let go of
        p.clock.hold(4, 29.0); p.clock.step(); p.t = 1.0; p.wall += 2.0; p.clock.step(); assertEquals(0, p.clock.idx)
    }

    @Test fun howLinesLook() {
        assertEquals(RowLook(true, 1.0, false), rowLook(lines, 1, 1, -1, true, 0.3))
        assertEquals(RowLook(false, 0.3, false), rowLook(lines, 2, 1, -1, true, 0.3))
        assertEquals(RowLook(false, 0.15, true), rowLook(lines, 4, 1, -1, true, 0.3))
        assertEquals(RowLook(false, 1.0, true), rowLook(lines, 1, 2, -1, true, 0.3)) // sung: lit, out of focus
        assertEquals(RowLook(true, 1.0, false), rowLook(lines, 1, 2, 1, true, 0.3))
        // a bar of three lines that repeats: all three stay lit and in focus
        for (i in 1..3) assertEquals(RowLook(true, 1.0, false), rowLook(lines, i, 3, 1, true, 0.3))
        assertEquals(RowLook(true, 0.9, false), rowLook(lines, 4, -1, -1, false, 0.3))
    }

    @Test fun dots() {
        val b = lines[3] // 18 to 29.75
        assertEquals(0.28 to 1.0, dot(b, 0, 18.0)); assertEquals(1.0, dot(b, 0, 25.0).first, 1e-9)
        assertEquals(1.6, dot(b, 0, 18 + 11.75 / 6).second, 1e-6); assertEquals(1.0, dot(b, 2, 29.8).first, 1e-9)
    }

    @Test fun aTapWhileTheLinesSlide() {
        val s = Slide()
        for (k in 0..10) s.at(k * 6f, false, 10 + k * 0.05)
        assertEquals(24f, s.moved(10.5, 120f), 6.1f); assertEquals(0f, s.moved(11.0, 120f), 0f)
        s.at(0f, true, 11.0); assertEquals(0f, s.moved(11.0, 120f), 0f)
    }

    @Test fun inks() {
        fun ink(r: Int, g: Int, b: Int) = CoverInk.inkFor(Rgb(r.toDouble(), g.toDouble(), b.toDouble())).let { listOf(it.c.r, it.c.g, it.c.b, it.a, it.dim) }
        fun same(want: List<Double>, got: List<Double>) = want.zip(got).forEach { (a, b) -> assertEquals(a, b, 1e-6) }
        same(listOf(204.0, 247.0, 247.0, 0.836, 0.3), ink(200, 30, 30))
        same(listOf(255.0, 255.0, 255.0, 0.647, 0.3), ink(120, 120, 125))
        same(listOf(255.0, 255.0, 255.0, 1.0, 0.3), ink(240, 240, 240))
        same(listOf(243.0, 246.0, 252.0, 1.0, 0.3), ink(230, 180, 60))
        same(listOf(244.0, 233.0, 206.0, 0.844, 0.3), ink(20, 40, 90))
        same(listOf(255.0, 255.0, 255.0, 0.961, 0.3), ink(10, 10, 10))
        same(listOf(220.0, 200.0, 216.0, 1.0, 0.3), ink(90, 140, 100))
    }

    /** the same strengths as on the iPhone: an orange cover, a black one, a pale one */
    @Test fun inksFitTheirBackdrop() {
        fun on(r: Float, g: Float, b: Float) = CoverInk.fit(Ink(Rgb(204.0, 247.0, 247.0), 0.7), Lava.palette(FloatArray(108) { listOf(r, g, b)[it % 3] })).let { listOf(it.c.r, it.c.g, it.c.b, it.a, it.dim) }
        fun same(want: List<Double>, got: List<Double>) = want.zip(got).forEach { (a, b) -> assertEquals(a, b, 2e-3) }
        same(listOf(242.7549, 253.07920000000001, 253.07920000000001, 1.0, 0.14390625), on(0.9f, 0.5f, 0.1f))
        same(listOf(204.0, 247.0, 247.0, 0.8599999999999999, 0.23500976562500003), on(0.04f, 0.03f, 0.05f))
        same(listOf(242.7549, 253.07920000000001, 253.07920000000001, 1.0, 0.140380859375), on(0.6f, 0.6f, 0.62f))
        same(listOf(251.3985, 1.0, 0.190849609375), CoverLook.monarth.ink.let { listOf(it.c.r, it.a, it.dim) })
    }

    /** on plain covers of every colour, from pale to black, the sung words are at least 5.5 times as bright as the others, which can still be seen */
    @Test fun sungWordsStandOutOnEveryCover() {
        for (h in 0 until 360 step 30) for (sat in listOf(0f, 0.4f, 1f)) for (v in listOf(0.05f, 0.3f, 0.6f, 1f)) {
            fun f(n: Float): Float { val k = (n + h / 60f) % 6; return v - v * sat * maxOf(0f, minOf(k, 4 - k, 1f)) }
            val c = listOf(f(5f), f(3f), f(1f)); val p = Lava.palette(FloatArray(108) { c[it % 3] })
            val i = CoverInk.fit(CoverInk.inkFor(Rgb(c[0] * 255.0, c[1] * 255.0, c[2] * 255.0)), p)
            // the backdrop's usual colour: the first shape's, at the strength it mostly has
            val bg = Rgb(p[3] * 204.0, p[4] * 204.0, p[5] * 204.0)
            fun seen(a: Double) = CoverInk.relLum(bg.to(i.c, a)) + 0.05
            assertTrue("$h $sat $v: ${seen(i.a) / seen(i.a * i.dim)}", seen(i.a) / seen(i.a * i.dim) >= 5.5)
            assertTrue("$h $sat $v: lost in the backdrop", seen(i.a * i.dim) / seen(0.0) >= 1.3)
        }
    }

    @Test fun aPictureShrinksByAverage() {
        val px = IntArray(16) { if (it % 4 < 2) -0x1000000 or 0x640000 else -0x1000000 or 0xC80000 }
        assertEquals(listOf(100, 200, 100, 200), shrink(px, 4, 4, 2).map { it shr 16 and 255 })
        assertEquals(150, shrink(px, 4, 4, 1)[0] shr 16 and 255)
    }

    @Test fun whatIsSungStaysInView() {
        // six rows of 170 (120 of words between 25 above and below); 50 to 310 of the column can be seen
        val at = IntArray(7) { it * 170 }
        fun shift(s: Int, sung: Int, fill: Int, scroll: Float) = sungShift(at, s, sung, fill, scroll, 25f, 50f, 310f)
        // the line it rests at is the one being sung: whole already
        assertEquals(0f, shift(2, 2, -1, 280f), 0.01f)
        // gone on to the next line while the last is still sung: that one is brought back, whole, from the top on
        assertEquals(50f, at[2] - 450f + 25 + shift(3, 2, -1, 450f), 0.01f)
        // one before it still sounds too, and all of it is too much: the sung one is whole
        val d = shift(3, 2, 1, 450f)
        assertTrue(at[2] - 450f + 25 + d >= 50f && at[3] - 450f - 25 + d <= 310f)
        // that one sung out, the next is in view where the column stands: nothing moves a second time
        val stood = shift(3, 2, -1, 450f)
        assertEquals(stood, sungShift(at, 3, 3, -1, 450f, 25f, 50f, 400f, stood, true, 40f), 0.01f)
        // but it does if it isn't
        assertTrue(sungShift(at, 3, 3, -1, 450f, 25f, 50f, 310f, stood, true, 40f) != stood)
        // taller than there is room for: from its beginning
        val tall = intArrayOf(0, 400)
        assertEquals(50f, 0f - 60 + 25 + sungShift(tall, 0, 0, -1, 60f, 25f, 50f, 310f), 0.01f)
    }
}
