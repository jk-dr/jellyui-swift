package app.monarth.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A piece of an artist's songs, most played first (GET /YtSearch/Artist/{id}/TopSongs): the whole catalogue, not only the library's.
 *  `turn` says which ordering a piece belongs to, so that the next ones carry on in the same one. */
@Serializable
data class TopPiece(val items: List<Item> = emptyList(), val total: Int? = null, val more: Boolean? = null, val complete: Boolean? = null, val turn: JsonPrimitive? = null)

/** How far down an artist's top songs someone is. */
@Serializable
data class TopPlace(val artist: String, val at: Int = 0, val turn: String? = null, val more: Boolean = true) {
    private val path get() = "/YtSearch/Artist/$artist/TopSongs"
    private val query get() = mapOf("offset" to at, "limit" to STEP, "turn" to turn)

    /** what the first piece was last time, kept on the phone */
    fun saved(): TopPiece? = Api.saved<TopPiece>(path, query)

    /** (only the first piece is kept on the phone: the others' addresses are never the same again) */
    suspend fun ask(): TopPiece { val d = Api.request(path, query, quiet = true, keep = at == 0); return withContext(Dispatchers.Default) { decode<TopPiece>(d) } }

    /** counted on by what was asked for, not by what came: a piece can be shorter */
    fun after(p: TopPiece) = copy(at = at + STEP, more = p.more ?: false, turn = p.turn?.contentOrNull ?: turn)

    companion object { const val STEP = 30 }
}

/** An artist's top songs as their page shows them: the first ones, and more as the row is scrolled. */
class TopSongs(private val artist: String) {
    var songs by mutableStateOf<List<Item>>(emptyList()); private set
    var total by mutableIntStateOf(0); private set
    var complete by mutableStateOf(true); private set
    /** the server has answered, now or last time */
    var known by mutableStateOf(false); private set
    /** it couldn't: the library's own songs stand in */
    var failed by mutableStateOf(false); private set
    private var place by mutableStateOf(TopPlace(artist))
    private var fresh by mutableStateOf(false)
    private var busy = false

    val more: Boolean get() = fresh && place.more
    /** a queue started here carries on with the songs after these */
    val rest: QueueMore? get() = if (place.more && known) QueueMore(QueueSource.Artist(place)) else null
    /** "312+ songs" while the server is still counting */
    val count: String get() = if (total < 1) "" else if (total == 1 && complete) "1 song" else "%,d%s songs".format(total, if (complete) "" else "+")

    private fun take(p: TopPiece, from: List<Item> = songs) {
        songs = (from + p.items).distinctBy { it.id }
        total = p.total ?: songs.size; complete = p.complete ?: true; known = true
    }

    suspend fun open() {
        if (fresh || busy) return
        busy = true; failed = false
        try {
            val first = TopPlace(artist)
            if (!known) withContext(Dispatchers.IO) { first.saved() }?.let { take(it); place = first.after(it) }
            if (!Net.online) { songs = songs.filter { SongCache.isSaved(it.id) }; failed = songs.isEmpty(); return }
            val p = attempt { first.ask() }
            if (p == null) { failed = songs.isEmpty(); return }
            take(p, emptyList()); place = first.after(p); fresh = Net.online
        } finally { busy = false }
    }

    fun loadMore() {
        if (!more || busy) return
        busy = true
        App.main {
            try {
                while (place.more) {
                    val p = attempt { place.ask() } ?: break
                    val n = songs.size
                    place = place.after(p); take(p)
                    if (songs.size > n) break
                }
            } finally { busy = false }
        }
    }

    fun drop(id: String) { songs = songs.filter { it.id != id } }
    fun change(e: Item) { songs = songs.map { if (it.id == e.id) e.copy(playsText = it.playsText) else it } }

    companion object {
        /** "259M plays", and the artists after it when there are others than the one whose page it is */
        fun line(it: Item, artist: Item?): String {
            val names = it.artists ?: emptyList()
            val alone = names.isEmpty() || names.size == 1 && names[0].equals(artist?.title, true)
            return listOfNotNull(it.playsText, if (alone && it.playsText != null) null else it.artistLine).filter { x -> x.isNotEmpty() }.joinToString(" • ")
        }
    }
}
