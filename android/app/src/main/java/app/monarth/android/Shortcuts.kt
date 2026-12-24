package app.monarth.android

import android.app.Activity
import android.app.SearchManager
import android.content.Intent
import android.os.Bundle
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi

/** What can be asked of the app from outside it: the icon's long-press menu, the widget and the tile (`player`), and a voice ("play …").
 *  Every build takes these; signed out they only open the sign-in page. */
enum class Shortcut(val action: String) {
    shuffle("app.monarth.android.SHUFFLE"), search("app.monarth.android.SEARCH"), downloads("app.monarth.android.DOWNLOADS_PAGE"),
    player("app.monarth.android.PLAYER"), voice(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH);

    companion object {
        /** the one an intent asks for. `again`: the intent is an old one, given once more because the app was opened from the recent apps */
        fun of(action: String?, again: Boolean): Shortcut? = if (action == null || again) null else entries.firstOrNull { it.action == action }

        @OptIn(UnstableApi::class)
        fun open(i: Intent) {
            val s = of(i.action, i.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) ?: return
            DebugLog.log("shortcut", if (Session.isSignedIn) s.name else "${s.name}: signed out")
            if (!Session.isSignedIn) return
            // what covers the pages is put away
            Nav.play = null; Nav.photos = null; Nav.reading = null
            PlayerModel.showFull = false
            when (s) {
                shuffle -> App.main { if (!Around.shuffle()) Confirm.ask(Notice("No songs found", if (Net.online) "There is no music in the library yet." else "No songs are saved on this phone.")) }
                search -> { Nav.paths.getValue(RootTab.search).clear(); Nav.tab = RootTab.search }
                downloads -> Nav.root(Lib.downloads)
                player -> App.main { PlayerModel.restoreNow(); if (PlayerModel.current != null) PlayerModel.showFull = true }
                voice -> { val q = i.getStringExtra(SearchManager.QUERY) ?: ""; App.main { CarMusic.say(q, CarMusic.focus(i.extras)) } }
            }
        }
    }
}

/** The icon's shortcuts arrive here and are passed on to the app as it is (Android opens a shortcut's own page by clearing the app's). */
class ShortcutActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Shortcut.of(intent.action, false)?.let { startActivity(Intent(this, MainActivity::class.java).setAction(it.action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)) }
        finish()
    }
}
