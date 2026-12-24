package app.monarth.android

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.UUID

/** Plays a song through the app instead of straight from the server: one download at full speed into a file, which the player
 *  reads from as the bytes arrive. A seek past what is in starts a second download from there, into the same file, so it plays in
 *  a moment; the first one stops where the second began, and nothing is fetched twice. When the last byte is in, the file becomes
 *  the song's saved copy. Dropped (a skip) before then, the download stops and the partial file is thrown away.
 *
 *  A song the server converts as it sends it has no length: it plays from its start and can't be skipped in until it is all in. */
class StreamTee(private val url: String, private val tmp: File, private val client: OkHttpClient, private val started: () -> Unit = {},
                /** every byte is in: the file and its kind; false when it was not taken over (it is then removed) */
                private val saved: (File, String?) -> Boolean,
                /** over without a saved copy (cut, stopped, or not sure to be whole: the last says so) */
                private val ended: (unsure: Boolean) -> Unit = {}) {
    class Refused(val status: Int) : IOException("the server answered $status")

    private val lock = Object()
    private var channel: FileChannel? = null
    private var first: Call? = null
    /** bytes in, from the start */
    private var have = 0L
    /** where the first download writes next */
    private var at = 0L
    /** the part fetched ahead for a seek: where it starts and how far it has come */
    private var farFrom = -1L
    private var farTo = -1L
    private var ahead: Call? = null
    private var aheadTries = 0
    private var total = -1L
    private var mime: String? = null
    private var failed: IOException? = null
    private var finished = false
    private var cancelled = false
    private var answered = false
    /** the server is converting this song as it sends it, so its length isn't known */
    @Volatile var noLength = false; private set

    /** bytes in so far (a stalled song waits while this grows) */
    val received: Long get() = synchronized(lock) { have + if (farFrom >= 0) farTo - farFrom else 0 }
    /** its download ended before the song was all in */
    val isBroken: Boolean get() = synchronized(lock) { failed != null && !finished }

    private fun request(from: Long): Call = client.newCall(Request.Builder().url(url).header("Accept-Encoding", "identity").apply { if (from > 0) header("Range", "bytes=$from-") }.build())

    // called with the lock held
    private fun start() {
        if (first != null || finished || cancelled || failed != null) return
        try { tmp.parentFile?.mkdirs(); channel = RandomAccessFile(tmp, "rw").channel } catch (e: IOException) { failed = e; return }
        started()
        request(0).let { first = it; it.enqueue(Sink()) }
    }

    /** The player wants bytes well past what is in: they are fetched on their own. (With the lock held.) */
    private fun reach(want: Long) {
        if (total <= 0 || failed != null || finished || cancelled || want >= total || want <= have + NEAR) return
        if (farFrom >= 0 && want in farFrom..farTo + NEAR) {
            if (ahead != null || aheadTries >= 3 || farTo >= total) return
            aheadTries++ // the second download was cut: on from where it came to
        } else {
            if (aheadTries < 0) return // this server doesn't start part way in
            ahead?.cancel(); aheadTries = 0
            farFrom = want; farTo = want
        }
        request(farTo).let { ahead = it; it.enqueue(Sink()) }
    }

    private inner class Sink : Callback {
        override fun onFailure(call: Call, e: IOException) = over(call, e)
        override fun onResponse(call: Call, response: Response) { response.use { r ->
            val whole: Boolean
            synchronized(lock) {
                if (cancelled || (call !== first && call !== ahead)) return
                if (call !== first) {
                    // only a server that really starts at the asked place is of use; otherwise the first download is waited for
                    if (r.code != 206 || r.header("Content-Range")?.startsWith("bytes $farTo-") != true) { ahead = null; farFrom = -1; farTo = -1; aheadTries = -1; lock.notifyAll(); call.cancel(); return }
                    whole = true
                } else {
                    if (r.code != 200) { failed = Refused(r.code); answered = true; lock.notifyAll(); first = null; ended(false); return }
                    mime = r.header("Content-Type"); answered = true
                    val n = r.body.contentLength()
                    if (n > 0) total = n else noLength = true
                    // with no length, only a chunked answer (or HTTP/2) tells a finished song from a cut one
                    whole = n > 0 || r.header("Transfer-Encoding").equals("chunked", true) || r.protocol.toString().startsWith("h2")
                    lock.notifyAll()
                }
            }
            val b = ByteArray(32_768); val input = r.body.byteStream()
            try {
                while (true) {
                    val n = input.read(b)
                    if (n < 0) break
                    if (!took(call, b, n)) return
                }
            } catch (e: IOException) { over(call, e); return }
            over(call, null, whole)
        } }
    }

    /** Writes a piece where it belongs. False when this download has nothing more to do. */
    private fun took(call: Call, b: ByteArray, n: Int): Boolean { synchronized(lock) {
        val c = channel
        val isFirst = call === first
        if (cancelled || finished || c == null || (!isFirst && call !== ahead)) { call.cancel(); return false }
        try {
            val buf = ByteBuffer.wrap(b, 0, n); var to = if (isFirst) at else farTo
            while (buf.hasRemaining()) to += c.write(buf, to)
        } catch (e: IOException) { failed = e; first?.cancel(); ahead?.cancel(); lock.notifyAll(); ended(false); return false }
        if (isFirst) { at += n; have = maxOf(have, at) } else farTo += n
        // the first download has come to where the second began: it stops, and the second one is now the only one
        if (farFrom in 0..have) {
            have = maxOf(have, farTo)
            val a = ahead; val to = farTo
            farFrom = -1; farTo = -1
            if (a != null) { val old = first; first = a; at = to; ahead = null; old?.cancel() }
            else if (have == total) { val old = first; first = null; old?.cancel(); done() }
            // (otherwise the second one was cut: the first carries on over what it left)
        }
        lock.notifyAll()
        return true
    } }

    private fun over(call: Call, e: IOException?, whole: Boolean = true) { synchronized(lock) {
        if (cancelled || finished) return
        if (call === ahead) { ahead = null; lock.notifyAll(); return } // what it brought stays
        if (call !== first) return // one that was replaced
        when {
            e == null && total > 0 && have == total -> done()
            e == null && noLength && have > 0 -> { total = have; if (whole) done() else { finished = true; tmp.delete(); ended(true) } }
            else -> { failed = failed ?: e ?: EOFException("the song was cut"); ahead?.cancel(); ahead = null; answered = true; ended(false) }
        }
        lock.notifyAll()
    } }

    /** Every byte is in. The player goes on reading the same open file, wherever it is moved to. */
    private fun done() {
        finished = true
        if (!saved(tmp, mime)) { tmp.delete(); ended(false) }
    }

    /** Stops the download and throws the partial file away (nothing is lost once it is saved). */
    fun cancel() { synchronized(lock) {
        if (cancelled) return
        cancelled = true
        val open = channel != null
        first?.cancel(); ahead?.cancel()
        runCatching { channel?.close() }; channel = null
        if (!finished && open) { tmp.delete(); ended(false) }
        lock.notifyAll()
    } }

    // MARK: the player asks (on its loading thread)

    /** Waits for the server's answer. The song's length, or -1 when it has none. */
    fun open(from: Long): Long = synchronized(lock) {
        start()
        while (!answered && failed == null && !cancelled) pause()
        if (cancelled) throw InterruptedIOException("dropped")
        if (total < 0 && !noLength) throw failed ?: EOFException()
        reach(from)
        if (total > 0) total else -1
    }

    /** Up to `len` bytes from `pos`, waiting for them if they are not in yet; -1 at the end of the song. */
    fun read(pos: Long, b: ByteArray, off: Int, len: Int): Int {
        val c: FileChannel; val n: Int
        synchronized(lock) {
            while (true) {
                if (cancelled) throw InterruptedIOException("dropped")
                if (total in 0..pos) return -1
                val upTo = if (pos < have) have else if (farFrom >= 0 && pos >= farFrom) farTo else 0
                if (upTo > pos) { n = minOf(len.toLong(), upTo - pos).toInt(); break }
                failed?.let { throw it }
                reach(pos)
                pause()
            }
            c = channel ?: throw InterruptedIOException("dropped")
        }
        return c.read(ByteBuffer.wrap(b, off, n), pos)
    }

    private fun pause() = try { lock.wait() } catch (e: InterruptedException) { Thread.currentThread().interrupt(); throw InterruptedIOException() }

    companion object {
        private const val NEAR = 262_144L
        private fun dir() = File(App.ctx.filesDir, "tee")
        /** beside the saved songs' folder, so that saving is only a move */
        fun file() = File(dir(), "tee-${UUID.randomUUID()}")
        /** Part-downloaded songs left behind when the app was closed mid-song. Called at launch, before any song plays (the list is
         *  taken at once, so a download that starts now is never in it). */
        fun sweep() {
            val old = dir().listFiles() ?: return
            if (old.isEmpty()) return
            App.io { old.forEach { it.delete() }; DebugLog.log("cache", "removed ${old.size} part-downloaded songs") }
        }
    }
}

/** The songs' own connections: pictures and pages waiting for an answer never hold a song up. */
val songClient: OkHttpClient by lazy { Api.client.newBuilder().dispatcher(okhttp3.Dispatcher().apply { maxRequestsPerHost = 12 }).build() }

@OptIn(UnstableApi::class)
class TeeDataSource(private val tee: StreamTee) : BaseDataSource(true) {
    private var uri: Uri? = null
    private var at = 0L
    private var left = 0L
    private var opened = false

    override fun open(d: DataSpec): Long {
        uri = d.uri
        transferInitializing(d)
        val total = tee.open(d.position)
        if (total >= 0 && d.position > total) throw DataSourceException(androidx.media3.common.PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        at = d.position
        left = if (d.length != C.LENGTH_UNSET.toLong()) d.length else if (total >= 0) total - at else C.LENGTH_UNSET.toLong()
        opened = true
        transferStarted(d)
        return left
    }
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (left == 0L) return C.RESULT_END_OF_INPUT
        val n = tee.read(at, b, off, if (left > 0) minOf(left, len.toLong()).toInt() else len)
        if (n < 0) return C.RESULT_END_OF_INPUT
        at += n; if (left > 0) left -= n
        bytesTransferred(n)
        return n
    }
    override fun getUri(): Uri? = uri
    override fun close() { uri = null; if (opened) { opened = false; transferEnded() } }
}

/** A next song the server doesn't have yet: only its first seconds are fetched ahead (enough for no gap), never the whole file.
 *  Open once the song is really playing. */
class Gate(private val most: Long = 500_000) {
    private var used = 0L
    private var isOpen = false
    @Synchronized fun open() { isOpen = true; (this as Object).notifyAll() }
    @Synchronized fun pass(n: Int) {
        used += maxOf(0, n)
        while (!isOpen && used >= most) try { (this as Object).wait() } catch (e: InterruptedException) { Thread.currentThread().interrupt(); throw InterruptedIOException() }
    }
}

@OptIn(UnstableApi::class)
class GatedDataSource(private val from: DataSource, private val gate: Gate) : DataSource {
    override fun addTransferListener(l: TransferListener) = from.addTransferListener(l)
    override fun open(d: DataSpec): Long { gate.pass(0); return from.open(d) }
    override fun read(b: ByteArray, off: Int, len: Int): Int = from.read(b, off, len).also { gate.pass(it) }
    override fun getUri(): Uri? = from.uri
    override fun getResponseHeaders(): Map<String, List<String>> = from.responseHeaders
    override fun close() = from.close()
}
