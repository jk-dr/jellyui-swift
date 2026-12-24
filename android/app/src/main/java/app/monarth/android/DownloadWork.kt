package app.monarth.android

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.system.ErrnoException
import android.system.OsConstants
import androidx.annotation.RequiresApi
import androidx.compose.runtime.snapshotFlow
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

// Fetching the downloads. The fetching itself is done by the app (DownloadWork); a job of the system's keeps the app running, with a
// notification, when it is closed or in the background, and starts it again if Android ended it. Android 14 and later have a kind of job
// made for this (user-initiated: no time limit); before that it is a WorkManager worker in the foreground.

object DownloadWork {
    /** a converted download keeps the server busy: two at a time */
    private const val LANES = 2
    private var run: Job? = null
    private val active = HashMap<String, Job>()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val running: Boolean get() = run?.isActive == true
    private val allowed: Boolean get() = Session.isSignedIn && Net.hasNetwork && !wifiWait

    /** the server can take a while to start converting */
    private val client by lazy { Api.client.newBuilder().readTimeout(300, TimeUnit.SECONDS).build() }

    /** Fetches what is in the line (called when something is added to it, and when the app starts with some left). */
    fun start() { ensure(); schedule() }

    fun stop(id: String) { active[id]?.cancel(); wake.trySend(Unit) }

    /** The Wi-Fi only setting was changed, the app is back on screen, or the connection is: the line moves again. */
    fun follow() {
        App.main { snapshotFlow { Settings.dlWifiOnly }.drop(1).collect { if (VideoDownloads.unfinished) start() } }
        Front.onReturn { if (VideoDownloads.unfinished) start() }
        Net.onBack { wake.trySend(Unit); App.main { VideoDownloads.sync() } }
    }

    fun ensure() { if (running) wake.trySend(Unit) else run = App.main { delay(200); line() } }
    private fun pause() { run?.cancel() }

    private suspend fun line() = coroutineScope {
        while (true) {
            if (!allowed) active.values.forEach { it.cancel() }
            else while (active.size < LANES) {
                val e = VideoDownloads.items.values.filter { it.state == DLState.queued && it.id !in active }.minByOrNull { it.added } ?: break
                val j = launch(start = CoroutineStart.LAZY) { fetch(e.id, e.added) }
                active[e.id] = j
                j.invokeOnCompletion { active.remove(e.id); wake.trySend(Unit) }
                j.start()
            }
            if (active.isEmpty() && !VideoDownloads.unfinished) break
            DownloadNotes.update()
            withTimeoutOrNull(if (allowed) 1000 else 3000) { wake.receive() }
        }
    }

    // MARK: one download

    private suspend fun fetch(id: String, mark: Double) {
        fun fail(why: String) { if (VideoDownloads.edit(id, mark) { it.copy(state = DLState.failed, error = why) }) VideoDownloads.save(); DebugLog.log("download", "$id failed: $why") }
        var tries = 0
        try {
            while (true) {
                val had = VideoDownloads.part(id).length()
                try { return one(id, mark) }
                catch (e: ApiError) { return fail(e.message) }
                catch (e: IOException) {
                    currentCoroutineContext().ensureActive()
                    if (full(e)) return fail("Not enough space")
                    // cut off: it carries on by itself from the part already here, and gives up after a few tries that brought nothing more
                    if (VideoDownloads.part(id).length() > had && VideoDownloads.items[id]?.transcoded == false) tries = 0
                    if (++tries > 4) return fail("The connection was lost")
                    DebugLog.log("download", "$id cut (${e.javaClass.simpleName}), try $tries")
                    delay(intArrayOf(1, 3, 6, 12)[tries - 1] * 1000L)
                }
            }
        } catch (e: CancellationException) {
            VideoDownloads.edit(id, mark) { if (it.state == DLState.downloading) it.copy(state = DLState.queued) else it }
            throw e
        } catch (e: Exception) { fail(e.message ?: "Something went wrong") }
    }

    private fun full(e: Throwable): Boolean = generateSequence(e) { it.cause }.any { (it as? ErrnoException)?.errno == OsConstants.ENOSPC || "ENOSPC" in (it.message ?: "") }

    private suspend fun one(id: String, mark: Double) = coroutineScope {
        val it = Api.item(id)
        val ud = it.userData
        // (false: removed, or started again, while it was being looked up)
        if (!VideoDownloads.edit(id, mark) { e -> e.copy(kind = it.type ?: "Movie", title = it.title, seriesId = it.seriesId, seriesName = it.seriesName, season = it.parentIndexNumber, episode = it.indexNumber, overview = it.overview,
                year = it.productionYear, runtime = it.seconds, position = if (e.needsSync) e.position else if (ud?.played == true) 0.0 else (ud?.playbackPositionTicks ?: 0L) / 1e7) }) return@coroutineScope
        val br = VideoDownloads.items[id]?.bitrate ?: 0
        val pi = parseJson(Api.request("/Items/$id/PlaybackInfo", mapOf("userId" to Api.uid, "maxStreamingBitrate" to if (br > 0) br else 200_000_000), "POST", mapOf("DeviceProfile" to DownloadProfile.of(br))))
        val ms = pi["MediaSources"].list.firstOrNull(); val msId = ms["Id"].str ?: throw ApiError(0, "No file to download")
        val direct = ms["SupportsDirectPlay"].bool ?: false
        val url: String?; val expected: Long; val tag: String?; val ext: String
        if (direct) {
            // the phone plays the file as it is: the file itself, with its length known (the download can resume)
            url = Api.url("/Videos/$id/stream", mapOf("static" to true, "mediaSourceId" to msId, "deviceId" to Session.deviceId, "Tag" to ms["ETag"].str))
            expected = ms["Size"].num?.toLong() ?: 0
            tag = "$msId|${ms["ETag"].str}|$expected"
            ext = (ms["Container"].str ?: "").substringBefore(',').lowercase().takeIf { c -> c.length in 2..4 && c.all(Char::isLetterOrDigit) } ?: "mp4"
        } else {
            // converted by the server at the chosen quality, to a transport stream: an MP4 written as it is converted has no index, so
            // Android's player could not move about in it; this it can. An H.264 picture is copied as it is.
            val q = mapOf("mediaSourceId" to msId, "deviceId" to Session.deviceId, "playSessionId" to pi["PlaySessionId"].str, "videoCodec" to "h264", "audioCodec" to "aac", "audioBitRate" to 192_000, "maxAudioChannels" to 2,
                "audioStreamIndex" to ms["DefaultAudioStreamIndex"].int, "static" to false, "enableAutoStreamCopy" to true, "videoBitRate" to br.takeIf { b -> b > 0 }, "maxWidth" to if (br > 0) 1920 else null)
            url = Api.url("/Videos/$id/stream.ts", q)
            val rate = if (br > 0) br + 192_000.0 else ms["Bitrate"].num ?: 8_000_000.0
            expected = (rate / 8 * maxOf(it.seconds, 1.0)).toLong()
            tag = null; ext = "ts"
        }
        if (url == null) throw ApiError(0, "Bad address")
        val part = VideoDownloads.part(id)
        val keep = tag != null && VideoDownloads.items[id]?.etag == tag
        if (!keep) withContext(Dispatchers.IO) { part.delete() }
        if (expected > 0 && expected - part.length() > VideoDownloads.freeBytes - 100_000_000) throw ApiError(0, "Not enough space")
        val live = VideoDownloads.live(id)
        live.expected = expected; live.bytes = part.length()
        if (!VideoDownloads.edit(id, mark) { e -> e.copy(state = DLState.downloading, error = null, expected = expected, transcoded = !direct, etag = tag) }) return@coroutineScope
        VideoDownloads.save()
        // the small parts beside it: artwork and text subtitles (a failure here leaves the film playable)
        launch { saveArt(it, id, mark); saveSubs(ms, msId, id, mark) }
        receive(url, part, direct, live)
        // (another task may have cancelled this one as the last piece came in)
        currentCoroutineContext().ensureActive()
        val done = File(VideoDownloads.dir, "$id.$ext")
        // (not to be cut in half: a file with no entry would stay on the phone)
        val size = withContext(Dispatchers.IO + NonCancellable) { done.delete(); if (!part.renameTo(done)) throw ApiError(0, "Not enough space"); done.length() }
        live.bytes = size; live.expected = size
        if (VideoDownloads.edit(id, mark) { e -> e.copy(file = done.name, bytes = size, expected = size, progress = 1.0, state = DLState.done, error = null) }) VideoDownloads.save() else withContext(Dispatchers.IO + NonCancellable) { done.delete() }
        DebugLog.log("download", "$id done, $size bytes")
    }

    /** The video, into `part`; what is already there is not asked for again (`resume`: the server sends the file itself). */
    private suspend fun receive(url: String, part: File, resume: Boolean, live: VideoDownloads.Live): Unit = coroutineScope {
        var have = if (resume) part.length() else 0
        val r = Request.Builder().url(url).header("Authorization", Session.authHeader())
        // (plain bytes: a compressed answer has no length and can't be carried on)
        r.header("Accept-Encoding", "identity")
        if (have > 0) r.header("Range", "bytes=$have-")
        val call = client.newCall(r.build())
        // a read that is waiting for the network only ends when the call is closed
        val closer = launch(Dispatchers.Default) { try { awaitCancellation() } finally { call.cancel() } }
        withContext(Dispatchers.IO) {
            call.await().use { a ->
                if (a.code == 416 && have > 0) {
                    // nothing after the part already here: it is whole, or it is not this file's
                    if (a.header("Content-Range")?.substringAfter('/')?.toLongOrNull() != have) { part.delete(); throw IOException("the file changed") }
                    return@use
                }
                if (a.code !in 200..299) throw ApiError(a.code, "The server answered ${a.code}")
                val more = a.code == 206 && a.header("Content-Range")?.substringAfter("bytes ", "")?.substringBefore('-')?.toLongOrNull() == have
                if (!more) have = 0
                val left = a.body.contentLength()
                if (left > 0) live.expected = have + left
                var got = have; var told = 0L
                live.bytes = got
                FileOutputStream(part, more).use { out ->
                    val b = ByteArray(128 * 1024)
                    val input = a.body.byteStream()
                    while (true) {
                        val n = input.read(b); if (n < 0) break
                        currentCoroutineContext().ensureActive()
                        out.write(b, 0, n); got += n
                        val now = System.currentTimeMillis()
                        if (now - told >= 500) { told = now; live.bytes = got; if (!resume && got > live.expected) live.expected = got } // the screen is told twice a second at most
                    }
                    out.fd.sync()
                }
                live.bytes = got
                if (got == 0L) throw ApiError(0, "The server sent an empty file")
            }
        }
        closer.cancelAndJoin()
    }

    private suspend fun saveArt(it: Item, id: String, mark: Double) {
        val poster = if (it.type == "Episode") Pic.episodeThumb(it, 360) else Pic.poster(it, 450)
        if (poster != null) small(poster, "$id.jpg")?.let { f -> VideoDownloads.edit(id, mark) { e -> e.copy(poster = f) } }
        val s = it.seriesId
        if (s != null) {
            val name = "series-$s.jpg"
            val f = if (VideoDownloads.abs(name).exists()) name else Api.url("/Items/$s/Images/Primary", mapOf("maxHeight" to 450, "quality" to 85))?.let { u -> small(u, name) }
            if (f != null) VideoDownloads.edit(id, mark) { e -> e.copy(seriesPoster = f) }
        }
        VideoDownloads.save()
    }

    private suspend fun saveSubs(ms: JsonElement?, msId: String, id: String, mark: Double) {
        val out = mutableListOf<DLSub>()
        for (s in ms["MediaStreams"].list) {
            if (s["Type"].str != "Subtitle" || s["IsTextSubtitleStream"].bool != true || out.size >= 8) continue
            val n = s["Index"].int ?: continue
            val path = "/Videos/$id/$msId/Subtitles/$n/0/Stream.vtt"
            val f = Api.url(path)?.let { small(it, "$id.$n.vtt") } ?: continue
            out += DLSub(n, s["Language"].str, s["DisplayTitle"].str, f, s["IsForced"].bool ?: false, s["IsDefault"].bool ?: false)
        }
        // (none this time, on a second try: the ones already here stay)
        if (out.isNotEmpty() && VideoDownloads.edit(id, mark) { it.copy(subs = out) }) VideoDownloads.save()
        else if (VideoDownloads.items[id]?.added != mark) withContext(Dispatchers.IO) { out.forEach { VideoDownloads.abs(it.file).delete() } }
    }

    private suspend fun small(url: String, name: String): String? = attempt {
        withContext(Dispatchers.IO) {
            Api.client.newCall(Request.Builder().url(url).header("Authorization", Session.authHeader()).build()).await().use { a ->
                val d = a.body.bytes()
                if (a.code != 200 || d.isEmpty()) return@use null
                val t = File(VideoDownloads.dir, "$name.tmp"); t.writeBytes(d)
                if (t.renameTo(VideoDownloads.abs(name))) name else null
            }
        }
    }

    // MARK: keeping the app running

    private const val JOB = 1
    /** set while the system's job runs: puts the notification up again with what it says now */
    private var keeper: ((Notification) -> Unit)? = null
    val kept: ((Notification) -> Unit)? get() = keeper

    private fun schedule() {
        if (keeper != null || !VideoDownloads.unfinished || !Session.isSignedIn) return
        val c = App.ctx; val wifi = Settings.dlWifiOnly
        if (Build.VERSION.SDK_INT >= 34) {
            // (only allowed while the app is on screen, or just after; WorkManager otherwise)
            val net = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).apply { if (wifi) addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) }.build()
            val size = VideoDownloads.items.values.filter { it.going }.sumOf { it.expected }
            val job = JobInfo.Builder(JOB, ComponentName(c, DownloadJob::class.java)).setUserInitiated(true).setRequiredNetwork(net)
                .setEstimatedNetworkBytes(if (size > 0) size else JobInfo.NETWORK_BYTES_UNKNOWN.toLong(), JobInfo.NETWORK_BYTES_UNKNOWN.toLong()).build()
            val ok = runCatching { c.getSystemService(JobScheduler::class.java).forNamespace("downloads").schedule(job) == JobScheduler.RESULT_SUCCESS }.getOrDefault(false)
            if (ok) { runCatching { WorkManager.getInstance(c).cancelUniqueWork("downloads") }; return }
        }
        val w = OneTimeWorkRequestBuilder<DownloadWorker>().setConstraints(Constraints.Builder().setRequiredNetworkType(if (wifi) NetworkType.UNMETERED else NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS).setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build()
        runCatching { WorkManager.getInstance(c).enqueueUniqueWork("downloads", ExistingWorkPolicy.REPLACE, w) }
    }

    /** What a job does: until the line is empty, or has stood still for half a minute (waiting for Wi-Fi is no reason to stay awake). */
    suspend fun keep(show: (Notification) -> Unit) = withContext(Dispatchers.Main.immediate) {
        keeper = show
        DownloadNotes.said = ""
        try {
            ensure()
            var still = 0
            while (running && still < 30) { delay(1000); still = if (allowed) 0 else still + 1 }
        } finally { if (keeper === show) keeper = null }
    }
    /** the system ended the job (its network went, or the person stopped it) */
    fun jobStopped() { if (Front.away) pause() }
    fun again() { if (VideoDownloads.unfinished) schedule() }

    /** Android asks before an app may show notifications: the first download is when it matters. Downloads work either way. */
    fun askNotices(c: Context) {
        if (Build.VERSION.SDK_INT < 33 || Prefs.bool("askedNotices") || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        var a: Context? = c
        while (a is android.content.ContextWrapper && a !is Activity) a = a.baseContext
        (a as? Activity)?.let { Prefs.set("askedNotices", true); it.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 41) }
    }
}

/** Android 14 and later: a transfer the person asked for. */
@RequiresApi(34)
class DownloadJob : JobService() {
    private var work: Job? = null
    override fun onStartJob(p: JobParameters): Boolean {
        val show = { n: Notification -> runCatching { setNotification(p, DownloadNotes.ID, n, JOB_END_NOTIFICATION_POLICY_REMOVE) }; Unit }
        show(DownloadNotes.build())
        work = App.main { DownloadWork.keep(show); jobFinished(p, false); DownloadWork.again() }
        return true
    }
    override fun onStopJob(p: JobParameters): Boolean {
        work?.cancel()
        DownloadWork.jobStopped()
        // stopped by hand (the system's list of running apps): left until the app is opened again
        return VideoDownloads.unfinished && p.stopReason != JobParameters.STOP_REASON_USER
    }
}

/** Android 12 and 13 (and later, when the job above can't be asked for): a worker in the foreground. */
class DownloadWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun getForegroundInfo() = ForegroundInfo(DownloadNotes.ID, DownloadNotes.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    override suspend fun doWork(): Result {
        // refused when started from the background: it then runs for as long as a plain worker may, and carries on next time
        val front = attempt { setForeground(getForegroundInfo()) } != null
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        try { DownloadWork.keep { n -> if (front) nm.notify(DownloadNotes.ID, n) } }
        catch (e: CancellationException) { DownloadWork.jobStopped(); throw e }
        return if (VideoDownloads.unfinished && Session.isSignedIn) Result.retry() else Result.success()
    }
}

/** The notification while downloads run. */
object DownloadNotes {
    const val ID = 7301
    private const val CHANNEL = "downloads"
    var said = ""

    fun update() {
        val show = DownloadWork.kept ?: return
        val (a, b, c) = text(); val s = "$a|$b|$c"
        if (s == said) return
        said = s; show(build())
    }

    private fun text(): Triple<String, String, Int> {
        val going = VideoDownloads.items.values.filter { it.going }.sortedBy { it.added }
        val now = going.filter { it.state == DLState.downloading }
        val bytes = now.sumOf { VideoDownloads.live(it.id).bytes }; val of = now.sumOf { VideoDownloads.live(it.id).expected }
        val pct = if (of > 0) (bytes * 100 / of).toInt().coerceIn(0, 99) else -1
        val one = going.singleOrNull()
        val title = if (one != null) (if (one.isEpisode) listOfNotNull(one.seriesName, one.code).joinToString(" · ") else one.title).ifEmpty { "Downloading" } else "Downloading ${going.size} titles"
        val line = when { wifiWait -> "Waiting for Wi-Fi"; bytes == 0L -> "Starting…"; else -> "$pct% · ${sizeText(bytes)} of about ${sizeText(of)}" }
        return Triple(title, line, if (bytes == 0L) -1 else pct)
    }

    fun build(): Notification {
        val c = App.ctx
        c.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        val (title, line, pct) = text()
        val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java).setAction(OPEN).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(c, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(title).setContentText(line).setProgress(100, maxOf(0, pct), pct < 0).setColor(0xFFF8CCCC.toInt())
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).setCategory(Notification.CATEGORY_PROGRESS).setContentIntent(open).setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE).build()
    }
    /** what the notification opens the app with (MainActivity): the Downloads page */
    const val OPEN = "app.monarth.android.DOWNLOADS"
}

/** What this phone plays by itself, told to the server so it converts only what it must. */
object DownloadProfile {
    private val decoders: List<MediaCodecInfo> by lazy { runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder } }.getOrDefault(emptyList()) }
    private fun has(mime: String) = decoders.any { d -> d.supportedTypes.any { it.equals(mime, true) } }
    private val tenBit: Boolean by lazy {
        decoders.any { d -> d.supportedTypes.any { it.equals("video/hevc", true) } && runCatching { d.getCapabilitiesForType("video/hevc").profileLevels.any { it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 } }.getOrDefault(false) }
    }

    fun of(br: Int): Map<String, Any?> {
        val cap = if (br > 0) br else 200_000_000
        val video = listOfNotNull("h264", "hevc".takeIf { has("video/hevc") }, "vp9".takeIf { has("video/x-vnd.on2.vp9") }, "av1".takeIf { has("video/av01") }).joinToString(",")
        // (what the player decodes itself; Dolby only where the phone has a decoder for it)
        val audio = listOfNotNull("aac", "mp3", "flac", "opus", "vorbis", "ac3".takeIf { has("audio/ac3") }, "eac3".takeIf { has("audio/eac3") }, "alac".takeIf { has("audio/alac") }).joinToString(",")
        fun cond(kind: String, prop: String, v: String) = mapOf("Condition" to kind, "Property" to prop, "Value" to v, "IsRequired" to false)
        return mapOf("Name" to "Monarth Android offline", "MaxStreamingBitrate" to cap, "MaxStaticBitrate" to cap,
            "DirectPlayProfiles" to listOf(mapOf("Container" to "mp4,m4v,mov,mkv,webm", "Type" to "Video", "VideoCodec" to video, "AudioCodec" to audio)),
            "TranscodingProfiles" to emptyList<Any>(), "ContainerProfiles" to emptyList<Any>(),
            "CodecProfiles" to listOfNotNull(
                mapOf("Type" to "Video", "Codec" to "h264", "Conditions" to listOf(cond("LessThanEqual", "VideoLevel", "52"), cond("LessThanEqual", "VideoBitDepth", "8"), cond("Equals", "IsInterlaced", "false"))),
                if (tenBit) null else mapOf("Type" to "Video", "Codec" to "hevc", "Conditions" to listOf(cond("LessThanEqual", "VideoBitDepth", "8"))),
                // Dolby Vision with no plain picture under it shows in wrong colours where there is no decoder for it
                if (has("video/dolby-vision")) null else mapOf("Type" to "Video", "Codec" to "hevc", "Conditions" to listOf(cond("NotEquals", "VideoRangeType", "DOVI")))),
            "SubtitleProfiles" to listOf(mapOf("Format" to "vtt", "Method" to "External")))
    }
}
