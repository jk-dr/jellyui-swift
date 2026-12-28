package app.monarth.android

import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.relocation.bringIntoViewRequester
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings as SystemSettings
import android.text.format.Formatter
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val BITRATES = listOf(120_000_000 to "Auto (best)", 40_000_000 to "40 Mbps", 20_000_000 to "20 Mbps", 10_000_000 to "10 Mbps", 6_000_000 to "6 Mbps", 4_000_000 to "4 Mbps", 2_000_000 to "2 Mbps", 1_000_000 to "1 Mbps")
private val SEG = listOf("ask" to "Ask to skip", "auto" to "Skip automatically", "none" to "Do nothing")
private val LANGS = listOf("" to "Any", "eng" to "English", "spa" to "Español", "fre" to "Français", "ger" to "Deutsch", "ita" to "Italiano", "por" to "Português", "jpn" to "日本語", "chi" to "中文")

// MARK: - Pages

/** The pages of Settings: the first page lists them, each opens on its own. `tint`: the icon's tile. */
enum class SettingsPage(val title: String, val icon: ImageVector, val tint: Color) {
    account("Account", Ic.person, hex(0xB8606C)), home("Home", Ic.home, hex(0xC47A45)), playback("Playback", Ic.play, hex(0x4F6FC4)),
    subtitles("Subtitles", Ic.subtitlesFill, hex(0x6A58B8)), music("Music", Ic.music, hex(0xC4475F)), downloads("Downloads", Ic.arrowDown, hex(0x3F8F6B)),
    photos("Photos", Ic.photo, hex(0x3D8AA8)), storage("Storage", Ic.storage, hex(0x77777F)), about("About", Ic.info, hex(0x5A5A62)),
}

/** Every setting by name, for the search field: a hit opens the page it is on. */
internal class SettingHit(val label: String, val page: SettingsPage, val words: String = "") {
    companion object {
        val all = listOf(
            SettingHit("Password", SettingsPage.account, "change security"), SettingHit("Quick Connect", SettingsPage.account, "code sign in device tv"),
            SettingHit("Server", SettingsPage.account, "address connection"), SettingHit("Sign out", SettingsPage.account, "log out logout"),
            SettingHit("Continue Watching", SettingsPage.home, "row resume"), SettingHit("Libraries", SettingsPage.home, "row"), SettingHit("Genres", SettingsPage.home, "row"),
            SettingHit("Quality on Wi-Fi", SettingsPage.playback, "maximum bitrate mbps streaming"), SettingHit("Quality on mobile data", SettingsPage.playback, "maximum bitrate mbps cellular streaming"), SettingHit("Play next episode", SettingsPage.playback, "auto autoplay"),
            SettingHit("Skip back", SettingsPage.playback, "seconds rewind"), SettingHit("Skip forward", SettingsPage.playback, "seconds"),
            SettingHit("Intros", SettingsPage.playback, "skip segments"), SettingHit("Credits", SettingsPage.playback, "skip outro segments"),
            SettingHit("Recaps", SettingsPage.playback, "skip segments"), SettingHit("Previews", SettingsPage.playback, "skip segments"),
            SettingHit("Show subtitles", SettingsPage.subtitles, "mode captions forced"), SettingHit("Subtitle language", SettingsPage.subtitles, "captions"),
            SettingHit("Text size", SettingsPage.subtitles, "subtitles font"), SettingHit("Bold text", SettingsPage.subtitles, "subtitles font"),
            SettingHit("Dark background", SettingsPage.subtitles, "subtitles box"), SettingHit("Subtitle timing", SettingsPage.subtitles, "offset delay sync"),
            SettingHit("Show lyrics", SettingsPage.music, "hide cover"), SettingHit("Crossfade", SettingsPage.music, "mix blend beat gapless between songs"), SettingHit("Equaliser", SettingsPage.music, "equalizer eq bass treble bands sound"), SettingHit("Save played songs", SettingsPage.music, "offline cache"),
            SettingHit("Songs saved ahead", SettingsPage.music, "queue offline preload"), SettingHit("Save songs on Wi-Fi only", SettingsPage.music, "mobile data cellular"),
            SettingHit("Download quality", SettingsPage.downloads, "films episodes size"), SettingHit("Download on Wi-Fi only", SettingsPage.downloads, "mobile data cellular"),
            SettingHit("Slideshow", SettingsPage.photos, "delay seconds pictures"),
            SettingHit("Space for songs", SettingsPage.storage, "limit gb cache"), SettingHit("Clear saved songs", SettingsPage.storage, "delete free space"),
            SettingHit("Remove downloads", SettingsPage.storage, "delete films episodes free space"), SettingHit("Clear pictures and lyrics", SettingsPage.storage, "delete cache free space"),
            SettingHit("Version", SettingsPage.about), SettingHit("Debug log", SettingsPage.about, "share problem report"),
            SettingHit("Android settings", SettingsPage.about, "permissions mobile data notifications battery phone system"), SettingHit("Reset all settings", SettingsPage.about, "default restore"),
        )
        private fun split(t: String) = t.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        /** every word typed starts a word of the setting's name, its page or its other words */
        fun find(q: String): List<SettingHit> {
            val want = split(q)
            if (want.isEmpty()) return emptyList()
            return all.filter { h -> val have = split("${h.label} ${h.page.title} ${h.words}"); want.all { w -> have.any { it.startsWith(w) } } }
        }
    }
}

// MARK: - Controls

private val CARD = hex(0x161618)
/** the switches' colour when on: the app's pink is too pale for a white knob to show on it */
private val SWITCH = hex(0xE07F8B)

/** The page's name, large. */
@Composable
internal fun SettingsTitle(text: String) = Txt(text, q(36, Pink, shadow = Shadow(Color.Black, Offset(0f, 2f), 8f)), Modifier.padding(start = 28.dp, end = 28.dp, top = 40.dp).fillMaxWidth().semantics { heading() }.heavy(1.1f), 1)

/** The coloured square with a symbol before a page's name. */
@Composable
private fun PageIcon(p: SettingsPage) = Box(Modifier.size(30.dp).background(Brush.verticalGradient(listOf(androidx.compose.ui.graphics.lerp(p.tint, Color.White, 0.16f), p.tint)), RoundedCornerShape(8.dp)), Alignment.Center) { Sym(p.icon, 19) }

internal class Rows { val all = mutableListOf<@Composable () -> Unit>(); fun row(f: @Composable () -> Unit) { all += f } }

/** A group of rows in one card with thin lines between them, a small heading over it and a note under it. `inset`: where the lines
 *  start (past the icons on the first page). */
@Composable
internal fun SGroup(title: String? = null, note: String? = null, inset: Dp = 16.dp, content: Rows.() -> Unit) = Column(Modifier.padding(bottom = 28.dp), Arrangement.spacedBy(8.dp)) {
    if (title != null) Txt(title, q(14, DimText), Modifier.padding(start = 16.dp).semantics { heading() })
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(CARD).animateContentSize(tween(200))) {
        Rows().apply(content).all.forEachIndexed { i, r -> if (i > 0) Box(Modifier.padding(start = inset).fillMaxWidth().height(0.5.dp).background(Color.White.copy(alpha = 0.08f))); r() }
    }
    if (note != null) Txt(note, q(13, DimText).copy(lineHeight = 18.sp), Modifier.padding(horizontal = 16.dp))
}

/** A row that is pressed: it lights up under the finger. `name` and `state` are what a screen reader says. */
internal fun Modifier.rowTap(enabled: Boolean = true, name: String? = null, state: String? = null, action: () -> Unit): Modifier = composed {
    val src = remember { MutableInteractionSource() }
    val down by src.collectIsPressedAsState()
    drawBehind { if (down) drawRect(Color.White.copy(alpha = 0.08f)) }.clickable(src, null, enabled, role = Role.Button, onClick = action)
        .semantics { if (name != null) contentDescription = name; if (state != null) stateDescription = state }
}

@Composable
internal fun SRow(label: String, modifier: Modifier = Modifier, control: @Composable () -> Unit) =
    Row(modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Txt(label, q(16, INK), Modifier.weight(1f)); control() }

@Composable internal fun Chevron() = Sym(Ic.chevronRight, 22, hex(0x5A5A60))

/** iPhone's switch: a white knob sliding in a capsule. */
@Composable
internal fun Knob(on: Boolean) {
    val t = animateFloatAsState(if (on) 1f else 0f, spring(0.86f, 700f), label = "switch")
    Canvas(Modifier.size(51.dp, 31.dp)) {
        val x = t.value.coerceIn(0f, 1f); val r = size.height / 2; val gap = 2.dp.toPx()
        drawRoundRect(androidx.compose.ui.graphics.lerp(hex(0x39393D), SWITCH, x), cornerRadius = CornerRadius(r))
        drawCircle(Color.Black.copy(alpha = 0.18f), r - gap, Offset(r + (size.width - 2 * r) * x, r + 1.dp.toPx()))
        drawCircle(Color.White, r - gap, Offset(r + (size.width - 2 * r) * x, r))
    }
}

@Composable
internal fun ToggleRow(label: String, value: Boolean, set: (Boolean) -> Unit) = SRow(label, Modifier.toggleable(value, remember { MutableInteractionSource() }, null, role = Role.Switch, onValueChange = set)) { Knob(value) }

/** One choice out of several: the row shows the one picked, the whole row opens the menu. */
/** `follows`: what the first choice comes to, where that one means "as set elsewhere": shown in grey */
@Composable
internal fun <T> SelectRow(label: String, options: List<Pair<T, String>>, value: T, follows: String? = null, set: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val own = follows == null || value != options[0].first; val ink = if (own) Pink else DimText
    val cur = if (own) options.firstOrNull { it.first == value }?.second ?: options[0].second else follows.orEmpty()
    SRow(label, Modifier.rowTap(name = label, state = cur) { open = true }) {
        Box {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) { Txt(cur, q(15, ink), lines = 1); Sym(Ic.unfold, 16, ink.copy(alpha = 0.7f)) }
            Menu(open, { open = false }) { for ((v, l) in options) MenuItem(l, checked = v == value) { open = false; set(v) } }
        }
    }
}

@Composable
internal fun StepperRow(label: String, value: Double, range: ClosedFloatingPointRange<Double>, step: Double, text: (Double) -> String, set: (Double) -> Unit) {
    val h = LocalHapticFeedback.current
    fun move(by: Double) { h.performHapticFeedback(HapticFeedbackType.SegmentTick); set((((value + by) * 100).roundToInt() / 100.0).coerceIn(range)) }
    SRow(label) {
        Row(Modifier.background(Color.White.copy(alpha = 0.07f), CircleShape), verticalAlignment = Alignment.CenterVertically) {
            StepBtn(Ic.minus, "$label, less", value > range.start) { move(-step) }
            Txt(text(value), q(15, Pink, TextAlign.Center).copy(fontFeatureSettings = "tnum"), Modifier.widthIn(min = 64.dp).semantics { contentDescription = "$label, ${text(value)}" }, 1)
            StepBtn(Ic.plus, "$label, more", value < range.endInclusive) { move(step) }
        }
    }
}
@Composable
private fun StepperRow(label: String, value: Int, range: IntRange, step: Int, text: (Int) -> String, set: (Int) -> Unit) =
    StepperRow(label, value.toDouble(), range.first.toDouble()..range.last.toDouble(), step.toDouble(), { text(it.toInt()) }) { set(it.toInt()) }
@Composable
private fun StepBtn(icon: ImageVector, name: String, on: Boolean, action: () -> Unit) =
    Box(Modifier.tap(on, action = action).semantics { contentDescription = name }.size(44.dp, 36.dp), Alignment.Center) { Sym(icon, 18, INK.copy(alpha = if (on) 1f else 0.25f)) }

/** A row that does something: coloured words, no arrow. */
@Composable
internal fun ActRow(label: String, danger: Boolean = false, disabled: Boolean = false, action: () -> Unit) =
    Box(Modifier.rowTap(!disabled, action = action).fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp).alpha(if (disabled) 0.4f else 1f), Alignment.CenterStart) { Txt(label, q(16, if (danger) Danger else Pink)) }

@Composable
internal fun InfoRow(label: String, value: String) = SRow(label, Modifier.semantics(mergeDescendants = true) {}) { SelectionContainer(Modifier.widthIn(max = 230.dp)) { Txt(value, q(15, DimText, TextAlign.End)) } }

/** the row of the page open beside the list, where both fit */
@Composable private fun Modifier.beside(p: SettingsPage): Modifier = if (Insets.rail && (Nav.paths.getValue(RootTab.settings).lastOrNull() ?: Route.SettingsPage(SettingsPage.account)) == Route.SettingsPage(p)) background(Color.White.copy(alpha = 0.07f)) else this

/** A row that opens another page of Settings. */
@Composable
private fun LinkRow(page: SettingsPage, label: String? = null, value: String? = null, icon: Boolean = true) =
    Row(Modifier.rowTap(name = label ?: page.title, state = value) { Nav.settings(page) }.beside(page).fillMaxWidth().heightIn(min = 54.dp).padding(start = 16.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon) { PageIcon(page); Spacer(Modifier.size(14.dp)) }
        Txt(label ?: page.title, q(16, INK), Modifier.weight(1f))
        if (value != null) Txt(value, q(15, DimText), Modifier.padding(start = 8.dp), 1)
        Spacer(Modifier.size(8.dp)); Chevron()
    }

private fun size(b: Long): String = if (b <= 0) "None" else Formatter.formatFileSize(App.ctx, b)
private val videoBytes: Long get() = VideoDownloads.all.filter { it.done }.sumOf { it.bytes }
internal val admin: Boolean get() = Prefs.bool("admin")

// MARK: - The first page

@Composable
fun SettingsScreen() {
    var q by rememberSaveable { mutableStateOf("") }
    var songs by remember { mutableLongStateOf(0L) }
    val seen = !LocalStill.current
    LaunchedEffect(seen) { if (seen) songs = SongCache.stats().bytes }
    // scrolling puts the keyboard away
    val focus = LocalFocusManager.current
    val conn = remember(focus) { object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset { if (source == NestedScrollSource.UserInput && abs(available.y) > 2f) focus.clearFocus(); return Offset.Zero }
    } }
    Box(Modifier.nestedScroll(conn)) { Page {
        item(key = "title") { Box(Modifier.limited()) { SettingsTitle("Settings") } }
        item(key = "search") { Box(Modifier.limited().padding(horizontal = 20.dp).padding(top = 14.dp, bottom = 22.dp)) { SearchBox(q) { q = it } } }
        item(key = "body") { Column(Modifier.limited().padding(horizontal = 20.dp)) { if (q.isBlank()) Pages(songs) else Results(q) } }
    } }
}

@Composable
private fun SearchBox(q: String, set: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    val fm = LocalFocusManager.current
    Row(Modifier.fillMaxWidth().height(44.dp).background(CARD, CircleShape).clickable(null, null) { focus.requestFocus() }.padding(start = 16.dp, end = 4.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Sym(Ic.search, 20, DimText)
        BasicTextField(q, set, Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = "Search settings" }, singleLine = true, textStyle = q(16, INK), cursorBrush = SolidColor(Pink),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { fm.clearFocus() },
            decorationBox = { inner -> Box(contentAlignment = Alignment.CenterStart) { if (q.isEmpty()) Txt("Search settings", q(16, DimText), lines = 1); inner() } })
        if (q.isNotEmpty()) Box(Modifier.tap { set("") }.semantics { contentDescription = "Clear" }.size(40.dp), Alignment.Center) { Sym(Ic.xCircleFill, 19, DimText) }
    }
}

@Composable
private fun Results(q: String) {
    val hits = remember(q) { SettingHit.find(q) }
    if (hits.isEmpty()) Txt("No setting called “$q”", q(16, DimText, TextAlign.Center), Modifier.fillMaxWidth().padding(top = 30.dp))
    else SGroup(inset = 60.dp) { for (h in hits) row { LinkRow(h.page, h.label, if (h.page.title == h.label) null else h.page.title) } }
}

@Composable
private fun Pages(songs: Long) {
    val name = Session.userName
    // who is signed in: opens the account page
    SGroup { row {
        Row(Modifier.rowTap(name = "Account", state = name) { Nav.settings(SettingsPage.account) }.beside(SettingsPage.account).fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 16.dp, bottom = 16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Avatar(name, 56.dp)
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                Txt(name, q(20, hex(0xF2F2F2)), Modifier.heavy(0.4f), 1)
                Txt((if (admin) "Administrator" else "Member") + if (Net.online) "" else " · Offline", q(14, DimText))
            }
            Chevron()
        }
    } }
    SGroup(inset = 60.dp) {
        row { LinkRow(SettingsPage.home) }
        row { LinkRow(SettingsPage.playback, value = if (Settings.maxBitrate == BITRATES[0].first) null else BITRATES.firstOrNull { it.first == Settings.maxBitrate }?.second) }
        row { LinkRow(SettingsPage.subtitles, value = if (Settings.subMode == "none") "Off" else null) }
        row { LinkRow(SettingsPage.music, value = if (Settings.lyricsHidden) "Lyrics off" else null) }
        row { LinkRow(SettingsPage.photos) }
    }
    SGroup(inset = 60.dp) { row { LinkRow(SettingsPage.downloads) }; row { LinkRow(SettingsPage.storage, value = size(songs + videoBytes)) } }
    if (admin) SGroup(inset = 60.dp) { row {
        val here = Insets.rail && Nav.paths.getValue(RootTab.settings).firstOrNull() is Route.Server
        PageRow("Server", icon = Ic.server, tint = hex(0x8A5AB0), modifier = if (here) Modifier.background(Color.White.copy(alpha = 0.07f)) else Modifier) { Nav.beside(Route.Server(ServerPage.home)) }
    } }
    SGroup(inset = 60.dp) { row { LinkRow(SettingsPage.about) } }
}

@Composable
internal fun Avatar(name: String, side: Dp) = Box(Modifier.size(side).background(Pink, CircleShape).clearAndSetSemantics {}, Alignment.Center) { Txt(name.take(1).uppercase(), q(side.value * 0.43f, Bg)) }

// MARK: - The other pages

@Composable
fun SettingsPageScreen(page: SettingsPage) = Page {
    item(key = "title") { Box(Modifier.limited()) { SettingsTitle(page.title) } }
    item(key = "body") {
        Column(Modifier.limited().padding(horizontal = 20.dp).padding(top = 18.dp)) {
            when (page) {
                SettingsPage.account -> AccountPage(); SettingsPage.home -> HomePage(); SettingsPage.playback -> PlaybackPage(); SettingsPage.subtitles -> SubtitlesPage(); SettingsPage.music -> MusicPage()
                SettingsPage.downloads -> DownloadsPage(); SettingsPage.photos -> PhotosPage(); SettingsPage.storage -> StoragePage(); SettingsPage.about -> AboutPage()
            }
        }
    }
}

@Composable
private fun HomePage() = SGroup("Show on Home", "Rows that are off are only hidden. Nothing is removed.") {
    row { ToggleRow("Continue Watching", Settings.homeContinue) { Settings.homeContinue = it } }
    row { ToggleRow("Libraries", Settings.homeLibraries) { Settings.homeLibraries = it } }
    row { ToggleRow("Genres", Settings.homeGenres) { Settings.homeGenres = it } }
}

@Composable
private fun PlaybackPage() {
    SGroup("Films and episodes", "A film that starts on Wi-Fi drops to the mobile data quality if the Wi-Fi goes. 4 Mbps is about 1.8 GB an hour.") {
        row { SelectRow("Quality on Wi-Fi", BITRATES, Settings.maxBitrate) { Settings.maxBitrate = it } }
        row { SelectRow("Quality on mobile data", BITRATES, Settings.dataBitrate) { Settings.dataBitrate = it } }
        row { ToggleRow("Play next episode", Settings.autoNext) { Settings.autoNext = it } }
    }
    SGroup("Skip buttons") {
        row { StepperRow("Skip back", Settings.skipBack, 5..60, 5, { "$it s" }) { Settings.skipBack = it } }
        row { StepperRow("Skip forward", Settings.skipFwd, 5..120, 5, { "$it s" }) { Settings.skipFwd = it } }
    }
    SGroup("When one starts", "Works when the server knows where these parts are.") {
        row { SelectRow("Intros", SEG, Settings.segIntro) { Settings.segIntro = it } }
        row { SelectRow("Credits", SEG, Settings.segOutro) { Settings.segOutro = it } }
        row { SelectRow("Recaps", SEG, Settings.segRecap) { Settings.segRecap = it } }
        row { SelectRow("Previews", SEG, Settings.segPreview) { Settings.segPreview = it } }
    }
}

private val SUB_MODES = listOf("default" to "Default", "smart" to "Smart", "forced" to "Only forced", "always" to "Always", "none" to "Never")

@Composable
private fun SubtitlesPage() {
    // how they will look, as the player draws them
    val box = Settings.subBackground
    Box(Modifier.padding(bottom = 28.dp).fillMaxWidth().height(170.dp).clip(RoundedCornerShape(20.dp)).background(Brush.verticalGradient(listOf(hex(0x4A5A78), hex(0x7A5A5E), hex(0x2A2026)))).clearAndSetSemantics {}, Alignment.BottomCenter) {
        Txt("This is how subtitles look", TextStyle(Color.White, Settings.subSize.sp, if (Settings.subBold) FontWeight.ExtraBold else FontWeight.SemiBold, textAlign = TextAlign.Center, lineHeight = (Settings.subSize * 1.2f).sp,
            shadow = if (box) null else Shadow(Color.Black.copy(alpha = 0.95f), Offset(0f, 2f), 10f)),
            Modifier.padding(horizontal = 12.dp).padding(bottom = 18.dp).background(if (box) Color.Black.copy(alpha = 0.7f) else Color.Transparent, RoundedCornerShape(6.dp)).padding(horizontal = if (box) 10.dp else 0.dp, vertical = if (box) 3.dp else 0.dp))
    }
    SGroup("Look") {
        row { StepperRow("Text size", Settings.subSize, 12..40, 2, { "$it" }) { Settings.subSize = it } }
        row { ToggleRow("Bold text", Settings.subBold) { Settings.subBold = it } }
        row { ToggleRow("Dark background", Settings.subBackground) { Settings.subBackground = it } }
    }
    SGroup("When to show them", when (Settings.subMode) {
        "smart" -> "Shown when the audio isn't in the subtitle language. Pick a language for this to work."
        "forced" -> "Only the lines the film itself needs, such as a scene in another language."
        "always" -> "Shown whenever the file has them."
        "none" -> "Not shown unless you turn them on in the player."
        else -> "Follows what the file says to show."
    }) {
        row { SelectRow("Show subtitles", SUB_MODES, Settings.subMode) { Settings.subMode = it } }
        row { SelectRow("Language", LANGS, Settings.subLang) { Settings.subLang = it } }
    }
    SGroup("Timing", "For subtitles that are out of step with the sound.") {
        row { StepperRow("Subtitle timing", Settings.subOffset, -10.0..10.0, 0.5, { if (it == 0.0) "On time" else String.format(Locale.US, "%.1f s %s", abs(it), if (it > 0) "later" else "earlier") }) { Settings.subOffset = it } }
    }
}

@Composable
private fun MusicPage() {
    SGroup("Full screen player", "Off shows the cover instead, for every song.") { row { ToggleRow("Show lyrics", !Settings.lyricsHidden) { Settings.lyricsHidden = !it } } }
    SGroup("Between songs", if (Mixes.supported) "Songs run into one another, on the beat where they fit. Albums played in order stay as they are." else "Your server can't join songs yet.") {
        row { ToggleRow("Crossfade", Settings.crossfade) { Settings.crossfade = it; Together.djChanged(); PlayerModel.needPrep() } }
    }
    MixesKept()
    val here = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }; var size by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val below = with(androidx.compose.ui.platform.LocalDensity.current) { 170.dp.toPx() } // (the bars at the bottom)
    LaunchedEffect(SongEq.global) {
        // a song's own equaliser leads here
        if (System.currentTimeMillis() - SongEq.global < 3000) { delay(600); here.bringIntoView(androidx.compose.ui.geometry.Rect(0f, 0f, size.width.toFloat(), size.height + below)) }
    }
    Box(Modifier.bringIntoViewRequester(here).onSizeChanged { size = it }) { SGroup("Sound", "A song can have its own: open it in full screen, then ⋮ and Equaliser.") {
        row { ToggleRow("Equaliser", Settings.eqOn) { Settings.eqOn = it; PlayerModel.equalise() } }
        if (Settings.eqOn) eqRows(Settings.eqBands, null) { Settings.eqBands = it; PlayerModel.equalise() }
    } }
    SGroup("Saved songs", "Songs you play are kept on this phone, so they play offline and use no data the next time.") {
        row { ToggleRow("Save played songs", Settings.songCache) { Settings.songCache = it } }
        if (Settings.songCache) {
            row { StepperRow("Save ahead", Settings.songAhead, 0..6, 1, { if (it == 0) "Off" else if (it == 1) "1 song" else "$it songs" }) { Settings.songAhead = it } }
            row { ToggleRow("Wi-Fi only", Settings.songCacheWifi) { Settings.songCacheWifi = it } }
        }
    }
    SGroup { row { LinkRow(SettingsPage.storage, "Space used by songs", icon = false) } }
}

/** How many joins between songs are kept in all: the last few on this phone, the rest on the server (for everybody, so only administrators
 *  can change it). 0: as many as fit there. */
@Composable
private fun MixesKept() {
    var now by remember { mutableStateOf<Mixes.Keep?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { now = Mixes.kept() }
    val k = now?.takeIf { it.canSet } ?: return
    val total = k.keep?.let { it + Mixes.HERE } ?: 0
    val fit = listOf(25, 50, 100, 250, 500, 1000).filter { it - Mixes.HERE in k.min..k.max }
    val all = if (total > 0 && total !in fit) (fit + total).sorted() else fit
    fun set(n: Int) { App.main { val r = Mixes.keep(if (n > 0) n - Mixes.HERE else null); if (r != null) now = r; failed = r == null } }
    val where = if (total > 0) "The last ${Mixes.HERE} stay on this phone and ${total - Mixes.HERE} on your server." else "The last ${Mixes.HERE} stay on this phone, the rest on your server while there is room."
    SGroup(null, if (failed) "That couldn't be changed. Try again." else "$where The server has ${k.stored} now. This is for everyone who uses it.") {
        row { SelectRow("Mixes kept", listOf(0 to "No limit") + all.map { it to "$it" }, total) { n ->
            if (n > 0 && k.stored > n - Mixes.HERE) Confirm.ask(ConfirmRequest("Keep only $n mixes?", "About ${k.stored - (n - Mixes.HERE)} of the oldest are removed from the server, for everyone. They are made again when they are needed.", "Remove") { set(n) })
            else if (n != total) set(n)
        } }
    }
}

@Composable
private fun DownloadsPage() {
    SGroup("Films and episodes", "A lower quality makes smaller files. It applies to new downloads.") {
        row { SelectRow("Quality", DL_QUALITIES, Settings.dlBitrate) { Settings.dlBitrate = it } }
        row { ToggleRow("Wi-Fi only", Settings.dlWifiOnly) { Settings.dlWifiOnly = it } }
    }
    SGroup {
        row { ActRow("Open downloads") { Nav.root(Lib.downloads) } }
        row { LinkRow(SettingsPage.storage, "Space used", size(videoBytes), false) }
    }
}

@Composable
private fun PhotosPage() = SGroup("Slideshow") { row { StepperRow("Time per photo", Settings.slideDelay, 2..60, 1, { "$it s" }) { Settings.slideDelay = it } } }

private val LIMITS = listOf(512 to "500 MB", 1024 to "1 GB", 2048 to "2 GB", 5120 to "5 GB", 10240 to "10 GB", 20480 to "20 GB", 51200 to "50 GB")
/** where the lyrics are kept (LyricsCore's folder) */
private val lyricsDir get() = File(App.ctx.cacheDir, "Lyrics")
private class Part(val name: String, val detail: String?, val bytes: Long, val color: Color)

@Composable
private fun StoragePage() {
    var songs by remember { mutableStateOf(SongCache.stats()) }
    var pics by remember { mutableLongStateOf(0L) }
    var words by remember { mutableLongStateOf(0L) }
    var free by remember { mutableLongStateOf(0L) }
    val scope = rememberCoroutineScope()
    /** thousands of small files: counted off the main thread */
    suspend fun measure() {
        songs = SongCache.stats()
        val r = withContext(Dispatchers.IO) { Triple(Disk.size(Disk.pics), Disk.size(lyricsDir), App.ctx.filesDir.usableSpace) }
        pics = r.first; words = r.second; free = r.third
    }
    LaunchedEffect(Unit) { measure() }
    val films = VideoDownloads.all.count { it.done }
    val parts = listOf(Part("Songs", if (songs.count == 0) null else "${songs.count}", songs.bytes, SettingsPage.music.tint), Part("Films and episodes", if (films == 0) null else "$films", videoBytes, SettingsPage.downloads.tint),
        Part("Pictures", null, pics, SettingsPage.photos.tint), Part("Lyrics", null, words, SettingsPage.subtitles.tint))
    val total = parts.sumOf { it.bytes }

    Column(Modifier.padding(bottom = 28.dp).fillMaxWidth().background(CARD, RoundedCornerShape(20.dp)).padding(16.dp), Arrangement.spacedBy(14.dp)) {
        Row {
            Txt(size(total), q(26, hex(0xF2F2F2)), Modifier.alignByBaseline().weight(1f).heavy(0.6f), 1)
            Txt(size(free) + " free", q(14, DimText), Modifier.alignByBaseline())
        }
        val wide = parts.map { animateFloatAsState(it.bytes.toFloat(), tween(250), label = it.name) }
        Canvas(Modifier.fillMaxWidth().height(14.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.07f))) {
            val shown = parts.indices.filter { wide[it].value > 0f }
            if (shown.isEmpty()) return@Canvas
            val gap = 2.dp.toPx(); val room = size.width - (shown.size - 1) * gap
            val all = shown.sumOf { wide[it].value.toDouble() }.toFloat()
            // (every part at least 4 wide, so a small one is still seen)
            val raw = shown.map { maxOf(4.dp.toPx(), room * wide[it].value / all) }
            val k = room / maxOf(room, raw.sum())
            var x = 0f
            shown.forEachIndexed { i, p -> drawRect(parts[p].color, Offset(x, 0f), Size(raw[i] * k, size.height)); x += raw[i] * k + gap }
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (p in parts) Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(p.color, CircleShape)); Txt(p.name, q(15, INK)); if (p.detail != null) Txt(p.detail, q(13, DimText))
                Spacer(Modifier.weight(1f)); Txt(size(p.bytes), q(15, DimText))
            }
        }
    }
    SGroup("Limit", "When it is full, the songs you haven't played for the longest go first.") { row { SelectRow("Space for songs", LIMITS, Settings.songCacheMb) { Settings.songCacheMb = it } } }
    SGroup("Free up space", "This only removes copies on this phone. Everything stays on your server.") {
        row { ActRow("Clear saved songs", true, songs.count == 0) { Confirm.ask(ConfirmRequest("Clear the saved songs?", "They won't play offline until you play them again.", "Clear") { SongCache.clear(); scope.launch { measure() } }) } }
        row { ActRow("Remove all downloads", true, VideoDownloads.all.isEmpty()) { Confirm.ask(ConfirmRequest("Remove all downloads?", "The films and episodes saved on this phone are deleted. They stay on your server.", "Remove") { for (e in VideoDownloads.all) VideoDownloads.remove(e.id); scope.launch { measure() } }) } }
        row { ActRow("Clear pictures and lyrics", true, pics + words == 0L) { Confirm.ask(ConfirmRequest("Clear pictures and lyrics?", "They load again as you need them, so they won't show offline until then.", "Clear") { withContext(Dispatchers.IO) { Disk.empty(Disk.pics); Disk.empty(lyricsDir) }; scope.launch { measure() } }) } }
    }
}

@Composable
private fun AccountPage() {
    var pwOpen by remember { mutableStateOf(false) }
    var qcOpen by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var serverName by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { attempt { Api.probe(Session.server) }?.let { serverName = it } }

    Column(Modifier.fillMaxWidth().padding(bottom = 28.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
        Avatar(Session.userName, 84.dp)
        Txt(Session.userName, q(24, hex(0xF2F2F2)), Modifier.heavy(0.5f), 1)
        Txt(if (admin) "Administrator" else "Member", q(15, DimText))
    }
    SGroup("Server") {
        if (serverName.isNotEmpty()) row { InfoRow("Name", serverName) }
        row { InfoRow("Address", Session.server) }
        row { InfoRow("Status", if (Net.online) "Connected" else "Offline") }
    }
    SGroup("Sign in", message.ifEmpty { "Quick Connect signs in another device, such as a TV, with the code it shows." }) {
        row { ActRow("Change password", disabled = !Net.online) { pwOpen = true } }
        row { ActRow("Quick Connect", disabled = !Net.online) { qcOpen = true } }
    }
    SGroup { row { ActRow("Sign out", true) { Confirm.ask(ConfirmRequest("Sign out?", "", "Sign out") { signOut() }) } } }

    if (pwOpen) PasswordSheet({ pwOpen = false }) { pwOpen = false; message = "Password changed." }
    if (qcOpen) QuickConnect({ qcOpen = false }) { c ->
        qcOpen = false
        if (c.isNotEmpty()) scope.launch {
            message = try { Api.request("/QuickConnect/Authorize", mapOf("code" to c, "userId" to Api.uid), "POST", quiet = true); "Device signed in." } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (e is ApiError && e.status == 404) "That code was not found or has expired." else why(e)
            }
        }
    }
}

private suspend fun signOut() {
    PlayerModel.stop()
    // what the last account showed must not show for the next one
    Mem.clear(); Favs.map.clear(); Notes.clear()
    // (a server that is away doesn't hold the sign-out up)
    withTimeoutOrNull(4000) { attempt { Api.request("/Sessions/Logout", method = "POST", quiet = true) } }
    withContext(Dispatchers.IO) { Disk.answers.listFiles { f -> f.name.startsWith("mem-") }?.forEach { it.delete() } }
    Mem.clear()
    Session.signOut()
    delay(400) // (once this has faded away) the next person starts at Home, not on this page
    Nav.paths.values.forEach { it.clear() }; Nav.other = null; Nav.tab = RootTab.home
}

/** The code another device shows, typed here to sign it in. */
@Composable
private fun QuickConnect(close: () -> Unit, done: (String) -> Unit) {
    var code by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    AlertDialog(close, containerColor = hex(0x1D1D20), shape = RoundedCornerShape(28.dp), title = { Txt("Quick Connect", q(20, Pink)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { Txt("Enter the code shown on the other device.", q(15, MidText)); Field("Code", code, { code = it }, null, KeyboardType.Number, ImeAction.Done, Modifier.focusRequester(focus)) { done(code.trim()) } }
            LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        },
        dismissButton = { TextButton(close) { Txt("Cancel", q(16, MidText)) } }, confirmButton = { TextButton({ done(code.trim()) }) { Txt("Sign it in", q(16, Pink)) } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PasswordSheet(close: () -> Unit, done: () -> Unit) {
    var cur by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val second = remember { FocusRequester() }; val third = remember { FocusRequester() }
    fun leave(then: () -> Unit) { scope.launch { state.hide() }.invokeOnCompletion { then() } }
    fun save() { if (!busy) scope.launch {
        if (next.isEmpty()) { err = "Enter a new password"; return@launch }
        if (next != again) { err = "The new passwords do not match"; return@launch }
        busy = true; err = ""
        try { Api.request("/Users/${Api.uid}/Password", method = "POST", body = mapOf("CurrentPw" to cur, "NewPw" to next), quiet = true); leave(done) } catch (e: Exception) {
            if (e is CancellationException) throw e
            err = if (e is ApiError && e.status in listOf(400, 401, 403)) "The current password is wrong" else why(e)
        }
        busy = false
    } }
    ModalBottomSheet(close, sheetState = state, containerColor = hex(0x121214), dragHandle = null, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        Column(Modifier.padding(20.dp).navigationBarsPadding().imePadding(), Arrangement.spacedBy(10.dp)) {
            Txt("Change password", q(20, Pink), Modifier.padding(bottom = 4.dp))
            Field("Current password", cur, { cur = it }, null, KeyboardType.Password, ImeAction.Next, secret = true, type = ContentType.Password) { second.requestFocus() }
            Field("New password", next, { next = it }, null, KeyboardType.Password, ImeAction.Next, Modifier.focusRequester(second), true, ContentType.NewPassword) { third.requestFocus() }
            Field("Repeat new password", again, { again = it }, null, KeyboardType.Password, ImeAction.Done, Modifier.focusRequester(third), true, ContentType.NewPassword) { save() }
            if (err.isNotEmpty()) Txt(err, q(14, Danger))
            Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(10.dp)) {
                Btn("Cancel", Modifier.weight(1f)) { leave(close) }
                Btn(if (busy) "Saving…" else "Save", Modifier.weight(1f), kind = BtnKind.primary, disabled = busy) { save() }
            }
        }
    }
}

@Composable
private fun AboutPage() {
    var done by remember { mutableStateOf("") }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().padding(bottom = 28.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
        Image(painterResource(R.drawable.logo), null, Modifier.size(72.dp))
        Txt("Monarth", q(24, hex(0xF2F2F2)), Modifier.heavy(0.5f))
        Txt("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", q(15, DimText))
    }
    SGroup("Help", "Share the debug log to get a problem looked at.") {
        row { ActRow("Share debug log") { scope.launch {
            val f = withContext(Dispatchers.IO) { DebugLog.flush(); File(File(ctx.cacheDir, "share").apply { mkdirs() }, "monarth-log.txt").apply { writeText(DebugLog.text()) } }
            shareFile(ctx, f, "text/plain", "Monarth debug log")
        } } }
        row { ActRow("Clear debug log") { DebugLog.clear(); done = "Debug log cleared." } }
    }
    SGroup(note = done.ifEmpty { "Android settings has Monarth's notification, mobile data and battery permissions." }) {
        row { ActRow("Open Android settings") { runCatching { ctx.startActivity(Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } } }
        row { ActRow("Reset all settings", true) { Confirm.ask(ConfirmRequest("Reset all settings?", "Every setting goes back to how it started. You stay signed in, and saved songs and downloads are kept.", "Reset") { Settings.reset(); done = "All settings are back to how they started." }) } }
    }
}

/** Android's share sheet for a file in cacheDir/share (the only folder other apps may be given files from). */
fun shareFile(ctx: Context, f: File, type: String, title: String? = null) {
    val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
    val i = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    i.clipData = android.content.ClipData.newRawUri(title, u) // (the sheet's own preview reads it too)
    if (title != null) i.putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TITLE, title)
    runCatching { ctx.startActivity(Intent.createChooser(i, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
