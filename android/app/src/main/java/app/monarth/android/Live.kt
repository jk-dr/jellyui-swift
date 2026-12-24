package app.monarth.android

import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.lazy.rememberLazyListState
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.Instant
import java.util.Date

// Live TV: channels, what is on, and the ones watched or liked

private suspend fun channels(withProgram: Boolean): List<Item>? =
    attempt { Api.get<ItemsResult>("/LiveTv/Channels", mapOf("userId" to Api.uid, "addCurrentProgram" to if (withProgram) true else null, "enableUserData" to true, "SortBy" to "SortName", "Limit" to 5000)) }?.items

private const val HEART = "M16.5 3c-1.74 0-3.41.81-4.5 2.09C10.91 3.81 9.24 3 7.5 3 4.42 3 2 5.42 2 8.5c0 3.78 3.4 6.86 8.55 11.54L12 21.35l1.45-1.32C18.6 15.36 22 12.28 22 8.5 22 5.42 19.58 3 16.5 3z"
private const val LPAGE = 48
private val NOT_WORD = Regex("[^a-z0-9]+")
private fun plain(s: String) = s.lowercase().replace(NOT_WORD, " ").trim()

@Composable
fun LiveScreen() {
    var chans by remember { mutableStateOf(Mem.get<List<Item>>("live") ?: emptyList()) }
    var loaded by remember { mutableStateOf(chans.isNotEmpty()) }
    var failed by remember { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf("") }
    var pageNo by rememberSaveable { mutableIntStateOf(1) }
    val favs = remember { mutableStateMapOf<String, Boolean>() }
    var recents by remember { mutableStateOf(Prefs.strings("recents")) }
    val isFav = { c: Item -> favs[c.id] ?: c.isFavourite }
    val focus = LocalFocusManager.current

    suspend fun load() {
        // the names first, then what is on (the guide can take the server a while)
        val l = channels(false)
        failed = l == null && chans.isEmpty()
        if (!l.isNullOrEmpty() && chans.isEmpty()) chans = l
        loaded = true
        channels(true)?.let { chans = it; Mem.keep("live", it) }
    }
    LaunchedEffect(Unit) { load() }
    // the bars move on while the page is looked at
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val still = LocalStill.current
    LaunchedEffect(still) { while (!still) { now = System.currentTimeMillis(); delay(20_000); Front.wait() } }

    fun toggle(c: Item) { val on = !isFav(c); favs[c.id] = on; App.main { if (!Api.setFavourite(c.id, on) && favs[c.id] == on) favs[c.id] = !on } }
    fun open(c: Item) {
        focus.clearFocus()
        recents = (listOf(c.id) + recents.filter { it != c.id }).take(12); Prefs.set("recents", recents)
        Nav.play = PlayRequest(c.id, live = true)
    }

    /** the searchable words of each channel, made once when the list loads (not per keystroke) */
    val words = remember(chans) { chans.map { plain(it.title + " " + (it.number ?: "")) } }
    val toks = remember(filter) { plain(filter).split(" ").filter { it.isNotEmpty() } }
    val list = remember(chans, toks) { if (toks.isEmpty()) chans else chans.filterIndexed { i, _ -> toks.all { it in words[i] } } }
    val byId = remember(chans) { chans.associateBy { it.id } }
    val recList = remember(byId, recents) { recents.mapNotNull { byId[it] } }
    val root = LocalRootPage.current

    val place = rememberLazyListState()
    BoxWithConstraints {
        val wide = maxWidth
        val across = maxOf(1, ((wide - 32.dp + 12.dp) / 232.dp).toInt())
        val pages = maxOf(1, (list.size + LPAGE - 1) / LPAGE); val cur = minOf(pageNo, pages)
        val rows = remember(list, cur, across) { list.drop((cur - 1) * LPAGE).take(LPAGE).chunked(across) }
        val favList = chans.filter(isFav)
        // (a wide window's cards fill the row; a phone's keep their size)
        val cardW = if (LocalWide.current == Wide.compact) 220.dp else (wide - 32.dp - 12.dp * (across - 1)) / across
        KeepPlace(place, across, 3 + if (toks.isNotEmpty()) 0 else if (recList.isEmpty()) 2 else 4)
        Page(refresh = { load() }, state = place) {
            item(key = "top") { Column { LibraryRoom(root); FilterField(filter) { filter = it; pageNo = 1 } } }
            if (chans.isEmpty()) {
                item(key = "none") {
                    if (failed) ErrorBox { load() }
                    else if (!loaded) Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { Spinner(DimText) }
                    else Note("No channels found. Add a tuner or an M3U playlist under Dashboard → Live TV, then come back.")
                }
                return@Page
            }
            if (toks.isEmpty()) {
                item(key = "fav-h") { H2("Favorited channels") }
                item(key = "fav") { if (favList.isEmpty()) Txt("No favorited channels yet. Tap the heart on any channel to add it here.", q(14, DimText), Modifier.padding(horizontal = 16.dp).padding(top = 12.dp)) else ChannelRow(favList, now, isFav, ::toggle, ::open) }
                if (recList.isNotEmpty()) { item(key = "rec-h") { H2("Recently watched channels") }; item(key = "rec") { ChannelRow(recList, now, isFav, ::toggle, ::open) } }
            }
            item(key = "all-h") { Column { H2(if (toks.isEmpty()) "All channels · ${chans.size}" else "Channels · ${list.size}"); Pager(cur, pages, wide) { pageNo = it } } }
            if (rows.isEmpty()) item(key = "nomatch") { Txt("No channels match", q(16, DimText, TextAlign.Center), Modifier.fillMaxWidth().padding(top = 30.dp)) }
            itemsIndexed(rows, key = { _, r -> "c-" + r.first().id }, contentType = { _, _ -> "channels" }) { _, r ->
                Row(Modifier.padding(horizontal = 16.dp).padding(top = 12.dp), Arrangement.spacedBy(12.dp)) { r.forEach { c -> ChannelCard(c, isFav(c), now, ::toggle, ::open, cardW) } }
            }
        }
    }
}

@Composable
private fun ChannelRow(l: List<Item>, now: Long, isFav: (Item) -> Boolean, toggle: (Item) -> Unit, open: (Item) -> Unit) = Box(Modifier.padding(top = 6.dp, bottom = 6.dp)) {
    HRow(202.dp + 14.dp * (fontScale() - 1) * 4) { items(l, key = { it.id }) { ChannelCard(it, isFav(it), now, toggle, open) } }
}

@Composable
private fun FilterField(v: String, change: (String) -> Unit) {
    val focus = LocalFocusManager.current
    BasicTextField(v, change, Modifier.atMost(560.dp).padding(horizontal = 16.dp).padding(top = 10.dp).fillMaxWidth().called("Filter channels"), textStyle = q(16, Pink), singleLine = true, cursorBrush = SolidColor(Pink),
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search), keyboardActions = KeyboardActions { focus.clearFocus() },
        decorationBox = { field ->
            Box(Modifier.background(SurfaceHi, CircleShape).height(42.dp).padding(horizontal = 18.dp), Alignment.CenterStart) { if (v.isEmpty()) Txt("Filter channels (e.g. uk bbc)", q(16, hex(0x6F6262)), lines = 1); field() }
        })
}

/** A channel: its number large on a dark panel with a LIVE tag, then its name, what is on, the times and how far it is. */
@Composable
private fun ChannelCard(c: Item, fav: Boolean, now: Long, onFav: (Item) -> Unit, onOpen: (Item) -> Unit, width: Dp = 220.dp) = Box(Modifier.width(width)) {
    val p = c.currentProgram
    val s = remember(p) { isoDate(p?.startDate) }; val e = remember(p) { isoDate(p?.endDate) }
    val on = s != null && e != null && e > s
    Column(Modifier.tap(label = "Watch") { onOpen(c) }.clip(RoundedCornerShape(12.dp)).background(hex(0x16161A))) {
        Box(Modifier.fillMaxWidth().height(106.dp).background(Brush.linearGradient(listOf(hex(0x222228), hex(0x121216))))) {
            Txt(c.number ?: "", q(46, hex(0x31313A)), Modifier.align(Alignment.Center))
            Box(Modifier.padding(8.dp).background(hex(0xE0344A), RoundedCornerShape(6.dp)).height(16.dp).padding(horizontal = 6.dp), Alignment.Center) { Txt("LIVE", TextStyle(Color.White, 10.sp, fontFamily = Questrial, letterSpacing = 1.2.sp)) }
        }
        Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 12.dp)) {
            Txt(c.title, q(15, hex(0xF2F2F2)), lines = 1)
            Txt(if (on) p?.name ?: "" else "No guide data", q(13, MidText), lines = 1)
            if (on) Txt("${time(s)} – ${time(e)}", q(11, DimText), lines = 1)
            Box(Modifier.padding(top = 10.dp).fillMaxWidth().height(6.dp).progressLine(Color.White.copy(alpha = 0.15f), Pink) { if (on) (now - s.toEpochMilli()).toFloat() / (e.toEpochMilli() - s.toEpochMilli()) else 0f })
        }
    }
    Box(Modifier.align(Alignment.TopEnd).tap(press = false) { onFav(c) }.called(if (fav) "Remove from favourites" else "Add to favourites").size(44.dp), Alignment.Center) {
        Box(Modifier.size(32.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape), Alignment.Center) { if (fav) Svg(HEART, 18.dp, Pink) else Svg(HEART, 18.dp, hex(0xF2F2F2), stroke = 2f) }
    }
}
private fun time(i: Instant): String = DateFormat.getTimeFormat(App.ctx).format(Date.from(i))
