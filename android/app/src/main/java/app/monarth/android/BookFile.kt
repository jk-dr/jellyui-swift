package app.monarth.android

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.RandomAccessFile
import java.io.StringReader
import java.net.URLDecoder
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import javax.xml.parsers.SAXParserFactory

// Reading a book's file: unpacking it, and an EPUB's contents, order and cover. (Nothing of Android's in here: the unit tests run it.)

sealed class BookError(override val message: String) : Exception(message) {
    class Bad : BookError("This book’s file is damaged or in a form the app can’t read")
    class Locked : BookError("This book is copy protected, so only the shop’s own app can open it")
    class Kind(k: String) : BookError("The app can’t open ${k.uppercase()} books yet. It opens EPUB, PDF and CBZ.")
}

/** Just enough of ZIP for books: stored and deflated files. */
object Zip {
    private const val ONE = 400_000_000L
    private const val ALL = 2_000_000_000L

    /** Unpacks `file` into `dir`; `only`: which files to take. */
    fun unpack(file: File, dir: File, only: (String) -> Boolean = { true }) = try {
        RandomAccessFile(file, "r").use { read(it, dir, only) }
    } catch (e: java.io.EOFException) { throw BookError.Bad() } catch (e: DataFormatException) { throw BookError.Bad() }

    private fun read(f: RandomAccessFile, dir: File, only: (String) -> Boolean) {
        val len = f.length()
        fun bytes(at: Long, n: Int): ByteArray { if (at < 0 || n < 0 || at + n > len) throw BookError.Bad(); f.seek(at); return ByteArray(n).also { f.readFully(it) } }
        fun ByteArray.u16(i: Int) = (this[i].toInt() and 255) or ((this[i + 1].toInt() and 255) shl 8)
        fun ByteArray.u32(i: Int) = u16(i).toLong() or (u16(i + 2).toLong() shl 16)
        // the list of files is at the end, after which there is only a comment of up to 64 KB
        val tail = minOf(len, 65_560L).toInt()
        val t = bytes(len - tail, tail)
        var e = tail - 22
        while (e >= 0 && t.u32(e) != 0x06054b50L) e--
        if (e < 0) throw BookError.Bad()
        var at = t.u32(e + 16); var total = 0L
        val root = dir.canonicalPath + File.separator
        repeat(t.u16(e + 10)) {
            val h = bytes(at, 46)
            if (h.u32(0) != 0x02014b50L) throw BookError.Bad()
            val how = h.u16(10); val packed = h.u32(20); val size = h.u32(24); val head = h.u32(42)
            val name = String(bytes(at + 46, h.u16(28)))
            at += 46 + h.u16(28) + h.u16(30) + h.u16(32)
            if (name.endsWith("/") || '\u0000' in name || !only(name)) return@repeat
            // a name that climbs out of the folder is not followed
            val to = File(dir, name).canonicalFile
            if (!to.path.startsWith(root)) return@repeat
            total += size
            if (size >= ONE || total >= ALL) throw BookError.Bad()
            val l = bytes(head, 30)
            val from = head + 30 + l.u16(26) + l.u16(28)
            if (l.u32(0) != 0x04034b50L || from + packed > len) throw BookError.Bad()
            to.parentFile?.mkdirs()
            if (to.isDirectory || to.parentFile?.isDirectory != true) return@repeat
            f.seek(from)
            BufferedOutputStream(to.outputStream()).use { out ->
                val buf = ByteArray(65_536); var left = packed; var made = 0L
                fun next(): Int { val n = f.read(buf, 0, minOf(left, buf.size.toLong()).toInt()); if (n <= 0) throw BookError.Bad(); left -= n; return n }
                when (how) {
                    0 -> while (left > 0) { val n = next(); out.write(buf, 0, n); made += n }
                    8 -> {
                        val z = Inflater(true); val o = ByteArray(65_536)
                        try {
                            while (!z.finished()) {
                                if (z.needsInput()) { if (left <= 0) break; z.setInput(buf, 0, next()) }
                                val n = z.inflate(o)
                                if (n == 0 && z.needsDictionary()) throw BookError.Bad()
                                // never more than the list said it would be
                                made += n; if (made > size) throw BookError.Bad()
                                out.write(o, 0, n)
                            }
                        } finally { z.end() }
                    }
                    else -> throw BookError.Bad()
                }
                if (made != size) throw BookError.Bad()
            }
        }
    }
}

/** A small tree of an XML file, names without their prefixes. */
class XNode(val name: String, val attrs: Map<String, String>) {
    val kids = mutableListOf<XNode>()
    val text = StringBuilder()
    fun all(n: String): List<XNode> = kids.flatMap { (if (it.name == n) listOf(it) else emptyList()) + it.all(n) }
    fun first(n: String): XNode? { for (k in kids) { if (k.name == n) return k; k.first(n)?.let { return it } }; return null }
    fun child(n: String): XNode? = kids.firstOrNull { it.name == n }
    private val raw: String get() = text.toString() + kids.joinToString(" ") { it.raw }
    val words: String get() = raw.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")

    private class P : DefaultHandler() {
        val root = XNode("", emptyMap())
        val stack = ArrayDeque(listOf(root))
        var size = 0
        fun short(s: String) = s.substringAfterLast(':')
        override fun startElement(uri: String?, local: String?, q: String?, a: Attributes) {
            val m = LinkedHashMap<String, String>()
            for (i in 0 until a.length) m.putIfAbsent(short(a.getQName(i).ifEmpty { a.getLocalName(i) }), a.getValue(i))
            val x = XNode(short(q.orEmpty().ifEmpty { local.orEmpty() }), m)
            if (stack.size > 400) throw SAXException("too deep")
            stack.last().kids += x; stack.addLast(x)
        }
        override fun endElement(uri: String?, local: String?, q: String?) { if (stack.size > 1) stack.removeLast() }
        override fun characters(c: CharArray, s: Int, n: Int) { size += n; if (size > 20_000_000) throw SAXException("too long"); stack.last().text.append(c, s, n) }
        /** nothing is fetched for a book: a list of names it points to elsewhere is taken as empty */
        override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader(""))
    }
    companion object {
        fun read(f: File): XNode? {
            val d = runCatching { f.readBytes() }.getOrNull() ?: return null
            val p = P()
            parse(d, p) // a slip near the end still leaves what came before it
            return p.root.takeIf { it.kids.isNotEmpty() }
        }
        /** whether it is XML without a slip (a browser shows an error in place of a page that isn't) */
        fun clean(d: ByteArray): Boolean = parse(d, object : DefaultHandler() { override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader("")) })
        private fun parse(d: ByteArray, h: DefaultHandler): Boolean = try { SAXParserFactory.newInstance().newSAXParser().parse(ByteArrayInputStream(d), h); true } catch (e: Exception) { false }
    }
}

/** An unpacked EPUB. */
class Epub(dir: File) {
    data class Mark(val id: Int, val title: String, val part: Int, val anchor: String?, val depth: Int)
    val root: File = dir.canonicalFile
    val parts: List<File>
    /** how long each part is, for "how far through the book" */
    val sizes: List<Double>
    val marks: List<Mark>
    var cover: File? = null; private set
    val title: String?
    val author: String?

    init {
        if (File(root, "META-INF/rights.xml").exists() || File(root, "META-INF/sinf.xml").exists()) throw BookError.Locked()
        val opf = XNode.read(File(root, "META-INF/container.xml"))?.first("rootfile")?.attrs?.get("full-path")?.let { File(root, it).canonicalFile }?.takeIf { inside(it) } ?: throw BookError.Bad()
        val pkg = XNode.read(opf)?.first("package") ?: throw BookError.Bad()
        fun file(href: String, base: File): File = File(base.parentFile, plain(href.substringBefore('#'))).canonicalFile
        val meta = pkg.child("metadata")
        title = meta?.first("title")?.words; author = meta?.all("creator")?.map { it.words }?.filter { it.isNotEmpty() }?.joinToString(", ")
        val byId = LinkedHashMap<String, XNode>()
        for (i in pkg.child("manifest")?.kids ?: emptyList()) i.attrs["id"]?.let { byId[it] = i }
        val ps = mutableListOf<File>(); val ss = mutableListOf<Double>()
        for (r in pkg.child("spine")?.kids ?: emptyList()) {
            if (r.attrs["linear"] == "no") continue
            val u = file(byId[r.attrs["idref"] ?: ""]?.attrs?.get("href") ?: continue, opf)
            if (!inside(u) || !u.isFile) continue
            ps += u; ss += maxOf(u.length(), 1L).toDouble()
        }
        if (ps.isEmpty()) throw BookError.Bad()
        parts = ps; sizes = ss
        val coverId = meta?.all("meta")?.firstOrNull { it.attrs["name"] == "cover" }?.attrs?.get("content")
        val pic = byId.values.firstOrNull { "cover-image" in (it.attrs["properties"] ?: "") } ?: coverId?.let { byId[it] }
            ?: byId.values.firstOrNull { (it.attrs["media-type"] ?: "").startsWith("image/") && "cover" in (it.attrs["id"] ?: "").lowercase() }
        if ((pic?.attrs?.get("media-type") ?: "").startsWith("image/")) pic?.attrs?.get("href")?.let { h -> cover = file(h, opf).takeIf { inside(it) } }

        // the contents: EPUB 3's page, else EPUB 2's list
        val out = mutableListOf<Mark>()
        val order = HashMap<String, Int>().apply { parts.forEachIndexed { i, f -> putIfAbsent(f.path, i) } }
        fun add(t: String, href: String, base: File, depth: Int) {
            val p = order[file(href, base).path]
            if (t.isNotEmpty() && p != null) out += Mark(out.size, t, p, if ('#' in href) plain(href.substringAfterLast('#')).takeIf { it.isNotEmpty() } else null, depth)
        }
        byId.values.firstOrNull { "nav" in (it.attrs["properties"] ?: "").split(" ") }?.attrs?.get("href")?.let { nav ->
            val u = file(nav, opf); if (!inside(u)) return@let
            val page = XNode.read(u)
            val toc = page?.all("nav")?.firstOrNull { it.attrs["type"] == "toc" } ?: page?.first("nav")
            fun walk(ol: XNode, depth: Int) {
                for (li in ol.kids) if (li.name == "li") {
                    li.child("a")?.let { a -> a.attrs["href"]?.let { add(a.words, it, u, depth) } }
                    li.child("ol")?.let { walk(it, depth + 1) }
                }
            }
            toc?.first("ol")?.let { walk(it, 0) }
        }
        if (out.isEmpty()) (byId[pkg.child("spine")?.attrs?.get("toc") ?: ""] ?: byId.values.firstOrNull { it.attrs["media-type"] == "application/x-dtbncx+xml" })?.attrs?.get("href")?.let { h ->
            val u = file(h, opf); if (!inside(u)) return@let
            fun walk(n: XNode, depth: Int) {
                for (p in n.kids) if (p.name == "navPoint") {
                    p.child("content")?.attrs?.get("src")?.let { add(p.child("navLabel")?.words ?: "", it, u, depth) }
                    walk(p, depth + 1)
                }
            }
            XNode.read(u)?.first("navMap")?.let { walk(it, 0) }
        }
        marks = out
    }

    fun inside(f: File): Boolean = f.path.startsWith(root.path + File.separator)

    val length: Double = sizes.sum()
    /** how far through the whole book a place in one part is, and back again */
    fun whole(part: Int, f: Double): Double = (sizes.take(part).sum() + sizes[part] * f) / length
    fun place(w: Double): Pair<Int, Double> {
        var left = w.coerceIn(0.0, 1.0) * length
        for ((i, s) in sizes.withIndex()) { if (left <= s || i == sizes.lastIndex) return i to minOf(1.0, left / s); left -= s }
        return 0 to 0.0
    }

    companion object {
        /** "a%20b" -> "a b" (a plus sign is only a plus sign in a file's name) */
        fun plain(s: String): String = runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)

        /** A part's words in reading order, as the page holds them. */
        fun words(f: File): String = runCatching { val d = f.readBytes(); text(String(d, runCatching { java.nio.charset.Charset.forName(pageCharset(d)) }.getOrDefault(Charsets.UTF_8))) }.getOrDefault("")
        fun text(page: String): String {
            var s = page
            Regex("<body", RegexOption.IGNORE_CASE).find(s)?.let { s = s.substring(it.range.first) }
            // (a mark where a paragraph ends, for showing: the page's own text has nothing there, so it must not count as a space)
            s = s.replace(Regex("<!--[\\s\\S]*?-->"), "").replace(Regex("</(p|h[1-6]|li|div|blockquote|td|dd|dt)>|<br[^>]*>", RegexOption.IGNORE_CASE), "\uE000").replace(Regex("<[^>]+>"), "")
            if ('&' !in s) return s
            for ((a, b) in NAMED) s = s.replace("&$a;", b)
            s = Regex("&#(x?)([0-9a-fA-F]+);").replace(s) { m ->
                val v = m.groupValues[2].toIntOrNull(if (m.groupValues[1].isEmpty()) 10 else 16)
                if (v != null && Character.isValidCodePoint(v)) String(Character.toChars(v)) else m.value
            }
            return s.replace("&amp;", "&")
        }
        private val NAMED = mapOf("nbsp" to "\u00A0", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "mdash" to "—", "ndash" to "–", "hellip" to "…", "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”")
        /** What to look for: any case, any spacing, straight or curly quotes. (Read the same way here and by the page.) */
        fun pattern(q: String): String = q.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString("[\\s\\u00a0]+") { w ->
            w.map { c -> when (c) { '\'', '‘', '’' -> "['‘’]"; '"', '“', '”' -> "[\"“”]"; in "\\^$.|?*+()[]{}" -> "\\$c"; else -> "$c" } }.joinToString("")
        }
        fun finder(q: String): Regex = Regex(pattern(q), RegexOption.IGNORE_CASE)
        fun tidy(s: String, n: Int): String { val t = s.split(Regex("[\\s\\u00A0\\uE000]+")).filter { it.isNotEmpty() }.joinToString(" "); return if (t.length > n) t.take(n).trim() + "…" else t }
    }
}

/** The charset a page names for itself near its start, else UTF-8. */
fun pageCharset(d: ByteArray): String = Regex("(?:encoding|charset)\\s*=\\s*[\"']?\\s*([A-Za-z0-9._-]+)").find(String(d, 0, minOf(d.size, 1024), Charsets.ISO_8859_1))?.groupValues?.get(1) ?: "utf-8"

private val picKinds = setOf("jpg", "jpeg", "png", "webp", "gif")
fun isPicFile(name: String): Boolean = name.substringAfterLast('/').substringAfterLast('.', "").lowercase() in picKinds

object Comic {
    fun pages(dir: File): List<File> = dir.walkTopDown().filter { it.isFile && isPicFile(it.name) && !it.name.startsWith(".") }.sortedWith { a, b -> compareNumeric(a.path, b.path) }.toList()
}

/** "page 2" before "page 10", capitals or not */
fun compareNumeric(a: String, b: String): Int {
    var i = 0; var j = 0
    while (i < a.length && j < b.length) {
        if (a[i].isDigit() && b[j].isDigit()) {
            val x = a.substring(i).takeWhile { it.isDigit() }; val y = b.substring(j).takeWhile { it.isDigit() }
            i += x.length; j += y.length
            val p = x.trimStart('0'); val q = y.trimStart('0')
            if (p.length != q.length) return p.length - q.length
            p.compareTo(q).let { if (it != 0) return it }
        } else {
            val c = a[i].lowercaseChar().compareTo(b[j].lowercaseChar()); if (c != 0) return c
            i++; j++
        }
    }
    return if (i < a.length) 1 else if (j < b.length) -1 else a.compareTo(b)
}
