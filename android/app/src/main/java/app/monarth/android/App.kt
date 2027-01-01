package app.monarth.android

import android.app.Application
import android.app.UiModeManager
import android.content.Context
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class App : Application() {
    /** (before onCreate: Android can already be asking for a cover then, CoverProvider) */
    override fun attachBaseContext(base: Context) { super.attachBaseContext(base); ctx = this }
    override fun onCreate() {
        super.onCreate()
        // always dark, whatever the phone is set to: the glass, the dialogs and the keyboard follow this
        getSystemService(UiModeManager::class.java).setApplicationNightMode(UiModeManager.MODE_NIGHT_YES)
        DebugLog.start()
        Front.start()
        Net.start()
        Disk.trim()
        StreamTee.sweep()
        Notify.watch(this)
        PlaybackService.library = CarLibrary()
        Settings.songCache; Session.isSignedIn; SavedMarks.changes; PlayerModel.queue // (their values are made here, before a screen reads them)
        io { SongCache.enabled; SongCache.savedItems() }
        Around.told()
    }

    companion object {
        lateinit var ctx: Context
            private set

        /** Work that outlives a page. Runs on the main thread unless it says otherwise; an error in one job never stops the app. */
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, e -> DebugLog.log("app", "error: $e") })
        fun io(f: suspend CoroutineScope.() -> Unit) = scope.launch(Dispatchers.IO, block = f)
        fun main(f: suspend CoroutineScope.() -> Unit) = scope.launch(block = f)
    }
}
