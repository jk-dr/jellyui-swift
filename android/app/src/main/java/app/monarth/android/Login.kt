package app.monarth.android

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun LoginView() {
    var step by rememberSaveable { mutableIntStateOf(if (Session.server.isEmpty()) 0 else 1) }
    var address by rememberSaveable { mutableStateOf(Session.server) }
    var serverName by rememberSaveable { mutableStateOf("") }
    var user by rememberSaveable { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var fails by remember { mutableIntStateOf(0) }
    var showPw by remember { mutableStateOf(false) }
    var btnMsg by remember { mutableStateOf<String?>(null) }
    var cooling by remember { mutableStateOf(false) }
    val shake = remember { Animatable(0f) }
    val pwFocus = remember { FocusRequester() }
    val s = rememberCoroutineScope(); val h = LocalHapticFeedback.current

    fun connect() { if (!busy) s.launch {
        val tries = Session.candidates(address)
        if (tries.isEmpty()) { error = "Enter your server address"; return@launch }
        busy = true; error = ""
        var first: String? = null
        for ((n, base) in tries.withIndex()) {
            // https is tried briefly when http is still to come, so a server with no https is not a long wait
            try { val got = Api.locate(base, if (n + 1 < tries.size) 6 else 15); serverName = got.name; Session.server = got.base; address = got.base; step = 1; first = null; break }
            catch (e: ApiError) { if (first == null) first = e.message }
        }
        error = first ?: ""; busy = false
    } }
    fun signIn() { if (!busy && !cooling) s.launch {
        val u = user.trim()
        if (u.isEmpty()) { error = "Enter your username"; return@launch }
        if (pw.isEmpty()) { error = "Enter your password"; return@launch }
        busy = true; error = ""
        try { Api.login(Session.server, u, pw); Mem.clear(); pw = ""; busy = false } catch (e: ApiError) {
            busy = false; pw = ""; showPw = false; fails++; cooling = true
            if (e.status in listOf(400, 401, 403)) {
                h.performHapticFeedback(HapticFeedbackType.Reject); btnMsg = "Wrong credentials"
                s.launch { shake.animateTo(0f, keyframes { durationMillis = 450; 0f at 0; 8f at 45; -8f at 125; 8f at 205; -8f at 285; 6f at 360; 0f at 450 }) }
            } else error = e.message
            runCatching { pwFocus.requestFocus() }
            // each wrong try makes the next one wait a little longer, so guessing is slow
            delay((700L * fails).coerceIn(1600, 4000)); btnMsg = null; cooling = false
        }
    } }
    LaunchedEffect(Unit) { if (step == 1 && serverName.isEmpty()) attempt { Api.probe(Session.server) }?.let { serverName = it } }

    Box(Modifier.fillMaxSize().background(Bg).background(Brush.radialGradient(listOf(Pink.copy(alpha = 0.10f), Color.Transparent), Offset(if (LocalWide.current == Wide.compact) 560f else androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width / 2f, 0f), 1400f)).systemBarsPadding().imePadding(), Alignment.Center) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 14.dp).widthIn(max = 460.dp).background(hex(0x121214), RoundedCornerShape(41.dp)).border(1.dp, Color.White.copy(alpha = 0.05f), RoundedCornerShape(41.dp)).padding(16.dp)) {
            Row(Modifier.padding(start = 10.dp, top = 10.dp, bottom = 22.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Image(painterResource(R.drawable.logo), null, Modifier.size(30.dp)); Txt("Monarth", lato(24, Pink))
            }
            if (step == 0) {
                Txt("Enter the address of your server", q(15, DimText), Modifier.padding(start = 4.dp, bottom = 12.dp))
                Field("192.168.1.10:8096 or media.example.com", address, { address = it }, Icons.Rounded.Dns, KeyboardType.Uri, ImeAction.Go) { connect() }
                Err(error)
                Btn(if (busy) "Connecting…" else "Continue", kind = BtnKind.primary, busy = busy) { connect() }
            } else {
                Row(Modifier.padding(bottom = 16.dp).background(SurfaceHi, CircleShape).padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Sym(Icons.Rounded.Dns, 14, DimText)
                    Txt(serverName.ifEmpty { Session.server }, q(14, Pink), Modifier.weight(1f, false), 1)
                    Spacer(Modifier.width(1.dp).height(14.dp).background(Color.White.copy(alpha = 0.12f)))
                    Box(Modifier.tap(label = "Change server") { step = 0; error = ""; showPw = false }.size(28.dp), Alignment.Center) { Sym(Icons.Rounded.Close, 15, DimText) }
                }
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Field("Username", user, { user = it }, Icons.Rounded.Person, KeyboardType.Text, ImeAction.Next, type = ContentType.Username) { pwFocus.requestFocus() }
                    Field("Password", pw, { pw = it }, Icons.Rounded.Lock, KeyboardType.Password, ImeAction.Go, Modifier.focusRequester(pwFocus), !showPw, ContentType.Password, {
                        Box(Modifier.tap(label = if (showPw) "Hide password" else "Show password") { showPw = !showPw }.size(40.dp), Alignment.Center) { Sym(if (showPw) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, 20, DimText) }
                    }) { signIn() }
                }
                Err(error)
                Btn(btnMsg ?: if (busy) "Signing in…" else "Sign in", Modifier.offset(x = shake.value.dp), kind = if (btnMsg == null) BtnKind.primary else BtnKind.danger, busy = busy) { signIn() }
            }
        }
    }
}

@Composable
private fun Err(t: String) = Txt(t, q(14, Danger, TextAlign.Center), Modifier.fillMaxWidth().padding(vertical = 10.dp).heightIn(min = 20.dp))

/** the app's rounded text field; typed names use the system font (Questrial's j looks like an i) */
@Composable
fun Field(hint: String, value: String, change: (String) -> Unit, icon: ImageVector?, keyboard: KeyboardType = KeyboardType.Text, action: ImeAction = ImeAction.Done, modifier: Modifier = Modifier,
          secret: Boolean = false, type: ContentType? = null, trailing: (@Composable () -> Unit)? = null, done: () -> Unit = {}) {
    var focus by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().height(50.dp).background(SurfaceHi, CircleShape).border(1.dp, if (focus) Pink.copy(alpha = 0.45f) else Color.Transparent, CircleShape).padding(start = 16.dp, end = if (trailing == null) 16.dp else 4.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        if (icon != null) Sym(icon, 20, if (focus) Pink else DimText)
        BasicTextField(value, change, modifier.weight(1f).onFocusChanged { focus = it.isFocused }.semantics { contentDescription = hint; if (type != null) contentType = type }, singleLine = true,
            textStyle = TextStyle(Pink, 17.sp), cursorBrush = SolidColor(Pink), visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = keyboard, imeAction = action), keyboardActions = KeyboardActions { done() },
            decorationBox = { inner -> Box(contentAlignment = Alignment.CenterStart) { if (value.isEmpty()) Txt(hint, TextStyle(hex(0x6F6262), 17.sp), lines = 1); inner() } })
        trailing?.invoke()
    }
}
