package app.monarth.android

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        window.isNavigationBarContrastEnforced = false
        super.onCreate(savedInstanceState)
        upright(this); Frames.watch(window)
        Tour.read(intent)
        if (savedInstanceState == null) opened(intent)
        setContent { WideRoot(this) {
            Box(Modifier.fillMaxSize().background(Bg)) {
                val on = Session.isSignedIn
                LaunchedEffect(on) { if (on) AppLife.signedIn() else AppLife.signedOut() }
                LaunchedEffect(Unit) { Tour.signIn() }
                Crossfade(on, label = "app") { if (it) RootView() else LoginView() }
            }
        } }
    }

    override fun onNewIntent(intent: android.content.Intent) { super.onNewIntent(intent); setIntent(intent); opened(intent) }
    /** from the downloads' notification: their page; from the icon's shortcuts, the widget, or a voice ("play …"): see Shortcuts.kt */
    private fun opened(i: android.content.Intent) { if (i.action == DownloadNotes.OPEN) { PlayerModel.showFull = false; Nav.root(Lib.downloads) } else if (i.action == Invite.OPEN) Invite.show()
        else if (i.data?.scheme == "monarth") { val s = i.data?.takeIf { it.host == "join" }?.getQueryParameter("secret"); if (s != null && Session.isSignedIn && !Together.on) { Together.open = true; Together.find(mapOf("secret" to s)) } } // (a server named in it is not listened to; asked before joining)
        else Shortcut.open(i) }
}

/** What starts and stops with the sign-in and with the app coming to the front. */
object AppLife {
    private var hooked = false
    fun signedIn() {
        if (!hooked) { hooked = true; Front.onReturn { if (Session.isSignedIn) front() }; Front.onLeave { if (!Together.on && !Invite.hosting) LiveSocket.stop() }; Net.onBack { EqSync.sync(); ReportOutbox.flush(); ScoreOutbox.flush() } }
        front()
    }
    private fun front() { EqSync.sync(); App.main { Mixes.look() }; Invite.nudge(); App.main { VideoDownloads.sync() }; App.main { LyricsStore.syncSaved() }; PlayerModel.fixFileNames(); LiveSocket.start(); Around.told() }
    fun signedOut() { PlayerModel.stop(); LiveSocket.stop(); Around.told() }
}
