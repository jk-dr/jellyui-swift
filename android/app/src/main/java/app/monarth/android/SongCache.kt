package app.monarth.android

import java.io.File

// STUB (owner: player).
object SongCache {
    class Stats(val count: Int, val bytes: Long)
    val enabled: Boolean get() = Settings.songCache
    /** saved on the phone (followed by screens: a snapshot state map) */
    fun isSaved(id: String): Boolean = false
    fun savedItems(): List<Item> = emptyList()
    fun cached(id: String): File? = null
    fun isBusy(id: String): Boolean = false
    fun remember(items: List<Item>) {}
    fun update(items: List<Item>, newPicture: Boolean = false) {}
    suspend fun repairMissing() {}
    /** save these songs for offline use (a playlist opened here) */
    fun keep(items: List<Item>) {}
    fun drop(id: String, unplayable: Boolean = false) {}
    fun stats(): Stats = Stats(0, 0)
    fun clear() {}
}
