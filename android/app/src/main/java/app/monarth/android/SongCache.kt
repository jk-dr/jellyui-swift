package app.monarth.android

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException

/** Which songs are saved, as screens follow it: a song's row is drawn again when that song is saved or dropped, not when any
 *  other is (give or take one in 512). Made on the main thread at launch, before anything is drawn. */
object SavedMarks {
    private val marks = Array(512) { mutableIntStateOf(0) }
    /** goes up by one with every change: for a page that lists the saved songs themselves */
    var changes by mutableIntStateOf(0); private set
    private fun slot(id: String) = marks[(id.hashCode() and 0x7fffffff) % marks.size]
    fun follow(id: String) { slot(id).intValue }
    @Synchronized fun changed(ids: Collection<String>) { ids.forEach { slot(it).intValue++ }; if (ids.isNotEmpty()) changes++ }
}

/** Saved songs: each song is downloaded once, kept in the app's own storage and played from that copy. The songs next to the one
 *  playing are fetched ahead of time. The oldest-used songs go first when the size limit is reached. Safe from any thread. */
object SongCache {
    class Stats(val count: Int, val bytes: Long)
    /** `held`: a song the library lacks, fetched to be joined and not heard yet: it isn't listed with the saved songs, and is gone at the next launch */
    @Serializable private data class Entry(val size: Long, val at: Long, val held: Boolean = false)

    private val lock = Any()
    private val dir = File(App.ctx.filesDir, "songs").apply { mkdirs() }
    private const val META = "songs.json"
    private val metaFile = File(dir, META)
    private var manifest: MutableMap<String, Entry> = decodeMap<Entry>("songcache")
    private var exts: MutableMap<String, String> = decodeMap<String>("songexts")
    /** the songs' details (name, artist, cover), kept with them so the saved songs can be listed with no connection */
    private var metas: MutableMap<String, Item> = runCatching { json.decodeFromString<Map<String, Item>>(metaFile.readText()) }.getOrNull()?.toMutableMap() ?: mutableMapOf()
    private var bad = Prefs.strings("songsUnplayable").toMutableSet()
    private var listed: List<Item>? = null

    private val busy = mutableMapOf<String, Call>()
    /** songs coming in through the player right now (StreamTee): not downloaded a second time */
    private val teeing = mutableSetOf<String>()
    private var waiting = mutableListOf<String>()
    /** whole playlists being saved for offline: fetched after the songs the player needs next */
    private var keepList = mutableListOf<String>()
    /** downloads that lost their connection part way */
    private val cut = mutableSetOf<String>()
    private var running = 0
    private var onWifi = true
    /** one write at a time, in order */
    private val disk = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private inline fun <reified T> decodeMap(key: String): MutableMap<String, T> = Prefs.string(key)?.let { runCatching { json.decodeFromString<Map<String, T>>(it) }.getOrNull() }?.toMutableMap() ?: mutableMapOf()

    init {
        // the manifest and the folder agree: a file with no entry (the app quit before the save) is removed, an entry with no file is dropped
        manifest.values.removeAll { it.held }
        val files = dir.listFiles().orEmpty().filter { !it.name.startsWith(META) }
        val ids = files.map { it.nameWithoutExtension }.toSet()
        files.filter { it.nameWithoutExtension !in manifest }.forEach { it.delete() }
        manifest.keys.retainAll(ids)
        val cm = App.ctx.getSystemService(ConnectivityManager::class.java)
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) = network(true, c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
            override fun onLost(n: Network) = network(false, false)
        })
    }

    private fun network(up: Boolean, wifi: Boolean) {
        val stop = synchronized(lock) {
            val left = onWifi && !wifi
            onWifi = wifi
            // downloads cut by a lost connection are asked for again
            if (up) { cut.forEach { if (it !in keepList) keepList += it }; cut.clear() }
            if (left && Settings.songCacheWifi && !together) busy.values.toList() else emptyList()
        }
        stop.forEach { it.cancel() } // off Wi-Fi half way: the rest waits for it, not over mobile data
        if (up) pump() // back on Wi-Fi: what was left waiting carries on
    }

    /** whether songs are saved on the phone at all (the setting) */
    val enabled: Boolean get() = Settings.songCache

    // MARK: details

    /** Keeps the details of songs that are saved, or about to be. */
    fun remember(items: List<Item>) {
        val dirty = synchronized(lock) { var d = false; for (i in items) if (i.id !in metas) { metas[i.id] = i; d = true }; if (d) listed = null; d }
        if (dirty) saveMetas()
    }

    /** Newer details for songs already kept (a song the server filed after it was saved): replaced, and written out. */
    fun update(items: List<Item>, newPicture: Boolean = false) {
        val hit = synchronized(lock) {
            var h = false
            for (i in items) {
                val old = metas[i.id] ?: continue
                val n = if (i.cover == null && !newPicture) i.copy(cover = old.cover) else i // a Discover song's catalogue cover stays
                if (n != old) { metas[i.id] = n; h = true }
            }
            if (h) listed = null
            h
        }
        if (hit) saveMetas()
    }

    /** Only the saved ones are written (a song that never finished saving is not listed); the ones in memory are all kept, as one
     *  may be about to be saved. */
    private fun saveMetas() { disk.launch {
        val keep = synchronized(lock) { metas.filter { (id, _) -> id in manifest || id in busy || id in waiting || id in teeing || id in keepList } }
        runCatching { val t = File(dir, "$META.tmp"); t.writeText(json.encodeToString(keep)); t.renameTo(metaFile) }
    } }

    /** saved songs whose details were lost: fetched again from the server, once a launch */
    private var repairing = false
    private const val DETAILS = "AlbumArtist,RunTimeTicks,PrimaryImageAspectRatio,Genres"
    private suspend fun details(ids: List<String>): List<Item>? = attempt { Api.items(mapOf("Ids" to ids.joinToString(","), "Fields" to DETAILS, "EnableUserData" to true)) }
    suspend fun repairMissing() {
        if (!Net.online) return
        val missing = synchronized(lock) { val m = if (repairing) emptyList() else manifest.keys.filter { it !in metas }; repairing = true; m }
        if (missing.isEmpty()) { refreshDetails(); return }
        for (part in missing.chunked(100)) details(part)?.let { remember(it) }
        SavedMarks.changed(missing)
        DebugLog.log("songcache", "repaired ${missing.size} saved songs' details")
    }

    /** Once a day: the saved songs' details as the server has them now (a new cover or a corrected name shows up). */
    private suspend fun refreshDetails() {
        if (System.currentTimeMillis() - Prefs.long("songsRefreshed") <= 86_400_000) return
        for (part in savedItems().map { it.id }.chunked(100)) PlayerModel.applyFresh(details(part) ?: return)
        Prefs.set("songsRefreshed", System.currentTimeMillis())
    }

    /** The songs on this phone, the most recently played first (the ones whose details are known). Not followed by itself: read
     *  SavedMarks.changes to be drawn again. */
    fun savedItems(): List<Item> = synchronized(lock) {
        listed ?: manifest.entries.filter { !it.value.held }.sortedByDescending { it.value.at }.mapNotNull { metas[it.key] }.also { listed = it }
    }

    // MARK: the files

    private fun file(id: String) = File(dir, "$id.${exts[id] ?: "mp3"}")
    fun ext(mime: String?): String {
        val m = mime?.lowercase() ?: ""
        return when { "flac" in m -> "flac"; "mp4" in m || "m4a" in m || "aac" in m -> "m4a"; "wav" in m -> "wav"; "ogg" in m || "opus" in m -> "ogg"; "webm" in m || "matroska" in m -> "webm"; else -> "mp3" }
    }

    /** being downloaded by the cache right now */
    fun isBusy(id: String): Boolean = synchronized(lock) { id in busy || id in teeing }
    fun teeStarted(id: String) { synchronized(lock) { teeing += id } }
    /** `again`: it played through, but may not be whole: fetched on its own */
    fun teeEnded(id: String, again: Boolean = false) {
        synchronized(lock) { teeing -= id; if (again && id !in manifest && id !in waiting) waiting.add(0, id) }
        if (again) pump()
    }

    /** A song the player streamed in full (StreamTee): its file becomes the saved copy, with its details and cover, so it is never
     *  fetched again. False when it wasn't taken. */
    fun adopt(it: Item, tmp: File, mime: String?): Boolean {
        synchronized(lock) { teeing -= it.id; if (!enabled || it.id in manifest) return false }
        remember(listOf(it))
        if (!keepFile(it.id, tmp, mime)) return false
        DebugLog.log("tee", "saved ${it.id}")
        return true
    }

    private fun keepFile(id: String, tmp: File, mime: String?): Boolean {
        val gone: List<String>
        synchronized(lock) {
            file(id).delete()
            exts[id] = ext(mime)
            val dest = file(id)
            if (!tmp.renameTo(dest)) return false
            manifest[id] = Entry(dest.length(), System.currentTimeMillis(), id in kept && id !in filed)
            listed = null
            gone = trim(Settings.songCacheMb * 1_048_576L)
        }
        save(); saveMetas()
        SavedMarks.changed(gone + id)
        App.main { PlayerModel.songSaved(id) }
        // its cover too, at the sizes the lists, the queue and the full-screen player ask for, so a saved song has art offline
        val meta = synchronized(lock) { metas[id] }
        if (meta != null) App.io { for (px in listOf(120, 132, 160, 600, 700)) Pic.square(meta, px)?.let { ImageStore.load(it) } }
        return true
    }

    /** the oldest-used songs go first when the size limit is reached (the caller holds the lock) */
    private fun trim(limit: Long): List<String> {
        var total = manifest.values.sumOf { it.size }
        val gone = mutableListOf<String>()
        for ((id, e) in manifest.entries.map { it.key to it.value }.sortedBy { it.second.at }) {
            if (total <= limit) break
            file(id).delete(); manifest.remove(id); gone += id; total -= e.size
        }
        return gone
    }

    /** a copy that would not play: forget it. `unplayable`: the file is one the phone can't play, so it isn't saved again */
    fun drop(id: String, unplayable: Boolean = false) {
        synchronized(lock) {
            if (unplayable) { bad += id; Prefs.set("songsUnplayable", bad.toList()) }
            file(id).delete(); manifest.remove(id); listed = null
        }
        save(); SavedMarks.changed(listOf(id))
    }

    private fun save() { disk.launch {
        val (m, e) = synchronized(lock) { manifest.toMap() to exts.toMap() }
        Prefs.set("songcache", json.encodeToString(m)); Prefs.set("songexts", json.encodeToString(e))
    } }

    /** The saved copy of a song, or null. Using it marks the song as recently used. */
    fun cached(id: String): File? = synchronized(lock) {
        val e = manifest[id] ?: return null
        val f = file(id).takeIf { it.exists() } ?: return null
        manifest[id] = e.copy(at = System.currentTimeMillis()); listed = null
        f
    }

    /** saved on the phone (followed by screens, song by song) */
    fun isSaved(id: String): Boolean { SavedMarks.follow(id); return synchronized(lock) { id in manifest } }

    fun stats(): Stats = synchronized(lock) { Stats(manifest.size, manifest.values.sumOf { it.size }) }

    fun clear() {
        val stop: List<Call>; val gone: List<String>
        synchronized(lock) {
            stop = busy.values.toList(); gone = manifest.keys.toList()
            waiting.clear(); keepList.clear(); cut.clear(); bad.clear(); busy.clear()
            manifest.clear(); metas.clear(); exts.clear(); listed = null
            dir.listFiles()?.forEach { it.delete() }
        }
        stop.forEach { it.cancel() }
        Prefs.set("songsUnplayable", null)
        save(); SavedMarks.changed(gone)
    }

    // MARK: fetching ahead

    /** Saves every song of a playlist, so it plays with no connection (with the same setting and Wi-Fi rule as the rest). */
    fun keep(items: List<Item>) {
        if (!enabled) return // (off Wi-Fi they wait in the list: see pump)
        val songs = items.filter { it.type == "Audio" && !it.isVirtual }
        val add = synchronized(lock) {
            val have = keepList.toSet()
            songs.map { it.id }.distinct().filter { it !in manifest && it !in busy && it !in teeing && it !in have }.also { keepList += it }
        }
        if (add.isEmpty()) return
        remember(songs)
        pump()
    }

    private var currentTimer: Job? = null

    /** Saves the songs that will play next, and (a few seconds in, so it does not slow the start) the one playing: when the setting
     *  is on, and on Wi-Fi if it says so. Two downloads at a time; songs that left the window are not fetched. Only songs that are
     *  files on the server: not online-only ones and not Discover songs not yet filed (`notOnServer`), which a download would make
     *  the server fetch. */
    /** Listening together: only a saved song can be put at an exact place, so the one that plays and the next are saved over mobile data
     *  too (instead of streamed, so about the same data). */
    @Volatile var together = false

    /** the song that plays, at once: it streams, and can't be put at an exact place (listening together) */
    /** online songs the server has filed since: files like any other now, whatever the details kept here still say */
    private val filed = mutableSetOf<String>()
    fun nowFiled(id: String) {
        val mine = synchronized(lock) { filed += id; bad -= id; kept.remove(id); manifest[id]?.takeIf { it.held }?.let { manifest[id] = it.copy(held = false); listed = null; true } ?: false }
        if (mine) { save(); SavedMarks.changed(listOf(id)) }
    }
    /** where the server keeps songs the library lacks, and how large they are */
    private val kept = mutableMapOf<String, Mixes.Held>()
    /** A song the library lacks, which the server has fetched to join: saved from where it is kept, so that nothing is filed. */
    fun hold(i: Item, h: Mixes.Held) {
        if (!enabled) return
        remember(listOf(i))
        synchronized(lock) {
            // (thrown away and fetched again by the server it can be another file)
            val same = manifest[i.id]?.let { !it.held || it.size == h.size } ?: false
            if (same || !onWifi && Settings.songCacheWifi || i.id in filed || i.id in busy || i.id in bad) return
            kept[i.id] = h; running++
        }
        DebugLog.log("songcache", "an outside song is fetched, not filed")
        download(i.id)
    }
    private fun isFile(i: Item) = !i.isVirtual || synchronized(lock) { i.id in filed }

    fun fetch(i: Item) {
        if (!enabled || !together || !isFile(i)) return
        remember(listOf(i))
        synchronized(lock) { if (i.id in manifest || i.id in busy || i.id in bad) return; running++ }
        download(i.id)
    }

    fun precache(queue: List<Item>, from: Int, notOnServer: Set<String> = emptySet()) {
        val exact = together; val wifi = synchronized(lock) { onWifi } || !Settings.songCacheWifi
        if (!enabled || !wifi && !exact || from !in queue.indices) return
        fun local(i: Item) = isFile(i) && i.id !in notOnServer
        val n = if (exact && !wifi) 1 else maxOf(if (exact) 1 else 0, Settings.songAhead)
        val next = queue.subList(from + 1, minOf(queue.size, from + 1 + n)).filter(::local)
        val ahead = next.map { it.id }.toMutableList()
        if (wifi && from > 0 && local(queue[from - 1])) ahead += queue[from - 1].id // the one before too: Previous plays at once
        // their lyrics are kept on the phone with them, so a saved song shows its lyrics offline too
        App.main { for (i in next) LyricsStore.load(i) }
        synchronized(lock) { waiting = ahead.filter { it !in manifest && it !in busy }.toMutableList() }
        remember(queue.subList(maxOf(0, from - 1), minOf(queue.size, from + 1 + n)).toList())
        pump()
        currentTimer?.cancel()
        if (!local(queue[from])) return
        val cur = queue[from].id
        currentTimer = App.main {
            delay(6000)
            synchronized(lock) { if (cur !in manifest && cur !in busy && cur !in teeing && cur !in waiting) waiting.add(0, cur) }
            pump()
        }
    }

    private val renewed = mutableSetOf<String>()
    /** The saved copy isn't the file the server has now: fetched again (once a launch), and the old copy plays until it is in.
     *  False: not now. */
    fun renew(id: String): Boolean {
        synchronized(lock) {
            if (!enabled || !onWifi && Settings.songCacheWifi || id !in manifest || id in busy || id in bad || !renewed.add(id)) return false
            running++
        }
        download(id)
        return true
    }

    private fun pump() {
        // looked at before every song, not only when a playlist is opened: leaving Wi-Fi half way must not carry on over mobile data
        val start = synchronized(lock) {
            val wifi = onWifi || !Settings.songCacheWifi
            if (!enabled || !wifi && !together) return
            val s = mutableListOf<String>()
            while (running < 2 && (waiting.isNotEmpty() || wifi && keepList.isNotEmpty())) {
                val id = if (waiting.isEmpty()) keepList.removeAt(0) else waiting.removeAt(0)
                if (id in manifest || id in busy || id in teeing || id in bad) continue
                running++; s += id
            }
            s
        }
        start.forEach(::download)
    }

    private fun download(id: String) {
        // a copy kept for later, not a play: the request says so, so the server doesn't file a Discover song for it;
        // `lib=1`: the library copy (tags, cover), never the bytes a just-saved online song was streamed as
        val held = synchronized(lock) { kept[id] }
        val url = if (held != null) Api.keyed(held.path, emptyMap()) else Api.keyed("/Audio/$id/stream", mapOf("static" to true, "lib" to 1, "deviceId" to Session.deviceId, "prefetch" to 1))
        if (url == null) { synchronized(lock) { running = maxOf(0, running - 1) }; return }
        val call = songClient.newCall(Request.Builder().url(url).header("Accept-Encoding", "identity").build())
        synchronized(lock) { busy[id] = call }
        fun wanted() = synchronized(lock) { busy[id] === call } // (not after everything was cleared)
        fun cut() = synchronized(lock) { if (busy[id] === call) cut += id }
        fun over() { synchronized(lock) { busy.remove(id, call); running = maxOf(0, running - 1) }; pump() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { cut(); over() }
            override fun onResponse(call: Call, response: Response) {
                val tmp = StreamTee.file()
                try {
                    response.use { r ->
                        if (r.code != 200) return@use
                        tmp.parentFile?.mkdirs()
                        tmp.outputStream().use { o -> r.body.byteStream().copyTo(o, 65_536) }
                        if (wanted()) keepFile(id, tmp, r.header("Content-Type"))
                    }
                } catch (e: IOException) { cut() } finally { tmp.delete(); over() }
            }
        })
    }
}
