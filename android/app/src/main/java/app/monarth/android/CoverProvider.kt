package app.monarth.android

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** A cover's address as other apps see it: it says neither where the server is nor who is signed in, and it is stamped, so this app only
 *  ever fetches pictures it named itself. */
object CoverName {
    private val out = Base64.getUrlEncoder().withoutPadding()
    private fun stamp(s: String, key: String): String = out.encodeToString(Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key.toByteArray(), "HmacSHA256")) }.doFinal(s.toByteArray()).copyOf(12))
    /** "stamp/picture" (null: a picture that can't be given out) */
    fun of(url: String?, server: String, key: String): String? {
        if (url == null || !url.startsWith("http") || "api_key=" in url) return null
        val s = if (server.isNotEmpty() && url.startsWith("$server/")) url.removePrefix(server) else url
        return stamp(s, key) + "/" + out.encodeToString(s.toByteArray())
    }
    fun read(name: String, server: String, key: String): String? {
        val p = name.trim('/').split('/')
        if (p.size != 2) return null
        val s = runCatching { Base64.getUrlDecoder().decode(p[1]).decodeToString() }.getOrNull() ?: return null
        if (!MessageDigest.isEqual(stamp(s, key).toByteArray(), p[0].toByteArray())) return null
        return if (s.startsWith("/")) server + s else s
    }
}

/** Covers for the car, the watch and the system's own player card: the app's saved pictures, read only. */
class CoverProvider : ContentProvider() {
    companion object {
        private val key: String by lazy { Prefs.string("coverKey") ?: UUID.randomUUID().toString().also { Prefs.set("coverKey", it) } }
        private val authority get() = BuildConfig.APPLICATION_ID + ".covers"
        fun uri(url: String?): Uri? = CoverName.of(url, Session.server, key)?.let { Uri.parse("content://$authority/$it") }
        /** the picture's real address (null: not one of these) */
        fun address(u: Uri): String? = if (u.scheme == "content" && u.authority == authority) CoverName.read(u.path ?: "", Session.server, key) else null
    }

    override fun onCreate() = true
    override fun openFile(u: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("read only")
        // (another app can ask before this one has finished starting)
        val f = runCatching { address(u)?.let(::file) }.getOrNull() ?: throw FileNotFoundException("no such cover")
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }
    private fun file(url: String): File? {
        val f = File(Disk.pics, Disk.name(url))
        if (f.exists()) return f
        // (it is written a moment after it is loaded)
        runBlocking { withTimeoutOrNull(10_000) { if (ImageStore.load(url) != null) { var n = 0; while (!f.exists() && n++ < 40) delay(50) } } }
        return f.takeIf { it.exists() }
    }
    override fun getType(u: Uri) = "image/*"
    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun insert(u: Uri, v: ContentValues?): Uri? = null
    override fun delete(u: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}
