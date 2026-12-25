package app.monarth.android

import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.jsonArray
import android.graphics.Rect
import android.view.MenuItem
import android.view.Menu
import android.view.ActionMode
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.webkit.MimeTypeMap
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt

// EPUB pages, one at a time, in the reader's own type and colours.

enum class ReadTheme(val label: String, val bg: Long, val ink: Long, val link: Long) {
    night("Night", 0x0C0C0E, 0xD6D3D0, 0xF8CCCC), grey("Grey", 0x2C2C30, 0xDEDCE0, 0xF8CCCC), sepia("Sepia", 0xF3E9D6, 0x3F3222, 0x8A4B32), paper("Paper", 0xFBFBF9, 0x1B1B1D, 0x9A3B4A);
    val dark: Boolean get() = this == night || this == grey
}
/** Android's own typefaces (`face`: the system's name for it) */
enum class ReadFont(val label: String, val css: String, val face: String) {
    serif("Serif", "serif", "serif"), sans("Sans", "system-ui, sans-serif", "sans-serif"), light("Light", "sans-serif-light, sans-serif", "sans-serif-light"), narrow("Narrow", "sans-serif-condensed, sans-serif", "sans-serif-condensed"),
    round("Casual", "casual, sans-serif", "casual"), type("Typewriter", "serif-monospace, monospace", "serif-monospace"), book("Book’s own", "", "")
}
/** How the words are set: `lines` 0 close, 1 normal, 2 open; `margin` 0 narrow, 1 normal, 2 wide. */
data class ReadLook(val theme: ReadTheme = ReadTheme.night, val font: ReadFont = ReadFont.serif, val size: Int = 115, val lines: Int = 1, val margin: Int = 1, val bold: Boolean = false, val justify: Boolean = false) {
    val side: Int get() = listOf(16, 26, 42)[margin.coerceIn(0, 2)]
    val line: String get() = listOf("1.35", "1.55", "1.85")[lines.coerceIn(0, 2)]
    /** the width of the column on a wide screen */
    val column: Int get() = listOf(760, 680, 560)[margin.coerceIn(0, 2)]
}

/** The styles laid over the book's own: `top` and `bottom` are the room kept for the phone's bars (dp). */
fun readerCss(l: ReadLook, top: Int, bottom: Int): String {
    val c = { v: Long -> "#%06x".format(v) }; val f = l.font; val m = l.side; val w = l.column
    return """
        html{height:100vh!important;margin:0!important;padding:0!important;background:transparent!important;overflow:visible!important}
        body{box-sizing:border-box!important;height:100vh!important;width:100vw!important;max-width:none!important;margin:0!important;padding:${top + 54}px ${m}px ${bottom + 40}px!important;overflow:visible!important;column-width:calc(100vw - ${m * 2}px)!important;column-gap:${m * 2}px!important;column-fill:auto!important;background:transparent!important;color:${c(l.theme.ink)}!important;line-height:${l.line};overflow-wrap:break-word;-webkit-hyphens:auto;hyphens:auto${if (f.css.isEmpty()) "" else ";font-family:${f.css}!important"}}
        body *{${if (f.css.isEmpty()) "" else "font-family:inherit!important;"}background-color:transparent!important;color:inherit!important;max-width:100%!important}
        ${if (l.lines == 1) "" else "p,li,blockquote,dd,div{line-height:${l.line}!important}"}
        ${if (l.justify) "p,li,blockquote,dd{text-align:justify!important}" else ""}
        ${if (l.bold) "body,p,li,blockquote,dd,span{font-weight:700!important}" else ""}
        pre,code,pre *,code *{font-family:monospace!important;white-space:pre-wrap!important}
        a,a *{color:${c(l.theme.link)}!important;text-decoration:none}
        img,svg,video{max-width:100%!important;max-height:calc(100vh - ${top + bottom + 110}px)!important;object-fit:contain;break-inside:avoid}
        @media(min-width:${w + 52}px){body{padding-left:calc(50vw - ${w / 2}px)!important;padding-right:calc(50vw - ${w / 2}px)!important;column-width:${w}px!important;column-gap:calc(100vw - ${w}px)!important}}
        h1,h2,h3,h4{break-after:avoid;line-height:1.25;hyphens:none;-webkit-hyphens:none} p{orphans:2;widows:2}
    """.trimIndent()
}

/** For the scripts that deal in passages: the part's text (T) and its pieces (N), a range of some of its characters, where a range
 *  starts, how many characters come before a place, and the words of a passage. */
private const val TOOLS = """
var B=document.body,N=[],T='';(function(){var w=document.createTreeWalker(B,4),n;while(n=w.nextNode()){N.push([n,T.length]);T+=n.data}})();
function R(a,b){var r=document.createRange(),s=0;for(var i=0;i<N.length;i++){var n=N[i][0],o=N[i][1],e=o+n.data.length;if(!s&&a<e){r.setStart(n,Math.max(0,a-o));s=1}if(s&&b<=e){r.setEnd(n,Math.max(0,b-o));return r}}return null}
function X(r){var q=r.getClientRects(),x=q.length?q[0]:r.getBoundingClientRect();return x.left+window.scrollX}
function O(n,o){var p=document.createRange();p.selectNodeContents(B);p.setEnd(n,o);return p.toString().length}
function S(a,b){var o='';for(var i=0;i<N.length;i++){var n=N[i][0],k=N[i][1],e=k+n.data.length;if(e<=a||k>=b)continue;if(getComputedStyle(n.parentElement).display!='inline')o+=' ';o+=n.data.slice(Math.max(0,a-k),b-k)}return o}
"""

/** how many pages a part has, from how wide its columns came out (the last one has no margin after it) */
fun pageCount(wide: Double, step: Double): Int = if (step <= 0) 1 else maxOf(1, ceil((wide - 4) / step).toInt())
/** the page that is `f` of the way through a part */
fun pageAt(f: Double, pages: Int): Int = (f * pages).roundToInt().coerceIn(0, maxOf(0, pages - 1))

/** The addresses the pages have in the web view: https, so nothing on the phone is open to a book. The book's own id is in them, or a
 *  picture of the same name could come from another book. */
private const val HOST = "appassets.androidplatform.net"

/** Nothing in a book reaches out to the internet, and its own scripts never run (the app's do: they don't come from the page). */
private const val RULES = "default-src 'none'; img-src 'self' data: blob:; style-src 'self' 'unsafe-inline' data:; font-src 'self' data:; media-src 'self' data:; script-src 'none'; connect-src 'none'; frame-src 'none'; object-src 'none'; base-uri 'self'; form-action 'none'"

private enum class Touch { none, waiting, dragging, held, off }

class EpubPager(private val ctx: Context, val book: Epub) {
    var part by mutableIntStateOf(0); private set
    var page by mutableIntStateOf(0); private set
    var pages by mutableIntStateOf(1); private set
    var ready by mutableStateOf(false); private set
    val partPlace: Double get() = if (pages > 1) page / pages.toDouble() else 0.0
    /** while a part is coming in, where in it the reader is headed */
    val place: Double get() = book.whole(part, if (ready) partPlace else when (val g = goal) { is Goal.At -> g.f; Goal.Last -> 1.0; else -> 0.0 })
    /** the very last page of the last part */
    val atEnd: Boolean get() = ready && part == book.parts.size - 1 && page == pages - 1
    var onTap: () -> Unit = {}
    var onMove: () -> Unit = {}
    /** the system took the web view's process away */
    var onGone: () -> Unit = {}
    /** a jump to somewhere else in the book is about to happen (a link inside it) */
    var onJump: () -> Unit = {}
    /** a passage was chosen to be highlighted; one already highlighted was tapped */
    var onLight: (BookNote) -> Unit = {}
    var onNote: (BookNote) -> Unit = {}
    /** this book's highlights */
    var lights: List<BookNote> = emptyList(); set(v) { val n = v.filter { it.isLight }; if (n != field) { field = n; if (ready) scope.launch { paint(front) } } }
    /** pages turn with a fade, not a slide */
    var fades = false

    /** where in the part to stand once it is laid out */
    private sealed interface Goal { class At(val f: Double) : Goal; data object Last : Goal; class Anchor(val name: String) : Goal; class Chars(val a: Int, val b: Int) : Goal; class Found(val pattern: String, val nth: Int) : Goal }
    /** what a search led to, marked on its page */
    private var found: IntRange? = null
    private var goal: Goal = Goal.At(0.0)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val dp = ctx.resources.displayMetrics.density
    private val base = "/b/${book.root.parentFile?.name}/"
    private var css = ""
    private var turning = false
    private var run = 0
    private var slide: ValueAnimator? = null

    // Two sheets: the one being read, and one under it where the next part is laid out before it is shown
    private var front = Sheet(); private var back = Sheet()
    val host: FrameLayout = object : FrameLayout(ctx) {
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); if (ready) { goal = Goal.At(partPlace); again() } }
    }.apply {
        addView(back); addView(front)
        clipChildren = true
        setOnApplyWindowInsetsListener { _, _ -> WindowInsets.CONSUMED } // the margins are in the styles already
    }

    fun close() { scope.cancel(); slide?.cancel(); host.removeAllViews(); front.destroy(); back.destroy() }

    // MARK: moving

    fun open(p: Int, f: Double) = load(p, Goal.At(f), 0)
    fun open(m: Epub.Mark) = to(m.part, m.anchor?.let { Goal.Anchor(it) } ?: Goal.At(0.0))
    fun open(n: BookNote) = to(n.part, n.start?.let { Goal.Chars(it, n.end ?: (it + 1)) } ?: Goal.At(n.partPlace))
    fun open(pattern: String, nth: Int, p: Int) = to(p, Goal.Found(pattern, nth))
    fun go(whole: Double) { val (p, f) = book.place(whole); to(p, Goal.At(f)) }
    private fun to(p: Int, g: Goal) { if (p == part && ready) { goal = g; slide?.cancel(); scope.launch { stand(front); if (g is Goal.Found) paint(front) } } else load(p, g, 0) }

    fun turn(d: Int) {
        if (!ready || turning) return
        if (page + d in 0 until pages) { pace(d); page += d; if (fades) fade() else glide(); onMove() } else cross(d)
    }
    private fun fade() {
        val s = front
        slide?.cancel()
        s.animate().alpha(0f).setDuration(110).withEndAction { s.scrollTo((page * s.step).roundToInt(), 0); s.animate().alpha(1f).setDuration(130).start() }.start()
    }

    // MARK: how fast it is read

    private var turned = 0L
    /** seconds for each byte of a part, learnt from the pages turned one by one */
    private var perByte = Prefs.double("readPace")
    private fun pace(d: Int) {
        val now = android.os.SystemClock.elapsedRealtime(); val took = (now - turned) / 1000.0; val before = turned
        turned = now
        if (d != 1 || before == 0L || pages < 2 || took <= 4 || took >= 180) return // skimmed, or put down
        val v = took / (book.sizes[part] / pages)
        perByte = if (perByte > 0) perByte * 0.85 + v * 0.15 else v
        Prefs.set("readPace", perByte)
    }
    /** minutes left in this part (null until enough has been read to say) */
    val minutesLeft: Int? get() = if (perByte > 0) ceil(book.sizes[part] * (1 - (page + 1.0) / pages) * perByte / 60).toInt() else null
    /** into the part before or after: the old page slides away as the new one comes in */
    private fun cross(d: Int) {
        if (!ready || turning || part + d !in book.parts.indices) return
        turning = true
        load(part + d, if (d > 0) Goal.At(0.0) else Goal.Last, d)
    }

    private fun load(p: Int, g: Goal, way: Int) {
        if (p !in book.parts.indices) return
        val mine = ++run
        if (way == 0) turning = false
        ready = false; part = p; goal = g; found = null
        slide?.cancel()
        host.bringChildToFront(front)
        if (way == 0) { front.animate().cancel(); front.translationX = 0f; front.alpha = 1f }
        val s = back
        s.stopLoading(); s.animate().cancel(); s.alpha = 1f; s.translationX = 0f; s.visibility = View.VISIBLE
        val u = address(book.parts[p])
        s.want = Uri.parse(u).path ?: ""
        s.arrived = { scope.launch { layout(s, mine); if (mine == run) appear(way) } }
        s.loadUrl(u)
    }
    private fun address(f: File): String = "https://$HOST$base" + f.path.removePrefix(book.root.path + "/").split("/").joinToString("/") { Uri.encode(it) }

    // MARK: laying out

    fun style(l: ReadLook) {
        val t = l.theme
        dark = t.dark
        css = readerCss(l, Insets.top.value.roundToInt(), Insets.bottom.value.roundToInt())
        val c = (0xFF000000 or t.bg).toInt()
        host.setBackgroundColor(c)
        for (s in listOf(front, back)) { s.setBackgroundColor(c); s.settings.textZoom = l.size }
        if (ready) { goal = Goal.At(partPlace); again() }
    }
    private var dark = true

    // MARK: highlights

    /** Marks laid behind the words of this part's highlights (and of what was searched for): boxes of the app's own, outside the
     *  book's text. (The browser's own way of colouring a passage isn't in every phone's web view.) */
    private suspend fun paint(s: Sheet) {
        val mine = lights.filter { it.part == part }.map { "[${it.start},${it.end}]" } ; val f = found
        s.js("""(function(){document.querySelectorAll('.jh').forEach(function(x){x.remove()});var L=[${mine.joinToString(",")}],F=${if (f == null) "null" else "[${f.first},${f.last + 1}]"};if(!L.length&&!F)return 0;$TOOLS
            function P(a,b,i,c){for(var k=0;k<N.length;k++){var n=N[k][0],o=N[k][1],e=o+n.data.length;if(e<=a||o>=b||!n.data.trim())continue;var r=document.createRange();r.setStart(n,Math.max(0,a-o));r.setEnd(n,Math.min(n.data.length,b-o));var q=r.getClientRects();
            for(var j=0;j<q.length;j++){if(q[j].width<1)continue;var x=document.createElementNS('http://www.w3.org/1999/xhtml','div');x.setAttribute('class','jh');x.setAttribute('data-i',i);x.setAttribute('style','position:absolute;z-index:-1;pointer-events:none;border-radius:2px;left:'+(q[j].left+window.scrollX)+'px;top:'+(q[j].top+window.scrollY)+'px;width:'+q[j].width+'px;height:'+q[j].height+'px;background:'+c);document.documentElement.appendChild(x)}}}
            L.forEach(function(l,i){P(l[0],l[1],i,'rgba(255,196,60,${if (dark) 0.34 else 0.5})')});if(F)P(F[0],F[1],-1,'rgba(240,130,150,0.55)');return document.querySelectorAll('.jh').length})()""")?.let { DebugLog.log("book", "marks $it") }
    }
    /** the words chosen on the page become a highlight */
    private suspend fun light(s: Sheet) {
        val r = s.js("(function(){$TOOLS var s=getSelection();if(!s.rangeCount||s.isCollapsed)return null;var g=s.getRangeAt(0),a=O(g.startContainer,g.startOffset),b=O(g.endContainer,g.endOffset),w=/[\\p{L}\\p{N}]/u;while(a>0&&w.test(T[a])&&w.test(T[a-1]))a--;while(b<T.length&&w.test(T[b-1])&&w.test(T[b]))b++;var x=X(g),t=S(a,b);s.removeAllRanges();return [a,b,x,t]})()")
            ?.let { runCatching { json.parseToJsonElement(it).jsonArray.map { e -> e.jsonPrimitive.content } }.getOrNull() } ?: return
        val a = r.getOrNull(0)?.toDoubleOrNull()?.toInt() ?: return; val b = r.getOrNull(1)?.toDoubleOrNull()?.toInt() ?: return
        if (b <= a) return
        val f = ((r.getOrNull(2)?.toDoubleOrNull() ?: 0.0) / (s.step / dp)).toInt().coerceIn(0, pages - 1) / pages.toDouble()
        onLight(BookNote(part = part, partPlace = f, place = book.whole(part, f), text = Epub.tidy(r.getOrNull(3) ?: "", 300), start = a, end = b))
    }
    /** the first words on this page, to know a bookmark by */
    suspend fun opening(): String {
        val r = front.js("(function(){$TOOLS for(var y=${Insets.top.value.roundToInt() + 62};y<innerHeight-60;y+=14){var c=document.caretRangeFromPoint(innerWidth*0.12,y);if(c&&c.startContainer.nodeType==3){var t=c.startContainer,f=c.startOffset;while(f>0&&!/\\s/.test(t.data[f-1]))f--;var k=O(t,f);return S(k,k+160)}}return ''})()")
        return Epub.tidy(r?.let { runCatching { json.decodeFromString<String>(it) }.getOrNull() } ?: "", 90)
    }

    private fun again() { val mine = ++run; slide?.cancel(); scope.launch { layout(front, mine) } }

    private suspend fun layout(s: Sheet, mine: Int) {
        while (host.width == 0) delay(16)
        val used = css
        s.js("""(function(){var d=document,h=d.head||d.documentElement,ns='http://www.w3.org/1999/xhtml',x=d.getElementById('jx');if(x)x.remove();
            if(!d.getElementById('jv')){d.querySelectorAll('meta[name=viewport]').forEach(function(y){y.remove()});var m=d.createElementNS(ns,'meta');m.id='jv';m.setAttribute('name','viewport');m.setAttribute('content','width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no');h.appendChild(m)}
            var s=d.getElementById('js');if(!s){s=d.createElementNS(ns,'style');s.id='js';h.appendChild(s)}s.textContent=${quoted(css)};return 1})()""")
        // the new width takes effect a moment after the page is told of it
        var wide = 0.0; var step = 0.0; var k = dp.toDouble()
        for (n in 0 until 25) {
            delay(30)
            if (mine != run) return
            val a = s.js("[window.innerWidth,Math.max(document.documentElement.scrollWidth,document.body?document.body.scrollWidth:0),document.body?document.body.getBoundingClientRect().width:0,window.devicePixelRatio]")
                ?.trim('[', ']')?.split(",")?.mapNotNull { it.toDoubleOrNull() } ?: continue
            if (a.size != 4) continue
            step = if (a[2] > 0) a[2] else a[0]; if (a[3] > 0) k = a[3]
            if (abs(a[0] * k - host.width) < 4 * k && a[1] == wide) break
            wide = a[1]
        }
        if (mine != run) return
        if (used != css) return layout(s, mine) // the colours or the type changed meanwhile
        if (step <= 0) step = host.width / k
        val n = pageCount(wide, step)
        pages = n; s.step = (step * k).toFloat()
        // the last page keeps its right margin: something at the far side of it makes the part that wide
        s.js("(function(){var d=document,x=d.createElementNS('http://www.w3.org/1999/xhtml','div');x.id='jx';x.setAttribute('style','position:absolute;top:0;width:1px;height:1px;left:${n * step - 1}px');d.documentElement.appendChild(x);return 1})()")
        stand(s)
        if (mine != run) return
        paint(s)
        if (mine != run) return
        ready = true
        DebugLog.log("book", "part ${part + 1}/${book.parts.size} page ${page + 1}/$pages")
    }
    private fun quoted(s: String) = kotlinx.serialization.json.JsonPrimitive(s).toString().replace("</", "<\\/")

    private suspend fun stand(s: Sheet) {
        val step = s.step / dp
        page = when (val g = goal) {
            Goal.Last -> pages - 1
            is Goal.At -> pageAt(g.f, pages)
            is Goal.Anchor -> { val q = quoted(g.name)
                val x = s.js("(function(){var e=document.getElementById($q)||document.getElementsByName($q)[0];return e?e.getBoundingClientRect().left+window.scrollX:0})()")?.toDoubleOrNull() ?: 0.0
                (x / step).toInt().coerceIn(0, pages - 1) }
            is Goal.Chars -> ((s.js("(function(){$TOOLS var r=R(${g.a},${g.b});return r?X(r):0})()")?.toDoubleOrNull() ?: 0.0) / step).toInt().coerceIn(0, pages - 1)
            is Goal.Found -> {
                val r = s.js("(function(){$TOOLS var e=new RegExp(${quoted(g.pattern)},'gi'),m,l=null,i=0;while((m=e.exec(T))&&m[0].length){l=m;if(i++==${g.nth})break}if(!l)return null;var r=R(l.index,l.index+l[0].length);return [r?X(r):0,l.index,l.index+l[0].length]})()")
                    ?.trim('[', ']')?.split(",")?.mapNotNull { it.toDoubleOrNull() }
                if (r?.size == 3) { found = r[1].toInt() until r[2].toInt() }
                ((r?.firstOrNull() ?: 0.0) / step).toInt().coerceIn(0, pages - 1)
            }
        }
        goal = Goal.At(partPlace)
        // (asked of the page itself: the view only knows how far it can scroll once it has been drawn)
        s.js("window.scrollTo(${page * step},0)")
        s.drawn()
        onMove()
    }

    private fun appear(way: Int) {
        val old = front; val new = back
        front = new; back = old
        val w = host.width.toFloat() * way
        fun done() { old.animate().cancel(); old.visibility = View.INVISIBLE; old.translationX = 0f; old.alpha = 1f; host.bringChildToFront(new); turning = false }
        if (way == 0 || fades) old.animate().alpha(0f).setDuration(if (way == 0) 180 else 220).withEndAction { done() }.start()
        else {
            new.translationX = w + old.translationX
            new.animate().translationX(0f).setDuration(300).setInterpolator(DecelerateInterpolator(1.6f)).start()
            old.animate().translationX(-w).setDuration(300).setInterpolator(DecelerateInterpolator(1.6f)).withEndAction { done() }.start()
        }
    }

    // MARK: touches

    /** to the page it should be on, from wherever the finger left it */
    private fun glide() {
        val s = front; val to = (page * s.step).roundToInt()
        slide?.cancel()
        if (s.translationX != 0f) s.animate().translationX(0f).setDuration(220).setInterpolator(DecelerateInterpolator()).start()
        if (s.scrollX == to) return
        slide = ValueAnimator.ofInt(s.scrollX, to).apply { duration = 280; interpolator = DecelerateInterpolator(1.6f); addUpdateListener { s.scrollTo(it.animatedValue as Int, 0) }; start() }
    }
    private var from = 0; private var over = 0f; private var first = 0
    private fun dragStart(s: Sheet) { slide?.cancel(); s.animate().cancel(); s.alpha = 1f; from = s.scrollX; first = page; over = 0f }
    private fun drag(s: Sheet, dx: Float) {
        val end = (pages - 1) * s.step; val x = from - dx
        s.scrollTo(x.coerceIn(0f, end).roundToInt(), 0)
        over = if (x < 0) x else if (x > end) x - end else 0f
        s.translationX = -over * 0.45f // past the ends it gives way less
    }
    private fun dragEnd(s: Sheet, v: Float) {
        val fast = 350 * dp
        if (over > 0 && (over > 54 * dp || v < -fast) && v < fast && part + 1 < book.parts.size) { page = pages - 1; cross(1); return }
        if (over < 0 && (over < -54 * dp || v > fast) && v > -fast && part > 0) { page = 0; cross(-1); return }
        val at = s.scrollX / s.step
        val p = (if (v < -fast) first + 1 else if (v > fast) first - 1 else at.roundToInt()).coerceIn(first - 1, first + 1).coerceIn(0, pages - 1)
        val moved = p != page
        if (moved) pace(p - page)
        page = p; glide()
        if (moved) onMove()
    }

    private fun tapped(s: Sheet, x: Float, y: Float) { scope.launch {
        // words were picked out: this tap lets go of them. A link takes its own tap.
        val a = s.js("(function(){var g=window.getSelection();if(g&&!g.isCollapsed){g.removeAllRanges();return '-'}var e=document.elementFromPoint(${x / dp},${y / dp}),a=e&&e.closest?e.closest('a'):null;" +
            // a highlight offers what to do with it
            "if(!a){var h=document.querySelectorAll('.jh');for(var i=0;i<h.length;i++){var q=h[i].getBoundingClientRect();if(h[i].getAttribute('data-i')>=0&&${x / dp}>=q.left&&${x / dp}<=q.right&&${y / dp}>=q.top&&${y / dp}<=q.bottom)return '#'+h[i].getAttribute('data-i')}return ''}" +
            "var h=a.getAttribute('href')||a.getAttributeNS('http://www.w3.org/1999/xlink','href');if(!h)return '';try{return new URL(h,document.baseURI).href}catch(x){return ''}})()")
        val link = a?.let { runCatching { json.decodeFromString<String>(it) }.getOrNull() } ?: ""
        if (link == "-") return@launch
        if (link.startsWith("#")) { lights.filter { it.part == part }.getOrNull(link.drop(1).toIntOrNull() ?: -1)?.let { onNote(it) }; return@launch }
        if (link.isNotEmpty()) follow(Uri.parse(link)) else if (x < s.width * 0.27f) turn(-1) else if (x > s.width * 0.73f) turn(1) else onTap()
    } }
    private fun follow(u: Uri) {
        if (u.host == HOST) {
            val f = fileOf(u) ?: return
            val i = book.parts.indexOfFirst { it.path == f.path }
            if (i >= 0) { onJump(); open(Epub.Mark(-1, "", i, u.fragment?.takeIf { it.isNotEmpty() }, 0)) }
        } else if (u.scheme == "http" || u.scheme == "https") runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, u).addCategory(Intent.CATEGORY_BROWSABLE)) }
    }

    // MARK: the book's files

    private fun fileOf(u: Uri): File? {
        val p = u.path ?: return null
        if (u.host != HOST || !p.startsWith(base)) return null
        return runCatching { File(book.root, p.removePrefix(base)).canonicalFile }.getOrNull()?.takeIf { book.inside(it) && it.isFile }
    }
    /** What the web view gets for an address: a file in the book's own folder, or nothing. */
    private fun answer(u: Uri): WebResourceResponse {
        fun no(code: Int) = WebResourceResponse("text/plain", "utf-8", code, "No", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        val f = fileOf(u) ?: return no(404)
        val ext = f.extension.lowercase()
        val h = mapOf("Content-Security-Policy" to RULES, "X-Content-Type-Options" to "nosniff")
        return runCatching {
            if (ext in listOf("xhtml", "html", "htm", "xml") || book.parts.any { it.path == f.path } && ext != "svg") {
                val d = f.readBytes()
                // a page with a slip in its XML would show only an error: it is read the forgiving way
                val strict = ext != "html" && ext != "htm" && XNode.clean(d)
                return WebResourceResponse(if (strict) "application/xhtml+xml" else "text/html", pageCharset(d), 200, "OK", h, ByteArrayInputStream(d))
            }
            val kind = when (ext) {
                "css" -> "text/css"; "svg" -> "image/svg+xml"; "ttf" -> "font/ttf"; "otf" -> "font/otf"; "woff" -> "font/woff"; "woff2" -> "font/woff2"; "js", "mjs" -> return no(403)
                else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
            }
            WebResourceResponse(kind, null, 200, "OK", h, f.inputStream())
        }.getOrElse { no(404) }
    }

    // MARK: a sheet

    @SuppressLint("ClickableViewAccessibility", "SetJavaScriptEnabled", "ViewConstructor")
    private inner class Sheet : WebView(ctx) {
        var want = ""
        var arrived: () -> Unit = {}
        /** how far apart the pages are, px */
        var step = 1f
        private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        private var x0 = 0f; private var y0 = 0f; private var at = 0L
        private var touch = Touch.none
        private var speed: VelocityTracker? = null

        init {
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            isHorizontalScrollBarEnabled = false; isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER
            settings.apply {
                javaScriptEnabled = true // for the app's own few lines: RULES keeps the book's from running
                allowFileAccess = false; allowContentAccess = false; domStorageEnabled = false; setGeolocationEnabled(false)
                cacheMode = WebSettings.LOAD_NO_CACHE; setSupportZoom(false); builtInZoomControls = false; useWideViewPort = false; loadWithOverviewMode = false
                setSupportMultipleWindows(false); javaScriptCanOpenWindowsAutomatically = false
            }
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse = answer(r.url)
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = true // links are followed in `tapped`
                override fun onPageFinished(v: WebView, url: String) { if (want.isNotEmpty() && Uri.parse(url).path == want) { want = ""; arrived() } }
                override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean { DebugLog.log("book", "web view gone"); scope.launch { onGone() }; return true }
            }
        }

        suspend fun js(s: String): String? = withTimeoutOrNull(3000) { suspendCancellableCoroutine { c -> evaluateJavascript(s) { if (c.isActive) c.resume(it) } } }?.takeIf { it != "null" }
        /** holding a word offers Highlight beside Copy */
        override fun startActionMode(callback: ActionMode.Callback, type: Int): ActionMode? = super.startActionMode(object : ActionMode.Callback2() {
            private val mine = 0x6A68
            private fun put(m: Menu) { if (m.findItem(mine) == null) m.add(Menu.NONE, mine, 0, "Highlight").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS) }
            override fun onCreateActionMode(mode: ActionMode, menu: Menu) = callback.onCreateActionMode(mode, menu).also { if (it) put(menu) }
            override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean { val r = callback.onPrepareActionMode(mode, menu); put(menu); return r }
            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                if (item.itemId != mine) return callback.onActionItemClicked(mode, item)
                scope.launch { light(this@Sheet); mode.finish() }
                return true
            }
            override fun onDestroyActionMode(mode: ActionMode) = callback.onDestroyActionMode(mode)
            override fun onGetContentRect(mode: ActionMode, view: View, out: Rect) { if (callback is ActionMode.Callback2) callback.onGetContentRect(mode, view, out) else super.onGetContentRect(mode, view, out) }
        }, type)

        /** until what was just changed is ready to be seen */
        suspend fun drawn() { withTimeoutOrNull(500) { suspendCancellableCoroutine { c -> postVisualStateCallback(0, object : VisualStateCallback() { override fun onComplete(id: Long) { if (c.isActive) c.resume(Unit) } }) } } }

        /** The web view gets only what picks out words (press and hold); turning pages and taps are the app's. */
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x0 = e.x; y0 = e.y; at = e.eventTime
                    touch = if (ready && !turning && this === front) Touch.waiting else Touch.off
                    speed?.recycle(); speed = VelocityTracker.obtain().apply { addMovement(e) }
                    return if (touch == Touch.off) true else { super.onTouchEvent(e); true }
                }
                MotionEvent.ACTION_POINTER_DOWN -> { if (touch == Touch.waiting) { stopNative(e); touch = Touch.off }; if (touch != Touch.held) return true }
                MotionEvent.ACTION_MOVE -> {
                    speed?.addMovement(e)
                    if (touch == Touch.waiting) {
                        val far = hypot(e.x - x0, e.y - y0) > slop
                        if (e.eventTime - at >= ViewConfiguration.getLongPressTimeout()) touch = Touch.held
                        else if (far) { stopNative(e); touch = Touch.dragging; x0 = e.x; dragStart(this) }
                    }
                    if (touch == Touch.dragging) { if (ready) drag(this, e.x - x0); return true }
                    if (touch == Touch.off) return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val was = touch; touch = Touch.none
                    val v = speed?.run { addMovement(e); computeCurrentVelocity(1000); xVelocity } ?: 0f
                    speed?.recycle(); speed = null
                    when {
                        was == Touch.dragging -> { if (ready) dragEnd(this, if (e.actionMasked == MotionEvent.ACTION_UP) v else 0f); return true }
                        was == Touch.off || was == Touch.none -> return true
                        was == Touch.waiting && e.actionMasked == MotionEvent.ACTION_UP && e.eventTime - at < ViewConfiguration.getLongPressTimeout() -> { stopNative(e); tapped(this, e.x, e.y); return true }
                        else -> { super.onTouchEvent(e); if (ready) post { glide() }; return true } // picking out words may have moved the page a little
                    }
                }
            }
            return super.onTouchEvent(e)
        }
        private fun stopNative(e: MotionEvent) { val c = MotionEvent.obtain(e); c.action = MotionEvent.ACTION_CANCEL; super.onTouchEvent(c); c.recycle() }
    }
}
