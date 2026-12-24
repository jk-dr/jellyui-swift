package app.monarth.android

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.Cast
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.MediaTrack
import com.google.android.gms.cast.TextTrackStyle
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.SessionProvider
import com.google.android.gms.cast.framework.media.CastMediaOptions
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.PendingResult
import com.google.android.gms.common.images.WebImage
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.Executors

/** Named in the manifest: Google's own receiver, which plays any address, and none of the framework's own notification or session (the
 *  app has its own). */
class TvOptions : OptionsProvider {
    override fun getCastOptions(c: Context): CastOptions = CastOptions.Builder().setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
        .setStopReceiverApplicationWhenEndingSession(true).setResumeSavedSession(false).setEnableReconnectionService(false)
        .setCastMediaOptions(CastMediaOptions.Builder().setMediaSessionEnabled(false).setNotificationOptions(null).build()).build()
    override fun getAdditionalSessionProviders(c: Context): List<SessionProvider>? = null
}

/** The televisions and speakers (Chromecast) near the phone, and the one that plays. Nothing of it runs until a player is on screen:
 *  they are looked for only while a CastButton (or `LookForTelevisions`) is shown. */
object Television {
    class Place(val id: String, val name: String)
    /** the ones found */
    var found by mutableStateOf<List<Place>>(emptyList()); private set
    /** the one that plays, by its name (null: the phone) */
    var name by mutableStateOf<String?>(null); private set
    /** the one being connected to */
    var joining by mutableStateOf<String?>(null); private set
    val on: Boolean get() = session != null
    /** whether there is anything to press a button for */
    val near: Boolean get() = found.isNotEmpty() || name != null || joining != null

    private var cast: CastContext? = null
    private var asked = false
    private var session: CastSession? = null
    /** null while the connection is away for a moment */
    val client: RemoteMediaClient? get() = if (away) null else session?.remoteMediaClient
    private var away = false
    /** the player whose film or song it has */
    var owner: TvPlayer? = null
    /** the film on screen: it goes to the television, and comes back */
    var film: VideoStage? = null

    // MARK: finding them

    private val router by lazy { MediaRouter.getInstance(App.ctx) }
    private var lookers = 0
    private val seen = object : MediaRouter.Callback() {
        override fun onRouteAdded(r: MediaRouter, i: MediaRouter.RouteInfo) = list()
        override fun onRouteRemoved(r: MediaRouter, i: MediaRouter.RouteInfo) = list()
        override fun onRouteChanged(r: MediaRouter, i: MediaRouter.RouteInfo) = list()
    }
    private fun routes(): List<MediaRouter.RouteInfo> { val s = cast?.mergedSelector ?: return emptyList(); return router.routes.filter { it.isEnabled && !it.isDefaultOrBluetooth && it.matchesSelector(s) } }
    private fun list() { val l = routes().map { Place(it.id, it.name) }.sortedBy { it.name.lowercase() }; if (l.map { it.id to it.name } != found.map { it.id to it.name }) found = l }

    /** Phones without Google's services have none of this. */
    private fun ready(f: (CastContext) -> Unit) {
        cast?.let { f(it); return }
        if (asked) return
        asked = true
        val ok = runCatching { GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(App.ctx) == ConnectionResult.SUCCESS }.getOrDefault(false)
        if (!ok) { DebugLog.log("tv", "no Google Play services"); return }
        val back = Executors.newSingleThreadExecutor()
        runCatching {
            CastContext.getSharedInstance(App.ctx, back).addOnCompleteListener(App.ctx.mainExecutor) { t ->
                back.shutdown()
                val c = if (t.isSuccessful) t.result else null
                if (c == null) { DebugLog.log("tv", "not available: ${t.exception}"); return@addOnCompleteListener }
                cast = c
                c.sessionManager.addSessionManagerListener(sessions, CastSession::class.java)
                DebugLog.log("tv", "ready")
                f(c)
            }
        }.onFailure { DebugLog.log("tv", "not available: $it") }
    }
    fun look() {
        lookers++
        if (cast == null) ready { if (lookers > 0) begin() } else if (lookers == 1) begin()
    }
    private fun begin() { val s = cast?.mergedSelector ?: return; router.addCallback(s, seen, MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY); list() }
    fun rest() { lookers = maxOf(0, lookers - 1); if (lookers == 0 && cast != null) router.removeCallback(seen) }

    // MARK: going to one, and back

    fun join(p: Place) {
        val r = routes().firstOrNull { it.id == p.id } ?: return
        joining = p.name
        DebugLog.log("tv", "connecting")
        router.selectRoute(r)
    }
    fun leave() { cast?.sessionManager?.endCurrentSession(true) }

    private val sessions = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(s: CastSession) { if (joining == null) joining = s.castDevice?.friendlyName ?: "Chromecast" }
        override fun onSessionStarted(s: CastSession, id: String) = joined(s)
        override fun onSessionResumed(s: CastSession, was: Boolean) { if (session === s) { away = false; owner?.back() } else joined(s) }
        override fun onSessionStartFailed(s: CastSession, e: Int) { joining = null; DebugLog.log("tv", "could not connect: $e"); Confirm.ask(Notice("Couldn’t connect", "That device didn’t answer. Check it is on and on the same Wi-Fi.")) }
        /** (its place in the film is still known here, not once it has ended) */
        override fun onSessionEnding(s: CastSession) { owner?.hold() }
        override fun onSessionEnded(s: CastSession, e: Int) = left()
        override fun onSessionResuming(s: CastSession, id: String) {}
        override fun onSessionResumeFailed(s: CastSession, e: Int) = left()
        override fun onSessionSuspended(s: CastSession, why: Int) { owner?.hold(); away = true; owner?.away() }
    }
    private val status = object : RemoteMediaClient.Callback() { override fun onStatusUpdated() { owner?.status() } }
    private val sound = object : Cast.Listener() { override fun onVolumeChanged() { owner?.refresh(); PlaybackService.tell() } }

    private fun joined(s: CastSession) {
        session = s; away = false; joining = null
        name = s.castDevice?.friendlyName ?: "Chromecast"
        s.remoteMediaClient?.registerCallback(status)
        s.addCastListener(sound)
        DebugLog.log("tv", "connected")
        PlayerModel.playOn(songs)
        film?.tvChanged()
    }
    private fun left() {
        val s = session
        joining = null
        if (s == null) return
        s.remoteMediaClient?.unregisterCallback(status); s.removeCastListener(sound)
        session = null; away = false; name = null
        DebugLog.log("tv", "back on the phone")
        PlayerModel.playOn(null)
        film?.tvChanged()
        owner = null
        awake(false)
    }
    /** the music's player there */
    private val songs by lazy { TvPlayer() }

    fun picture(url: String?): String? = TvLogic.picture(url, Session.server, Session.token)

    // MARK: its volume (the phone's volume keys move it)

    @OptIn(UnstableApi::class)
    val INFO: DeviceInfo = DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE).setMaxVolume(20).build()
    var volume: Int
        get() = runCatching { ((session?.volume ?: 0.0) * 20).toInt().coerceIn(0, 20) }.getOrDefault(0)
        set(v) { runCatching { session?.volume = v.coerceIn(0, 20) / 20.0 } }
    var muted: Boolean
        get() = runCatching { session?.isMute ?: false }.getOrDefault(false)
        set(v) { runCatching { session?.isMute = v } }

    // (the queue is the phone's: it has to be awake when a song ends there, to send the next)
    private val lock by lazy { App.ctx.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "monarth:tv").apply { setReferenceCounted(false) } }
    private var held = false
    fun awake(on: Boolean) { if (on == held) return; held = on; runCatching { if (on) lock.acquire(6 * 3600_000L) else lock.release() } }
}

/** A Chromecast as a player like any other: one film or song at a time, loaded, moved and paused there. (Media3's own remote player says
 *  neither that an item ended nor that it failed, and takes no subtitles; the app's queue and its next episode live on both.) */
@OptIn(UnstableApi::class)
class TvPlayer : SimpleBasePlayer(Looper.getMainLooper()) {
    private val ui = Handler(Looper.getMainLooper())
    private var item: MediaItem? = null
    private var on = false
    private var why = Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST
    private var phase = Player.STATE_IDLE
    private var error: PlaybackException? = null
    private var speed = 1f
    /** where it is, last known or on its way to (`held`: this is shown, not the television's own clock) */
    private var place = 0L
    private var held = true
    /** goes up with every load: an answer to an older one says nothing */
    private var run = 0
    private var sent = false
    /** the television has said it has this item, and that it plays (or is paused) as asked */
    private var seen = false
    private var settled = false
    /** seeks, plays and pauses it hasn't answered yet: until then the phone shows what was asked */
    private var moving = 0
    private var pressing = 0
    private var gone = false
    /** the subtitle shown (a stream index; -1: none) */
    private var sub = -1
    private var sentSub = -1

    private val mine: Boolean get() = Television.owner === this
    private val client: RemoteMediaClient? get() = if (mine) Television.client else null
    private val what: TvItem? get() = item?.localConfiguration?.tag as? TvItem
    private val key: String get() = "${item?.mediaId}#$run"

    private fun at(): Long {
        if (!held) client?.approximateStreamPosition?.let { if (it > 0) place = it }
        return place
    }
    private fun length(): Long = (if (seen) client?.streamDuration ?: 0L else 0L).takeIf { it > 0 } ?: ((what?.seconds ?: 0.0) * 1000).toLong()

    override fun getState(): State {
        val b = State.Builder().setAvailableCommands(COMMANDS).setPlayWhenReady(on, why).setPlaybackParameters(PlaybackParameters(speed))
            .setDeviceInfo(Television.INFO).setDeviceVolume(Television.volume).setIsDeviceMuted(Television.muted)
        val i = item ?: return b.setPlaybackState(Player.STATE_IDLE).build()
        val long = length(); val live = what?.live == true
        return b.setPlaylist(listOf(MediaItemData.Builder(key).setMediaItem(i).setIsSeekable(!live).setDurationUs(if (long > 0 && !live) long * 1000 else C.TIME_UNSET).build()))
            .setContentPositionMs { at() }.setPlaybackState(phase).setPlayerError(if (phase == Player.STATE_IDLE) error else null).build()
    }
    fun refresh() { if (!gone) { invalidateState(); Television.awake(Television.owner?.busy == true) } }
    private val busy: Boolean get() = on && (phase == Player.STATE_READY || phase == Player.STATE_BUFFERING)

    // MARK: asking

    private fun load() {
        Television.owner?.let { if (it !== this) it.lost() }
        Television.owner = this
        run++; sent = false; seen = false; settled = false; moving = 0; pressing = 0; held = true; error = null
        phase = Player.STATE_BUFFERING
        val n = run
        // (what is set right after it, playing or its speed, goes with it)
        ui.post { if (n == run && !gone && mine) send() }
    }

    private fun send() {
        val c = client ?: return // away for a moment: `back` sends it
        val w = what ?: return fail()
        sent = true
        val n = run
        val m = MediaMetadata(if (w.music) MediaMetadata.MEDIA_TYPE_MUSIC_TRACK else MediaMetadata.MEDIA_TYPE_MOVIE)
        m.putString(MediaMetadata.KEY_TITLE, w.title)
        if (w.line.isNotEmpty()) m.putString(if (w.music) MediaMetadata.KEY_ARTIST else MediaMetadata.KEY_SUBTITLE, w.line)
        if (w.album.isNotEmpty()) m.putString(MediaMetadata.KEY_ALBUM_TITLE, w.album)
        w.picture?.let { m.addImage(WebImage(android.net.Uri.parse(it))) }
        val info = MediaInfo.Builder(key).setContentUrl(w.url).setContentType(w.type).setMetadata(m).setStreamType(if (w.live) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED)
        if (w.seconds > 0) info.setStreamDuration((w.seconds * 1000).toLong())
        if (w.tracks.isNotEmpty()) info.setTextTrackStyle(TextTrackStyle().apply {
            fontScale = (Settings.subSize / 20f).coerceIn(0.5f, 2f); foregroundColor = -1; backgroundColor = if (Settings.subBackground) 0xB3000000.toInt() else 0
            edgeType = TextTrackStyle.EDGE_TYPE_OUTLINE; edgeColor = 0xFF000000.toInt()
        }).setMediaTracks(w.tracks.map { t ->
            MediaTrack.Builder(t.id, MediaTrack.TYPE_TEXT).setContentId(t.url).setContentType("text/vtt").setSubtype(MediaTrack.SUBTYPE_SUBTITLES).setName(t.name).setLanguage(t.language ?: "und").build()
        })
        val q = MediaLoadRequestData.Builder().setMediaInfo(info.build()).setAutoplay(on).setPlaybackRate(speed.toDouble())
        if (!w.live) q.setCurrentTime(place)
        q.setActiveTrackIds(tracks()); sentSub = sub
        c.load(q.build()).setResultCallback { r ->
            if (n != run || !mine) return@setResultCallback
            if (!r.status.isSuccess && r.status.statusCode != RemoteMediaClient.STATUS_REPLACED && !seen) { DebugLog.log("tv", "refused: ${r.status.statusCode}"); fail() } else status()
        }
    }
    private fun fail() {
        if (phase == Player.STATE_IDLE) return
        hold(); phase = Player.STATE_IDLE
        error = PlaybackException("the television could not play it", null, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED)
        refresh()
    }
    /** `answered` once the television has said what became of it */
    private fun ask(r: PendingResult<RemoteMediaClient.MediaChannelResult>, answered: () -> Unit) { val n = run; r.setResultCallback { if (n == run && mine) { answered(); status() } } }

    private fun tracks(): LongArray = what?.tracks?.firstOrNull { it.id == TvLogic.track(sub) }?.let { longArrayOf(it.id) } ?: LongArray(0)
    fun subtitle(index: Int) { sub = index; if (settled) subs() }
    private fun subs() { if (sub == sentSub) return; sentSub = sub; client?.setActiveMediaTracks(tracks()) }

    // MARK: what it says

    fun status() {
        val c = client ?: return
        val s = c.mediaStatus ?: return
        if (!sent) return
        val theirs = s.mediaInfo?.contentId
        if (!seen) { if (theirs != key) return; seen = true } // still about the one before
        else if (theirs != null && theirs != key) { lost(); return } // another phone put something else on
        when (s.playerState) {
            MediaStatus.PLAYER_STATE_PLAYING, MediaStatus.PLAYER_STATE_PAUSED -> {
                val plays = s.playerState == MediaStatus.PLAYER_STATE_PLAYING
                if (!settled) { settled = true; subs(); if (plays != on) press() }
                if (pressing == 0 && plays != on) { on = plays; why = Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE }
                if (moving == 0) { held = false; phase = Player.STATE_READY }
            }
            MediaStatus.PLAYER_STATE_BUFFERING, MediaStatus.PLAYER_STATE_LOADING -> phase = Player.STATE_BUFFERING
            MediaStatus.PLAYER_STATE_IDLE -> when (s.idleReason) {
                MediaStatus.IDLE_REASON_FINISHED -> { place = maxOf(length(), at()); held = true; phase = Player.STATE_ENDED }
                MediaStatus.IDLE_REASON_ERROR -> { DebugLog.log("tv", "stopped with an error"); fail(); return }
                MediaStatus.IDLE_REASON_CANCELED, MediaStatus.IDLE_REASON_INTERRUPTED -> { lost(); return }
            }
        }
        refresh()
    }
    /** it stays where it is known to be */
    fun hold() { at(); held = true }
    /** the connection went for a moment: it is waited for */
    fun away() { if (phase == Player.STATE_READY) phase = Player.STATE_BUFFERING; refresh() }
    fun back() { if (item == null || phase == Player.STATE_IDLE) return; if (sent) status() else send() }
    /** something else plays there now */
    fun lost() { if (phase == Player.STATE_IDLE) return; hold(); phase = Player.STATE_IDLE; on = false; why = Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE; refresh() }

    // MARK: what is asked of it

    private fun done(): ListenableFuture<*> { ui.post { if (!gone) Television.awake(Television.owner?.busy == true) }; return Futures.immediateVoidFuture() }
    private fun press() { val c = client ?: return; pressing++; ask(if (on) c.play() else c.pause()) { pressing-- } }

    override fun handleSetPlayWhenReady(play: Boolean): ListenableFuture<*> {
        on = play; why = Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST
        if (settled && phase != Player.STATE_IDLE && phase != Player.STATE_ENDED) press()
        return done()
    }
    /** (also after it was stopped, or something else had the television) */
    override fun handlePrepare(): ListenableFuture<*> { if (item != null && phase == Player.STATE_IDLE) load(); return done() }
    override fun handleStop(): ListenableFuture<*> { halt(); return done() }
    private fun halt() { hold(); if (sent && phase != Player.STATE_IDLE) client?.stop(); run++; sent = false; seen = false; settled = false; phase = Player.STATE_IDLE; error = null }
    override fun handleRelease(): ListenableFuture<*> {
        halt(); gone = true; item = null
        if (mine) { Television.owner = null; Television.awake(false) }
        return Futures.immediateVoidFuture()
    }
    override fun handleSetPlaybackParameters(p: PlaybackParameters): ListenableFuture<*> {
        speed = p.speed.coerceIn(0.5f, 2f) // all it can do
        if (seen) client?.setPlaybackRate(speed.toDouble())
        return done()
    }
    override fun handleSetMediaItems(l: List<MediaItem>, i: Int, ms: Long): ListenableFuture<*> {
        val next = l.getOrNull(maxOf(0, i))
        if (next == null) { halt(); item = null; place = 0; return done() }
        item = next
        place = if (ms == C.TIME_UNSET) 0 else ms
        load()
        return done()
    }
    override fun handleRemoveMediaItems(from: Int, to: Int): ListenableFuture<*> { halt(); item = null; place = 0; return done() }
    override fun handleSeek(i: Int, ms: Long, command: Int): ListenableFuture<*> {
        val to = if (ms == C.TIME_UNSET) 0 else ms
        place = to; held = true
        val c = client
        if (phase == Player.STATE_IDLE) return done() // it opens there
        if (phase == Player.STATE_ENDED || c == null || !settled) { load(); return done() }
        phase = Player.STATE_BUFFERING; moving++
        ask(c.seek(to)) { moving-- }
        return done()
    }
    override fun handleSetDeviceVolume(v: Int, flags: Int): ListenableFuture<*> { Television.volume = v; return done() }
    override fun handleIncreaseDeviceVolume(flags: Int): ListenableFuture<*> { Television.volume += 1; return done() }
    override fun handleDecreaseDeviceVolume(flags: Int): ListenableFuture<*> { Television.volume -= 1; return done() }
    override fun handleSetDeviceMuted(m: Boolean, flags: Int): ListenableFuture<*> { Television.muted = m; return done() }

    companion object {
        val VOLUME = intArrayOf(Player.COMMAND_GET_DEVICE_VOLUME, Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS, Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS)
        private val COMMANDS = Player.Commands.Builder().addAll(Player.COMMAND_PLAY_PAUSE, Player.COMMAND_PREPARE, Player.COMMAND_STOP, Player.COMMAND_RELEASE, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_DEFAULT_POSITION,
            Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD, Player.COMMAND_SET_SPEED_AND_PITCH, Player.COMMAND_SET_MEDIA_ITEM, Player.COMMAND_CHANGE_MEDIA_ITEMS, Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
            Player.COMMAND_GET_TIMELINE, Player.COMMAND_GET_METADATA, Player.COMMAND_GET_AUDIO_ATTRIBUTES, Player.COMMAND_GET_TRACKS).addAll(*VOLUME).build()
    }
}

// MARK: - The button

/** Looks for televisions while the screen it is on is seen. */
@Composable
fun LookForTelevisions() = LifecycleStartEffect(Unit) { Television.look(); onStopOrDispose { Television.rest() } }

/** The places it can play, for a menu or a tray: the phone when it is elsewhere, then each one found. */
class TvLine(val label: String, val on: Boolean, val phone: Boolean, val press: () -> Unit)
fun tvLines(): List<TvLine> {
    val now = Television.name
    return listOf(TvLine("This phone", now == null, true) { if (now != null) Television.leave() }) + Television.found.map { p -> TvLine(p.name, p.name == now, false) { if (p.name != now) Television.join(p) } }
}

/** Plays the music (or the film) on a television: only there once one is found, or while one plays. It looks for them itself, only
 *  while it is on screen. */
@Composable
fun CastButton(modifier: Modifier = Modifier) {
    LookForTelevisions()
    if (!Television.near) return
    var open by remember { mutableStateOf(false) }
    val on = Television.name != null
    Box(modifier) {
        Box(Modifier.tap(label = Television.name?.let { "Playing on $it" } ?: "Play on a television") { open = true }.size(44.dp), Alignment.Center) { Sym(if (on) Icons.Rounded.CastConnected else Icons.Rounded.Cast, 22, if (on) Pink else hex(0xF2F2F2)) }
        Menu(open, { open = false }) { for (l in tvLines()) MenuItem(l.label, if (l.phone) Icons.Rounded.PhoneAndroid else Icons.Rounded.Tv, l.on) { open = false; l.press() } }
    }
}
