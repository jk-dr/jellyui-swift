package app.monarth.android

import android.net.Uri
import androidx.compose.ui.graphics.Color
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement

// The server's own plugin. Its keys are small already; numbers given as text (and the other way round) are read either way.

@Serializable
data class SeerrTile(val t: String = "m", val id: String = "", val title: String = "", val year: String? = null, val poster: String? = null, val backdrop: String? = null) {
    val key: String get() = t + id
    val card: Card get() {
        val movie = t == "m"
        return Card(key, title, (if (movie) "Movie" else "Show") + if (year.isNullOrEmpty()) "" else " · $year", Pic.tmdb(poster, "w342"), if (movie) 'm' else 's', if (movie) Route.Movie("tmdb-$id") else Route.Show("tmdb-$id"))
    }
}
@Serializable data class HomeService(val id: String = "", val name: String = "", val logo: String? = null, val kind: String = "network")
@Serializable data class HomeGenre(val id: String = "", val name: String = "", val count: Int = 0, val backdrop: String? = null, val backdrops: List<String>? = null, val tint: String? = null) { val picture: String? get() = backdrop ?: backdrops?.firstOrNull() }
@Serializable data class HomeSection(val id: String? = null, val title: String = "", val items: List<SeerrTile> = emptyList())
@Serializable data class DiscoverData(val ready: Boolean? = null, val seerr: Boolean? = null, val sections: List<HomeSection>? = null)
@Serializable data class HomeData(val ready: Boolean? = null, val seerr: Boolean? = null, val services: List<HomeService>? = null, val genres: List<HomeGenre>? = null, val sections: List<HomeSection>? = null)
@Serializable
data class PendingRequest(val id: Int = 0, val type: String = "movie", val title: String = "", val year: String? = null, val poster: String? = null, val seasons: List<Int>? = null, val is4k: Boolean? = null,
                          val requestedBy: String? = null, val tmdbId: String? = null, val created: String? = null) {
    /** the pending requests last shown on Home, by TMDB id, so a title's page can say who asked for it */
    companion object { var byTmdb: Map<String, PendingRequest> = emptyMap() }
}
@Serializable data class RequestsData(val can: Boolean? = null, val items: List<PendingRequest>? = null)
@Serializable data class CollectionData(val name: String? = null, val logo: String? = null, val backdrop: String? = null, val tint: String? = null, val kind: String? = null, val items: List<SeerrTile>? = null, val pages: Int? = null)
@Serializable data class MoreData(val items: List<SeerrTile>? = null, val done: Boolean? = null)
@Serializable
data class TitleData(val jellyfinId: String? = null, val tmdb: String? = null, val title: String? = null, val year: String? = null, val runtime: String? = null, val age: String? = null, val score: Double? = null,
                     val genres: List<String>? = null, val overview: String? = null, val tagline: String? = null, val director: String? = null, val cast: List<Cast>? = null, val poster: String? = null, val backdrop: String? = null,
                     val trailer: String? = null, val canPlayNow: Boolean? = null, val seerrStatus: Int? = null, val hasSeerrUser: Boolean? = null, val virtualId: String? = null, val seasons: List<TSeason>? = null) {
    @Serializable data class Cast(val name: String? = null, val role: String? = null, val photo: String? = null)
    @Serializable data class TSeason(val n: Int = 0, val name: String? = null)
}

object Plugin {
    private fun esc(s: String) = Uri.encode(s)
    suspend fun home(): HomeData? = attempt { Api.get<HomeData>("/JellyUI/Home", quiet = true) }
    suspend fun discover(kind: String, page: Int = 1): DiscoverData = Api.get("/JellyUI/Discover/$kind", mapOf("page" to page), quiet = true)
    suspend fun requests(): RequestsData? = attempt { Api.get<RequestsData>("/JellyUI/Requests", quiet = true) }
    suspend fun decide(id: Int, verb: String) { Api.request("/JellyUI/Requests/$id/$verb", method = "POST") }
    suspend fun title(kind: String, tmdb: String): TitleData = Api.get("/JellyUI/Title/$kind/${esc(tmdb)}")
    suspend fun genre(id: String): CollectionData = Api.get("/JellyUI/Genre/${esc(id)}")
    suspend fun service(id: String): CollectionData = Api.get("/JellyUI/Service/${esc(id)}")
    suspend fun more(kind: String, id: String, page: Int): MoreData? = attempt { Api.get<MoreData>("/JellyUI/More/$kind/${esc(id)}", mapOf("page" to page)) }
    /** asks for a title; true when the request went straight through (approved on its own) */
    suspend fun request(type: String, tmdb: Int): Boolean {
        val o = parseJson(Api.request("/JellyUI/Request", method = "POST", body = mapOf("type" to type, "tmdb" to tmdb)))
        return o["approved"].bool ?: o["autoApproved"].bool ?: ((o["status"].int ?: o["request"]["status"].int) == 2)
    }
    suspend fun deleteItem(id: String) { Api.request("/JellyUI/Item/$id", method = "DELETE") }
    suspend fun onDemandPlay(tmdb: String) { Api.request("/OnDemand/Play/$tmdb", method = "POST") }
    suspend fun onDemandStatus(tmdb: String): JsonElement? = attempt { parseJson(Api.request("/OnDemand/Status/$tmdb", quiet = true)) }
    suspend fun season(tmdb: String, n: Int): List<JsonElement> = attempt { parseJson(Api.request("/JellyUI/Season/$tmdb/$n"))["episodes"].list } ?: emptyList()

    @Serializable data class Mix(val name: String = "", val count: Int? = null, val covers: List<String>? = null)
    @Serializable data class MixesData(val mixes: List<Mix>? = null, val items: List<Item>? = null)
    /** A radio from a song or an artist: a batch of songs like it; asked again as the queue runs low. */
    suspend fun radio(seed: String, served: Int = 0, exclude: List<String> = emptyList()): List<Item> = attempt {
        decode<Api.ItemList>(Api.request("/JellyUI/Radio", method = "POST", quiet = true, body = mapOf("n" to 25, "served" to served, "exclude" to exclude.takeLast(1500), "likes" to emptyList<String>(), "skips" to emptyList<String>(), "seed" to seed))).items
    } ?: emptyList()
    suspend fun startRadio(seed: String) { val first = radio(seed); if (first.isNotEmpty()) PlayerModel.play(first, 0, QueueMore(QueueSource.Radio(seed, first.size))) }
    /** From a song: that song first (the server sends only what follows it). When it is playing already it plays on, and the radio takes
     *  the place of what was queued after it. */
    suspend fun startRadio(song: Item) { val rest = radio(song.id).filter { it.id != song.id }; PlayerModel.radio(song, rest, if (rest.isEmpty()) null else QueueMore(QueueSource.Radio(song.id, rest.size))) }
    suspend fun mixes(): MixesData? = attempt { Api.get<MixesData>("/JellyUI/Mixes", quiet = true) }
    fun savedMixes(): MixesData? = Api.saved("/JellyUI/Mixes")
    suspend fun genreMix(genre: String, n: Int = 100): List<Item> = attempt {
        decode<Api.ItemList>(Api.request("/JellyUI/GenreMix", method = "POST", quiet = true, body = mapOf("genre" to genre, "n" to n, "served" to 0, "exclude" to emptyList<String>()))).items
    } ?: emptyList()

    // MARK: Discover › Music: songs the server lacks, picked from the person's listening

    @Serializable data class Because(val artist: String? = null, val songId: String? = null, val songTitle: String? = null)
    @Serializable
    data class Song(val key: String = "", val id: String? = null, val albumId: String? = null, val status: String? = null, val matched: Boolean? = null, val title: String? = null, val artist: String? = null,
                    val artists: List<String>? = null, val album: String? = null, val year: Int? = null, val seconds: Int? = null, val artwork: String? = null, val catalogArtwork: String? = null, val preview: String? = null,
                    val explicit: Boolean? = null, val kind: String? = null, val reason: String? = null, val because: Because? = null, val sound: Double? = null, val released: String? = null, val genres: List<String>? = null,
                    val inLibrary: Boolean? = null, /** "instant", "fetching" (being downloaded ahead) or "online" (the first play waits) */ val ready: String? = null,
                    /** "259M plays"; not there until the server knows it */ val playsText: String? = null) {
        val playable: Boolean get() = status == "ok" && id != null
        val instant: Boolean get() = ready == "instant" || inLibrary == true
        val fetching: Boolean get() = ready == "fetching" && playable && inLibrary != true
        val art: String? get() = artwork ?: catalogArtwork
        /** the song as the player knows it */
        val item: Item? get() = if (!playable || id == null) null else Item(id = id, name = title, type = "Audio", artists = artists ?: artist?.let { listOf(it) }, album = album, albumId = albumId ?: id, productionYear = year,
            runTimeTicks = seconds?.let { it * 10_000_000L }, cover = art)
    }
    @Serializable data class DiscoverMusic(val building: Boolean? = null, val total: Int? = null, val pending: Int? = null, val retryAfter: Double? = null, val items: List<Song>? = null) { val shown: List<Song> get() = (items ?: emptyList()).filter { it.status != "notfound" } }
    @Serializable data class DiscoverArtist(val key: String = "", val deezerId: Int = 0, val artist: String? = null, val picture: String? = null, val reason: String? = null, val topSongs: List<Song>? = null)
    @Serializable
    data class DiscoverAlbum(val key: String = "", val deezerId: Int = 0, val title: String? = null, val artist: String? = null, val artwork: String? = null, val year: Int? = null, val recordType: String? = null, val explicit: Boolean? = null,
                             val reason: String? = null, val trackCount: Int? = null, val tracks: List<Song>? = null, val pending: Int? = null, val retryAfter: Double? = null)
    @Serializable private data class RawSection(val id: String = "", val title: String = "", val kind: String = "songs", val total: Int? = null, val items: List<JsonElement> = emptyList(), val building: Boolean? = null, val pending: Int? = null, val retryAfter: Double? = null)
    @Serializable private data class RawSections(val building: Boolean? = null, val pending: Int? = null, val retryAfter: Double? = null, val sections: List<RawSection>? = null)
    /** One row of the page, as the server picked it: kind "songs", "artists" or "albums" (only that list is filled). */
    data class DiscoverSection(val id: String, val title: String, val kind: String, val total: Int, val songs: List<Song> = emptyList(), val artists: List<DiscoverArtist> = emptyList(), val albums: List<DiscoverAlbum> = emptyList(),
                               val building: Boolean? = null, val pending: Int? = null, val retryAfter: Double? = null) {
        val count: Int get() = songs.size + artists.size + albums.size
        /** this row with the next page's items added at the end */
        fun adding(m: DiscoverSection) = copy(songs = (songs + m.songs).distinctBy { it.key }, artists = (artists + m.artists).distinctBy { it.key }, albums = (albums + m.albums).distinctBy { it.key })
        /** this row as asked again, keeping the pages fetched past the first */
        fun refreshed(f: DiscoverSection) = if (f.count >= count) f else copy(songs = f.songs + songs.drop(f.songs.size), artists = f.artists + artists.drop(f.artists.size), albums = f.albums + albums.drop(f.albums.size), total = f.total)
        fun removing(key: String): DiscoverSection { val o = copy(songs = songs.filter { it.key != key }, artists = artists.filter { it.key != key }, albums = albums.filter { it.key != key }); return o.copy(total = maxOf(0, total - (count - o.count))) }
    }
    data class DiscoverSections(val building: Boolean?, val pending: Int?, val retryAfter: Double?, val sections: List<DiscoverSection>)
    @Serializable data class DiscoverArtistSongs(val artist: String? = null, val pending: Int? = null, val retryAfter: Double? = null, val items: List<Song>? = null)

    private inline fun <reified T> each(l: List<JsonElement>): List<T> = l.mapNotNull { e -> runCatching { json.decodeFromJsonElement<T>(e) }.getOrNull() }
    private fun RawSection.real(): DiscoverSection {
        val s = if (kind != "artists" && kind != "albums") each<Song>(items).filter { it.status != "notfound" } else emptyList()
        val a = if (kind == "artists") each<DiscoverArtist>(items) else emptyList(); val b = if (kind == "albums") each<DiscoverAlbum>(items) else emptyList()
        return DiscoverSection(id, title, kind, total ?: (s.size + a.size + b.size), s, a, b, building, pending, retryAfter)
    }
    private fun RawSections.real() = DiscoverSections(building, pending, retryAfter, (sections ?: emptyList()).map { it.real() })

    private val discoverQ = mapOf<String, Any?>("limit" to 100, "offset" to 0)
    suspend fun discoverMusic(offset: Int = 0, refresh: Boolean = false): DiscoverMusic? = attempt { Api.get<DiscoverMusic>("/Monarth/Discover/Music", discoverQ + ("offset" to offset) + if (refresh) mapOf("refresh" to "true") else emptyMap(), quiet = true) }
    fun savedDiscoverMusic(): DiscoverMusic? = Api.saved("/Monarth/Discover/Music", discoverQ)
    suspend fun discoverSections(refresh: Boolean = false): DiscoverSections? = attempt { Api.get<RawSections>("/Monarth/Discover/Music/Sections", mapOf("limit" to 12, "refresh" to if (refresh) "true" else null), quiet = true).real() }
    fun savedSections(): DiscoverSections? = Api.saved<RawSections>("/Monarth/Discover/Music/Sections", mapOf("limit" to 12))?.real()
    suspend fun discoverSection(id: String, offset: Int): DiscoverSection? = attempt { Api.get<RawSection>("/Monarth/Discover/Music/Sections/$id", mapOf("offset" to offset, "limit" to 12), quiet = true).real() }
    suspend fun discoverArtist(deezerId: Int): DiscoverArtistSongs? = attempt { Api.get<DiscoverArtistSongs>("/Monarth/Discover/Music/Artist/$deezerId", quiet = true) }
    suspend fun discoverAlbum(deezerId: Int): DiscoverAlbum? = attempt { Api.get<DiscoverAlbum>("/Monarth/Discover/Music/Album/$deezerId", quiet = true) }
    /** Moves songs on screen to the front of the server's download queue (at most 60 keys; failures don't matter). */
    suspend fun warmDiscover(keys: List<String>) { attempt { Api.request("/Monarth/Discover/Music/Warm", method = "POST", body = mapOf("keys" to keys.take(60)), quiet = true) } }
    suspend fun dismissDiscover(key: String) { attempt { Api.request("/Monarth/Discover/Music/Dismiss", method = "POST", body = mapOf("key" to key), quiet = true) } }
}

private val TMDB_FILE = Regex("^/[A-Za-z0-9_-]{1,80}\\.[a-z]{3,4}$", RegexOption.IGNORE_CASE)
/** A plain TMDB file name only, nothing that could change the request path. */
fun Pic.tmdb(p: String?, w: String = "w342"): String? {
    if (p.isNullOrEmpty()) return null
    val f = if (p.lowercase().startsWith("http")) "/" + p.substringAfterLast('/') else p
    return if (TMDB_FILE.matches(f)) Api.keyed("/JellyUI/Img/$w$f") else null
}

/** The hue the web gave each genre tile. */
fun genreHue(s: String): Float { var h = 0; for (c in s) h = (h * 31 + c.code) % 360; return h.toFloat() }
/** "#82171A" (or "82171A") from the server; null for anything else */
fun colorOf(hexString: String?): Color? = hexString?.trim()?.removePrefix("#")?.takeIf { it.length == 6 }?.toLongOrNull(16)?.let { hex(it) }
