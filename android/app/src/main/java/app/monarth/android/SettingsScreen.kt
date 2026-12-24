package app.monarth.android

import androidx.compose.runtime.Composable

// STUB (owner: settings).
enum class SettingsPage(val title: String) { account("Account"), home("Home"), playback("Playback"), subtitles("Subtitles"), music("Music"), downloads("Downloads"), photos("Photos"), storage("Storage"), about("About") }
@Composable fun SettingsScreen() = Soon("Settings")
@Composable fun SettingsPageScreen(page: SettingsPage) = Soon(page.title)
