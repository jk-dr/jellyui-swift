package app.monarth.android

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

// MARK: - Making and editing playlists

/** What the playlist sheet is open on: a playlist to edit, or a new one starting with these songs. */
class PlaylistTarget(val playlist: Item? = null, val songs: List<Item> = emptyList(), /** straight to choosing songs */ val adding: Boolean = false)
object PlaylistEditor { var target by mutableStateOf<PlaylistTarget?>(null) }

/** A moment's notice at the top, in the style of the guests' banner: a picture, and a word only where the picture doesn't say it. */
object Toast {
    class Note(/** read aloud */ val text: String, val icon: ImageVector, val word: String?, val n: Int)
    var note by mutableStateOf<Note?>(null); private set
    private var n = 0
    fun say(text: String, icon: ImageVector, word: String? = null) { val mine = ++n; note = Note(text, icon, word, mine); App.main { delay(2200); if (mine == n) note = null } }
}
@Composable
fun ToastLayer() {
    val down by animateDpAsState(if (Invite.note != null) 84.dp else 0.dp, label = "below") // (under a guest's banner)
    AnimatedContent(Toast.note, Modifier.fillMaxWidth().padding(top = Insets.top + 4.dp).offset { IntOffset(0, down.roundToPx()) }, contentAlignment = Alignment.TopCenter, label = "toast", contentKey = { it?.n },
        transitionSpec = { (if (initialState == null) slideInVertically(spring(0.75f, 400f)) { -2 * it } + fadeIn() else fadeIn(tween(150))) togetherWith (if (targetState == null) slideOutVertically { -2 * it } + fadeOut() else fadeOut(tween(150))) using SizeTransform(false) }) { t ->
        val shape = RoundedCornerShape(20.dp)
        if (t != null) Row(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite; contentDescription = t.text }.padding(horizontal = 24.dp).shadow(14.dp, shape).background(hex(0x232327), shape)
            .border(0.5.dp, Color.White.copy(alpha = 0.1f), shape).padding(8.dp).padding(end = if (t.word == null) 0.dp else 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(12.dp)), Alignment.Center) { Sym(t.icon, 20, Pink) }
            t.word?.let { Txt(it, q(16, hex(0xF2F2F2)), Modifier.clearAndSetSemantics { }, lines = 1) }
        }
    }
}

/** A song in the sheet: `entry` is its place on the server (null for one just added). */
class PlaylistRow(val song: Item, val entry: String? = null) { val key = next++; private companion object { var next = 0L } }

object Playlists {
    class Change(val id: String, val gone: Boolean)
    val changes = MutableSharedFlow<Change>(extraBufferCapacity = 16)

    /** Putting an order right with as few moves as possible: the songs already in the right order among themselves stay, the rest are
     *  moved one by one. Each move takes the song out and puts it back at its number. Both lists hold the same things, each once. */
    fun moves(now: List<String>, want: List<String>): List<Pair<String, Int>> {
        val place = want.withIndex().associate { it.value to it.index }
        val seq = now.mapNotNull { place[it] }
        // the longest run already in order
        val tails = ArrayList<Int>(); val prev = IntArray(seq.size) { -1 }
        for (i in seq.indices) {
            var a = 0; var b = tails.size
            while (a < b) { val m = (a + b) / 2; if (seq[tails[m]] < seq[i]) a = m + 1 else b = m }
            if (a > 0) prev[i] = tails[a - 1]
            if (a == tails.size) tails += i else tails[a] = i
        }
        val stay = HashSet<Int>(); var k = tails.lastOrNull() ?: -1
        while (k >= 0) { stay += seq[k]; k = prev[k] }
        val cur = now.toMutableList(); val out = ArrayList<Pair<String, Int>>()
        want.forEachIndexed { i, w ->
            if (i in stay) return@forEachIndexed
            val from = cur.indexOf(w); if (from < 0) return@forEachIndexed
            cur.removeAt(from)
            val to = if (i == 0) 0 else cur.indexOf(want[i - 1]) + 1
            cur.add(to, w)
            if (to != from) out += w to to
        }
        return out
    }

    @Serializable private class May(val canEdit: Boolean? = null)
    @Serializable private class Open(val openAccess: Boolean? = null)
    @Serializable private class Made(val id: String = "")

    /** whether this account may change it (its owner, or someone it is shared with for editing) */
    suspend fun canEdit(id: String): Boolean = attempt { decode<May>(Api.request("/Playlists/$id/Users/${Api.uid}", quiet = true, keep = false)) }?.canEdit == true
    /** whether everyone on the server sees it (null: the server doesn't say) */
    suspend fun isOpen(id: String): Boolean? = attempt { decode<Open>(Api.request("/Playlists/$id", quiet = true, keep = false)) }?.openAccess
    /** its songs as they are on the server now, never a copy from the phone */
    suspend fun now(id: String): List<Item> = decode<ItemsResult>(Api.request("/Playlists/$id/Items", Api.playlistQuery(), keep = false)).items
    suspend fun make(name: String, songs: List<String>, open: Boolean): String =
        decode<Made>(Api.request("/Playlists", method = "POST", body = mapOf("Name" to name, "Ids" to songs, "UserId" to Api.uid, "MediaType" to "Audio", "IsPublic" to open))).id
    // (in parts: a long list of ids doesn't fit in one address)
    suspend fun add(id: String, songs: List<String>) { for (l in songs.chunked(60)) Api.request("/Playlists/$id/Items", mapOf("ids" to l.joinToString(","), "userId" to Api.uid), "POST") }
    suspend fun remove(id: String, entries: List<String>) { for (l in entries.chunked(60)) Api.request("/Playlists/$id/Items", mapOf("entryIds" to l.joinToString(",")), "DELETE") }

    /** Makes the playlist on the server hold these songs in this order. Works from what the server has at this moment, so doing it again
     *  after a lost connection only does what is left. `had`: the entries it had when it was opened (one added elsewhere since is kept). */
    suspend fun apply(id: String, want: List<PlaylistRow>, had: Set<String>) {
        var cur = now(id)
        // an old list can have a song twice under one entry: taking one away takes both, so the one to keep is added again
        val count = cur.mapNotNull { it.playlistItemId }.groupingBy { it }.eachCount()
        val wanted = want.mapNotNull { it.entry }.groupingBy { it }.eachCount()
        val out = count.filter { (e, n) -> e in had && n > (wanted[e] ?: 0) }.keys
        if (out.isNotEmpty()) { remove(id, out.toList()); cur = cur.filter { it.playlistItemId !in out } }
        val left = cur.groupingBy { it.id }.eachCount().toMutableMap()
        val new = want.map { it.song.id }.filter { s -> val n = left[s] ?: 0; if (n > 0) left[s] = n - 1; n <= 0 }
        if (new.isNotEmpty()) add(id, new)
        if (new.isNotEmpty() || out.isNotEmpty()) cur = now(id)
        repeat(2) {
            // each wanted song's entry as the server has it now; anything else it has stays behind them
            val free = cur.groupBy { it.id }.mapValues { ArrayDeque(it.value) }
            val order = want.mapNotNull { free[it.song.id]?.removeFirstOrNull()?.playlistItemId }
            val have = cur.mapNotNull { it.playlistItemId }
            if (have.toSet().size != have.size) return // (the same song twice under one entry can't be told apart to move)
            val placed = order.toSet()
            val m = moves(have, order + have.filter { it !in placed })
            if (m.isEmpty()) return
            for ((e, to) in m) Api.request("/Playlists/$id/Items/$e/Move/$to", method = "POST")
            cur = now(id)
        }
    }

    /** Puts songs at its end, from a menu. */
    fun put(p: Item, songs: List<String>) = App.main {
        if (Api.change("Couldn’t add to the playlist") { add(p.id, songs) }) { changed(p.id); Toast.say("Added to ${p.title}", Ic.playlist, p.title) }
    }
    /** Takes one song off, from its row's menu. */
    fun drop(s: Item, from: Item, done: () -> Unit) = App.main {
        val e = s.playlistItemId
        if (e == null) Confirm.ask(Notice("Couldn’t remove the song", "Open the playlist again and try once more."))
        else if (Api.change("Couldn’t remove the song") { remove(from.id, listOf(e)) }) { done(); changed(from.id); Toast.say("Removed from ${from.title}", Ic.minus, from.title) }
    }
    fun delete(p: Item) = ConfirmRequest("Delete “${p.title}”?", "The playlist is deleted from the server. Its songs stay in the library.", "Delete") {
        if (Api.change("Couldn’t delete it") { Api.request("/Items/${p.id}", method = "DELETE") }) { KeptPlaylists.drop(p.id); changed(p.id, true); SearchStore.songDeleted(p.id); Toast.say("Playlist deleted", Ic.trash) }
    }

    fun changed(id: String, gone: Boolean = false) { Mem.clear(); PlaylistCache.reset(); changes.tryEmit(Change(id, gone)) }
    fun why(e: Exception): String {
        if (!Net.online || e is java.io.IOException && e !is ApiError) return "The server can’t be reached. Try again when you’re back online."
        return when ((e as? ApiError)?.status) { 401, 403 -> "This account isn’t allowed to change this playlist."; 404 -> "This playlist isn’t on the server any more."; else -> e.message ?: "Something went wrong" }
    }
}
@Composable fun OnPlaylists(f: suspend (Playlists.Change) -> Unit) { val now by rememberUpdatedState(f); LaunchedEffect(Unit) { Playlists.changes.collect { now(it) } } }

private class PlaylistModel(val target: PlaylistTarget) {
    val old = target.playlist
    /** a new one that is already on the server (its songs or picture failed): trying again finishes it */
    private var made: String? = null
    var name by mutableStateOf(old?.title ?: "")
    var open by mutableStateOf(true)
    var wasOpen by mutableStateOf<Boolean?>(true)
    val rows = mutableStateListOf<PlaylistRow>()
    private var was by mutableStateOf<List<PlaylistRow>>(emptyList())
    var ready by mutableStateOf(false)
    var error by mutableStateOf("")
    var busy by mutableStateOf(false)
    var photo by mutableStateOf<Bitmap?>(null)
    /** the gradient of the cover it gets by itself; `byItself`: an old one that has that cover */
    var look by mutableStateOf((0 until 12).random())
    var byItself by mutableStateOf(false)
    /** the server takes a picture from whoever may edit the playlist */
    var ownPictures by mutableStateOf(false)

    private val clean get() = name.trim()
    private val moved get() = rows.map { it.key } != was.map { it.key }
    val dirty get() = if (old == null) clean.isNotEmpty() || rows.size != target.songs.size || photo != null else clean != old.title || moved || photo != null || wasOpen != null && open != wasOpen
    val ok get() = clean.isNotEmpty() && ready && (old == null || dirty)

    suspend fun load() {
        if (ready) return
        error = ""
        if (old == null) { rows += target.songs.map { PlaylistRow(it) }; ready = true; return }
        try {
            MadeCover.ask(old.id)?.let { look = it.look; byItself = it.default; ownPictures = true }
            val s = Playlists.now(old.id); wasOpen = Playlists.isOpen(old.id); open = wasOpen ?: true
            rows.clear(); rows += s.map { PlaylistRow(it, it.playlistItemId) }; was = rows.toList(); ready = true
        } catch (e: Exception) { if (e is CancellationException) throw e; error = Playlists.why(e) }
    }

    /** true when it is all on the server */
    suspend fun save(): Boolean {
        // (a list with that name is taken for the app's own, which follows the hearts)
        if (clean.equals("Favourites", true)) { error = "Favourites is the app's own playlist. Choose another name."; return false }
        busy = true; error = ""
        try {
            val id = old?.id ?: made
            val pid: String
            if (id != null) {
                pid = id
                val b = buildMap<String, Any> { if (old == null || clean != old.title) put("Name", clean); if (old == null || wasOpen != null && open != wasOpen) put("IsPublic", open) }
                if (b.isNotEmpty()) Api.request("/Playlists/$id", method = "POST", body = b)
                if (old == null || moved) Playlists.apply(id, rows.toList(), was.mapNotNull { it.entry }.toSet())
            } else { pid = Playlists.make(clean, rows.map { it.song.id }, open); made = pid }
            photo?.let { i -> EditApi.uploadPlaylist(pid, withContext(Dispatchers.Default) { ByteArrayOutputStream().also { i.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray() }) } ?: if (old == null || byItself && moved) MadeCover.make(pid, look) else Unit
            Playlists.changed(pid)
            Toast.say(if (old == null) "Playlist created" else "Playlist saved", Ic.check)
            return true
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            val part = old?.id ?: made
            if (part != null) Playlists.changed(part) // part of it may be saved
            error = Playlists.why(e) + if (part != null) " Your changes are still here." else ""
            return false
        } finally { busy = false }
    }
}

/** Dragging a song by its handle: the row follows the finger, the others make room, and the list goes on at its edges. */
private class RowDrag(val list: LazyListState, val rows: MutableList<PlaylistRow>) {
    var key by mutableStateOf<Long?>(null); private set
    /** where the held row's top is wanted, from the top of the list */
    private var top by mutableFloatStateOf(0f)
    private fun shown(k: Long) = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == k }
    fun start(k: Long) { val i = shown(k) ?: return; key = k; top = i.offset.toFloat() }
    fun by(dy: Float) { if (key == null) return; top += dy; settle() }
    fun end() { key = null }
    fun shift(): Float { val k = key ?: return 0f; return shown(k)?.let { top - it.offset } ?: 0f }
    /** how fast the list goes on while the row is held at its edge */
    fun push(): Float {
        val i = key?.let(::shown) ?: return 0f; val info = list.layoutInfo; val edge = i.size * 0.8f
        val up = info.viewportStartOffset + edge - top; val down = top + i.size - (info.viewportEndOffset - edge)
        return if (up > 0) -minOf(up, edge) * 0.25f else if (down > 0) minOf(down, edge) * 0.25f else 0f
    }
    fun settle() {
        val k = key ?: return; val me = shown(k) ?: return
        val mid = top + me.size / 2f
        val on = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key is Long && it.key != k && mid >= it.offset && mid < it.offset + it.size } ?: return
        val a = rows.indexOfFirst { it.key == k }; val b = rows.indexOfFirst { it.key == on.key }
        if (a < 0 || b < 0) return
        // (the list holds on to its first row: were that one to move, the page would go along with it)
        if (me.index == list.firstVisibleItemIndex || on.index == list.firstVisibleItemIndex) list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        rows.add(b, rows.removeAt(a))
    }
}

@Composable
fun PlaylistSheet(target: PlaylistTarget) {
    val m = remember(target) { PlaylistModel(target) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val namer = remember { FocusRequester() }
    var adding by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u ->
        if (u != null) scope.launch { val i = shrink(u); if (i != null) { m.photo = i; m.error = "" } else m.error = "That photo couldn't be opened." }
    }
    LaunchedEffect(m) { m.load(); if (m.ready) { delay(450); if (target.adding) adding = true else if (m.old == null) runCatching { namer.requestFocus() } } }
    fun leave(c: SheetControl) {
        if (m.busy) return
        focus.clearFocus()
        if (m.dirty) Confirm.ask(ConfirmRequest("Discard your changes?", "", "Discard", cancel = "Keep editing") { c.close() }) else c.close()
    }
    val title = if (m.old == null) "New playlist" else "Edit playlist"
    Sheet(title, gone = { PlaylistEditor.target = null }, free = { !m.dirty && !m.busy }, back = ::leave) { c ->
        Column(Modifier.fillMaxSize().imePadding()) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 16.dp, bottom = 10.dp), Alignment.Center) {
                Box(Modifier.align(Alignment.CenterStart).tap(!m.busy) { leave(c) }.height(42.dp), Alignment.CenterStart) { Txt("Cancel", q(16, MidText)) }
                Txt(title, q(18, hex(0xF2F2F2)), Modifier.heavy(0.5f))
                Box(Modifier.align(Alignment.CenterEnd).alpha(if (m.ok) 1f else 0.4f).tap(m.ok && !m.busy) { focus.clearFocus(); scope.launch { if (m.save()) c.close() } }
                    .height(38.dp).background(Pink, CircleShape).padding(horizontal = 20.dp), Alignment.Center) {
                    Txt(if (m.old == null) "Create" else "Save", q(16, Bg), Modifier.alpha(if (m.busy) 0f else 1f)); if (m.busy) Spinner(Bg, 18.dp)
                }
            }
            AnimatedVisibility(m.error.isNotEmpty()) { Txt(m.error, q(14, Danger), Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 10.dp)) }
            if (m.ready) PlaylistPage(m, c, namer, { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { focus.clearFocus(); adding = true }
            else if (m.error.isEmpty()) Column(Modifier.fillMaxWidth().padding(20.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
                Skeleton(Modifier.size(150.dp)); repeat(5) { Skeleton(Modifier.fillMaxWidth().height(54.dp), 16.dp) }
            } else Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 10.dp).tap { scope.launch { m.load() } }.height(44.dp).padding(horizontal = 16.dp), Alignment.Center) { Txt("Try again", q(16, Pink)) }
        }
    }
    if (adding) AddSongs(m.rows) { adding = false }
}

@Composable
private fun PlaylistPage(m: PlaylistModel, c: SheetControl, namer: FocusRequester, photos: () -> Unit, add: () -> Unit) {
    val list = rememberLazyListState()
    val drag = remember { RowDrag(list, m.rows) }
    LaunchedEffect(drag.key) { while (drag.key != null) { withFrameNanos { }; val by = drag.push(); if (by != 0f && list.scrollBy(by) != 0f) drag.settle() } }
    LazyColumn(Modifier.fillMaxSize().then(if (m.busy) Modifier.held() else Modifier).nestedScroll(c.scroll), list, PaddingValues(top = 6.dp, bottom = 40.dp + Insets.bottom)) {
        item("picture") {
            // its own picture, or the cover made of its first songs. The + is for whoever may edit it, where the server allows that; else administrators
            val u = if (m.byItself) null else m.old?.let { Pic.poster(it, 540) }
            Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 16.dp), Alignment.Center) {
                Box(Modifier.size(150.dp)) {
                    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp))) {
                        val i = m.photo
                        if (i != null) Image(remember(i) { i.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        else if (u != null) Pic_(u, Modifier.fillMaxSize(), 0.dp) else PlaylistCover(m.look, m.rows.map { it.song })
                    }
                    if (admin || m.old == null || m.ownPictures) Box(Modifier.align(Alignment.TopEnd).offset(20.dp, (-20).dp).named(if (m.photo == null) "Choose picture" else "Don't use this picture").tap { if (m.photo == null) photos() else m.photo = null }.size(48.dp), Alignment.Center) {
                        Box(Modifier.size(40.dp).background(Bg, CircleShape).padding(3.dp).background(Pink, CircleShape), Alignment.Center) { Sym(if (m.photo == null) Ic.plus else Ic.close, 16, Bg) }
                    }
                }
            }
        }
        item("fields") {
            Column(Modifier.padding(horizontal = 20.dp).card()) {
                Column(Modifier.fillMaxWidth().tapTo(namer).padding(horizontal = 16.dp, vertical = 11.dp), Arrangement.spacedBy(5.dp)) {
                    Txt("Name", q(13, DimText), Modifier.clearAndSetSemantics {})
                    Input(m.name, { m.name = it.replace('\n', ' ') }, "Name", q(16, INK), Modifier.fillMaxWidth().focusRequester(namer), "Name your playlist", keys = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done))
                }
                if (m.wasOpen != null) {
                    Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(0.5.dp).background(Color.White.copy(alpha = 0.08f)))
                    ToggleRow("Public Playlist", m.open) { m.open = it }
                }
            }
        }
        item("songs") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 24.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt(if (m.rows.isEmpty()) "Songs" else "Songs • ${m.rows.size}", q(18, Pink), Modifier.weight(1f).heavy(0.5f))
                Row(Modifier.named("Add songs").tap(action = add).height(38.dp).background(SurfaceHi, CircleShape).padding(horizontal = 16.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) { Sym(Ic.plus, 14, Pink); Txt("Add songs", q(15, Pink)) }
            }
        }
        if (m.rows.isEmpty()) item("none") { Txt("No songs yet. Add some here, or later from any song's menu.", q(14, DimText), Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) }
        items(m.rows, { it.key }, { "song" }) { r ->
            val held = drag.key == r.key
            fun nudge(by: Int): Boolean { val i = m.rows.indexOf(r); val to = i + by; if (i < 0 || to !in m.rows.indices) return false; m.rows.add(to, m.rows.removeAt(i)); return true }
            Row((if (held) Modifier.zIndex(1f).graphicsLayer { translationY = drag.shift() } else Modifier.animateItem()).fillMaxWidth()
                .background(if (held) hex(0x232327) else Color.Transparent, RoundedCornerShape(12.dp)).padding(start = 14.dp, end = 10.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.named("Remove ${r.song.title}").tap { m.rows.remove(r) }.size(38.dp, 44.dp), Alignment.Center) { Sym(Ic.minusCircle, 22, Danger) }
                SongLine(r.song, Modifier.weight(1f).padding(start = 8.dp))
                // (held and drawn up or down; for a screen reader, one place at a time)
                Box(Modifier.semantics {
                    contentDescription = "Move ${r.song.title}"
                    customActions = listOf(CustomAccessibilityAction("Move up") { nudge(-1) }, CustomAccessibilityAction("Move down") { nudge(1) })
                }.pointerInput(r.key) { detectVerticalDragGestures({ drag.start(r.key) }, { drag.end() }, { drag.end() }) { x, dy -> x.consume(); drag.by(dy) } }.size(48.dp, 44.dp), Alignment.Center) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { repeat(3) { Box(Modifier.size(20.dp, 1.8.dp).background(if (held) Pink else hex(0x6A6A70), CircleShape)) } }
                }
            }
        }
    }
}

/** a song's cover, title and "artist • length" */
@Composable
private fun SongLine(it: Item, modifier: Modifier) = Row(modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    val len = mmss(it.runTimeTicks)
    Pic_(Pic.thumb(it, 120), Modifier.size(44.dp), 6.dp)
    Column(Modifier.weight(1f)) { Txt(it.title, q(15, hex(0xD4D4D4)), lines = 1); Txt(it.artistLine + if (len.isEmpty()) "" else " • $len", q(12, DimText), lines = 1) }
}

/** Choosing songs for the playlist: the library's songs by name, the favourites before anything is typed. A tap puts one in or takes it out. */
@Composable
private fun AddSongs(rows: MutableList<PlaylistRow>, gone: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var favs by remember { mutableStateOf<List<Item>>(emptyList()) }
    var found by remember { mutableStateOf<List<Item>>(emptyList()) }
    var searched by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val words = text.trim()
    LaunchedEffect(Unit) { Scores.loadScores() }
    LaunchedEffect(Unit) { favs = Api.favouriteSongs(); if (favs.isEmpty()) { delay(400); runCatching { focus.requestFocus() } } }
    LaunchedEffect(words) {
        if (words.isEmpty()) { found = emptyList(); searched = ""; failed = false; return@LaunchedEffect }
        delay(250)
        // the library only: a plain search also goes online, and songs from there aren't on the server to keep in a list
        val r = attempt { Api.get<ItemsResult>("/JellyUI/Find", mapOf("q" to words, "limit" to 80), quiet = true).items }
        failed = r == null; found = Scores.ranked((r ?: emptyList()).filter { it.type == "Audio" && !it.isVirtual }.distinctBy { it.id }, words); searched = words
    }
    val shown = if (words.isEmpty()) favs else found
    val have = rows.mapTo(HashSet()) { it.song.id }
    Sheet("Add songs", gone) { c ->
        Column(Modifier.fillMaxSize().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 14.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt("Add songs", q(20, hex(0xF2F2F2)), Modifier.weight(1f).heavy(0.5f))
                Box(Modifier.tap { c.close() }.height(44.dp).padding(start = 16.dp), Alignment.Center) { Txt("Done", q(16, Pink), Modifier.heavy(0.5f)) }
            }
            Row(Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(48.dp).background(hex(0x1A1A1D), CircleShape).padding(start = 16.dp, end = 4.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Sym(Ic.search, 18, DimText)
                Input(text, { text = it }, "Search your library", q(16, INK), Modifier.weight(1f).focusRequester(focus), "Search your library", keys = KeyboardOptions(imeAction = ImeAction.Search))
                if (text.isNotEmpty()) Box(Modifier.named("Clear").tap { text = "" }.size(40.dp), Alignment.Center) { Sym(Ic.xCircleFill, 18, DimText) }
            }
            LazyColumn(Modifier.fillMaxSize().nestedScroll(c.scroll), contentPadding = PaddingValues(start = 20.dp, end = 12.dp, top = 10.dp, bottom = 40.dp + Insets.bottom)) {
                if (words.isEmpty() && shown.isNotEmpty()) item("favs") { Txt("Your favourites", q(14, DimText), Modifier.padding(vertical = 10.dp)) }
                items(shown, { it.id }) { s ->
                    val on = s.id in have
                    Row(Modifier.fillMaxWidth().tap { if (on) rows.removeAll { it.song.id == s.id } else rows.add(PlaylistRow(s)) }.semantics(true) { contentDescription = "${s.title}, ${s.artistLine}"; selected = on }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        SongLine(s, Modifier.weight(1f))
                        Box(Modifier.size(44.dp), Alignment.Center) { Sym(if (on) Ic.checkCircleFill else Ic.plusCircleFill, 24, if (on) Pink else hex(0x5A5A60)) }
                    }
                }
                if (words.isNotEmpty() && shown.isEmpty() && (searched == words || failed)) item("none") { Box(Modifier.fillMaxWidth().padding(top = 40.dp), Alignment.Center) { Txt(if (failed) "The server can’t be reached." else "No songs in your library match that.", q(15, DimText)) } }
            }
        }
    }
}

/** A playlist's cover when nobody chose a picture: a gradient with the covers of its first songs held like a hand of cards, as on the
 *  Discover tiles. The server makes the same one (its picture everywhere else); `look`: which of the gradients. */
object MadeCover {
    val looks = listOf(0xE0507AL to 0x5A1C42L, 0x4F7BE0L to 0x1C2A62L, 0x3FB58AL to 0x124638L, 0xE08A4FL to 0x5C2A1AL, 0x8A5CE0L to 0x2E1A62L, 0x3FA9C9L to 0x123F57L,
        0xD65C5CL to 0x541C2CL, 0xC95FC0L to 0x4A1A58L, 0x6E8F3FL to 0x25381AL, 0xE0A83FL to 0x5E3614L, 0x5C6FD6L to 0x3A1C5EL, 0x3F9E9EL to 0x1C2E52L)
    /** the first three different covers */
    fun of(l: List<Item>): List<String> {
        val albums = mutableSetOf<String>(); val r = mutableListOf<String>()
        for (s in l) { if (r.size == 3) break; val u = Pic.poster(s, 240) ?: continue; if (u !in r && albums.add(s.albumId ?: s.id)) r += u }
        return r
    }
    /** what the server says of a playlist's cover (null: it doesn't make them) */
    @Serializable class Said(val look: Int, val default: Boolean)
    suspend fun ask(id: String): Said? = attempt { decode<Said>(Api.request("/Monarth/PlaylistCover/$id", quiet = true, keep = false)) }
    suspend fun make(id: String, look: Int) { attempt { Api.request("/Monarth/PlaylistCover/$id", method = "POST", body = mapOf("look" to look), quiet = true) } }
}
@Composable
private fun PlaylistCover(look: Int, songs: List<Item>) {
    val (a, b) = MadeCover.looks[look.mod(12)]; val art = MadeCover.of(songs)
    Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(hex(a), hex(b)))), Alignment.Center) {
        if (art.isEmpty()) Sym(Ic.playlist, 45, Color.White)
        for (side in intArrayOf(-1, 1, 0)) {
            val u = (if (side == 0) art.firstOrNull() else if (side < 0) art.getOrNull(1).takeIf { art.size > 2 } else art.lastOrNull().takeIf { art.size > 1 }) ?: continue
            val w = if (side == 0) 75.dp else 60.dp; val round = RoundedCornerShape(w * 0.06f)
            androidx.compose.runtime.key(u) {
                Box(Modifier.offset(x = 35.dp * side, y = if (side == 0) 0.dp else 2.dp).graphicsLayer { rotationZ = 11f * side }.shadow(6.dp, round).size(w).clip(round)) {
                    Pic_(u, Modifier.fillMaxSize(), 0.dp)
                    if (side != 0) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.22f)))
                }
            }
        }
    }
}
