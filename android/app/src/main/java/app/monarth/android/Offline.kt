package app.monarth.android

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/** Playlists opened on this phone: their songs are saved, so they play offline. */
object KeptPlaylists {
    val ids: List<String> get() = Prefs.strings("keptPlaylists")
    fun add(id: String) = Prefs.set("keptPlaylists", (listOf(id) + ids.filter { it != id }).take(60))
    fun drop(id: String) = Prefs.set("keptPlaylists", ids.filter { it != id })
    /** the playlist's songs that are on the phone, from its last copy */
    fun songs(id: String): List<Item> = (Api.saved<ItemsResult>("/Playlists/$id/Items", Api.playlistQuery())?.items ?: emptyList()).filter { SongCache.isSaved(it.id) }
    /** kept playlists with something to play, with their details */
    fun available(): List<Item> = ids.mapNotNull { id -> if (songs(id).isEmpty()) null else Api.savedItem(id) ?: Item(id = id, type = "Playlist") }
}

/** What is on the phone, for the offline pages: downloaded films and episodes, saved songs. */
object Local {
    fun has(it: Item): Boolean {
        val n = Scores.norm(it.id)
        return when (it.type) {
            "Movie", "Episode", "Video" -> VideoDownloads.all.any { d -> d.done && Scores.norm(d.id) == n }
            "Series" -> VideoDownloads.all.any { d -> d.done && d.seriesId?.let(Scores::norm) == n }
            "MusicAlbum" -> SongCache.savedItems().any { s -> s.albumId?.let(Scores::norm) == n }
            "MusicArtist" -> SongCache.savedItems().any { s -> it.title in (s.artists ?: emptyList()) || s.albumArtist == it.title }
            "Audio" -> SongCache.isSaved(it.id)
            "Book" -> BookStore.has(it.id)
            else -> false
        }
    }
    /** what a tile opens, when there is no connection */
    fun has(r: Route): Boolean = when (r) {
        is Route.Movie -> has(Item(id = r.id, type = "Movie")); is Route.Show -> has(Item(id = r.id, type = "Series")); is Route.Album -> has(Item(id = r.id, type = "MusicAlbum"))
        is Route.Playlist -> KeptPlaylists.songs(r.id).isNotEmpty(); is Route.Book -> BookStore.has(r.id); else -> false
    }
    /** a library (by its kind) with anything on the phone */
    fun hasLibrary(kind: String?): Boolean = when (kind) {
        "movies" -> VideoDownloads.all.any { it.done && !it.isEpisode }; "tvshows" -> VideoDownloads.all.any { it.done && it.isEpisode }
        "music" -> SongCache.savedItems().isNotEmpty(); "books" -> BookStore.books.isNotEmpty(); else -> false
    }

    private fun plays(): Map<String, Int> = Prefs.string("localPlays")?.let { runCatching { json.decodeFromString<Map<String, Int>>(it) }.getOrNull() } ?: emptyMap()
    /** how often each song was played on this phone (for the offline rows, which have no server to rank them) */
    fun countPlay(id: String) { val k = Scores.norm(id); val c = plays(); Prefs.set("localPlays", json.encodeToString(c + (k to (c[k] ?: 0) + 1))) }
    /** the saved songs in the server's last ranking (kept from You'll Enjoy), then the ones played most here, then the most recent */
    fun enjoyed(n: Int = 25): List<Item> {
        val c = plays(); val rank = Prefs.strings("shortScoreIds").withIndex().reversed().associate { it.value to it.index }
        return SongCache.savedItems().sortedWith(compareBy<Item> { rank[Scores.norm(it.id)] ?: Int.MAX_VALUE }.thenByDescending { c[Scores.norm(it.id)] ?: 0 }).take(n)
    }
}

/** Play reports made with no connection: kept, and sent when the server answers again. */
object ReportOutbox {
    @Serializable private data class Report(val path: String, val body: JsonElement)
    private var sending = false
    private fun list(): List<Report> = Prefs.string("reportOutbox")?.let { runCatching { json.decodeFromString<List<Report>>(it) }.getOrNull() } ?: emptyList()
    private fun save(l: List<Report>) = Prefs.set("reportOutbox", json.encodeToString(l.takeLast(500)))
    fun add(path: String, body: Map<String, Any?>) = save(list() + Report(path, toJson(body)))
    fun flush() {
        if (sending || !Net.online) return
        val l = list(); if (l.isEmpty()) return
        sending = true
        App.main {
            try {
                val left = l.filter { r -> attempt { Api.request(r.path, method = "POST", body = r.body, quiet = true) } == null }
                save(left + list().drop(l.size)) // anything added while sending stays too
            } finally { sending = false }
        }
    }
}
