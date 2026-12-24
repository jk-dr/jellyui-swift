package app.monarth.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit

/** the address of what plays; `transcode`: the server's converted stream (HLS). `key` goes up with every opening. */
data class VSource(val url: String, val transcode: Boolean, val key: Int)

/** What an error says to the person. */
fun videoError(e: Throwable): String = when (e) { is ApiError -> e.message; is IOException -> "The server can’t be reached"; else -> e.message ?: "Playback error" }

/** Subtitles can take the server minutes to pull out of a big file, and a converted stream is slow to begin: these wait longer. */
val slowClient: OkHttpClient by lazy { Api.client.newBuilder().readTimeout(90, TimeUnit.SECONDS).build() }

// MARK: - The playback session (what the web's playback.ts did): what plays, from where, and what the server is told

class VideoModel(var request: PlayRequest) {
    enum class Phase { loading, gate, ready, error }

    var phase by mutableStateOf(Phase.loading)
    var message by mutableStateOf("Loading…")
    var error by mutableStateOf("")
    var title by mutableStateOf("")
    var epLabel by mutableStateOf("")
    var poster by mutableStateOf<String?>(null)
    var isLive by mutableStateOf(false)
    var isEpisode by mutableStateOf(false)
    var tmdb by mutableStateOf("")
    var itemId by mutableStateOf("")
    var startSec = 0.0
    var duration by mutableDoubleStateOf(0.0)
    var source by mutableStateOf<VSource?>(null)
    var ms by mutableStateOf<MSource?>(null)
    var playSession = ""
    var prevId by mutableStateOf<String?>(null)
    var nextId by mutableStateOf<String?>(null)
    var favourite by mutableStateOf(false)
    /** the show's episodes, in order (only the ones on the phone when a download plays) */
    var eps by mutableStateOf<List<VEp>>(emptyList())
    val next: VEp? get() = nextId?.let { n -> eps.firstOrNull { it.id == n } }
    var chapters by mutableStateOf<List<VChapter>>(emptyList())
    var cast by mutableStateOf<List<VCast>>(emptyList())
    private var trick by mutableStateOf<TrickSheets?>(null)
    /** the item the pictures were read from, kept to pick again once the file that plays is known */
    private var trickItem: Item? = null
    /** the title already being asked about again */
    private var trickAsked = ""
    /** pictures the phone takes from the file itself, for one the server has made none for */
    private var frames by mutableStateOf<FrameStills?>(null)
    val stills: StillSource? get() = trick ?: frames
    /** titles like this one (null: not asked for yet) */
    var similar by mutableStateOf<List<Item>?>(null)
    private var similarTo = ""
    var gate by mutableStateOf<GateInfo?>(null)
    /** the stream waited on the server's first chunk: its checklist stays up until the picture starts (the web's) */
    var hadGate by mutableStateOf(false)
    /** the picture has started playing (the checklist's last step, "Begin streaming on client") */
    var clientStarted by mutableStateOf(false)
    var elapsed by mutableIntStateOf(0)
    var busy by mutableStateOf(false)
    var downloaded by mutableDoubleStateOf(0.0)
    var subIndex by mutableIntStateOf(-1)
    var audioIndex by mutableIntStateOf(-1)
    var maxBitrate by mutableIntStateOf(Settings.videoBitrate)
    /** playing a film or episode saved on the phone (no stream; the place watched is kept on the phone too) */
    var local by mutableStateOf<DLItem?>(null)
    /** the stream is for a television (Chromecast), which plays less than the phone and takes nothing from the phone's own files */
    var tv = Television.on
    /** how far this file has had to be converted because it did not play as it is (phoneProfile) */
    var convert = 0

    private var gone = false
    private var skipGate = false
    private var keyN = 0
    private var busyAskedAt = 0L
    /** the episode the user last asked for and that has not opened yet (null once it has) */
    var pendingId: String? = null

    /** the player's own work; ends when it closes */
    val scope = CoroutineScope(App.scope.coroutineContext + SupervisorJob(App.scope.coroutineContext[Job]))
    private val tasks = mutableListOf<Job>()

    fun dispose() { gone = true; scope.cancel(); frames?.close() }
    fun playAnyway() { skipGate = true }

    /** The server makes a title's pictures when it starts playing, if it has none yet (seconds for an episode, about a minute for a
     *  film): it is asked again three times, then left alone. */
    private fun awaitTrick() {
        val id = itemId
        if (trick != null || isLive || id.isEmpty() || trickAsked == id) return
        trickAsked = id
        tasks += scope.launch {
            for (wait in listOf(30, 30, 60)) {
                delay(wait * 1000L)
                if (gone || itemId != id || trick != null) return@launch
                val it = attempt { Api.get<ItemsResult>("/Items", mapOf("userId" to Api.uid, "Ids" to id, "Fields" to "Trickplay"), quiet = true) }?.items?.firstOrNull() ?: continue
                if (itemId != id) return@launch
                val g = TrickGrid.of(it, ms?.id) ?: continue
                trickItem = it; trick = TrickSheets(it.id, g)
                return@launch
            }
        }
    }

    suspend fun loadSimilar() {
        if (similar != null || similarTo.isEmpty()) return
        val id = similarTo
        val r = attempt { Api.get<ItemsResult>("/Items/$id/Similar", mapOf("userId" to Api.uid, "limit" to 20)) }
        if (id == similarTo) similar = r?.items?.filter { it.type == "Movie" || it.type == "Series" } ?: emptyList()
    }

    /** Opens another episode in the same player (next / previous / auto-play). */
    suspend fun switchTo(id: String) {
        tasks.forEach { it.cancel() }; tasks.clear()
        pendingId = id
        request = PlayRequest(id)
        source = null; ms = null; subIndex = -1; audioIndex = -1; downloaded = 0.0; convert = 0
        prevId = null; nextId = null; gate = null; error = ""
        chapters = emptyList(); cast = emptyList(); trick = null; trickItem = null; trickAsked = ""; frames?.close(); frames = null; similar = null
        maxBitrate = Settings.videoBitrate // the network may have changed since the last one
        phase = Phase.loading; message = "Opening the stream…"
        try { startItem(id); if (request.itemId == id) pendingId = null } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (request.itemId != id) return // an episode the person has already moved on from
            phase = Phase.error; error = videoError(e)
        }
    }

    suspend fun start() {
        val t0 = System.currentTimeMillis()
        val tick = scope.launch { while (true) { delay(1000); elapsed = ((System.currentTimeMillis() - t0) / 1000).toInt() } }
        try {
            val id = request.itemId; val t = request.tmdb
            if (id != null) startItem(id) else if (t != null) startTmdb(t) else throw ApiError(0, "Nothing to play")
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            phase = Phase.error; error = videoError(e)
        } finally { tick.cancel() }
    }

    // MARK: an item in the library

    /** a later switch to another episode has replaced this one: its answers are dropped */
    private fun stale(id: String): Boolean = request.itemId?.let { it != id } ?: false

    private suspend fun startItem(id: String) {
        if (!tv) VideoDownloads.find(id)?.takeIf { d -> d.file?.let { File(VideoDownloads.dir, it).exists() } == true }?.let { startLocal(it); return }
        local = null
        var it = Api.item(id)
        if (stale(id)) return
        if (it.type == "TvChannel") attempt { Api.get<Item>("/LiveTv/Channels/${it.id}", mapOf("userId" to Api.uid)) }?.let { ch -> it = it.copy(currentProgram = ch.currentProgram) }
        fromItem(it)
        val tm = if (isEpisode || isLive) "" else it.providerIds?.get("tmdb") ?: ""
        tmdb = tm
        if (tm.isNotEmpty()) Plugin.onDemandStatus(tm)?.let { r ->
            val g = GateInfo.of(r)
            if (g.hasGate && !g.open && g.status != "InLibrary") {
                phase = Phase.gate; hadGate = true
                gate = g
                waitForGate(tm)
            }
        }
        if (gone || stale(id)) return
        phase = Phase.loading; message = "Opening the stream…"
        open(it.id, startSec, auto = !isLive)
        if (tm.isNotEmpty()) pollDownloaded(tm)
    }

    /** A download: played from the file on the phone, so it opens with no connection. */
    private suspend fun startLocal(dl: DLItem) {
        local = dl
        itemId = dl.id; isLive = false; isEpisode = dl.isEpisode
        title = if (dl.isEpisode) dl.seriesName ?: dl.title else dl.title
        epLabel = if (dl.isEpisode) "Season ${dl.season ?: "?"} · Episode ${dl.episode ?: "?"} - ${dl.title}" else ""
        poster = keptPic(dl.seriesPoster ?: dl.poster)
        duration = dl.runtime
        // where it was left: the phone's own place when it has not been sent yet, otherwise the server's (another device may have
        // moved it on); a server that takes longer than two seconds is not waited for
        var pos = if (dl.watched) 0.0 else dl.position
        if (!dl.needsSync && Net.online) withTimeoutOrNull(2000) { attempt { Api.item(dl.id) } }?.let { it ->
            it.userData?.let { ud ->
                pos = if (ud.played == true) 0.0 else (ud.playbackPositionTicks ?: 0) / 1e7
                favourite = it.isFavourite
                if (!stale(dl.id)) extras(it)
            }
        }
        if (stale(dl.id) || gone) return
        startSec = if (duration > 0 && pos / duration > 0.95) 0.0 else pos
        val show = if (dl.isEpisode) VideoDownloads.items.values.filter { it.done && it.seriesId == dl.seriesId }.sortedWith(compareBy({ it.season ?: 0 }, { it.episode ?: 0 })) else emptyList()
        val i = show.indexOfFirst { it.id == dl.id }
        prevId = show.getOrNull(i - 1)?.id; nextId = if (i < 0) null else show.getOrNull(i + 1)?.id
        eps = show.map { VEp.of(it) }
        openLocal(dl, startSec)
    }

    private fun openLocal(dl: DLItem, start: Double) {
        val f = File(VideoDownloads.dir, dl.file ?: return)
        // the saved text subtitles stand in for the file's own, read from the phone by the same subtitle drawing
        ms = MSource(dl.id, streams = dl.subs.map { s -> MStream(s.index, "Subtitle", s.language, s.title, s.forced, s.isDefault, true, "file://" + File(VideoDownloads.dir, s.file).path) })
        playSession = ""
        startSec = start
        keyN += 1
        source = VSource("file://" + f.path, false, keyN)
        frames?.close(); frames = FrameStills(f.path)
        subIndex = -1; audioIndex = -1
        phase = Phase.ready
    }

    private fun extras(it: Item) {
        // a single chapter is only the start of the file
        val ch = (it.chapters ?: emptyList()).mapIndexed { i, c -> VChapter((c.startPositionTicks ?: 0) / 1e7, c.name ?: "Chapter ${i + 1}") }
        chapters = if (ch.size > 1) ch else emptyList()
        cast = (it.people ?: emptyList()).filter { p -> p.type == "Actor" || p.type == "GuestStar" }.take(30).map { p ->
            VCast(p.name ?: "", p.role, p.primaryImageTag?.let { t -> Api.url("/Items/${p.id}/Images/Primary", mapOf("maxHeight" to 240, "quality" to 85, "tag" to t)) })
        }
        trickItem = it; trick = TrickGrid.of(it)?.let { g -> TrickSheets(it.id, g) }
        similarTo = if (it.type == "TvChannel") "" else it.seriesId ?: it.id
    }

    private fun fromItem(it: Item) {
        extras(it)
        val pos = it.userData?.playbackPositionTicks ?: 0
        poster = Pic.poster(it, 700)
        if (it.type == "TvChannel") {
            val cp = it.currentProgram
            fun at(s: String?) = s?.let { x -> runCatching { OffsetDateTime.parse(x) }.getOrNull() }
            val st = at(cp?.startDate); val en = at(cp?.endDate)
            itemId = it.id; title = it.title
            epLabel = "Live" + (cp?.name?.let { n -> " - $n" } ?: "")
            isLive = true; isEpisode = false
            duration = if (st != null && en != null) Duration.between(st, en).seconds.toDouble() else 0.0
            startSec = 0.0; favourite = it.isFavourite
            return
        }
        val ep = it.type == "Episode"
        val total = it.runTimeTicks ?: 0
        startSec = if (request.itemId == null || pos == 0L || (total > 0 && pos.toDouble() / total > 0.95)) 0.0 else pos / 1e7
        itemId = it.id; isLive = false; isEpisode = ep
        duration = total / 1e7
        title = if (ep) it.seriesName ?: it.title else it.title
        epLabel = if (ep) "Season ${it.parentIndexNumber ?: "?"} · Episode ${it.indexNumber ?: "?"} - ${it.title}" else ""
        favourite = it.isFavourite
        val sid = it.seriesId
        // (a lookup cancelled by a switch to another episode does not write its neighbours onto this one)
        if (ep && sid != null) tasks += scope.launch {
            val list = attempt { Api.get<ItemsResult>("/Shows/$sid/Episodes", mapOf("userId" to Api.uid)) }?.items ?: return@launch
            eps = list.map { e -> VEp.of(e) }
            val i = list.indexOfFirst { e -> e.id == it.id }
            if (i >= 0) { prevId = list.getOrNull(i - 1)?.id; nextId = list.getOrNull(i + 1)?.id }
        }
    }

    // MARK: an on-demand film that is not in the library yet

    private suspend fun startTmdb(t: String) {
        val td = Plugin.title("movie", t)
        td.jellyfinId?.let { startItem(it); return }
        if (td.canPlayNow != true) throw ApiError(0, "Your account can request this movie but not play it on demand")
        title = td.title ?: ""
        duration = (td.runtime?.toDoubleOrNull() ?: 0.0) * 60
        tmdb = t
        poster = Pic.tmdb(td.poster, "w500")
        phase = Phase.gate; hadGate = true
        gate = GateInfo("Requested")
        // the plugin only recognises a not-yet-in-library film's id after it has appeared in a search: search first
        attempt { Api.items(mapOf("searchTerm" to td.title, "IncludeItemTypes" to "Movie", "Recursive" to true, "Limit" to 20)) }
        Plugin.onDemandPlay(t)
        pollDownloaded(t)
        waitForGate(t)
        if (gone) return
        phase = Phase.loading; message = "Opening the stream…"
        try {
            open(td.virtualId?.takeIf { it.isNotEmpty() } ?: throw ApiError(404, "x"), 0.0, auto = true)
        } catch (e: ApiError) {
            if (e.status != 404) throw e
            open(viaLibrary(t), 0.0, auto = true)
        }
    }

    private suspend fun viaLibrary(t: String): String {
        repeat(41) {
            Plugin.title("movie", t).jellyfinId?.let { return it }
            message = "Waiting for the library to pick it up…"
            delay(3000)
        }
        throw ApiError(0, "The movie is not in the library yet. Try again in a moment.")
    }

    // MARK: the first-chunk gate

    private suspend fun waitForGate(t: String) {
        var misses = 0
        while (!gone) {
            val r = Plugin.onDemandStatus(t)
            if (r != null) {
                misses = 0
                val g = GateInfo.of(r)
                if (g.status == "Failed" || g.status == "Cancelled") {
                    gate = GateInfo(g.status)
                    throw ApiError(0, STATUS_TEXT[g.status] ?: g.status)
                }
                gate = g
                checkBusy(t)
                if (g.open || g.status == "InLibrary" || skipGate) return
            } else {
                misses += 1
                if (misses >= 800) throw ApiError(404, "Not found")
                gate = GateInfo("Requested")
            }
            delay(1500)
        }
    }

    private fun checkBusy(t: String) {
        val now = System.currentTimeMillis()
        if (now - busyAskedAt <= 9000) return
        busyAskedAt = now
        scope.launch { attempt { parseJson(Api.request("/JellyUI/Busy/$t", quiet = true)) }?.let { busy = (it["others"].int ?: 0) > 0 } }
    }

    private fun pollDownloaded(t: String) {
        tasks += scope.launch {
            while (!gone) {
                val g = GateInfo.of(Plugin.onDemandStatus(t) ?: return@launch)
                g.progress?.let { downloaded = (it * 100).coerceIn(0.0, 100.0) }
                if (g.status == "InLibrary") { downloaded = 100.0; return@launch }
                if (downloaded >= 99.95) return@launch
                delay(3000)
            }
        }
    }

    // MARK: opening a stream

    private suspend fun playbackInfo(id: String, sub: Int, audio: Int, bitrate: Int, convert: Int): JsonElement? {
        var n = 20
        val profile = if (tv) TvLogic.profile(bitrate, sub > -1, convert) else phoneProfile(withContext(Dispatchers.Default) { VideoPhone.can }, bitrate, sub > -1, convert)
        val q = mapOf("userId" to Api.uid, "maxStreamingBitrate" to bitrate, "autoOpenLiveStream" to true, "subtitleStreamIndex" to sub.takeIf { it > -1 }, "audioStreamIndex" to audio.takeIf { it > -1 },
            "enableDirectPlay" to if (convert > 0) false else null, "allowVideoStreamCopy" to if (convert > 1) false else null, "allowAudioStreamCopy" to if (convert > 1) false else null)
        while (true) {
            try { return parseJson(Api.request("/Items/$id/PlaybackInfo", q, "POST", mapOf("DeviceProfile" to profile))) } catch (e: ApiError) {
                if (e.status != 503 || n <= 0 || gone) throw e
                message = "Opening the stream…"
                delay(3000)
                n -= 1
            }
        }
    }

    /** Asks the server how to play `id` and publishes the stream. */
    suspend fun open(id: String, start: Double, sub: Int = subIndex, audio: Int = audioIndex, bitrate: Int = maxBitrate, auto: Boolean = false) {
        // a download has one file: a reopen (reconnect, a subtitle or quality change) starts it again where it was
        if (!tv) local?.let { if (it.id == id) { openLocal(it, start); return } }
        val convert = if (tv) TvLogic.convert(this.convert, audio) else this.convert
        val pi = playbackInfo(id, sub, audio, bitrate, convert)
        if (gone || stale(id)) return
        val found = MSource.of(pi["MediaSources"].list.firstOrNull()) ?: throw ApiError(0, "No playable file found")
        val session = pi["PlaySessionId"].str
        val src = sourceFor(found, session, id, bitrate, convert) ?: throw ApiError(0, "This file can’t be played on this device")
        // a picture subtitle chosen by default is burnt in from the first request
        if (auto && sub == -1) {
            val b = defaultBurnIndex(found)
            if (b > -1) { open(id, start, b, audio, bitrate); return }
        }
        phase = Phase.ready
        // the file that plays may not be the one the pictures were picked for
        if (found.id != ms?.id) trickItem?.takeIf { it.id == id }?.let { trick = TrickGrid.of(it, found.id)?.let { g -> TrickSheets(it.id, g) } }
        ms = found; itemId = id; playSession = session ?: ""
        startSec = start
        keyN += 1
        source = VSource(src.first, src.second, keyN)
        // (not one still being fetched on demand: what a finger reaches for may not be there yet)
        frames?.close(); frames = if (src.second || isLive || "/OnDemand/" in src.first) null else FrameStills(src.first)
        subIndex = sub; audioIndex = audio; maxBitrate = bitrate
        DebugLog.log("video", "open ${if (src.second) "converted" else "direct"} audio $audio sub $sub convert $convert at ${start.toInt()}")
    }

    private fun sourceFor(ms: MSource, session: String?, id: String, bitrate: Int, convert: Int): Pair<String, Boolean>? {
        // an on-demand file is still downloading: play it from the gated stream directly when it is one that opens as it is
        if (convert == 0 && bitrate >= 120_000_000 && (!tv || ms.directPlay)) onDemandFile(ms.path)?.let { n -> Api.keyed("/OnDemand/Stream/$n")?.let { return it to false } }
        ms.transcodingUrl?.let { t -> Api.keyed(t)?.let { return it to true } }
        if (convert == 0 && (ms.directPlay || ms.directStream))
            Api.keyed("/Videos/$id/stream", mapOf("static" to true, "mediaSourceId" to ms.id, "deviceId" to Session.deviceId, "Tag" to ms.etag, "PlaySessionId" to session, "LiveStreamId" to ms.liveStreamId))?.let { return it to false }
        return null
    }

    // MARK: telling the server

    fun reportBody(position: Double, paused: Boolean): Map<String, Any?> = buildMap {
        put("ItemId", itemId); put("PositionTicks", if (position.isNaN() || position.isInfinite()) 0L else (maxOf(0.0, position) * 1e7).toLong()); put("CanSeek", !isLive); put("IsPaused", paused)
        put("PlaySessionId", playSession); put("PlayMethod", if (source?.transcode == true) "Transcode" else "DirectPlay")
        ms?.let { m -> put("MediaSourceId", m.id); m.liveStreamId?.let { put("LiveStreamId", it) } }
    }

    fun report(kind: String, position: Double, paused: Boolean) {
        local?.let { dl ->
            if (position.isNaN() || position.isInfinite()) return
            // kept on the phone first; sent to the server now if it answers, or later from the Downloads page
            val seen = dl.runtime > 0 && position / dl.runtime > 0.92
            VideoDownloads.place(dl.id, if (seen) 0.0 else maxOf(0.0, position), seen || (position <= 30 && (VideoDownloads.items[dl.id] ?: dl).watched))
            if (kind == "Stopped") App.main { VideoDownloads.sync() }
            return
        }
        val path = when (kind) { "Playing" -> "/Sessions/Playing"; "Stopped" -> "/Sessions/Playing/Stopped"; else -> "/Sessions/Playing/Progress" }
        val body = reportBody(position, paused)
        App.main { attempt { Api.request(path, method = "POST", body = body, quiet = true) } }
        if (kind == "Playing") awaitTrick()
    }

    // MARK: subtitles and segments

    /** one text subtitle's lines (null: it could not be read) */
    suspend fun cues(s: MStream): List<VCue>? {
        val m = ms ?: return null
        val path = s.deliveryUrl ?: "/Videos/$itemId/${m.id}/Subtitles/${s.index}/0/Stream.vtt"
        return withContext(Dispatchers.IO) {
            attempt {
                // a download's subtitles are files on the phone
                val text = if (path.startsWith("file://")) File(path.removePrefix("file://")).readText()
                else slowClient.newCall(okhttp3.Request.Builder().url(Api.keyed(path) ?: return@attempt null).build()).await().use { if (it.isSuccessful) it.body.string() else null }
                text?.let { VTT.parse(it) }
            }
        }
    }

    suspend fun segments(): List<VSegment> = attempt {
        parseSegments(parseJson(Api.request("/MediaSegments/$itemId?includeSegmentTypes=Intro&includeSegmentTypes=Outro&includeSegmentTypes=Recap&includeSegmentTypes=Preview&includeSegmentTypes=Commercial", quiet = true)))
    } ?: emptyList()
}

/** a download's own picture: a file in the downloads folder (or an address, which is left as it is) */
fun keptPic(p: String?): String? = p?.takeIf { it.isNotEmpty() }?.let { if (it.startsWith("http") || it.startsWith("/")) it else File(VideoDownloads.dir, it).path }
