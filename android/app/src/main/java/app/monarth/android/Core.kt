package app.monarth.android

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// MARK: - Session

object Session {
    private var serverS by mutableStateOf(Prefs.string("server") ?: "")
    private var tokenS by mutableStateOf(Prefs.string("token"))
    private var userIdS by mutableStateOf(Prefs.string("userId"))
    private var userNameS by mutableStateOf(Prefs.string("userName") ?: "")
    var server: String get() = serverS; set(v) { serverS = v; Prefs.set("server", v) }
    var token: String? get() = tokenS; set(v) { tokenS = v; Prefs.set("token", v) }
    var userId: String? get() = userIdS; set(v) { userIdS = v; Prefs.set("userId", v) }
    var userName: String get() = userNameS; set(v) { userNameS = v; Prefs.set("userName", v) }

    val deviceId: String = Prefs.string("deviceId") ?: ("monarth-android-" + UUID.randomUUID()).also { Prefs.set("deviceId", it) }
    val isSignedIn by derivedStateOf { tokenS != null && userIdS != null && serverS.isNotEmpty() }

    fun authHeader(withToken: Boolean = true): String {
        val h = "MediaBrowser Client=\"Monarth\", Device=\"Android\", DeviceId=\"$deviceId\", Version=\"${BuildConfig.VERSION_NAME}\""
        return if (withToken && token != null) "$h, Token=\"$token\"" else h
    }

    fun signOut() { token = null; userId = null }

    /** The addresses to try, in order: the one typed when it names http or https, else https and then http. */
    fun candidates(input: String): List<String> {
        val s = input.trim().trimEnd('/')
        if (s.isEmpty()) return emptyList()
        val l = s.lowercase()
        return if (l.startsWith("http://") || l.startsWith("https://")) listOf(s) else listOf("https://$s", "http://$s")
    }
}

// MARK: - Models (the server's "RunTimeTicks" is read as runTimeTicks: see lowerKeys)

@Serializable data class UserData(val isFavorite: Boolean? = null, val played: Boolean? = null, val playbackPositionTicks: Long? = null, val playedPercentage: Double? = null, val lastPlayedDate: String? = null)
@Serializable data class Person(val id: String = "", val name: String? = null, val role: String? = null, val type: String? = null, val primaryImageTag: String? = null)
@Serializable data class Trailer(val url: String? = null)
@Serializable data class ChapterInfo(val name: String? = null, val startPositionTicks: Long? = null)
/** one size of an item's scrubbing pictures: sheets of tileWidth x tileHeight stills, one still every `interval` ms */
@Serializable data class TrickInfo(val width: Int? = null, val height: Int? = null, val tileWidth: Int? = null, val tileHeight: Int? = null, val thumbnailCount: Int? = null, val interval: Int? = null)
/** an artist of a song, with the id of their page */
@Serializable data class ArtistRef(val name: String? = null, val id: String? = null)
@Serializable data class SourceStub(val id: String? = null)
@Serializable data class Program(val name: String? = null, val startDate: String? = null, val endDate: String? = null)

@Serializable
data class Item(
    val id: String = "",
    /** the app's own: a picture to show instead of the server's (a Discover song's catalogue cover). Kept in the saved queue. */
    val cover: String? = null,
    /** the app's own, in the queue only: which guest's request it came from (see Invite.tag) */
    val guest: String? = null,
    /** the app's own, in the queue only: its key while devices listen together */
    val tk: String? = null,
    val name: String? = null, val type: String? = null, val mediaType: String? = null, val collectionType: String? = null,
    val productionYear: Int? = null, val runTimeTicks: Long? = null, val overview: String? = null, val genres: List<String>? = null,
    val communityRating: Double? = null, val officialRating: String? = null, val imageTags: Map<String, String>? = null,
    val backdropImageTags: List<String>? = null, val albumId: String? = null, val album: String? = null, val albumArtist: String? = null,
    val albumPrimaryImageTag: String? = null, val artists: List<String>? = null, val seriesId: String? = null, val seriesName: String? = null,
    val seriesPrimaryImageTag: String? = null, val seasonId: String? = null, val parentIndexNumber: Int? = null, val indexNumber: Int? = null,
    /** its place in the playlist it was listed for */
    val playlistItemId: String? = null,
    val childCount: Int? = null, val userData: UserData? = null, val parentBackdropItemId: String? = null,
    val parentBackdropImageTags: List<String>? = null, val primaryImageTag: String? = null, val itemId: String? = null,
    val people: List<Person>? = null, val chapters: List<ChapterInfo>? = null, val trickplay: Map<String, Map<String, TrickInfo>>? = null,
    val providerIds: Map<String, String>? = null, val canDelete: Boolean? = null, val remoteTrailers: List<Trailer>? = null,
    val mediaSources: List<SourceStub>? = null, val number: String? = null, val primaryImageAspectRatio: Double? = null,
    val currentProgram: Program? = null, val premiereDate: String? = null, val dateCreated: String? = null, val path: String? = null,
    val artistItems: List<ArtistRef>? = null,
    /** a library song: whether there are lyrics to show now (see LyricsKnown). Not there on online songs. */
    val hasLyrics: Boolean? = null,
    /** how often the world has played a song, ready to show ("259M plays"); only on an artist's top songs */
    val playsText: String? = null,
) {
    val seconds: Double get() = (runTimeTicks ?: 0L) / 10_000_000.0
    val title: String get() = name ?: ""
    val isFavourite: Boolean get() = userData?.isFavorite ?: false
    val artistLine: String get() = artists?.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: albumArtist ?: ""

    /** The server's ImageTags keys are "Primary", "Thumb"…; looked up whatever case the reader left them in. */
    fun imageTag(kind: String): String? = imageTags?.let { t -> t[kind] ?: t.entries.firstOrNull { it.key.equals(kind, true) }?.value }

    /** a song that is only on YouTube / SoundCloud / the catalogue (its picture tag says so) */
    val isVirtual: Boolean get() = (imageTag("Primary") ?: primaryImageTag ?: albumPrimaryImageTag ?: "").let { it.startsWith("yt") || it.startsWith("sc") || it.startsWith("ct") }
}

@Serializable data class ItemsResult(val items: List<Item> = emptyList(), val totalRecordCount: Int? = null)

val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false; isLenient = true; allowSpecialFloatingPointValues = true }

/** Every key's first letter made small ("RunTimeTicks" -> "runTimeTicks"), in one pass over the text; values are left alone. */
fun lowerKeys(s: String): String {
    val c = s.toCharArray()
    var i = 0
    while (i < c.size) {
        if (c[i] != '"') { i++; continue }
        val open = i++
        while (i < c.size && c[i] != '"') { if (c[i] == '\\') i++; i++ }
        i++
        var j = i
        while (j < c.size && c[j].isWhitespace()) j++
        if (j < c.size && c[j] == ':' && c[open + 1] in 'A'..'Z') c[open + 1] = c[open + 1].lowercaseChar()
    }
    return String(c)
}

/** Reads a server answer (any case of the keys' first letters). Throws when it isn't what was expected. */
inline fun <reified T> decode(bytes: ByteArray): T = json.decodeFromString(lowerKeys(bytes.decodeToString()))

/** Any Kotlin value (maps, lists, texts, numbers, null) as JSON, for request bodies. */
fun toJson(v: Any?): JsonElement = when (v) {
    null -> JsonNull
    is JsonElement -> v
    is Map<*, *> -> JsonObject(v.entries.associate { it.key.toString() to toJson(it.value) })
    is Iterable<*> -> JsonArray(v.map { toJson(it) })
    is Boolean -> JsonPrimitive(v)
    is Number -> JsonPrimitive(v)
    else -> JsonPrimitive(v.toString())
}

// loose reading, for answers with no fixed shape
fun parseJson(b: ByteArray): JsonElement? = runCatching { json.parseToJsonElement(b.decodeToString()) }.getOrNull()
operator fun JsonElement?.get(k: String): JsonElement? = (this as? JsonObject)?.get(k)
val JsonElement?.str: String? get() = (this as? JsonPrimitive)?.contentOrNull
val JsonElement?.num: Double? get() = str?.toDoubleOrNull()
val JsonElement?.int: Int? get() = num?.toInt()
val JsonElement?.bool: Boolean? get() = (this as? JsonPrimitive)?.booleanOrNull
val JsonElement?.list: List<JsonElement> get() = (this as? JsonArray) ?: emptyList()

// MARK: - API

class ApiError(val status: Int, override val message: String) : Exception(message)

suspend fun Call.await(): Response = suspendCancellableCoroutine { c ->
    c.invokeOnCancellation { runCatching { cancel() } }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if (!c.isCancelled) c.resumeWithException(e) }
        override fun onResponse(call: Call, response: Response) { c.resume(response) { _, r, _ -> r.close() } }
    })
}

object Api {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).writeTimeout(30, TimeUnit.SECONDS)
        .dispatcher(okhttp3.Dispatcher().apply { maxRequestsPerHost = 12 }).build()
    private val JSON = "application/json".toMediaType()

    fun url(path: String, query: Map<String, Any?> = emptyMap()): String? = httpUrl(path, query)?.toString()
    fun httpUrl(path: String, query: Map<String, Any?>): HttpUrl? {
        val b = (Session.server + path).toHttpUrlOrNull()?.newBuilder() ?: return null
        for (k in query.keys.sorted()) { val v = query[k]?.toString() ?: continue; if (v.isNotEmpty()) b.addQueryParameter(k, v) }
        return b.build()
    }

    /** when an answer last came from the phone because the server was out of reach: whatever is asked after a moment and finds this
     *  no later than that moment is what the server says now */
    @Volatile var oldAt = Long.MIN_VALUE; private set

    /** An address that carries the token, for pictures and streams handed to something that cannot send headers. */
    fun keyed(path: String, query: Map<String, Any?> = emptyMap()): String? = url(path, Session.token?.let { query + ("api_key" to it) } ?: query)

    suspend fun request(path: String, query: Map<String, Any?> = emptyMap(), method: String = "GET", body: Any? = null, quiet: Boolean = false, /** false: the answer is neither kept on the phone nor taken from it */ keep: Boolean = true): ByteArray = withContext(Dispatchers.IO) {
        val u = httpUrl(path, query) ?: throw ApiError(0, "Bad address")
        val r = Request.Builder().url(u).header("Authorization", Session.authHeader()).header("Accept", "application/json")
        val payload = when { body != null -> toJson(body).toString().toRequestBody(JSON); method == "GET" || method == "HEAD" -> null; else -> ByteArray(0).toRequestBody(null) }
        r.method(method, payload)
        val code: Int; val data: ByteArray
        try { client.newCall(r.build()).await().use { code = it.code; data = it.body.bytes() } } catch (e: IOException) {
            Net.requestFailed(e)
            // no connection: what the server said last time (saved below), if there is one
            if (method == "GET" && keep) Disk.read(Disk.answers, u.toString())?.let { oldAt = System.nanoTime(); return@withContext it }
            throw e
        }
        Net.requestWorked()
        if (method == "GET" && keep && code in 200..299 && data.size < 4_000_000) Disk.write(Disk.answers, u.toString(), data)
        if (code == 401 && !quiet) withContext(Dispatchers.Main) { Session.signOut() }
        // Monarth's own admin addresses say what was wrong
        if (code !in 200..299) throw ApiError(code, (if (path.startsWith("/JellyUI/Admin/") || path.startsWith("/Monarth/Invite") || path.startsWith("/Monarth/Together")) runCatching { parseJson(data)["error"].str }.getOrNull() else null) ?: "Server error ($code)")
        data
    }

    suspend inline fun <reified T> get(path: String, query: Map<String, Any?> = emptyMap(), quiet: Boolean = false): T {
        val d = request(path, fields(path, query), quiet = quiet)
        return withContext(Dispatchers.Default) { decode<T>(d) }
    }

    /** item lists also say whether this account may delete each item */
    fun fields(path: String, query: Map<String, Any?>): Map<String, Any?> {
        if (!path.endsWith("/Items")) return query
        val f = query["Fields"] as? String ?: ""
        return if ("CanDelete" in f) query else query + ("Fields" to if (f.isEmpty()) "CanDelete" else "$f,CanDelete")
    }

    /** What the server answered last time to the same GET, read from the phone at once (null if never asked): a page shows this
     *  while it asks again, so it opens filled in. */
    inline fun <reified T> saved(path: String, query: Map<String, Any?> = emptyMap()): T? {
        val u = url(path, fields(path, query)) ?: return null
        val d = Disk.read(Disk.answers, u) ?: return null
        return runCatching { decode<T>(d) }.getOrNull()
    }

    // sign in

    class Located(val name: String, val base: String)
    suspend fun probe(base: String): String = locate(base).name

    /** Checks a server address and gives its name and the address it really answers on (a redirecting server is signed in to at
     *  the address it ends up on). */
    suspend fun locate(base: String, timeout: Long = 15): Located = withContext(Dispatchers.IO) {
        val u = "$base/System/Info/Public".toHttpUrlOrNull() ?: throw ApiError(0, "That address isn't valid.")
        val c = client.newBuilder().callTimeout(timeout, TimeUnit.SECONDS).connectTimeout(timeout, TimeUnit.SECONDS).build()
        try {
            c.newCall(Request.Builder().url(u).build()).await().use { r ->
                if (r.code != 200) throw ApiError(r.code, "That address answered with an error (${r.code}).")
                val name = parseJson(r.body.bytes()).let { it["ServerName"] ?: it["serverName"] }.str ?: throw ApiError(0, "That doesn't look like a compatible server.")
                val end = r.request.url.toString()
                val final = if (end.lowercase().endsWith("/system/info/public")) end.dropLast("/System/Info/Public".length).trimEnd('/') else base
                Located(name, final)
            }
        } catch (e: IOException) { throw ApiError(0, "Can't reach that address. Check it and that you're on the right network.") }
    }

    suspend fun login(base: String, name: String, pw: String) = withContext(Dispatchers.IO) {
        val u = "$base/Users/AuthenticateByName".toHttpUrlOrNull() ?: throw ApiError(0, "Bad address")
        val r = Request.Builder().url(u).header("Authorization", Session.authHeader(withToken = false))
            .post(toJson(mapOf("Username" to name, "Pw" to pw)).toString().toRequestBody(JSON)).build()
        val c = client.newBuilder().callTimeout(15, TimeUnit.SECONDS).followRedirects(false).build()
        val (code, d) = try { c.newCall(r).await().use { it.code to it.body.bytes() } } catch (e: IOException) { throw ApiError(0, "Can't reach the server: check your connection") }
        if (code in listOf(400, 401, 403)) throw ApiError(code, "Wrong name or password")
        if (code == 405 || code in 300..399) throw ApiError(code, "The server moved this sign-in to another address. Change the server and type it with https://")
        if (code == 429) throw ApiError(code, "Too many attempts: wait a moment and try again")
        if (code != 200) throw ApiError(code, "Server error ($code)")
        val o = parseJson(d); val user = o["User"]
        val tok = o["AccessToken"].str; val uid = user["Id"].str
        if (tok == null || uid == null) throw ApiError(0, "The server gave an unexpected answer")
        withContext(Dispatchers.Main) {
            Session.server = base; Session.userId = uid; Session.userName = user["Name"].str ?: name
            Prefs.set("admin", user["Policy"]["IsAdministrator"].bool ?: false)
            Session.token = tok
        }
    }

    // items

    val uid: String get() = Session.userId ?: ""

    suspend fun items(q: Map<String, Any?>): List<Item> = get<ItemsResult>("/Items", q + ("userId" to uid)).items
    suspend fun views(): List<Item> = get<ItemsResult>("/UserViews", mapOf("userId" to uid)).items
    suspend fun resume(): List<Item> = get<ItemsResult>("/UserItems/Resume", mapOf("userId" to uid, "Limit" to 12, "MediaTypes" to "Video", "EnableImageTypes" to "Backdrop,Thumb,Primary")).items
    suspend fun recent(kind: String, limit: Int = 24) = items(mapOf("IncludeItemTypes" to kind, "Recursive" to true, "SortBy" to "DateCreated", "SortOrder" to "Descending", "Limit" to limit, "EnableImageTypes" to "Primary,Backdrop", "ImageTypeLimit" to 1))
    suspend fun library(kind: String) = items(mapOf("IncludeItemTypes" to kind, "Recursive" to true, "Fields" to "Genres", "SortBy" to "SortName", "SortOrder" to "Ascending", "Limit" to 5000, "EnableImageTypes" to "Primary", "ImageTypeLimit" to 1))

    /** Not /Users/{id}/Items/{id}: that one always counts every song under an album or artist, which takes the server seconds. */
    const val itemFields = "Overview,Genres,People,MediaSources,MediaStreams,Studios,Taglines,ProviderIds,RemoteTrailers,ChildCount,DateCreated,PremiereDate,Chapters,Trickplay,ExternalUrls,CanDelete,AlbumArtist,Path,PrimaryImageAspectRatio"
    fun itemQuery(id: String): Map<String, Any?> = mapOf("userId" to uid, "Ids" to id, "Fields" to itemFields)
    suspend fun item(id: String): Item = get<ItemsResult>("/Items", itemQuery(id)).items.firstOrNull() ?: throw ApiError(404, "Removed from the library")
    /** the details saved from the last time this item was opened (null if never) */
    fun savedItem(id: String): Item? = saved<ItemsResult>("/Items", itemQuery(id))?.items?.firstOrNull()
    /** A song's details as the server has them now (asked fresh, for a Discover song the server just filed). */
    suspend fun freshSong(id: String): Item? = attempt { get<ItemsResult>("/Items", mapOf("userId" to uid, "Ids" to id, "Fields" to "AlbumArtist,RunTimeTicks,PrimaryImageAspectRatio,Genres", "EnableUserData" to true), quiet = true) }?.items?.firstOrNull()?.takeIf { it.title.isNotEmpty() }
    suspend fun children(id: String) = items(mapOf("ParentId" to id, "SortBy" to "ParentIndexNumber,IndexNumber,SortName", "Fields" to "RunTimeTicks,AlbumArtist"))
    suspend fun albumSongs(albumId: String) = items(mapOf("ParentId" to albumId, "IncludeItemTypes" to "Audio", "Recursive" to true, "SortBy" to "ParentIndexNumber,IndexNumber,SortName", "Fields" to "RunTimeTicks,AlbumArtist"))
    fun playlistQuery() = mapOf("userId" to uid, "Fields" to "RunTimeTicks,AlbumArtist")
    suspend fun playlistSongs(id: String) = get<ItemsResult>("/Playlists/$id/Items", playlistQuery()).items
    suspend fun seasons(showId: String) = get<ItemsResult>("/Shows/$showId/Seasons", mapOf("userId" to uid)).items
    suspend fun episodes(showId: String, season: String) = get<ItemsResult>("/Shows/$showId/Episodes", mapOf("userId" to uid, "seasonId" to season, "Fields" to "Overview,RunTimeTicks")).items
    suspend fun search(text: String) = items(mapOf("searchTerm" to text, "Recursive" to true, "Limit" to 40, "IncludeItemTypes" to "Movie,Series,MusicAlbum,Audio,Playlist,MusicArtist", "EnableImageTypes" to "Primary"))

    /** False when it didn't reach the server (the person is told; the caller puts the heart back). */
    suspend fun setFavourite(id: String, on: Boolean): Boolean = change(if (on) "Couldn’t add the favourite" else "Couldn’t remove the favourite") { request("/Users/$uid/FavoriteItems/$id", method = if (on) "POST" else "DELETE") }

    /** Runs a change the person made; if it fails they are told, instead of it looking saved. */
    suspend fun change(title: String, f: suspend () -> Unit): Boolean = try { f(); true } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        Confirm.ask(Notice(title, if (!Net.online || e is IOException) "The server can’t be reached. Try again when you’re back online." else e.message ?: "Something went wrong"))
        false
    }

    // the server's own plugin (every call optional)

    @Serializable data class ItemList(val items: List<Item>? = null)
    suspend fun recentAlbums(): List<Item> = attempt { get<ItemList>("/JellyUI/RecentAlbums", mapOf("limit" to 40), quiet = true) }?.items?.takeIf { it.isNotEmpty() } ?: attempt { recent("MusicAlbum", 40) } ?: emptyList()
    suspend fun favouriteSongs(): List<Item> = attempt { get<ItemList>("/JellyUI/Favourites", quiet = true) }?.items ?: emptyList()
    suspend fun forYou(): List<Item> = attempt { get<ItemList>("/JellyUI/ForYou", quiet = true) }?.items ?: emptyList()
    suspend fun playlists(): List<Item> = attempt { items(mapOf("IncludeItemTypes" to "Playlist", "Recursive" to true, "SortBy" to "SortName", "Limit" to 50, "Fields" to "ChildCount")) } ?: emptyList()
    suspend fun albums(): List<Item> = attempt { library("MusicAlbum") } ?: emptyList()
}

/** Swift's `try?`: null when it fails; a cancelled job still stops. */
suspend inline fun <T> attempt(crossinline f: suspend () -> T): T? = try { f() } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; null }

// MARK: - Picture addresses

object Pic {
    /** a small picture (a row's thumbnail) is asked for at a lower quality: a much smaller file, quicker to load */
    private fun img(id: String, kind: String, h: Int, tag: String?): String? = Api.url("/Items/$id/Images/$kind", mapOf("maxHeight" to h, "quality" to if (h <= 200) 70 else 85, "tag" to tag))

    fun poster(it: Item, h: Int = 450): String? {
        it.cover?.let { c -> return c }
        // a song's own picture first (many singles in an album have their own); the album's when it has none
        it.imageTag("Primary")?.let { t -> return img(it.id, "Primary", h, t) }
        it.primaryImageTag?.let { t -> return img(it.itemId ?: it.id, "Primary", h, t) }
        if (it.seriesId != null && it.seriesPrimaryImageTag != null) return img(it.seriesId, "Primary", h, it.seriesPrimaryImageTag)
        if (it.albumId != null && it.albumPrimaryImageTag != null) return img(it.albumId, "Primary", h, it.albumPrimaryImageTag)
        if (it.type == "Audio") return img(it.albumId ?: it.id, "Primary", h, null)
        return null
    }

    fun backdrop(it: Item, h: Int = 720): String? {
        it.backdropImageTags?.firstOrNull()?.let { t -> return img(it.id, "Backdrop", h, t) }
        if (it.parentBackdropItemId != null) it.parentBackdropImageTags?.firstOrNull()?.let { t -> return img(it.parentBackdropItemId, "Backdrop", h, t) }
        it.imageTag("Thumb")?.let { t -> return img(it.id, "Thumb", h, t) }
        return poster(it, h)
    }

    /** a small square thumbnail for rows and lists (the size it is drawn at, at 3x) */
    fun thumb(it: Item, px: Int = 132): String? = square(it, px)
    fun square(it: Item, px: Int): String? = it.cover ?: poster(it, px)?.let { u -> "$u&fillWidth=$px&fillHeight=$px" }
}
