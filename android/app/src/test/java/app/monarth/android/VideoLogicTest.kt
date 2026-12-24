package app.monarth.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoLogicTest {
    private fun sub(i: Int, lang: String?, forced: Boolean = false, text: Boolean = true) = MStream(i, "Subtitle", lang, isForced = forced, isText = text)
    private val audio = listOf(MStream(1, "Audio", "jpn"), MStream(2, "Audio", "eng"))
    private val subs = listOf(sub(3, "eng"), sub(4, "fre"), sub(5, "eng", forced = true))
    private fun pick(mode: String, lang: String, def: Int? = null, defAudio: Int? = 1) = pickDefaultSub(subs, audio, defAudio, def, mode, lang)

    @Test fun defaultSubtitle() {
        assertEquals(-1, pick("none", "eng", 3))
        assertEquals(4, pick("default", "", 4))
        assertEquals(5, pick("default", "eng"))
        assertEquals(-1, pick("default", "fre"))
        assertEquals(3, pick("smart", "eng")) // the sound is in another language
        assertEquals(-1, pick("smart", "eng", defAudio = 2))
        assertEquals(-1, pick("smart", ""))
        assertEquals(5, pick("forced", "fre")) // none in French: any forced one
        assertEquals(4, pick("always", "fre"))
        assertEquals(3, pick("always", "ger"))
        assertEquals(-1, pickDefaultSub(emptyList(), audio, 1, 3, "always", ""))
    }

    @Test fun pictureSubtitleIsBurntIn() {
        val m = MSource("a", streams = audio + subs + sub(6, "eng", text = false), defaultAudio = 1, defaultSub = 6)
        assertEquals(6, defaultBurnIndex(m, "default", ""))
        assertEquals(-1, defaultBurnIndex(m.copy(defaultSub = 3), "default", ""))
    }

    @Test fun readsTheServersSource() {
        val m = MSource.of(parseJson("""{"Id":"x","SupportsDirectPlay":true,"DefaultAudioStreamIndex":2,"MediaStreams":[{"Index":0,"Type":"Video"},{"Index":1,"Type":"Audio","IsExternal":true},
            {"Index":2,"Type":"Audio"},{"Index":3,"Type":"Audio"},{"Index":4,"Type":"Subtitle","IsTextSubtitleStream":false}]}""".toByteArray()))!!
        assertTrue(m.directPlay); assertFalse(m.directStream)
        assertEquals(3, m.audio.size); assertEquals(false, m.subs[0].isText)
        assertEquals(0, audioPlace(m, 2)); assertEquals(1, audioPlace(m, 3)); assertNull(audioPlace(m, 1))
        assertNull(MSource.of(parseJson("{}".toByteArray())))
    }

    @Test fun vtt() {
        val c = VTT.parse("\uFEFFWEBVTT\r\n\r\nNOTE hello\r\n\r\n2\r\n00:01:02.500 --> 00:01:04,000 line:90%\r\n<i>Two</i> &amp; three\r\n{\\an8}four\r\n\r\n00:05.000 --> 00:07.000\r\nfirst<00:00:05.500> one\r\n\r\n00:09.000 --> 00:08.000\r\nbackwards")
        assertEquals(listOf(VCue(5.0, 7.0, "first one"), VCue(62.5, 64.0, "Two & three\nfour")), c)
        assertEquals("first one", VTT.at(c, 5.0).single().text)
        assertTrue(VTT.at(c, 7.0).isEmpty()); assertTrue(VTT.at(c, 0.0).isEmpty()); assertTrue(VTT.at(emptyList(), 1.0).isEmpty())
        val over = listOf(VCue(1.0, 9.0, "a"), VCue(2.0, 3.0, "b"), VCue(4.0, 6.0, "c"))
        assertEquals(listOf("a", "c"), VTT.at(over, 5.0).map { it.text })
        assertNull(VTT.time("7")); assertNull(VTT.time("a:b"))
        assertEquals("<b>", VTT.clean("&lt;b&gt;"))
    }

    @Test fun trickplay() {
        val i = TrickInfo(320, 180, 6, 3, 40, 5000)
        val it = Item(id = "a", mediaSources = listOf(SourceStub("F1")), trickplay = mapOf("f1" to mapOf("160" to i, "320" to i, "1280" to i)))
        val g = TrickGrid.of(it)!!
        assertEquals(320, g.width)
        assertEquals(TrickGrid.Spot(0, 0, 0), g.spot(4.9))
        assertEquals(TrickGrid.Spot(0, 1, 1), g.spot(37.0))
        assertEquals(TrickGrid.Spot(1, 0, 0), g.spot(90.0))
        assertEquals(TrickGrid.Spot(2, 3, 0), g.spot(9999.0)) // the last there is
        assertEquals(TrickGrid.Spot(0, 0, 0), g.spot(-3.0))
        assertNull(TrickGrid.of(it, "other"))
        assertNull(TrickGrid.of(it.copy(trickplay = mapOf("f1" to mapOf("320" to i.copy(interval = 0))))))
    }

    @Test fun segments() {
        val l = parseSegments(parseJson("""{"Items":[{"Type":"Intro","StartTicks":100000000,"EndTicks":250000000},{"Type":1,"StartTicks":0,"EndTicks":90000000},{"Type":"Recap","StartTicks":0,"EndTicks":20000000}]}""".toByteArray()))
        assertEquals(listOf(VSegment("Intro", 10.0, 25.0), VSegment("Outro", 0.0, 9.0)), l)
        assertTrue(parseSegments(null).isEmpty())
    }

    @Test fun gate() {
        val g = GateInfo.of(parseJson("""{"Status":3,"Progress":0.25,"Quality":"720p","Gate":{"Open":false,"HeaderTail":true,"Fraction":false,"Speed":false,"Progress":0.5}}""".toByteArray()))
        assertEquals("Streaming", g.status); assertTrue(g.hasGate)
        assertEquals(9 + 3 + 15 + 31.5, gateSteps(g, 0).pct, 0.001)
        assertEquals("Downloading… 25.0% of the file", gateMessage(g, 0))
        assertEquals(95.0, gateSteps(g.copy(open = true), 0).pct, 0.001)
        assertEquals(100.0, gateSteps(null, 2).pct, 0.0)
        assertEquals("Finding a release…", gateMessage(GateInfo("Requested"), 0))
        assertEquals("About 1 min 20 s until it can start", gateEta(listOf(0L to 0.0, 5000L to 10.0, 10_000L to 20.0).map { it.first * 2 to it.second }, 20.0, false))
        assertEquals("", gateEta(listOf(0L to 0.0), 20.0, false))
    }

    @Test fun times() {
        assertEquals("0:00", filmTime(Double.NaN)); assertEquals("1:05", filmTime(64.6)); assertEquals("2:00:09", filmTime(7209.0))
        assertEquals("1x", speedText(1f)); assertEquals("1.25x", speedText(1.25f))
    }

    @Test fun onDemand() {
        assertEquals("42", onDemandFile("http://h/OnDemand/Stream/42/film.mp4"))
        assertNull(onDemandFile("http://h/OnDemand/Stream/42/film.avi")); assertNull(onDemandFile("/media/film.mp4")); assertNull(onDemandFile(null))
    }

    @Suppress("UNCHECKED_CAST")
    @Test fun profile() {
        val can = PhoneCan(listOf(VideoCan("h264", listOf("high", "main"), 52, 3840, 3840), VideoCan("hevc", listOf("main", "main 10"), 153, 3840, 3840), VideoCan("vp9")), listOf("aac", "opus", "eac3"))
        fun list(p: Map<String, Any?>, k: String) = p[k] as List<Map<String, Any?>>
        val p = phoneProfile(can, 20_000_000, burn = false)
        assertEquals(20_000_000, p["MaxStreamingBitrate"])
        assertEquals("h264,hevc,vp9", list(p, "DirectPlayProfiles")[0]["VideoCodec"])
        assertEquals("aac,eac3", list(p, "TranscodingProfiles")[0]["AudioCodec"])
        assertTrue(list(p, "SubtitleProfiles").none { it["Method"] == "Encode" })
        assertTrue(list(phoneProfile(can, 1, burn = true), "SubtitleProfiles").any { it["Format"] == "pgssub" && it["Method"] == "Encode" })
        val hevc = list(p, "CodecProfiles").first { it["Codec"] == "hevc" }["Conditions"] as List<Map<String, Any?>>
        assertTrue(hevc.any { it["Property"] == "VideoLevel" && it["Value"] == "153" }); assertTrue(hevc.any { it["Value"] == "DOVI" })
        val again = phoneProfile(can, 1, burn = false, convert = 2)
        assertTrue(list(again, "DirectPlayProfiles").isEmpty()); assertEquals("h264", list(again, "TranscodingProfiles")[0]["VideoCodec"])
        assertEquals(52, avcLevel(0x10000)); assertEquals(41, avcLevel(0x1000)); assertEquals(153, hevcLevel(0x10000)); assertEquals(153, hevcLevel(0x20000))
        toJson(p).toString() // it can be written as JSON
    }
}
