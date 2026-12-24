package app.monarth.android

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.serializer
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** Files kept on the phone between launches: the server's answers (so a page opens with what it showed last time, and still
 *  opens with no connection) and pictures. Writes happen off the main thread, one at a time. */
object Disk {
    val answers: File by lazy { File(App.ctx.cacheDir, "Answers").apply { mkdirs() } }
    val pics: File by lazy { File(App.ctx.cacheDir, "Pictures").apply { mkdirs() } }
    private val queue = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    fun size(dir: File): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    fun empty(dir: File) { dir.listFiles()?.forEach { it.deleteRecursively() } }

    /** a file name for an address: the sign-in key is left out, so signing in again keeps what was saved */
    fun name(url: String): String {
        val s = if ("api_key" in url) url.toHttpUrlOrNull()?.newBuilder()?.removeAllQueryParameters("api_key")?.build()?.toString() ?: url else url
        return MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    fun read(dir: File, url: String): ByteArray? = File(dir, name(url)).takeIf { it.exists() }?.let { runCatching { it.readBytes() }.getOrNull() }
    fun write(dir: File, url: String, data: ByteArray) = put(File(dir, name(url)), data)
    fun readKey(key: String): ByteArray? = File(answers, "mem-$key").takeIf { it.exists() }?.let { runCatching { it.readBytes() }.getOrNull() }
    fun writeKey(key: String, data: ByteArray) = put(File(answers, "mem-$key"), data)
    private fun put(f: File, data: ByteArray) { queue.launch { runCatching { val t = File(f.path + ".tmp"); t.writeBytes(data); if (!t.renameTo(f)) t.delete() } } }

    /** a picture shown again counts as new, so trimming keeps the ones in use */
    fun touch(dir: File, url: String) { queue.launch { runCatching { File(dir, name(url)).setLastModified(System.currentTimeMillis()) } } }

    /** Keeps the pictures under 600 MB and the answers under 150 MB, dropping the oldest first. Run once per launch. */
    fun trim() {
        queue.launch {
            for ((dir, cap) in listOf(pics to 600_000_000L, answers to 150_000_000L)) {
                val list = dir.listFiles()?.map { Triple(it, it.length(), it.lastModified()) } ?: continue
                var total = list.sumOf { it.second }
                if (total <= cap) continue
                for ((f, n, _) in list.sortedBy { it.third }) { if (total <= cap * 3 / 4) break; f.delete(); total -= n }
            }
        }
    }
}

/** What pages keep in memory (and, for values that can be written, on the phone) so they open filled in. */
object Mem {
    class Entry(val at: Long, val value: Any)
    val store = ConcurrentHashMap<String, Entry>()
    /** only while fresh (10 minutes unless said otherwise) */
    @Suppress("UNCHECKED_CAST")
    fun <T> get(key: String, ttl: Long = 600): T? = store[key]?.takeIf { System.currentTimeMillis() - it.at < ttl * 1000 }?.value as? T
    /** the last value however old, from memory or (after the app was closed) from the phone */
    inline fun <reified T : Any> stale(key: String): T? {
        (store[key]?.value as? T)?.let { return it }
        val v = Disk.readKey(key)?.let { runCatching { json.decodeFromString(serializer<T>(), it.decodeToString()) }.getOrNull() } ?: return null
        store[key] = Entry(0, v) // known, but old: pages still ask again
        return v
    }
    inline fun <reified T : Any> set(key: String, v: T) {
        store[key] = Entry(System.currentTimeMillis(), v)
        runCatching { json.encodeToString(serializer<T>(), v) }.getOrNull()?.let { Disk.writeKey(key, it.toByteArray()) }
    }
    /** in memory only */
    fun keep(key: String, v: Any) { store[key] = Entry(System.currentTimeMillis(), v) }
    fun clear() = store.clear()
}
