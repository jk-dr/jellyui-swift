package app.monarth.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowCircleDown
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VerticalAlignBottom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

// MARK: - Films and episodes kept on the phone

/** A text subtitle saved with a download (WebVTT, read by the player's own subtitle drawing). `file` is relative to VideoDownloads.dir. */
@Serializable data class DLSub(val index: Int, val language: String? = null, val title: String? = null, val file: String = "", val forced: Boolean = false, val isDefault: Boolean = false)
@Serializable enum class DLState { queued, downloading, done, failed }

/** One film or episode on the phone (or on its way). Its files (video, pictures, subtitles) are named relative to VideoDownloads.dir. */
@Serializable
data class DLItem(val id: String, val kind: String = "Movie", val title: String = "", val seriesId: String? = null, val seriesName: String? = null, val season: Int? = null, val episode: Int? = null, val overview: String? = null, val year: Int? = null,
                  val runtime: Double = 0.0, /** the video's file name inside VideoDownloads.dir */ val file: String? = null, val state: DLState = DLState.queued,
                  /** progress and bytes: only 0 or the finished values. What changes while it downloads is in VideoDownloads.live(id) */ val progress: Double = 0.0, val bytes: Long = 0, val expected: Long = 0,
                  val added: Double = System.currentTimeMillis() / 1000.0, /** where it was left, watched on the phone */ val position: Double = 0.0, val watched: Boolean = false, val needsSync: Boolean = false,
                  val subs: List<DLSub> = emptyList(), val poster: String? = null, val seriesPoster: String? = null, val error: String? = null, val bitrate: Int = 0, val transcoded: Boolean = false,
                  /** which file on the server the part already here belongs to: another one means starting again */ val etag: String? = null) {
    val isEpisode: Boolean get() = kind == "Episode"
    val done: Boolean get() = state == DLState.done && file != null
    val going: Boolean get() = state == DLState.queued || state == DLState.downloading
    /** "S1 · E3" for an episode */
    val code: String get() = if (isEpisode) "S${season ?: "?"} · E${episode ?: "?"}" else ""
}

/** The quality a download is made at (bits per second; 0 keeps the file as it is when the phone can play it). */
val DL_QUALITIES = listOf(0 to "Original", 10_000_000 to "High (10 Mbps)", 6_000_000 to "Good (6 Mbps)", 4_000_000 to "Medium (4 Mbps)", 2_000_000 to "Small (2 Mbps)")

object VideoDownloads {
    /** Changes when a download starts, ends, fails or is left somewhere else, not with every piece that arrives (see live). */
    val items = mutableStateMapOf<String, DLItem>()

    /** How far a download is: read it where it is drawn (a draw lambda), so that only the bar is redrawn. */
    class Live {
        var bytes by mutableLongStateOf(0L)
        var expected by mutableLongStateOf(0L)
        val progress: Float get() = if (expected > 0) (bytes.toFloat() / expected).coerceIn(0f, 0.99f) else 0f
        val percent: Int get() = (progress * 100).toInt()
    }
    private val lives = ConcurrentHashMap<String, Live>()
    fun live(id: String): Live = lives.getOrPut(id) { Live() }

    // MARK: files

    val dir: File by lazy { File(App.ctx.filesDir, "Offline").apply { mkdirs() } }
    fun abs(rel: String): File = File(dir, rel)
    /** a saved picture's address, for Pic_ */
    fun pic(rel: String?): String? = rel?.let { android.net.Uri.fromFile(abs(it)).toString() }
    private val listFile: File get() = File(dir, "downloads.json")
    private val writer = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    init {
        val l = runCatching { json.decodeFromString<List<DLItem>>(listFile.readText()) }.getOrNull() ?: emptyList()
        // ones that were running when the app was closed go back in the line, and carry on from the part already here
        for (e in l) items[e.id] = if (e.state == DLState.downloading) e.copy(state = DLState.queued) else e
        for (e in l) if (!e.done) live(e.id).let { it.expected = e.expected; it.bytes = if (e.transcoded) 0 else part(e.id).length() }
        sweep(l)
        App.main {
            delay(1000)
            DownloadWork.follow()
            if (unfinished) DownloadWork.start()
        }
    }

    fun save() {
        val l = items.values.toList()
        writer.launch { runCatching { val t = File(listFile.path + ".tmp"); t.writeText(json.encodeToString(l)); t.renameTo(listFile) } }
    }

    /** files nothing refers to any more (the app was ended in the middle of a change) */
    private fun sweep(l: List<DLItem>) {
        val known = l.flatMap { e -> listOfNotNull(e.file, e.poster, e.seriesPoster, "${e.id}.part") + e.subs.map { it.file } }.toSet() + "downloads.json"
        val old = System.currentTimeMillis() - 60_000
        writer.launch { dir.listFiles()?.filter { it.name !in known && it.lastModified() < old }?.forEach { it.delete() } }
    }

    internal fun part(id: String) = File(dir, "$id.part")

    // MARK: reading

    val all: List<DLItem> get() = items.values.sortedByDescending { it.added }
    val unfinished: Boolean get() = items.values.any { it.going }
    val usedBytes: Long get() = items.values.filter { it.done }.sumOf { it.bytes }
    val freeBytes: Long get() = dir.usableSpace

    fun entry(id: String): DLItem? = items[id]
    /** the finished download of an item, if there is one */
    fun find(id: String): DLItem? = items[id]?.takeIf { it.done } ?: Scores.norm(id).let { n -> items.values.firstOrNull { it.done && Scores.norm(it.id) == n } }
    /** a finished download whose file is still there */
    fun ready(id: String): DLItem? = find(id)?.takeIf { e -> e.file != null && abs(e.file).exists() }

    /** the downloaded episodes either side of `e` in the same show (the player's previous / next with no connection) */
    fun neighbours(e: DLItem): Pair<String?, String?> {
        if (!e.isEpisode || e.seriesId == null) return null to null
        val eps = items.values.filter { it.seriesId == e.seriesId && it.done }.sortedWith(EPISODES)
        val i = eps.indexOfFirst { it.id == e.id }
        return if (i < 0) null to null else eps.getOrNull(i - 1)?.id to eps.getOrNull(i + 1)?.id
    }
    val EPISODES: Comparator<DLItem> = compareBy({ it.season ?: 0 }, { it.episode ?: 0 })

    // MARK: starting and removing

    fun start(it: Item) = start(listOf(DLItem(id = it.id, kind = it.type ?: "", title = it.title, seriesId = it.seriesId, seriesName = it.seriesName, season = it.parentIndexNumber, episode = it.indexNumber, year = it.productionYear)))
    fun start(id: String) = start(listOf(DLItem(id = id, kind = "")))
    fun startAll(ids: List<String>) = start(ids.map { DLItem(id = it, kind = "") })

    private fun start(new: List<DLItem>) {
        val now = System.currentTimeMillis() / 1000.0
        var any = false
        new.forEachIndexed { i, n ->
            val e = items[n.id]
            if (e != null && e.state != DLState.failed) return@forEachIndexed
            any = true
            // one that was cut carries on at the quality it was begun at (a file the server sends as it is; a converted one starts again)
            items[n.id] = if (e != null && part(n.id).length() > 0) e.copy(state = DLState.queued, error = null)
                else { live(n.id).let { it.bytes = 0; it.expected = 0 }; n.copy(state = DLState.queued, bitrate = Settings.dlBitrate, added = now + i * 0.001) }
        }
        if (!any) return
        save()
        DownloadWork.start()
    }

    fun retry(id: String) { if (items[id]?.state == DLState.failed) start(id) }

    /** Stops a download and deletes everything it saved. */
    fun remove(id: String) {
        val e = items.remove(id) ?: return
        DownloadWork.stop(id)
        lives.remove(id)
        val files = listOfNotNull(e.file, e.poster, "$id.part") + e.subs.map { it.file } +
            // the show's poster goes with its last episode
            listOfNotNull(e.seriesPoster?.takeIf { p -> items.values.none { it.seriesPoster == p } })
        writer.launch { files.filter { it.isNotEmpty() }.forEach { abs(it).delete() } }
        save()
    }
    fun cancel(id: String) = remove(id)

    /** Changes an entry, if it is still the same download (not cancelled, or cancelled and started again). On the main thread. */
    internal fun edit(id: String, mark: Double, f: (DLItem) -> DLItem): Boolean {
        val e = items[id]?.takeIf { it.added == mark } ?: return false
        items[id] = f(e)
        return true
    }

    // MARK: the place watched, kept offline and sent later

    /** The player's place in a downloaded title (seconds): kept on the phone at once, sent to the server when there is a connection. */
    fun place(id: String, position: Double, watched: Boolean) {
        val e = find(id) ?: return
        if (!position.isFinite()) return
        items[e.id] = e.copy(position = if (watched) 0.0 else maxOf(0.0, position), watched = watched, needsSync = true)
        save() // every 10 s: the place survives the app being closed mid-film
        later?.cancel()
        // (while it plays this is called again before the time is up: it is sent once the player has stopped calling)
        later = App.main { delay(15_000); sync() }
    }
    private var later: kotlinx.coroutines.Job? = null

    /** The same, working out for itself whether it has been watched to the end. `final`: the player closed, so it is sent now. */
    fun record(id: String, position: Double, final: Boolean = false) {
        val e = find(id) ?: return
        val end = e.runtime > 0 && position / e.runtime > 0.92
        place(id, position, end || (e.watched && position <= 30))
        if (final) { later?.cancel(); App.main { sync() } }
    }

    private val syncing = Mutex()
    /** Sends the places watched without a connection to the server (each once it has gone through). */
    suspend fun sync() {
        if (!Session.isSignedIn || !Net.online || items.values.none { it.needsSync } || !syncing.tryLock()) return
        try {
            for (e in items.values.filter { it.needsSync }) {
                val body = mapOf("PlaybackPositionTicks" to (e.position * 1e7).toLong(), "Played" to e.watched)
                try { Api.request("/UserItems/${e.id}/UserData", mapOf("userId" to Api.uid), "POST", body, quiet = true) }
                catch (x: ApiError) {
                    // an older server
                    if (x.status != 404 && x.status != 405) continue
                    attempt { Api.request("/Users/${Api.uid}/Items/${e.id}/UserData", method = "POST", body = body, quiet = true) } ?: continue
                } catch (x: java.io.IOException) { continue }
                // (moved on while it was being sent: it is sent again)
                val now = items[e.id] ?: continue
                if (now.position == e.position && now.watched == e.watched) items[e.id] = now.copy(needsSync = false)
            }
            save()
        } finally { syncing.unlock() }
    }

    /** The item as the server has it now, if it answers within two seconds (so a download opened online starts where it was left
     *  on another device; offline it starts at once from the phone's own place). */
    suspend fun quickItem(id: String): Item? = if (!Net.online) null else withTimeoutOrNull(2000) { attempt { Api.item(id) } }
}

/** One download's entry, redrawing its reader only when that entry changes (not when any other does). */
@Composable
fun dlEntry(id: String?): State<DLItem?> = remember(id) { derivedStateOf { id?.let { VideoDownloads.items[it] } } }

/** "62.3 MB", "1.24 GB", as the iPhone writes sizes (thousands, not 1024s). */
fun sizeText(b: Long): String {
    fun f(v: Double, d: Int) = "%.${d}f".format(Locale.getDefault(), v).let { s -> if (d > 0) s.trimEnd('0').trimEnd('.', ',') else s }
    return when {
        b < 1000 -> if (b <= 0) "Zero KB" else "$b bytes"
        b < 1_000_000 -> f(b / 1e3, 0) + " KB"
        b < 1_000_000_000 -> f(b / 1e6, 1) + " MB"
        else -> f(b / 1e9, 2) + " GB"
    }
}

/** the phone is on mobile data and downloads are kept for Wi-Fi */
val wifiWait: Boolean get() = Settings.dlWifiOnly && Net.metered

/** what a screen reader calls it */
fun Modifier.called(s: String): Modifier = semantics { contentDescription = s }

// MARK: - Download status in words

/** "Downloading 17% · 62 MB of about 366 MB" (or waiting / failed / saved), for the line under an episode. */
@Composable
fun DownloadStatus(id: String) {
    val e = dlEntry(id).value ?: return
    Txt(downloadText(e), q(12, if (e.state == DLState.failed) Danger else Pink).copy(fontFeatureSettings = "tnum"), lines = 1)
}

fun downloadText(e: DLItem): String {
    val l = VideoDownloads.live(e.id)
    return when (e.state) {
        DLState.queued -> if (wifiWait) "Waiting for Wi-Fi" else "Preparing download…"
        DLState.downloading -> if (wifiWait) "Waiting for Wi-Fi" else if (l.bytes == 0L) (if (e.transcoded) "The server is preparing the file…" else "Starting download…")
            else "Downloading ${l.percent}% · ${sizeText(l.bytes)} of about ${sizeText(l.expected)}"
        DLState.failed -> "Download failed: " + (e.error ?: "tap to try again")
        DLState.done -> "Downloaded · ${sizeText(e.bytes)}"
    }
}

/** Asks before stopping or removing. */
fun askRemove(e: DLItem) = Confirm.ask(ConfirmRequest(if (e.state == DLState.done) "Remove this download?" else "Stop this download?", "", if (e.state == DLState.done) "Remove download" else "Stop download") { VideoDownloads.remove(e.id) })

/** A thin progress line, moved in drawing only. */
fun Modifier.progressLine(track: Color, fill: Color, round: Boolean = true, value: () -> Float): Modifier = drawBehind {
    val r = if (round) CornerRadius(size.height / 2) else CornerRadius.Zero
    val v = value().coerceIn(0f, 1f)
    drawRoundRect(track, cornerRadius = r)
    if (v > 0) drawRoundRect(fill, size = Size(size.width * v, size.height), cornerRadius = r)
}

// MARK: - The download button

/** A round button that downloads a film or episode, shows its progress, and removes it again. */
@Composable
fun DownloadButton(id: String, size: Dp = 44.dp, item: Item? = null) {
    val e = dlEntry(id).value
    val ctx = LocalContext.current
    val s = size.value
    val label = when (e?.state) {
        null -> "Download"; DLState.failed -> "Download failed, try again"; DLState.done -> "Downloaded, remove"
        else -> "Downloading, stop"
    }
    Column(Modifier.tap(label = label) {
        when (e?.state) {
            null -> { DownloadWork.askNotices(ctx); if (item != null) VideoDownloads.start(item) else VideoDownloads.start(id) }
            DLState.failed -> VideoDownloads.retry(id)
            else -> askRemove(e)
        }
    }.called(label).size(maxOf(size, 40.dp)), Arrangement.spacedBy((s * 0.08f).dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        // white, no backing: an arrow; while it downloads, a bar under the arrow fills; a tick once it is on the phone
        when (e?.state) {
            null -> Sym(Icons.Rounded.VerticalAlignBottom, s * 0.62f)
            DLState.failed -> Sym(Icons.Rounded.Refresh, s * 0.58f, Danger)
            DLState.done -> Sym(Icons.Rounded.CheckCircleOutline, s * 0.6f)
            else -> {
                Sym(Icons.Rounded.ArrowDownward, s * 0.5f)
                val l = VideoDownloads.live(id)
                Box(Modifier.size((s * 0.56f).dp, 3.dp).progressLine(Color.White.copy(alpha = 0.22f), Pink) { maxOf(0.04f, l.progress) })
            }
        }
    }
}

// MARK: - The Downloads page

@Composable
fun DownloadsScreen() {
    val root = LocalRootPage.current
    // (the lists only change when a download starts, ends or fails)
    val lists by remember { derivedStateOf { DownloadLists(VideoDownloads.all) } }
    LaunchedEffect(Unit) { VideoDownloads.sync() }
    val n = rowsAcross()
    val books by remember { derivedStateOf { BookStore.books.values.sortedBy { it.title.lowercase() } } }
    val coming by remember { derivedStateOf { BookStore.fetching.values.filter { !BookStore.has(it.id) }.sortedBy { it.title } } }
    Page(refresh = { VideoDownloads.sync() }) {
        item(key = "top") { Column { LibraryRoom(root); Summary(lists) } }
        if (lists.empty && books.isEmpty() && coming.isEmpty()) item(key = "none") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 40.dp).padding(top = 60.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                Sym(Icons.Rounded.ArrowCircleDown, 40, DimText)
                Txt("Nothing downloaded yet", q(18, MidText))
                Txt("Tap the download button on a film, an episode or a book to have it without a connection.", q(14, DimText, TextAlign.Center))
            }
        }
        for ((name, l) in lists.groups) {
            item(key = "h-$name", contentType = "head") { Txt(name, q(20, Pink, shadow = HEAD_SHADOW), Modifier.animateItem().padding(horizontal = 28.dp).padding(top = 28.dp, bottom = 6.dp)) }
            items(l.chunked(n), key = { it.first().id }, contentType = { "row" }) { r -> Box(Modifier.animateItem()) { SideBySide(r, n, { it.id }) { DownloadRow(it) } } }
        }
        if (books.isNotEmpty() || coming.isNotEmpty()) {
            item(key = "h-the books", contentType = "head") { Txt("Books", q(20, Pink, shadow = HEAD_SHADOW), Modifier.animateItem().padding(horizontal = 28.dp).padding(top = 28.dp, bottom = 6.dp)) }
            items(coming.chunked(n), key = { "coming-" + it.first().id }, contentType = { "book" }) { r -> SideBySide(r, n, { it.id }) { BookComing(it) } }
            items(books.chunked(n), key = { "book-" + it.first().id }, contentType = { "book" }) { r -> SideBySide(r, n, { it.id }) { BookRow(it) } }
        }
    }
}

/** The page's groups: what is on its way, films, then each show. */
private class DownloadLists(all: List<DLItem>) {
    val empty = all.isEmpty()
    val count = all.count { it.done }
    val bytes = all.filter { it.done }.sumOf { it.bytes }
    val groups: List<Pair<String, List<DLItem>>> = buildList {
        all.filter { !it.done }.sortedBy { it.added }.let { if (it.isNotEmpty()) add("Downloading" to it) }
        all.filter { it.done && !it.isEpisode }.sortedBy { it.title.lowercase() }.let { if (it.isNotEmpty()) add("Movies" to it) }
        all.filter { it.done && it.isEpisode }.groupBy { it.seriesId ?: it.seriesName ?: "" }.values
            .map { g -> (g.first().seriesName ?: "Show") to g.sortedWith(VideoDownloads.EPISODES) }.sortedBy { it.first.lowercase() }
            // (two shows of one name, or a show called Movies, still need keys of their own)
            .forEach { (n, g) -> var name = n; while (any { it.first == name }) name += "\u200B"; add(name to g) }
    }
}

@Composable
private fun Summary(l: DownloadLists) {
    val free by produceState(0L, l) { value = withContext(Dispatchers.IO) { VideoDownloads.freeBytes } }
    val b = BookStore.books.size
    val room by produceState(0L, b) { value = if (b == 0) 0L else withContext(Dispatchers.IO) { BookStore.bytes } }
    val what = listOfNotNull(if (l.count > 0 || b == 0) "${l.count} ${if (l.count == 1) "title" else "titles"}" else null, if (b > 0) "$b ${if (b == 1) "book" else "books"}" else null).joinToString(" · ")
    Txt("$what · ${sizeText(l.bytes + room)}" + if (free > 0) " · ${sizeText(free)} free" else "", q(14, DimText), Modifier.padding(horizontal = 28.dp).padding(top = 8.dp))
}

@Composable
private fun DownloadRow(e: DLItem) = Row(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Row(Modifier.weight(1f).tap(e.done, label = "Play ${e.title}") { Nav.play = PlayRequest(e.id) }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Box(Modifier.size(if (e.isEpisode) 112.dp else 56.dp, if (e.isEpisode) 63.dp else 84.dp).clip(RoundedCornerShape(8.dp)).background(hex(0x18181C)), Alignment.Center) {
            if (e.poster != null) Pic_(VideoDownloads.pic(e.poster), Modifier.fillMaxSize(), 0.dp)
            if (e.done) Box(Modifier.size(30.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape), Alignment.Center) { Icon("play", 18) }
        }
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            Txt((if (e.isEpisode && e.episode != null) "${e.episode}. " else "") + e.title, q(15, hex(0xE6E6E6)), lines = 2)
            RowDetail(e)
            if (e.going) { val l = VideoDownloads.live(e.id); Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(3.dp).progressLine(Color.White.copy(alpha = 0.18f), Pink) { l.progress }) }
            else if (e.done && e.position > 0 && e.runtime > 0) Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(3.dp).progressLine(Color.White.copy(alpha = 0.18f), Color.White.copy(alpha = 0.7f)) { (e.position / e.runtime).toFloat() })
        }
    }
    DownloadButton(e.id, 36.dp)
}

/** the line under a row's name: by itself, as it changes twice a second while downloading */
@Composable
private fun RowDetail(e: DLItem) = Txt(rowText(e), q(12, if (e.state == DLState.failed) Danger else DimText).copy(fontFeatureSettings = "tnum"), lines = 1)

private fun rowText(e: DLItem): String {
    val l = VideoDownloads.live(e.id)
    return when (e.state) {
        DLState.queued -> if (wifiWait) "Waiting for Wi-Fi" else if (e.title.isEmpty()) "Starting…" else "Waiting…"
        DLState.failed -> "Failed: " + (e.error ?: "tap the button to try again")
        DLState.downloading -> if (wifiWait) "Waiting for Wi-Fi" else (if (e.code.isEmpty()) "" else e.code + " · ") + "${sizeText(l.bytes)} of about ${sizeText(l.expected)}"
        DLState.done -> listOfNotNull(e.code.takeIf { it.isNotEmpty() },
            if (e.watched) "Watched" else if (e.position > 0 && e.runtime > 0) "${maxOf(1, ((e.runtime - e.position) / 60).toInt())} min left" else if (e.runtime > 0) "${(e.runtime / 60).toInt()} min" else null,
            sizeText(e.bytes)).joinToString(" · ")
    }
}
