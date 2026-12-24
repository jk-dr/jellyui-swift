package app.monarth.android

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** The quick settings tile: play or pause, with the song's name. An "active" tile: the system only asks it when it is told of a change. */
class PlayTile : TileService() {
    companion object { fun changed() { runCatching { requestListeningState(App.ctx, Around.component(PlayTile::class.java)) } } }

    override fun onTileAdded() { Around.tileOut = true; DebugLog.log("tile", "added") }
    override fun onTileRemoved() { Around.tileOut = false }
    override fun onStartListening() { Around.tileOut = true; App.main { draw(Around.show()) } }

    private fun draw(s: NowShown) {
        val t = qsTile ?: return
        t.icon = Icon.createWithResource(this, if (s.playing) R.drawable.ic_pause else if (s.id != null) R.drawable.ic_play else R.drawable.ic_playing)
        t.label = s.title.ifEmpty { "Monarth" }
        t.subtitle = if (!s.signedIn) "Signed out" else if (s.id == null) "Nothing to play" else if (s.playing) "Playing" else "Paused"
        t.contentDescription = if (s.id == null) "Monarth" else "Monarth, ${s.title}"
        t.state = if (s.playing) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.updateTile()
        DebugLog.log("tile", if (BuildConfig.DEBUG) "${t.label}: ${t.subtitle}" else "${t.subtitle}")
    }

    override fun onClick() { App.main { if (Around.toggle()) draw(Around.show()) else open() } }

    private fun open() {
        DebugLog.log("tile", "opens the app")
        val i = Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 5, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        else @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated") startActivityAndCollapse(i)
    }
}
