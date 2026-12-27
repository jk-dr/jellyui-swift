package app.monarth.android

import kotlinx.serialization.encodeToString
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.core.content.edit

/** Every setting, kept on the phone (the same names and defaults as on iPhone). */
object Settings {
    var homeContinue by Pref("s.homeContinue", true)
    var homeLibraries by Pref("s.homeLibraries", true)
    var homeGenres by Pref("s.homeGenres", true)
    var homeTrending by Pref("s.homeTrending", true)
    var backdrops by Pref("s.backdrops", true)
    var autoNext by Pref("s.autoNext", true)
    var maxBitrate by Pref("s.maxBitrate", 120_000_000)
    /** the same on mobile data */
    var dataBitrate by Pref("s.dataBitrate", 4_000_000)
    var skipBack by Pref("s.skipBack", 10)
    var skipFwd by Pref("s.skipFwd", 30)
    var segIntro by Pref("s.segIntro", "ask")
    var segOutro by Pref("s.segOutro", "ask")
    var segRecap by Pref("s.segRecap", "none")
    var segPreview by Pref("s.segPreview", "none")
    var subMode by Pref("s.subMode", "default")
    var subLang by Pref("s.subLang", "")
    var subSize by Pref("s.subSize", 20)
    var subBold by Pref("s.subBold", false)
    var subBackground by Pref("s.subBackground", false)
    var subOffset by Pref("s.subOffset", 0.0)
    var lyricsHidden by Pref("s.lyricsHidden", false)
    var crossfade by Pref("s.crossfade", true)
    /** the equaliser for every song that has none of its own */
    var eqOn by Pref("s.eqOn", false)
    private var eqText by Pref("s.eqBands", "")
    var eqBands: List<Double>
        get() = Eq.good(eqText.split(",").mapNotNull { it.toDoubleOrNull() }) ?: Eq.flat
        set(v) { eqText = v.joinToString(",") }
    /** and the songs' own, by id: the account's, kept on the server (EqSync). (Kept when the settings are reset: they belong to the songs.) */
    var eqSongs by mutableStateOf(runCatching { json.decodeFromString<Map<String, List<Double>>>(Prefs.string("eqSongs") ?: "{}") }.getOrDefault(emptyMap()).mapNotNull { (k, v) -> Eq.good(v)?.let { k to it } }.toMap())
        private set
    fun songEqs(all: Map<String, List<Double>>) { if (all == eqSongs) return; eqSongs = all; Prefs.set("eqSongs", json.encodeToString(all)); PlayerModel.equalise() }
    /** a song's own from now on, or (null) the one above again */
    fun ownEq(id: String, b: List<Double>?) { songEqs(if (b == null) eqSongs - id else eqSongs + (id to b)); EqSync.changed(id, b) }
    fun bands(id: String?): List<Double> = eqSongs[id] ?: if (eqOn) eqBands else Eq.flat
    var songCache by Pref("s.songCache", true)
    var songCacheMb by Pref("s.songCacheMb", 5120)
    var songCacheWifi by Pref("s.songCacheWifi", true)
    var songAhead by Pref("s.songAhead", 2)
    var dlBitrate by Pref("s.dlBitrate", 0)
    var dlWifiOnly by Pref("s.dlWifiOnly", true)
    var slideDelay by Pref("s.slideDelay", 5)

    /** the most a film may use on the network the phone is on now */
    var videoBitrate: Int
        get() = if (Net.metered) minOf(dataBitrate, maxBitrate) else maxBitrate
        set(v) { if (Net.metered) { dataBitrate = v; if (v > maxBitrate) maxBitrate = v } else maxBitrate = v }

    /** Every setting back to its default. What is saved on the phone, and the sign-in, are left alone. */
    fun reset() {
        homeContinue = true; homeLibraries = true; homeGenres = true; homeTrending = true; backdrops = true; autoNext = true
        maxBitrate = 120_000_000; dataBitrate = 4_000_000; skipBack = 10; skipFwd = 30
        segIntro = "ask"; segOutro = "ask"; segRecap = "none"; segPreview = "none"
        subMode = "default"; subLang = ""; subSize = 20; subBold = false; subBackground = false; subOffset = 0.0
        lyricsHidden = false; crossfade = true; eqOn = false; eqBands = Eq.flat; PlayerModel.equalise(); songCache = true; songCacheMb = 5120; songCacheWifi = true; songAhead = 2
        dlBitrate = 0; dlWifiOnly = true; slideDelay = 5
        Prefs.d.edit { Prefs.d.all.keys.filter { it.startsWith("s.") }.forEach { remove(it) } }
    }
}
