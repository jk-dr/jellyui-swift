package app.monarth.android

// STUB (owner: player).
object Scores {
    fun norm(id: String): String = id.replace("-", "").lowercase()
    fun refresh(force: Boolean = false) {}
    fun markSearched(id: String) {}
    fun markDirect(id: String) {}
    fun reportPlay(id: String, heard: Double, duration: Double) {}
    fun like(id: String, on: Boolean, sec: Double? = null) {}
    fun interest(id: String, up: Boolean) {}
    fun pick(win: String?, lose: List<String>) {}
}
object ScoreOutbox { val count: Int get() = 0; fun add(body: Map<String, Any?>) {}; fun flush() {} }
