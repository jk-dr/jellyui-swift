package app.monarth.android

import android.net.Uri
import android.os.SystemClock
import android.provider.Settings.System as Sys
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** what the glass bar has opened into */
enum class VTray { episodes, subs, speed, more, quality, cast, similar, tv }
val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
val BITRATES_VIDEO = listOf(120_000_000 to "Auto (best)", 40_000_000 to "40 Mbps", 20_000_000 to "20 Mbps", 10_000_000 to "10 Mbps", 6_000_000 to "6 Mbps", 4_000_000 to "4 Mbps", 2_000_000 to "2 Mbps", 1_000_000 to "1 Mbps")

@OptIn(UnstableApi::class)
fun makeVideoPlayer(ctx: android.content.Context): Player {
    val net = DefaultDataSource.Factory(ctx, OkHttpDataSource.Factory(slowClient))
    // a lost connection is tried again for a while on what is already loaded, before it counts as an error
    val sources = DefaultMediaSourceFactory(ctx).setDataSourceFactory(net).setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(8))
    return ExoPlayer.Builder(ctx, DefaultRenderersFactory(ctx).setEnableDecoderFallback(true), sources)
        // the last few seconds stay in memory: a skip back starts at once
        .setLoadControl(DefaultLoadControl.Builder().setBackBuffer(15_000, true).build())
        .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
        .setHandleAudioBecomingNoisy(true).setWakeMode(C.WAKE_MODE_NETWORK)
        .setSeekBackIncrementMs(Settings.skipBack * 1000L).setSeekForwardIncrementMs(Settings.skipFwd * 1000L)
        .build().apply {
            // subtitles are the app's own drawing
            trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        }
}

/** The player on screen: what plays, the controls' state and everything they do. It only knows a Media3 `Player`, so another one
 *  (a television's) can take over with `use`. */
@OptIn(UnstableApi::class)
class VideoStage(val pb: VideoModel, private val activity: ComponentActivity, private val view: View, private val onExit: () -> Unit) {
    private val scope = pb.scope
    var player by mutableStateOf(if (pb.tv) TvPlayer() else makeVideoPlayer(activity)); private set
    /** a television has the film */
    val onTv: Boolean get() = player is TvPlayer
    /** the phone's own player while a television has the film */
    private var phone: Player? = null

    var playing by mutableStateOf(false)
    var buffering by mutableStateOf(true)
    var swapMsg by mutableStateOf("")
    var playErr by mutableStateOf("")
    var visible by mutableStateOf(true)
    class Flash(val text: String, val side: Int)
    var flash by mutableStateOf<Flash?>(null)
    var cues by mutableStateOf<List<VCue>>(emptyList())
    var textSub by mutableStateOf(-1)
    private var segs: List<VSegment> = emptyList()
    var skipSeg by mutableStateOf<VSegment?>(null)
    private val shown = HashSet<String>()
    var position by mutableDoubleStateOf(0.0)
    var scrub by mutableStateOf<Double?>(null)
    var fav by mutableStateOf(false)
    var landscapeLock by mutableStateOf(true)
    private var hideJob: Job? = null
    private var lastKey = -1
    private var errRetries = 0
    /** what failed was the connection: it is tried again by itself when that is back */
    private var lostNet = false
    /** a stream is being opened: the wheel turns until its first picture is ready */
    private var opening = true
    private var reported = false
    private var stopped = false
    private var chosenFor = ""
    private var lastTap = 0L to 0
    private var cueReq = 0
    private var keepPaused = false

    var tray by mutableStateOf<VTray?>(null)
    var hint by mutableStateOf(false)
    private var wasPaused = true
    /** the chosen speed, and whether a finger resting on the picture has it at double for now */
    var speed by mutableFloatStateOf(1f)
    var fast by mutableStateOf(false)
    private var fastEnded = 0L
    /** touches off, until unlocked from the button a tap brings up */
    var locked by mutableStateOf(false)
    var unlockShown by mutableStateOf(false)
    private var unlockJob: Job? = null
    /** the picture zoomed until it fills the screen; `pinch` is its size while two fingers have it */
    var filled by mutableStateOf(false)
    var pinch by mutableStateOf<Float?>(null)
    /** one finger on the picture: sideways moves through the film, up and down on the left is the brightness, down anywhere else pulls
     *  the player away */
    enum class Slide { none, bright, pull, scrub, other }
    var slide by mutableStateOf(Slide.none)
    var bright by mutableStateOf<Float?>(null)
    private var brightFrom = 0f
    private var brightJob: Job? = null
    var pull by mutableFloatStateOf(0f)
    private var scrubFrom = 0.0 to true
    /** only the seek bar came up, for a slide on the picture */
    var barOnly by mutableStateOf(false)
    /** skips in a row add up, each from where the last one was going (the player's own clock is still behind) */
    private class Run(val side: Int, val sum: Int, val to: Double, val at: Long)
    private var skipRun = Run(0, 0, 0.0, 0)
    /** the next-episode card: how long it has counted (null: not up), and whether it was waved away for these credits */
    var cardT by mutableStateOf<Double?>(null)
    private var cardOff = false
    /** in Android's small window: only the picture */
    var pip by mutableStateOf(false)
    /** the picture's shape, once known */
    var aspect by mutableFloatStateOf(16f / 9)

    private fun time() = SystemClock.uptimeMillis()
    val now: Double get() = if (player.playbackState == Player.STATE_IDLE) position else player.currentPosition / 1000.0
    val buffered: Double get() = player.bufferedPosition / 1000.0
    /** the length: the server's, or the file's own */
    val total: Double get() = if (pb.duration > 0) pb.duration else if (buffering || pb.isLive) 0.0 else player.duration.let { if (it == C.TIME_UNSET) 0.0 else it / 1000.0 }
    private val paused: Boolean get() = !player.playWhenReady || player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE

    private val listener = object : Player.Listener {
        override fun onEvents(p: Player, e: Player.Events) {
            if (e.containsAny(Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED)) changed()
        }
        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_READY) { opening = false; playErr = "" }
            if (state == Player.STATE_ENDED) ended()
        }
        override fun onVideoSizeChanged(s: VideoSize) { if (s.width > 0 && s.height > 0) aspect = s.width * s.pixelWidthHeightRatio / s.height }
        override fun onTracksChanged(t: Tracks) = pickSound()
        override fun onPlayerError(e: PlaybackException) = failed(e)
    }

    // MARK: setup

    val session = VideoSession(activity, this)

    fun setup() {
        fav = pb.favourite
        PlayerModel.pause()
        player.addListener(listener)
        session.bind(player)
        Television.film = this
        tvChanged() // (one connected, or gone, while the film was opening)
        scope.launch { while (true) {
            delay(250)
            val s = now
            if (!opening && player.playbackState == Player.STATE_READY) { position = s; if (playing && s > pb.startSec + 10) errRetries = 0 }
        } }
        scope.launch { while (true) { delay(500); tick() } }
        // progress every 10 s
        scope.launch { while (true) { delay(10_000); if (reported && !stopped) pb.report("Progress", now, !playing) } }
    }

    /** A television took the film, or gave it back: it goes on there from where it is (on the phone it waits, paused). What the one plays the
     *  other may not, so the server is asked for a stream again. */
    fun tvChanged() {
        val tv = Television.on
        if (tv == onTv) { if (tv == pb.tv) return } else if (tv) phone = use(TvPlayer(), again = false).also { it.stop() }
        else { use(phone ?: makeVideoPlayer(activity), again = false).release(); phone = null; keepPaused = true }
        pb.tv = tv; pb.convert = 0; lastKey = pb.source?.key ?: -1 // (the stream there is was for the other)
        val at = pb.startSec.let { if (it > 0) it else position }
        DebugLog.log("video", if (tv) "to the television at ${at.toInt()}" else "back on the phone at ${at.toInt()}")
        closeTray()
        opening = true; buffering = true; playErr = ""; position = at; errRetries = 0
        swapMsg = if (tv) "Opening on ${Television.name ?: "the television"}…" else "Opening the stream…"
        scope.launch { try { pb.open(pb.itemId, at) } catch (e: Exception) { if (e is CancellationException) throw e; fail(videoError(e), e is IOException) } }
    }

    /** Another player takes over where this one is (a television, or the phone again). The one it replaces is given back, not released.
     *  `again`: with the stream there is */
    fun use(next: Player, again: Boolean = true): Player {
        val was = player
        val at = if (opening) position else now; val on = opening || !paused
        was.removeListener(listener); was.pause()
        player = next
        pb.startSec = at; keepPaused = !on; lastKey = -1
        next.addListener(listener)
        session.bind(next)
        if (again) pb.source?.let { swap(it) }
        return was
    }

    fun teardown() {
        reportStop()
        window { it.screenBrightness = -1f }
        if (Television.film === this) Television.film = null
        player.removeListener(listener)
        session.close()
        player.release()
        phone?.release()
    }

    private fun changed() {
        val was = playing
        playing = player.isPlaying
        if (playing && !pb.clientStarted) pb.clientStarted = true
        buffering = playErr.isEmpty() && (opening || player.playbackState == Player.STATE_BUFFERING && player.playWhenReady)
        // only a real pause or start brings the controls up: a change of speed or a wait for the network reports here too
        val p = paused
        if (p) { if (!wasPaused) wake(stay = true) } else if (wasPaused) wake()
        if (playing && !pb.isLive && !Prefs.bool("videoHint") && !pip) { Prefs.set("videoHint", true); showHint() }
        if (was != playing || p != wasPaused) {
            DebugLog.log("video", if (playing) "playing" else if (p) "paused" else "waiting")
            if (reported && !stopped) pb.report("Progress", now, !playing)
        }
        wasPaused = p
        session.pipChanged()
    }

    /** The Wi-Fi went and the film is now on mobile data: down to the quality chosen for that (never up mid-film). */
    suspend fun onData() {
        delay(3000) // not for a moment's drop
        val most = Settings.videoBitrate
        if (!Net.metered || onTv || pb.local != null || pb.isLive || pb.phase != VideoModel.Phase.ready || pb.maxBitrate <= most || stopped) return
        reopen(bitrate = most, label = "On mobile data: lowering the quality…")
    }

    fun swap(src: VSource) {
        if (src.key == lastKey) return
        lastKey = src.key
        opening = true; buffering = true; playErr = ""
        val w = if (onTv) TvLogic.film(src, pb.itemId, pb.ms, pb.title, pb.epLabel, Television.picture(pb.poster), pb.duration, pb.isLive) { Api.keyed(it) } else null
        val item = MediaItem.Builder().setTag(w).setUri(src.url).setMimeType(if (src.transcode) MimeTypes.APPLICATION_M3U8 else null).setMediaId(pb.itemId)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(pb.title).setArtist(pb.epLabel.ifEmpty { null }).setArtworkUri(pb.poster?.let { if (it.startsWith("/")) Uri.fromFile(File(it)) else Uri.parse(it) }).build()).build()
        // (the sound track picked in the last file is not one of this file's)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_AUDIO).build()
        val start = if (pb.isLive || pb.startSec <= 1) 0.0 else pb.startSec
        if (start > 0) player.setMediaItem(item, (start * 1000).toLong()) else player.setMediaItem(item)
        position = start
        player.prepare()
        player.setPlaybackSpeed(speed)
        if (start > 0) showFlash("Resumed at ${filmTime(start)}")
        PlayerModel.pause() // a film must not play over a song
        if (keepPaused) keepPaused = false else player.play()
        swapMsg = ""
        // a new film or episode opens a play session; a quality, audio, subtitle change or reconnect (reopen) continues it
        val fresh = !reported
        reported = true; stopped = false
        pb.report(if (fresh) "Playing" else "Progress", start, false)
    }

    /** Playing the file itself: the sound track the server chose, or the one picked in the bar. One this phone has no decoder for is
     *  converted by the server. */
    private fun pickSound() {
        val m = pb.ms ?: return
        if (pb.source?.transcode != false || pb.local != null) return
        val want = pb.audioIndex.takeIf { it > -1 } ?: m.defaultAudio ?: return
        val g = soundTrack(want) ?: return
        if (!g.isTrackSupported(0)) {
            if (pb.convert == 0) { pb.convert = 1; scope.launch { reopen(audio = want, label = "Changing audio…") } }
            return
        }
        if (!g.isSelected) player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, 0)).build()
    }
    private fun soundTrack(index: Int): Tracks.Group? {
        val m = pb.ms ?: return null
        val all = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        if (all.size != m.audio.count { !it.external }) return null
        val ids = all.map { it.getTrackFormat(0).id?.toIntOrNull() }
        val sorted = if (ids.all { it != null }) all.sortedBy { it.getTrackFormat(0).id!!.toInt() } else all
        return audioPlace(m, index)?.let { sorted.getOrNull(it) }
    }

    /** where a stream that broke is opened again */
    private val resumeAt: Double get() = if (abs(position - pb.startSec) < 1) pb.startSec else max(position - 2, 0.0)

    private fun failed(e: PlaybackException) {
        val c = e.errorCode
        DebugLog.log("video", "error ${e.errorCodeName} ${e.cause?.javaClass?.simpleName ?: ""}")
        if (c == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) { player.seekToDefaultPosition(); player.prepare(); return }
        val net = c == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED || c == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT || c == PlaybackException.ERROR_CODE_IO_UNSPECIFIED || c == PlaybackException.ERROR_CODE_TIMEOUT
        val refused = (e.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode in 400..499
        val decode = c in 3000..5999 // the file itself: its container, picture or sound
        val said = if (net) "The server can’t be reached" else if (decode) "This file can’t be played on this device" else "Playback error"
        if (errRetries >= 2 || pb.isLive) { fail(said, net); return }
        keepPaused = !player.playWhenReady
        errRetries += 1; swapMsg = "Reconnecting…"; opening = true; buffering = true
        // it does not play as it is: the server repackages it, then converts it
        if (pb.local == null && (decode || refused && pb.source?.transcode == false)) pb.convert = min(2, pb.convert + 1)
        scope.launch {
            try { pb.open(pb.itemId, resumeAt) } catch (x: Exception) { if (x is CancellationException) throw x; fail(videoError(x), x is IOException) }
        }
    }
    private fun fail(text: String, net: Boolean) { opening = false; swapMsg = ""; buffering = false; playErr = text; lostNet = net }

    fun phaseChanged() { if (pb.phase == VideoModel.Phase.error) fail(pb.error, false) }
    fun netBack() { if (playErr.isNotEmpty() && lostNet) retry() }
    fun retry() {
        playErr = ""; errRetries = 0; lostNet = false
        // a failed episode switch retries the episode the user picked, not the one still on screen
        scope.launch { val p = pb.pendingId; if (p != null) goTo(p) else { position = resumeAt; reopen(label = "Reconnecting…") } }
    }

    private fun reportStop(finished: Boolean = false) {
        if (!reported || stopped) return
        stopped = true
        val at = now
        pb.report("Stopped", if (finished && pb.duration > 0) pb.duration else if (at > 0) at else position, true)
    }

    fun exit() {
        reportStop()
        player.pause()
        onExit()
    }

    private fun ended() {
        if (pb.isLive || stopped) return
        // the stream stopped early (still downloading), not the end of the film
        if (pb.duration > 0 && now < pb.duration - 15 && pb.downloaded > 0 && pb.downloaded < 99) {
            scope.launch { try { pb.open(pb.itemId, max(0.0, now - 2)) } catch (e: Exception) { if (e is CancellationException) throw e; fail(videoError(e), e is IOException) } }
            return
        }
        reportStop()
        val n = pb.nextId
        if (Settings.autoNext && n != null) go(n) else exit()
    }

    fun go(id: String, finished: Boolean = false) { scope.launch { goTo(id, finished) } }
    /** `finished`: left at the credits for the next one, so this one counts as watched to its end */
    private suspend fun goTo(id: String, finished: Boolean = false) {
        reportStop(finished)
        tray = null; cardT = null; cardOff = false; skipRun = Run(0, 0, 0.0, 0)
        player.pause()
        opening = true; swapMsg = "Opening…"; buffering = true; playErr = ""
        cueReq += 1; cues = emptyList(); segs = emptyList(); skipSeg = null; shown.clear(); chosenFor = ""; textSub = -1
        reported = false; stopped = false; errRetries = 0; position = 0.0; scrub = null; keepPaused = false
        pb.switchTo(id)
        fav = pb.favourite
    }

    // MARK: controls

    fun wake(stay: Boolean = false) {
        visible = true
        hideJob?.cancel()
        if (slide != Slide.scrub) barOnly = false
        if (stay) return
        hideJob = scope.launch {
            delay(3500)
            if (tray == null && !paused) visible = false // paused: they stay (a tap puts them away)
        }
    }

    fun tap(x: Float, w: Float) {
        val side = if (x < w * 0.35f) -1 else if (x > w * 0.65f) 1 else 0
        val t = time()
        if (hint) { hint = false; return }
        if (tray != null) { closeTray(); return }
        if (fast || t - fastEnded < 300) return // the finger that held it at double speed coming off
        // a double tap skips, and while its skip is still showing, each further tap there skips again
        if (side != 0 && (skipRun.side == side && t - skipRun.at < 800 || t - lastTap.first < 320 && lastTap.second == side)) {
            lastTap = t to side
            skip(if (side < 0) -Settings.skipBack else Settings.skipFwd)
            return
        }
        lastTap = t to side
        // the middle has no double tap to wait for
        if (side == 0) { if (visible) visible = false else wake(); return }
        scope.launch { delay(320); if (lastTap.first == t && tray == null) { if (visible) visible = false else wake() } }
    }

    fun togglePlay() { if (paused) play() else player.pause(); wake(stay = paused) }
    private fun play() { if (player.playbackState == Player.STATE_IDLE) player.prepare(); player.play() }

    /** An on-demand file only exists up to the downloaded point: seeking past it would just stall, so stop just short of it. */
    fun limit(sec: Double): Double {
        if (pb.downloaded <= 0 || pb.downloaded >= 99.95 || pb.duration <= 0) return sec
        val mx = max(0.0, pb.duration * pb.downloaded / 100 - 20)
        return if (sec > mx && sec > now) max(now, mx) else sec
    }

    fun seekTo(sec: Double, show: Boolean = true) {
        if (pb.isLive) return
        val t = max(0.0, min(limit(sec), if (total > 0) total else sec))
        player.seekTo((t * 1000).toLong())
        position = t
        if (show) wake(stay = paused)
    }

    fun skip(d: Int) {
        if (pb.isLive) return
        val side = if (d > 0) 1 else -1; val run = skipRun.side == side && time() - skipRun.at < 800
        val to = max(0.0, min(limit((if (run) skipRun.to else now) + d), if (total > 0) total else Double.MAX_VALUE))
        skipRun = Run(side, (if (run) skipRun.sum else 0) + d, to, time())
        // skipping from the picture leaves the controls as they are
        seekTo(to, show = visible)
        showFlash((if (d > 0) "+" else "−") + "${abs(skipRun.sum)}s", side)
        tick(HapticFeedbackConstants.CLOCK_TICK)
    }

    fun tick(kind: Int) { view.performHapticFeedback(kind) }

    fun showFlash(t: String, side: Int = 0) {
        val f = Flash(t, side)
        flash = f
        // an older flash's timer must not clear a newer flash early
        scope.launch { delay(700); if (flash === f) flash = null }
    }

    suspend fun reopen(sub: Int = pb.subIndex, audio: Int = pb.audioIndex, bitrate: Int = pb.maxBitrate, label: String = "Changing…") {
        val at = if (opening) position else now
        // the new stream keeps this one's paused state; swap() reads and clears this
        keepPaused = paused && !opening && player.playbackState != Player.STATE_IDLE
        swapMsg = label
        try { pb.open(pb.itemId, at, sub, audio, bitrate) } catch (e: Exception) {
            if (e is CancellationException) throw e
            keepPaused = false
            // nothing plays behind this (it had already failed): said on the screen, with its button
            if (player.playbackState == Player.STATE_IDLE) { fail(videoError(e), e is IOException); return }
            swapMsg = "Could not change that"; delay(2500); swapMsg = ""
        }
    }

    fun chooseSpeed(s: Float) { speed = s; player.setPlaybackSpeed(s); tick(HapticFeedbackConstants.CLOCK_TICK) }
    fun chooseQuality(v: Int) { closeTray(); Settings.videoBitrate = v; scope.launch { reopen(bitrate = v, label = "Changing quality…") } }
    fun chooseAudio(index: Int) {
        closeTray()
        // the file has it and the phone can play it: changed on the spot
        if (pb.source?.transcode == false && soundTrack(index)?.isTrackSupported(0) == true) { pb.audioIndex = index; pickSound(); return }
        scope.launch { reopen(audio = index, label = "Changing audio…") }
    }
    fun favourite() { fav = !fav; val on = fav; val id = pb.itemId; App.main { if (!Api.setFavourite(id, on) && fav == on) fav = !on } }
    fun rotate() { landscapeLock = !landscapeLock }

    // MARK: subtitles and segments

    private suspend fun loadCues(s: MStream?) {
        cueReq += 1
        val mine = cueReq
        if (s == null) { cues = emptyList(); return }
        val got = pb.cues(s)
        // a later subtitle choice (or another episode) made while this one downloaded wins
        if (mine == cueReq) cues = got ?: emptyList()
    }

    suspend fun chooseDefaultSub() {
        val m = pb.ms ?: return
        if (chosenFor == pb.itemId) return
        chosenFor = pb.itemId
        val i = pickDefaultSub(m.subs, m.audio, m.defaultAudio, m.defaultSub)
        val st = m.subs.firstOrNull { it.index == i } ?: return
        if (st.isText == false) { if (pb.subIndex != i) reopen(sub = i) } else { textSub = i; loadCues(st) }
    }

    fun chooseSub(i: Int) { closeTray(); scope.launch {
        val st = pb.ms?.subs?.firstOrNull { it.index == i }
        val burning = pb.subIndex > -1
        cueReq += 1
        if (i == -1) { textSub = -1; cues = emptyList(); if (burning) reopen(sub = -1); return@launch }
        if (st?.isText == false) { textSub = -1; cues = emptyList(); reopen(sub = i) } else { textSub = i; loadCues(st); if (burning) reopen(sub = -1) }
    } }

    suspend fun loadSegments() {
        segs = emptyList()
        if (pb.isLive || pb.itemId.isEmpty()) return
        segs = pb.segments() // (cancelled when the episode changes: an old answer does not land on the new one)
    }

    fun segLabel(t: String) = if (t == "Outro") "Credits" else if (t in listOf("Intro", "Recap", "Preview")) t else "Segment"
    private fun action(t: String) = when (t) { "Intro" -> Settings.segIntro; "Outro" -> Settings.segOutro; "Recap" -> Settings.segRecap; "Preview" -> Settings.segPreview; else -> "none" }
    fun skipSegment(s: VSegment) { player.seekTo((s.end * 1000).toLong()); position = s.end; skipSeg = null; showFlash("Skipped ${segLabel(s.type)}"); DebugLog.log("video", "skipped ${s.type}") }

    private val credits: VSegment? get() = segs.lastOrNull { it.type == "Outro" }
    /** How long the card counts (no credits marked: the last 15 seconds play out) */
    val cardTotal: Double get() = if (credits == null) 15.0 else 10.0
    /** null when it waits to be tapped */
    val cardLeft: Double? get() { val c = cardT; return if (!Settings.autoNext || c == null) null else if (credits == null) max(0.0, pb.duration - position) else max(0.0, cardTotal - c) }
    fun stayForCredits() { cardOff = true; cardT = null }

    /** Puts the next-episode card up as the credits start, counts it down while the picture plays, and moves on. True while these are
     *  credits the card covers. Not when a scene follows them (the skip button takes you there instead). */
    private fun nextUp(t: Double): Boolean {
        val n = pb.nextId
        if (n == null || pb.isLive || pb.duration <= 60 || playErr.isNotEmpty() || Settings.segOutro == "none" || stopped || opening) { cardT = null; return false }
        val o = credits
        val zone = if (o != null) Settings.segOutro == "ask" && t >= o.start && t < pb.duration && pb.duration - o.end < 20 else t >= pb.duration - 15 && t < pb.duration
        if (!zone) { cardT = null; cardOff = false; return false }
        if (cardOff) return true
        val c = cardT ?: run { cardT = 0.0; DebugLog.log("video", "next card"); return true }
        if (playing && !buffering && tray == null && scrub == null && slide == Slide.none) cardT = c + 0.5
        if (Settings.autoNext && o != null && (cardT ?: 0.0) >= cardTotal) go(n, finished = true)
        return true
    }

    /** twice a second: the card, and the parts to skip */
    private fun tick() {
        if (opening) return
        val t = now
        val covered = nextUp(t)
        if (segs.isEmpty()) return
        val seg = segs.firstOrNull { t >= it.start && t < it.end - 1 } ?: run { skipSeg = null; return }
        val act = action(seg.type); val key = seg.type + seg.start
        if (act == "auto" && key !in shown) { shown += key; skipSegment(seg) }
        else if (covered && seg.type == "Outro") skipSeg = null // the next-episode card stands in for the button
        else if (act == "ask" && key !in shown) {
            shown += key
            skipSeg = seg
            scope.launch { delay(7000); if (skipSeg == seg) skipSeg = null }
        }
    }

    // MARK: the glass bar

    fun open(t: VTray) { wake(stay = true); tray = t; if (t == VTray.similar) scope.launch { pb.loadSimilar() } }
    fun closeTray() { tray = null; wake(stay = !playing) }

    private fun showHint() { hint = true; scope.launch { delay(9000); hint = false } }

    // MARK: touches on the picture

    /** how much larger the picture is once it covers the whole screen (1 when its shape is the screen's own) */
    fun fillScale(w: Float, h: Float): Float { if (w <= 0 || h <= 0) return 1f; val a = aspect / (w / h); return max(a, 1 / a) }

    fun rest() {
        if (!playing || pb.isLive || pinch != null || slide != Slide.none) return
        fast = true
        player.setPlaybackSpeed(if (speed >= 2) 3f else 2f)
        tick(HapticFeedbackConstants.LONG_PRESS)
    }
    fun restEnd() { if (fast) { fast = false; fastEnded = time(); player.setPlaybackSpeed(speed) } }

    /** `m`: how far the fingers have moved apart */
    fun pinching(m: Float, most: Float) {
        val raw = (if (filled) most else 1f) * m
        // past either end it gives a little, and comes back
        pinch = if (raw > most) most + (raw - most) * 0.15f else if (raw < 1) 1 - (1 - raw) * 0.15f else raw
    }
    fun pinched(m: Float, most: Float) {
        val to = if (filled) m > 0.94f else m > 1.06f
        if (most > 1.02f && to != filled) { showFlash(if (to) "Fill screen" else "Whole picture"); tick(HapticFeedbackConstants.CLOCK_TICK) }
        filled = to; pinch = null
    }

    private fun window(f: (android.view.WindowManager.LayoutParams) -> Unit) { val a = activity.window.attributes; f(a); activity.window.attributes = a }
    /** the screen's brightness as the eye sees it, 0 to 1 (the window's own number is not even: half of it looks like three quarters) */
    private fun brightness(): Float {
        val own = activity.window.attributes.screenBrightness
        if (own >= 0) return sqrt(own)
        val most = activity.resources.let { r -> r.getIdentifier("config_screenBrightnessSettingMaximum", "integer", "android").let { if (it != 0) runCatching { r.getInteger(it) }.getOrDefault(255) else 255 } }
        return sqrt((Sys.getInt(activity.contentResolver, Sys.SCREEN_BRIGHTNESS, 128) / most.toFloat()).coerceIn(0f, 1f))
    }

    /** the first move of a finger decides what the slide is for. `edge`: it began at the top or bottom of the screen, which is Android's */
    fun slideBegan(dx: Float, dy: Float, x: Float, w: Float, edge: Boolean) {
        if (edge || tray != null || hint) slide = Slide.other
        else if (abs(dx) > abs(dy)) {
            if (pb.isLive || pb.duration <= 0) { slide = Slide.other; return }
            slide = Slide.scrub; scrubFrom = now to visible; barOnly = !visible
            tick(HapticFeedbackConstants.CLOCK_TICK)
            wake(stay = true)
        } else if (x < w * 0.35f) { slide = Slide.bright; brightFrom = brightness(); brightJob?.cancel() }
        else slide = if (dy > 0) Slide.pull else Slide.other
    }
    fun sliding(dx: Float, dy: Float, w: Float, h: Float) {
        when (slide) {
            Slide.bright -> { val b = (brightFrom - dy / (h * 0.7f)).coerceIn(0f, 1f); bright = b; window { it.screenBrightness = b * b } }
            Slide.pull -> pull = max(0f, dy)
            // the whole width is a quarter of the film, between a minute and a half and ten minutes: finer than the bar
            Slide.scrub -> { val span = min(pb.duration, (pb.duration / 4).coerceIn(90.0, 600.0)); scrub = limit((scrubFrom.first + dx / w * span).coerceIn(0.0, pb.duration)) }
            else -> {}
        }
    }
    /** `whole`: the finger came off by itself (a slide the system cut short changes nothing); `fall`: how far down it was heading */
    fun slideEnded(whole: Boolean, dy: Float, fall: Float, h: Float) {
        val was = slide
        val close = whole && was == Slide.pull && (dy > h * 0.3f || fall > h * 0.8f)
        if (was == Slide.scrub) {
            if (whole) scrub?.let { seekTo(it, show = false) }
            scrub = null
            // back to how it was: only the bar came up for this
            if (scrubFrom.second) { slide = Slide.none; wake(stay = !playing) } else {
                hideJob?.cancel()
                hideJob = scope.launch { delay(700); visible = false; delay(300); barOnly = false }
            }
        }
        slide = Slide.none
        if (close) { exit(); return }
        pull = 0f
        if (bright != null) { brightJob?.cancel(); brightJob = scope.launch { delay(500); bright = null } }
    }

    // MARK: lock

    fun lock() { locked = true; tick(HapticFeedbackConstants.LONG_PRESS); showUnlock() }
    fun unlock() { locked = false; unlockShown = false; wake(stay = !playing) }
    fun showUnlock() { unlockShown = true; unlockJob?.cancel(); unlockJob = scope.launch { delay(3000); unlockShown = false } }

    /** Android's back: out of what is open first */
    fun back() { if (playErr.isNotEmpty()) exit() else if (locked) showUnlock() else if (hint) hint = false else if (tray != null) closeTray() else exit() }
}
