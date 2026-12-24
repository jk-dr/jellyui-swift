package app.monarth.android

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.serialization.Serializable

// STUB (owner: photos and books).
@Serializable
data class SavedBook(val id: String, val title: String, val author: String? = null, /** epub, pdf, cbz */ val kind: String = "epub", /** how far through (0 to 1), and exactly where */ val place: Double = 0.0, val part: Int = 0,
                     val partPlace: Double = 0.0, val pages: Int? = null, val done: Boolean = false, val needsSync: Boolean = false, val opened: Long? = null)
object BookStore { val books = mutableStateMapOf<String, SavedBook>(); fun has(id: String) = id in books; val bytes: Long get() = 0; fun clear() {} }
@Composable fun BookScreen(id: String) = Soon("Book")
@Composable fun BookReader(saved: SavedBook, close: () -> Unit) = Soon("Reader")
