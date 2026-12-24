package app.monarth.android

import kotlinx.coroutines.flow.MutableSharedFlow

// STUB (owner: full screen).
object LyricsStore { suspend fun load(it: Item): Any? = null; suspend fun syncSaved() {} }
object LyricsChanged { val flow = MutableSharedFlow<String>(extraBufferCapacity = 32); fun post(id: String) { flow.tryEmit(id) } }
object LiveSocket { val connected: Boolean get() = false; fun start() {}; fun stop() {} }
