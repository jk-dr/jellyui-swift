package app.monarth.android

// What a car's screen lists, as plain values: no Android in here, so it is tested on the Mac.

/** One line or tile. `picture`: a picture's address, `icon`: a glyph's name; `group`: the heading it stands under. */
data class CarNode(val id: String, val title: String, val line: String = "", val picture: String? = null, val icon: String? = null, val folder: Boolean = false, val group: String? = null,
                   val kind: Kind = Kind.mixed, val grid: Boolean = false) {
    enum class Kind { mixed, song, album, artist, playlist, albums, artists, playlists }
}

/** Where the lists come from: the server, or the phone with no connection. */
interface CarSource {
    suspend fun quick(): List<Item>
    suspend fun enjoy(): List<Item>
    suspend fun recent(): List<Item>
    suspend fun favourites(): List<Item>
    /** `saved`: only what plays with no connection */
    suspend fun playlists(saved: Boolean): List<Item>
    suspend fun albums(saved: Boolean): List<Item>
    suspend fun artists(saved: Boolean): List<Item>
    suspend fun savedSongs(): List<Item>
    suspend fun playlistSongs(id: String, saved: Boolean): List<Item>
    suspend fun albumSongs(id: String, saved: Boolean): List<Item>
    suspend fun artistSongs(id: String, saved: Boolean): List<Item>
    suspend fun search(q: String): List<Item>
    fun picture(it: Item): String?
}

class CarTree(private val from: CarSource) {
    companion object {
        const val ROOT = "root"
        /** a longer list of albums or artists goes behind its first letters: a car shows a few lines at a time and cuts a long list */
        const val MANY = 150
        /** a song's id says the list it was picked in, which is what plays on after it */
        fun song(list: String, id: String) = "$list>$id"
        fun list(id: String): String? = id.substringBeforeLast('>', "").ifEmpty { null }
        fun songId(id: String): String = id.substringAfterLast('>')

        fun letter(name: String): String = name.trim().uppercase().removePrefix("THE ").firstOrNull { it.isLetterOrDigit() }?.let { if (it.isLetter()) it.toString() else "#" } ?: "#"

        /** letters, figures and single spaces */
        fun plain(s: String): String = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace("&", " and ").replace("'", "").replace("’", "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

        /** What "play X" means among what a search found: a playlist, artist or album of exactly that name, else the song most like it. The
         *  search's own order decides between equals. */
        fun best(q: String, found: List<Item>, focus: String? = null): Item? {
            val w = plain(q)
            fun rank(it: Item): Int {
                val t = plain(it.title)
                val exact = when { t == w || t == w.removePrefix("the ") || t.removePrefix("the ") == w -> 0; t.startsWith("$w ") -> 1; w in t -> 2; w.startsWith("$t ") -> 3; else -> 4 }
                val kind = if (focus != null) (if (it.type == focus) 0 else 1) else when (it.type) { "Playlist" -> 0; "MusicArtist" -> 1; "Audio" -> 2; else -> 3 }
                return if (focus != null) kind * 10 + exact else exact * 10 + kind
            }
            return found.filter { it.type in KINDS }.minByOrNull(::rank)
        }
        val KINDS = setOf("Playlist", "MusicArtist", "MusicAlbum", "Audio")
        /** "X by Y": the two parts (null: it isn't said so) */
        fun by(q: String): Pair<String, String>? { val i = q.lowercase().lastIndexOf(" by "); return if (i <= 0 || i + 4 >= q.length) null else q.take(i).trim() to q.substring(i + 4).trim() }

        fun <T> page(l: List<T>, page: Int, size: Int): List<T> { if (page < 0 || size <= 0) return emptyList(); val a = page.toLong() * size; return if (a >= l.size) emptyList() else l.subList(a.toInt(), minOf(l.size.toLong(), a + size).toInt()) }
    }

    /** the top of it: a car shows at most four */
    fun root(online: Boolean): List<CarNode> = listOf(
        CarNode("home", "Home", icon = "home", folder = true),
        CarNode("library", "Library", icon = "library", folder = true, grid = true),
        CarNode("saved", "On this phone", icon = "phone", folder = true),
    ).let { if (online) it else listOf(it[2], it[0]) }

    private val shelves = listOf(CarNode("playlists", "Playlists", icon = "music", folder = true, kind = CarNode.Kind.playlists, grid = true), CarNode("albums", "Albums", icon = "library", folder = true, kind = CarNode.Kind.albums, grid = true),
        CarNode("artists", "Artists", icon = "music", folder = true, kind = CarNode.Kind.artists, grid = true), CarNode("favourites", "Favourites", icon = "heart", folder = true, kind = CarNode.Kind.playlist))
    private val savedShelves = listOf(CarNode("saved-songs", "Songs", icon = "music", folder = true, kind = CarNode.Kind.playlist)) + shelves.take(3).map { it.copy(id = "saved-${it.id}") }

    /** A folder by its id (its name is not always known: a car asks for these only to look into them). */
    fun folder(id: String): CarNode? = when (val x = root(true).plus(shelves).plus(savedShelves).firstOrNull { it.id == id }) {
        null -> if (id == ROOT) CarNode(ROOT, "Monarth", folder = true) else if (of(id) != null || '/' in id) CarNode(id, id.substringAfter('/', "Monarth"), folder = true) else null
        else -> x
    }

    /** "album|ID", "saved-artist|ID" … as (kind, id, saved) */
    private fun of(id: String): Triple<String, String, Boolean>? {
        val k = id.substringBefore('|', ""); val x = id.substringAfter('|', "")
        val saved = k.startsWith("saved-"); val kind = k.removePrefix("saved-")
        return if (x.isEmpty() || kind !in setOf("album", "artist", "playlist")) null else Triple(kind, x, saved)
    }

    /** the songs a list is made of, in the order it shows them (null: it isn't a list of songs) */
    suspend fun songs(list: String): List<Item>? = when (list) {
        "quick" -> from.quick(); "enjoy" -> from.enjoy(); "recent" -> from.recent(); "favourites" -> from.favourites(); "saved-songs" -> from.savedSongs()
        else -> if (list.startsWith("search|")) from.search(list.drop(7)).filter { it.type == "Audio" }
        else of(list)?.let { (kind, id, saved) -> when (kind) { "album" -> from.albumSongs(id, saved); "artist" -> from.artistSongs(id, saved); else -> from.playlistSongs(id, saved) } }
    }?.distinctBy { it.id }

    suspend fun children(id: String, online: Boolean): List<CarNode>? = when (id) {
        ROOT -> root(online)
        "home" -> rows("quick", "Quick Play") + rows("enjoy", "You’ll Enjoy") + rows("recent", "Recently downloaded")
        "library" -> shelves
        "saved" -> savedShelves
        "playlists", "saved-playlists" -> from.playlists(id != "playlists").distinctBy { it.id }.map { tile(it, id != "playlists") }
        "albums", "saved-albums", "artists", "saved-artists" -> shelf(id, all(id))
        else -> if ('/' in id && id.substringBefore('/') in setOf("albums", "saved-albums", "artists", "saved-artists")) { val s = id.substringBefore('/'); all(s).filter { letter(it.title) == id.substringAfter('/') }.map { tile(it, s.startsWith("saved")) } }
        else songs(id)?.map { row(id, it, null) }
    }
    private suspend fun all(shelf: String): List<Item> { val s = shelf.startsWith("saved"); return (if (shelf.endsWith("albums")) from.albums(s) else from.artists(s)).distinctBy { it.id } }
    private fun shelf(id: String, l: List<Item>): List<CarNode> =
        if (l.size <= MANY) l.map { tile(it, id.startsWith("saved")) }
        else l.groupBy { letter(it.title) }.toSortedMap(compareBy({ it == "#" }, { it })).map { (k, x) -> CarNode("$id/$k", k, "${x.size}", folder = true, kind = if (id.endsWith("albums")) CarNode.Kind.albums else CarNode.Kind.artists, grid = true) }

    private suspend fun rows(list: String, title: String): List<CarNode> = (songs(list) ?: emptyList()).map { row(list, it, title) }
    fun row(list: String, it: Item, group: String?) = CarNode(song(list, it.id), it.title, it.artistLine, from.picture(it), group = group, kind = CarNode.Kind.song)
    fun tile(it: Item, saved: Boolean, group: String? = null): CarNode {
        val k = when (it.type) { "MusicAlbum" -> "album"; "MusicArtist" -> "artist"; else -> "playlist" }
        val line = when (k) { "album" -> it.artistLine; "playlist" -> it.childCount?.let { n -> if (n == 1) "1 song" else "$n songs" } ?: ""; else -> "" }
        return CarNode((if (saved) "saved-" else "") + "$k|${it.id}", it.title, line, from.picture(it), folder = true, group = group, kind = CarNode.Kind.valueOf(k))
    }
    /** a search's answer: songs first, as those are what is asked for most */
    suspend fun found(q: String): List<CarNode> {
        val l = from.search(q).distinctBy { it.id }
        return l.filter { it.type == "Audio" }.map { row("search|$q", it, "Songs") } + listOf("MusicArtist" to "Artists", "MusicAlbum" to "Albums", "Playlist" to "Playlists").flatMap { (t, g) -> l.filter { it.type == t }.map { tile(it, false, g) } }
    }
}
