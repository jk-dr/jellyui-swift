package app.monarth.android

import kotlinx.serialization.Serializable

private const val FIELDS = "AlbumArtist,RunTimeTicks,CanDelete"
private suspend fun songs(o: Map<String, Any?>): List<Item>? = attempt { Api.get<ItemsResult>("/Items", mapOf("userId" to Api.uid, "IncludeItemTypes" to "Audio", "Recursive" to true, "Fields" to FIELDS) + o) }?.items
private suspend fun random(n: Int): List<Item> = songs(mapOf("Limit" to n, "SortBy" to "Random")) ?: emptyList()

/** Where an endless queue gets its next songs from. Saved with the queue, so it still grows after the app was closed and opened again. */
@Serializable
sealed interface QueueSource {
    /** random songs, 100 at a time */
    @Serializable data object Random : QueueSource
    @Serializable data class RandomOf(val n: Int) : QueueSource
    /** You'll Enjoy, from the ranking kept on the phone; becomes EnjoyLeft once it has been asked */
    @Serializable data object Enjoy : QueueSource
    /** the ranked songs still to come */
    @Serializable data class EnjoyLeft(val ids: List<String>) : QueueSource
    /** Recently downloaded, from its start; becomes DownloadsFrom once it has been asked */
    @Serializable data object Downloads : QueueSource
    /** how far down the list we are */
    @Serializable data class DownloadsFrom(val at: Int) : QueueSource
    /** from this song or artist; how many it has given */
    @Serializable data class Radio(val seed: String, val served: Int) : QueueSource
    /** an artist's top songs, from this place on */
    @Serializable data class Artist(val place: TopPlace) : QueueSource
}

/** Gives a queue its next songs as it runs low. A Music row carries its own list on (You'll Enjoy down the server's ranking,
 *  Recently downloaded back through older songs), and only after its end random songs. With no connection, the songs saved on the
 *  phone in the same order. */
class QueueMore(var source: QueueSource) {
    companion object {
        /** You'll Enjoy after the songs already shown */
        fun enjoy(after: List<Item> = emptyList()): QueueMore {
            val have = after.map { Scores.norm(it.id) }.toSet()
            return QueueMore(QueueSource.EnjoyLeft(Prefs.strings("shortScoreIds").filter { it !in have }))
        }
        /** Recently downloaded, from song number `at` on */
        fun downloads(at: Int) = QueueMore(QueueSource.DownloadsFrom(at))
        fun randomly(n: Int) = QueueMore(QueueSource.RandomOf(n))
    }

    suspend fun next(): List<Item> {
        when (val s = source) {
            is QueueSource.Random -> return random(100)
            is QueueSource.RandomOf -> return random(s.n)
            is QueueSource.Radio -> {
                val got = Plugin.radio(s.seed, s.served, PlayerModel.queue.map { it.id })
                source = s.copy(served = s.served + got.size)
                return got
            }
            is QueueSource.Artist -> {
                // down the list, and then it is over (as an album is): no random songs after an artist's own
                if (!Net.online) return emptyList()
                var place = s.place
                val have = PlayerModel.queue.mapTo(HashSet()) { it.id }
                while (place.more) {
                    val got = attempt { place.ask() } ?: return emptyList()
                    place = place.after(got); source = QueueSource.Artist(place)
                    val new = got.items.filter { it.id !in have }
                    if (new.isNotEmpty()) return new
                }
                return emptyList()
            }
            is QueueSource.Enjoy, is QueueSource.EnjoyLeft -> {
                if (!Net.online) return Local.enjoyed(Int.MAX_VALUE)
                var ids = (s as? QueueSource.EnjoyLeft)?.ids ?: (enjoy(PlayerModel.queue).source as QueueSource.EnjoyLeft).ids
                while (ids.isNotEmpty()) {
                    val batch = ids.take(25)
                    val got = attempt { Api.items(mapOf("Ids" to batch.joinToString(","), "Fields" to FIELDS, "EnableUserData" to true)) } ?: return emptyList()
                    ids = ids.drop(batch.size)
                    source = QueueSource.EnjoyLeft(ids)
                    if (got.isNotEmpty()) return got.shuffled() // mixed like the row itself, 25 at a time so the best still come first
                }
            }
            is QueueSource.Downloads, is QueueSource.DownloadsFrom -> {
                if (!Net.online) return SongCache.savedItems()
                var at = (s as? QueueSource.DownloadsFrom)?.at ?: 0
                val have = PlayerModel.queue.map { it.id }.toSet()
                while (true) {
                    val r = songs(mapOf("SortBy" to "DateCreated", "SortOrder" to "Descending", "StartIndex" to at, "Limit" to 50)) ?: return emptyList()
                    at += r.size
                    source = QueueSource.DownloadsFrom(at)
                    if (r.isEmpty()) break
                    // (a page that is all in the queue already would leave it as it was)
                    if (r.any { it.id !in have }) return r
                }
            }
        }
        return random(50)
    }
}
