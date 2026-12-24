package app.monarth.android

import androidx.compose.runtime.Composable

// STUB (owner: music).
enum class ListKind { album, playlist, artist }
@Composable fun MusicScreen() = Soon("Music")
@Composable fun ListScreen(id: String, kind: ListKind) = Soon("List")
@Composable fun ArtistScreen(id: String) = Soon("Artist")
