package app.monarth.android

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the full screen's parts stand in windows of all sizes. */
class FullPlanTest {
    private fun plan(w: Float, h: Float, fold: Fold? = null, wide: Wide = Wide.of(w.dp), cut: Float = 0f) = FullPlan.of(w, h, 28f, 24f, cut, 0f, wide, fold)
    private fun book(w: Float, h: Float, gap: Float = 0f) = Fold(((w - gap) / 2).dp, 0.dp, ((w + gap) / 2).dp, h.dp, false, true, true)
    private fun table(w: Float, h: Float, gap: Float = 0f) = Fold(0.dp, ((h - gap) / 2).dp, w.dp, ((h + gap) / 2).dp, true, true, true)

    /** the cover, the name and the buttons one under the other, all of them in the window */
    private fun FullPlan.fits(nameH: Float = NAME) {
        val s = stand(nameH); val under = if (small) s.art.bottom else s.name + nameH
        assertTrue("$kind: the cover starts at ${s.art.top}", s.art.top >= top)
        assertTrue("$kind: the buttons end at ${s.keys}", s.keys <= h - bottom)
        assertTrue("$kind: the bar at ${s.keys - keysHigh} meets the name at $under", s.keys - keysHigh >= under - 0.01f)
        assertTrue(s.art.left >= x && s.art.right <= x + W)
    }

    @Test fun phonesAreAsBefore() {
        for ((w, h) in listOf(411f to 914f, 360f to 640f, 320f to 711f, 412f to 732f)) {
            val p = plan(w, h); assertEquals(FullKind.phone, p.kind); assertFalse(p.row || p.small); assertEquals(null, p.pinned); assertEquals(0f, p.x, 0f); assertEquals(w, p.W, 0f)
            assertEquals(h * 0.27f, QGeo(h, 28f, 24f).lift, 0.001f)
        }
    }
    @Test fun uprightTablet() {
        val p = plan(800f, 1280f); assertEquals(FullKind.column, p.kind); assertEquals(560f, p.W, 0f); assertEquals(120f, p.x, 0f)
        assertEquals(FullKind.column, plan(701f, 841f).kind)
    }
    @Test fun twoParts() {
        val p = plan(1280f, 800f); assertEquals(FullKind.two, p.kind); assertEquals(480f, p.W, 0f); assertEquals(400f, p.stand(NAME).art.width, 0f)
        assertEquals(680f, p.pane.width, 0f); assertEquals(400f, p.toMiddle, 0f); p.fits()
        for ((w, h) in listOf(841f to 701f, 960f to 600f, 1024f to 1366f, 1920f to 1080f, 800f to 616f, 620f to 420f, 1280f to 360f)) {
            val q = plan(w, h); assertEquals(FullKind.two, q.kind); q.fits(); q.fits(100f)
            assertTrue(q.pane.left > q.x + q.W && q.pane.right <= w && q.pane.width in 240f..680f)
        }
        assertTrue(plan(1280f, 360f).small); assertFalse(plan(960f, 600f).small)
        val c = plan(1280f, 800f, cut = 40f); assertEquals(40f, c.x, 0f)
    }
    @Test fun halfOpen() {
        val b = plan(841f, 701f, book(841f, 701f, 20f)); assertEquals(FullKind.book, b.kind); b.fits()
        assertEquals(410.5f, b.x + b.W, 0.01f); assertTrue(b.pane.left >= 430.5f); assertEquals(0f, b.toMiddle, 0f)
        assertEquals(FullKind.book, plan(701f, 841f, book(701f, 841f)).kind)
        for ((w, h) in listOf(701f to 841f, 841f to 701f, 411f to 914f)) {
            val f = table(w, h, 10f); val t = plan(w, h, f); assertEquals(FullKind.table, t.kind); val s = t.stand(NAME)
            assertTrue(s.art.bottom <= f.top.value); assertTrue(t.pane.bottom <= f.top.value); assertTrue(s.name >= f.bottom.value); t.fits()
        }
        assertEquals(FullKind.phone, plan(411f, 914f, book(411f, 914f)).kind) // no half has room
        assertEquals(FullKind.two, plan(1280f, 400f, table(1280f, 400f)).kind)
    }
    @Test fun lowSplitScreen() {
        val p = plan(411f, 420f); assertTrue(p.row && p.small); assertEquals(0f, p.pinned!!, 0f)
        val g = QGeo(420f, 28f, 24f, 222 - (KEYS - KEYS_ROW)); assertTrue(g.H - g.lifted(1f) - g.foot - g.bottom >= g.top + 64) // the risen controls stay under the name
        for (h in listOf(200f, 300f, 420f)) { val q = QGeo(h, 28f, 24f, 166f); assertTrue(q.lift >= 1f); assertTrue(q.level(0f) == 0f); assertTrue(q.listY(1f).isFinite()) }
    }
    @Test fun swipesInTwoParts() {
        val p = plan(1280f, 800f); val pane = p.pane.center; val s = p.stand(NAME)
        assertEquals(Zone.none, p.zone(pane, true, 0f, NAME)); assertEquals(Zone.down, p.zone(pane, false, 400f, NAME))
        assertEquals(Zone.down, p.zone(s.art.center, true, 0f, NAME))
        val bar = Offset(p.mid, s.keys - 162 + 20); assertEquals(Zone.none, p.zone(bar, true, 0f, NAME)); assertEquals(Zone.down, p.zone(bar, true, 400f, NAME)); assertEquals(Zone.none, p.zone(bar + Offset(400f, 0f), false, 400f, NAME))
    }
    @Test fun theSameWordsStay() {
        val a = intArrayOf(0, 100, 300, 400); val b = intArrayOf(0, 60, 160, 220)
        assertEquals(110f, samePlace(a, b, 200f), 0.01f); assertEquals(0f, samePlace(a, b, 0f), 0f); assertEquals(220f, samePlace(a, b, 400f), 0.01f); assertEquals(5f, samePlace(a, intArrayOf(0, 1), 5f), 0f)
    }
}
