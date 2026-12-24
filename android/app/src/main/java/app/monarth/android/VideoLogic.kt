package app.monarth.android

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// The player's plain logic (no Android in it, so it is tested on the Mac): streams, subtitles, segments, the on-demand gate, what
// the phone can play.

// MARK: - Streams and sources

data class MStream(val index: Int, val type: String, val language: String? = null, val displayTitle: String? = null, val isForced: Boolean = false, val isDefault: Boolean = false,
                   val isText: Boolean? = null, val deliveryUrl: String? = null, val external: Boolean = false)

data class MSource(val id: String, val path: String? = null, val etag: String? = null, val liveStreamId: String? = null, val directPlay: Boolean = false, val directStream: Boolean = false,
                   val transcodingUrl: String? = null, val streams: List<MStream> = emptyList(), val defaultAudio: Int? = null, val defaultSub: Int? = null) {
    val subs: List<MStream> get() = streams.filter { it.type == "Subtitle" }
    val audio: List<MStream> get() = streams.filter { it.type == "Audio" }

    companion object {
        fun of(d: JsonElement?): MSource? {
            val id = d["Id"].str ?: return null
            return MSource(id, d["Path"].str, d["ETag"].str, d["LiveStreamId"].str, d["SupportsDirectPlay"].bool ?: false, d["SupportsDirectStream"].bool ?: false, d["TranscodingUrl"].str,
                d["MediaStreams"].list.map { s ->
                    MStream(s["Index"].int ?: 0, s["Type"].str ?: "", s["Language"].str, s["DisplayTitle"].str, s["IsForced"].bool ?: false, s["IsDefault"].bool ?: false,
                        s["IsTextSubtitleStream"].bool, s["DeliveryUrl"].str, s["IsExternal"].bool ?: false)
                }, d["DefaultAudioStreamIndex"].int, d["DefaultSubtitleStreamIndex"].int)
        }
    }
}

/** What the person's subtitle settings would choose for this file (Jellyfin's own rules). Returns a stream index, or -1. */
fun pickDefaultSub(subs: List<MStream>, audio: List<MStream>, defAudio: Int?, defSub: Int?, mode: String = Settings.subMode, language: String = Settings.subLang): Int {
    if (subs.isEmpty() || mode == "none") return -1
    val aud = audio.firstOrNull { it.index == defAudio } ?: audio.firstOrNull()
    val audLang = (aud?.language ?: "").lowercase()
    val lang = language.lowercase()
    fun inLang(x: MStream) = lang.isEmpty() || (x.language ?: "").lowercase() == lang
    return when (mode) {
        "default" -> if ((defSub ?: -1) > -1) defSub!! else subs.firstOrNull { it.isForced && inLang(it) }?.index ?: -1
        "smart" -> if (lang.isNotEmpty() && audLang.isNotEmpty() && audLang != lang) subs.firstOrNull { inLang(it) && !it.isForced }?.index ?: -1 else -1
        "forced" -> (subs.firstOrNull { it.isForced && inLang(it) } ?: subs.firstOrNull { it.isForced })?.index ?: -1
        "always" -> (subs.firstOrNull { inLang(it) && !it.isForced } ?: subs.firstOrNull { !it.isForced } ?: subs[0]).index
        else -> -1
    }
}

fun defaultBurnIndex(ms: MSource, mode: String = Settings.subMode, language: String = Settings.subLang): Int {
    val i = pickDefaultSub(ms.subs, ms.audio, ms.defaultAudio, ms.defaultSub, mode, language)
    return if (ms.subs.firstOrNull { it.index == i }?.isText == false) i else -1
}

/** which of the file's own sound tracks (counted from 0, in the file's order) a stream index is; null when it isn't in the file */
fun audioPlace(ms: MSource, index: Int): Int? = ms.audio.filter { !it.external }.sortedBy { it.index }.indexOfFirst { it.index == index }.takeIf { it >= 0 }

/** the number in an on-demand file's address, when the file is one the player opens as it is (still downloading, played from the gated stream) */
fun onDemandFile(path: String?): String? {
    val n = Regex("/OnDemand/Stream/(\\d+)").find(path ?: return null)?.groupValues?.get(1) ?: return null
    return n.takeIf { Regex("\\.(mp4|m4v|mov)(\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(path) }
}

// MARK: - Subtitles (WebVTT)

data class VCue(val start: Double, val end: Double, val text: String)

object VTT {
    fun time(s: String): Double? {
        val p = s.trim().replace(',', '.').split(':')
        if (p.size !in 2..3) return null
        val n = p.map { it.toDoubleOrNull() ?: return null }
        return if (n.size == 3) n[0] * 3600 + n[1] * 60 + n[2] else n[0] * 60 + n[1]
    }

    private val inner = Regex("<(?:\\d{1,2}:)?\\d{1,2}:\\d{2}[.,]\\d{3}>")
    private val tag = Regex("</?[a-zA-Z][^>]*>")
    private val place = Regex("\\{\\\\an?\\d\\}")
    private val names = listOf("&lt;" to "<", "&gt;" to ">", "&nbsp;" to " ", "&quot;" to "\"", "&#39;" to "'", "&lrm;" to "", "&rlm;" to "", "&amp;" to "&")
    fun clean(t: String): String {
        var s = t.replace(inner, "").replace(tag, "").replace(place, "")
        for ((k, v) in names) s = s.replace(k, v)
        return s.trim()
    }

    fun parse(src: String): List<VCue> {
        val out = ArrayList<VCue>()
        for (block in src.replace("\uFEFF", "").replace("\r\n", "\n").replace('\r', '\n').split("\n\n")) {
            val lines = block.split("\n")
            val i = lines.indexOfFirst { "-->" in it }
            if (i < 0) continue
            val parts = lines[i].split("-->")
            if (parts.size != 2) continue
            val a = time(parts[0]) ?: continue
            val b = time(parts[1].trim().split(' ', '\t').first()) ?: continue
            if (b <= a) continue
            val body = clean(lines.drop(i + 1).joinToString("\n"))
            if (body.isNotEmpty()) out += VCue(a, b, body)
        }
        return out.sortedBy { it.start }
    }

    /** the lines on screen at `t` */
    fun at(cues: List<VCue>, t: Double): List<VCue> {
        var lo = 0; var hi = cues.size - 1; var idx = -1
        while (lo <= hi) { val mid = (lo + hi) / 2; if (cues[mid].start <= t) { idx = mid; lo = mid + 1 } else hi = mid - 1 }
        return (maxOf(0, idx - 5)..idx).map { cues[it] }.filter { it.end > t }
    }
}

// MARK: - Intro, recap, credits

data class VSegment(val type: String, val start: Double, val end: Double)

fun parseSegments(j: JsonElement?): List<VSegment> {
    val names = listOf("Unknown", "Outro", "Intro", "Recap", "Preview", "Commercial")
    return (j["Items"] ?: j["items"] ?: j).list.mapNotNull { x ->
        val t = x["Type"] ?: x["type"]
        val type = t.int?.let { names.getOrElse(it) { "Unknown" } } ?: t.str ?: "Unknown"
        val s = (x["StartTicks"] ?: x["startTicks"]).num ?: return@mapNotNull null
        val e = (x["EndTicks"] ?: x["endTicks"]).num ?: return@mapNotNull null
        VSegment(type, s / 1e7, e / 1e7).takeIf { it.end - it.start > 3 }
    }
}

// MARK: - The on-demand gate

data class GateInfo(val status: String = "", val progress: Double? = null, val quality: String? = null, val open: Boolean = false, val headerTail: Boolean = false, val fraction: Boolean = false,
                    val speed: Boolean = false, val gateProgress: Double = 0.0, val hasGate: Boolean = false) {
    companion object {
        fun of(r: JsonElement?): GateInfo {
            val g = r.low("gate") as? JsonObject
            return GateInfo(gateStatus(r.low("status")), r.low("progress").num, r.low("quality").str, g.low("open").bool ?: false, g.low("headerTail").bool ?: false, g.low("fraction").bool ?: false,
                g.low("speed").bool ?: false, g.low("progress").num ?: 0.0, g != null)
        }
    }
}

/** a key whichever way its first letter is written */
fun JsonElement?.low(k: String): JsonElement? = this[k] ?: this[k.replaceFirstChar { it.uppercaseChar() }]

private val STATUS_NAMES = listOf("Requested", "Grabbing", "Preparing", "Streaming", "Downloading", "InLibrary", "Failed", "Cancelled")
fun gateStatus(v: JsonElement?): String = v.int?.let { STATUS_NAMES.getOrNull(it) } ?: v.str ?: ""

val STATUS_TEXT: Map<String, String> = mapOf(
    "Requested" to "Finding a release…", "Grabbing" to "Sending it to the downloader…", "Preparing" to "Starting the download…",
    "Streaming" to "Downloading…", "Downloading" to "Downloading…", "InLibrary" to "Download complete", "Failed" to "The download failed", "Cancelled" to "The download was cancelled",
)

class GateRow(val label: String, val ok: Boolean, val extra: String = "")
class GateSteps(val rows: List<GateRow>, val pct: Double)

/** The web's checklist and its share of the ring: found 9, started 3, fast enough 5, start and end 15, first chunk 63, client 5.
 *  `client`: 0 waiting on the server, 1 opening the stream here, 2 the picture has started. */
fun gateSteps(g: GateInfo?, client: Int): GateSteps {
    val has = g?.hasGate ?: false
    val found = has || ((g?.status ?: "") != "" && g?.status != "Requested")
    val part = (g?.gateProgress ?: 0.0).coerceIn(0.0, 1.0)
    val rows = listOf(
        GateRow("Finding a release", found), GateRow("Starting the download", has), GateRow("Download fast enough to play", g?.speed ?: false),
        GateRow("Start and end of the file", g?.headerTail ?: false), GateRow("First chunk buffered", g?.fraction ?: false, if (has) "${(part * 100).roundToInt()}%" else ""),
        GateRow("Begin streaming on client", client == 2),
    )
    var pct = 0.0
    if (found) pct += 9
    if (has) pct += 3
    if (g?.speed == true) pct += 5
    if (g?.headerTail == true) pct += 15
    if (has) pct += 63 * if (g?.fraction == true) 1.0 else part
    if (g?.open == true) pct = maxOf(pct, 95.0)
    if (client == 2) pct = 100.0
    return GateSteps(rows, pct)
}

fun gateMessage(g: GateInfo?, client: Int): String {
    if (client == 2) return "Streaming"
    if (client == 1) return "Starting…"
    if (g == null || !g.hasGate) return STATUS_TEXT[g?.status ?: ""] ?: "Getting things ready…"
    if (g.open) return "Ready"
    if (!g.headerTail) return "Fetching the start and the end of the file…"
    if (!g.fraction) return (STATUS_TEXT[g.status] ?: "Downloading…") + (g.progress?.let { " %.1f%% of the file".format(Locale.US, it * 100) } ?: "")
    return "Buffered. Waiting for the download speed to be enough to play without pausing…"
}

/** the web's estimate: how fast the ring moved over the last 20 s (`eta`: when, in ms, and how far) */
fun gateEta(eta: List<Pair<Long, Double>>, pct: Double, open: Boolean): String {
    if (open || pct >= 100 || eta.size < 3) return ""
    val a = eta.first(); val b = eta.last()
    val dt = (b.first - a.first) / 1000.0; val dp = b.second - a.second
    if (dt < 4 || dp <= 0) return ""
    val sec = maxOf(1, ((100 - b.second) / (dp / dt)).roundToInt())
    if (sec > 3600) return "Estimating…"
    return "About " + (if (sec >= 60) "${sec / 60} min" + (if (sec % 60 > 0) " ${sec % 60} s" else "") else "$sec s") + " until it can start"
}

// MARK: - Times

fun filmTime(sec: Double): String {
    if (sec.isNaN() || sec.isInfinite()) return "0:00"
    val s = minOf(sec, 1e9).roundToLong().coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(Locale.US, s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(Locale.US, s / 60, s % 60)
}
fun speedText(s: Float): String = (if (s % 1f == 0f) "${s.toInt()}" else "$s") + "x"

// MARK: - Scrubbing pictures (Jellyfin's Trickplay): where a still is

/** One size of a title's sheets of stills. */
class TrickGrid(val source: String, val width: Int, private val info: TrickInfo) {
    val w = info.width!!; val h = info.height!!
    data class Spot(val sheet: Int, val col: Int, val row: Int)
    fun spot(sec: Double): Spot {
        val across = info.tileWidth!!; val per = across * info.tileHeight!!
        val n = ((sec * 1000).toLong() / info.interval!!).coerceIn(0, info.thumbnailCount!! - 1L).toInt()
        return Spot(n / per, n % per % across, n % per / across)
    }

    companion object {
        /** `playing`: the file that plays, once known (a title can have several, each with its own pictures or none) */
        fun of(it: Item, playing: String? = null): TrickGrid? {
            val src = playing ?: it.mediaSources?.firstOrNull()?.id ?: it.trickplay?.keys?.firstOrNull() ?: return null
            // (the reader made the keys' first letters small, and an id is one of the keys)
            val sizes = it.trickplay?.entries?.firstOrNull { e -> e.key.equals(src, true) }?.value ?: return null
            val best = sizes.entries.mapNotNull { (k, v) -> k.toIntOrNull()?.let { n -> n to v } }.minByOrNull { abs(it.first - 320) } ?: return null
            val i = best.second
            if (listOf(i.interval, i.tileWidth, i.tileHeight, i.thumbnailCount, i.width, i.height).any { (it ?: 0) <= 0 }) return null
            return TrickGrid(src, best.first, i)
        }
    }
}

// MARK: - What this phone can play, told to the server

/** One picture format the phone decodes. `profiles` and `level` are in the server's own words and numbers (level 0: not limited). */
data class VideoCan(val codec: String, val profiles: List<String> = emptyList(), val level: Int = 0, val maxWidth: Int = 0, val maxHeight: Int = 0)
data class PhoneCan(val video: List<VideoCan>, val audio: List<String>, /** pictures in Dolby's own colours (its profile 5), which look wrong on a phone without its decoder */ val dolby: Boolean = false)

/** The profile the server decides by: as the file is, repackaged (only the sound converted), or converted to HLS.
 *  `convert`: 1, this file did not play as it is, so it has to be repackaged; 2, that did not play either: everything is converted. */
fun phoneProfile(can: PhoneCan, maxBitrate: Int, burn: Boolean, convert: Int = 0): Map<String, Any?> {
    fun cond(c: String, p: String, v: Any) = mapOf("Condition" to c, "Property" to p, "Value" to v.toString(), "IsRequired" to false)
    val codecs = can.video.map { it.codec }
    val web = codecs.filter { it in listOf("vp8", "vp9", "av1") }
    val direct = buildList {
        val sound = can.audio.joinToString(",")
        add(mapOf("Container" to "mp4,m4v,mov,mkv,ts,mpegts", "Type" to "Video", "VideoCodec" to codecs.joinToString(","), "AudioCodec" to sound))
        if (web.isNotEmpty()) add(mapOf("Container" to "webm", "Type" to "Video", "VideoCodec" to web.joinToString(","), "AudioCodec" to can.audio.filter { it == "opus" || it == "vorbis" }.joinToString(",")))
    }
    // the first is what the server converts to; the others it may pass through as they are
    val hlsVideo = listOf("h264", "hevc", "av1").filter { it == "h264" || it in codecs && convert < 2 }
    val hlsAudio = listOf("aac", "mp3", "ac3", "eac3").filter { it == "aac" || it in can.audio && convert < 2 }
    return mapOf(
        "Name" to "Monarth Android", "MaxStreamingBitrate" to maxBitrate, "MaxStaticBitrate" to maxBitrate,
        "DirectPlayProfiles" to if (convert > 0) emptyList() else direct,
        "TranscodingProfiles" to listOf(mapOf("Container" to "mp4", "Type" to "Video", "AudioCodec" to hlsAudio.joinToString(","), "VideoCodec" to hlsVideo.joinToString(","), "Context" to "Streaming",
            "Protocol" to "hls", "MaxAudioChannels" to "6", "MinSegments" to 2, "BreakOnNonKeyFrames" to true)),
        "ContainerProfiles" to emptyList<Any>(),
        "CodecProfiles" to can.video.map { v ->
            mapOf("Type" to "Video", "Codec" to v.codec, "Conditions" to buildList {
                if (v.profiles.isNotEmpty()) add(cond("EqualsAny", "VideoProfile", v.profiles.joinToString("|")))
                if (v.level > 0) add(cond("LessThanEqual", "VideoLevel", v.level))
                if (v.maxWidth > 0) add(cond("LessThanEqual", "Width", v.maxWidth))
                if (v.maxHeight > 0) add(cond("LessThanEqual", "Height", v.maxHeight))
                if (v.codec == "h264" || v.codec == "hevc") add(cond("Equals", "IsInterlaced", "false"))
                if (v.codec == "hevc" && !can.dolby) add(cond("NotEquals", "VideoRangeType", "DOVI"))
            })
        },
        "SubtitleProfiles" to listOf(mapOf("Format" to "vtt", "Method" to "External"), mapOf("Format" to "srt", "Method" to "External")) +
            if (burn) listOf("pgssub", "dvdsub", "dvbsub", "sub", "ass", "ssa").map { mapOf("Format" to it, "Method" to "Encode") } else emptyList(),
    )
}

/** Android gives a level as one bit of a number; the server as 41 for 4.1 (H.264) or 30 times the level (HEVC). */
private val AVC_LEVELS = intArrayOf(10, 10, 11, 12, 13, 20, 21, 22, 30, 31, 32, 40, 41, 42, 50, 51, 52, 60, 61, 62)
private val HEVC_LEVELS = intArrayOf(30, 60, 63, 90, 93, 120, 123, 150, 153, 156, 180, 183, 186)
fun avcLevel(bit: Int): Int = AVC_LEVELS.getOrElse(Integer.numberOfTrailingZeros(bit)) { 62 }
/** (each HEVC level has two bits, for its two tiers) */
fun hevcLevel(bit: Int): Int = HEVC_LEVELS.getOrElse(Integer.numberOfTrailingZeros(bit) / 2) { 186 }
