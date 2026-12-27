"""The pretend library. Every name, title, date and line of text here is made up."""
import os
import io
import random
import zipfile
from datetime import datetime, timedelta, timezone

import pics

SEC = 10_000_000  # ticks in a second
NOW = datetime.now(timezone.utc).replace(microsecond=0)


def iso(d):
    return d.strftime("%Y-%m-%dT%H:%M:%S.0000000Z")


# ids: 32 hex characters, readable: two for the kind, zeros, then a number
def mk(kind, n):
    return kind + "%030d" % n


KIND = {"movie": "f1", "series": "5e", "season": "5a", "episode": "e9", "artist": "a7", "album": "a1", "song": "50", "playlist": "91",
        "view": "1b", "genre": "6e", "channel": "c4", "photo": "f0", "folder": "fd", "video": "71", "book": "b0", "person": "be",
        "user": "de", "online": "77", "discover": "d5", "stub": "f7", "studio": "57"}


def num(i):
    return int(i[2:]) if i[2:].isdigit() else 0


VIDEO_SEC = 180

FILMS = """The Lantern Tide|Orbit of Small Things|Marrow Creek|A Clock for Winter|Paper Cartographers|Saltwater Arithmetic|The Ninth Umbrella
Copper Wolves|Nobody Paints the Bridge|Glasshouse Protocol|Moth Season|The Unhurried Heist|Seven Kinds of Rain|Quiet as Machinery
Harbour of Kites|The Beekeeper's Alibi|Low Moon Diner|Echo Ridge Station|Tangerine Verdict|The Last Tramconductor|Velvet Avalanche
Postcards to Gravity|The Moss Detective|Hollow Parade|Two Tickets to Nowhere Bay|Iron Lullaby|The Cartwheel Theorem|Fog Over Pinmoor
Midnight at the Aquarium|A Field Guide to Ghosts|The Reluctant Astronomer|Bramblewick|Static Bloom|The Weight of Feathers Falling
Runaway Cathedral|Dust and Marmalade|The Glacier Post|Sidewalk Symphony No. 4|Under the Tin Sky|Farewell, Captain Turnip""".replace("\n", "|").split("|")
SHOWS = ["Pinmoor General", "The Weather Office", "Eleven Locked Doors", "Kettle & Crow", "Deep Field Nine", "The Understudies", "Borrowed Mountains", "Night Bus 42"]
EP_WORDS = ["Arrivals", "The Wrong Suitcase", "Cold Tea", "A Matter of Buttons", "Signal Lost", "Half a Map", "The Visitor", "Loose Change", "High Water", "What the Gulls Knew"]
FILM_GENRES = ["Action", "Adventure", "Animation", "Comedy", "Crime", "Documentary", "Drama", "Family", "Fantasy", "Horror", "Mystery", "Romance", "Science Fiction", "Thriller"]
STUDIOS = ["Tin Whistle Pictures", "Blue Anvil Films", "Marzipan Moon", "Ninth Floor Studio"]
RATINGS = ["G", "PG", "M", "MA15+"]
FIRST = ["Ada", "Bram", "Coral", "Dorian", "Elke", "Fitz", "Greta", "Hugo", "Isla", "Joss", "Kit", "Lark", "Milo", "Nell", "Otis", "Petra", "Quin", "Rosa", "Silas", "Tamsin"]
LAST = ["Quillfeather", "Brambleton", "Ostervane", "Thistlemoor", "Pennywhist", "Marlowick", "Fennimoor", "Larkspindle", "Wetherbane", "Copperjay"]
ARTISTS = """The Calibration Choir|Velvet Barometer|Cobalt Herons|Mira Thistlemoor|Static Orchard|The Paper Tigresses|DJ Marmalade Sky|Nine Tin Boats
Juno Wetherbane|Polar Vending|Lowtide Telegraph|The Quiet Forklifts|Saffron Ledger|Kite Museum|Otto Larkspindle|Glass Pelican|Neon Haystack
Hush Department|The Umbrella Thieves|Pepper & Volt|Slow Comet Club|Ivy Ostervane|Tundra Disco|Brass Lagoon|Moonlit Spreadsheet""".replace("\n", "|").split("|")
ALBUMS = """Test Signals|Short Cuts|Harbour Lights Revisited|Soft Machinery|Orchard Radio|Weather for Strangers|Tin Boats at Dawn|Paper Thunder
Ledger of Small Joys|Night Vending|Telegraph Hill Blues|Forklift Lullabies|Museum of Kites|Pelican Hours|Haystack Neon|Department of Hush
Umbrella Season|Volt Garden|Comet Club Nights|Winter Ivy|Permafrost Boogie|Lagoon in Brass|Cells and Formulas|Barometric|Blue Heron Road
Sky Preserves|Second Tide|Copper Afternoons|Letters from Pinmoor|Everything Hums""".replace("\n", "|").split("|")
MUSIC_GENRES = ["Ambient", "Electronic", "Folk", "Hip-Hop", "Indie", "Jazz", "Pop", "Rock", "Soul"]
S1 = ["Amber", "Borrowed", "Crooked", "Distant", "Electric", "Floating", "Golden", "Hidden", "Idle", "Jagged", "Kinder", "Lonely", "Magnetic", "Northern", "Open", "Patient"]
S2 = ["Avenue", "Balloons", "Compass", "Doorbells", "Engines", "Fireflies", "Gardens", "Horizon", "Islands", "Jukebox", "Kitchen", "Lanterns", "Motorway", "Neighbours", "Orbit", "Puddles"]
SPECIAL = ["Long Way In", "Middle Hush", "Two Voices", "Line By Line", "No Words At All", "Plain Page", "Wrong Sheet", "Late Words",
           "Syllable Street", "Quiet Ending", "Side A (Live)", "The Song With the Extraordinarily Long Title That Never Quite Fits on One Line of Any Phone"]
LINES = ["paper lanterns drift above the harbour wall", "i counted all the windows on the late train home", "you left a yellow umbrella leaning in the hall",
         "the kettle sings a note that only we have known", "copper leaves are turning in the station yard", "every map i draw begins outside your door",
         "slow machines are humming underneath the stars", "we were never lost we only wanted more", "hold the evening gently like a borrowed book",
         "salt along the railing and the ferry bell", "there is a quiet country in the way you look", "tell the tide a secret that it cannot tell",
         "morning wears a jacket made of silver rain", "roll the blinds up slowly let the colours in", "all the little engines start to sing again",
         "nothing ever finishes it just begins"]
BACKS = ["(above the wall)", "(ooh the late train)", "(in the hall)", "(only we know)"]
CHANNELS = ["Pinmoor One", "Pinmoor Two", "Harbour News", "Kettle Kitchen", "Retro Reel", "Sport Meridian", "Tiny Planet", "Night Jazz TV", "Cartoon Loft", "Weather Now", "Film Cellar", "Quiz Parade"]
PROGRAMMES = ["Morning Biscuits", "The Long Forecast", "Repairs with Otis", "Gull Watch", "Everyday Bridges", "Late Kitchen"]
BOOKS = [("The Lighthouse Accountant", "epub"), ("Notes on Falling Upwards", "epub"), ("A Garden of Spare Parts", "epub"), ("The Cloud Repair Manual", "pdf"),
         ("Pocket Guide to Pinmoor", "pdf"), ("Captain Turnip Rides Again", "cbz"), ("Seven Letters and a Kettle", "epub"), ("An Unreadable Volume", "mobi")]
CATALOGUE_A = ["Crimson", "Wandering", "Silent", "Borrowed", "Electric", "Forgotten", "Gilded", "Hollow", "Infinite", "Jade"]
CATALOGUE_B = ["Harvest", "Signal", "Carousel", "Meridian", "Orchestra", "Pilgrim", "Staircase", "Tempest", "Vineyard", "Whistle", "Almanac", "Boulevard"]


def people(seed, n=8, book=False):
    r = random.Random("p%s" % seed)
    ks = r.sample(range(200), n)
    out = []
    for i, k in enumerate(ks):
        p = {"Id": mk(KIND["person"], k + 1), "Name": person(k)}
        if book:
            p["Type"] = "Author"
        elif i == 0:
            p["Type"], p["Role"] = "Director", ""
        else:
            p["Type"], p["Role"] = "Actor", r.choice(["The Stranger", "Captain Vole", "Dr Finch", "Aunt Marrow", "Young Tobias", "The Clerk", "Officer Plum"])
        if i % 5 != 4:
            p["PrimaryImageTag"] = "p1"
        out.append(p)
    return out


def person(k):
    return FIRST[k % 20] + " " + LAST[k // 20 % 10]


def blurb(seed, n=3):
    r = random.Random("b%s" % seed)
    who = ["A retired tram driver", "Two rival mapmakers", "A nervous beekeeper", "The youngest clerk in Pinmoor", "An unlucky astronomer", "A travelling piano tuner"]
    what = ["finds a door that was not there yesterday", "inherits a boat made of tin", "agrees to one last job", "receives letters addressed to someone else", "loses the only copy of an important map"]
    then = ["Nothing in town is quite the same afterwards.", "The weather has other ideas.", "By spring, everyone has an opinion about it.", "It would be simple, if not for the geese.", "Old friends turn up at the worst moment."]
    return " ".join(["%s %s." % (r.choice(who), r.choice(what))] + r.sample(then, max(0, n - 1)))


class Library:
    def __init__(self):
        self.items = {}
        self.playlists = {}  # id -> list of (entry id, song id)
        self.catalogue = {}  # tmdb number -> a film or show that is not in the library
        self._entry = 0
        self.build()

    def add(self, i, name, kind, parents, tag="p1", **f):
        it = {"Id": i, "Name": name, "Type": kind, "ServerId": "mock", "ImageTags": {"Primary": tag} if tag else {}, "BackdropImageTags": [],
              "SortName": name.lower(), "_parents": parents, "_ud": {"IsFavorite": False, "Played": False, "PlaybackPositionTicks": 0, "PlayCount": 0}}
        it.update(f)
        it.setdefault("DateCreated", iso(NOW - timedelta(days=60 + len(self.items) % 400)))
        self.items[i] = it
        return it

    def source(self, i, name, streams=True, container="mp4"):
        ms = {"Id": i, "Name": name, "Path": "/media/%s.%s" % (name, container), "Protocol": "File", "Container": container, "RunTimeTicks": VIDEO_SEC * SEC,
              "ETag": "e1", "Bitrate": 1_200_000, "SupportsDirectPlay": True, "SupportsDirectStream": True, "SupportsTranscoding": True}
        s = [{"Index": 0, "Type": "Video", "Codec": "h264", "Width": 854, "Height": 480, "DisplayTitle": "480p H264 SDR", "IsDefault": True},
             {"Index": 1, "Type": "Audio", "Codec": "aac", "Language": "eng", "DisplayTitle": "English - AAC - Stereo - Default", "IsDefault": True, "Channels": 2},
             {"Index": 2, "Type": "Audio", "Codec": "aac", "Language": "fre", "DisplayTitle": "French - AAC - Stereo", "IsDefault": False, "Channels": 2},
             {"Index": 3, "Type": "Subtitle", "Codec": "subrip", "Language": "eng", "DisplayTitle": "English - SUBRIP", "IsTextSubtitleStream": True},
             {"Index": 4, "Type": "Subtitle", "Codec": "subrip", "Language": "fre", "DisplayTitle": "French - SUBRIP", "IsTextSubtitleStream": True},
             {"Index": 5, "Type": "Subtitle", "Codec": "subrip", "Language": "eng", "DisplayTitle": "English - Forced - SUBRIP", "IsTextSubtitleStream": True, "IsForced": True}]
        for x in s:
            x.setdefault("IsForced", False)
            x.setdefault("IsDefault", False)
            if x["Type"] == "Subtitle":
                x.update(DeliveryMethod="External", IsExternal=True, SupportsExternalStream=True,
                         DeliveryUrl="/Videos/%s/%s/Subtitles/%d/0/Stream.vtt" % (i, i, x["Index"]))
        ms["MediaStreams"] = s if streams else s[:2]
        ms["DefaultAudioStreamIndex"] = 1
        return ms

    def video(self, i, name):
        """what every film and episode has: sources, chapters, scrubbing pictures"""
        names = ["Opening", "The Plan", "Trouble", "The Long Night", "Farewell"]
        return dict(MediaType="Video", RunTimeTicks=VIDEO_SEC * SEC, MediaSources=[self.source(i, name)],
                    Chapters=[{"Name": n, "StartPositionTicks": k * 36 * SEC} for k, n in enumerate(names)],
                    Trickplay={i: {"320": {"Width": 320, "Height": 180, "TileWidth": 6, "TileHeight": 3, "ThumbnailCount": 36, "Interval": 5000, "Bandwidth": 40000}}},
                    PrimaryImageAspectRatio=0.6667)

    def build(self):
        r = random.Random(7)
        V = {}
        for k, (n, ct) in enumerate([("Movies", "movies"), ("Shows", "tvshows"), ("Music", "music"), ("Live TV", "livetv"), ("Photos", "homevideos"), ("Books", "books"), ("Playlists", "playlists")]):
            V[ct] = mk(KIND["view"], k + 1)
            self.add(V[ct], n, "CollectionFolder" if ct != "livetv" else "UserView", [], CollectionType=ct)
        self.views = V
        for g, n in enumerate(FILM_GENRES + MUSIC_GENRES):
            self.add(mk(KIND["genre"], g + 1), n, "Genre" if n in FILM_GENRES else "MusicGenre", [])

        for k, n in enumerate(FILMS):
            i = mk(KIND["movie"], k + 1)
            it = self.add(i, n, "Movie", [V["movies"]], ProductionYear=1988 + (k * 7) % 38, Overview=blurb(i), Genres=r.sample(FILM_GENRES, 3), OfficialRating=RATINGS[k % 4],
                          CommunityRating=round(r.uniform(5.2, 9.1), 1), People=people(i, 11), ProviderIds={"Tmdb": str(800001 + k), "Imdb": "tt99%05d" % k}, Taglines=["Some doors only open once."],
                          Studios=[{"Name": STUDIOS[k % 4], "Id": mk(KIND["studio"], k % 4 + 1)}], RemoteTrailers=[{"Url": "https://video.example/trailer/%d" % k, "Name": "Trailer"}] if k % 3 == 0 else [],
                          Path="/media/Films/%s.mp4" % n, CanDelete=True, DateCreated=iso(NOW - timedelta(days=k * 2 + 1, hours=k)), **self.video(i, n))
            it["PremiereDate"] = "%d-%02d-14T00:00:00.0000000Z" % (it["ProductionYear"], k % 12 + 1)
            if k != 38:
                it["BackdropImageTags"] = ["b1"]
            if k % 4 != 3:
                it["ImageTags"]["Logo"] = "l1"
        self.film = lambda k: self.items[mk(KIND["movie"], k)]
        f = self.film
        f(2)["MediaSources"][0].update(SupportsDirectPlay=False, SupportsDirectStream=False, Container="mkv", Path="/media/Films/%s.mkv" % f(2)["Name"])  # must be converted
        f(3)["MediaSources"][0]["MediaStreams"].append({"Index": 6, "Type": "Subtitle", "Codec": "pgssub", "Language": "eng", "DisplayTitle": "English - PGS", "IsTextSubtitleStream": False,
                                                        "IsForced": False, "IsDefault": True, "DeliveryMethod": "Encode"})
        f(3)["MediaSources"][0]["DefaultSubtitleStreamIndex"] = 6
        f(4)["MediaSources"][0] = self.source(f(4)["Id"], f(4)["Name"], streams=False)
        f(4).update(Trickplay=None, Chapters=[])
        f(39)["_file"] = "missing.mp4"  # said to play as it is, but does not: only the converted stream works
        for k, pos in ((1, 60), (5, 100), (9, 20)):
            f(k)["_ud"].update(PlaybackPositionTicks=pos * SEC, LastPlayedDate=iso(NOW - timedelta(hours=k)), PlayCount=1)
        for k in (6, 7, 12):
            f(k)["_ud"].update(Played=True, PlayCount=1 + k % 3, LastPlayedDate=iso(NOW - timedelta(days=k)))
        for k in (1, 8, 14, 20):
            f(k)["_ud"]["IsFavorite"] = True

        for k, n in enumerate(SHOWS):
            i = mk(KIND["series"], k + 1)
            ns = [3, 2, 1, 4, 2, 1, 2, 5][k]
            self.add(i, n, "Series", [V["tvshows"]], ProductionYear=2004 + k * 3, Overview=blurb(i), Genres=r.sample(FILM_GENRES, 2), OfficialRating=RATINGS[(k + 1) % 4], CommunityRating=round(r.uniform(6, 9.2), 1),
                     People=people(i, 9), ProviderIds={"Tmdb": str(810001 + k)}, Studios=[{"Name": STUDIOS[k % 4], "Id": mk(KIND["studio"], k % 4 + 1)}], Taglines=[], ChildCount=ns, CanDelete=True,
                     BackdropImageTags=["b1"], PremiereDate="%d-03-02T00:00:00.0000000Z" % (2004 + k * 3), Status="Ended" if k % 2 else "Continuing", RemoteTrailers=[], RunTimeTicks=VIDEO_SEC * SEC,
                     DateCreated=iso(NOW - timedelta(days=20 + k * 9)), PrimaryImageAspectRatio=0.6667)
            if k % 2 == 0:
                self.items[i]["ImageTags"]["Logo"] = "l1"
            for s in ([0] if k == 0 else []) + list(range(1, ns + 1)):  # the first show also has specials
                si = mk(KIND["season"], (k + 1) * 100 + s)
                self.add(si, "Season %d" % s if s else "Specials", "Season", [V["tvshows"], i], IndexNumber=s, SeriesId=i, SeriesName=n, ProductionYear=2004 + k * 3 + s, ParentBackdropItemId=i, ParentBackdropImageTags=["b1"],
                         ChildCount=8 if s else 2, SeriesPrimaryImageTag="p1")
                for e in range(1, (8 if s else 2) + 1):
                    ei = mk(KIND["episode"], (k + 1) * 10000 + s * 100 + e)
                    # the newest few came in this week, for the bell
                    age = (e % 3) if (k == 0 and s == ns and e > 5) else 30 + k * 20 + (ns - s) * 9 + 8 - e
                    nm = EP_WORDS[(k * 3 + s + e) % len(EP_WORDS)]
                    v = self.video(ei, "%s S%02dE%02d" % (n, s, e))
                    v["PrimaryImageAspectRatio"] = 1.7778
                    self.add(ei, nm, "Episode", [V["tvshows"], i, si], SeriesId=i, SeriesName=n, SeasonId=si, SeasonName="Season %d" % s, ParentIndexNumber=s, IndexNumber=e, SeriesPrimaryImageTag="p1",
                             ProductionYear=2004 + k * 3 + s, Overview=blurb(ei, 2), ParentBackdropItemId=i, ParentBackdropImageTags=["b1"], People=people(ei, 5), ProviderIds={}, CanDelete=True, CommunityRating=7.5,
                             PremiereDate="%d-%02d-%02dT00:00:00.0000000Z" % (2004 + k * 3 + s, 3, e * 3), Path="/media/Shows/%s/S%02dE%02d.mp4" % (n, s, e), DateCreated=iso(NOW - timedelta(days=age, hours=2)), **v)
        self.ep = lambda sh, s, e: self.items[mk(KIND["episode"], sh * 10000 + s * 100 + e)]
        for e in (1, 2):
            self.ep(1, 1, e)["_ud"].update(Played=True, PlayCount=1, LastPlayedDate=iso(NOW - timedelta(days=4 - e)))
        self.ep(1, 1, 3)["_ud"].update(PlaybackPositionTicks=75 * SEC, LastPlayedDate=iso(NOW - timedelta(hours=3)), PlayCount=1)
        self.ep(4, 2, 5)["_ud"].update(PlaybackPositionTicks=40 * SEC, LastPlayedDate=iso(NOW - timedelta(hours=30)), PlayCount=1)

        for k, n in enumerate(ARTISTS):
            i = mk(KIND["artist"], k + 1)
            self.add(i, n, "MusicArtist", [V["music"]], Overview=blurb(i, 2), Genres=[MUSIC_GENRES[k % 9]], BackdropImageTags=["b1"] if k % 3 else [])
        artist = lambda k: self.items[mk(KIND["artist"], k + 1)]
        song = 0
        for k, n in enumerate(ALBUMS):
            i = mk(KIND["album"], k + 1)
            a = artist(k % 25)
            count = 12 if k == 0 else 10 if k == 1 else 14 if k == 2 else 8 if k < 28 else 7
            made = iso(NOW - timedelta(days=k * 5 + 1))
            g = [MUSIC_GENRES[k % 9], MUSIC_GENRES[(k + 4) % 9]]
            al = self.add(i, n, "MusicAlbum", [V["music"], a["Id"]], AlbumArtist=a["Name"], AlbumArtists=[{"Name": a["Name"], "Id": a["Id"]}], Artists=[a["Name"]], ArtistItems=[{"Name": a["Name"], "Id": a["Id"]}],
                          ProductionYear=1996 + k, Genres=g, ChildCount=count, DateCreated=made, CanDelete=True, Overview="")
            total = 0
            for t in range(count):
                song += 1
                si = mk(KIND["song"], song)
                sec = 12 if k == 1 else 60
                f_ = "short-%02d.mp3" % (t % 10) if k == 1 else "song-%02d.%s" % (song % 24, {5: "flac", 11: "m4a"}.get(song % 24, "mp3"))
                name = SPECIAL[t] if k == 0 else "Cut %d" % (t + 1) if k == 1 else "%s %s" % (S1[(song * 5) % 16], S2[(song * 7 + k) % 16])
                who = [a] + ([artist((k + 9) % 25)] if k > 1 and t % 5 == 3 else [])
                s = self.add(si, name, "Audio", [V["music"], a["Id"], i], tag=None if song % 6 and song != 9 else "p1", MediaType="Audio", Album=n, AlbumId=i, AlbumArtist=a["Name"], AlbumArtists=al["AlbumArtists"],
                             AlbumPrimaryImageTag="p1", Artists=[x["Name"] for x in who], ArtistItems=[{"Name": x["Name"], "Id": x["Id"]} for x in who], ProductionYear=1996 + k, Genres=g,
                             IndexNumber=t % 7 + 1 if k == 2 else t + 1, ParentIndexNumber=t // 7 + 1 if k == 2 else 1, RunTimeTicks=sec * SEC, DateCreated=made, CanDelete=True, PrimaryImageAspectRatio=1,
                             Path="/media/Music/%s/%s/%s.%s" % (a["Name"], n, name, f_.rsplit(".", 1)[1]), _file=f_)
                s["_lyrics"] = self.how_sung(song)
                s["HasLyrics"] = s["_lyrics"] not in ("none", "late")
                s["_ud"]["PlayCount"] = (song * 13) % 17
                s["_ud"]["LastPlayedDate"] = iso(NOW - timedelta(hours=song * 3))
                s["_ud"]["IsFavorite"] = song % 9 == 1
                total += sec
            al["RunTimeTicks"] = total * SEC
            al["_ud"]["IsFavorite"] = k % 6 == 0
        self.songs = song
        for k, (n, ids) in enumerate([("Kitchen Radio", range(1, 41)), ("Long Drive to Pinmoor", range(60, 160, 4)), ("Three Songs", (4, 90, 200)), ("Empty Shelf", ()), ("Everything Loud", range(11, 251, 5))]):
            self.playlist(mk(KIND["playlist"], k + 1), n, [mk(KIND["song"], x) for x in ids])
        self.items[mk(KIND["playlist"], 1)]["_ud"]["IsFavorite"] = True

        for k, n in enumerate(CHANNELS):
            self.add(mk(KIND["channel"], k + 1), n, "TvChannel", [V["livetv"]], tag="p1" if k % 5 != 4 else None, Number=str(k + 1), ChannelNumber=str(k + 1), MediaType="Video", ChannelType="TV")
        self.items[mk(KIND["channel"], 3)]["_ud"]["IsFavorite"] = True

        folders = [("Coast Trip", None), ("Garden", None), ("Studio Days", None), ("Day One", 0), ("Day Two", 0)]
        for k, (n, up) in enumerate(folders):
            ps = [V["homevideos"]] + ([mk(KIND["folder"], up + 1)] if up is not None else [])
            self.add(mk(KIND["folder"], k + 1), n, "PhotoAlbum" if k % 2 else "Folder", ps)
        for k in range(160):
            fo = [1, 2, 3, 4, 4, 3, 2][k % 7]
            taken = NOW - timedelta(days=k * 9 + 2, hours=k % 11)
            w, h = [(4032, 3024), (3024, 4032), (4000, 2250), (3000, 3000)][k % 4]
            ph = self.add(mk(KIND["photo"], k + 1), "IMG_%04d" % (1000 + k), "Photo", self.under(fo), MediaType="Photo", PremiereDate=iso(taken), ProductionYear=taken.year, DateCreated=iso(taken), Width=w, Height=h,
                          PrimaryImageAspectRatio=round(w / h, 4), CameraMake="Pinmoor Optics", CameraModel="Heron 5", Aperture=1.8 + k % 4, ExposureTime=0.008, IsoSpeedRating=100 * (1 + k % 6),
                          FocalLength=24 + k % 50, Path="/media/Photos/%s/IMG_%04d.png" % (folders[fo - 1][0], 1000 + k))
            ph["_ud"]["IsFavorite"] = k % 23 == 0
        p = self.items[mk(KIND["photo"], 160)]
        p["PremiereDate"] = "2090-01-01T00:00:00.0000000Z"  # a camera with its clock wrong
        for k in range(5):
            i = mk(KIND["video"], k + 1)
            made = NOW - timedelta(days=k * 40 + 3)
            self.add(i, "CLIP_%04d" % (k + 1), "Video", self.under([1, 4, 2, 3, 5][k]), MediaType="Video", RunTimeTicks=20 * SEC, PremiereDate=iso(made), DateCreated=iso(made), Width=480, Height=854,
                     MediaSources=[dict(self.source(i, "CLIP_%04d" % (k + 1), streams=False), RunTimeTicks=20 * SEC)], Path="/media/Photos/CLIP_%04d.mp4" % (k + 1), PrimaryImageAspectRatio=0.562, _file="clip.mp4")

        for k, (n, ext) in enumerate(BOOKS):
            i = mk(KIND["book"], k + 1)
            self.add(i, n, "Book", [V["books"]], tag=None if k in (1, 6) else "p1", MediaType="Book", Path="/media/Books/%s.%s" % (n, ext), People=people(i, 1, book=True), Overview=blurb(i), PrimaryImageAspectRatio=0.6667,
                     Genres=["Fiction"])

        for k in range(120):
            tv = k >= 60
            t = (910001 if tv else 900001) + k % 60
            name = "%s %s" % (CATALOGUE_A[k * 3 % 10], CATALOGUE_B[(k + k // 10) % 12])
            self.catalogue[t] = {"tmdb": t, "tv": tv, "title": ("The " if tv else "") + name, "year": 2026 - k % 30, "runtime": 95 + k % 50}

    def under(self, fo):
        """the folders above something in folder number `fo`, innermost last"""
        return [self.views["homevideos"]] + ([mk(KIND["folder"], 1)] if fo > 3 else []) + [mk(KIND["folder"], fo)]

    def playlist(self, i, name, songs):
        self.add(i, name, "Playlist", [self.views["playlists"]], MediaType="Audio", CanDelete=True, DateCreated=iso(NOW))
        self.playlists[i] = []
        self.put(i, songs)

    def put(self, pid, songs):
        for s in songs:
            self._entry += 1
            self.playlists[pid].append(("%032x" % self._entry, s))
        self.count(pid)

    def count(self, pid):
        l = [self.items[s] for _, s in self.playlists[pid] if s in self.items]
        self.items[pid].update(ChildCount=len(l), RunTimeTicks=sum(x.get("RunTimeTicks") or 0 for x in l))

    # lyrics

    @staticmethod
    def how_sung(n):
        if n <= 12:
            return ["gap", "break", "backing", "lines", "none", "plain", "blocked", "late", "syllables", "outro", "words", "words"][n - 1]
        return "none" if n <= 22 or n % 6 == 0 else "lines" if n % 6 == 1 else "words"

    def sung(self, n, how):
        """[(start, end, text, backing)] for song number n"""
        out, t, k, stop = [], {"gap": 12.0}.get(how, 1.5), n, 42.0 if how == "outro" else 56.0
        while t + 3.2 < stop:
            if how == "break" and 20 < t < 34:
                t = 34.0
            back = BACKS[len(out) % 4] if how == "backing" and len(out) % 2 == 1 else None
            out.append((round(t, 2), round(t + 3.2, 2), LINES[k % len(LINES)], back))
            t += 3.7
            k += 5
        return out

    def ttml(self, i, how):
        """the plugin's word-timed shape"""
        lines = []
        sung = list(self.sung(num(i), how))
        if os.environ.get("LONG_LYRICS"):  # as deep into its lyrics as a real song: 45 lines of all lengths in its first 12 seconds
            r, at = random.Random(i), 12 / 45
            sung = [(round(k * at, 3), round((k + 0.9) * at, 3), " ".join(r.sample(LINES, r.choice((1, 1, 2, 3)))), None) for k in range(45)] + [x for x in sung if x[0] >= 12]
        for n, (a, b, s, back) in enumerate(sung):
            words, parts = [], s.split()
            step = (b - a) / len(parts)
            for k, w in enumerate(parts):
                t = a + k * step
                gap = " " if k < len(parts) - 1 else ""
                if how == "syllables" and len(w) > 5:
                    c = len(w) // 2
                    words += [{"t": round(t, 3), "e": round(t + step / 2, 3), "w": w[:c]}, {"t": round(t + step / 2, 3), "e": round(t + step, 3), "w": w[c:] + gap}]
                else:
                    words.append({"t": round(t, 3), "e": round(t + step * 0.95, 3), "w": w + gap})
            line = {"text": s, "t": a, "e": b, "words": words}
            if back:
                bw = back.split()
                # every fourth line's backing starts before the line itself
                t0 = a - 0.4 if n % 4 == 3 else a + 1.2
                line["back"] = [{"t": round(t0 + k * 0.5, 3), "e": round(t0 + k * 0.5 + 0.45, 3), "w": w + (" " if k < len(bw) - 1 else "")} for k, w in enumerate(bw)]
            lines.append(line)
        return lines

    def plain(self, i, how):
        """Jellyfin's own shape: a start for each line, or none at all"""
        return [dict({"Text": s}, **({} if how == "plain" else {"Start": int(a * SEC)})) for a, _, s, _ in self.sung(num(i), how)]


# books

def book_text(seed, n):
    r = random.Random("t%s" % seed)
    return [blurb("%s%d%d" % (seed, k, r.randint(0, 99)), 3) + " " + " ".join(x.capitalize() + "." for x in r.sample(LINES, 3)) for k in range(n)]


def epub(i, title, author):
    b = io.BytesIO()
    z = zipfile.ZipFile(b, "w", zipfile.ZIP_DEFLATED)
    z.writestr("mimetype", "application/epub+zip", zipfile.ZIP_STORED)
    z.writestr("META-INF/container.xml", '<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles>'
               '<rootfile full-path="OEBPS/book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>')
    z.writestr("OEBPS/cover.png", pics.picture(i, 600, 900, title))
    z.writestr("OEBPS/style.css", "p{margin:0 0 1em;line-height:1.5}h1{font-size:1.5em}")
    ch = ["The Letter", "A Long Walk", "What the Tide Brought", "The Back Room", "Home Again"]
    head = '<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>%s</title><link rel="stylesheet" href="style.css"/></head><body>'
    for k, c in enumerate(ch):
        z.writestr("OEBPS/c%d.xhtml" % (k + 1), head % c + '<h1>%s</h1>%s<h2 id="later">Later</h2>%s</body></html>'
                   % (c, "".join("<p>%s</p>" % p for p in book_text(i + c, 9)), "".join("<p>%s</p>" % p for p in book_text(c + i, 9))))
    z.writestr("OEBPS/nav.xhtml", head % "Contents" + '<nav epub:type="toc"><ol>' + "".join(
        '<li><a href="c%d.xhtml">%s</a><ol><li><a href="c%d.xhtml#later">Later</a></li></ol></li>' % (k + 1, c, k + 1) for k, c in enumerate(ch)) + "</ol></nav></body></html>")
    z.writestr("OEBPS/book.opf", '<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/">'
               '<dc:identifier id="id">mock-%s</dc:identifier><dc:title>%s</dc:title><dc:creator>%s</dc:creator><dc:language>en</dc:language></metadata><manifest>'
               '<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="cover" href="cover.png" media-type="image/png" properties="cover-image"/>'
               '<item id="css" href="style.css" media-type="text/css"/>%s</manifest><spine>%s</spine></package>'
               % (i, title, author, "".join('<item id="c%d" href="c%d.xhtml" media-type="application/xhtml+xml"/>' % (k, k) for k in range(1, 6)), "".join('<itemref idref="c%d"/>' % k for k in range(1, 6))))
    z.close()
    return b.getvalue()


def cbz(i, title):
    b = io.BytesIO()
    with zipfile.ZipFile(b, "w", zipfile.ZIP_STORED) as z:
        for k in range(1, 11):
            z.writestr("page%03d.png" % k, pics.picture("%s-%d" % (i, k), 800, 1200, "%s page %d" % (title, k)))
    return b.getvalue()


def pdf(i, title):
    pages, objs = 8, []
    objs.append("<< /Type /Catalog /Pages 2 0 R >>")
    objs.append("<< /Type /Pages /Count %d /Kids [%s] >>" % (pages, " ".join("%d 0 R" % (4 + k * 2) for k in range(pages))))
    objs.append("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>")
    for k in range(pages):
        lines = [title, "Page %d" % (k + 1), ""]
        for p in book_text(i + str(k), 5):
            lines += pics.wrap(p, 78) + [""]
        s = "BT /F1 12 Tf 60 780 Td 17 TL " + " ".join("(%s) Tj T*" % x.replace("\\", "").replace("(", "\\(").replace(")", "\\)") for x in lines) + " ET"
        objs.append("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 3 0 R >> >> /Contents %d 0 R >>" % (5 + k * 2))
        objs.append("<< /Length %d >>\nstream\n%s\nendstream" % (len(s), s))
    out, at = b"%PDF-1.4\n", []
    for n, o in enumerate(objs):
        at.append(len(out))
        out += ("%d 0 obj\n%s\nendobj\n" % (n + 1, o)).encode("latin-1")
    x = len(out)
    out += ("xref\n0 %d\n0000000000 65535 f \n" % (len(objs) + 1) + "".join("%010d 00000 n \n" % a for a in at)
            + "trailer << /Size %d /Root 1 0 R >>\nstartxref\n%d\n%%%%EOF\n" % (len(objs) + 1, x)).encode()
    return out
