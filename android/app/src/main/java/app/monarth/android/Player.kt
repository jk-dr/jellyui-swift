package app.monarth.android

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.ParserException
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.ClippingMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.mp3.Mp3Extractor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import okhttp3.Request
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** The music player: a queue played by ExoPlayer, with the notification and lock-screen controls (PlaybackService). The queue is
 *  the app's own; the player itself holds only the playing song and the next one, waiting behind it. Used on the main thread. */
@OptIn(UnstableApi::class)
object PlayerModel {
    private var queueS by mutableStateOf<List<Item>>(emptyList())
    var queue: List<Item> get() = queueS; set(v) { queueS = v; needPrep(); queueRev++; saveSoon(); Together.changed() }
    var index by mutableIntStateOf(0)
    private var sounds by mutableStateOf(false)
    var isPlaying: Boolean
        get() = sounds
        set(v) {
            if (v != sounds) tellPlace()
            sounds = v; litJob?.cancel()
            if (v || !wantsPlay) lit = v
            // not paused by the person: a skip within the song stops the sound for a moment, and the screen went dark for it
            else litJob = App.main { delay(900); if (!sounds) lit = false }
        }
    /** the full screen is bright (playing, or about to go on) or dimmed (paused) */
    var lit by mutableStateOf(false); private set
    private var litJob: Job? = null
    /** updated about twice a second, for bars and labels */
    var position by mutableStateOf(0.0)
    var duration by mutableStateOf(0.0)
    var showFull by mutableStateOf(false)
    /** the full screen covers everything: what is under it stops moving */
    var covered by mutableStateOf(false)
    var loading by mutableStateOf(false)
    /** meant to be playing but waiting on the network: the time has stopped, so the lyrics and the backdrop stop with it, while the
     *  buttons still show Pause (it carries on by itself once the sound comes back) */
    var stalled by mutableStateOf(false)
    private var repeatS by mutableStateOf("off")
    /** off, all, one */
    var repeatMode: String get() = repeatS; set(v) { repeatS = v; needPrep(); tell() }
    var shuffleOn by mutableStateOf(false)
    /** bumped by every seek: the lyrics re-sync to it at once */
    var seeks: Int get() = seeksS; set(v) { seeksS = v; tellPlace() }
    private var seeksS by mutableIntStateOf(0)
    /** counts seeks as they BEGIN (seeks counts them as they land) */
    var seekStarts by mutableIntStateOf(0)
    /** the last song change was the song ending (the backdrop and colours cross-fade); a skip, a jump or a tap changes at once */
    var smoothChange by mutableStateOf(true)
    val current: Item? get() = queue.getOrNull(index)
    val next: Item? get() = queue.getOrNull(index + 1)

    /** where the queue gets its next songs */
    var more: QueueMore? = null
    /** set while a film is playing: the notification, the headset and the lock screen then go to it */
    var video: Player? = null; set(v) { field = v; PlaybackService.show(v) }

    /** where a seek is going: shown (by `now`) until the player is really there, so the bar and the lyrics do not flick back first */
    private var seekTarget: Double? = null
    private var seekToken = 0
    private var pendingStart: Double? = null
    private var fetchingMore = false
    /** the person wants sound (set by play, cleared by pause / stop) */
    var wantsPlay = false; private set
    /** songs in a row that would not play: after a few the queue stops skipping (no signal would otherwise drain the whole queue) */
    private var failedInARow = 0
    /** seconds of this song that really played; and the song last opened again because it ended far too early */
    private var movedOn = 0.0
    private var cutShort: String? = null

    /** How long a song really is: a player can read an MP4 made in pieces as twice its length. The server's is taken then. */
    fun length(d: Double, it: Item): Double = if (it.seconds > 5 && d > it.seconds * 1.05 + 2) it.seconds else d

    /** A song that says it ended though much of it is left was cut short: it is opened again from there, once. Songs that end as soon as
     *  they start stop the queue after a few (it ran through to its last song, one after the other). */
    private fun endedEarly(): Boolean {
        val it = current ?: return false
        if (it.seconds <= 20 || cur == null) return false
        val at = exoNow
        if (at >= it.seconds - maxOf(10.0, it.seconds * 0.1)) { cutShort = null; return false }
        // (played to the end of what there is: the song is only shorter than the server says)
        val left = exo.duration.let { d -> if (d == C.TIME_UNSET) 99.0 else (d - exo.currentPosition) / 1000.0 }
        if (movedOn >= 3 && left < 1) return false
        DebugLog.log("player", "ended at ${at.toInt()} of ${it.seconds.toInt()} s, heard ${movedOn.toInt()} s${if (cutShort == it.id) ", again" else ""}")
        if (cutShort != it.id) { cutShort = it.id; load(autoplay = wantsPlay, at = maxOf(0.0, at)); return true }
        if (movedOn >= 3) return false
        if (++failedInARow < 3) return false
        loading = false; wantsPlay = false; load(autoplay = false)
        return true
    }
    /** bumped when the queue is replaced: a fetch started for the old queue then adds nothing to the new one */
    private var queueGeneration = 0
    /** the song ended at the end of the queue while more songs were on their way (the value is `auto`) */
    private var pendingEnd: Boolean? = null
    private var triedUniversal = false

    private val ui = Handler(Looper.getMainLooper())

    /** One song in the player: what it is played from, and what goes with it. */
    private class Track(val it: Item, val url: String, val file: File?, val tee: StreamTee?, val gate: Gate?, /** it runs out of the song before it (Crossfade.kt) */ val join: MixJoin? = null, val clip: File? = null) {
        val key = "t${++made}"
        /** (a join) its own song is the one on the screen */
        var shown = join == null
        /** when it becomes that, in the clip: as the cover, the name and the lyrics change over, where that is known (the full screen says it) */
        var turn: Double? = null
        val turnAt: Double get() = turn ?: join?.switchAt ?: 0.0
        /** seconds of the song when the player is at `t`: until `shown`, of the song before it */
        fun place(t: Double) = join?.let { if (shown) it.wordsSecond(t + JoinedSound.START) else it.steadyFirst(t + JoinedSound.START) } ?: t
        /** the same `d` seconds on: never past the moment the next song is shown */
        fun place(t: Double, d: Double) = if (join != null && !shown) join.first(minOf(t + JoinedSound.START + d, turnAt - 0.001)) else place(t + d)
        /** where second `s` of the song is in what plays */
        fun spot(s: Double) = join?.let { s - it.inB + it.joinB - JoinedSound.START } ?: s
        companion object { var made = 0 } }
    private var cur: Track? = null
        set(v) { if (v?.join != null && v !== field) eqFrom = field?.it?.id; field = v; equalise() }
    private var prepared: Track? = null
        set(v) { field = v; equalise() }
    private var eqFrom: String? = null
    private var eqJob: Job? = null
    /** The equaliser goes over to the bands of what plays now; through a join, from the first song's to the second's as the songs do. */
    fun equalise() {
        val c = cur ?: return
        val b = Settings.bands(c.it.id); val a = if (c.join != null) Settings.bands(eqFrom) else b
        // (a join that comes next begins with the song that plays now)
        val next = prepared?.let { if (it.join != null) b else Settings.bands(it.it.id) }
        // (the sound is worked on a little before it is heard)
        val k = if (a == b) 1.0 else clipAt(0.3)?.let { (j, t) -> j.share(t) } ?: if (c.shown) 1.0 else 0.0
        eq.set(if (k >= 1) b else a.indices.map { a[it] + (b[it] - a[it]) * k }, next)
        if (a != b && k < 1 && eqJob?.isActive != true) eqJob = App.main { while (cur === c && Settings.bands(eqFrom) != Settings.bands(c.it.id)) { delay(100); equalise(); if (c.shown && clipAt(0.3) == null) break } }
    }
    private val tracks = mutableListOf<Track>()
    /** the playing song has been ready to play (before that it is still opening) */
    private var opened = false
    /** the playing song stopped with an error */
    private var broke = false
    private val clock = PlayClock()

    /** what plays: the phone's own player, or a television's while one is connected (playOn) */
    private var made: Player? = null
    private var phone: ExoPlayer? = null
    private val exo: Player get() = made ?: build().also { made = it; phone = it }
    private val onTv: Boolean get() = made is TvPlayer
    private val joiner = Joiner()
    private val eq = EqSound()
    /** (a test listens to what goes out) */
    fun tap(f: ((ShortArray, Int) -> Unit)?) { joiner.tap = f }
    private val sound = object : DefaultRenderersFactory(App.ctx) {
        override fun buildAudioSink(c: android.content.Context, float: Boolean, params: Boolean): AudioSink =
            DefaultAudioSink.Builder(c).setEnableFloatOutput(float).setEnableAudioOutputPlaybackParameters(params).setAudioProcessorChain(JoinerChain(joiner, eq)).build()
    }
    private fun build(): ExoPlayer = ExoPlayer.Builder(App.ctx, sound).setLooper(Looper.getMainLooper())
        .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true) // calls and other apps
        .setHandleAudioBecomingNoisy(true) // headphones out: the sound must not carry on out of the phone's speaker
        .setWakeMode(C.WAKE_MODE_NETWORK)
        // start as soon as the first piece of the song is in
        .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(50_000, 50_000, 250, 1000).setPrioritizeTimeOverSizeThresholds(true).build())
        .build().apply {
            trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
            addListener(Events)
        }

    /** several changes to the player made as one: what it says in between is not listened to */
    private var quiet = 0
    private inline fun quietly(f: () -> Unit) { quiet++; try { f() } finally { quiet-- } }

    private object Events : Player.Listener {
        override fun onMediaItemTransition(m: MediaItem?, reason: Int) {
            val p = prepared
            if (quiet == 0 && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && p != null && m?.mediaId == p.key) movedOn(p)
        }
        override fun onPlaybackStateChanged(state: Int) {
            if (quiet > 0) return
            when (state) { Player.STATE_READY -> ready(); Player.STATE_ENDED -> if (cur != null && !broke && !endedEarly()) nextSong(auto = true) }
        }
        override fun onPlayWhenReadyChanged(on: Boolean, reason: Int) {
            // another app took the audio for good, or the headphones came out
            if (!on && (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS || reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY)) pause()
            // paused or played with the television's own remote
            if (quiet == 0 && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE && on != wantsPlay) { if (on) play() else pause() }
        }
        override fun onPlaybackSuppressionReasonChanged(reason: Int) {
            interrupted = reason == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS
            // (a call on the host's phone: everybody waits, and goes on after it)
            if (interrupted && Together.host && !Together.away) { calledAway = true; Together.stopHere() } else if (!interrupted && calledAway) { calledAway = false; if (Together.away) Together.goOn() }
        }
        private var calledAway = false
        override fun onTracksChanged(t: Tracks) {
            // a file with no sound this phone can play (ALAC): the player would run through it in silence
            if (quiet == 0 && !t.isEmpty && !t.isTypeSelected(C.TRACK_TYPE_AUDIO)) cur?.let { failed(it, null) }
            else t.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }?.let { g -> made?.currentMediaItem?.mediaId?.let { k -> listOfNotNull(cur, prepared).firstOrNull { it.key == k }?.let { learn(it, g.getTrackFormat(0)) } } }
        }
        override fun onPlayerError(e: PlaybackException) { if (quiet == 0) cur?.let { failed(it, e) } }
        override fun onEvents(p: Player, e: Player.Events) { if (quiet == 0) changed() }
    }

    private val exoNow: Double get() = made?.let { val t = it.currentPosition / 1000.0; cur?.place(t) ?: t } ?: 0.0
    /** the exact place now, for the lyrics (not state) */
    val now: Double get() {
        if (atEnd) return if (duration > 0) duration else current?.seconds ?: 0.0
        seekTarget?.let { return it }
        val p = made
        if (p == null || cur == null || !opened) return position
        val t = clock.read(p.currentPosition / 1000.0, System.nanoTime(), p.isPlaying)
        return cur?.place(t) ?: t
    }
    /** a song that comes in cut up, or not at all yet: the place it will play on from (null: it plays) */
    fun lead(song: String?): Double? {
        val x = blend ?: return null
        if (song == null || song != x.b.id || x.a.id == song) return null
        val (j, t) = clipAt(Lyr.ahead) ?: return null
        return if (t < j.starts) j.second(j.starts) else null
    }
    /** the place in this song from which its singer is silent in the join under way (null: sung on) */
    fun hush(song: String?): Double? = blended?.takeIf { song != null && it.a.id == song && it.b.id != song && cur?.join === it.join }?.join?.hush
    /** the bar of this song that repeats in the join under way, and whether it is going round (`d` seconds from now) */
    fun loop(d: Double): Pair<MixJoin.Loop, Boolean>? {
        val c = cur ?: return null; val p = made ?: return null; val l = c.join?.loop ?: return null
        if (c.shown || seekTarget != null) return null
        return l to (p.currentPosition / 1000.0 + JoinedSound.START + d >= l.clip)
    }
    /** the place in the song `d` seconds from now. In a join that isn't `now` + d: the first song may repeat its last bar */
    fun ahead(d: Double): Double {
        val p = made; val c = cur
        if (seekTarget != null || p == null || c?.join == null || !opened) return now + d
        return c.place(clock.read(p.currentPosition / 1000.0, System.nanoTime(), p.isPlaying), d)
    }

    init {
        // (after whoever asked for the player has it: this may be a screen being drawn)
        ui.post {
            // a play cut short last time (the app was closed mid-song) is reported now
            Prefs.string("scorePending")?.split("|")?.let { p ->
                Prefs.set("scorePending", null)
                val h = p.getOrNull(1)?.toDoubleOrNull(); val d = p.getOrNull(2)?.toDoubleOrNull()
                if (h != null && d != null) Scores.reportPlay(p[0], h, d)
            }
            Scores.refresh(force = true)
            ScoreOutbox.flush()
            // a song that stopped when the connection dropped starts again where it stopped
            Net.onBack { recover(always = true) }
            Front.onLeave { save() }
        }
    }

    /** What the player is doing changed: what the screens and the notification show. */
    /** how good each song sounds, as it is played here (read from the sound itself, so a song the server converts says what is heard) */
    val tones = androidx.compose.runtime.mutableStateMapOf<String, SoundTone>()
    private fun learn(t: Track, f: androidx.media3.common.Format) {
        // (out of a mix the sound is the clip's: the song's own is read from its file)
        val id = t.it.id
        App.main {
            val x = if (t.join == null) f else withContext(Dispatchers.IO) { t.file?.let(SoundTone::of) } ?: return@main
            // (not every file says its rate, and a stream only once it is saved: the file's size says it)
            for (wait in listOf(0L, 3000, 8000, 20_000)) {
                delay(wait)
                val secs = t.it.seconds
                val rate = x.averageBitrate.takeIf { it > 0 } ?: x.bitrate.takeIf { it > 0 } ?: withContext(Dispatchers.IO) { (t.file ?: SongCache.cached(id))?.length() }?.takeIf { secs > 1 }?.let { (it * 8 / secs).toInt() } ?: 0
                SoundTone.of(x.sampleMimeType, x.sampleRate, rate)?.let { tones[id] = it; DebugLog.log("tone", "${it.text} (${x.sampleMimeType}, ${x.sampleRate}, $rate)"); return@main }
            }
        }
    }

    private fun changed() {
        val p = made ?: return
        if (p.isPlaying) {
            isPlaying = true; stalled = false; waitJob?.cancel(); startTicks()
            cur?.let { if (heardLog != it.key) { heardLog = it.key; DebugLog.log("player", "playing ${it.it.id} at ${exoNow.toInt()} s (${if (it.file != null) "saved" else if (it.tee != null) "saving" else "stream"})") } }
        } else if (p.playWhenReady && p.playbackState == Player.STATE_BUFFERING && !interrupted) waiting()
        else { isPlaying = false; stalled = holding || (wantsPlay && seekWhenSaved != null); waitJob?.cancel() }
        tell()
    }

    private var heardLog = ""
    private var ticks: Job? = null
    private var lastReport = 0L
    private var lastSave = 0L
    private fun clockMs() = SystemClock.elapsedRealtime()
    private fun startTicks() {
        if (ticks?.isActive == true) return
        ticks = App.main {
            while (made?.isPlaying == true) {
                if (seekTarget == null && !holding && !broke) position = now
                sampleHeard()
                if (clockMs() - lastSave > 5000) { lastSave = clockMs(); saveSoon() } // the place in the song, kept every 5 s
                PlaybackService.face.checkClock()
                if (clockMs() - lastReport > 10_000) { report("Progress"); lastReport = clockMs() }
                delay(500)
            }
        }
    }

    // MARK: queue

    /** the queue is being replaced: a fetch still running for the old one must not add to the new one */
    private fun resetQueueState() { queueGeneration++; fetchingMore = false; pendingEnd = null }

    /** (Plugin.startRadio) */
    fun radio(song: Item, rest: List<Item>, more: QueueMore?) {
        if (current?.id != song.id) { play(listOf(song) + rest, more = more); return }
        if (rest.isEmpty()) return
        resetQueueState()
        this.more = more
        queue = queue.take(index + 1) + rest
    }

    fun play(songs: List<Item>, at: Int = 0, more: QueueMore? = null, shuffle: Boolean = false) {
        if (songs.isEmpty()) return
        if (Together.on) { if (shuffle) flashShuffle(); Together.replace(songs, at.coerceIn(0, songs.size - 1), more); return }
        report("Stopped")
        resetQueueState()
        smoothChange = false
        this.more = more
        val want = at.coerceIn(0, songs.size - 1)
        if (shuffle) flashShuffle()
        queue = songs
        // offline, a song not saved on the phone is passed over for the next one that is
        val first = playableIndex(want, 1)
        if (first == null) { index = want; stop(); Confirm.ask(Notice("You're offline", "None of these songs are saved on this phone.")); return }
        index = first
        load()
    }

    /** The first song from `i` (going by `step`) that can play now: offline, only songs saved on the phone. */
    fun playableIndex(i: Int, step: Int): Int? {
        var j = i
        while (j in queue.indices) { if (Net.playable(queue[j])) return j; j += step }
        return null
    }

    /** A shuffled queue that keeps topping itself up with fresh songs as it runs low. */
    fun shuffle(songs: List<Item>, more: QueueMore? = null) = play(songs.shuffled(), 0, more, shuffle = true)

    /** Starts playing a handful of songs at once, then fetches the rest in the background and adds them, mixed, behind them. */
    fun shuffleQuick(first: List<Item>, rest: suspend () -> List<Item>, more: QueueMore? = null) {
        shuffle(first, more)
        val gen = queueGeneration
        App.main {
            val got = attempt { rest() } ?: emptyList()
            // a new queue was started meanwhile: these songs belong to the old one
            if (gen == queueGeneration) { add(got.shuffled()); carryOn() }
        }
    }

    private fun add(got: List<Item>) {
        val have = queue.map { it.id }.toMutableSet()
        val fresh = got.filter { have.add(it.id) }
        if (fresh.isNotEmpty()) queue = queue + fresh
    }
    private fun carryOn() { pendingEnd?.let { auto -> pendingEnd = null; val on = wantsPlay; nextSong(auto); if (auto && !on) pause() } } // (paused meanwhile: it stays so)

    /** Shuffle is an action, not a mode: it mixes the songs still to come once, and its button lights for a moment */
    fun toggleShuffle() { shuffleUpcoming(); flashShuffle() }

    private var flash: Job? = null
    /** `shuffleOn` only drives the button's pulse */
    private fun flashShuffle() { flash?.cancel(); shuffleOn = true; flash = App.main { delay(220); shuffleOn = false } }

    /** Shuffle the songs still to come (the one playing and those already played stay where they are). */
    fun shuffleUpcoming() { if (index + 1 < queue.size) queue = queue.take(index + 1) + queue.drop(index + 1).shuffled() }

    fun cycleRepeat() { if (Together.press("repeat", mapOf("repeat" to when (repeatMode) { "off" -> "all"; "all" -> "one"; else -> "none" }))) return; repeatMode = when (repeatMode) { "off" -> "all"; "all" -> "one"; else -> "off" } }

    private fun topUp() {
        val m = more ?: return
        if (fetchingMore || !Together.fills) return
        fetchingMore = true
        val gen = queueGeneration
        App.main {
            val got = attempt { m.next() } ?: emptyList()
            // the queue was replaced while this fetch ran: its songs belong to the old queue
            if (gen != queueGeneration) return@main
            add(got)
            fetchingMore = false
            carryOn()
        }
    }
    fun moreQueue() = topUp()

    fun jump(to: Int, auto: Boolean = false) {
        if (to !in queue.indices || !Net.playable(queue[to])) return
        if (!auto && Together.jump(to)) return
        smoothChange = auto
        report("Stopped", ended = auto)
        index = to
        load()
    }

    /** Plays a song now, put in right after the playing one; the songs queued behind it stay. */
    fun playNow(it: Item) {
        if (Together.guest) { Together.add(it, if (Together.may) "now" else "last"); return }
        if (queue.isEmpty() || current == null) { play(listOf(it)); return }
        queue = queue.take(index + 1) + it + queue.drop(index + 1)
        jump(index + 1)
    }

    fun addToQueue(songs: List<Item>) { if (Together.guest) for (s in songs) Together.add(s, "last") else if (queue.isEmpty()) play(songs) else if (songs.isNotEmpty()) { queue = queue + songs; if (awaiting) nextSong() } }

    fun playNext(song: Item) {
        if (Together.guest) { Together.add(song, "next"); return }
        if (queue.isEmpty()) { play(listOf(song)); return }
        val i = nextSpot
        queue = queue.take(i) + song + queue.drop(i)
        if (awaiting) nextSong()
    }
    /** right after the playing song; in a join after the one coming in, which plays on in any case */
    private val nextSpot get() = minOf(queue.size, index + if (cur?.shown == false && next?.id == cur?.it?.id) 2 else 1)

    /** A guest's song that is to come next: after those asked for earlier that still wait there. */
    fun guestNext(song: Item) {
        if (queue.isEmpty()) { play(listOf(song)); return }
        var i = nextSpot
        while (i < queue.size && Invite.before(queue[i], song)) i++
        queue = queue.take(i) + song + queue.drop(i)
        if (awaiting) nextSong()
    }

    /** a song dragged to another place in the queue; the playing one plays on */
    fun move(from: Int, to: Int) {
        if (from !in queue.indices || to !in queue.indices || from == to) return
        index = when { index == from -> to; index in (from + 1)..to -> index - 1; index in to until from -> index + 1; else -> index }
        queue = queue.toMutableList().apply { add(to, removeAt(from)) }
    }

    fun remove(at: Int) {
        if (at !in queue.indices) return
        if (at == index) {
            // the playing song: the next one takes its place (the end of the queue stops playback)
            report("Stopped")
            smoothChange = false
            queue = queue.toMutableList().apply { removeAt(at) }
            // (offline, songs not saved on the phone are skipped, as at the end of a song)
            val j = playableIndex(index, 1)
            if (j == null) { queue = emptyList(); stop(); return }
            index = j
            load()
            return
        }
        if (at < index) index -= 1
        queue = queue.toMutableList().apply { removeAt(at) }
    }

    /** A song deleted from the server leaves the queue wherever it is. If it is the one playing, the next song plays; when nothing
     *  comes after it, playback stops and the queue is cleared. */
    fun removeEverywhere(id: String) {
        if (queue.none { it.id == id }) return
        val before = queue.take(index).count { it.id == id }
        val rest = queue.filter { it.id != id }
        if (current?.id != id) { index = maxOf(0, index - before); queue = rest; return }
        val from = index - before // the song that came after the deleted one (offline, the next that is saved)
        val at = rest.indices.firstOrNull { it >= from && Net.playable(rest[it]) }
        if (at == null) { stop(); return }
        report("Stopped")
        smoothChange = false
        empty()
        queue = rest
        index = at
        load()
    }

    fun clearUpcoming() {
        val c = current ?: return
        index = 0
        queue = listOf(c)
    }

    /** back at the start of the last song, stopped at the end of the queue: pressing play is a new play of it */
    private var parked = false
    /** and until then the bar stays at the end */
    private var atEnd = false
    /** the queue ran out while guests are invited: the screen says so, and the first song that is added plays at once */
    var awaiting by mutableStateOf(false); private set

    private fun waitForSongs() {
        report("Stopped", ended = true); load(autoplay = false); parked = true; atEnd = true; seeks++; smoothChange = true
        awaiting = true
        PlaybackService.start(); stayUp(); tell()
        DebugLog.log("player", "waiting for songs")
    }
    /** While it waits the phone must not fall asleep: the next guest's song is to start by itself. (Asked for again with every look.) */
    fun stayUp() { if (awaiting) awake(5 * 60_000) }
    /** nobody is invited any more */
    fun doneWaiting() { if (awaiting) { awaiting = false; tell() } }

    /** Only the playing song stays (in a join the one coming in too), and nothing is added by itself: the rest is the guests'. */
    fun emptyForGuests() {
        if (index !in queue.indices) return
        resetQueueState(); more = null; repeatMode = "off"
        val left = queue.drop(index).take(if (cur?.shown == false) 2 else 1)
        index = 0; queue = left
    }

    fun nextSong(auto: Boolean = false) {
        if (!auto && Together.press("next")) return
        // (the finished song is loaded again)
        if (auto && repeatMode == "one") { report("Stopped", ended = true); load(); return }
        // the next song that can play (offline, songs not saved on the phone are skipped)
        playableIndex(index + 1, 1)?.let { jump(it, auto); return }
        // at the end of an endless queue: wait for the songs on their way (topUp carries on from here)
        if (fetchingMore) { pendingEnd = auto; awake(30_000); return }
        val first = if (repeatMode == "all") playableIndex(0, 1) else null
        if (first != null) jump(first, auto)
        else if (Together.on) seeks++ // (the server says what comes after the last song)
        else if (Invite.hosting) waitForSongs()
        else if (auto) { report("Stopped", ended = true); load(autoplay = false); parked = true; atEnd = true; seeks++ } // back at its start, stopped
        else stop()
    }

    fun previous() {
        if (Together.press("previous")) return
        if (now <= 3 && index > 0) playableIndex(index - 1, -1)?.let { jump(it); return }
        // back to the start of this song, playing (also from a pause)
        seek(0.0)
        play()
    }

    fun toggle() {
        if (Together.toggle()) return
        // a song still being fetched, or waiting out a dropped connection, shows Pause though the player itself is stopped: the tap pauses it
        val p = made
        val on = if (warming || holding || stalled || pendingStart != null) wantsPlay else p != null && p.playWhenReady && !broke && !interrupted && p.playbackState != Player.STATE_IDLE
        if (on) pause() else play()
    }

    fun play() {
        if (current == null) return
        if (Together.goOn()) return
        awaiting = false
        wantsPlay = true
        gaveUp = 0
        PlaybackService.start()
        if (warming) { loading = true; tell(); return } // it starts by itself once its first bytes are in
        // the song failed (no connection) while it was paused: asked for again, from the same place
        if (cur == null || broke) { load(at = maxOf(0.0, seekTarget ?: position)); return }
        if (seekWhenSaved != null) { stalled = true; tell(); return } // waiting for the place it was sent to: it starts there
        if (pendingStart != null) { loading = true; tell(); return } // still opening part way in: it starts once it is there
        if (atEnd) { atEnd = false; seeks++ }
        if (parked) { parked = false; startHeard(cur!!); report("Playing") }
        sound()
        tell()
    }

    /** Starts the player, asking for the phone's audio again if a call had it. */
    private fun sound() { if (onTv && exo.playbackState == Player.STATE_IDLE) exo.prepare(); if (interrupted) { quietly { exo.pause() }; interrupted = false }; exo.play() }

    fun pause() {
        Together.stopHere() // (a film, headphones coming out: the others play on)
        wantsPlay = false
        if (warming || pendingStart != null) loading = false
        endHold()
        waitJob?.cancel()
        stalled = false
        sampleHeard()
        made?.pause()
        isPlaying = false
        if (seekTarget == null && opened && !broke) position = now
        saveSoon()
        tell()
    }

    fun seek(to: Double) {
        if (Together.seek(to)) {
            if (Together.holding) { seekToken++; seekTarget = maxOf(0.0, to); position = maxOf(0.0, to); seekStarts++; seeks++ }
            return
        }
        atEnd = false; awaiting = false
        val s = maxOf(0.0, to)
        sampleHeard()
        heardT = -1.0 // the next sample starts counting again from wherever the seek lands
        val mark = mixMark
        dropMix(); needPrep() // (made ready again from the new place)
        move(s)
        // it is still coming: its place on the bar stays (it went for as long as the join took to be ready again)
        if (mark != null && mark.id == current?.id && s < mark.from - 2) mixMark = mark
    }

    private fun move(s: Double) {
        if (cur?.join != null && !broke) {
            // out of the join: the song on the screen goes on from its own file
            seekStarts++; seeks++
            val f = current?.let { SongCache.cached(it.id) }
            if (f != null) reopen(s, f) else load(autoplay = wantsPlay, at = s)
            return
        }
        // The song isn't there yet: still being fetched (warming), waiting to be tried again (holding), stopped by an error, or still
        // opening. The place is kept and shown, and the song opens at it.
        val opening = cur != null && !opened
        if (warming || holding || opening || cur == null || broke) {
            if (warming) warmStart = s else if (opening && !broke) { pendingStart = s; quietly { exo.pause(); exo.seekTo((s * 1000).toLong()) }; loading = wantsPlay }
            seekToken++
            seekTarget = s; position = s
            seekStarts++; seeks++
            tell()
            return
        }
        seekWhenSaved = null
        // a song that is streaming can't skip to an exact place (an MP3 lands a little off, and the lyrics then run early or late):
        // it carries on from its saved copy, which can. Not saved yet: it moves over as soon as it is.
        val it = current
        if (it != null && onlineNow != it.id && !onFile) {
            val f = SongCache.cached(it.id)
            if (f != null) { seekStarts++; seeks++; reopen(s, f); return }
            realign = it.id
        }
        seekStarts++
        position = s
        if (it != null && onlineNow == it.id && it.id in savedOnline) reopen(s) else land(s)
        seeks++
        tell()
    }

    /** Moves the player to a place. Until it is really there, `now` says the place, so the bar and the lyrics stay on it. */
    private fun land(s: Double) {
        val tok = ++seekToken
        seekTarget = s
        val id = current?.id
        // (a song being converted, or still coming in without a length, can only be read from its start)
        if (!exo.isCurrentMediaItemSeekable && s > 0) { waitForPlace(s, tok); return }
        clock.reset()
        exo.seekTo((s * 1000).toLong())
        // an online song's file is still coming in on the server: the player can sit on such a seek without ever answering
        if (id != null && onlineNow == id) App.main {
            delay(2000)
            if (tok != seekToken || current?.id != id || seekTarget == null) return@main
            if (landed(s)) arrived() else waitForPlace(s, tok)
        }
    }

    private var askedAgain = -9
    private fun landed(s: Double): Boolean = exo.playbackState == Player.STATE_READY && abs(exoNow - s) < 1.5

    private fun arrived() {
        seekTarget = null; seekWhenSaved = null; stalled = false
        clock.reset()
        position = exoNow
        seeks++
        if (wantsPlay && !interrupted && !exo.playWhenReady) exo.play()
        tell()
    }

    /** The place can't be reached in what is loaded: the song stops there and waits, instead of playing on from the old place. An
     *  online song goes on from its library copy the moment it is saved (onSaved), a converted one from its saved copy (songSaved);
     *  any other is asked for again at that place. */
    private fun waitForPlace(s: Double, tok: Int) {
        val it = current ?: return
        val converted = onlineNow != it.id && cur?.tee?.noLength == true
        if (onlineNow != it.id && !converted) {
            // (once: then it plays from where it could get to)
            if (askedAgain == tok - 1 || !exo.isCurrentMediaItemSeekable) arrived() else { load(autoplay = wantsPlay, at = s); askedAgain = seekToken }
            return
        }
        if (it.id in savedOnline) { reopen(s); return }
        if (converted) SongCache.cached(it.id)?.let { f -> reopen(s, f); return }
        if (seekWhenSaved != null) return
        DebugLog.log("player", "waiting to be saved, to go to ${s.toInt()} s")
        seekWhenSaved = s
        exo.pause()
        isPlaying = false; stalled = wantsPlay; loading = false
        tell()
        // never saved: on from where it was, rather than silence
        App.main {
            delay(60_000)
            if (tok == seekToken && seekWhenSaved != null) { seekWhenSaved = null; stalled = false; arrived() }
        }
    }

    /** the playing song's own file on the phone is what plays (not a stream) */
    private val onFile: Boolean get() = cur?.file != null || onTv // (a television has no use for a file on the phone)
    /** the streaming song was skipped in: its saved copy takes over once it is in, so the lyrics line up */
    private var realign: String? = null
    /** (SongCache) a song was just saved on the phone */
    fun songSaved(id: String) {
        // the next song was going to be streamed, and nothing of it has come yet: from the phone, then
        prepared?.let { p -> if (p.it.id == id && p.file == null && (p.tee?.received ?: 0) == 0L && duration - now > 5) { dropPrepared(); prepareNext() } }
        if (next?.id == id && prepared == null) needPrep() // (an outside song that couldn't be loaded ahead until now)
        if (current?.id != id) return
        val place = seekWhenSaved
        if (place == null && realign != id) return
        realign = null
        if (onFile || (place == null && pendingStart != null)) return
        val f = SongCache.cached(id) ?: return
        seekWhenSaved = null
        reopen(place ?: now, f)
    }

    fun stop() {
        if (Together.on) Together.leave()
        report("Stopped")
        awaiting = false; atEnd = false
        resetQueueState()
        warmJob?.cancel(); warming = false
        endHold()
        waitJob?.cancel(); watchJob?.cancel()
        stalled = false
        more = null
        wantsPlay = false
        loading = false
        isPlaying = false
        pendingStart = null; seekTarget = null; seekToken++; seekWhenSaved = null; onlineNow = null
        empty()
        if (savedRev == -1) savedRev = 0 // the last queue, if there is one still to be brought back, goes too
        if (queue.isNotEmpty()) queue = emptyList() else saveSoon()
        index = 0
        position = 0.0
        duration = 0.0
        showFull = false
        tell()
    }

    fun toggleFavourite() { current?.let { Favs.toggle(it) } }

    // MARK: loading

    /** Where a song is played from: its saved copy, else a stream (`original`: the file as it is; otherwise what Android plays as it
     *  is, and anything else, ALAC above all, as an mp3). `ahead`: the next song, loaded before it plays; the request says so
     *  (`prefetch=1`) so the server doesn't take it as a play. */
    private fun source(it: Item, original: Boolean, ahead: Boolean = false): String? {
        val flag: Any? = if (ahead) 1 else null
        if (onTv && !original && !isOnline(it)) return Api.keyed("/Audio/${it.id}/universal", mapOf("userId" to Api.uid, "deviceId" to Session.deviceId, "container" to TvLogic.SONGS,
            "transcodingContainer" to "mp3", "transcodingProtocol" to "http", "audioCodec" to "mp3", "maxStreamingBitrate" to 10_000_000))
        // an online-only song: the plugin serves it on the plain stream; Discover songs not filed yet too
        if (original || isOnline(it)) return Api.keyed("/Audio/${it.id}/stream", mapOf("static" to true, "deviceId" to Session.deviceId, "prefetch" to flag))
        return Api.keyed("/Audio/${it.id}/universal", mapOf(
            "userId" to Api.uid, "deviceId" to Session.deviceId, "container" to "mp3,aac,m4a|aac,m4b|aac,mp4|aac,flac,wav,ogg,oga,opus,webm|opus,webm|vorbis",
            "transcodingContainer" to "mp3", "transcodingProtocol" to "http", "audioCodec" to "mp3", "maxStreamingBitrate" to 10_000_000, "prefetch" to flag,
        ))
    }

    /** A song for the player. A server stream of a song that is a file on the server goes through the app, so its bytes become the
     *  saved copy once all are in; a saved copy, an online song not saved yet, or saving turned off plays as it is. */
    private fun track(it: Item, url: String, file: File? = null, tee: Boolean = true, gate: Boolean = false): Track {
        val t = if (file == null && tee && !onTv && SongCache.enabled && !isOnline(it))
            StreamTee(url, StreamTee.file(), songClient, { SongCache.teeStarted(it.id) }, { f, mime -> SongCache.adopt(it, f, mime) }, { unsure -> SongCache.teeEnded(it.id, unsure) }) else null
        return Track(it, url, file, t, if (gate) Gate() else null).also { x -> tracks += x }
    }

    private fun media(t: Track): MediaSource {
        val from = DataSource.Factory {
            when { t.join != null -> JoinedSource(t.join, t.clip!!, t.file!!); t.file != null -> SavedSource(); t.tee != null -> TeeDataSource(t.tee)
                else -> OkHttpDataSource.Factory(songClient).createDataSource().let { d -> t.gate?.let { GatedDataSource(d, it) } ?: d } }
        }
        // a saved song is opened with exact timing: without it a skip in an MP3 lands up to a second from the time shown, and the
        // lyrics (which follow that time) are out for the rest of the song
        val ex = DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true).setDisableArtworkMetadata(true)
        if (t.file != null && t.join == null) ex.setMp3ExtractorFlags(Mp3Extractor.FLAG_ENABLE_INDEX_SEEKING)
        val again = object : DefaultLoadErrorHandlingPolicy(2) {
            override fun getRetryDelayMsFor(i: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
                if (t.tee != null || t.file != null || i.exception is HttpDataSource.InvalidResponseCodeException) C.TIME_UNSET else super.getRetryDelayMsFor(i)
        }
        val m = MediaItem.Builder().setMediaId(t.key).setUri(if (t.join != null) Uri.parse("join:${t.key}") else t.file?.let { Uri.fromFile(it) } ?: Uri.parse(t.url)).build()
        val src = ProgressiveMediaSource.Factory(from, ex).setLoadErrorHandlingPolicy(again).createMediaSource(m)
        // (its end can be moved while it plays: see cut)
        return if (Settings.crossfade && Mixes.supported) ClippingMediaSource.Builder(src).setEnableClippingInMediaPeriod(true).setAllowUnseekableMedia(true).build() else src
    }

    /** The song into the player, opened at a place. */
    private fun put(t: Track, ms: Long) {
        val p = exo
        if (p is ExoPlayer) { p.setMediaSource(media(t), ms); return }
        val w = TvLogic.song(t.it, t.url, Television.picture(Pic.square(t.it, 1000)), isOnline(t.it))
        p.setMediaItem(MediaItem.Builder().setMediaId(t.key).setUri(t.url).setMimeType(w.type).setTag(w).build(), ms)
    }

    /** The songs go to a television, from where they are (null: back to the phone, where they wait to be played: nobody is startled by a
     *  phone that starts by itself). Paused songs only load there once play is pressed: a film may have the television. */
    fun playOn(tv: Player?) {
        if (tv === made && tv != null || tv == null && !onTv) return
        val at = maxOf(0.0, seekTarget ?: if (warming) warmStart else now); val on = wantsPlay && tv != null
        if (tv == null && wantsPlay) pause()
        warmJob?.cancel(); warming = false
        endHold(); waitJob?.cancel(); stalled = false; loading = false
        empty()
        if (onTv) made?.removeListener(Events)
        made = tv?.also { it.addListener(Events) } ?: phone
        pendingStart = null; seekTarget = null; seekToken++; seekWhenSaved = null; onlineNow = null; realign = null
        clock.reset()
        isPlaying = false
        if (current != null) { if (on) load(at = at) else position = at }
        tell()
    }

    /** Songs the player no longer has (skipped, replaced, stopped): their downloads stop, partial files go. */
    private fun prune() {
        tracks.removeAll { t -> (t !== cur && t !== prepared).also { gone -> if (gone) { t.gate?.open(); t.tee?.cancel() } } }
    }

    private fun empty() { dropMix(); quietly { made?.pause(); made?.stop(); made?.clearMediaItems() }; cur = null; prepared = null; opened = false; broke = false; prune() }

    /** The song is ready: at its start, at the place it was opened at, or after a seek. */
    private fun ready() {
        val first = !opened
        opened = true; loading = false
        exo.duration.let { if (it != C.TIME_UNSET && it > 0 && cutKey == null) cur?.let { c -> if (c.shown) duration = length(c.place(it / 1000.0), c.it) } }
        if (lining) return // (started at its moment, see start)
        val s = pendingStart ?: seekTarget
        if (s == null) { if (first) tell(); return }
        if (pendingStart != null) { pendingStart = null; seekToken++ }
        seekTarget = s
        if (landed(s)) arrived() else waitForPlace(s, seekToken)
    }

    // MARK: at the same moment as other devices (Together)

    val onTelevision: Boolean get() = onTv
    val speed: Float get() = made?.playbackParameters?.speed ?: 1f
    /** Where the song that sounds really is; null: it doesn't play, or is on its way to another place. */
    val exact: Double? get() = if (opened && !broke && !lining && !onTv && seekTarget == null && pendingStart == null && made?.isPlaying == true) (if (cur?.join != null) made!!.currentPosition / 1000.0 + JoinedSound.START else exoNow) else null
    /** the mix that plays, by its clip (also through the rest of the second song), `exact` then being its own time; null: a song by itself */
    val rides: String? get() = cur?.join?.key
    /** the mix waits right behind this song */
    fun mixBegins(clip: String) = prepared?.join?.key == clip
    fun within(s: Double) = cur?.join?.let { s - it.inB + it.joinB } ?: s
    /** (the server has another clip for these songs by now) */
    fun forgetMixes() { found = emptyList() }
    /** what the play button shows */
    val showsPause: Boolean get() = Together.plays ?: (isPlaying || loading || stalled)
    /** what sounds isn't the song the queue says: the one before belongs to a queue that has been replaced (the shared song has to be opened) */
    var adrift = false; private set
    private var startToken = 0
    /** being made ready for its moment: the player's "ready" is no reason to play */
    private var lining = false
    val canStart: Boolean get() = !warming && !holding && !onTv && opened && !broke && cur != null && made?.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
    fun cancelStart() { startToken++; if (lining) { lining = false; seekTarget = null } }

    /** Starts the song so that it is where `place` says at every moment (`place`: a moment of this phone's clock in ms to a place in s), at
     *  `from` at the earliest. `lead`: how long this phone takes to sound, in ms. False: it couldn't, or something else was asked meanwhile. */
    suspend fun start(from: Double, lead: Double, place: (Double) -> Double): Boolean {
        val t = cur ?: return false
        // a stream lands a little off its place: from the saved copy, as soon as there is one
        val saved = if (onFile) null else SongCache.cached(t.it.id)
        if (saved != null) { load(autoplay = false, at = maxOf(0.0, place(maxOf(from, ServerClock.host())))); return false }
        val p = exo; val tok = ++startToken
        fun same() = startToken == tok && cur === t && !broke
        if (!p.isCurrentMediaItemSeekable && place(maxOf(from, ServerClock.host())) > 0.5) { realign = t.it.id; if (onlineNow != t.it.id) SongCache.fetch(t.it); return false } // (it can only be read from its start: once it is saved)
        lining = true
        wantsPlay = true; gaveUp = 0L; awaiting = false; atEnd = false
        PlaybackService.start()
        quietly { p.pause(); if (p.playbackParameters.speed != 1f) p.setPlaybackSpeed(1f) }
        var ahead = 400.0
        repeat(5) {
            val asked = ServerClock.host()
            // (in a mix: its own time, which begins a little into the clip)
            val inJoin = t.join != null
            val at = maxOf(from, asked + ahead); val s = if (inJoin) maxOf(0.0, place(at) - JoinedSound.START) else maxOf(0.0, place(at))
            val shown = t.place(s)
            pendingStart = null; seekToken++; seekTarget = shown; position = shown; seeks++
            clock.reset()
            p.seekTo(Math.round(s * 1000))
            if (s > 0.02 && !onFile) { realign = t.it.id; if (onlineNow != t.it.id) SongCache.fetch(t.it) } // (where a stream lands is up to a second off what it says)
            while (p.playbackState != Player.STATE_READY) { if (ServerClock.host() - asked > 15_000) { if (same()) cancelStart(); return false }; delay(10); if (!same()) return false }
            val wait = at - lead - ServerClock.host()
            if (wait > 0) {
                delay(wait.toLong())
                if (!same()) return false
                lining = false; seekTarget = null; loading = false
                clock.reset(); sound(); seeks++; tell()
                return true
            }
            ahead = (ServerClock.host() - asked) * 1.4 + lead + 100 // (the making ready took longer than thought)
        }
        if (same()) cancelStart()
        return false
    }
    /** The queue as the server has it. `at`: where the song that plays is in it now. */
    fun follow(q: List<Item>, at: Int?) {
        if (q.isEmpty()) { queueGeneration++; report("Stopped"); empty(); isPlaying = false }
        fetchingMore = false; pendingEnd = null; atEnd = false; awaiting = false
        queue = q
        index = at ?: minOf(index, maxOf(0, q.size - 1))
        if (at == null) adrift = q.isNotEmpty()
        if (more != null && q.size - index <= 5) topUp()
    }
    /** Another song, made ready at a place but not started. */
    fun go(to: Int, at: Double) {
        val s = queue.getOrNull(to) ?: return
        cancelStart()
        smoothChange = false
        if (!adrift) report("Stopped")
        adrift = false
        index = to
        if (s.id != "none" && Net.playable(s)) { load(autoplay = false, at = maxOf(0.0, at)); return }
        // (a song this account may not hear, or offline: silent until the next one)
        empty()
        duration = s.seconds; position = at; pendingStart = null; seekTarget = null; seekToken++; isPlaying = false; loading = false
        tell()
    }
    /** Still, at a place. */
    fun rest(at: Double) {
        if (made?.playWhenReady == true || wantsPlay) { cancelStart(); pause() }
        val c = cur
        if (c?.join != null) { // (in a mix: its own time)
            val s = maxOf(0.0, at - JoinedSound.START)
            if (canStart && abs(exo.currentPosition / 1000.0 - s) > 0.05) { clock.reset(); exo.seekTo(Math.round(s * 1000)); position = c.place(s); seeks++ }
            return
        }
        if (canStart && seekTarget == null && abs(now - at) > 0.05) { position = at; land(at); seeks++ }
    }
    fun followRepeat(r: String) { val m = if (r == "none") "off" else r; if (repeatMode != m) repeatMode = m }
    /** a little faster or slower for a moment, too little to be heard */
    fun nudge(rate: Float) { made?.let { if (!onTv && it.playbackParameters.speed != rate) it.setPlaybackSpeed(rate) } }

    // MARK: a song that stops with an error

    /** waiting to try the song again after its connection dropped (the buttons show Pause, as while it loads) */
    private var holding = false
    private var holdJob: Job? = null
    /** how often this song was tried again at this place: a new song, or getting further into it, starts the count again */
    private var heldId = ""; private var heldAt = 0.0; private var heldN = 0
    /** when it stopped trying (0: it hasn't) */
    private var gaveUp = 0L
    private fun endHold() { holding = false; holdJob?.cancel(); holdJob = null }

    /** The connection was the problem, not the song. */
    fun isNetwork(e: Throwable?): Boolean {
        var x = e
        while (x != null) {
            if (x is ParserException || x is HttpDataSource.InvalidResponseCodeException || x is FileNotFoundException || x is StreamTee.Refused) return false
            if (x is java.net.SocketException || x is java.io.InterruptedIOException || x is java.net.UnknownHostException || x is java.net.ProtocolException || x is javax.net.ssl.SSLException
                || x is java.io.EOFException || x is okhttp3.internal.http2.StreamResetException || x is okhttp3.internal.http2.ConnectionShutdownException) return true
            if (x is HttpDataSource.HttpDataSourceException && x.cause == null) return true
            x = x.cause
        }
        return (e as? PlaybackException)?.errorCode.let { it == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED || it == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT }
    }

    /** The playing song stopped with an error. A dropped connection waits and carries on from the same place; a song that really
     *  won't play is tried another way, then passed over. `lost`: nothing more came. */
    private fun failed(t: Track, e: PlaybackException?, lost: Boolean = false) {
        val it = t.it
        if (t === cur && !holding && (t.join != null || cutKey != null && opened && e != null)) {
            // a join that won't play: the song on the screen goes on by itself, and this pair isn't tried again
            DebugLog.log("mix", "failed: ${e?.errorCodeName} ${e?.cause ?: ""}")
            val at = maxOf(0.0, seekTarget ?: exoNow); val pair = mixPair
            dropMix(); mixPair = pair
            quietly { exo.stop() }
            val f = current?.let { SongCache.cached(it.id) }
            if (f != null) reopen(at, f) else load(autoplay = wantsPlay, at = at)
            return
        }
        if (holding || current?.id != it.id || t !== cur) return
        val at = maxOf(0.0, seekTarget ?: if (opened) exoNow else position)
        // the end of a song that is all in: it is the next one, waiting behind it, that would not open
        if (e != null && opened && prepared != null && duration > 0 && duration - at < 3) { nextSong(auto = true); return }
        broke = true
        waitJob?.cancel()
        quietly { exo.stop() }
        DebugLog.log("player", "failed at ${at.toInt()} s: ${e?.errorCodeName ?: if (lost) "nothing more came" else "no sound in it"} ${e?.cause ?: ""}")
        if (onlineNow == it.id && cutRetries < 3) { cutRetries++; reopen(at); return }
        // the phone's own sound output, not the song
        val output = e != null && e.errorCode in 5000..5999
        if (t.file != null && !output) {
            // a saved copy that will not play is forgotten, and not saved again (one that is only gone, cleared to make room, may be)
            SongCache.drop(it.id, unplayable = t.file.exists())
            load(autoplay = wantsPlay, at = at)
            return
        }
        if (lost || output || isNetwork(e) || !Net.online) {
            if (!wantsPlay) { loading = false; isPlaying = false; tell(); return } // paused: asked for again when play is pressed
            hold(it, at)
            return
        }
        if (!triedUniversal) { load(universal = true, autoplay = wantsPlay, at = at); return }
        failedInARow++
        // a few songs in a row that will not play: stop here, paused, instead of skipping through the whole queue
        if (failedInARow >= 3 || !wantsPlay) { loading = false; wantsPlay = false; isPlaying = false; tell(); return }
        nextSong()
    }

    private var waitJob: Job? = null
    /** a call or another app has the audio */
    private var interrupted = false

    /** Still waiting for sound after 1 s: stalled (the lyrics stop). A song saved on the phone carries on from its copy; if nothing new
     *  comes for 12 s the song is asked for again from here (a slow download that is still coming in is waited for). */
    private fun waiting() {
        if (waitJob?.isActive == true) return
        val t = cur ?: return
        waitJob = App.main {
            fun still() = wantsPlay && cur === t && !broke && exo.playWhenReady && exo.playbackState == Player.STATE_BUFFERING && !interrupted
            delay(1000)
            if (!still()) return@main
            isPlaying = false; stalled = true
            if (opened) DebugLog.log("player", "ran dry at ${now.toInt()} s")
            tell()
            var quiet = 0; var had = -1L
            while (quiet < 24) {
                if (!onFile && SongCache.isSaved(t.it.id)) SongCache.cached(t.it.id)?.let { reopen(seekTarget ?: now, it); return@main }
                delay(500)
                if (!still()) return@main
                val have = t.tee?.received ?: exo.bufferedPosition
                quiet = if (have > had) 0 else quiet + 1
                had = maxOf(had, have)
                if (!opened) quiet = 0 // (not started yet: the connection's own time limit ends it)
            }
            waitJob = null
            failed(t, null, lost = true)
        }
    }

    /** Tries the song again from where it stopped, after 2, 4, 6... seconds. After six tries it waits for the connection to come back
     *  (Net calls recover) or for play to be pressed. */
    private fun hold(it: Item, at: Double) {
        if (heldId == it.id && abs(at - heldAt) < 5) heldN++ else heldN = 1
        heldId = it.id; heldAt = at
        position = at
        loading = false; isPlaying = false
        if (heldN > 6) { stalled = false; gaveUp = clockMs(); tell(); return }
        holding = true; stalled = true
        awake(20_000)
        Net.requestFailed(IOException())
        tell()
        holdJob?.cancel()
        holdJob = App.main {
            delay(heldN * 2000L)
            if (holding && wantsPlay && current?.id == it.id) load(at = maxOf(0.0, position)) // (moved by a seek meanwhile)
        }
    }

    private val lock by lazy { App.ctx.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "monarth:song").apply { setReferenceCounted(false) } }
    /** Between songs, or between tries, the player itself doesn't keep the phone awake. */
    private fun awake(ms: Long) { runCatching { lock.acquire(ms) } }

    /** the current song is an online one whose first bytes are being waited for: nothing is in the player yet */
    private var warming = false
    /** where it will start: moved by a seek (a lyric tapped) while it is being fetched */
    private var warmStart = 0.0

    private fun load(universal: Boolean = false, autoplay: Boolean = true, at: Double = 0.0) {
        val it = current ?: return
        dropMix()
        endHold()
        waitJob?.cancel()
        stalled = false
        warming = false
        parked = false; atEnd = false; awaiting = false
        gaveUp = 0
        if (autoplay) PlaybackService.start()
        // an online song not downloaded yet: the server says 503 "retry" until its first bytes are in. They are waited for here (about
        // 2-3 s), then it loads as usual and starts at once.
        if (!universal && needsWarm(it)) source(it, original = false)?.let { url ->
            warmJob?.cancel(); watchJob?.cancel()
            empty()
            duration = it.seconds; position = at; loading = autoplay; wantsPlay = autoplay; isPlaying = false
            warming = true; warmStart = at; pendingStart = null
            seekToken++; seekTarget = at; seekWhenSaved = null; onlineNow = null
            tell()
            awake(40_000)
            val id = it.id; val i = index
            warmJob = App.main {
                val ok = waitForStream(url)
                if (index != i || current?.id != id) return@main
                warming = false
                warmed += id
                load(universal = !ok, autoplay = wantsPlay, at = warmStart)
            }
            return
        }
        warmJob?.cancel()
        seekTarget = null
        seekToken++ // a move still under way in the song before says nothing about this one
        seekWhenSaved = null
        // `universal` here means the second try: the original file as it is
        triedUniversal = universal
        val file = if (universal || onTv) null else SongCache.cached(it.id)
        val url = source(it, original = universal) ?: return
        SongCache.precache(queue, index, discoverIds - savedOnline)
        val t = track(it, url, file, tee = !universal)
        cur = t; prepared = null; opened = false; broke = false
        startHeard(t)
        duration = it.seconds
        position = at
        loading = true
        wantsPlay = autoplay
        realign = null
        pendingStart = if (at > 0) at else null
        if (at > 0) { seekTarget = at; seekToken++ }
        clock.reset()
        if (more != null && queue.size - index <= 5) topUp()
        quietly {
            // (opened part way in: it plays once it is at its place, see ready)
            exo.playWhenReady = false
            put(t, (at * 1000).toLong())
            exo.prepare()
            if (autoplay && at <= 0) exo.play()
        }
        prepareNext()
        prune()
        if (autoplay) { if (told != t.it.id) report("Playing") } else isPlaying = false
        lastReport = clockMs()
        saveSoon()
        refreshIfDiscover(it)
        watchOnline(it)
        lyricsAhead(it, next)
        changed()
    }

    /** lyrics ready before the screen opens; the next song's too, but only of a song the server has: asking for an online one's
     *  lyrics makes the server download and file it, so it showed in Recently downloaded without ever being played */
    private fun lyricsAhead(it: Item?, n: Item?) {
        if (it != null) App.main { attempt { LyricsStore.load(it) } }
        if (n != null && !isOnline(n)) App.main { attempt { LyricsStore.load(n) } }
    }

    // MARK: songs that run into one another (Crossfade.kt)

    private var mixJob: Job? = null
    private var aheadJob: Job? = null
    /** the pair of songs looked at (also one that has no join) */
    private var mixPair: String? = null
    /** the playing song ends early, at its join: its key in the player */
    private var cutKey: String? = null
    /** the end of a song left through a join: counts as heard once the next is shown */
    private var restHeard = 0.0
    /** a song whose saved copy isn't the server's file: fetched again once it isn't the one playing */
    private var staleSong: String? = null
    /** two songs are running into one another right now (the full screen says so) */
    var mixing by mutableStateOf(false); private set
    /** a mix is under way, or still heard (it plays on: the DJ button waits for its end) */
    val inMix: Boolean get() = mixing || cur?.shown == false
    /** the two songs of the join under way, for the screen: both songs' lyrics and colours are shown, by how much is heard of each */
    class Blend(val a: Item, val b: Item, val join: MixJoin)
    private var blended by mutableStateOf<Blend?>(null)
    /** a bar of this song goes round in the join: its words fade away meanwhile, over this long, and the next song's come up on their own */
    class LoopFade(val song: String, val over: Int)
    var loopFade by mutableStateOf<LoopFade?>(null); private set
    private var both by mutableStateOf(false) // (the label stays up longer than both are heard)
    val blend: Blend? get() = if (both) blended else null
    /** (the screen can begin to go over a little before anything is heard) */
    val joining: Boolean get() = mixing || both
    /** the join's clip `d` seconds from now */
    private fun clipAt(d: Double): Pair<MixJoin, Double>? {
        val p = made ?: return null; val c = cur ?: return null; val j = c.join ?: return null
        if (blend == null || seekTarget != null || !opened) return null
        return j to clock.read(p.currentPosition / 1000.0, System.nanoTime(), p.isPlaying) + JoinedSound.START + d
    }
    /** how the screen goes over in the join under way (null: when its songs are sung isn't known) */
    var course: Pair<Blend, MixCourse>? = null; private set(v) { field = v; tone = v?.let { (x, way) -> x.join.tone(way, blendFrom) } }
    /** the same for the background's colours */
    private var tone: MixCourse? = null
    /** the second of the clip at which both songs came on the screen */
    private var blendFrom = 0.0
    /** The full screen says how it goes over. The second song becomes the current one half way: the bar, the times and the notification
     *  change with the cover, the name and the lyrics. */
    fun goOver(x: Blend, way: MixCourse) {
        val c = cur
        if (c?.join !== x.join) { course = x to way; return }
        // (it is the current one already: the rest goes over now)
        if (c.shown) { val t = clipAt(0.0)?.second; course = x to (if (t != null && way.middle > t) way.moved(t) else way) }
        else { course = x to way; c.turn = way.middle }
    }
    /** how much of the screen is the second song's, 0 to 1 */
    fun blendShare(d: Double = 0.0): Double {
        val x = blend; if (cur?.join == null || x == null) return 1.0
        val (j, t) = clipAt(d) ?: return if (cur?.shown == true) 1.0 else 0.0
        return course?.takeIf { it.first === x }?.second?.at(t) ?: MixJoin.eased(j.slowShare(t))
    }
    /** the same for the background's colours */
    fun blendTone(): Double { val x = blend; val w = tone; if (x == null || w == null || cur?.join == null || course?.first !== x) return blendShare(); val (_, t) = clipAt(0.0) ?: return blendShare(); return w.at(t) }
    /** the same for the cover and the name */
    fun blendTurn(): Double { val x = blend; val c = course; if (x == null || cur?.join == null || c == null || c.first !== x) return blendShare(); val (_, t) = clipAt(0.0) ?: return blendShare(); return c.second.turn(t) }
    /** the place in either song of the join under way, `d` seconds from now */
    fun blendPlace(song: String?, d: Double): Double? {
        val x = blend ?: return null
        if (song == null || x.a.id == x.b.id || song != x.a.id && song != x.b.id) return null
        val (j, t) = clipAt(d) ?: return null
        return if (song == x.b.id) j.wordsSecond(t) else j.wordsFirst(t)
    }
    /** where the song on the screen runs into the next one */
    var mixMark by mutableStateOf<MixMark?>(null); private set
    /** and, while it still comes out of the one before, up to where */
    var mixTail by mutableStateOf<MixMark?>(null); private set

    /** neighbouring tracks of an album, in its order: they stay as they were made */
    private fun albumOrder(a: Item, b: Item): Boolean {
        if (a.albumId == null || a.albumId != b.albumId) return false
        val i = a.indexNumber ?: return false; val j = b.indexNumber ?: return false
        val d = a.parentIndexNumber ?: 1; val e = b.parentIndexNumber ?: 1
        return if (d == e) j == i + 1 else e == d + 1 && j == 1
    }

    /** The join between this song and the next is asked for, or one asked for before is dropped, whenever either changes. */
    private fun mixSoon() {
        fileNext(); tellMixes()
        val c = cur
        if (c != null && !c.shown) return // one is under way: it plays on
        val a = current; val b = next
        val pair = if (a != null && b != null && (if (Together.on) Together.wantsMix(a, b) else Settings.crossfade) && Mixes.supported && repeatMode != "one" && c != null && !broke && !onTv && !isOnline(a) && (!isOnline(b) || holds) && !albumOrder(a, b)) "${a.id}|${b.id}" else null
        if (pair == null) mixMark = null
        if (pair == mixPair) { if (pair != null && mixJob?.isActive != true && prepared?.join == null) Together.ready(a!!, b!!, null); return }
        val mark = mixMark
        dropMix()
        mixPair = pair
        if (pair != null && mark?.id == a?.id && found.any { it.pair == pair }) mixMark = mark
        if (pair != null) mixJob = App.main { findMix(a!!, b!!, pair); if (mixPair == pair && prepared?.join == null) { mixMark = null; Together.ready(a, b, null) } } // (none after all)
        if (pair != null) aheadJob = App.main { mixAhead(a!!, b!!, pair) }
    }

    /** The songs whose joins are wanted, the playing one first: up to five, as far as the server has them. Empty: none are. */
    private fun mixIds(): List<String> {
        if (!Mixes.supported || repeatMode == "one" || cur == null || atEnd || broke || onTv || !(if (Together.on) Together.host && Together.mixing else Settings.crossfade)) return emptyList()
        var l = queue.drop(index).take(5).takeWhile { holds || !isOnline(it) }
        while (l.size > 1 && albumOrder(l[l.size - 2], l.last())) l = l.dropLast(1) // (never joined)
        return if (l.size > 1) l.map { it.id } else emptyList()
    }
    private class ToldMixes(val ids: List<String>, val paused: Boolean, val place: Double, val at: Long)
    private var tellJob: Job? = null
    private var toldMixes: ToldMixes? = null
    /** what the server last said about the songs to come */
    private var aheadPlans: Mixes.Ahead? = null
    /** Tells the server which songs come next, so their joins are made in time: once the person has stayed on a song for a moment,
     *  and again when the queue, the place or pause changes. */
    private fun tellMixes() {
        if (!Mixes.queues) return
        tellJob?.cancel()
        tellJob = App.main {
            delay(2000)
            val ids = mixIds(); val paused = !isPlaying && !wantsPlay; val t = toldMixes
            if (t != null) {
                val there = t.place + if (t.paused) 0.0 else (clockMs() - t.at) / 1000.0
                if (t.ids == ids && (ids.isEmpty() || t.paused == paused && abs(there - now) < 3)) return@main
            } else if (ids.isEmpty() || paused) return@main // (nothing has played yet)
            sendMixes(ids, paused)
        }
    }
    private suspend fun sendMixes(ids: List<String>, paused: Boolean): Mixes.Ahead? {
        val had = holds; val before = toldMixes; val mine = ToldMixes(ids, paused, now, clockMs())
        toldMixes = mine
        val a = Mixes.queue(ids, mine.place, paused)
        if (had && !holds) { DebugLog.log("mix", "this server doesn't fetch outside songs ahead"); mixSoon() }
        if (a != null) { aheadPlans = a; take(a) } else if (Mixes.queues && toldMixes === mine) toldMixes = before // (no answer: said again at the next change)
        return a
    }
    /** The server fetches the next songs the library lacks to join them, without filing them (a room's are filed: every phone needs them). */
    private val holds: Boolean get() = Mixes.holds && !Together.on
    /** Those it has are saved on the phone, too. */
    private fun take(a: Mixes.Ahead) {
        if (!holds) return
        for ((x, y) in queue.drop(index).take(3).zipWithNext()) if (isOnline(y)) {
            val h = a.held(y.id)
            if (h != null) SongCache.hold(y, h) else if (a.plan(x.id, y.id)?.first != null) onSaved(y.id) // (somebody has had it filed since)
        }
    }
    /** The join of the playing song and the next, from the answer about the whole queue, or asked for by itself: an older server, or
     *  somebody listening along (only the host says what comes next). */
    private suspend fun plan(a: Item, b: Item): Pair<MixJoin?, Double> {
        val ids = mixIds()
        if (Mixes.queues && ids.size > 1 && ids[0] == a.id && ids[1] == b.id) sendMixes(ids, !isPlaying && !wantsPlay)?.plan(a.id, b.id)?.let { return it }
        return Mixes.ask(a.id, b.id)
    }

    private var placeJob: Job? = null
    /** A skip within the song, pause and play are reported at once, not with the next regular report: the server works out from it
     *  how soon a join is needed. */
    private fun tellPlace() {
        tellMixes()
        placeJob?.cancel()
        placeJob = App.main {
            delay(600)
            if (told != null && told == current?.id && clockMs() - lastReport > 1000) { report("Progress"); lastReport = clockMs() }
        }
    }

    /** joins already worked out, the last few: going back in a song, or to the one before, has its join again at once */
    private class FoundMix(val pair: String, val join: MixJoin, val clip: File, val a: Long, val b: Long)
    private var found: List<FoundMix> = emptyList()
    private fun savedSize(id: String) = SongCache.cached(id)?.length() ?: -1L

    private suspend fun findMix(a: Item, b: Item, pair: String) {
        staleSong?.let { if (it != a.id) { staleSong = null; SongCache.renew(it) } }
        suspend fun wait(s: Double): Boolean { delay((s * 1000).toLong()); return mixPair == pair }
        val known = found.lastOrNull { it.pair == pair && it.b >= 0 && it.a == savedSize(a.id) && it.b == savedSize(b.id) && it.clip.exists() }
        val (join, clip) = known?.let { it.join to it.clip } ?: askMix(a, b, pair) ?: return
        if (known == null) found = found.filter { it.pair != pair }.takeLast(7) + FoundMix(pair, join, clip, savedSize(a.id), savedSize(b.id))
        val file = SongCache.cached(b.id) ?: return
        if (mixPair != pair) return
        while (seekTarget != null || pendingStart != null || !opened) if (!wait(0.1)) return
        val c = cur ?: return; val p = exo as? ExoPlayer ?: return
        // (a stream that was skipped in no longer knows its place exactly; the sound output is only carried on by sound of the same kind)
        if (realign != null || c.join != null && join.outA < c.join.inB + 1 || p.audioFormat?.let { it.sampleRate == join.rate && it.channelCount == 2 } != true || join.outA - now <= 4) return
        // (listening together: only once every device has it)
        if (Together.on) {
            while (!Together.agreed(join.key)) { Together.ready(a, b, join.key, join.outA); if (!wait(0.15)) return }
            if (cur !== c || !opened || seekTarget != null || join.outA - now <= 1) return
        }
        dropPrepared()
        val i = p.currentMediaItemIndex; val m = p.getMediaItemAt(i)
        if (m.mediaId != c.key) return
        val end = ((c.spot(join.outA) + JoinedSound.CUT) * 1_000_000).toLong()
        val t = Track(b, "", file, null, null, join, clip).also { tracks += it }
        quietly {
            p.replaceMediaItem(i, m.buildUpon().setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setEndPositionUs(end).build()).build())
            p.addMediaSource(media(t))
        }
        cutKey = c.key; prepared = t; joiner.armed = true
        DebugLog.log("mix", "ready: joins at ${join.outA.toInt()} s${if (clip.extension == "flac") "" else if (clip.name.endsWith("-high.m4a")) ", high clip" else ", small clip"}")
        fun mark() { mixMark = MixMark(a.id, minOf(join.first(join.spanFrom), join.lastA), Double.MAX_VALUE, false) } // (to the end of the bar)
        mark()
        // when "Mixing" shows, and the light on the bar: as heard, not as planned
        if (known == null) {
            val plan = join.spanFrom to join.spanTo; val fa = SongCache.cached(a.id)
            withContext(Dispatchers.IO) { join.measure(clip, fa, file) }
            DebugLog.log("mix", "heard from %.1f to %.1f s of the clip (planned %.1f to %.1f)".format(java.util.Locale.ROOT, join.spanFrom, join.spanTo, plan.first, plan.second))
            if (mixPair == pair && prepared?.join === join) mark()
        }
    }

    /** The server takes a while over a pair it hasn't joined before: the pair after this one is asked for from the start, not once this
     *  one is ready (a pair that took the whole song then made the next one late too, and so on for good). */
    private suspend fun mixAhead(a: Item, b: Item, pair: String) {
        suspend fun wait(s: Double): Boolean { delay((s * 1000).toLong()); return mixPair == pair }
        // (just before this pair is: the server takes the newest question first)
        while (now < 3.5 || !isPlaying) if (!wait(1.0)) return
        val c = queue.getOrNull(index + 2)
        val outside = c != null && isOnline(c)
        if (c == null || outside && !holds || albumOrder(b, c)) return
        // (the server makes it from the queue it was told; asked about once more when this pair is settled)
        if (Mixes.queues && mixIds().take(3) == listOf(a.id, b.id, c.id)) {
            suspend fun here(): Boolean { val (j, again) = aheadPlans?.plan(b.id, c.id) ?: return false; if (j != null) Mixes.file(j); return j != null || again == 0.0 }
            while (Mixes.queues && aheadPlans?.plan(a.id, b.id).let { it == null || it.first == null && it.second != 0.0 }) if (!wait(2.0)) return
            if (Mixes.queues) {
                if (here()) return
                // (one the server fetches first takes longer)
                repeat(if (outside) 6 else 1) {
                    if (!wait(20.0)) return
                    sendMixes(mixIds(), !isPlaying && !wantsPlay)
                    if (mixPair != pair) return
                    if (Mixes.queues && here()) return
                }
                if (Mixes.queues) return
            }
        }
        repeat(60) {
            val (j, again) = Mixes.ask(b.id, c.id)
            if (mixPair != pair) return
            if (j != null) { Mixes.file(j); return }
            if (again == 0.0 || !wait(maxOf(9.0, again))) return
        }
    }

    /** The join of a pair from the server, when its sound is that of the two saved songs, and its clip. */
    private suspend fun askMix(a: Item, b: Item, pair: String): Pair<MixJoin, File>? {
        suspend fun wait(s: Double): Boolean { delay((s * 1000).toLong()); return mixPair == pair }
        while (now < 5 || !isPlaying) if (!wait(1.0)) return null
        var join: MixJoin? = null
        while (join == null) {
            val (j, again) = plan(a, b)
            if (mixPair != pair) return null
            if (j == null && (again == 0.0 || duration - now <= 30 || !wait(minOf(20.0, again)))) return null
            join = j
        }
        val clip = if (join.outA - now > 6) Mixes.file(join) else null
        if (clip == null || mixPair != pair) return null
        while (SongCache.cached(b.id) == null) if (join.outA - now <= 6 || !wait(2.0)) return null
        // the join was made from these very files
        // (or from the same sound in another file)
        suspend fun same(f: File?, at: Double, place: Double) = f != null && withContext(Dispatchers.IO) { sameSound(clip, at, f, place) }
        val other = SongCache.cached(b.id)?.length() != join.sizeB
        if (other && !same(SongCache.cached(b.id), join.joinB + 0.2, join.inB + 0.2)) {
            DebugLog.log("mix", "the next song's saved copy is another file")
            if (!SongCache.renew(b.id)) return null
            while (SongCache.cached(b.id)?.length() != join.sizeB) if (join.outA - now <= 6 || !wait(1.0)) return null
        }
        SongCache.cached(a.id)?.let { if (it.length() != join.sizeA && !same(it, 0.4, join.outA + 0.4)) { DebugLog.log("mix", "this song's saved copy is another file"); staleSong = a.id; return null } }
        return if (mixPair == pair) join to clip else null
    }

    private fun dropMix() {
        mixJob?.cancel(); mixJob = null; aheadJob?.cancel(); aheadJob = null; mixPair = null; mixMark = null
        val k = cutKey ?: return
        joiner.armed = false; cutKey = null
        if (prepared?.join != null) dropPrepared()
        // the playing song has its whole length again
        (made as? ExoPlayer)?.let { p -> for (i in 0 until p.mediaItemCount) { val m = p.getMediaItemAt(i); if (m.mediaId == k) quietly { p.replaceMediaItem(i, m.buildUpon().setClippingConfiguration(MediaItem.ClippingConfiguration.UNSET).build()) } } }
    }

    /** What plays has gone over to the join. The song before is still the one on the screen, until the join says otherwise. */
    private fun ride(p: Track) {
        restHeard = maxOf(0.0, heardDur - maxOf(0.0, heardT))
        mixJob?.cancel(); mixJob = null; aheadJob?.cancel(); aheadJob = null; mixPair = null; cutKey = null
        prepared = null; cur = p
        broke = false; pendingStart = null; seekTarget = null; seekToken++; realign = null
        clock.reset()
        quietly { if (exo.mediaItemCount > 1 && exo.currentMediaItemIndex == 1) exo.removeMediaItem(0) }
        opened = exo.playbackState == Player.STATE_READY
        prune()
        blended = current?.let { Blend(it, p.it, p.join!!) }
        p.join?.effect?.let { DebugLog.log("mix", "effect: $it") }
        // the screen shows a mix for as long as two songs are heard at once
        App.main {
            val j = p.join!!; fun at() = exo.currentPosition / 1000.0 + JoinedSound.START
            suspend fun until(t: Double) { while (cur === p && at() < t) delay(((t - at()) * 1000).toLong().coerceIn(10, 250)) }
            both = false
            // (from where a bar goes round, too: the next song's words come up then)
            until(minOf(j.heardFrom, j.chop ?: j.heardFrom)); if (cur === p) { blendFrom = at(); both = true }
            until(j.shownTo); while (cur === p && !p.shown) delay(16); if (cur === p || cur?.join == null) both = false
        }
        // and says "Mixing" for as long as it is heard that something is done to them
        App.main {
            val j = p.join!!; fun at() = exo.currentPosition / 1000.0 + JoinedSound.START
            while (cur === p && at() < j.spanFrom) delay(((j.spanFrom - at()) * 1000).toLong().coerceIn(10, 250))
            if (cur !== p) return@main
            mixing = true
            while (cur === p && (at() < j.spanTo || !p.shown)) delay(((j.spanTo - at()) * 1000).toLong().coerceIn(10, 250))
            if (cur === p || cur?.join == null) { mixing = false; mixTail = null }
        }
        val old = current?.id
        loopFade = null
        p.join?.takeIf { !it.caught }?.chop?.let { from -> App.main {
            fun at() = exo.currentPosition / 1000.0 + JoinedSound.START
            while (cur === p && !p.shown && at() < from) delay(((from - at()) * 1000).toLong().coerceIn(10, 250))
            if (cur === p && !p.shown && old != null) { loopFade = LoopFade(old, ((p.turnAt - at() - 0.2) * 1000).toInt().coerceIn(400, 1500)); while (cur === p) delay(500); loopFade = null }
        } }
        App.main {
            while (cur === p && !p.shown) {
                val left = p.turnAt - JoinedSound.START - exo.currentPosition / 1000.0
                if (left <= 0.01) { showSecond(p); break }
                delay((left * 1000).toLong().coerceIn(10, 60)) // (the moment can change on the way)
            }
        }
        changed()
    }

    /** In how many seconds something begins to be done to the songs (below 0: it is), and for how long. Null: no mix is ready. */
    fun mixComing(): Pair<Double, Double>? {
        val p = made ?: return null
        cur?.join?.let { j -> val t = p.currentPosition / 1000.0 + JoinedSound.START; val end = maxOf(j.spanTo, j.shownTo); if (t < end) return j.spanFrom - t to minOf(180.0, end - j.spanFrom) }
        val j = prepared?.join ?: return null
        if (mixMark == null) return null
        return j.outA - now + j.spanFrom to minOf(180.0, maxOf(j.spanTo, j.shownTo) - j.spanFrom)
    }

    /** The screen, the notification and the lyrics move to the second song. */
    private fun showSecond(p: Track) {
        if (cur !== p || p.shown) return
        heard = minOf(heardDur, heard + restHeard); restHeard = 0.0 // left through a join: its end counts as heard
        if (next?.id != p.it.id) queue = queue.take(index + 1) + p.it + queue.drop(index + 1) // (the queue was changed during the join: it plays on)
        takeOn(p, p.it)
        if (mixMark != null && prepared?.join == null) mixMark = null // (the same song may come twice: its mark is not the second one's)
        p.join?.let { if (exo.currentPosition / 1000.0 + JoinedSound.START < it.spanTo) mixTail = MixMark(p.it.id, it.second(it.spanFrom), it.second(it.spanTo), true) }
    }

    /** The song ended and the next one, waiting behind it, is already playing with no gap: it is taken on as the current song.
     *  Otherwise (repeat one, a next song that changed) it goes the usual way. */
    private fun movedOn(p: Track) {
        if (p.join != null) { ride(p); return }
        val n = next
        if (repeatMode == "one" || n == null || n.id != p.it.id) { nextSong(auto = true); return }
        takeOn(p, n)
    }

    private fun takeOn(p: Track, n: Item) {
        val mixed = p.join != null
        report("Stopped", ended = true)
        smoothChange = true
        endHold(); waitJob?.cancel()
        p.shown = true
        index += 1
        prepared = null
        cur = p
        broke = false
        pendingStart = null; seekTarget = null; seekToken++; realign = null
        clock.reset()
        quietly { if (exo.mediaItemCount > 1 && exo.currentMediaItemIndex == 1) exo.removeMediaItem(0) }
        p.gate?.open() // playing now: all of it
        opened = exo.playbackState == Player.STATE_READY
        loading = false
        triedUniversal = false
        prune()
        startHeard(p)
        duration = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 }?.let { length(p.place(it / 1000.0), n) } ?: n.seconds
        position = if (mixed) now else 0.0
        if (mixed) heard = position // what sounded before it was shown isn't a part skipped
        SongCache.precache(queue, index, discoverIds - savedOnline)
        if (more != null && queue.size - index <= 5) topUp()
        report("Playing")
        lastReport = clockMs()
        saveSoon()
        refreshIfDiscover(n)
        watchOnline(n)
        lyricsAhead(null, next)
        prepareNext()
        changed()
    }

    // MARK: kept across launches

    /** `more`: where the queue gets its next songs (without it a queue that grew by itself stopped growing once the app was reopened) */
    @Serializable private class Saved(val queue: List<Item>, val from: Int = 0, val more: QueueSource? = null)
    private val saveFile by lazy { File(App.ctx.filesDir, "player-queue.json") }
    private val disk = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private var queueRev = 0
    private var savedRev = -1
    private var savedFrom = -1
    private var savePending = false

    /** The queue, the song and the place in it are kept (once a second at most) so the player bar is back after the app restarts. */
    fun saveSoon() {
        if (savePending) return
        savePending = true
        ui.postDelayed({ savePending = false; save() }, 1000)
    }

    /** The song and the place in it go to the settings (cheap, every few seconds); the queue's file is written only when the queue or
     *  the stretch of it that is kept changed. */
    fun save() {
        if (index !in queue.indices) {
            if (savedRev != -2 && savedRev != -1) disk.launch { saveFile.delete() }
            // (nothing has been played or brought back yet: the last queue is still to come)
            if (savedRev != -1) { savedRev = -2; savedFrom = -1 }
            return
        }
        val from = maxOf(0, index - 100)
        Prefs.set("pq.index", index - from)
        Prefs.set("pq.pos", if (atEnd) 0.0 else maxOf(0.0, now))
        if (queueRev == savedRev && from == savedFrom) return
        savedRev = queueRev; savedFrom = from
        val s = Saved(queue.subList(from, minOf(queue.size, from + 500)).toList(), from, more?.source)
        disk.launch { runCatching { val t = File(saveFile.path + ".tmp"); t.writeText(json.encodeToString(s)); t.renameTo(saveFile) } }
    }

    val hasSaved: Boolean get() = saveFile.exists()
    private suspend fun readSaved(): Saved? = withContext(Dispatchers.IO) { runCatching { json.decodeFromString<Saved>(saveFile.readText()) }.getOrNull() }
    /** the song the last queue was on, without bringing the queue back */
    suspend fun savedSong(): Item? = readSaved()?.queue?.getOrNull(Prefs.int("pq.index"))

    /** At launch: the last queue comes back, paused at the place it was left (nothing plays until the person presses play). */
    fun restore() { App.main { restoreNow() } }
    suspend fun restoreNow() {
        if (queue.isNotEmpty()) return
        val s = readSaved() ?: return
        val i = Prefs.int("pq.index")
        if (queue.isNotEmpty() || i !in s.queue.indices) return
        smoothChange = false
        more = s.more?.let { QueueMore(it) }
        queue = s.queue
        index = i
        savedRev = queueRev; savedFrom = 0
        load(autoplay = false, at = Prefs.double("pq.pos"))
        recheckNoLyrics()
    }

    // MARK: online songs

    /** online songs the server has said are saved in the library (`/YtSearch/Ensure`) */
    private val savedOnline = mutableSetOf<String>()
    /** a seek in an online song that the downloading file could not reach: done on the library copy once it is saved */
    private var seekWhenSaved: Double? = null
    private var cutRetries = 0
    private var watchJob: Job? = null

    /** not a file on the server yet: a YouTube / SoundCloud / catalogue result, or a Discover song not filed yet */
    fun isOnline(it: Item): Boolean = it.id !in savedOnline && (it.isVirtual || it.id in discoverIds)
    /** the playing song, when it started as the downloading stream (it keeps that to the end, even once saved) */
    private var onlineNow: String? = null
    /** the same, when it plays from the copy that was fetched ahead */
    private var heardNow: String? = null
    /** the playing song, while the server downloads it into the library: said over the bar */
    var taking by mutableStateOf<String?>(null); private set

    /** While an online song plays: asks every 2 s whether it is saved (4 min at most). Once it is, its details are fetched again and a
     *  seek the downloading file could not reach is done on the library copy. */
    private fun watchOnline(it: Item) {
        watchJob?.cancel()
        seekWhenSaved = null
        if (onlineNow != it.id) cutRetries = 0
        // a saved copy on the phone, or a song already in the library, is not the downloading stream
        onlineNow = if (isOnline(it) && SongCache.cached(it.id) == null) it.id else null
        val id = it.id
        heardNow = null
        taking = if (isOnline(it)) id else null
        suspend fun take() { if (untilSaved(id)) onSaved(id) else if (taking == id) taking = null }
        if (onlineNow == null) {
            // it plays from the copy the server fetched ahead: filed now that it is heard, not before
            if (!isOnline(it)) return
            heardNow = id
            LyricsKnown.filing(id)
            watchJob = App.main { while (!isPlaying) delay(1000); DebugLog.log("player", "an outside song is heard: filed now"); take() }
            return
        }
        LyricsKnown.filing(id)
        watchJob = App.main { take() }
    }

    /** Asks the server for the song until it is filed. False: it isn't an online song, or it can't be had. */
    private suspend fun untilSaved(id: String): Boolean {
        val until = clockMs() + 240_000
        while (clockMs() < until) {
            val r = parseJson(attempt { Api.request("/YtSearch/Ensure/$id", method = "POST", quiet = true) } ?: return false) // 404: not an online song
            if ((r["saved"] ?: r["Saved"]).bool == true) return true
            if ((r["error"] ?: r["Error"]).str != null) return false
            delay(2000)
        }
        return false
    }

    private var filingId: String? = null
    private var filingJob: Job? = null
    /** The next song isn't in the library yet: filed while this one plays, as only a file can be mixed, or be at an exact place on
     *  several phones. Only that one song, and only where it matters: nothing is filed that isn't about to be heard. */
    private fun fileNext() {
        val n = next?.takeIf { isOnline(it) && Net.playable(it) && (Together.on || Settings.crossfade && Mixes.supported && !holds) && repeatMode != "one" }?.id
        if (filingId == n) return
        filingJob?.cancel(); filingId = n
        if (n == null) return
        filingJob = App.main {
            while (!isPlaying) delay(2000)
            DebugLog.log("player", "the next song isn't in the library: filed now")
            val ok = untilSaved(n)
            DebugLog.log("player", if (ok) "the next song is filed" else "the next song could not be filed")
            if (ok) onSaved(n)
        }
    }

    /** a song the server is still taking in (online, just saved, or a Discover song): its lyrics may not be there yet */
    fun isNewToServer(id: String): Boolean = onlineNow == id || heardNow == id || id in savedOnline || id in discoverIds

    /** The live connection says an online song was filed: as if Ensure had said so (its polling stops). */
    fun serverSaved(raw: String) {
        val id = listOfNotNull(current?.id, onlineNow).firstOrNull { Scores.norm(it) == Scores.norm(raw) } ?: queue.firstOrNull { Scores.norm(it.id) == Scores.norm(raw) }?.id ?: raw
        if (id in savedOnline) { App.main { Api.freshSong(id)?.let { applyFresh(listOf(it)) } }; return } // said again: the server has changed it since (a better cover)
        if (onlineNow == id || heardNow == id) watchJob?.cancel()
        onSaved(id)
    }

    /** The server says a song has lyrics now, or has none: kept with the song, and the lyrics screen looks again. */
    fun lyricsTold(raw: String, has: Boolean) {
        val id = queue.firstOrNull { Scores.norm(it.id) == Scores.norm(raw) }?.id ?: raw
        LyricsKnown.tell(id, has)
        if (queue.any { it.id == id && it.hasLyrics != has }) {
            queue = queue.map { if (it.id == id) it.copy(hasLyrics = has) else it }
            queue.firstOrNull { it.id == id }?.let { SongCache.update(listOf(it)) }
        }
        App.main { LyricsStore.told(id, has); LyricsChanged.post(id) }
    }

    /** Songs in the queue said to have no lyrics may have got them while nothing was listening (the app was closed or away): asked
     *  in one go, for those coming up. */
    fun recheckNoLyrics() {
        askLyrics(queue.drop(maxOf(0, index)).take(100).filter { LyricsKnown.none(it) }.map { it.id }.distinct())
    }
    private val lyricsAsked = HashMap<String, Long>()
    /** The same for one song as it starts, or its screen is opened: lyrics are also added to songs long in the library, and the message
     *  that says so reaches only an app that is open. */
    fun recheckNoLyrics(it: Item) {
        val now = System.nanoTime() / 1_000_000_000
        if (!Net.online || isNewToServer(it.id) || now - (lyricsAsked[it.id] ?: -1000L) <= 60) return
        lyricsAsked[it.id] = now
        askLyrics(listOf(it.id))
    }
    private fun askLyrics(ids: List<String>) {
        if (ids.isEmpty()) return
        App.main {
            val r = attempt { Api.get<ItemsResult>("/Items", mapOf("userId" to Api.uid, "Ids" to ids.joinToString(","), "EnableUserData" to false), quiet = true) } ?: return@main
            for (it in r.items) if (it.hasLyrics == true) lyricsTold(it.id, true)
        }
    }

    private fun onSaved(id: String) {
        savedOnline += id
        if (taking == id) taking = null
        SongCache.nowFiled(id)
        LyricsKnown.filing(id)
        LyricsChanged.post(id) // the lyrics screen asks again at once
        val t = seekWhenSaved
        if (current?.id == id && onlineNow == id && t != null) { seekWhenSaved = null; reopen(t) }
        else if (current?.id == id && onlineNow == id && stalled && pendingStart == null && !holding) reopen(now) // it had run dry waiting for more
        // what streams doesn't know its exact place: on from the file, once it is on the phone (songSaved)
        current?.let { if (Together.on && it.id == id && !onFile && cur?.join == null) { realign = id; SongCache.fetch(it) } }
        if (current?.id == id || next?.id == id) { SongCache.precache(queue, index, discoverIds - savedOnline); prepareNext() } // (and its mix)
        App.main { Api.freshSong(id)?.let { applyFresh(listOf(it)) } }
    }

    /** A stalled or failed stream, picked up again from where it stopped: at once from the saved copy if the song is on the phone,
     *  otherwise when the connection comes back (Net calls this). */
    fun recover(always: Boolean = false) {
        val it = current ?: return
        if (!wantsPlay || onFile && !onTv || warming) return
        if (!always && !SongCache.isSaved(it.id)) return
        if (!stalled && !holding && failedInARow == 0 && !broke && cur != null) return
        // long after it gave up, with the app away: music that starts by itself would only startle
        if (Front.away && gaveUp > 0 && clockMs() - gaveUp > 600_000) return
        failedInARow = 0
        cutRetries = 0
        load(at = maxOf(0.0, seekTarget ?: position))
    }

    /** The current song replaced by a fresh stream at `t` (the library copy once saved); the next song stays queued behind it. `file`:
     *  its saved copy, instead of a stream. */
    private fun reopen(t: Double, file: File? = null) {
        val it = current ?: return
        realign = null
        val url = Api.keyed("/Audio/${it.id}/stream", mapOf("static" to true, "lib" to if (it.id in savedOnline) 1 else null, "deviceId" to Session.deviceId)) ?: return
        val old = heardKey == cur?.key || cur?.join != null && heardId == it.id
        dropMix()
        val x = track(it, url, file, tee = false)
        waitJob?.cancel()
        triedUniversal = true // already the plain file: a failure goes on to the next song
        quietly {
            exo.pause()
            val p = exo
            if (p !is ExoPlayer || p.mediaItemCount == 0) put(x, (t * 1000).toLong())
            else { val i = p.currentMediaItemIndex; p.addMediaSource(i + 1, media(x)); p.seekTo(i + 1, (t * 1000).toLong()); p.removeMediaItems(0, i + 1) }
            if (exo.playbackState == Player.STATE_IDLE) exo.prepare()
        }
        cur = x; opened = false; broke = false
        if (old) { heardKey = x.key; heardT = -1.0 } // the time heard so far is kept
        prune()
        clock.reset()
        // it plays once it is at its place (ready); a second seek before then only changes the place
        pendingStart = t
        seekToken++
        seekTarget = t; position = t
        loading = wantsPlay
        prepareNext()
        changed()
    }

    private var warmJob: Job? = null
    /** online songs whose first bytes the server has (their stream answers at once) */
    private val warmed = mutableSetOf<String>()
    private fun needsWarm(it: Item): Boolean = isOnline(it) && it.id !in warmed && !SongCache.isSaved(it.id)

    private val warmClient by lazy { songClient.newBuilder().readTimeout(60, TimeUnit.SECONDS).build() }
    /** Asks for the first 2 bytes until the server has them: 503 means "downloading, retry" (every 0.5 s, about 30 s at most). False on
     *  any other answer or no connection: the song then goes the usual way (and fails over as usual). */
    private suspend fun waitForStream(url: String): Boolean {
        val until = clockMs() + 30_000
        while (clockMs() < until) {
            val code = attempt { warmClient.newCall(Request.Builder().url(url).header("Range", "bytes=0-1").build()).await().use { it.code } } ?: return false
            if (code == 200 || code == 206) return true
            if (code != 503) return false
            delay(500)
        }
        return false
    }

    // MARK: songs from Discover

    /** Songs started from Discover › Music. The server files each into the library during its first seconds of play (same id); its
     *  album and picture arrive a little later, so its details are fetched again after it starts. */
    private val discoverIds = mutableSetOf<String>()
    fun markDiscover(ids: List<String>) { discoverIds += ids }

    private fun refreshIfDiscover(it: Item) {
        if (it.id !in discoverIds && !fileNamed(it)) return
        val id = it.id
        App.main {
            for (wait in listOf(15_000L, 40_000L)) { // once it has settled; again in case the picture was still coming
                delay(wait)
                val fresh = Api.freshSong(id) ?: continue
                applyFresh(listOf(fresh))
                if (fresh.imageTag("Primary") != null || fresh.albumPrimaryImageTag != null) break
            }
            discoverIds -= id
        }
    }

    /** Newer details of songs (after the server filed them) replace the kept ones: the queue, the lock screen, the saved songs.
     *  `newPicture`: its picture was changed on purpose, so the kept cover goes */
    fun applyFresh(fresh: List<Item>, newPicture: Boolean = false) {
        val by = fresh.associateBy { it.id }
        // a Discover song keeps the cover it was chosen by (the filed copy's picture can be the video's still)
        fun keep(f: Item, old: Item) = f.copy(cover = if (f.cover == null && !newPicture) old.cover else f.cover, guest = old.guest, tk = old.tk)
        val q = queue.map { old -> by[old.id]?.let { keep(it, old) } ?: old }
        if (q != queue) queue = q
        val here = q.associateBy { it.id }
        SongCache.update(fresh.map { here[it.id] ?: it }, newPicture)
        tell()
    }

    /** a song kept with its file's name instead of its title (saved while the server was still filing it) */
    fun fileNamed(it: Item): Boolean = (it.name ?: "").let { n -> n.startsWith("ct-") || n.startsWith("yt-") || n.startsWith("sc-") }

    private var fixedNames = false
    /** Once a launch: every kept song named like a file (in the queue or saved on the phone) is fetched again and replaced. */
    fun fixFileNames() {
        if (fixedNames) return
        fixedNames = true
        App.main {
            val ids = (queue + withContext(Dispatchers.IO) { SongCache.savedItems() }).filter(::fileNamed).map { it.id }.distinct()
            val good = ids.chunked(100).flatMap { part ->
                attempt { Api.items(mapOf("Ids" to part.joinToString(","), "Fields" to "AlbumArtist,RunTimeTicks,PrimaryImageAspectRatio", "EnableUserData" to true)) } ?: emptyList()
            }.filter { !fileNamed(it) }
            if (good.isNotEmpty()) applyFresh(good)
        }
    }

    // MARK: the next song, ready behind this one

    private var prepPending = false
    fun needPrep() {
        if (prepPending) return
        prepPending = true
        ui.post { prepPending = false; prepareNext(); tell() }
    }

    private fun dropPrepared() {
        val p = prepared ?: return
        quietly { for (i in exo.mediaItemCount - 1 downTo 0) if (exo.getMediaItemAt(i).mediaId == p.key) exo.removeMediaItem(i) }
        prepared = null
        prune()
    }

    /** Queues the next song behind the playing one (from its saved copy when there is one), so it starts the moment this one ends. */
    private fun prepareNext() {
        if (cur?.shown == false) return // (the next song is already in what plays)
        mixSoon()
        // an unplayable next song (offline, not saved) is not queued: the end of this one then skips ahead to one that is; nor an online
        // song not downloaded yet: the server answers its early load with 503; it is loaded when it becomes the current song
        val want = if (repeatMode == "one") null else next?.takeIf { Net.playable(it) && !needsWarm(it) }
        if (prepared != null && prepared?.it?.id == want?.id) return
        dropPrepared()
        val p = exo as? ExoPlayer ?: return // (a television is given one song at a time)
        if (want == null || cur == null || broke) return
        val file = SongCache.cached(want.id)
        val url = source(want, original = false, ahead = true) ?: return
        // kept as it streams, unless the cache is already downloading it (on Wi-Fi): never fetched twice
        // a next song the server doesn't have yet: only its first seconds are fetched ahead, never the whole file, and the request
        // says prefetch=1 so the server doesn't file it into the library until it is really played
        val t = track(want, url, file, tee = !SongCache.isBusy(want.id), gate = file == null && isOnline(want))
        quietly { p.addMediaSource(media(t)) }
        prepared = t
    }

    // MARK: heard time (Monarth score): seconds of the current song actually heard (forward progress of its own clock)

    private var heardId = ""
    private var heardKey = ""
    private var heard = 0.0
    private var heardDur = 0.0
    private var heardT = -1.0
    private var heardSaved = 0L
    private val heardHere: Boolean get() = made?.currentMediaItem?.mediaId == heardKey

    /** seconds the given song has been heard so far, if it is the one playing */
    fun heardSoFar(id: String): Double? {
        if (heardId.isEmpty() || Scores.norm(heardId) != Scores.norm(id)) return null
        sampleHeard()
        return heard
    }

    private fun startHeard(t: Track) {
        movedOn = 0.0
        // (the same song asked for again after its connection dropped: what was heard so far counts on)
        if (heardId == t.it.id) { heardKey = t.key; heardT = -1.0; return }
        if (heardId.isNotEmpty()) finishHeard()
        heardId = t.it.id; heardKey = t.key; heard = 0.0; heardDur = t.it.seconds; heardT = -1.0
    }

    /** Adds the playback progress since the last look. Pauses (clock still), seeks and stalls (jumps) never count. */
    private fun sampleHeard() {
        val p = made ?: return
        if (heardId.isEmpty() || !heardHere) return
        val t = p.currentPosition / 1000.0
        if (heardT >= 0 && p.playWhenReady) { val d = t - heardT; if (d > 0 && d <= 1.5) { heard += d; movedOn += d; if (movedOn >= 4) failedInARow = 0 } }
        heardT = t
        if (cutKey == null && cur?.join == null && p.duration != C.TIME_UNSET && p.duration > 0) heardDur = (p.duration / 1000.0).let { d -> current?.takeIf { it.id == heardId }?.let { length(d, it) } ?: d }
        // kept every 5 s, so a play cut short by the app being closed is still reported at the next launch
        if (clockMs() - heardSaved > 5000) { heardSaved = clockMs(); Prefs.set("scorePending", "$heardId|$heard|$heardDur") }
    }

    /** The song stopped or another is taking over: report what was heard (once), then forget it. */
    private fun finishHeard(ended: Boolean = false) {
        if (heardId.isEmpty()) return
        if (!ended) sampleHeard()
        if (heardDur - heard < 0.6 && heard > 0 && ended) heard = heardDur // ended: the last half second was heard too
        val id = heardId; val h = heard; val d = heardDur
        heardId = ""; heardKey = ""; heard = 0.0; heardT = -1.0
        Prefs.set("scorePending", null)
        Scores.reportPlay(id, h, d)
    }

    // MARK: server reports

    /** the song the server was last told is playing */
    private var told: String? = null
    private var lastSent: Job? = null
    private fun report(kind: String, ended: Boolean = false) {
        if (kind == "Stopped") finishHeard(ended)
        val it = current
        if (kind == "Stopped") told = null
        if (it == null || !Session.isSignedIn) return
        val path = when (kind) { "Playing" -> "/Sessions/Playing"; "Stopped" -> "/Sessions/Playing/Stopped"; else -> "/Sessions/Playing/Progress" }
        val at = if (ended) maxOf(duration, position) else maxOf(0.0, now)
        // a song that has just started is playing, whatever isPlaying still says from the song before
        val body = mapOf("ItemId" to it.id, "PositionTicks" to (at * 10_000_000).toLong(), "IsPaused" to if (kind == "Playing") false else !isPlaying, "CanSeek" to true)
        if (kind == "Playing") Local.countPlay(it.id)
        // no connection: a finished song is kept and reported when the server answers again (its play count, last played), with the
        // time it was played, so the server counts it on the right day
        val late = body + ("PlayedAt" to Instant.now().truncatedTo(ChronoUnit.SECONDS).toString())
        if (!Net.online) { if (kind == "Stopped") ReportOutbox.add(path, late); return }
        if (kind == "Playing") told = it.id
        val before = lastSent
        lastSent = App.main {
            withTimeoutOrNull(5000) { before?.join() } // in the order they happened
            try { Api.request(path, method = "POST", body = body, quiet = true) }
            catch (e: IOException) { if (kind == "Stopped") ReportOutbox.add(path, late) }
            catch (e: ApiError) {}
        }
    }

    // MARK: lock screen, notification, headset (PlaybackService)

    /** what the outside sees: one of these, and whether it is meant to be playing */
    val outside: Int get() = when {
        current == null -> Player.STATE_IDLE
        awaiting -> Player.STATE_BUFFERING // (as if about to play: its notification stays, and the app with it)
        made?.isPlaying == true || !wantsPlay || gaveUp > 0 || interrupted -> Player.STATE_READY
        else -> Player.STATE_BUFFERING
    }
    val outsidePlays: Boolean get() = current != null && (awaiting || wantsPlay && gaveUp == 0L)
    val isInterrupted: Boolean get() = interrupted
    val really: Boolean get() = made?.isPlaying == true && seekTarget == null

    private var telling = false
    private fun tell() {
        if (telling) return
        telling = true
        ui.post { telling = false; PlaybackService.tell() }
    }

    /** Puts the song back in the notification (a film that closed cleared it). */
    fun republishNowPlaying() = tell()
    /** The notification's heart shows whether the playing song is a favourite. */
    fun refreshLike(it: Item) = tell()
}

/** What the person has just (un)favourited, by item id (lists show items fetched earlier, so their own flag goes stale). */
object Favs {
    val map = mutableStateMapOf<String, Boolean>()
    fun isFav(it: Item): Boolean = map[it.id] ?: it.isFavourite
    fun set(id: String, on: Boolean) { map[id] = on }
    fun toggle(it: Item) {
        val was = isFav(it)
        set(it.id, !was)
        Scores.like(it.id, !was, PlayerModel.heardSoFar(it.id))
        if (PlayerModel.current?.id == it.id) PlayerModel.refreshLike(it)
        App.main {
            if (Api.setFavourite(it.id, !was)) return@main
            // it didn't reach the server: the heart goes back to what the server has
            if (isFav(it) != !was) return@main // pressed again meanwhile
            set(it.id, was)
            Scores.like(it.id, was)
            if (PlayerModel.current?.id == it.id) PlayerModel.refreshLike(it)
        }
    }
}

/** How good a song sounds, in a word or two: "Hi-Res Lossless" and "Lossless" where nothing was thrown away, "320 kbps" where something was. */
data class SoundTone(val text: String, val lossless: Boolean) {
    companion object {
        /** null where it can't be said (a compressed song whose rate isn't known yet) */
        fun of(mime: String?, hz: Int, rate: Int): SoundTone? {
            // (more than a CD or a studio's 48 kHz, as Apple Music has it)
            if (mime in listOf("audio/flac", "audio/alac", "audio/raw", "audio/wav")) return SoundTone(if (hz > 48_000) "Hi-Res Lossless" else "Lossless", true)
            if (mime == null || rate < 8000) return null
            // (a rate next to one of the usual ones is that one: what is measured is a little off)
            val k = rate / 1000.0
            return SoundTone("${listOf(64, 96, 128, 160, 192, 224, 256, 320).firstOrNull { kotlin.math.abs(it - k) <= it * 0.03 } ?: kotlin.math.round(k).toInt()} kbps", false)
        }
        /** the sound of a file */
        fun of(f: java.io.File): androidx.media3.common.Format? = runCatching {
            val m = android.media.MediaExtractor()
            try {
                m.setDataSource(f.path)
                (0 until m.trackCount).map { m.getTrackFormat(it) }.firstOrNull { it.getString(android.media.MediaFormat.KEY_MIME)?.startsWith("audio/") == true }?.let {
                    androidx.media3.common.Format.Builder().setSampleMimeType(it.getString(android.media.MediaFormat.KEY_MIME)).setSampleRate(it.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE)).build()
                }
            } finally { m.release() }
        }.getOrNull()
    }
}
