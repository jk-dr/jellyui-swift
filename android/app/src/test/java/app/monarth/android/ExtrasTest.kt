package app.monarth.android

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SERVER = "https://media.example.com"

/** The car's lists, what goes to a television, the covers' addresses, the shortcuts and the widget's colour. */
class ExtrasTest {
    private fun song(n: Int, album: String = "a1") = Item(id = "s$n", name = "Song $n", type = "Audio", artists = listOf("Artist"), albumId = album)
    private inner class Lists(val albumCount: Int = 3) : CarSource {
        override suspend fun quick() = (1..4).map { song(it) }
        override suspend fun enjoy() = (3..6).map { song(it) }
        override suspend fun recent() = listOf(song(9), song(9))
        override suspend fun favourites() = listOf(song(2))
        override suspend fun playlists(saved: Boolean) = if (saved) emptyList() else listOf(Item(id = "p1", name = "Morning", type = "Playlist", childCount = 1), Item(id = "p2", name = "Run", type = "Playlist", childCount = 12))
        override suspend fun albums(saved: Boolean) = if (saved) listOf(Item(id = "a1", name = "Kept", type = "MusicAlbum")) else (1..albumCount).map { Item(id = "a$it", name = "${"ABC1é"[it % 5]} album $it", type = "MusicAlbum", albumArtist = "Artist") }
        override suspend fun artists(saved: Boolean) = listOf(Item(id = "The | Band", name = "The Band", type = "MusicArtist"))
        override suspend fun savedSongs() = listOf(song(1), song(2))
        override suspend fun playlistSongs(id: String, saved: Boolean) = listOf(song(7))
        override suspend fun albumSongs(id: String, saved: Boolean) = if (saved) listOf(song(1)) else (1..3).map { song(it, id) }
        override suspend fun artistSongs(id: String, saved: Boolean) = if (id == "The | Band") listOf(song(5)) else emptyList()
        override suspend fun search(q: String) = listOf(Item(id = "a1", name = "Song album", type = "MusicAlbum"), song(1), Item(id = "f", name = "A film", type = "Movie"))
        override fun picture(it: Item): String? = "$SERVER/Items/${it.id}/Images/Primary"
    }
    private val tree = CarTree(Lists())

    @Test fun carTop() = runBlocking {
        val top = tree.children("root", true)!!
        assertEquals(listOf("home", "library", "saved"), top.map { it.id })
        assertTrue(top.size <= 4 && top.all { it.folder && it.icon != null })
        assertEquals("saved", tree.children("root", false)!!.first().id) // with no connection: what plays without one comes first
        assertEquals(listOf("Playlists", "Albums", "Artists", "Favourites"), tree.children("library", true)!!.map { it.title })
        assertEquals(listOf("Songs", "Playlists", "Albums", "Artists"), tree.children("saved", true)!!.map { it.title })
    }

    @Test fun carHome() = runBlocking {
        val l = tree.children("home", true)!!
        assertEquals(listOf("Quick Play", "You’ll Enjoy", "Recently downloaded"), l.map { it.group }.distinct())
        assertEquals("the same song in two rows has two ids", l.size, l.map { it.id }.toSet().size)
        assertTrue(l.none { it.folder })
        assertEquals("quick>s1", l[0].id)
    }

    @Test fun carIds() = runBlocking {
        for (parent in listOf("library", "saved")) for (n in tree.children(parent, true)!!) {
            assertEquals(n.id, tree.folder(n.id)?.id)
            for (x in tree.children(n.id, true)!!) if (x.folder) { assertEquals(x.id, tree.folder(x.id)?.id); assertTrue(x.id, tree.children(x.id, true)!!.isNotEmpty()) }
        }
        assertEquals("album|a2", CarTree.list("album|a2>s3")); assertEquals("s3", CarTree.songId("album|a2>s3"))
        assertNull(CarTree.list("s3")) // a plain song's id, as the app's own queue uses
        assertNull(tree.folder("nothing")); assertNull(tree.children("nothing", true)); assertNull(tree.children("album|", true))
    }

    @Test fun carLongList() = runBlocking {
        val long = CarTree(Lists(500))
        val l = long.children("albums", true)!!
        assertEquals(listOf("A", "B", "C", "É", "#"), l.map { it.title })
        assertEquals(500, l.sumOf { long.children(it.id, true)!!.size })
        assertEquals("T", CarTree.letter("The Tide")); assertEquals("#", CarTree.letter("...")); assertEquals("#", CarTree.letter("99"))
        assertEquals(listOf(4, 5, 6), CarTree.page((1..9).toList(), 1, 3)); assertEquals(9, CarTree.page((1..9).toList(), 0, Int.MAX_VALUE).size)
        assertTrue(CarTree.page((1..9).toList(), 3, Int.MAX_VALUE).isEmpty()); assertTrue(CarTree.page((1..9).toList(), -1, 3).isEmpty())
    }

    @Test fun carSearch() = runBlocking {
        val l = tree.found("song")
        assertEquals(listOf("search|song>s1", "album|a1"), l.map { it.id })
        fun i(n: String, t: String) = Item(id = "$t $n", name = n, type = t)
        val found = listOf(i("Blue Moon", "Audio"), i("Blue", "MusicAlbum"), i("Blue", "MusicArtist"), i("Blue", "Movie"))
        assertEquals("MusicArtist Blue", CarTree.best("blue", found)?.id)
        assertEquals("Audio Blue Moon", CarTree.best("Blue Moon", found)?.id)
        assertEquals("MusicAlbum Blue", CarTree.best("blue", found, "MusicAlbum")?.id)
        assertEquals("MusicArtist The Band", CarTree.best("band", listOf(i("Band Aid", "Audio"), i("The Band", "MusicArtist")))?.id)
        assertNull(CarTree.best("x", listOf(i("X", "Movie"))))
        assertEquals("beyonce and dont", CarTree.plain("Beyoncé & Don’t!"))
        assertEquals("Stand" to "Someone", CarTree.by("Stand by Someone")); assertNull(CarTree.by("by the sea")); assertNull(CarTree.by("Stand by "))
    }

    // MARK: covers

    @Test fun covers() {
        val u = "$SERVER/Items/1/Images/Primary?tag=x&maxWidth=600"
        val n = CoverName.of(u, SERVER, "key")!!
        assertFalse(n.contains("example")); assertEquals(u, CoverName.read("/$n", SERVER, "key"))
        assertEquals("the server moved: its pictures are asked for there", u.replace(SERVER, "http://10.0.0.2"), CoverName.read(n, "http://10.0.0.2", "key"))
        assertNull("an address made up by another app", CoverName.read(n, SERVER, "other"))
        assertNull(CoverName.read("abc/${n.substringAfter('/')}", SERVER, "key")); assertNull(CoverName.read("x", SERVER, "key")); assertNull(CoverName.read("a/%%%", SERVER, "key"))
        assertNull("never one that carries the sign-in", CoverName.of("$u&api_key=t", SERVER, "key")); assertNull(CoverName.of("file:///x", SERVER, "key"))
        assertEquals("https://i.example.org/a.jpg", CoverName.read(CoverName.of("https://i.example.org/a.jpg", SERVER, "key")!!, SERVER, "key"))
    }

    // MARK: the television

    private val file = MSource("m1", streams = listOf(MStream(2, "Subtitle", "eng", "English", isText = true), MStream(3, "Subtitle", null, "Pictures", isText = false)))

    @Test fun tvFilm() {
        val t = TvLogic.film(VSource("$SERVER/videos/1/master.m3u8?api_key=t", true, 1), "f1", file, "A film", "", null, 60.0, false) { "$SERVER$it?api_key=t" }
        assertEquals(TvLogic.HLS, t.type); assertEquals(60.0, t.seconds, 0.0)
        assertEquals(listOf(TvLogic.track(2)), t.tracks.map { it.id }) // (pictures are drawn into the film by the server)
        assertEquals("$SERVER/Videos/f1/m1/Subtitles/2/0/Stream.vtt?api_key=t", t.tracks[0].url)
        val live = TvLogic.film(VSource("u", false, 1), "c1", null, "News", "", null, 60.0, true) { it }
        assertEquals("video/mp4", live.type); assertEquals(0.0, live.seconds, 0.0); assertTrue(live.live && live.tracks.isEmpty())
    }

    @Suppress("UNCHECKED_CAST")
    @Test fun tvProfile() {
        fun list(p: Map<String, Any?>, k: String) = p[k] as List<Map<String, Any?>>
        val p = TvLogic.profile(8_000_000, burn = false)
        assertEquals("mp4,m4v", list(p, "DirectPlayProfiles")[0]["Container"]); assertEquals("h264", list(p, "DirectPlayProfiles")[0]["VideoCodec"])
        assertEquals("hls", list(p, "TranscodingProfiles")[0]["Protocol"])
        assertTrue(list(p, "SubtitleProfiles").none { it["Method"] == "Encode" })
        assertTrue(list(TvLogic.profile(8_000_000, true, 1), "DirectPlayProfiles").isEmpty())
        assertTrue(list(TvLogic.profile(8_000_000, true), "SubtitleProfiles").any { it["Format"] == "pgssub" })
        assertEquals(1, TvLogic.convert(0, 2)); assertEquals(0, TvLogic.convert(0, -1)); assertEquals(2, TvLogic.convert(2, 1))
    }

    @Test fun tvSongAndPicture() {
        val s = TvLogic.song(song(1).copy(album = "Album", runTimeTicks = 1_200_000_000), "u", null, false)
        assertEquals(listOf("audio/mpeg", "Song 1", "Artist", "Album"), listOf(s.type, s.title, s.line, s.album)); assertTrue(s.music); assertEquals(120.0, s.seconds, 0.0)
        assertEquals("$SERVER/a?x=1&api_key=t", TvLogic.picture("$SERVER/a?x=1", SERVER, "t")); assertEquals("$SERVER/a?api_key=t", TvLogic.picture("$SERVER/a", SERVER, "t"))
        assertEquals("the sign-in goes nowhere else", "https://i.example.org/a", TvLogic.picture("https://i.example.org/a", SERVER, "t"))
        assertEquals("https://media.example.com.evil.org/a", TvLogic.picture("https://media.example.com.evil.org/a", SERVER, "t"))
        assertNull(TvLogic.picture("file:///a", SERVER, "t")); assertNull(TvLogic.picture(null, SERVER, "t"))
    }

    // MARK: shortcuts, the widget

    @Test fun shortcuts() {
        for (s in Shortcut.entries) { assertEquals(s, Shortcut.of(s.action, false)); assertNull("opened again from the recent apps", Shortcut.of(s.action, true)) }
        assertNull(Shortcut.of("android.intent.action.MAIN", false)); assertNull(Shortcut.of(null, false))
        for (d in listOf("main", "debug")) {
            val x = java.io.File("src/$d/res/xml/shortcuts.xml").readText()
            val asked = Regex("android:action=\"([^\"]+)\"").findAll(x).map { Shortcut.of(it.groupValues[1], false) }.toList()
            assertEquals(listOf(Shortcut.shuffle, Shortcut.search, Shortcut.downloads), asked)
        }
    }

    @Test fun tone() {
        fun light(c: Int) = listOf(c shr 16 and 255, c shr 8 and 255, c and 255)
        assertEquals(PLAIN_TONE, coverTone(IntArray(0)))
        val red = light(coverTone(IntArray(256) { 0xFFE02020.toInt() }))
        assertTrue(red[0] > red[1] * 2 && red[0] < 90)
        assertTrue("a white cover is dark too", light(coverTone(IntArray(256) { -1 })).all { it in 30..60 })
        assertTrue("the coloured part decides", light(coverTone(IntArray(256) { if (it < 200) 0xFF808080.toInt() else 0xFF1030F0.toInt() })).let { it[2] > it[0] })
        assertNotEquals(coverTone(IntArray(9) { 0xFF20E020.toInt() }), coverTone(IntArray(9) { 0xFFE02020.toInt() }))
    }
}
