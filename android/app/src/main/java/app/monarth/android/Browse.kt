package app.monarth.android

import androidx.compose.runtime.Composable

// STUB (owner: films and shows).
@Composable fun LibraryListScreen(movies: Boolean) = Soon(if (movies) "Movies" else "TV Shows")
@Composable fun LiveScreen() = Soon("Live TV")
@Composable fun DiscoverScreen(kind: String) = Soon("Discover")
