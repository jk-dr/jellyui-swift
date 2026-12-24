package app.monarth.android

import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.relocation.BringIntoViewRequester
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Base64
import java.util.Locale
import java.util.concurrent.TimeUnit

// MARK: - Editing a film, show, episode, album or song (administrators only)

object Editor {
    /** The item being edited (its id): set it to open the editor over the app. */
    var target by mutableStateOf<String?>(null)
    fun open(id: String) { target = id }
}

/** Details that were changed on the server: the item's id, and its new details (songs and albums only). */
class Edit(val id: String, val item: Item?)
object Edits {
    val flow = MutableSharedFlow<Edit>(extraBufferCapacity = 16)
}
/** Runs when something is edited, while this page is there. A film's page loads again when `it.id` is its own; a list of songs or
 *  albums does `it.item?.let { n -> songs = songs.replaceEdited(n) }`. */
@Composable
fun OnEdited(f: suspend (Edit) -> Unit) { val now = rememberUpdatedState(f); LaunchedEffect(Unit) { Edits.flow.collect { now.value(it) } } }
/** the list with the edited item's new details in its place(s) */
fun List<Item>.replaceEdited(n: Item): List<Item> = if (any { it.id == n.id }) map { if (it.id == n.id) n else it } else this

/** One thing that can be changed, and how it sits in the server's own details. `lock`: the server's name for a detail it can be told
 *  to leave alone when it looks titles up again. */
internal enum class EditField(val key: String, val isList: Boolean = false, val lock: String? = null) {
    title("Name", lock = "Name"), artists("ArtistItems", true), album("Album"), albumArtists("AlbumArtists", true), number("IndexNumber"), parent("ParentIndexNumber"),
    overview("Overview", lock = "Overview"), tagline("Taglines"), year("ProductionYear"), date("PremiereDate"), rating("OfficialRating", lock = "OfficialRating"), score("CommunityRating"),
    status("Status"), genres("Genres", true, "Genres"), studios("Studios", true, "Studios"), original("OriginalTitle"), sort("ForcedSortName");

    fun label(type: String): String = when (this) {
        title -> "Title"; artists -> "Artists"; album -> "Album"; albumArtists -> "Album artists"
        number -> if (type == "Audio") "Track" else "Episode"; parent -> if (type == "Audio") "Disc" else "Season"
        overview -> "Description"; tagline -> "Tagline"; year -> "Year"; date -> if (type == "Episode") "Air date" else "Release date"
        rating -> "Age rating"; score -> "Score"; status -> "Status"; genres -> "Genres"; studios -> "Studios"; original -> "Original title"; sort -> "Sort title"
    }

    fun read(d: Map<String, JsonElement>): String = when (this) {
        number, parent, year -> d[key].int?.toString() ?: ""
        score -> d[key].num?.let { String.format(Locale.US, "%.1f", it) } ?: ""
        date -> d[key].str?.take(10) ?: ""
        tagline -> d[key].list.firstOrNull().str ?: ""
        else -> d[key].str ?: ""
    }
    fun readList(d: Map<String, JsonElement>): List<String> = d[key].list.mapNotNull { if (this == genres) it.str else it["Name"].str }

    /** what is wrong with a typed value, if anything */
    fun problem(s: String, type: String): String? = when {
        this == title -> if (s.isEmpty()) "The title can't be empty." else null
        s.isEmpty() -> null
        this == number || this == parent -> if (s.toIntOrNull() in 0..100_000) null else "${label(type)} must be a number."
        this == year -> if (s.toIntOrNull() in 1000..9999) null else "The year needs four digits."
        this == score -> if (points(s)?.let { it in 0.0..10.0 } == true) null else "The score goes from 0 to 10."
        else -> null
    }
    private fun points(s: String) = s.replace(',', '.').toDoubleOrNull()

    fun write(s: String, d: MutableMap<String, JsonElement>) {
        d[key] = when {
            s.isEmpty() -> if (this == tagline) JsonArray(emptyList()) else JsonNull
            this == number || this == parent || this == year -> JsonPrimitive(s.toInt())
            this == score -> JsonPrimitive(points(s))
            this == date -> JsonPrimitive(s + "T00:00:00.0000000Z")
            this == tagline -> JsonArray(listOf(JsonPrimitive(s)) + d[key].list.drop(1))
            else -> JsonPrimitive(s)
        }
    }
    fun write(l: List<String>, d: MutableMap<String, JsonElement>) {
        if (this == genres) { d[key] = toJson(l); return }
        // the ones already there keep their own ids
        val old = d[key].list
        d[key] = JsonArray(l.map { n -> old.firstOrNull { it["Name"].str == n } ?: toJson(mapOf("Name" to n)) })
        // (the same names are also sent as plain text)
        if (this == artists) d["Artists"] = toJson(l)
        if (this == albumArtists) d["AlbumArtist"] = toJson(l.firstOrNull())
    }

    companion object {
        /** the cards of the editor, for each kind */
        fun of(type: String): List<List<EditField>> = when (type) {
            "Movie" -> listOf(listOf(title, overview, tagline), listOf(year, date, rating, score), listOf(genres, studios), listOf(original, sort))
            "Series" -> listOf(listOf(title, overview, tagline), listOf(year, date, rating, score, status), listOf(genres, studios), listOf(original, sort))
            "Episode" -> listOf(listOf(title, overview), listOf(parent, number), listOf(date, rating, score))
            "Audio" -> listOf(listOf(title, artists), listOf(album, albumArtists), listOf(number, parent, year), listOf(genres))
            "MusicAlbum" -> listOf(listOf(title, albumArtists), listOf(year), listOf(genres), listOf(sort))
            else -> listOf(listOf(title, overview))
        }
        /** a list with a typed name at its end, unless it is empty or already there */
        fun adding(s: String, l: List<String>): List<String> { val n = s.trim(); return if (n.isEmpty() || l.any { it.equals(n, true) }) l else l + n }
    }
}

internal class FoundPicture(val url: String, val thumb: String, val by: String)

internal object EditApi {
    private val client by lazy { Api.client.newBuilder().callTimeout(60, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build() }

    /** The item's full details as the server has them now: never a copy kept on the phone, which would put old details back. */
    suspend fun full(id: String): JsonObject {
        val o = withContext(Dispatchers.Default) { parseJson(send("/Items/$id", mapOf("userId" to Api.uid))) } as? JsonObject
        return o?.takeIf { it["Id"].str != null } ?: throw ApiError(0, "The server gave an unexpected answer")
    }
    suspend fun save(id: String, o: JsonObject) { send("/Items/$id", body = o.toString().toRequestBody("application/json".toMediaType())) }
    suspend fun upload(id: String, jpeg: ByteArray) { send("/Items/$id/Images/Primary", body = Base64.getEncoder().encode(jpeg).toRequestBody("image/jpeg".toMediaType())) }
    suspend fun use(id: String, picture: String) { send("/Items/$id/RemoteImages/Download", mapOf("type" to "Primary", "imageUrl" to picture), ByteArray(0).toRequestBody(null)) }
    suspend fun pictures(id: String): List<FoundPicture> = parseJson(send("/Items/$id/RemoteImages", mapOf("type" to "Primary", "limit" to 40)))["Images"].list.mapNotNull { i ->
        val u = i["Url"].str?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
        FoundPicture(u, i["ThumbnailUrl"].str ?: u, i["ProviderName"].str ?: "")
    }.distinctBy { it.url }

    /** GET, or POST when there is a body */
    private suspend fun send(path: String, query: Map<String, Any?> = emptyMap(), body: RequestBody? = null): ByteArray = withContext(Dispatchers.IO) {
        val u = Api.url(path, query) ?: throw ApiError(0, "Bad address")
        val r = Request.Builder().url(u).header("Authorization", Session.authHeader()).header("Accept", "application/json").header("Cache-Control", "no-cache")
        if (body != null) r.post(body)
        val (code, d) = try { client.newCall(r.build()).await().use { it.code to it.body.bytes() } } catch (e: IOException) { throw ApiError(0, "Can't reach the server. Nothing was changed by this step.") }
        if (code == 401 || code == 403) throw ApiError(code, "This account isn't allowed to edit the library.")
        if (code == 404) throw ApiError(code, "This isn't in the library any more.")
        if (code !in 200..299) throw ApiError(code, "The server couldn't do that (error $code). What you typed is still here.")
        d
    }
}

private val INK = hex(0xECECEC)
private val HINT = hex(0x5A5A60)
private fun Modifier.card() = RoundedCornerShape(20.dp).let { fillMaxWidth().clip(it).background(hex(0x161618)).border(0.5.dp, Color.White.copy(alpha = 0.08f), it) }

/** What is typed in the editor, and what of it is new. */
private class EditModel(val id: String) {
    var orig by mutableStateOf<JsonObject?>(null)
    val text = mutableStateMapOf<EditField, String>()
    val lists = mutableStateMapOf<EditField, List<String>>()
    /** a name typed in a list's box but not added yet: Save adds it */
    val typed = mutableStateMapOf<EditField, String>()
    var locked by mutableStateOf(false)
    var error by mutableStateOf("")
    var busy by mutableStateOf(false)
    // the picture: chosen here, sent with Save
    var newPhoto by mutableStateOf<Bitmap?>(null)
    var newRemote by mutableStateOf<FoundPicture?>(null)

    val type: String get() = orig?.get("Type").str ?: ""
    val kind: String get() = when (type) { "Movie" -> "film"; "Series" -> "show"; "Episode" -> "episode"; "Audio" -> "song"; "MusicAlbum" -> "album"; else -> "details" }
    val square: Boolean get() = type == "Audio" || type == "MusicAlbum"
    private val fields: List<EditField> get() = EditField.of(type).flatten()
    fun names(f: EditField) = EditField.adding(typed[f] ?: "", lists[f] ?: emptyList())
    fun clean(f: EditField) = (text[f] ?: "").trim()
    private val changed: List<EditField> get() { val o = orig ?: return emptyList(); return fields.filter { if (it.isList) names(it) != it.readList(o) else clean(it) != it.read(o).trim() } }
    private val lockChanged: Boolean get() = orig?.let { (it["LockData"].bool ?: false) != locked } ?: false
    val pictureChanged: Boolean get() = newPhoto != null || newRemote != null
    val dirty by derivedStateOf { changed.isNotEmpty() || lockChanged || pictureChanged }

    suspend fun load() { error = ""; try { fill(EditApi.full(id)) } catch (e: Exception) { if (e is CancellationException) throw e; error = why(e) } }
    private fun fill(o: JsonObject) {
        orig = o; text.clear(); lists.clear(); typed.clear()
        for (f in fields) if (f.isList) lists[f] = f.readList(o) else text[f] = f.read(o)
        locked = o["LockData"].bool ?: false
    }

    /** true once everything is on the server */
    suspend fun save(): Boolean {
        for (f in changed) if (!f.isList) f.problem(clean(f), type)?.let { error = it; return false }
        busy = true; error = ""
        try {
            if (changed.isNotEmpty() || lockChanged) {
                // onto the details as they are this moment, and only what was changed here
                val o = EditApi.full(id).toMutableMap()
                val keep = o["LockedFields"].list.mapNotNull { it.str }.toMutableList()
                for (f in changed) {
                    if (f.isList) f.write(names(f), o) else f.write(clean(f), o)
                    f.lock?.let { if (it !in keep) keep += it }
                }
                o["LockedFields"] = toJson(keep); o["LockData"] = JsonPrimitive(locked)
                val now = JsonObject(o)
                EditApi.save(id, now)
                for (f in fields) if (f.isList) { lists[f] = names(f); typed.remove(f) }
                orig = now // saved: if the picture fails now, trying again only sends the picture
            }
            val pictured = pictureChanged
            val i = newPhoto; val r = newRemote
            if (i != null) EditApi.upload(id, withContext(Dispatchers.Default) { ByteArrayOutputStream().also { if (!i.compress(Bitmap.CompressFormat.JPEG, 90, it)) throw ApiError(0, "That photo couldn't be read.") }.toByteArray() })
            else if (r != null) EditApi.use(id, r.url)
            newPhoto = null; newRemote = null
            spread(pictured)
            return true
        } catch (e: Exception) { if (e is CancellationException) throw e; error = why(e); return false } finally { busy = false }
    }

    /** Everything on screen that shows the item takes on its new details. */
    private suspend fun spread(pictured: Boolean) {
        Mem.clear() // pages kept in memory would show the old ones
        val it = if (square) Api.freshSong(id) else null
        if (it != null && type == "Audio") PlayerModel.applyFresh(listOf(it), pictured)
        Edits.flow.tryEmit(Edit(id, it))
    }

    /** the picture the server has now */
    val current: String? get() {
        val t = orig?.get("ImageTags")["Primary"].str
        if (t != null) return Api.url("/Items/$id/Images/Primary", mapOf("maxHeight" to 540, "quality" to 85, "tag" to t))
        // a song with no picture of its own shows its album's
        val a = orig?.get("AlbumId").str; val at = orig?.get("AlbumPrimaryImageTag").str
        return if (type == "Audio" && a != null && at != null) Api.url("/Items/$a/Images/Primary", mapOf("maxHeight" to 540, "quality" to 85, "tag" to at)) else null
    }
}

/** at most 2000 points on its longer side: a photo straight from the camera is far larger than any screen shows */
private suspend fun shrink(u: Uri): Bitmap? = withContext(Dispatchers.IO) { runCatching {
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(App.ctx.contentResolver, u)) { d, info, _ ->
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val k = minOf(1f, 2000f / maxOf(info.size.width, info.size.height, 1))
        if (k < 1f) d.setTargetSize(maxOf(1, (info.size.width * k).toInt()), maxOf(1, (info.size.height * k).toInt()))
    }
}.getOrNull() }

@Composable
fun EditScreen(id: String) {
    val m = remember(id) { EditModel(id) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var finding by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u ->
        if (u != null) scope.launch { val i = shrink(u); if (i != null) { m.newPhoto = i; m.newRemote = null; m.error = "" } else m.error = "That photo couldn't be opened." }
    }
    LaunchedEffect(m) { m.load() }

    fun leave(c: SheetControl) {
        if (m.busy) return
        focus.clearFocus()
        if (m.dirty) Confirm.ask(ConfirmRequest("Discard your changes?", "", "Discard", cancel = "Keep editing") { c.close() }) else c.close()
    }
    Sheet("Edit", gone = { Editor.target = null }, free = { !m.dirty && !m.busy }, back = ::leave) { c ->
        Column(Modifier.fillMaxSize().imePadding()) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 16.dp, bottom = 10.dp), Alignment.Center) {
                Box(Modifier.align(Alignment.CenterStart).tap(!m.busy) { leave(c) }.height(42.dp), Alignment.CenterStart) { Txt("Cancel", q(16, MidText)) }
                Txt(if (m.orig == null) "Edit" else "Edit ${m.kind}", q(18, hex(0xF2F2F2)), Modifier.heavy(0.5f))
                Box(Modifier.align(Alignment.CenterEnd).alpha(if (m.dirty) 1f else 0.4f).tap(m.dirty && !m.busy) { focus.clearFocus(); scope.launch { if (m.save()) c.close() } }
                    .height(38.dp).background(Pink, CircleShape).padding(horizontal = 20.dp), Alignment.Center) {
                    Txt("Save", q(16, Bg), Modifier.alpha(if (m.busy) 0f else 1f)); if (m.busy) Spinner(Bg, 18.dp)
                }
            }
            AnimatedVisibility(m.error.isNotEmpty()) { Txt(m.error, q(14, Danger), Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 10.dp)) }
            if (m.orig != null) {
                Column(Modifier.fillMaxSize().then(if (m.busy) Modifier.held() else Modifier).nestedScroll(c.scroll).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 6.dp, bottom = 60.dp + Insets.bottom), Arrangement.spacedBy(22.dp)) {
                    Picture(m, { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { focus.clearFocus(); finding = true }
                    for (g in EditField.of(m.type)) Column(Modifier.card()) {
                        g.forEachIndexed { i, f -> if (i > 0) Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(0.5.dp).background(Color.White.copy(alpha = 0.08f))); FieldRow(m, f) }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.card()) { ToggleRow("Lock this ${m.kind}", m.locked) { m.locked = it } }
                        Txt("Your changes to the title, description, genres, studios and age rating are kept when the server looks things up again. Lock it to keep everything else too.", q(13, DimText), Modifier.padding(horizontal = 16.dp))
                    }
                }
            } else if (m.error.isEmpty()) Column(Modifier.fillMaxWidth().padding(20.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
                Skeleton(Modifier.size(120.dp, 160.dp)); repeat(4) { Skeleton(Modifier.fillMaxWidth().height(54.dp), 16.dp) }
            } else Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 10.dp).tap { scope.launch { m.load() } }.height(44.dp).padding(horizontal = 16.dp), Alignment.Center) { Txt("Try again", q(16, Pink)) }
        }
    }
    if (finding) FindPicture(id, if (m.square) 1f else if (m.type == "Episode") 16f / 9 else 2f / 3, { finding = false }) { m.newRemote = it; m.newPhoto = null }
}

/** nothing in it can be touched (while saving) */
private fun Modifier.held() = pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } } }

@Composable
private fun Picture(m: EditModel, photos: () -> Unit, online: () -> Unit) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
    val (w, h) = if (m.square) 150.dp to 150.dp else if (m.type == "Episode") 220.dp to 124.dp else 120.dp to 180.dp
    Box(Modifier.size(w, h).clip(RoundedCornerShape(12.dp)).background(hex(0x18181C)), Alignment.Center) {
        val i = m.newPhoto; val u = m.newRemote?.thumb ?: m.current
        if (i != null) Image(remember(i) { i.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else if (u != null) Pic_(u, Modifier.fillMaxSize(), 0.dp)
        else Sym(Icons.Rounded.Photo, 32, DimText)
    }
    var open by remember { mutableStateOf(false) }
    Box {
        Box(Modifier.tap { open = true }.height(40.dp).background(SurfaceHi, CircleShape).padding(horizontal = 18.dp), Alignment.Center) { Txt("Change picture", q(15, Pink)) }
        Menu(open, { open = false }) {
            MenuItem("Choose from your photos", Icons.Rounded.PhotoLibrary) { open = false; photos() }
            MenuItem("Find one online", Icons.Rounded.Search) { open = false; online() }
            if (m.pictureChanged) MenuItem("Keep the old one", Icons.AutoMirrored.Rounded.Undo) { open = false; m.newPhoto = null; m.newRemote = null }
        }
    }
}

// MARK: the fields

@Composable private fun Label(t: String, modifier: Modifier = Modifier) = Txt(t, q(16, INK), modifier, 1)

@Composable
private fun Input(value: String, set: (String) -> Unit, name: String, style: TextStyle, modifier: Modifier = Modifier, hint: String = "None", lines: IntRange = 1..1, keys: KeyboardOptions = KeyboardOptions.Default, done: (() -> Unit)? = null) {
    val focus = LocalFocusManager.current
    // the keyboard leaves the whole box to be seen, with a little room under it (by itself only the cursor's line is kept clear)
    val clear = remember { BringIntoViewRequester() }
    var typing by remember { mutableStateOf(false) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val ime = WindowInsets.ime; val density = LocalDensity.current
    LaunchedEffect(typing) {
        if (typing && lines.last == 1) snapshotFlow { ime.getBottom(density) }.collectLatest { delay(80); clear.bringIntoView(Rect(0f, 0f, box.width.toFloat(), box.height + 20 * density.density)) }
    }
    BasicTextField(value, set, modifier.bringIntoViewRequester(clear).onSizeChanged { box = it }.onFocusChanged { typing = it.isFocused }.semantics { contentDescription = name }, textStyle = style, cursorBrush = SolidColor(Pink), singleLine = lines.last == 1, minLines = lines.first, maxLines = lines.last,
        keyboardOptions = keys, keyboardActions = KeyboardActions { if (done != null) done() else focus.clearFocus() },
        decorationBox = { inner -> Box(Modifier.fillMaxWidth(), if (style.textAlign == TextAlign.End) Alignment.CenterEnd else Alignment.TopStart) { if (value.isEmpty()) Txt(hint, style.copy(color = HINT), lines = 1); inner() } })
}

private val STATUS = listOf("" to "Not set", "Continuing" to "Continuing", "Ended" to "Ended", "Unreleased" to "Unreleased")

/** a tap anywhere on a row with a text box goes to the box (which is what has the row's name for a screen reader) */
private fun Modifier.tapTo(f: FocusRequester) = pointerInput(f) { detectTapGestures { f.requestFocus() } }

@Composable
private fun FieldRow(m: EditModel, f: EditField) {
    val name = f.label(m.type)
    val focus = remember { FocusRequester() }
    val row = Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 16.dp)
    when (f) {
        EditField.artists, EditField.albumArtists, EditField.genres, EditField.studios -> NameList(name, m.lists[f] ?: emptyList(), { m.lists[f] = it }, m.typed[f] ?: "") { m.typed[f] = it }
        EditField.status -> Row(row, verticalAlignment = Alignment.CenterVertically) {
            var open by remember { mutableStateOf(false) }
            Label(name, Modifier.weight(1f))
            Box {
                Value(m.clean(f).ifEmpty { "Not set" }, "$name, ${m.clean(f).ifEmpty { "Not set" }}") { open = true }
                Menu(open, { open = false }) { for ((v, l) in STATUS) MenuItem(l, checked = v == m.clean(f)) { open = false; m.text[f] = v } }
            }
        }
        EditField.date -> DateRow(row, name, m.clean(f)) { m.text[f] = it }
        EditField.title, EditField.overview, EditField.tagline, EditField.original, EditField.sort, EditField.album -> {
            // words: the label over the text, which grows as it needs to
            val long = f == EditField.overview
            Column(Modifier.fillMaxWidth().tapTo(focus).padding(horizontal = 16.dp, vertical = 11.dp), Arrangement.spacedBy(5.dp)) {
                Txt(name, q(13, DimText), Modifier.clearAndSetSemantics {})
                Input(m.text[f] ?: "", { m.text[f] = if (long) it else it.replace('\n', ' ') }, name, q(16, INK).copy(lineHeight = 21.sp), Modifier.fillMaxWidth().focusRequester(focus), lines = if (long) 3..14 else 1..4,
                    keys = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = if (long) ImeAction.Default else ImeAction.Done))
            }
        }
        else -> Row(Modifier.tapTo(focus).then(row), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Label(name, Modifier.clearAndSetSemantics {})
            Input(m.text[f] ?: "", { m.text[f] = it }, name, q(16, Pink, TextAlign.End), Modifier.weight(1f).focusRequester(focus), keys = KeyboardOptions(if (f == EditField.rating) KeyboardCapitalization.Characters else KeyboardCapitalization.None, false,
                if (f == EditField.score) KeyboardType.Decimal else if (f == EditField.rating) KeyboardType.Text else KeyboardType.Number, ImeAction.Done))
        }
    }
}

/** the pink word at the end of a row that opens something */
@Composable
private fun Value(s: String, name: String, action: () -> Unit) = Box(Modifier.tap(action = action).semantics { contentDescription = name }.height(44.dp), Alignment.Center) { Txt(s, q(16, Pink), lines = 1) }

/** the server's dates are days in UTC */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateRow(row: Modifier, name: String, value: String, set: (String) -> Unit) = Row(row, verticalAlignment = Alignment.CenterVertically) {
    var open by remember { mutableStateOf(false) }
    val day = remember(value) { runCatching { LocalDate.parse(value) }.getOrNull() }
    Label(name, Modifier.weight(1f))
    if (day != null) {
        val shown = day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
        Box(Modifier.tap { open = true }.semantics { contentDescription = "$name, $shown" }.height(36.dp).background(Color.White.copy(alpha = 0.09f), RoundedCornerShape(10.dp)).padding(horizontal = 11.dp), Alignment.Center) { Txt(shown, q(16, Pink), lines = 1) }
        Box(Modifier.tap { set("") }.semantics { contentDescription = "Clear the date" }.size(40.dp, 44.dp), Alignment.CenterEnd) { Sym(Icons.Rounded.Cancel, 20, DimText) }
    } else Value("Add", "Add $name") { set(LocalDate.now().toString()) }
    if (open) MaterialTheme(darkColorScheme(primary = Pink, onPrimary = Bg, surface = hex(0x1D1D20), surfaceContainerHigh = hex(0x1D1D20), onSurface = INK, onSurfaceVariant = MidText)) {
        val s = rememberDatePickerState(day?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli(), yearRange = 1870..2100)
        DatePickerDialog({ open = false }, { TextButton({ open = false; s.selectedDateMillis?.let { set(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()) } }) { Txt("Done", q(16, Pink)) } },
            dismissButton = { TextButton({ open = false }) { Txt("Cancel", q(16, MidText)) } }) { DatePicker(s) }
    }
}

/** A list of names (genres, artists, studios): each with a cross to take it off, and a box to add one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NameList(label: String, names: List<String>, set: (List<String>) -> Unit, new: String, type: (String) -> Unit) {
    fun add() { set(EditField.adding(new, names)); type("") }
    Column(Modifier.fillMaxWidth().animateContentSize(tween(200)).padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(10.dp)) {
        Txt(label, q(13, DimText))
        if (names.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (n in names) Row(Modifier.tap { set(names.filter { it != n }) }.semantics { contentDescription = "Remove $n" }.height(34.dp).background(SurfaceHi, CircleShape).padding(horizontal = 13.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
                Txt(n, q(14, INK), Modifier.weight(1f, false), 1); Sym(Icons.Rounded.Close, 13, DimText)
            }
        }
        Row(Modifier.heightIn(min = 34.dp), verticalAlignment = Alignment.CenterVertically) {
            Input(new, type, "Add to ${label.lowercase()}", q(16, Pink), Modifier.weight(1f), "Add…", keys = KeyboardOptions(KeyboardCapitalization.Words, imeAction = ImeAction.Done)) { add() }
            if (new.isNotBlank()) Box(Modifier.tap { add() }.semantics { contentDescription = "Add" }.size(40.dp, 34.dp), Alignment.CenterEnd) { Sym(Icons.Rounded.AddCircle, 25, Pink) }
        }
    }
}

/** The pictures the server can find for this title. */
@Composable
private fun FindPicture(id: String, shape: Float, gone: () -> Unit, pick: (FoundPicture) -> Unit) {
    var found by remember { mutableStateOf<List<FoundPicture>?>(null) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { try { found = EditApi.pictures(id) } catch (e: Exception) { if (e is CancellationException) throw e; error = why(e) } }
    Sheet("Choose a picture", gone) { c ->
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt("Choose a picture", q(20, hex(0xF2F2F2)), Modifier.weight(1f).heavy(0.5f))
                Box(Modifier.tap { c.close() }.height(42.dp), Alignment.Center) { Txt("Cancel", q(16, MidText)) }
            }
            LazyVerticalGrid(GridCells.Fixed((if (shape > 1) 2 else 3) + if (LocalWide.current == Wide.compact) 0 else 1), Modifier.fillMaxSize().nestedScroll(c.scroll), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 20.dp + Insets.bottom),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val f = found
                val tile = Modifier.fillMaxWidth().aspectRatio(shape).clip(RoundedCornerShape(10.dp)).background(hex(0x18181C))
                if (f != null) items(f, { it.url }) { p -> Box(Modifier.tap { pick(p); c.close() }.semantics { contentDescription = "Picture from ${p.by}" }.then(tile)) { Pic_(p.thumb, Modifier.fillMaxSize(), 0.dp) } }
                else if (error.isEmpty()) items(9) { Box(tile) }
                val note = error.ifEmpty { if (f?.isEmpty() == true) "The server found no pictures for this." else "" }
                if (note.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Txt(note, q(15, DimText, TextAlign.Center), Modifier.padding(top = 40.dp)) }
            }
        }
    }
}
