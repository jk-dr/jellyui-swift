package app.monarth.android

// What a television (a Chromecast) is asked to play: plain values and rules, no Android in them, so they are tested on the Mac.

data class TvTrack(val id: Long, val url: String, val name: String, val language: String?)

/** `url` carries the sign-in: the television fetches it by itself and can send no headers. */
data class TvItem(val url: String, val type: String, val title: String, val line: String = "", val album: String = "", val picture: String? = null, val seconds: Double = 0.0,
                  val live: Boolean = false, val music: Boolean = false, val tracks: List<TvTrack> = emptyList())

object TvLogic {
    const val HLS = "application/x-mpegURL"
    /** a subtitle's number on the television (kept clear of the numbers the television gives a stream's own tracks) */
    fun track(index: Int): Long = 1000L + index

    /** What every Chromecast plays, told to the server: MP4 with H.264 up to 1080p and AAC or MP3 as it is; anything else as HLS of the
     *  same. Subtitles that are words go along as WebVTT, pictures are drawn into the film. */
    fun profile(maxBitrate: Int, burn: Boolean, convert: Int = 0): Map<String, Any?> {
        fun cond(c: String, p: String, v: String) = mapOf("Condition" to c, "Property" to p, "Value" to v, "IsRequired" to false)
        return mapOf(
            "Name" to "Monarth Chromecast", "MaxStreamingBitrate" to maxBitrate, "MaxStaticBitrate" to maxBitrate,
            "DirectPlayProfiles" to if (convert > 0) emptyList() else listOf(mapOf("Container" to "mp4,m4v", "Type" to "Video", "VideoCodec" to "h264", "AudioCodec" to "aac,mp3")),
            "TranscodingProfiles" to listOf(mapOf("Container" to "ts", "Type" to "Video", "VideoCodec" to "h264", "AudioCodec" to "aac,mp3", "Context" to "Streaming", "Protocol" to "hls",
                "MaxAudioChannels" to "2", "MinSegments" to 1, "BreakOnNonKeyFrames" to false)),
            "ContainerProfiles" to emptyList<Any>(),
            "CodecProfiles" to listOf(
                mapOf("Type" to "Video", "Codec" to "h264", "Conditions" to listOf(cond("EqualsAny", "VideoProfile", "high|main|baseline|constrained baseline"), cond("LessThanEqual", "VideoLevel", "41"),
                    cond("LessThanEqual", "Width", "1920"), cond("LessThanEqual", "Height", "1080"), cond("Equals", "IsInterlaced", "false"))),
                mapOf("Type" to "VideoAudio", "Conditions" to listOf(cond("LessThanEqual", "AudioChannels", "2"))),
            ),
            "SubtitleProfiles" to listOf(mapOf("Format" to "vtt", "Method" to "External")) +
                if (burn) listOf("pgssub", "dvdsub", "dvbsub", "sub", "ass", "ssa").map { mapOf("Format" to it, "Method" to "Encode") } else emptyList(),
        )
    }

    /** the file's own second sound track can't be chosen on the television: the server then sends only that one */
    fun convert(convert: Int, audio: Int): Int = if (audio > -1) maxOf(1, convert) else convert

    /** `address`: a path on the server as an address that carries the sign-in */
    fun film(src: VSource, itemId: String, ms: MSource?, title: String, line: String, picture: String?, seconds: Double, live: Boolean, address: (String) -> String?): TvItem =
        TvItem(src.url, if (src.transcode) HLS else "video/mp4", title, line, picture = picture, seconds = if (live) 0.0 else seconds, live = live,
            tracks = if (ms == null) emptyList() else ms.subs.filter { it.isText != false }.mapNotNull { s ->
                val at = address("/Videos/$itemId/${ms.id}/Subtitles/${s.index}/0/Stream.vtt") ?: return@mapNotNull null
                TvTrack(track(s.index), at, s.displayTitle ?: s.language ?: "Subtitles", s.language)
            })

    /** The song files a Chromecast plays as they are; the server makes an mp3 of any other. */
    const val SONGS = "mp3,aac,m4a|aac,m4b|aac,mp4|aac,flac,wav"
    fun song(it: Item, url: String, picture: String?, online: Boolean): TvItem =
        TvItem(url, if (online) "audio/mp4" else "audio/mpeg", it.title, it.artistLine, it.album ?: "", picture, it.seconds, music = true)

    /** A picture's address for the television: with the sign-in when it is on the person's own server, as it is anywhere else; none for a
     *  file on the phone. */
    fun picture(url: String?, server: String, token: String?): String? {
        if (url == null || !url.startsWith("http")) return null
        if (server.isEmpty() || !url.startsWith("$server/") || token == null || "api_key=" in url) return url
        return url + (if ('?' in url) "&" else "?") + "api_key=" + token
    }
}
