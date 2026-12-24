package app.monarth.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.Serializable

// STUB (owner: player). The names and types here are what the other files use: keep them.

/** where a queue gets its next songs from; saved with the queue */
@Serializable
sealed interface QueueSource {
    @Serializable data object Random : QueueSource
    @Serializable data object Enjoy : QueueSource
    @Serializable data object Downloads : QueueSource
    @Serializable data class Radio(val seed: String, val served: Int) : QueueSource
}
class QueueMore(var source: QueueSource) { suspend fun next(): List<Item> = emptyList() }

object PlayerModel {
    var queue by mutableStateOf<List<Item>>(emptyList())
    var index by mutableIntStateOf(0)
    var isPlaying by mutableStateOf(false)
    var position by mutableStateOf(0.0)
    var duration by mutableStateOf(0.0)
    var showFull by mutableStateOf(false)
    /** the full screen covers everything: what is under it stops moving */
    var covered by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var stalled by mutableStateOf(false)
    var repeatMode by mutableStateOf("off")
    var shuffleOn by mutableStateOf(false)
    var seeks by mutableIntStateOf(0)
    var seekStarts by mutableIntStateOf(0)
    var smoothChange by mutableStateOf(true)
    val current: Item? get() = queue.getOrNull(index)
    val next: Item? get() = queue.getOrNull(index + 1)
    /** the exact place now, for the lyrics (not state) */
    val now: Double get() = position
    fun play(songs: List<Item>, at: Int = 0, more: QueueMore? = null, shuffle: Boolean = false) { queue = songs; index = at }
    fun shuffle(songs: List<Item>, more: QueueMore? = null) = play(songs.shuffled(), 0, more)
    fun shuffleQuick(first: List<Item>, rest: suspend () -> List<Item>, more: QueueMore? = null) = play(first, 0, more)
    fun toggleShuffle() {}
    fun shuffleUpcoming() {}
    fun cycleRepeat() {}
    fun moreQueue() {}
    fun jump(to: Int, auto: Boolean = false) { index = to }
    fun playNow(it: Item) = play(listOf(it))
    fun addToQueue(songs: List<Item>) { queue = queue + songs }
    fun playNext(song: Item) {}
    fun move(from: Int, to: Int) {}
    fun remove(at: Int) {}
    fun removeEverywhere(id: String) {}
    fun clearUpcoming() {}
    fun nextSong(auto: Boolean = false) {}
    fun previous() {}
    fun toggle() {}
    fun play() {}
    fun pause() {}
    fun seek(to: Double) {}
    fun stop() { queue = emptyList(); index = 0 }
    fun isOnline(it: Item): Boolean = it.isVirtual
    fun isNewToServer(id: String): Boolean = false
    /** the server's message that it filed an online song */
    fun serverSaved(raw: String) {}
    fun markDiscover(ids: List<String>) {}
    fun applyFresh(fresh: List<Item>, newPicture: Boolean = false) {}
    fun fixFileNames() {}
    fun restore() {}
    fun refreshLike(it: Item) {}
}

object Favs {
    val map = mutableStateMapOf<String, Boolean>()
    fun isFav(it: Item): Boolean = map[it.id] ?: it.isFavourite
    fun set(id: String, on: Boolean) { map[id] = on }
    fun toggle(it: Item) {}
}
