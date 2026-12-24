package app.monarth.android

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// STUB (owner: settings).
/** The item being edited (its id): set it to open the editor over the app. */
object Editor { var target by mutableStateOf<String?>(null) }
@Composable fun EditScreen(id: String) {}
