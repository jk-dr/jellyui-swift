package app.monarth.android

import android.app.Notification
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.os.IBinder
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.util.Consumer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.ui.PlayerNotificationManager
import androidx.media3.session.R as M3

/** The film outside its screen: the small window (picture in picture), the headset's buttons, the lock screen's controls. */
@OptIn(UnstableApi::class)
class VideoSession(private val activity: ComponentActivity, private val stage: VideoStage) {
    private var session: MediaSession? = null
    private var closed = false
    /** the app is on screen, or in its small window */
    private var seen = true
    /** where the picture is on the screen: the small window grows out of it */
    var rect: Rect? = null

    /** what the headset and the lock screen can do: no song before or after, and no further than what is there of a film still downloading */
    private inner class Guarded(p: Player) : ForwardingPlayer(p) {
        override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon().removeAll(*NONE).build()
        override fun isCommandAvailable(c: Int) = c !in NONE && super.isCommandAvailable(c)
        override fun seekTo(positionMs: Long) = stage.seekTo(positionMs / 1000.0, show = false)
        override fun seekBack() = stage.seekTo(stage.now - Settings.skipBack, show = false)
        override fun seekForward() = stage.seekTo(stage.now + Settings.skipFwd, show = false)
    }

    private val open: PendingIntent = PendingIntent.getActivity(activity, 0, Intent(activity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
    private val notes = PlayerNotificationManager.Builder(activity.applicationContext, NOTE, "video").setChannelNameResourceId(R.string.video_channel)
        .setMediaDescriptionAdapter(object : PlayerNotificationManager.MediaDescriptionAdapter {
            override fun getCurrentContentTitle(p: Player): CharSequence = stage.pb.title
            override fun getCurrentContentText(p: Player): CharSequence? = stage.pb.epLabel.ifEmpty { null }
            override fun createCurrentContentIntent(p: Player): PendingIntent = open
            // (Android takes the picture from the session)
            override fun getCurrentLargeIcon(p: Player, done: PlayerNotificationManager.BitmapCallback): Bitmap? = null
        })
        .setNotificationListener(object : PlayerNotificationManager.NotificationListener {
            override fun onNotificationPosted(id: Int, n: Notification, ongoing: Boolean) { VideoService.note = n; hold(ongoing && !seen) }
        }).build().apply { setUseNextAction(false); setUsePreviousAction(false); setUseRewindActionInCompactView(true); setUseFastForwardActionInCompactView(true) }

    private var holding = false
    /** Played on from the lock screen, with the app out of sight: its sound goes on only while Android is told so. */
    private fun hold(on: Boolean) {
        if (on == holding) return
        holding = on
        val i = Intent(activity.applicationContext, VideoService::class.java)
        runCatching { if (on) activity.applicationContext.startForegroundService(i) else activity.applicationContext.stopService(i) }.onFailure { holding = false; DebugLog.log("video", "service: $it") }
    }

    fun bind(p: Player) {
        val g = Guarded(p)
        val s = session
        if (s != null) s.player = g
        // (its own name each time: the last film's may still be fading out)
        else session = MediaSession.Builder(activity.applicationContext, g).setId("video-${System.nanoTime()}").setSessionActivity(open).build().also { notes.setMediaSessionToken(it.platformToken) }
        notes.setPlayer(g)
    }

    // MARK: the small window

    private val can = activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    private val pipListener = Consumer<PictureInPictureModeChangedInfo> { i ->
        stage.pip = i.isInPictureInPictureMode
        if (stage.pip) { stage.tray = null; stage.hint = false } else stage.wake()
        DebugLog.log("video", "pip ${stage.pip}")
    }
    private val buttons = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { when (i.getIntExtra("do", 0)) { -1 -> stage.skip(-Settings.skipBack); 1 -> stage.skip(Settings.skipFwd); else -> stage.togglePlay() } }
    }
    private val life = LifecycleEventObserver { _, e ->
        if (e == Lifecycle.Event.ON_START) { seen = true; hold(false) }
        // out of sight (its small window closed, or the phone locked): a film stops, as on iPhone
        // (on a television it plays on, and its controls stay in the notification)
        if (e == Lifecycle.Event.ON_STOP) { seen = false; if (!stage.onTv) stage.player.pause() else if (stage.playing) hold(true) }
    }

    init {
        ContextCompat.registerReceiver(activity, buttons, IntentFilter(DO), ContextCompat.RECEIVER_NOT_EXPORTED)
        activity.addOnPictureInPictureModeChangedListener(pipListener)
        activity.lifecycle.addObserver(life)
    }

    private fun button(n: Int, icon: Int, text: String) = RemoteAction(Icon.createWithResource(activity, icon), text, text,
        PendingIntent.getBroadcast(activity, n + 5, Intent(DO).setPackage(activity.packageName).putExtra("do", n), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))

    private fun params(auto: Boolean): PictureInPictureParams {
        val back = when (Settings.skipBack) { 5 -> M3.drawable.media3_icon_skip_back_5; 10 -> M3.drawable.media3_icon_skip_back_10; 15 -> M3.drawable.media3_icon_skip_back_15; 30 -> M3.drawable.media3_icon_skip_back_30; else -> M3.drawable.media3_icon_skip_back }
        val on = when (Settings.skipFwd) { 5 -> M3.drawable.media3_icon_skip_forward_5; 10 -> M3.drawable.media3_icon_skip_forward_10; 15 -> M3.drawable.media3_icon_skip_forward_15; 30 -> M3.drawable.media3_icon_skip_forward_30; else -> M3.drawable.media3_icon_skip_forward }
        val play = button(0, if (stage.playing) M3.drawable.media3_icon_pause else M3.drawable.media3_icon_play, if (stage.playing) "Pause" else "Play")
        // Android takes no shape wider than 2.39 to 1
        return PictureInPictureParams.Builder().setAutoEnterEnabled(auto).setSeamlessResizeEnabled(true).setAspectRatio(Rational((stage.aspect.coerceIn(0.42f, 2.38f) * 1000).toInt(), 1000)).setSourceRectHint(rect)
            .setActions(if (stage.pb.isLive) listOf(play) else listOf(button(-1, back, "Back ${Settings.skipBack} seconds"), play, button(1, on, "Forward ${Settings.skipFwd} seconds"))).build()
    }

    private var told: List<Any?>? = null
    /** Leaving the app with the film playing pops it out by itself. */
    fun pipChanged() {
        if (!can || closed) return
        val now = listOf(stage.playing, stage.playing && stage.playErr.isEmpty() && !stage.onTv, stage.aspect, rect, stage.pb.isLive)
        if (now == told) return
        told = now
        runCatching { activity.setPictureInPictureParams(params(now[1] as Boolean)) }
    }
    val canPop: Boolean get() = can && !stage.onTv
    fun pop() { runCatching { activity.enterPictureInPictureMode(params(true)) } }

    fun close() {
        if (closed) return
        closed = true
        if (can) runCatching { activity.setPictureInPictureParams(PictureInPictureParams.Builder().setAutoEnterEnabled(false).build()) }
        activity.lifecycle.removeObserver(life)
        activity.removeOnPictureInPictureModeChangedListener(pipListener)
        activity.unregisterReceiver(buttons)
        hold(false)
        notes.setPlayer(null)
        VideoService.note = null
        session?.release(); session = null
    }

    companion object {
        const val NOTE = 1207
        private const val DO = "app.monarth.android.VIDEO"
        private val NONE = intArrayOf(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
    }
}

/** Keeps the app running while a film's sound plays with the app out of sight. */
class VideoService : Service() {
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        val n = note
        if (n != null) runCatching { ServiceCompat.startForeground(this, VideoSession.NOTE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) }.onFailure { stopSelf() } else stopSelf()
        return START_NOT_STICKY
    }
    override fun onDestroy() { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH); super.onDestroy() }
    companion object { var note: Notification? = null }
}
