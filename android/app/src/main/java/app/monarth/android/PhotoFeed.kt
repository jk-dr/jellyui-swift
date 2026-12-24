package app.monarth.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

// A list of pictures, fetched as it is scrolled.

fun isVideoItem(it: Item): Boolean = it.type == "Video" || it.mediaType == "Video"

enum class PhotoOrder(val label: String) { oldest("Oldest first"), newest("Newest first"), byName("By name") }

data class PhotoSection(val id: String, val title: String, val items: List<Item>)

/** "2014-12" -> "December 2014" */
fun monthTitle(k: String, l: Locale = Locale.getDefault()): String {
    if (k == "none") return "No date"
    if (k == "future") return "Dates that look wrong"
    val p = k.split("-").mapNotNull { it.toIntOrNull() }
    if (p.size != 2 || p[1] !in 1..12) return k
    return "${Month.of(p[1]).getDisplayName(TextStyle.FULL_STANDALONE, l)} ${p[0]}"
}

/** The new pictures under their months (`future`: they are the wrongly dated ones). */
fun addToSections(old: List<PhotoSection>, new: List<Item>, future: Boolean, date: (Item) -> String?): List<PhotoSection> {
    val out = old.toMutableList()
    val more = LinkedHashMap<String, MutableList<Item>>()
    // "2014-12-24T…": the month is its first seven letters
    for (it in new) more.getOrPut(if (future) "future" else date(it)?.take(7) ?: "none") { mutableListOf() } += it
    for ((k, l) in more) {
        val i = out.indexOfLast { it.id == k }
        if (i >= 0) out[i] = out[i].copy(items = out[i].items + l) else out += PhotoSection(k, monthTitle(k), l)
    }
    return out
}

class PhotoFeed(val kind: Kind, private val parent: String, private val order: PhotoOrder = PhotoOrder.oldest, private val year: Int? = null) {
    enum class Kind { timeline, videos, favourites, folder, random }

    var items by mutableStateOf(emptyList<Item>()); private set
    var sections by mutableStateOf(emptyList<PhotoSection>()); private set
    var total by mutableStateOf<Int?>(null); private set
    var loading by mutableStateOf(false); private set
    var failed by mutableStateOf(false); private set
    var done by mutableStateOf(false); private set
    /** where in the server's list the next page starts, and how many wrongly dated ones (from the future) lead that list: they are
     *  left for the very end */
    private var at = 0
    private var future = 0
    private var wrapped = false
    private var run = 0
    private var have = HashSet<String>()

    /** the squares on screen, so the viewer can grow out of one and shrink back into it */
    val boxes = HashMap<String, ZoomBox>()

    private val query: Map<String, Any?> get() {
        val q = mutableMapOf<String, Any?>("ParentId" to parent, "Recursive" to (kind != Kind.folder), "IncludeItemTypes" to when (kind) { Kind.timeline, Kind.random -> "Photo"; Kind.videos -> "Video"; else -> "Photo,Video" },
            "Fields" to "DateCreated,PremiereDate", "EnableImageTypes" to "Primary", "ImageTypeLimit" to 1)
        when (kind) {
            Kind.timeline -> { q["SortBy"] = "PremiereDate,SortName"; q["SortOrder"] = "Descending" }
            Kind.videos -> { q["SortBy"] = "DateCreated,SortName"; q["SortOrder"] = "Descending" }
            Kind.favourites -> { q["Filters"] = "IsFavorite"; q["SortBy"] = "SortName" }
            Kind.random -> q["SortBy"] = "Random"
            Kind.folder -> { q["SortBy"] = if (order == PhotoOrder.byName) "SortName" else "PremiereDate,SortName"; q["SortOrder"] = if (order == PhotoOrder.newest) "Descending" else "Ascending" }
        }
        return q
    }

    /** how many are dated after `d`. (With no connection: what it was last time.) */
    private suspend fun count(d: Instant, key: String): Int = try {
        (Api.get<ItemsResult>("/Items", query + mapOf("MinPremiereDate" to d.truncatedTo(ChronoUnit.SECONDS).toString(), "Limit" to 1, "userId" to Api.uid)).totalRecordCount ?: 0).also { Prefs.set("photoCount.$key", it) }
    } catch (e: java.io.IOException) { Prefs.int("photoCount.$key", -1).takeIf { it >= 0 } ?: throw e }

    suspend fun reload() {
        run++
        items = emptyList(); sections = emptyList(); have = HashSet(); total = null; done = false; failed = false; loading = false; at = 0; future = 0; wrapped = false
        more()
    }

    /** The next page. Runs on the main thread. */
    suspend fun more() {
        if (loading || done) return
        loading = true; failed = false
        val mine = run
        try {
            if (kind == Kind.timeline && total == null) {
                val f = count(Instant.now().plusSeconds(86_400), parent)
                if (mine != run) return
                future = f; at = f
                if (year != null) {
                    val n = count(LocalDate.of(year + 1, 1, 1).atStartOfDay(ZoneId.systemDefault()).toInstant(), "$parent.$year")
                    if (mine != run) return
                    at = maxOf(future, n)
                }
            }
            val room = if (wrapped) future - at else PAGE
            val r = Api.get<ItemsResult>("/Items", query + mapOf("StartIndex" to at, "Limit" to minOf(PAGE, room), "userId" to Api.uid))
            if (mine != run) return
            if (total == null) total = r.totalRecordCount ?: r.items.size
            at += r.items.size
            add(r.items)
            if (wrapped) done = at >= future || r.items.isEmpty()
            else if (r.items.size < PAGE || at >= (total ?: 0)) { if (kind == Kind.timeline && future > 0) { wrapped = true; at = 0 } else done = true }
            if (kind == Kind.random) done = true // each page would be shuffled afresh and repeat itself
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            if (mine == run) failed = true
        } finally { if (mine == run) loading = false }
    }

    private fun add(got: List<Item>) {
        val new = got.filter { have.add(it.id) }
        items = items + new
        if (kind == Kind.timeline || kind == Kind.videos) sections = addToSections(sections, new, wrapped) { if (kind == Kind.videos) it.dateCreated else it.premiereDate }
    }

    fun favourite(id: String, on: Boolean) {
        fun set(l: List<Item>) = if (l.none { it.id == id }) l else l.map { if (it.id == id) it.copy(userData = (it.userData ?: UserData()).copy(isFavorite = on)) else it }
        items = set(items)
        sections = sections.map { s -> set(s.items).let { if (it === s.items) s else s.copy(items = it) } }
    }

    companion object { const val PAGE = 200 }
}

/** What the viewer shows: a list, where in it, and whether it moves on by itself. */
class PhotoShow(val feed: PhotoFeed, val index: Int, val auto: Boolean = false)

// MARK: - Addresses

/** the sizes small pictures are asked for in: few, so a change of columns mostly finds what is on the phone already */
private val steps = intArrayOf(160, 240, 360, 540, 720, 1080)
fun thumbStep(px: Int): Int = steps.firstOrNull { it >= px } ?: steps.last()

/** A small copy whose shorter side is at least `px` (a step). */
fun photoThumb(it: Item, px: Int): String? = it.imageTag("Primary")?.let { t -> Api.url("/Items/${it.id}/Images/Primary", mapOf("fillWidth" to px, "fillHeight" to px, "quality" to 75, "tag" to t)) }
/** the best small copy in memory, whatever size it was asked for in */
fun cachedThumb(it: Item): android.graphics.Bitmap? = steps.reversed().firstNotNullOfOrNull { s -> photoThumb(it, s)?.let { u -> ImageStore.cached(u) } }
fun photoFull(it: Item, h: Int): String? = Api.url("/Items/${it.id}/Images/Primary", mapOf("maxHeight" to h, "maxWidth" to h, "quality" to 90, "tag" to it.imageTag("Primary")))

/** "2014-12-24T10:00:00.0000000Z" as a time; null when it isn't one */
fun serverTime(s: String?): Instant? = s?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() ?: runCatching { java.time.LocalDateTime.parse(it).toInstant(java.time.ZoneOffset.UTC) }.getOrNull() }

/** The name a downloaded file is shared under: the server's, else `or`; never a path. */
fun sharedName(disposition: String?, or: String): String {
    val d = disposition ?: ""
    val star = Regex("filename\\*=(?:UTF-8|utf-8)''([^;]+)").find(d)?.groupValues?.get(1)?.let { Epub.plain(it.trim()) }
    val n = star ?: Regex("filename=\"([^\"]+)\"").find(d)?.groupValues?.get(1) ?: Regex("filename=([^;]+)").find(d)?.groupValues?.get(1)?.trim() ?: or
    return n.replace(Regex("[/\\\\\\p{Cntrl}]"), "-").trim().ifEmpty { "Photo" }.let { if (it.all { c -> c == '.' }) "Photo" else it.takeLast(120) }
}
