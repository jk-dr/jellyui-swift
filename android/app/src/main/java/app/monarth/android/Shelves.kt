package app.monarth.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** One category of a library ("Comedy", "Top Rated"): a row on the library's page and, opened, a page of its own. */
class Shelf(val id: String, val title: String, val items: List<Item>)

/** the whole library, by name: the page behind "Everything A to Z" */
const val SHELF_ALL = "all"
/** how many of a category its row shows (all of them are on its page) */
const val SHELF_ROW = 20
/** a category with fewer than this is not worth a row */
private const val SHELF_MIN = 4

private fun mix(s: String): Long { var h = -0x340d631b7bdddcdbL; for (c in s) { h = h xor c.code.toLong(); h *= 0x100000001b3L }; h = h xor (h ushr 32); return h * -0x61c8864680b583ebL }

/** The library sorted into categories, made on the phone from each title's genres, score, year and length. A category's titles come
 *  in a different order each `day`, so the same few are not always in front; within a day the order stays. */
fun shelves(lib: List<Item>, movies: Boolean, day: Long): List<Shelf> {
    fun daily(l: List<Item>) = l.map { it to mix("$day${it.id}") }.sortedBy { it.second }.map { it.first }
    val out = ArrayList<Shelf>()
    fun add(id: String, title: String, l: List<Item>) { if (l.size >= SHELF_MIN && l.size < lib.size) out += Shelf(id, title, l) }
    add("new", if (movies) "Not Watched Yet" else "Not Started Yet", daily(lib.filter { it.userData?.played != true && (it.userData?.playbackPositionTicks ?: 0) == 0L && (it.userData?.playedPercentage ?: 0.0) == 0.0 }))
    add("top", "Top Rated", lib.filter { (it.communityRating ?: 0.0) >= 7.5 }.sortedByDescending { it.communityRating })
    val by = LinkedHashMap<String, MutableList<Item>>()
    for (it in lib) for (g in (it.genres ?: emptyList()).distinct()) if (g.isNotBlank() && g != "TV Movie") by.getOrPut(g) { ArrayList() } += it
    // (a genre every title has is still a category)
    by.entries.filter { it.value.size >= SHELF_MIN }.sortedWith(compareBy({ -it.value.size }, { it.key })).forEach { out += Shelf("g:" + it.key, it.key, daily(it.value)) }
    if (movies) add("short", "Under 90 Minutes", daily(lib.filter { it.seconds > 0 && it.seconds < 90 * 60 }))
    add("old", "Classics", daily(lib.filter { (it.productionYear ?: 9999) < 2000 }))
    return out
}

/** A category's name over its row: opens all of it. */
@Composable
fun ShelfHead(text: String, top: Dp = 34.dp, tap: () -> Unit) =
    Row(Modifier.padding(start = 28.dp, end = 28.dp, top = top).tap(label = "All of $text", action = tap), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        Txt(text, q(20, Pink, shadow = HEAD_SHADOW), Modifier.weight(1f, false), 1); Sym(Ic.chevronRight, 20, Pink.copy(alpha = 0.7f))
    }

/** Under the categories: the way to every title. */
@Composable
fun EverythingButton(count: Int, tap: () -> Unit) =
    Row(Modifier.padding(horizontal = 28.dp).padding(top = 34.dp).tap(label = "Everything A to Z", action = tap).fillMaxWidth().height(56.dp).background(Surface, RoundedCornerShape(16.dp)).padding(horizontal = 18.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Txt("Everything A to Z", q(17, Pink), Modifier.weight(1f), 1); Txt("$count", q(15, DimText)); Sym(Ic.chevronRight, 18, Pink.copy(alpha = 0.7f))
    }
