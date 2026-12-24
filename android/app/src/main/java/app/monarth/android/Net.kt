package app.monarth.android

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Whether the app is on screen. Music keeps it running in the background, so loops that only serve what is seen wait here. */
object Front {
    private val shown = MutableStateFlow(true)
    val away: Boolean get() = !shown.value
    private val back = mutableListOf<() -> Unit>()
    private val left = mutableListOf<() -> Unit>()
    /** run on the main thread each time the app comes to the front / leaves it */
    fun onReturn(f: () -> Unit) { back += f }
    fun onLeave(f: () -> Unit) { left += f }
    fun start() = ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) { shown.value = true; back.toList().forEach { it() } }
        override fun onStop(owner: LifecycleOwner) { shown.value = false; left.toList().forEach { it() } }
    })
    suspend fun wait() { shown.first { it } }
}

/** Online means the phone has a network AND the server answered the last time it was asked. */
object Net {
    var hasNetwork by mutableStateOf(true); private set
    /** on mobile data, or a phone's hotspot */
    var metered by mutableStateOf(false); private set
    var serverDown by mutableStateOf(false); private set
    val online: Boolean get() = hasNetwork && !serverDown

    private val cameBack = mutableListOf<() -> Unit>()
    /** run on the main thread when the connection is back (downloads' places, waiting reports, a stopped song) */
    fun onBack(f: () -> Unit) { cameBack += f }

    private var probing = false
    private var chain: Job? = null

    fun start() {
        val cm = App.ctx.getSystemService(ConnectivityManager::class.java)
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) = change(true, !c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
            override fun onLost(n: Network) = change(false, metered)
        })
        if (cm.activeNetwork == null) hasNetwork = false
        Front.onReturn { if (serverDown) { probe(); again() } }
        // a small request every 30 s while the app is open: a network can be "up" with the server out of reach
        App.main { while (true) { delay(30_000); Front.wait(); probe() } }
    }

    private fun change(ok: Boolean, paid: Boolean) { App.main {
        if (ok) metered = paid
        val was = online
        hasNetwork = ok
        if (ok && serverDown) probe()
        if (!was && online) cameBack.toList().forEach { it() }
    } }

    /** A request failed for want of a connection: the server is asked before the app counts as offline (one slow page is not a server down). */
    fun requestFailed(e: IOException) { App.main { if (!serverDown) probe() } }
    fun requestWorked() { if (serverDown) App.main { if (serverDown) { serverDown = false; cameBack.toList().forEach { it() } } } }

    /** While the server is down it is asked again every 5 s, every 60 s in the background. One chain at a time. */
    private fun again() { chain?.cancel(); chain = App.main { while (serverDown) { delay(if (Front.away) 60_000 else 5_000); if (serverDown) probe() } } }

    fun probe() {
        if (probing || !Session.isSignedIn) return
        probing = true
        App.main {
            var up = answers()
            if (!up && !serverDown) { delay(700); up = answers() } // asked twice: one lost answer is not a server that is down
            probing = false
            if (up) requestWorked() else if (!serverDown) { serverDown = true; again() }
        }
    }

    private val quick by lazy { Api.client.newBuilder().callTimeout(5, TimeUnit.SECONDS).build() }
    private suspend fun answers(): Boolean = withContext(Dispatchers.IO) {
        val u = Api.url("/System/Info/Public") ?: return@withContext false
        try { quick.newCall(Request.Builder().url(u).header("Cache-Control", "no-cache").build()).await().close(); true } catch (e: IOException) { false }
    }

    /** whether a song can play right now: anything when online, only songs saved on the phone when not */
    fun playable(it: Item): Boolean = online || SongCache.isSaved(it.id)
    /** whether a film, show, album or library has anything that works offline (always true when online) */
    fun usable(it: Item): Boolean = online || Local.has(it)
}
