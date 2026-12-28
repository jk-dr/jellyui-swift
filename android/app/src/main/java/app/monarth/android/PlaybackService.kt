package app.monarth.android

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.HeartRating
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Rating
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaButtonReceiver
import androidx.media3.session.MediaController
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.Dispatchers
import java.lang.ref.WeakReference
import kotlin.math.abs

/** What the notification, the lock screen, headsets, watches and cars see and press: the app's own queue, as a player.
 *  Every press goes to PlayerModel; nothing is played here. */
@OptIn(UnstableApi::class)
class PlayerFace : SimpleBasePlayer(Looper.getMainLooper()) {
    private var list: List<MediaItemData> = emptyList()
    private var first = 0
    private var made: List<Any?> = emptyList()
    /** what the outside was last told: the place, when, and whether it moves */
    private var toldAt = 0.0
    private var toldWhen = 0L
    private var toldMoving = false

    fun refresh() = invalidateState()
    /** The lock screen counts on by itself from the last place it was given: it is only told again when it would be wrong. */
    fun checkClock() { if (toldMoving != PlayerModel.really || abs(toldAt + (if (toldMoving) SystemClock.elapsedRealtime() - toldWhen else 0) / 1000.0 - PlayerModel.now) > 0.7) refresh() }

    /** the songs around the playing one (a car or a watch lists them) */
    private fun songs(): List<MediaItemData> {
        val q = PlayerModel.queue; val i = PlayerModel.index; val c = PlayerModel.current; val fav = c?.let { Favs.isFav(it) }
        val waits = PlayerModel.awaiting
        val key = listOf(q, i, PlayerModel.duration, fav, waits)
        if (key == made && list.isNotEmpty()) return list
        made = key
        first = maxOf(0, i - 5)
        val seen = mutableMapOf<String, Int>()
        list = q.subList(first, minOf(q.size, i + 31)).mapIndexed { k, s ->
            val n = seen.merge(s.id, 1, Int::plus)
            val secs = if (first + k == i && PlayerModel.duration > 0) PlayerModel.duration else s.seconds
            MediaItemData.Builder("${s.id}#$n").setMediaItem(if (waits && first + k == i) WAITING else mediaItem(s)).setIsSeekable(true)
                .setDurationUs(if (secs > 0) (secs * 1_000_000).toLong() else C.TIME_UNSET).build()
        }
        return list
    }

    override fun getState(): State {
        val b = State.Builder().setAvailableCommands(if (Television.on) COMMANDS.buildUpon().addAll(*TvPlayer.VOLUME).build() else COMMANDS).setAudioAttributes(AUDIO)
            .setRepeatMode(when (PlayerModel.repeatMode) { "one" -> REPEAT_MODE_ONE; "all" -> REPEAT_MODE_ALL; else -> REPEAT_MODE_OFF })
        // the phone's volume keys move the television's
        if (Television.on) b.setDeviceInfo(Television.INFO).setDeviceVolume(Television.volume).setIsDeviceMuted(Television.muted)
        if (PlayerModel.current == null) return b.setPlaybackState(STATE_IDLE).build()
        val l = songs()
        val at = maxOf(0.0, PlayerModel.now); val moving = PlayerModel.really
        toldAt = at; toldWhen = SystemClock.elapsedRealtime(); toldMoving = moving
        val ms = (at * 1000).toLong()
        return b.setPlaylist(l).setCurrentMediaItemIndex(PlayerModel.index - first).setPlaybackState(PlayerModel.outside)
            .setPlayWhenReady(PlayerModel.outsidePlays, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackSuppressionReason(if (PlayerModel.isInterrupted && PlayerModel.outsidePlays) PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS else PLAYBACK_SUPPRESSION_REASON_NONE)
            .setContentPositionMs(if (moving) PositionSupplier.getExtrapolating(ms, 1f) else PositionSupplier.getConstant(ms)).build()
    }

    private fun done(): ListenableFuture<*> = Futures.immediateVoidFuture()
    override fun handleSetPlayWhenReady(on: Boolean): ListenableFuture<*> {
        // (listening together: for everybody, as with the button)
        if (Together.on && PlayerModel.isPlaying != on && Together.toggle()) return done()
        if (on) PlayerModel.play() else PlayerModel.pause(); return done()
    }
    override fun handlePrepare(): ListenableFuture<*> = done()
    override fun handleSetDeviceVolume(v: Int, flags: Int): ListenableFuture<*> { Television.volume = v; return done() }
    override fun handleIncreaseDeviceVolume(flags: Int): ListenableFuture<*> { Television.volume += 1; return done() }
    override fun handleDecreaseDeviceVolume(flags: Int): ListenableFuture<*> { Television.volume -= 1; return done() }
    override fun handleSetDeviceMuted(m: Boolean, flags: Int): ListenableFuture<*> { Television.muted = m; return done() }
    /** a headset's stop, or the notification swiped away: paused, and the queue stays in the app */
    override fun handleStop(): ListenableFuture<*> { PlayerModel.pause(); return done() }
    override fun handleSetRepeatMode(m: Int): ListenableFuture<*> { PlayerModel.repeatMode = when (m) { REPEAT_MODE_ONE -> "one"; REPEAT_MODE_ALL -> "all"; else -> "off" }; return done() }
    /** shuffle is an action here: the songs still to come are mixed once */
    override fun handleSetShuffleModeEnabled(on: Boolean): ListenableFuture<*> { if (on) PlayerModel.toggleShuffle(); return done() }
    override fun handleSeek(i: Int, ms: Long, command: Int): ListenableFuture<*> {
        val to = if (ms == C.TIME_UNSET) 0.0 else ms / 1000.0
        when (command) {
            COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> PlayerModel.nextSong()
            COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> PlayerModel.previous()
            COMMAND_SEEK_TO_MEDIA_ITEM -> if (first + i != PlayerModel.index) PlayerModel.jump(first + i) else PlayerModel.seek(to)
            else -> PlayerModel.seek(to)
        }
        return done()
    }
    /** songs asked for by id from outside (a car, a voice): the ones the queue has are gone to, others are fetched and played */
    override fun handleSetMediaItems(l: List<MediaItem>, start: Int, ms: Long): ListenableFuture<*> {
        val ids = l.map { it.mediaId }.filter { it.isNotEmpty() }
        val at = if (start == C.INDEX_UNSET) 0 else start
        val here = PlayerModel.queue.map { it.id }
        val want = ids.getOrNull(at) ?: return done()
        if (want == PlayerModel.current?.id && here.containsAll(ids)) return done() // the last queue, brought back
        val k = here.indexOf(want)
        if (k >= 0 && here.containsAll(ids)) { PlayerModel.jump(k); return done() }
        val f = SettableFuture.create<Void>()
        App.main {
            try {
                val got = attempt { Api.items(mapOf("Ids" to ids.joinToString(","), "Fields" to "AlbumArtist,RunTimeTicks")) } ?: SongCache.savedItems()
                val by = got.associateBy { it.id }
                val songs = ids.mapNotNull { by[it] }
                if (songs.isNotEmpty()) PlayerModel.play(songs, maxOf(0, songs.indexOfFirst { it.id == want }))
            } finally { f.set(null) }
        }
        return f
    }

    companion object {
        private val AUDIO = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()
        private val COMMANDS = Player.Commands.Builder().addAll(COMMAND_PLAY_PAUSE, COMMAND_PREPARE, COMMAND_STOP, COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, COMMAND_SEEK_TO_DEFAULT_POSITION, COMMAND_SEEK_TO_NEXT,
            COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, COMMAND_SEEK_TO_MEDIA_ITEM, COMMAND_SET_REPEAT_MODE, COMMAND_SET_SHUFFLE_MODE,
            COMMAND_GET_CURRENT_MEDIA_ITEM, COMMAND_GET_TIMELINE, COMMAND_GET_METADATA, COMMAND_GET_AUDIO_ATTRIBUTES, COMMAND_SET_MEDIA_ITEM, COMMAND_CHANGE_MEDIA_ITEMS).build()

        /** A song as other apps and the system see it. */
        private val WAITING = MediaItem.Builder().setMediaId("waiting").setMediaMetadata(MediaMetadata.Builder().setTitle("Waiting For Songs").setArtist("Guests can add them").build()).build()
        fun mediaItem(s: Item): MediaItem = MediaItem.Builder().setMediaId(s.id).setMediaMetadata(
            MediaMetadata.Builder().setTitle(s.title).setArtist(s.artistLine).setAlbumTitle(s.album ?: "").setArtworkUri(CoverProvider.uri(Pic.square(s, 600)))
                .setUserRating(HeartRating(Favs.isFav(s))).setIsPlayable(true).setIsBrowsable(false).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).build(),
        ).build()
    }
}

/** Covers for the notification, from the app's own pictures (saved on the phone, and asked for with the sign-in). */
@OptIn(UnstableApi::class)
private object Covers : BitmapLoader {
    override fun supportsMimeType(m: String) = m.startsWith("image/")
    override fun decodeBitmap(d: ByteArray): ListenableFuture<Bitmap> = load { ImageStore.decode(d)?.copy(Bitmap.Config.ARGB_8888, false) }
    override fun loadBitmap(u: Uri): ListenableFuture<Bitmap> = load { ImageStore.pixels(CoverProvider.address(u) ?: u.toString()) }
    private fun load(f: suspend () -> Bitmap?): ListenableFuture<Bitmap> {
        val r = SettableFuture.create<Bitmap>()
        App.io { try { f()?.let { r.set(it) } ?: r.setException(IllegalStateException("no picture")) } catch (e: Throwable) { r.setException(e) } }
        return r
    }
}

/** Keeps the music playing with the app closed, and gives it its notification and lock-screen controls. What a car's screen lists is
 *  in `library` (CarLibrary). */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null

    override fun onCreate() {
        super.onCreate()
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaLibrarySession.Builder(this, PlayerModel.video ?: face, library ?: Library()).setSessionActivity(open)
            .setBitmapLoader(CacheBitmapLoader(Covers)).setMediaButtonPreferences(buttons()).build()
        setMediaNotificationProvider(DefaultMediaNotificationProvider(this).apply { setSmallIcon(R.drawable.ic_playing) })
        // Android would not let the music go on with the app away: it stops, instead of the app being stopped
        setListener(object : MediaSessionService.Listener { override fun onForegroundServiceStartNotAllowedException() { DebugLog.log("player", "not allowed to play in the background"); PlayerModel.pause() } })
        running = this
    }

    override fun onGetSession(c: MediaSession.ControllerInfo): MediaLibrarySession? = session

    /** The app was swiped away: playing music plays on; paused, everything goes, the notification too (the queue is kept). */
    override fun onTaskRemoved(i: Intent?) {
        if (PlayerModel.outsidePlays || PlayerModel.video?.playWhenReady == true) return
        PlayerModel.save()
        end()
    }

    private fun end() {
        controller?.let { MediaController.releaseFuture(it) }; controller = null
        session?.let { if (isSessionAdded(it)) removeSession(it); it.release() }; session = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        getSystemService(NotificationManager::class.java).cancel(DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID)
        stopSelf()
    }

    override fun onDestroy() {
        session?.release(); session = null
        if (running === this) running = null
        super.onDestroy()
    }

    private var pressed: List<Any?>? = null
    private fun buttonsFor(): List<Any?> = listOf(PlayerModel.current?.let { Favs.isFav(it) } ?: false, inCar, if (inCar) PlayerModel.repeatMode else null)
    private fun told() {
        face.refresh()
        if (pressed != buttonsFor()) session?.setMediaButtonPreferences(buttons())
    }
    private fun buttons(): List<CommandButton> {
        val on = PlayerModel.current?.let { Favs.isFav(it) } ?: false
        pressed = buttonsFor()
        val heart = CommandButton.Builder(if (on) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
            .setDisplayName(if (on) "Remove from favourites" else "Add to favourites").setSessionCommand(FAVOURITE).build()
        // a car's screen has room for two more (on the phone the heart stays alone)
        if (!inCar) return listOf(heart)
        val r = PlayerModel.repeatMode
        return listOf(heart, CommandButton.Builder(CommandButton.ICON_SHUFFLE_OFF).setDisplayName("Shuffle").setSessionCommand(SHUFFLE).build(),
            CommandButton.Builder(when (r) { "one" -> CommandButton.ICON_REPEAT_ONE; "all" -> CommandButton.ICON_REPEAT_ALL; else -> CommandButton.ICON_REPEAT_OFF })
                .setDisplayName(when (r) { "one" -> "Repeat: one song"; "all" -> "Repeat: all"; else -> "Repeat: off" }).setSessionCommand(REPEAT).build())
    }

    /** What outside controls may ask for. Override the library calls to give a car or a watch something to browse. */
    open class Library : MediaLibrarySession.Callback {
        override fun onConnect(s: MediaSession, c: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
            MediaSession.ConnectionResult.AcceptedResultBuilder(s)
                .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon().add(FAVOURITE).add(SHUFFLE).add(REPEAT).build()).build()

        override fun onCustomCommand(s: MediaSession, c: MediaSession.ControllerInfo, command: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
            when (command.customAction) {
                FAVOURITE.customAction -> PlayerModel.toggleFavourite()
                SHUFFLE.customAction -> PlayerModel.toggleShuffle()
                REPEAT.customAction -> PlayerModel.cycleRepeat()
                else -> return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onSetRating(s: MediaSession, c: MediaSession.ControllerInfo, r: Rating): ListenableFuture<SessionResult> {
            val it = PlayerModel.current
            if (it != null && r is HeartRating && r.isHeart != Favs.isFav(it)) Favs.toggle(it)
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        /** songs come by id only: PlayerFace finds them */
        override fun onAddMediaItems(s: MediaSession, c: MediaSession.ControllerInfo, l: List<MediaItem>): ListenableFuture<List<MediaItem>> = Futures.immediateFuture(l)

        /** Play pressed on a headset (or the system's own media card) with the app closed: the last queue, where it was left. */
        override fun onPlaybackResumption(s: MediaSession, c: MediaSession.ControllerInfo, isForPlayback: Boolean): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val f = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            App.main {
                try {
                    if (isForPlayback) PlayerModel.restoreNow()
                    val it = (if (Session.isSignedIn) PlayerModel.current ?: PlayerModel.savedSong() else null) ?: throw UnsupportedOperationException("nothing to go on with")
                    f.set(MediaSession.MediaItemsWithStartPosition(listOf(PlayerFace.mediaItem(it)), 0, (Prefs.double("pq.pos") * 1000).toLong()))
                } catch (e: Exception) { f.setException(e) }
            }
            return f
        }

        override fun onGetLibraryRoot(s: MediaLibrarySession, c: MediaSession.ControllerInfo, p: LibraryParams?): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(LibraryResult.ofItem(MediaItem.Builder().setMediaId("root").setMediaMetadata(MediaMetadata.Builder().setTitle("Monarth").setIsBrowsable(true).setIsPlayable(false).setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).build()).build(), p))
        override fun onGetChildren(s: MediaLibrarySession, c: MediaSession.ControllerInfo, parent: String, page: Int, size: Int, p: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.of(), p))
    }

    companion object {
        val FAVOURITE = SessionCommand("app.monarth.FAVOURITE", Bundle.EMPTY)
        val SHUFFLE = SessionCommand("app.monarth.SHUFFLE", Bundle.EMPTY)
        val REPEAT = SessionCommand("app.monarth.REPEAT", Bundle.EMPTY)
        val face by lazy { PlayerFace() }
        /** set in App.onCreate to give Android Auto a library */
        var library: Library? = null
        /** a car is connected (set by the library) */
        var inCar = false; set(v) { if (field != v) { field = v; tell() } }

        private var running: PlaybackService? = null
        private var controller: ListenableFuture<MediaController>? = null

        /** Something is about to play: the service comes up (a connected controller starts it; it goes to the foreground by itself once
         *  there is sound, and comes back down when there isn't). */
        fun start() {
            Notify.ask()
            if (controller != null) return
            val c = App.ctx
            controller = MediaController.Builder(c, SessionToken(c, ComponentName(c, PlaybackService::class.java))).setListener(object : MediaController.Listener {
                override fun onDisconnected(x: MediaController) { controller = null }
            }).buildAsync().also { f -> f.addListener({ if (runCatching { f.get() }.isFailure && controller === f) controller = null }, c.mainExecutor) }
        }
        fun tell() { running?.told(); Around.told() }
        /** A film takes over the notification and the headset (null: back to the music). */
        fun show(film: Player?) {
            if (film != null) start()
            running?.session?.player = film ?: face
            tell()
        }
    }
}

/** A headset's play button with the app closed: only when there is a queue to go on with. */
@OptIn(UnstableApi::class)
class ResumeReceiver : MediaButtonReceiver() {
    override fun shouldStartForegroundService(c: Context, i: Intent): Boolean = Session.isSignedIn && (PlayerModel.current != null || PlayerModel.hasSaved)
}

/** Asks to show notifications at the first play, not at launch (Android 13 and later; once). */
object Notify {
    private var front = WeakReference<Activity>(null)
    fun watch(a: Application) = a.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(x: Activity) { front = WeakReference(x) }
        override fun onActivityPaused(x: Activity) { if (front.get() === x) front.clear() }
        override fun onActivityCreated(x: Activity, b: Bundle?) {}
        override fun onActivityStarted(x: Activity) {}
        override fun onActivityStopped(x: Activity) {}
        override fun onActivitySaveInstanceState(x: Activity, b: Bundle) {}
        override fun onActivityDestroyed(x: Activity) {}
    })
    fun ask() {
        if (Build.VERSION.SDK_INT < 33 || Prefs.bool("askedNotify")) return
        val a = front.get() ?: return
        Prefs.set("askedNotify", true)
        if (a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) a.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 71)
    }
}
