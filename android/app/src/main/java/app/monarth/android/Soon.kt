package app.monarth.android

import androidx.compose.runtime.Composable

/** Stands in for a screen that isn't written yet. */
@Composable fun Soon(name: String) = Page { item { H2(name, first = true); Note("Not built yet") } }
