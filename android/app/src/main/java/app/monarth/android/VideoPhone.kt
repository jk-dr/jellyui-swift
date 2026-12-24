package app.monarth.android

import android.media.MediaCodecInfo.CodecProfileLevel as P
import android.media.MediaCodecInfo
import android.media.MediaCodecList

/** What this phone really decodes, read once from Android's own list of decoders. */
object VideoPhone {
    val can: PhoneCan by lazy { runCatching { read() }.getOrElse { PhoneCan(listOf(VideoCan("h264", listOf("high", "main", "baseline", "constrained baseline"), 41, 1920, 1088)), listOf("aac", "mp3")) } }

    private fun read(): PhoneCan {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder }
        fun of(mime: String) = list.filter { c -> c.supportedTypes.any { it.equals(mime, true) } }
        val video = ArrayList<VideoCan>()
        fun add(codec: String, mime: String, make: (Set<Int>, Int) -> Pair<List<String>, Int>) {
            val all = of(mime)
            // a chip's decoder says what really plays; one in software claims sizes it is too slow for
            val hard = all.filter { it.isHardwareAccelerated }
            val use = hard.ifEmpty { all }
            val caps = use.mapNotNull { c: MediaCodecInfo -> runCatching { c.getCapabilitiesForType(mime) }.getOrNull() }
            val size = caps.mapNotNull { it.videoCapabilities }
            if (size.isEmpty()) return
            val pl = caps.flatMap { it.profileLevels.toList() }
            val (profiles, level) = make(pl.map { it.profile }.toSet(), pl.maxOfOrNull { it.level } ?: 0)
            // (the long side: a decoder that takes 3840 x 2160 may give its sides the other way round)
            val w = size.maxOf { maxOf(it.supportedWidths.upper, it.supportedHeights.upper) }
            video += VideoCan(codec, profiles, level, if (hard.isEmpty()) minOf(w, 1920) else w, if (hard.isEmpty()) minOf(w, 1920) else w)
        }
        add("h264", "video/avc") { p, l -> listOf("high", "main", "baseline", "constrained baseline") + (if (P.AVCProfileHigh10 in p) listOf("high 10") else emptyList()) to if (l == 0) 41 else avcLevel(l) }
        add("hevc", "video/hevc") { p, l -> listOf("main") + (if (p.any { it == P.HEVCProfileMain10 || it == P.HEVCProfileMain10HDR10 || it == P.HEVCProfileMain10HDR10Plus }) listOf("main 10") else emptyList()) to if (l == 0) 120 else hevcLevel(l) }
        add("vp8", "video/x-vnd.on2.vp8") { _, _ -> emptyList<String>() to 0 }
        add("vp9", "video/x-vnd.on2.vp9") { p, _ -> listOf("profile 0") + (if (p.any { it == P.VP9Profile2 || it == P.VP9Profile2HDR || it == P.VP9Profile2HDR10Plus }) listOf("profile 2") else emptyList()) to 0 }
        add("av1", "video/av01") { _, _ -> listOf("main") to 0 }
        add("mpeg2video", "video/mpeg2") { _, _ -> emptyList<String>() to 0 }
        // the player reads these itself, or the phone has a decoder
        val audio = listOf("aac" to "audio/mp4a-latm", "mp3" to "audio/mpeg", "flac" to "audio/flac", "opus" to "audio/opus", "vorbis" to "audio/vorbis", "ac3" to "audio/ac3", "eac3" to "audio/eac3",
            "alac" to "audio/alac", "dts" to "audio/vnd.dts", "truehd" to "audio/true-hd", "mp2" to "audio/mpeg-L2").filter { of(it.second).isNotEmpty() }.map { it.first } + listOf("pcm_s16le", "pcm_s24le")
        val dolby = of("video/dolby-vision").any { c -> runCatching { c.getCapabilitiesForType("video/dolby-vision").profileLevels.any { it.profile == P.DolbyVisionProfileDvheStn } }.getOrDefault(false) }
        return PhoneCan(video, audio, dolby)
    }
}
