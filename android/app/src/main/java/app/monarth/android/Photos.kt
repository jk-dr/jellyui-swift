package app.monarth.android

import androidx.compose.runtime.Composable

// STUB (owner: photos and books).
class PhotoFeed
class PhotoShow(val feed: PhotoFeed, val index: Int, val auto: Boolean = false)
@Composable fun OtherLibrary(id: String) = Soon("Library")
@Composable fun PhotoViewer(show: PhotoShow, close: () -> Unit) = Soon("Photo")
