package app.monarth.android

import kotlinx.coroutines.ensureActive
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.Request
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

// The books kept on the phone.

/** A book opened once stays on the phone, so it opens at once and with no connection. */
@Serializable
data class SavedBook(val id: String, val title: String, val author: String? = null, /** epub, pdf, cbz */ val kind: String = "epub",
                     /** how far through (0 to 1), and exactly where */ val place: Double = 0.0, val part: Int = 0, val partPlace: Double = 0.0,
                     val pages: Int? = null, val done: Boolean = false, val needsSync: Boolean = false, val opened: Long? = null)

/** What the server keeps for a book: the web app's own measure, so the two carry on from each other. (An EPUB's is ten million
 *  times how far through it is, the others' ten thousand times the page.) */
fun bookTicks(b: SavedBook): Long = if (b.kind == "epub") (b.place * 1e7).toLong() else b.part * 10_000L

/** Another device may have read further: its place is taken unless this phone has one the server hasn't heard of. */
fun caughtUp(b: SavedBook, ud: UserData?): SavedBook {
    if (b.needsSync || ud == null) return b
    val t = ud.playbackPositionTicks ?: 0
    val o = b.copy(done = ud.played ?: false)
    if (b.kind == "epub") { val f = t / 1e7; return if (abs(f - b.place) > 0.01 && f <= 1) o.copy(place = f, part = -1) else o } // -1: worked out from the whole when it opens
    return if ((t / 10_000).toInt() != b.part) o.copy(part = (t / 10_000).toInt()) else o
}

/** A bookmark, or a passage highlighted (`start` until `end`: its characters within the part's text). */
@Serializable
data class BookNote(val id: String = java.util.UUID.randomUUID().toString(), val part: Int, val partPlace: Double, val place: Double, val text: String = "",
                    val start: Int? = null, val end: Int? = null, val added: Long = System.currentTimeMillis()) { val isLight: Boolean get() = start != null }

/** A book downloaded again, back where it was left. */
fun resumed(b: SavedBook, left: SavedBook): SavedBook = b.copy(place = left.place, part = left.part, partPlace = left.partPlace, done = left.done, needsSync = left.needsSync, opened = left.opened)

fun bookKind(path: String?): String = (path ?: "").replace('\\', '/').substringAfterLast('/').substringAfterLast('.', "").lowercase()

object BookStore {
    val books = mutableStateMapOf<String, SavedBook>()
    /** being fetched: how far along */
    val getting = mutableStateMapOf<String, Double>()
    /** bookmarks and highlights, kept on this phone. Removing the book leaves them, for when it is downloaded again. */
    val notes = mutableStateMapOf<String, List<BookNote>>()
    /** asked for with the Download button and still coming */
    val fetching = mutableStateMapOf<String, Item>()
    /** where removed books were left */
    private val left = HashMap<String, SavedBook>()
    private val jobs = HashMap<String, Deferred<SavedBook>>()
    private val root: File by lazy { File(App.ctx.noBackupFilesDir, "Books").apply { mkdirs() } } // they can be fetched again
    private val covers = LruCache<String, Bitmap>(24)
    private val writes = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    init {
        runCatching { json.decodeFromString<Map<String, SavedBook>>(File(root, "books.json").readText()) }.getOrNull()?.let { books.putAll(it) }
        runCatching { json.decodeFromString<Map<String, List<BookNote>>>(File(root, "notes.json").readText()) }.getOrNull()?.let { notes.putAll(it) }
        runCatching { json.decodeFromString<Map<String, SavedBook>>(File(root, "left.json").readText()) }.getOrNull()?.let { left.putAll(it) }
        // read with no connection: the server hears of it when it is back
        Net.onBack { App.main { sync() } }
    }
    private fun save() {
        val all = books.toMap(); val gone = left.toMap()
        put("books.json") { json.encodeToString(all) }; put("left.json") { json.encodeToString(gone) }
    }
    private fun put(name: String, d: () -> String) { writes.launch { runCatching { val t = File(root, "$name.tmp"); t.writeText(d()); t.renameTo(File(root, name)) } } }

    fun add(n: BookNote, id: String) { notes[id] = ((notes[id] ?: emptyList()) + n).sortedWith(compareBy({ it.part }, { it.start ?: 0 }, { it.partPlace })); saveNotes() }
    fun drop(ids: Set<String>, id: String) { notes[id] = (notes[id] ?: return).filter { it.id !in ids }; saveNotes() }
    private fun saveNotes() { val n = notes.toMap(); put("notes.json") { json.encodeToString(n) } }

    /** Downloads without opening it. */
    fun download(it: Item) {
        if (has(it.id) || it.id in fetching) return
        fetching[it.id] = it
        App.main {
            try { get(it) } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) Confirm.ask(Notice("Couldn’t download the book", (e as? ApiError)?.message ?: (e as? BookError)?.message ?: "Check the connection and try again."))
            } finally { fetching.remove(it.id) }
        }
    }
    fun stop(id: String) { jobs[id]?.cancel() }

    fun dir(id: String): File = File(root, id.filter { it.isLetterOrDigit() || it == '-' }.ifEmpty { "x" })
    fun has(id: String): Boolean = id in books
    val bytes: Long get() = Disk.size(root)
    fun clear() { books.keys.toList().forEach { remove(it) } }

    fun coverNow(id: String): Bitmap? = covers.get(id)
    suspend fun cover(id: String): Bitmap? = covers.get(id) ?: withContext(Dispatchers.IO) { decodeSmall(File(dir(id), "cover.jpg"), 900) }?.also { covers.put(id, it) }

    fun kind(it: Item): String = bookKind(it.path)

    /** The book, fetched and unpacked if it isn't here yet. Call it on the main thread. */
    suspend fun get(it: Item): SavedBook {
        books[it.id]?.let { b -> return b }
        jobs[it.id]?.let { j -> return j.await() }
        val kind = kind(it)
        if (kind !in listOf("epub", "pdf", "cbz")) throw BookError.Kind(kind.ifEmpty { "these" })
        // its own job: leaving the page doesn't stop it
        val j = App.scope.async(start = kotlinx.coroutines.CoroutineStart.LAZY) { try { fetch(it, kind) } finally { getting.remove(it.id); jobs.remove(it.id) } }
        jobs[it.id] = j
        return j.await()
    }

    private suspend fun fetch(it: Item, kind: String): SavedBook {
        val id = it.id; val to = dir(id)
        getting[id] = 0.0
        val tmp = File(App.ctx.cacheDir, "book-${to.name}.part")
        try {
            var author = it.people?.firstOrNull { p -> p.type == "Author" }?.name
            writes.launch { }.join() // (an earlier copy, just removed, is gone first)
            withContext(Dispatchers.IO) {
                download(id, tmp)
                try { unpack(tmp, to, kind)?.takeIf { a -> a.isNotEmpty() }?.let { a -> if (author == null) author = a } } catch (e: Throwable) {
                    to.deleteRecursively()
                    // (an error in reading the pictures or the pages is the book's, whatever Android calls it)
                    throw if (e is SecurityException) BookError.Locked() else if (e is BookError || e is kotlinx.coroutines.CancellationException) e else BookError.Bad()
                }
            }
            val b = SavedBook(id, it.title, author, kind)
            // where it was left here, else where another device is in it
            books[id] = left.remove(id)?.let { l -> resumed(b, l) } ?: caughtUp(b, it.userData)
            save()
            return books.getValue(id)
        } finally { withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { tmp.delete(); if (!has(id)) to.deleteRecursively() } }
    }

    private suspend fun download(id: String, tmp: File) {
        val u = Api.url("/Items/$id/Download") ?: throw BookError.Bad()
        Api.client.newCall(Request.Builder().url(u).header("Authorization", Session.authHeader()).build()).await().use { r ->
            if (r.code != 200) throw ApiError(r.code, if (r.code == 403) "This account isn’t allowed to download, which reading needs" else "The server couldn’t send the book (${r.code})")
            val all = r.body.contentLength(); var got = 0L; var told = 0
            tmp.outputStream().use { o ->
                val buf = ByteArray(65_536); val s = r.body.byteStream()
                while (true) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    val n = s.read(buf); if (n < 0) break
                    o.write(buf, 0, n); got += n
                    val pct = if (all > 0) (got * 100 / all).toInt() else 0
                    if (pct != told) { told = pct; App.main { if (id in getting) getting[id] = pct / 100.0 } }
                }
            }
        }
    }

    /** Unpacks it and keeps a small cover; the author its file names. */
    private fun unpack(tmp: File, to: File, kind: String): String? {
        to.deleteRecursively(); to.mkdirs()
        val book = File(to, "book"); var author: String? = null
        val pic: Bitmap? = when (kind) {
            "epub" -> { Zip.unpack(tmp, book); val e = Epub(book); author = e.author; e.cover?.let { decodeSmall(it, 900, soft = true) } }
            "cbz" -> { Zip.unpack(tmp, book) { isPicFile(it) && !it.startsWith("__MACOSX") }; decodeSmall(Comic.pages(book).firstOrNull() ?: throw BookError.Bad(), 900, soft = true) }
            else -> { val f = File(to, "book.pdf"); if (!tmp.renameTo(f)) tmp.copyTo(f, true); PdfBook.cover(f) ?: throw BookError.Bad() }
        }
        if (pic != null) File(to, "cover.jpg").outputStream().use { pic.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        return author
    }

    fun remove(id: String) { App.main {
        if (books[id]?.needsSync == true) sync() // its place goes to the server first
        books[id]?.let { left[id] = it } // the exact place, for when it is downloaded again (and for the server, if it couldn't be told)
        books.remove(id); covers.remove(id)
        writes.launch { dir(id).deleteRecursively() }
        save()
    } }

    // the place

    fun catchUp(all: List<Item>) {
        var any = false
        for (it in all) { val b = books[it.id] ?: continue; val n = caughtUp(b, it.userData); if (n != b) { books[it.id] = n; any = true } }
        if (any) save()
    }

    /** Opened, where it was left: nothing for the server to hear (another device may be further on). */
    fun landed(id: String, part: Int, partPlace: Double, pages: Int?) {
        val b = books[id] ?: return
        books[id] = (if (b.part < 0) b.copy(part = part, partPlace = partPlace) else b).copy(pages = pages ?: b.pages, opened = System.currentTimeMillis())
        save()
    }
    fun moved(id: String, place: Double, part: Int, partPlace: Double, pages: Int?) {
        val b = books[id] ?: return
        books[id] = b.copy(place = place, part = part, partPlace = partPlace, pages = pages ?: b.pages, opened = System.currentTimeMillis(), needsSync = true, done = place >= 0.985)
        save()
    }
    fun setDone(id: String, on: Boolean) {
        val b = books[id] ?: return
        books[id] = if (on) b.copy(done = true, needsSync = false, place = 0.0, part = 0, partPlace = 0.0) else b.copy(done = false, needsSync = false)
        save()
    }

    /** Sends the places read since the server last heard. */
    suspend fun sync() {
        val waiting = (books.values + left.values).filter { it.needsSync }
        if (waiting.isEmpty()) return
        for (b in waiting) {
            attempt { Api.request("/UserItems/${b.id}/UserData", mapOf("userId" to Api.uid), "POST", mapOf("PlaybackPositionTicks" to if (b.done) 0 else bookTicks(b), "Played" to b.done), quiet = true) } ?: continue
            books[b.id]?.let { now -> if (now.place == b.place && now.part == b.part) books[b.id] = now.copy(needsSync = false) }
            left[b.id]?.let { now -> if (now.place == b.place && now.part == b.part) left[b.id] = now.copy(needsSync = false) }
        }
        save()
    }
}

// MARK: - PDFs

/** A PDF's pages as pictures. (Android draws one page at a time, so the pages wait for each other.) */
class PdfBook private constructor(private val fd: ParcelFileDescriptor, private val pdf: PdfRenderer) {
    val count: Int = pdf.pageCount
    private var closed = false

    /** page `i` as large as fits in `w` x `h` pixels */
    suspend fun page(i: Int, w: Int, h: Int): Bitmap? = withContext(line) { if (closed) null else draw(i) { p ->
        val k = minOf(w / p.width.toFloat(), h / p.height.toFloat()); (p.width * k).roundToInt() to (p.height * k).roundToInt() to Rect(0f, 0f, 1f, 1f) } }

    /** a page's words ("" on Android before 15, which can't read them out of a PDF) */
    suspend fun text(i: Int): String = if (!READS) "" else withContext(line) { if (closed) "" else runCatching { pdf.openPage(i).use { p -> p.textContents.joinToString(" ") { it.text } } }.getOrDefault("") }

    fun fine(i: Int): Fine = object : Fine {
        override suspend fun piece(at: Rect, wide: Float, shown: Int): Sharp? = withContext(line) {
            if (closed || wide <= shown * 1.05f) null
            else draw(i) { p ->
                val full = wide * p.height / p.width
                var w = wide * at.width; var h = full * at.height
                val k = minOf(1f, kotlin.math.sqrt(9_000_000f / (w * h).coerceAtLeast(1f))); w *= k; h *= k
                w.roundToInt() to h.roundToInt() to at
            }?.let { Sharp(it, at) }
        }
        override fun close() {}
    }

    /** the part `at` of a page on white paper, in a picture of the size asked for */
    private fun draw(i: Int, size: (PdfRenderer.Page) -> Pair<Pair<Int, Int>, Rect>): Bitmap? = runCatching { pdf.openPage(i).use { p ->
        val (s, at) = size(p)
        val b = Bitmap.createBitmap(s.first.coerceAtLeast(1), s.second.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        Canvas(b).drawColor(Color.WHITE)
        val m = Matrix().apply { setTranslate(-at.left * p.width, -at.top * p.height); postScale(b.width / (at.width * p.width), b.height / (at.height * p.height)) }
        p.render(b, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        b.prepareToDraw()
        b
    } }.getOrNull()

    fun close() { App.scope.launch(line) { if (!closed) { closed = true; runCatching { pdf.close() }; runCatching { fd.close() } } } }

    companion object {
        @androidx.annotation.ChecksSdkIntAtLeast(api = 35) val READS = android.os.Build.VERSION.SDK_INT >= 35
        private val line = Dispatchers.IO.limitedParallelism(1)
        private fun make(f: File): PdfBook {
            val fd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
            try { return PdfBook(fd, PdfRenderer(fd)) } catch (e: Throwable) { runCatching { fd.close() }; throw e }
        }
        suspend fun open(f: File): PdfBook = withContext(line) { make(f) }
        fun cover(f: File): Bitmap? { val b = make(f); try { return b.draw(0) { p -> val k = minOf(600f / p.width, 900f / p.height); (p.width * k).roundToInt() to (p.height * k).roundToInt() to Rect(0f, 0f, 1f, 1f) } } finally { runCatching { b.pdf.close() }; runCatching { b.fd.close() } } }
    }
}
