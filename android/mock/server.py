#!/usr/bin/env python3
"""A pretend media server for testing the Android app: enough of Jellyfin and of the Monarth plugin, with made-up data kept in memory.

    python3 -I server.py --port 8770 --media DIR        (DIR: what make_media.sh wrote; without it streams answer 404)

Sign in as demo / demo (administrator) or guest / guest (not one). For tests:
    GET  /__log?path=TEXT&since=N   requests received (POST /__log/clear empties it)
    POST /__set {"name": value}     see SWITCHES; {"reset": true} puts everything back
    POST /__guest {"name": "Sam"}   a guest asks to come in; {"name": "Sam", "song": 7} asks for a song ("external": true: not in the library; "place": "next", "last" or "now"; "do": "next" … or "jump" with "key")
    POST /__room {"start": [4, 9]}  a pretended device has a room to listen along with; "do", "add", "remove", "end", "want": see room()
    POST /__push {...}              sends that message to every open /Monarth/Live connection
"""
import argparse
import base64
import hashlib
import json
import os
import random
import re
import socket
import struct
import sys
import threading
import time
from collections import OrderedDict
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qsl, unquote, urlsplit

sys.dont_write_bytecode = True
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))  # -I leaves the script's own folder out
import data  # noqa: E402
import pics  # noqa: E402
from data import KIND, SEC, iso, mk, num  # noqa: E402

SWITCHES = {
    "latency": 0,          # ms added to every answer
    "imageLatency": 0,     # ms added to every picture
    "slowFind": 0,         # seconds the library search takes to answer
    "down": False,         # every connection is dropped without an answer (as if the server were gone)
    "mixslow": 0,          # the first pair: no answer once, then pending this many times
    "mixhigh": True,       # joins have the "high" clip too
    "levels": "",          # how the two songs of a join are heard: "", "scratch", "first", "second", "early"
    "unlisted": False,     # an online song can't be looked up before it is filed
    "invitehome": False,   # no public address is known: an invitation can't be made
    "invitelost": 0,       # that many answers about a request are lost on their way: it is done, and the app hears of a failure
    "invitelate": 0,       # that many of the next looks at the invitation are answered 1.5 s late, with what was so before
    "digits": 0,           # the code is this many digits (0: six letters and numbers)
    "hosts": [],           # who has an invitation running ([{"id", "name", "own"}]); empty: the pretended device, "h1", if it has a room
    "joinwait": 0,         # that many times a device that wants to join is told to wait for the host
    "inviteaway": False,   # the invitation belongs to another device of the account
    "invite": False,       # guests can be let into the queue (/Monarth/Invite)
    "mixahead": True,      # and are asked for several songs ahead (PUT /Monarth/Mix/Queue); off: a server that only answers for one pair
    "holds": True,         # and the next two songs the library lacks are fetched and joined without being filed; off: an older server
    "holdSec": 6,          # that long after they are first asked about
    "mix": True,           # songs can join (/Monarth/Mix); off: a server that doesn't know it
    "audioBps": 0,         # most bytes a second for songs, 0: no limit
    "videoBps": 0,         # the same for films
    "noLength": False,     # songs come with no Content-Length and no ranges (as a converted song does)
    "cutAudio": 0,         # a song's connection is cut after this many bytes
    "fail": {},            # {"/path/start": 500}: these paths answer with that status
    "signedOut": False,    # every token is refused (401)
    "live": True,          # false: /Monarth/Live is 404
    "plugin": True,        # false: the plugin's own addresses are 404
    "seerr": True,         # false: Home and Discover say the request service isn't set up
    "gateSec": 8,          # an on-demand film can start after this many seconds
    "libSec": 40,          # and is in the library after this many
    "saveSec": 6,          # an online song is filed this long after it starts playing
    "lateLyricsSec": 10,   # "Late Words" gets its lyrics this long after it starts playing
    "scores": {},          # what the person makes of songs, by id (0 to 100; 40.5 is where one starts)
    "longnames": None,     # true: every song's name and artist is too long for its place
    "worded": [],          # these get them (back), and nobody is told
    "wordless": [],        # these songs (by number) lose their lyrics, until a reset
    "topSec": 1,           # an artist's most played songs take this long, the first time they are asked for
    "building": False,     # Discover music says it is still being put together
    "seed": None,          # a number makes "random" lists the same each time
}
USERS = {"demo": ("demo", True, 1), "guest": ("guest", False, 2)}
FIELDS = {"overview", "genres", "genreitems", "people", "mediasources", "mediastreams", "studios", "taglines", "providerids", "remotetrailers", "childcount", "datecreated",
          "chapters", "trickplay", "externalurls", "candelete", "path", "primaryimageaspectratio", "sortname", "originaltitle", "status"}
MUSIC_LIKE = ("Audio", "MusicAlbum", "MusicArtist")


class Bad(Exception):
    def __init__(self, code, why=""):
        self.code, self.why = code, why


class State:
    def __init__(self):
        self.lock = threading.RLock()
        self.log, self.sockets = [], []
        self.reset()

    def reset(self):
        self.invite = self.room = None
        self.code = "8HFVCG"
        self.sw = json.loads(json.dumps(SWITCHES))
        self.lib = data.Library()
        self.uploads = {}
        self.prefs = {}  # each user's display preferences, by app and name
        self.shut = {}  # playlists only their owner sees
        self.looks = {}  # the playlists with a cover made of their songs, and which gradient
        self.pictures = OrderedDict()
        self.topped = set()  # artists whose most played songs were asked for
        self.mixes = set()  # pairs of songs asked about once already
        self.held = {}      # songs the library lacks, fetched to be joined: id -> when they are there
        self.pictureBytes = 0
        self.jobs = {}        # on-demand films: tmdb -> start time
        self.online = {}      # id -> song the library lacks
        self.terms = {}
        self.filed = {}       # id -> when it was (or will be) filed
        self.mine = [mk(KIND["song"], k) for k in range(3, 60, 6)]
        self.scores, self.playing = [], {}
        self.late = 0.0
        self.dismissed, self.warm = set(), {}
        self.password = {k: v[0] for k, v in USERS.items()}
        now = data.NOW
        ts = sorted(self.lib.catalogue)
        self.requests = [self.asked(1, ts[3], "Kit", 3), self.asked(2, ts[64], "Rosa", 20, [1, 2]), self.asked(3, ts[9], "Hugo", 50, k4=True)]
        c = self.lib.catalogue
        f = self.lib.film(4)
        self.notes = [
            dict(id="n1", kind="approved", title=c[ts[12]]["title"], body="Approved by demo", date=iso(now - timedelta(hours=2)), poster="/p%d.jpg" % ts[12], itemId=None, mediaType="movie"),
            dict(id="n2", kind="available", title=f["Name"], body="Ready to watch", date=iso(now - timedelta(hours=9)), poster="/p800004.jpg", itemId=f["Id"], mediaType="movie"),
            dict(id="n3", kind="declined", title=c[ts[70]]["title"], body="Declined: not available", date=iso(now - timedelta(days=1)), poster="/p%d.jpg" % ts[70], itemId=None, mediaType="tv"),
            dict(id="n4", kind="failed", title=c[ts[15]]["title"], body="Couldn't be sent for download", date=iso(now - timedelta(days=3)), poster="/p%d.jpg" % ts[15], itemId=None, mediaType="movie")]
        self.discover_songs()

    def asked(self, i, t, who, hours, seasons=None, k4=False):
        c = self.lib.catalogue[t]
        return dict(id=i, type="tv" if c["tv"] else "movie", title=c["title"], year=str(c["year"]), poster="/p%d.jpg" % t, seasons=seasons, is4k=k4, requestedBy=who, tmdbId=str(t),
                    created=iso(data.NOW - timedelta(hours=hours)))

    def discover_songs(self):
        self.disc, self.dartists, self.dalbums = [], [], []
        who = ["Lemon Architects", "The Damp Matches", "Wren & Dynamo", "Opal Freight", "Tidewater Robots", "Nana Cardigan", "Plum Voltage", "The Borrowed Tuxedos", "Felt Tip Heroes", "Sunday Pylons", "Mossy Satellite", "Echo Biscuit"]
        r = random.Random(11)
        for k in range(96):
            a = who[k % 12]
            i = mk(KIND["discover"], k + 1)
            s = dict(key="dz-%d" % (5001 + k), title="%s %s" % (data.S1[(k * 3 + 1) % 16], data.S2[(k * 11 + 5 + k // 16) % 16]), artist=a, artists=[a], album="%s EP" % data.S2[k % 16], year=2019 + k % 8, seconds=60,
                     status="notfound" if k % 17 == 16 else "pending" if k % 19 == 18 else "ok", matched=True, explicit=k % 13 == 0, kind=["new-artist", "more-from", "similar"][k % 3],
                     reason="Because you play %s" % data.ARTISTS[k % 6], because=dict(artist=data.ARTISTS[k % 6], songId=mk(KIND["song"], k + 1), songTitle=self.lib.items[mk(KIND["song"], k + 1)]["Name"]),
                     sound=round(r.random(), 3), released="2026-%02d-%02d" % (k % 12 + 1, k % 27 + 1), genres=[data.MUSIC_GENRES[k % 9]], inLibrary=False, ready=["instant", "instant", "fetching", "online"][k % 4], _art="d%d" % k)
            if s["status"] == "ok":
                s.update(id=i, albumId=i)
                self.online[i] = self.song(i, s["title"], a, s["album"], "ct1", k)
            else:
                s["ready"] = "online"
            self.disc.append(s)
        for k, a in enumerate(who):
            self.dartists.append(dict(key="da-%d" % (7001 + k), deezerId=7001 + k, artist=a, _art="da%d" % k, reason="Like %s" % data.ARTISTS[k], topSongs=[s for s in self.disc if s["artist"] == a][:5]))
            t = [s for s in self.disc if s["artist"] == a]
            self.dalbums.append(dict(key="db-%d" % (8001 + k), deezerId=8001 + k, title="%s %s" % (data.S1[k], data.S2[15 - k]), artist=a, _art="db%d" % k, year=2020 + k % 6, recordType="ep" if k % 3 == 0 else "album", explicit=False,
                                     reason="More from %s" % a, trackCount=len(t), tracks=t, pending=0))

    def song(self, i, name, artist, album, tag, k):
        return {"Id": i, "Name": name, "Type": "Audio", "MediaType": "Audio", "Artists": [artist], "ArtistItems": [], "AlbumArtist": artist, "Album": album, "RunTimeTicks": 60 * SEC, "ImageTags": {"Primary": tag}, "BackdropImageTags": [],
                "ProductionYear": 2024, "Genres": ["Indie"], "SortName": name.lower(), "IndexNumber": None, "DateCreated": iso(datetime.now(timezone.utc)), "_parents": [self.lib.views["music"]],
                "_file": "song-%02d.%s" % (k % 24, {5: "flac", 11: "m4a"}.get(k % 24, "mp3")), "_lyrics": "words",
                "_ud": {"IsFavorite": False, "Played": False, "PlaybackPositionTicks": 0, "PlayCount": 0}}

    def found_online(self, term, n):
        """song number n that a search for `term` finds on the internet: the same one each time"""
        k = self.terms.setdefault((term.lower(), n), len(self.terms) + 1)
        i = mk(KIND["online"], k)
        if i not in self.online:
            t = " ".join(w.capitalize() for w in term.split()) or "Untitled"
            self.online[i] = self.song(i, "%s (%s)" % (t, ["Demo", "Remix", "Live", "Acoustic", "Extended"][n % 5]) if n else t, ["Garage Pigeons", "Attic Weather", "Uploader Nine"][n % 3], None, "yt%d" % k, k)
        return self.online[i]

    # changes that happen by themselves as time passes

    def tick(self):
        now, out = time.time(), []
        with self.lock:
            r = self.room
            if r and r.queue and r.line and r.line.get("playing"):  # the song that plays in a room, and the next two, are filed by themselves
                keys = [x["key"] for x in r.queue]
                k = keys.index(r.at()[0]) if r.at()[0] in keys else 0
                for x in r.queue[k:k + 3]:
                    if x["external"]:
                        self.filed.setdefault(norm(x["itemId"]), now + self.sw["saveSec"])
            for i, at in list(self.filed.items()):
                s = self.online.get(i)
                if s is not None and at <= now and i not in self.lib.items:
                    s["ImageTags"] = {"Primary": "p1"}
                    s["DateCreated"] = iso(datetime.now(timezone.utc))
                    s["CanDelete"] = True
                    self.lib.items[i] = s
                    self.mine.append(i)
                    for d in self.disc:
                        if d.get("id") == i:
                            d.update(inLibrary=True, ready="instant")
                    out += [{"type": "songSaved", "id": i}, {"type": "lyricsReady", "id": i, "version": self.version(s)}]
            for k, at in list(self.warm.items()):
                if at <= now:
                    del self.warm[k]
                    for d in self.disc:
                        if d["key"] == k and d["status"] == "ok":
                            d["ready"] = "instant"
            if 0 < self.late <= now:
                s = self.lib.items.get(mk(KIND["song"], 8))
                self.late = -1
                if s:
                    s["_lyrics"], s["HasLyrics"] = "words", True
                    out.append({"type": "lyricsReady", "id": s["Id"], "version": self.version(s)})
            for t, at in list(self.jobs.items()):
                if now - at >= self.sw["libSec"] and not self.owned(t):
                    self.take_in(t)
        for m in out:
            if m["type"] == "songSaved":
                if self.room and any(norm(x["itemId"]) == m["id"] and x["external"] for x in self.room.queue):
                    for x in self.room.queue:
                        x["external"] = x["external"] and norm(x["itemId"]) != m["id"]
                    self.room.tell(True)
                    continue  # (in a room it is the queue that says so)
            self.push(m)

    def owned(self, t):
        i = self.lib_id(t)
        return i if i in self.lib.items else None

    def lib_id(self, t):
        t = int(t)
        return mk(KIND["movie"], t - 800000) if t < 810000 else mk(KIND["series"], t - 810000) if t < 900000 else mk(KIND["movie"], t)

    def take_in(self, t):
        c = self.lib.catalogue.get(int(t))
        if not c:
            return
        i = self.lib_id(t)
        self.lib.add(i, c["title"], "Movie", [self.lib.views["movies"]], ProductionYear=c["year"], Overview=data.blurb(t), Genres=["Drama"], ProviderIds={"Tmdb": str(t)}, People=data.people(t, 7), CanDelete=True, BackdropImageTags=["b1"],
                     DateCreated=iso(datetime.now(timezone.utc)), Path="/media/Films/%s.mp4" % c["title"], **self.lib.video(i, c["title"]))
        self.notes.insert(0, dict(id="av-%s" % t, kind="available", title=c["title"], body="Ready to watch", date=iso(datetime.now(timezone.utc)), poster="/p%s.jpg" % t, itemId=i, mediaType="movie"))

    def push(self, m):
        frame = ws_frame(json.dumps(m).encode())
        for s in list(self.sockets):
            try:
                s.sendall(frame)
            except OSError:
                if s in self.sockets:
                    self.sockets.remove(s)

    def version(self, s):
        how = s.get("_lyrics", "none")
        if how == "blocked":
            return "blocked"
        return "none" if how in ("none", "late", "lines", "plain") else "w-%s%s%s" % ("long-" if os.environ.get("LONG_LYRICS") else "", how, s["Id"][-6:])

    def find(self, i):
        """an item by its id: in the library, online, or a film search found that isn't here"""
        i = norm(i)
        if i in self.lib.items:
            return self.lib.items[i]
        if i in self.online:
            return self.online[i]
        if i.startswith(KIND["stub"]) and num(i) in self.lib.catalogue:
            c = self.lib.catalogue[num(i)]
            return {"Id": i, "Name": c["title"], "Type": "Movie", "MediaType": "Video", "ProductionYear": c["year"], "ProviderIds": {"Tmdb": str(c["tmdb"])}, "ImageTags": {"Primary": "p1"}, "BackdropImageTags": [], "_parents": [],
                    "SortName": c["title"].lower(), "_ud": {"IsFavorite": False, "Played": False, "PlaybackPositionTicks": 0, "PlayCount": 0}}
        return None


def norm(i):
    return (i or "").replace("-", "").lower()


def loose(s):
    return " ".join(re.sub(r"[^a-z0-9]+", " ", re.sub(r"['’‘`]", "", (s or "").lower())).split())


def ws_frame(b, op=1):
    n = len(b)
    return bytes([0x80 | op]) + (bytes([n]) if n < 126 else b"\x7e" + struct.pack(">H", n)) + b


S = State()


# items as the server sends them

def user_data(it):
    u = dict(it["_ud"], Key=it["Id"], ItemId=it["Id"])
    t = it.get("RunTimeTicks") or 0
    if u["PlaybackPositionTicks"] and t:
        u["PlayedPercentage"] = u["PlaybackPositionTicks"] / t * 100
    if it["Type"] in ("Series", "Season"):
        eps = [x for x in S.lib.items.values() if x["Type"] == "Episode" and it["Id"] in x["_parents"]]
        left = sum(not x["_ud"]["Played"] for x in eps)
        u.update(UnplayedItemCount=left, Played=bool(eps) and left == 0)
        if eps:
            u["PlayedPercentage"] = 100 * (len(eps) - left) / len(eps)
    return u


def show(it, fields="", everything=False):
    want = {f.strip().lower() for f in (fields or "").split(",")}
    out = {}
    for k, v in it.items():
        if k[0] == "_" or v is None:
            continue
        # the long details only come when they are named, as on the real server
        if everything or k.lower() not in FIELDS or k.lower() in want:
            out[k] = v
    out["UserData"] = user_data(it)
    out["IsFolder"] = it["Type"] in ("Series", "Season", "MusicAlbum", "MusicArtist", "Playlist", "Folder", "PhotoAlbum", "CollectionFolder")
    if it["Type"] == "TvChannel" and ("currentprogram" in want or everything):
        now = programme(it)
        if now:
            out["CurrentProgram"] = now
    return out


def programme(it, at=None):
    k, now = num(it["Id"]), at or datetime.now(timezone.utc)
    if k % 6 == 0:
        return None  # a channel with no guide
    m = 30 if k % 2 else 60
    start = now.replace(minute=now.minute // m * m, second=0, microsecond=0)
    return {"Id": "ee" + it["Id"][2:], "Name": data.PROGRAMMES[(k + int(start.timestamp()) // 1800) % 6], "StartDate": iso(start), "EndDate": iso(start + timedelta(minutes=m)), "ChannelId": it["Id"]}


def result(items, q=None, fields="", total=None):
    q = q or {}
    n = len(items) if total is None else total
    start = int(q.get("startindex") or 0)
    lim = q.get("limit")
    if total is None:
        items = items[start:start + int(lim)] if lim not in (None, "") else items[start:]
    return {"Items": [show(i, q.get("fields") or fields) for i in items], "TotalRecordCount": n, "StartIndex": start}


def split(v, by=","):
    return [x for x in re.split("[%s|]" % by, v or "") if x]


def yes(v):
    return str(v).lower() in ("true", "1")


def rand():
    return random.Random(S.sw["seed"]) if S.sw["seed"] is not None else random


def query(q):
    """GET /Items"""
    L = S.lib
    ids = split(q.get("ids"))
    if ids:
        got = [S.find(i) for i in ids if not (S.sw["unlisted"] and norm(i) in S.online and norm(i) not in L.items)]
        return [x for x in got if x]
    parent, types = norm(q.get("parentid")), {t.lower() for t in split(q.get("includeitemtypes"))}
    deep = yes(q.get("recursive")) or bool(q.get("searchterm"))
    if parent in L.playlists:
        out = [L.items[s] for _, s in L.playlists[parent] if s in L.items]
    elif parent:
        if parent not in L.items:
            raise Bad(404)
        out = [x for x in L.items.values() if (parent in x["_parents"] if deep else x["_parents"] and x["_parents"][-1] == parent)]
    elif deep or types:
        out = [x for x in L.items.values() if x["Type"] not in ("CollectionFolder", "UserView", "Genre", "MusicGenre")]
    else:
        out = [L.items[v] for v in L.views.values()]
    online = types == {"audio"} and not yes(q.get("local"))
    if online and parent and not deep and L.items[parent]["Type"] == "MusicAlbum":
        # the plugin fills an album's gaps from the internet
        al = L.items[parent]
        for n in range(2):
            s = S.found_online(al["Name"] + " bonus", n)
            s.update(Album=al["Name"], AlbumId=al["Id"], IndexNumber=al.get("ChildCount", 0) + n + 1, ParentIndexNumber=1)
            out.append(s)
    if types:
        out = [x for x in out if x["Type"].lower() in types]
    not_ = {norm(i) for i in split(q.get("excludeitemids"))}
    if not_:
        out = [x for x in out if x["Id"] not in not_]
    for k, f in (("albumids", lambda x, v: x.get("AlbumId") in v),
                 ("artistids", lambda x, v: any(a["Id"] in v for a in x.get("ArtistItems") or []) or any(a["Id"] in v for a in x.get("AlbumArtists") or [])),
                 ("albumartistids", lambda x, v: any(a["Id"] in v for a in x.get("AlbumArtists") or [])),
                 ("personids", lambda x, v: any(p["Id"] in v for p in x.get("People") or [])),
                 ("studioids", lambda x, v: any(p["Id"] in v for p in x.get("Studios") or [])),
                 ("genreids", lambda x, v: bool({L.items[g]["Name"] for g in v if g in L.items} & set(x.get("Genres") or [])))):
        if q.get(k):
            v = {norm(i) for i in split(q[k])}
            out = [x for x in out if f(x, v)]
    if q.get("artistids") and online:
        who = L.items.get(norm(split(q["artistids"])[0]))
        if who:
            out += [S.found_online(who["Name"] + " rarity", n) for n in range(3)]
    if q.get("genres"):
        g = {x.lower() for x in q["genres"].split("|")}
        out = [x for x in out if g & {y.lower() for y in x.get("Genres") or []}]
    if q.get("years"):
        out = [x for x in out if str(x.get("ProductionYear")) in split(q["years"])]
    if q.get("mediatypes"):
        m = {x.lower() for x in split(q["mediatypes"])}
        out = [x for x in out if (x.get("MediaType") or "").lower() in m]
    if q.get("minpremieredate"):
        out = [x for x in out if (x.get("PremiereDate") or "") >= q["minpremieredate"][:19]]
    if q.get("maxpremieredate"):
        out = [x for x in out if x.get("PremiereDate") and x["PremiereDate"][:19] <= q["maxpremieredate"][:19]]
    if q.get("searchterm"):
        w = loose(q["searchterm"]).split()
        out = [x for x in out if all(k in loose(x["Name"]) for k in w)]
    if q.get("namestartswith"):
        out = [x for x in out if x["SortName"].startswith(q["namestartswith"].lower())]
    if q.get("imagetypes"):
        for k in split(q["imagetypes"]):
            out = [x for x in out if (x.get("BackdropImageTags") if k.lower() == "backdrop" else k in x["ImageTags"])]
    fl = {x.lower() for x in split(q.get("filters"))}
    ud = lambda x: user_data(x) if x["Type"] in ("Series", "Season") else x["_ud"]
    if "isfavorite" in fl or yes(q.get("isfavorite")):
        out = [x for x in out if x["_ud"]["IsFavorite"]]
    if "isplayed" in fl or yes(q.get("isplayed")):
        out = [x for x in out if ud(x)["Played"] or x["_ud"]["PlayCount"] or (x["Type"] == "MusicAlbum" and num(x["Id"]) % 2)]
    if "isunplayed" in fl or str(q.get("isplayed")).lower() == "false":
        out = [x for x in out if not ud(x)["Played"]]
    if "isresumable" in fl:
        out = [x for x in out if x["_ud"]["PlaybackPositionTicks"]]
    if yes(q.get("haslyrics")):
        out = [x for x in out if x.get("HasLyrics")]
    return order(out, q)


def order(out, q):
    keys, how = split(q.get("sortby")), split(q.get("sortorder"))
    simple = {"SortName": lambda x: x["SortName"], "Name": lambda x: x["SortName"], "DateCreated": lambda x: x.get("DateCreated") or "", "PremiereDate": lambda x: x.get("PremiereDate") or "",
              "ProductionYear": lambda x: x.get("ProductionYear") or 0, "PlayCount": lambda x: x["_ud"]["PlayCount"], "DatePlayed": lambda x: x["_ud"].get("LastPlayedDate") or "",
              "ParentIndexNumber": lambda x: x.get("ParentIndexNumber") or 0, "IndexNumber": lambda x: x.get("IndexNumber") or 0, "CommunityRating": lambda x: x.get("CommunityRating") or 0,
              "Album": lambda x: x.get("Album") or "", "AlbumArtist": lambda x: x.get("AlbumArtist") or "", "Runtime": lambda x: x.get("RunTimeTicks") or 0,
              "SeriesSortName": lambda x: (x.get("SeriesName") or "").lower(), "IsFavoriteOrLiked": lambda x: not x["_ud"]["IsFavorite"]}
    by = {k.lower(): v for k, v in simple.items()}
    if "random" in [k.lower() for k in keys]:
        out = list(out)
        rand().shuffle(out)
        return out
    for n in reversed(range(len(keys))):
        f = by.get(keys[n].lower())
        if f:
            d = how[min(n, len(how) - 1)].lower() if how else "ascending"
            out = sorted(out, key=f, reverse=d.startswith("desc"))
    return out


def episodes(show_id, season=None):
    out = [x for x in S.lib.items.values() if x["Type"] == "Episode" and x["SeriesId"] == show_id and (not season or x["SeasonId"] == season)]
    return sorted(out, key=lambda x: (x["ParentIndexNumber"] or 999, x["IndexNumber"]))


def next_up(q):
    ids = [norm(q["seriesid"])] if q.get("seriesid") else [x["Id"] for x in S.lib.items.values() if x["Type"] == "Series"]
    out = []
    for i in ids:
        eps = [e for e in episodes(i) if e["ParentIndexNumber"]]
        seen = [n for n, e in enumerate(eps) if e["_ud"]["Played"] or e["_ud"]["PlaybackPositionTicks"]]
        if not seen and not q.get("seriesid"):
            continue
        at = 0 if not seen else seen[-1] + (1 if eps[seen[-1]]["_ud"]["Played"] else 0)
        if at < len(eps):
            out.append(eps[at])
    return out


# titles outside the library

def tile(t):
    c = S.lib.catalogue[t]
    return {"t": "s" if c["tv"] else "m", "id": t, "title": c["title"], "year": str(c["year"]), "poster": "/p%d.jpg" % t, "backdrop": "/b%d.jpg" % t}


def own_tile(it):
    t = it["ProviderIds"]["Tmdb"]
    return {"t": "s" if it["Type"] == "Series" else "m", "id": int(t), "title": it["Name"], "year": str(it["ProductionYear"]), "poster": "/p%s.jpg" % t, "backdrop": "/b%s.jpg" % t}


def tiles(seed, n, tv=None):
    ts = [t for t, c in S.lib.catalogue.items() if tv is None or c["tv"] == tv]
    random.Random(str(seed)).shuffle(ts)
    return [tile(t) for t in ts[:n]]


def title(kind, t):
    t = int(t)
    own = S.owned(t)
    if own:
        it = S.lib.items[own]
        return {"jellyfinId": own, "tmdb": str(t), "title": it["Name"], "year": str(it["ProductionYear"])}
    c = S.lib.catalogue.get(t)
    if not c or c["tv"] != (kind == "tv"):
        raise Bad(404)
    st = next((2 for r in S.requests if r["tmdbId"] == str(t)), 5 if t in S.jobs else 1)
    d = dict(jellyfinId=None, tmdb=str(t), title=c["title"], year=str(c["year"]), runtime=str(3 if not c["tv"] else c["runtime"]), age="PG", score=6.0 + t % 30 / 10, genres=["Drama", "Mystery"], overview=data.blurb(t),
             tagline="Bring an umbrella.", director=data.person(t % 200), cast=[dict(name=p["Name"], role=p.get("Role"), photo="/n%d.jpg" % num(p["Id"])) for p in data.people(t, 9)[1:]], poster="/p%d.jpg" % t, backdrop="/b%d.jpg" % t,
             trailer="https://video.example/trailer/%d" % t, canPlayNow=not c["tv"] and t % 5 != 0, seerrStatus=st, hasSeerrUser=True, virtualId=None if c["tv"] else mk(KIND["stub"], t))
    if c["tv"]:
        d["seasons"] = [{"n": n, "name": "Season %d" % n} for n in range(1, 2 + t % 4)]
    return d


def home():
    if not S.sw["seerr"]:
        return {"ready": False, "seerr": False}
    sv = [("Lantern+", "network"), ("Pinflix", "provider"), ("Kettle TV", "network"), ("Owlbox", "provider"), ("Tin Channel", "network"), ("Moonreel", "provider")]
    col = ["#82171A", "#1A5C82", "#2F6B3A", "#6B4A1F", "#4A2F6B", "#7A2F55", "#1F6B66", "#5B5B22"]
    return {"ready": True, "seerr": True, "services": [dict(id="s%d" % (k + 1), name=n, logo="/l%d.png" % (k + 1), kind=t) for k, (n, t) in enumerate(sv)],
            "genres": [dict(id=str(k + 1), name=n, count=12 + k * 7, backdrop="/g%d.jpg" % (k + 1), tint=col[k % 8]) for k, n in enumerate(data.FILM_GENRES)],
            "sections": [{"title": "Trending", "items": tiles("trend", 20)}, {"title": "Popular Movies", "items": tiles("pm", 20, False)}, {"title": "Popular Series", "items": tiles("ps", 20, True)}]}


def service_name(i):
    return next((s for s in home().get("services") or [] if s["id"] == i), None)


def collection(kind, i):
    if kind == "Service":
        s = service_name(i)
        if not s:
            raise Bad(404)
        return dict(name=s["name"], logo=s["logo"], kind=s["kind"], items=tiles("sv" + i, 40), pages=3)
    g = next((x for x in home().get("genres") or [] if i.lower() in (x["id"], x["name"].lower())), None)
    if not g:
        raise Bad(404)
    own = [own_tile(x) for x in S.lib.items.values() if x["Type"] in ("Movie", "Series") and g["name"] in x["Genres"] and x["ProviderIds"].get("Tmdb")]
    return dict(name=g["name"], backdrop=g["backdrop"], tint=g["tint"], items=own + tiles("g" + g["id"], 40), pages=3)


def job(t):
    """an on-demand download, worked out from how long ago it was asked for"""
    at = S.jobs.get(int(t))
    if at is None:
        if int(t) in S.lib.catalogue or not S.owned(t):
            raise Bad(404)
        return {"Status": "InLibrary", "Progress": 1.0, "Quality": "1080p"}
    s, g, l = time.time() - at, S.sw["gateSec"], max(S.sw["libSec"], 1)
    st = "InLibrary" if s >= l else "Requested" if s < g * 0.2 else "Grabbing" if s < g * 0.35 else "Preparing" if s < g * 0.5 else "Streaming"
    k = max(0.0, min(1.0, s / g if g else 1.0))
    return {"Status": st, "Progress": round(min(1.0, s / l), 4), "Quality": "720p", "SizeGb": 1.4, "Gate": {"Open": s >= g, "HeaderTail": k > 0.6, "Fraction": k > 0.8, "Speed": k > 0.95, "Progress": round(k, 3)}}


# the handler

class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "Pretend/1"
    disable_nagle_algorithm = True

    def log_message(self, *a):
        pass

    def do_GET(self):
        self.handle_any()
    do_POST = do_DELETE = do_HEAD = do_PUT = do_PATCH = do_GET

    def handle_any(self):
        u = urlsplit(self.path)
        self.p = unquote(u.path).rstrip("/") or "/"
        self.raw = {}
        for k, v in parse_qsl(u.query):
            self.raw[k] = v
        self.q = {k.lower(): v for k, v in self.raw.items()}
        n = int(self.headers.get("Content-Length") or 0)
        self.body = self.rfile.read(n) if n else b""
        self.sent = False
        admin = self.p.startswith("/__")
        entry = None
        if not admin:
            text = self.body[:4000]
            entry = {"time": round(time.time(), 3), "method": self.command, "path": self.p, "query": {k: v for k, v in self.raw.items() if k.lower() != "api_key"},
                     "body": self.json(None) if n < 200_000 and "json" in self.headers.get("Content-Type", "") else text.decode("latin-1"), "range": self.headers.get("Range"), "status": None}
            with S.lock:
                S.log.append(entry)
                del S.log[:-8000]
            print("%s %s %s" % (time.strftime("%H:%M:%S"), self.command, self.path), flush=True)
            if S.sw["down"]:
                return self.drop()
            wait = S.sw["latency"] + (S.sw["imageLatency"] if "/Images/" in self.p or "/Img/" in self.p else 0)
            if wait:
                time.sleep(wait / 1000)
            S.tick()
        self.entry = entry
        try:
            for start, code in S.sw["fail"].items():
                if not admin and self.p.lower().startswith(start.lower()):
                    raise Bad(int(code))
            self.route()
            if not self.sent:
                self.send(204)
        except Bad as e:
            if not self.sent:
                self.send(e.code, e.why.encode(), "text/plain")
        except (BrokenPipeError, ConnectionResetError, socket.timeout):
            self.close_connection = True
        except Exception as e:  # a mistake here must be seen, not taken for the app's
            import traceback
            traceback.print_exc()
            sys.stderr.flush()
            if not self.sent:
                self.send(500, ("the pretend server broke: %r" % e).encode(), "text/plain")

    def drop(self):
        self.close_connection = True
        try:
            self.connection.shutdown(socket.SHUT_RDWR)
        except OSError:
            pass

    def json(self, other=None):
        try:
            return json.loads(self.body or b"null")
        except ValueError:
            return other

    def send(self, code, b=b"", kind="application/json; charset=utf-8", **head):
        self.sent = True
        if self.entry:
            self.entry["status"] = code
        self.send_response(code)
        if code not in (204, 304):
            self.send_header("Content-Type", kind)
            self.send_header("Content-Length", str(len(b)))
        for k, v in head.items():
            self.send_header(k.replace("_", "-"), v)
        self.end_headers()
        if self.command != "HEAD" and code not in (204, 304):
            self.wfile.write(b)

    def ok(self, o, **head):
        self.send(200, json.dumps(o, ensure_ascii=False).encode(), **head)

    def who(self):
        a = self.headers.get("Authorization") or self.headers.get("X-Emby-Authorization") or ""
        m = re.search(r'Token="?([^",]+)', a)
        t = m.group(1) if m else self.headers.get("X-Emby-Token") or self.q.get("api_key") or self.q.get("apikey")
        name = (t or "").replace("pretend-token-", "")
        return name if t and t.startswith("pretend-token-") and name in USERS and not S.sw["signedOut"] else None

    def user(self, name):
        i = mk(KIND["user"], USERS[name][2])
        return {"Id": i, "Name": name, "ServerId": "mock", "HasPassword": True, "Policy": {"IsAdministrator": USERS[name][1], "EnableContentDownloading": True, "EnableMediaPlayback": True}, "Configuration": {}}

    def base(self):
        return "http://" + (self.headers.get("Host") or "127.0.0.1:8770")

    def route(self):
        p, m = self.p, self.command
        if p.startswith("/__"):
            return self.control(p)
        low = p.lower()
        for rx, methods, open_, fn in ROUTES:
            g = rx.match(p)
            if g and (m in methods or (m == "HEAD" and "GET" in methods)):
                self.me = self.who()
                if not open_ and not self.me:
                    raise Bad(401)
                if not S.sw["plugin"] and re.match(r"/(jellyui|monarth|ytsearch|ondemand)/", low):
                    raise Bad(404)
                return fn(self, *g.groups())
        print("NOT ANSWERED: %s %s" % (m, self.path), flush=True)
        raise Bad(404, "the pretend server has no such address")

    def control(self, p):
        self.entry = None
        if p == "/__log/clear":
            S.log.clear()
            return self.ok([])
        if p == "/__log":
            with S.lock:
                l = list(S.log)
            if self.q.get("path"):
                l = [e for e in l if self.q["path"].lower() in e["path"].lower()]
            if self.q.get("since"):
                l = [e for e in l if e["time"] >= float(self.q["since"])]
            return self.ok(l)
        if p == "/__set":
            o = self.json({}) or {}
            if o.pop("reset", False):
                with S.lock:
                    S.reset()
            bad = [k for k in o if k not in SWITCHES]
            if bad:
                raise Bad(400, "no such switch: " + ", ".join(bad))
            S.sw.update(o)
            # "longnames": every song's name and artist too long for their places
            for it in S.lib.items.values():
                if it["Type"] == "Audio" and o.get("longnames") is not None:
                    for k in ("Name", "Album"): it.setdefault("_was", {}).setdefault(k, it[k]); it[k] = it["_was"][k] + (" (The Extraordinarily Long Extended Anniversary Remaster)" if o["longnames"] else "")
                    it["_was"].setdefault("Artists", it["Artists"]); it["Artists"] = [x + ", His Entire Travelling Orchestra and Every Last One of Their Friends" for x in it["_was"]["Artists"]] if o["longnames"] else it["_was"]["Artists"]
            for n in o.get("wordless") or []:
                S.lib.items[mk(KIND["song"], int(n))].update(_lyrics="none", HasLyrics=False)
            for n in o.get("worded") or []:
                S.lib.items[mk(KIND["song"], int(n))].update(_lyrics="words", HasLyrics=True)
            if o.get("down") or o.get("live") is False:
                for s in list(S.sockets):
                    try:
                        s.shutdown(socket.SHUT_RDWR)
                    except OSError:
                        pass
            return self.ok(S.sw)
        if p == "/__guest":
            return self.ok(guest(self.json({}) or {}))
        if p == "/__room":
            return self.ok(room(self.json({}) or {}))
        if p == "/__push":
            S.push(self.json({}))
            return self.ok({"to": len(S.sockets)})
        raise Bad(404)

    # files

    def file(self, name, kind, bps=0, song=False):
        path = os.path.join(ARGS.media, name) if ARGS.media else ""
        if not path or not os.path.isfile(path):
            raise Bad(404, "no media: run make_media.sh and pass --media")
        size, a, code = os.path.getsize(path), 0, 200
        b = size - 1
        plain = song and S.sw["noLength"]
        r = re.match(r"bytes=(\d*)-(\d*)$", self.headers.get("Range") or "")
        if r and (r.group(1) or r.group(2)) and not plain:
            if r.group(1):
                a, b = int(r.group(1)), min(int(r.group(2) or b), b)
            else:
                a = max(0, size - int(r.group(2)))
            if a > b:
                return self.send(416, Content_Range="bytes */%d" % size)
            code = 206
        self.sent = True
        self.entry["status"] = code
        self.send_response(code)
        self.send_header("Content-Type", kind)
        if plain:
            self.send_header("Connection", "close")
            self.close_connection = True
        else:
            self.send_header("Accept-Ranges", "bytes")
            self.send_header("Content-Length", str(b - a + 1))
            if code == 206:
                self.send_header("Content-Range", "bytes %d-%d/%d" % (a, b, size))
        self.end_headers()
        if self.command == "HEAD":
            return
        left, gone = b - a + 1, 0
        with open(path, "rb") as f:
            f.seek(a)
            while left > 0:
                if S.sw["down"] or (song and 0 < S.sw["cutAudio"] <= gone):
                    return self.drop()
                bps = S.sw["audioBps" if song else "videoBps"]  # read again each time: a test can change it half way
                d = f.read(min(left, max(1024, bps // 10) if bps else 65536))
                if not d:
                    break
                self.wfile.write(d)
                left -= len(d)
                gone += len(d)
                if bps:
                    time.sleep(len(d) / bps)

    def picture(self, key, seed, w, h, label, style=""):
        """native size w x h, shrunk to what was asked for, never blown up"""
        q = self.q
        k = 1.0
        fw, fh = int(q.get("fillwidth") or 0), int(q.get("fillheight") or 0)
        if fw or fh:
            k = min(k, max(fw / w, fh / h))
        for lim, side in ((q.get("maxwidth") or q.get("width"), w), (q.get("maxheight") or q.get("height"), h)):
            if lim:
                k = min(k, int(lim) / side)
        w, h = max(8, round(w * k)), max(8, round(h * k))
        c = (key, w, h, style, label)
        with S.lock:
            b = S.pictures.get(c)
            if b:
                S.pictures.move_to_end(c)
        if not b:
            b = pics.logo(label, w, h) if style == "logo" else pics.picture(seed, w, h, label)
            with S.lock:
                S.pictures[c] = b
                S.pictureBytes += len(b)
                while S.pictureBytes > 150_000_000:
                    S.pictureBytes -= len(S.pictures.popitem(last=False)[1])
        self.send(200, b, "image/png", Cache_Control="public, max-age=31536000")


ROUTES = []


def on(path, methods="GET", open_=False):
    """`{}` in a path stands for one part of it"""
    rx = re.compile("^(?:" + path.replace("{}", "([^/]+)") + ")$", re.I)

    def deco(fn):
        ROUTES.append((rx, methods.split(), open_, fn))
        return fn
    return deco


def item(i):
    it = S.find(i)
    if not it:
        raise Bad(404)
    return it


# --- sign-in and the server itself

@on("/System/Info/Public", open_=True)
def _(h):
    h.ok({"ServerName": "Pinmoor Test Server", "Version": "10.11.0", "ProductName": "Pretend Server", "Id": "mock", "StartupWizardCompleted": True, "LocalAddress": h.base()})


@on("/System/Ping", "GET POST", open_=True)
def _(h):
    h.ok("Pretend Server")


@on("/Users/AuthenticateByName", "POST", open_=True)
def _(h):
    b = h.json({}) or {}
    n = (b.get("Username") or "").lower()
    if n not in USERS or b.get("Pw") != S.password[n]:
        raise Bad(401)
    S.sw["signedOut"] = False
    h.ok({"User": h.user(n), "AccessToken": "pretend-token-" + n, "ServerId": "mock", "SessionInfo": {}})


@on("/DisplayPreferences/([^/]+)", "GET POST")
def _(h, name):
    # as Jellyfin does: made empty when first asked for, and a POST replaces all of it
    k = (h.me, h.q.get("client"), name)
    if not h.q.get("client"):
        raise Bad(400)
    if h.command == "POST":
        S.prefs[k] = {a: str(b) for a, b in (h.json({}).get("CustomPrefs") or {}).items()}
        return h.send(204, b"")
    h.ok({"Id": name, "SortBy": "SortName", "RememberIndexing": False, "PrimaryImageHeight": 250, "PrimaryImageWidth": 250, "ScrollDirection": "Horizontal", "ShowBackdrop": True,
          "RememberSorting": False, "SortOrder": "Ascending", "ShowSidebar": False, "Client": k[1], "CustomPrefs": {"skipForwardLength": "30000", **S.prefs.get(k, {})}})


@on("/Users/Me")
def _(h):
    h.ok(h.user(h.me))


@on("/Users/{}/Password", "POST")
def _(h, u):
    b = h.json({}) or {}
    if USERS[h.me][1] and norm(u) != mk(KIND["user"], USERS[h.me][2]):
        return  # (an administrator needs no old password for someone else)
    if b.get("CurrentPw") != S.password[h.me]:
        raise Bad(403)
    S.password[h.me] = b.get("NewPw") or ""


@on("/Sessions/Logout", "POST")
def _(h):
    pass


@on("/QuickConnect/Authorize", "POST")
def _(h):
    if h.q.get("code") != "123456":
        raise Bad(404)
    h.ok(True)


@on("/QuickConnect/Enabled", open_=True)
def _(h):
    h.ok(True)


@on("/ScheduledTasks")
def _(h):
    n = datetime.now(timezone.utc)
    h.ok([{"Id": "t1", "Name": "Scan the shelves", "State": "Running", "CurrentProgressPercentage": 42.5},
          {"Id": "t2", "Name": "Make scrubbing pictures", "State": "Idle", "LastExecutionResult": {"Status": "Completed", "EndTimeUtc": iso(n - timedelta(hours=5))}},
          {"Id": "t3", "Name": "Tidy the cupboard", "State": "Idle", "LastExecutionResult": {"Status": "Failed", "EndTimeUtc": iso(n - timedelta(hours=11)), "ErrorMessage": "The cupboard was locked"}}])


# --- the dashboard (administrators only)

def boss(h):
    if not USERS[h.me][1]:
        raise Bad(403)


POLICY = {"IsAdministrator": False, "IsDisabled": False, "EnableRemoteAccess": True, "EnableContentDownloading": True, "EnableContentDeletion": False, "EnableLiveTvAccess": True,
          "EnableVideoPlaybackTranscoding": True, "RemoteClientBitrateLimit": 0, "EnableAllFolders": True, "EnabledFolders": [], "SyncPlayAccess": "CreateAndJoinGroups"}
FEATURES = {"sections": [
    {"title": "Songs", "note": "How songs are fetched.", "fields": [
        {"key": "songs.online", "label": "Find songs online", "type": "toggle", "value": True},
        {"key": "songs.kind", "label": "Song files", "type": "choice", "value": "opus", "options": [{"value": "opus", "label": "Opus"}, {"value": "flac", "label": "FLAC"}]},
        {"key": "songs.many", "label": "At once", "type": "number", "value": 3, "min": 1, "max": 8, "step": 1, "unit": "songs"}]},
    {"title": "Storage", "fields": [
        {"key": "storage.enabled", "label": "Storage limit", "type": "toggle", "value": False},
        {"key": "storage.name", "label": "Name", "type": "text", "value": "Pinmoor"},
        {"key": "storage.version", "label": "Version", "type": "info", "value": "3.2"},
        {"key": "lyrics.again", "label": "Look for lyrics again", "type": "action", "confirm": "It takes a few minutes."}]}]}


@on("/System/Info")
def _(h):
    boss(h)
    h.ok({"ServerName": "Pinmoor Test Server", "Version": "10.11.0", "HasPendingRestart": False})


@on("/System/Restart", "POST")
def _(h):
    boss(h)


@on("/Items/Counts")
def _(h):
    n = lambda k: sum(i["Type"] == k for i in S.lib.items.values())
    h.ok({"MovieCount": n("Movie"), "SeriesCount": n("Series"), "EpisodeCount": n("Episode"), "SongCount": n("Audio")})


@on("/Sessions")
def _(h):
    boss(h)
    film, song = mk(KIND["movie"], 3), mk(KIND["song"], 5)
    who = {"SupportsRemoteControl": True, "RemoteEndPoint": "192.0.2.7", "ApplicationVersion": "2.1"}
    l = [dict(who, Id="s1", UserName="guest", Client="Pretend TV", DeviceName="Living Room TV", DeviceId="tv", NowPlayingItem=S.lib.items[film],
              PlayState={"PositionTicks": 60 * 10_000_000, "IsPaused": False, "PlayMethod": "Transcode"},
              TranscodingInfo={"VideoCodec": "h264", "AudioCodec": "aac", "Bitrate": 6_200_000, "Height": 720, "IsVideoDirect": False, "TranscodeReasons": ["VideoCodecNotSupported", "ContainerBitrateExceedsLimit"]}),
         dict(who, Id="s2", UserName="Nell", Client="Pretend Web", DeviceName="Laptop", DeviceId="web", NowPlayingItem=S.lib.items[song], PlayState={"PositionTicks": 20 * 10_000_000, "IsPaused": True, "PlayMethod": "DirectPlay"}),
         {"Id": "s3", "UserName": "Otis", "Client": "Idle", "DeviceId": "idle"}]
    if S.playing:
        d = re.search(r'DeviceId="([^"]+)', h.headers.get("Authorization") or "")
        l.append(dict(who, Id="s4", UserName="demo", Client="Monarth", DeviceName="Android", DeviceId=d and d.group(1), NowPlayingItem=S.find(S.playing.get("ItemId")), PlayState={"PositionTicks": S.playing.get("PositionTicks"), "IsPaused": S.playing.get("IsPaused"), "PlayMethod": "DirectPlay"}))
    h.ok([{k: ({a: b for a, b in v.items() if a[0] != "_"} if k == "NowPlayingItem" and v else v) for k, v in x.items()} for x in l])


@on("/Sessions/{}/(Message|Playing/.+)", "POST")
def _(h, i, what):
    boss(h)


@on("/JellyUI/Admin/Health")
def _(h):
    boss(h)
    g = 1024 ** 3
    h.ok({"cpu": 23.4, "memoryUsed": 14 * g, "memoryTotal": 16 * g, "uptimeSeconds": 90000, "disks": [{"name": "System", "free": 90 * g, "total": 256 * g}, {"name": "Films", "free": 100 * g, "total": 4000 * g}]})


@on("/JellyUI/Admin/Settings", "GET POST")
def _(h):
    boss(h)
    if h.command == "POST":
        b = h.json({}) or {}
        for s in FEATURES["sections"]:
            for f in s["fields"]:
                if f["key"] in b:
                    if b[f["key"]] == "":
                        return h.send(400, json.dumps({"error": "A name is needed."}).encode())
                    f["value"] = b[f["key"]]
    h.ok(FEATURES)


@on("/JellyUI/Admin/Action/{}", "POST")
def _(h, k):
    boss(h)


@on("/Users")
def _(h):
    boss(h)
    n = datetime.now(timezone.utc)
    h.ok([dict(h.user(u), LastActivityDate=iso(n - timedelta(hours=5 * i, minutes=3)), Policy=dict(POLICY, IsAdministrator=v[1])) for i, (u, v) in enumerate(USERS.items())])


@on("/Users/New", "POST")
def _(h):
    boss(h)
    if (h.json({}) or {}).get("Name", "").lower() in USERS:
        raise Bad(400)
    h.ok({"Id": "new"})


@on("/Users/{}/Policy", "POST")
def _(h, u):
    boss(h)
    POLICY_OF[u] = h.json({})


POLICY_OF = {}


@on("/Users/([0-9a-f-]{32,36})", "GET DELETE")
def _(h, u):
    boss(h)
    if h.command == "DELETE":
        return
    n = next((k for k, v in USERS.items() if mk(KIND["user"], v[2]) == norm(u)), None)
    if not n:
        raise Bad(404)
    h.ok(dict(h.user(n), LastActivityDate=iso(datetime.now(timezone.utc) - timedelta(hours=5)), Policy=POLICY_OF.get(u) or dict(POLICY, IsAdministrator=USERS[n][1])))


@on("/Library/VirtualFolders")
def _(h):
    boss(h)
    h.ok([{"Name": n, "CollectionType": k, "Locations": ["/media/" + n.lower()], "ItemId": mk(KIND["view"], i + 1), "RefreshStatus": "Active" if i == 1 else "Idle", "RefreshProgress": 37.0 if i == 1 else None}
          for i, (n, k) in enumerate([("Films", "movies"), ("Shows", "tvshows"), ("Music", "music"), ("Books", "books")])])


@on("/Items/{}/Refresh", "POST")
def _(h, i):
    boss(h)


@on("/Library/Refresh", "POST")
def _(h):
    boss(h)


@on("/ScheduledTasks/Running/{}", "POST DELETE")
def _(h, i):
    boss(h)


@on("/System/ActivityLog/Entries")
def _(h):
    boss(h)
    a, k, n = int(h.q.get("startindex") or 0), int(h.q.get("limit") or 50), datetime.now(timezone.utc)
    h.ok({"TotalRecordCount": 70, "Items": [{"Id": 70 - i, "Name": "demo played a made-up song (%d)" % i if i % 7 else "A made-up error", "ShortOverview": "" if i % 3 else "A little more about it", "Date": iso(n - timedelta(minutes=9 * i)), "Severity": "Information" if i % 7 else "Error"} for i in range(a, min(70, a + k))]})


@on("/System/Logs")
def _(h):
    boss(h)
    n = datetime.now(timezone.utc)
    h.ok([{"Name": "log_2.log", "DateModified": iso(n - timedelta(minutes=2)), "Size": 481_000}, {"Name": "log_1.log", "DateModified": iso(n - timedelta(days=1)), "Size": 2_900_000}])


@on("/System/Logs/Log")
def _(h):
    boss(h)
    h.send(200, "".join("[10:%02d:%02d] [%s] Pretend line %d\n" % (i // 60 % 60, i % 60, "ERR" if i % 40 == 0 else "WRN" if i % 15 == 0 else "INF", i) for i in range(900)).encode(), "text/plain")


@on("/(?:socket|Monarth/Live)")
def _(h):
    key = h.headers.get("Sec-WebSocket-Key")
    monarth = "monarth" in h.p.lower()
    if not key or (monarth and not S.sw["live"]):
        raise Bad(404)
    h.sent = True
    h.entry["status"] = 101
    h.close_connection = True
    h.send_response(101)
    h.send_header("Upgrade", "websocket")
    h.send_header("Connection", "Upgrade")
    h.send_header("Sec-WebSocket-Accept", base64.b64encode(hashlib.sha1((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encode()).digest()).decode())
    h.end_headers()
    c = h.connection
    c.sendall(ws_frame(json.dumps({"type": "hello", "v": 1} if monarth else {"MessageType": "ForceKeepAlive", "Data": 60}).encode()))
    if monarth:
        S.sockets.append(c)
    stop = threading.Event()

    def clock():  # what falls due while the app asks for nothing (a song filed, late lyrics)
        while not stop.wait(1):
            S.tick()
    if monarth:
        threading.Thread(target=clock, daemon=True).start()
    try:
        while True:
            a = h.rfile.read(2)
            came = time.time() * 1000
            if len(a) < 2:
                break
            op, n = a[0] & 15, a[1] & 127
            if n == 126:
                n = struct.unpack(">H", h.rfile.read(2))[0]
            elif n == 127:
                n = struct.unpack(">Q", h.rfile.read(8))[0]
            mask = h.rfile.read(4) if a[1] & 128 else b"\0\0\0\0"
            d = bytes(x ^ mask[k % 4] for k, x in enumerate(h.rfile.read(n)))
            if op == 8:
                c.sendall(ws_frame(d[:2], 8))
                break
            if op == 9:
                c.sendall(ws_frame(d, 10))
            if op == 1 and monarth and b'"time"' in d:  # the server's clock, for listening together
                c.sendall(ws_frame(json.dumps({"type": "time", "c": json.loads(d)["c"], "in": came, "out": time.time() * 1000}).encode()))
    except OSError:
        pass
    finally:
        stop.set()
        if c in S.sockets:
            S.sockets.remove(c)


# --- libraries and items

@on("/UserViews|/Users/[^/]+/Views")
def _(h):
    h.ok(result([S.lib.items[v] for v in S.lib.views.values()]))


@on("/(?:Users/[^/]+/)?Items")
def _(h):
    h.ok(result(query(h.q), h.q))


@on("/(?:UserItems|Users/[^/]+/Items)/Resume")
def _(h):
    l = [x for x in S.lib.items.values() if x["_ud"]["PlaybackPositionTicks"] and x["Type"] in ("Movie", "Episode")]
    h.ok(result(sorted(l, key=lambda x: x["_ud"].get("LastPlayedDate") or "", reverse=True), h.q))


@on("/(?:Users/[^/]+/)?Items/Latest")
def _(h):
    q = dict(h.q, recursive="true", sortby="DateCreated", sortorder="Descending")
    q.setdefault("includeitemtypes", "Movie,Series,MusicAlbum")
    h.ok(result(query(q), q)["Items"])


@on("/Items/Suggestions")
def _(h):
    l = query({"recursive": "true", "includeitemtypes": h.q.get("type", "Movie"), "sortby": "Random"})
    h.ok(result(l, h.q))


@on("/(?:Users/[^/]+/)?Items/{}")
def _(h, i):
    it = item(i)
    o = show(it, everything=True)
    o.setdefault("LockData", False)
    o.setdefault("LockedFields", [])
    o.setdefault("Tags", [])
    h.ok(o)


@on("/Items/{}", "POST")
def _(h, i):
    it, b = item(i), h.json({}) or {}
    if not USERS[h.me][1]:
        raise Bad(403)
    for k in ("Name", "Overview", "Taglines", "ProductionYear", "PremiereDate", "OfficialRating", "CommunityRating", "Status", "Genres", "Studios", "OriginalTitle", "ForcedSortName", "Album", "AlbumArtist", "IndexNumber",
              "ParentIndexNumber", "LockData", "LockedFields", "ProviderIds", "Tags"):
        if k in b:
            it[k] = b[k]
    if b.get("ForcedSortName") or "Name" in b:
        it["SortName"] = (b.get("ForcedSortName") or it["Name"] or "").lower()
    known = {x["Name"]: x["Id"] for x in S.lib.items.values() if x["Type"] == "MusicArtist"}
    for k in ("ArtistItems", "AlbumArtists"):
        if isinstance(b.get(k), list):
            it[k] = [{"Name": x["Name"], "Id": x.get("Id") or known.get(x["Name"]) or hashlib.md5(x["Name"].encode()).hexdigest()} for x in b[k] if x.get("Name")]
    if "ArtistItems" in b:
        it["Artists"] = [x["Name"] for x in it["ArtistItems"]]
    if it["Type"] == "MusicAlbum":
        for s in S.lib.items.values():
            if s.get("AlbumId") == it["Id"]:
                s.update(Album=it["Name"], AlbumArtist=it.get("AlbumArtist"), AlbumArtists=it["AlbumArtists"])


@on("/(?:JellyUI/Item|Items)/{}", "DELETE")
def _(h, i):
    it = item(i)
    if not USERS[h.me][1]:
        raise Bad(403)
    with S.lock:
        gone = [x for x in S.lib.items.values() if x["Id"] == it["Id"] or it["Id"] in x["_parents"]]
        for x in gone:
            S.lib.items.pop(x["Id"], None)
            S.lib.playlists.pop(x["Id"], None)
        for pid in S.lib.playlists:
            S.lib.count(pid)


@on("/Items/{}/Similar")
def _(h, i):
    it = item(i)
    l = [x for x in S.lib.items.values() if x["Type"] == it["Type"] and x["Id"] != it["Id"]]
    l.sort(key=lambda x: -len(set(x.get("Genres") or []) & set(it.get("Genres") or [])))
    h.ok(result(l[:20], h.q))


@on("/Items/{}/Download")
def _(h, i):
    it = item(i)
    name = (it.get("Path") or it["Name"]).split("/")[-1]
    ext = name.rsplit(".", 1)[-1]
    if it["Type"] == "Book":
        who = it["People"][0]["Name"]
        b, k = {"epub": lambda: (data.epub(it["Id"], it["Name"], who), "application/epub+zip"), "pdf": lambda: (data.pdf(it["Id"], it["Name"]), "application/pdf"),
                "cbz": lambda: (data.cbz(it["Id"], it["Name"]), "application/vnd.comicbook+zip")}.get(ext, lambda: (b"not a book", "application/octet-stream"))()
    elif it["Type"] == "Photo":
        b, k = pics.picture(it["Id"], it["Width"] // 2, it["Height"] // 2, it["Name"]), "image/png"
    else:
        return h.file(it.get("_file") or "video.mp4", MIME.get((it.get("_file") or "x.mp4").rsplit(".", 1)[1]))
    h.send(200, b, k, Content_Disposition='attachment; filename="%s"' % name)


def set_data(h, i):
    u, b = item(i)["_ud"], h.json({}) or {}
    for k in ("Played", "IsFavorite", "PlaybackPositionTicks", "PlayCount", "LastPlayedDate"):
        if b.get(k) is not None:
            u[k] = b[k]
    if b.get("Played") and not b.get("PlaybackPositionTicks"):
        u["PlaybackPositionTicks"] = 0
    if b.get("PlaybackPositionTicks"):
        u["LastPlayedDate"] = iso(datetime.now(timezone.utc))
    h.ok(user_data(item(i)))


on("/UserItems/{}/UserData", "POST")(set_data)
on("/Users/[^/]+/Items/{}/UserData", "POST")(set_data)


@on("/(?:Users/[^/]+/FavoriteItems|UserFavoriteItems)/{}", "POST DELETE")
def _(h, i):
    it = item(i)
    it["_ud"]["IsFavorite"] = h.command == "POST"
    h.ok(user_data(it))


@on("/(?:Users/[^/]+/PlayedItems|UserPlayedItems)/{}", "POST DELETE")
def _(h, i):
    it = item(i)
    for x in [it] + [e for e in S.lib.items.values() if it["Id"] in e["_parents"]]:
        x["_ud"].update(Played=h.command == "POST", PlaybackPositionTicks=0)
    h.ok(user_data(it))


# --- pictures

@on("/Items/{}/Images/([^/]+)(?:/\\d+)?", open_=True)
def _(h, i, kind):
    kind, i = kind.lower(), norm(i)
    up = S.uploads.get(i)
    if isinstance(up, str) and kind == "primary":  # one of RemoteImages' pictures
        return h.picture("art" + up, up, 1000, 1000, "")
    if up and kind == "primary":
        return h.send(200, up, "image/jpeg" if up[:2] == b"\xff\xd8" else "image/png")
    it = S.find(i)
    if it is None and i.startswith(KIND["person"]):
        return h.picture(i, i, 1000, 1500, data.person(num(i) - 1))
    if it is None:
        raise Bad(404)
    t = it["Type"]
    if kind == "logo":
        if "Logo" not in it["ImageTags"]:
            raise Bad(404)
        return h.picture(i, i, 800, 310, it["Name"], "logo")
    if kind in ("backdrop", "thumb"):
        if not it.get("BackdropImageTags"):
            raise Bad(404)
        return h.picture(i + "b", i + "b", 1920, 1080, "")
    if "Primary" not in it["ImageTags"]:
        if t != "Audio":
            raise Bad(404)
        i, it = it["AlbumId"], S.find(it["AlbumId"]) or it  # the server gives a song its album's picture
    w, hh = (it.get("Width") or 1600, it.get("Height") or 900) if t in ("Photo", "Video") else (1000, 1000) if t in MUSIC_LIKE + ("Playlist",) else (1280, 720) if t in ("Episode", "CollectionFolder", "UserView", "Folder", "PhotoAlbum") \
        else (800, 450) if t == "TvChannel" else (1000, 1500)
    if max(w, hh) > 2400:
        w, hh = w * 2400 // max(w, hh), hh * 2400 // max(w, hh)
    h.picture(i, i + it["ImageTags"].get("Primary", ""), w, hh, it["Name"])


@on("/Items/{}/Images/Primary", "POST")
def _(h, i):
    it = item(i)
    try:
        S.uploads[it["Id"]] = base64.b64decode(h.body)
    except ValueError:
        raise Bad(400)
    it["ImageTags"] = dict(it["ImageTags"], Primary="up%d" % int(time.time() * 1000))


@on("/Items/{}/RemoteImages")
def _(h, i):
    n = norm(i)
    h.ok({"TotalRecordCount": 6, "Providers": ["Pretend Pictures"], "Images": [{"Url": "%s/Monarth/Art/%s-%d.png" % (h.base(), n, k), "ThumbnailUrl": "%s/Monarth/Art/%s-%d.png?maxWidth=300" % (h.base(), n, k),
                                                                              "ProviderName": "Pretend Pictures", "Type": "Primary", "Width": 1000, "Height": 1000} for k in range(6)]})


@on("/Items/{}/RemoteImages/Download", "POST")
def _(h, i):
    it = item(i)
    k = re.search(r"/Art/(.+)\.png", h.q.get("imageurl", ""))
    if not k:
        raise Bad(400)
    S.uploads[it["Id"]] = k.group(1)
    it["ImageTags"] = dict(it["ImageTags"], Primary="up%d" % int(time.time() * 1000))


@on("/Monarth/Art/(.+)\\.png", open_=True)
def _(h, k):
    h.picture("art" + k, k, 1000, 1000, "")


@on("/Monarth/Mix/Clip/([\w-]+)\.flac")
def _(h, k):
    if h.q.get("q") == "low":
        return h.file(k + ".m4a", "audio/mp4")
    if h.q.get("q") == "high":
        return h.file(k + "-high.m4a", "audio/mp4")
    h.file(k + ".flac", "audio/flac")


def kept(h):
    return h.ok({"v": 1, "keep": getattr(S, "keep", None), "stored": getattr(S, "stored", 656), "min": 5, "max": 5000, "canSet": bool(USERS[h.me][1])})


@on("/Monarth/Mix/Keep")
def _(h):
    if not S.sw["mix"]:
        raise Bad(404)
    kept(h)


@on("/Monarth/Mix/Keep", "POST")
def _(h):
    boss(h)
    n = (h.json({}) or {}).get("keep", 0)
    if n is not None and not 5 <= n <= 5000:
        raise Bad(400)
    S.keep = n
    if n is not None:
        S.stored = min(n, getattr(S, "stored", 656))
    kept(h)


# --- "Invite to queue": the host's half (the guests are made with /__guest)

def soon(minutes):
    return (datetime.now(timezone.utc) + timedelta(minutes=minutes)).strftime("%Y-%m-%dT%H:%M:%SZ")


def invited(h):
    if not S.sw["invite"]:
        raise Bad(404)
    l = getattr(S, "invite", None)
    if l and l["me"] != h.me:
        l = None
    return l


def recode(l):
    n = S.sw["digits"]
    l["code"] = "".join(random.choice("0123456789" if n else "ABCDEFGHJKMNPQRSTUVWXYZ23456789") for _ in range(n or 6))
    l["codeEnds"] = soon(l["rotate"])


def device(h):
    d = re.search(r'DeviceId="([^"]+)', h.headers.get("Authorization") or "")
    return d and d.group(1)


def shown(h, l):
    if not l:
        return None
    here = l["device"] == device(h)
    l["commands"] = [c for c in l["commands"] if time.time() - c["at"] < 20]
    return dict({k: v for k, v in l.items() if k not in ("me", "ids", "device", "said")}, here=here, now=soon(0), commands=l["commands"] if here else [],
                requests=[r if here else {k: v for k, v in r.items() if k != "itemId"} for r in l["requests"]])


def told(h, l):
    S.push({"type": "invite"})
    h.ok({"v": 1, "live": shown(h, l)})


def guest(o):
    l = getattr(S, "invite", None)
    if not l:
        raise Bad(409)
    g = next((g for g in l["guests"] if g["name"] == o["name"]), None)
    if not g:
        g = {"id": "g%d" % (len(l["guests"]) + 1), "name": o["name"], "state": "waiting" if l["askGuests"] else "in", "added": 0, "account": bool(o.get("account")), "approval": None, "playback": None}
        l["guests"].append(g)
    if o.get("do"):
        l["said"]["cid"] = l["said"].get("cid", 0) + 1
        l["commands"].append({"cid": "c%d" % l["said"]["cid"], "do": o["do"], "by": o["name"], "at": time.time(), **{k: o[k] for k in ("key", "index", "position") if k in o}})
    if o.get("song") or o.get("online"):
        it = S.found_online(o["online"], 0) if o.get("online") else S.lib.items[mk(KIND["song"], int(o["song"]))]
        rid, ext = "r%d" % (len(l["ids"]) + 1), bool(o.get("external") or o.get("online"))
        l["ids"][rid] = it["Id"]
        r = {"rid": rid, "guest": g["id"], "name": g["name"], "title": it["Name"], "artist": ", ".join(it["Artists"]), "cover": "/Items/%s/Images/Primary?fillWidth=120&fillHeight=120" % it["Id"], "seconds": it["RunTimeTicks"] // SEC, "external": ext, "state": "waiting", "place": o.get("place", "last")}
        if o.get("free") or l["approval"] == "none" or l["approval"] == "external" and not ext:
            r.update(itemId=it["Id"], state="accepted")
        l["requests"].append(r)
    S.push({"type": "invite", **({"command": l["commands"][-1]} if o.get("do") else {})})
    return l


@on("/Monarth/Invite", "GET POST PATCH DELETE")
def _(h):
    l = invited(h)
    if h.command == "GET":
        a = json.loads(json.dumps({"v": 1, "live": shown(h, l)}))
        if S.sw["invitelate"] > 0:
            S.sw["invitelate"] -= 1
            time.sleep(1.5)
        return h.ok(a)
    o = h.json({}) or {}
    if not 5 <= o.get("rotate", 20) <= 30 or not 0 < o.get("hours", 4) <= 12:
        raise Bad(400)
    if h.command == "DELETE":
        S.invite = l = None
    elif h.command == "POST":
        if S.sw["invitehome"]:
            raise Bad(409, '{"error": "no_address"}')
        S.invite = l = {"me": h.me, "device": "another" if S.sw["inviteaway"] else device(h), "said": {}, "ids": {}, "url": h.base() + "/Monarth/Join#pretend-%08x" % random.getrandbits(32), "ends": soon(60 * o.get("hours", 4)), "rotate": o.get("rotate", 20),
                        "askGuests": o.get("askGuests", True), "askSongs": o.get("askSongs", True), "approval": o.get("approval") or ("all" if o.get("askSongs", True) else "none"), "playback": o.get("playback", "none"), "commands": [], "paused": None, "guests": [], "requests": []}
        recode(l)
    elif not l:
        raise Bad(404)
    else:
        l.update({k: v for k, v in o.items() if k in ("rotate", "askGuests", "askSongs", "approval", "playback")})
        if "rotate" in o:
            recode(l)
    told(h, l)


@on("/Monarth/Invite/Guests/{}", "POST PATCH DELETE")
def _(h, gid):
    l = invited(h)
    g = l and next((g for g in l["guests"] if g["id"] == gid), None)
    if not g:
        raise Bad(404)
    if h.command == "PATCH":
        g.update({k: None if v == "default" else v for k, v in (h.json({}) or {}).items() if k in ("approval", "playback")})
    elif h.command == "POST" and (h.json({}) or {}).get("accept"):
        g["state"] = "in"
    else:
        l["guests"].remove(g)
        for r in l["requests"]:
            if r["guest"] == gid:
                l["said"][r["rid"]] = "refused"
        l["requests"] = [r for r in l["requests"] if r["guest"] != gid]
        recode(l)
    told(h, l)


@on("/Monarth/Invite/Requests/{}", "POST")
def _(h, rid):
    l = invited(h)
    if not l or rid not in l["ids"]:
        raise Bad(404)
    o = h.json({}) or {}
    yes, here, was = o.get("accept"), l["device"] == device(h), l["said"].get(rid)
    r = next((r for r in l["requests"] if r["rid"] == rid), None)
    if was == "refused" and yes:
        raise Bad(409, '{"error": "already_refused"}')
    if not yes and (was == "taken" or r and r["state"] == "accepted"):
        raise Bad(409, '{"error": "already_accepted"}')
    if o.get("taken") and not here:
        raise Bad(409, '{"error": "other_device"}')
    if r and not yes:
        l["said"][rid] = "refused"
        l["requests"].remove(r)
    elif r and o.get("taken"):
        l["said"][rid] = "taken"
        l["requests"].remove(r)
        for g in l["guests"]:
            g["added"] += g["id"] == r["guest"]
    elif r:
        r.update(itemId=l["ids"][rid], state="accepted")
    S.push({"type": "invite"})
    if S.sw["invitelost"]:
        S.sw["invitelost"] -= 1
        raise Bad(503)
    h.ok(dict({"state": "accepted"}, **({"itemId": l["ids"][rid]} if here else {})) if yes else {"state": "refused"})


@on("/Monarth/Invite/Commands/{}", "POST")
def _(h, cid):
    l = invited(h)
    if not l:
        raise Bad(404)
    l["commands"] = [c for c in l["commands"] if c["cid"] != cid]
    h.send(204, b"")


@on("/Monarth/Invite/Queue", "PUT")
def _(h):
    if not invited(h):
        raise Bad(404)
    h.send(204, b"")


# listening together: one room, with this app's device and one that is only pretended (POST /__room)

def ms():
    return time.time() * 1000


def bad(code, why):
    raise Bad(code, json.dumps({"error": why}))


def entry(o, by="admin"):
    it = S.find(o["itemId"])
    return {"key": o["key"], "itemId": o["itemId"], "title": it and it["Name"], "artist": ", ".join((it or {}).get("Artists") or []), "external": norm(o["itemId"]) in S.online and norm(o["itemId"]) not in S.lib.items,
            "length": (it or {}).get("RunTimeTicks", 0) / 10000 or o.get("length") or 60000, "by": by, "rid": o.get("rid")}


class Room:
    def __init__(self, owner):
        self.id, self.rev, self.qrev, self.queue, self.owner, self.inside, self.may, self.line = "room1", 1, 1, [], owner, False, "control", None
        self.mixing, self.lead, self.away, self.mix, self.other = True, "d1", False, None, True  # other: what the pretended device says to a mix (None: nothing)

    def at(self):
        """the song and place by now, as the devices work it out too"""
        l = self.line
        if not l or not l["playing"]:
            return l and l["key"], l and l["position"], False
        i, pos = [x["key"] for x in self.queue].index(l["key"]), l["position"] + max(0, ms() - l["at"])
        m = self.mix if self.mix and self.mix["on"] and l["repeat"] != "one" else None
        while pos >= (m["out"] + m["length"] if m and m["from"] == self.queue[i]["key"] else self.queue[i]["length"]):
            if m and m["from"] == self.queue[i]["key"]:
                pos += m["in"] - m["out"] - m["length"]
            else:
                pos -= self.queue[i]["length"]
            if l["repeat"] != "one":
                i += 1
            if i >= len(self.queue):
                i = 0
                if l["repeat"] != "all":
                    return self.queue[0]["key"], 0, False
        return self.queue[i]["key"], pos, True

    def set(self, key, pos, playing, lead, loading=False, repeat=None, inside=False):
        l = next(x["length"] for x in self.queue if x["key"] == key)
        self.line = {"key": key, "playing": playing, "loading": loading, "position": pos, "at": ms() + lead, "length": l, "repeat": repeat or (self.line or {}).get("repeat") or "none"}

        m = self.mix
        if m and (key != m["from"] or pos >= m["out"] and not (m["on"] and inside) or self.line["repeat"] == "one"):
            self.mix = None

    def offer(self, a, b, clip=None):
        """a mix is proposed: played only once every device has said that it has it"""
        keys = [x["key"] for x in self.queue]
        key, pos, on = self.at()
        if not self.mixing:
            bad(409, "off")
        if key != a or keys.index(a) + 1 >= len(keys) or keys[keys.index(a) + 1] != b or self.line["repeat"] == "one":
            bad(409, "changed")
        p = plan(*[next(x["itemId"] for x in self.queue if x["key"] == k) for k in (a, b)])
        if not p:
            bad(409, "no_mix")
        if clip and clip != p["key"]:
            bad(409, "other_clip")
        if p["outA"] * 1000 - pos < 8000:
            bad(409, "late")
        self.said = {}
        self.line = dict(self.line, key=key, position=pos, at=ms(), length=next(x["length"] for x in self.queue if x["key"] == key))
        self.mix = m = {"id": "%08x" % random.getrandbits(32), "on": False, "from": a, "to": b, "clip": p["key"], "out": round(p["outA"] * 1000), "length": round(p["joinB"] * 1000), "in": round(p["inB"] * 1000), "switch": round(p["switchAt"] * 1000)}
        self.tell()
        if self.other is not None:
            threading.Timer(1, lambda: self.says(m["id"], "other", self.other)).start()
        def late():
            if self.mix is not m or m["on"]:
                return
            key, pos, on = self.at()
            if key == a and m["out"] - pos > 4000:
                return threading.Timer(0.3, late).start()
            self.mix = None
            self.tell()
        late()

    def says(self, id, who, yes):
        if not self.mix or self.mix["id"] != id:
            return False
        self.said[who] = yes
        if not yes:
            self.mix = None
        elif self.said.get("app") and self.said.get("other"):
            self.mix["on"] = True
        self.tell()
        return True

    def tell(self, queue=False):
        self.rev += 1
        self.qrev += queue
        S.push({"type": "together", "room": self.id, "rev": self.rev, "queueRev": self.qrev, "now": ms(), "timeline": self.now(), "lead": self.lead, "mixing": self.mixing})

    def now(self):
        return self.line and dict(self.line, **({"mix": dict(self.mix)} if self.mix else {}))

    def shown(self):
        d = [{"id": "d1", "name": "admin", "device": None, "you": self.owner, "owner": True, "fill": True, "lead": self.lead == "d1"}, {"id": "d2", "name": "kid", "device": None, "you": not self.owner, "owner": False, "fill": False, "lead": self.lead == "d2"}]
        r = {"id": self.id, "rev": self.rev, "queueRev": self.qrev, "owner": self.owner, "name": "admin", "in": self.inside, "devices": d, "mixing": self.mixing}
        if self.inside:
            r.update(may="control" if self.owner else self.may, timeline=self.now(), queue=self.queue)
        else:
            r["song"] = {"title": "Line By Line", "artist": "The Calibration Choir"}
        return r

    def do(self, o):
        if not self.line:
            bad(409, "nothing_playing")
        key, pos, on = self.at()
        what, keys = o["do"], [x["key"] for x in self.queue]
        if what == "mixing":
            self.mixing = o["on"]
            if not o["on"] and self.mix and not (key == self.mix["from"] and pos > self.mix["out"] - 4000):
                self.mix = None
            return self.tell()
        if o.get("from") and o["from"] != key and what != "jump":
            bad(409, "changed")
        i = keys.index(key)
        if what == "play":
            self.set(key, pos, True, 600, inside=True)
        elif what == "pause":
            self.set(key, pos, False, 0, inside=True)
        elif what == "seek":
            self.set(key, o["position"], on, 900 if on else 0)
        elif what == "repeat":
            self.set(key, pos, on, 0, repeat=o["repeat"])
        elif what == "previous" and pos > 3000:
            self.set(key, 0, True, 900)
        elif what in ("next", "previous", "jump"):
            to = o["key"] if what == "jump" else keys[max(0, i - 1)] if what == "previous" else keys[(i + 1) % len(keys)]
            m, at = self.mix, o.get("position", 0) if what == "jump" else 0
            if m and m["on"] and key == m["from"] and pos >= m["out"] and what != "jump":
                after = pos - m["out"] >= m["switch"]
                to = (keys + keys)[i + (2 if after else 1)] if what == "next" else keys[i + (1 if after else 0)]
            self.set(to, at, True, 8000, loading=True)
        else:
            bad(400, "do")
        self.tell()


def answer(h, **more):
    return h.ok(dict({"v": 1, "now": ms(), "room": S.room.shown() if S.room and (S.room.owner or S.room.inside) else None}, **more))


@on("/Monarth/Together", "GET POST DELETE")
def _(h):
    if h.command == "GET":
        return answer(h)
    if h.command == "DELETE":
        if S.room and S.room.owner and ("all" in h.path or not S.room.away):
            S.room = None
        elif S.room:
            S.room.inside = False
        return h.send(204, b"")
    if S.room:
        bad(409, "room_there")
    o = h.json({})
    r = S.room = Room(True)
    r.mixing = o.get("mixing", True)
    r.inside, r.queue = True, [entry(x) for x in o["songs"]]
    r.set(r.queue[o["index"]]["key"], o["position"], o["playing"], 0, repeat=o["repeat"])
    if abs(o.get("at", 0) - ms()) < 5000:
        r.line["at"] = o["at"]
    r.tell()
    answer(h)


@on("/Monarth/Together/Active", "GET")
def _(h):
    h.ok({"v": 1, **({"digits": S.sw["digits"]} if S.sw["digits"] else {}), "hosts": S.sw["hosts"] or ([{"id": "h1", "name": "admin", "own": False}] if S.room and not S.room.owner else [])})


@on("/Monarth/Together/Join", "POST")
def _(h):
    o = h.json({}) or {}
    if o.get("code", S.code) != S.code or o.get("host", "h1") != "h1" or not S.room or o.get("secret", "s3cret") not in ("s3cret", "s3cret-s3cret-s3cret-s3cret-1234"):
        bad(404, "no_code")
    if o.get("look"):
        return answer(h, state="found", name="admin", own=S.room.owner, room=None)
    if S.sw["joinwait"] > 0:
        S.sw["joinwait"] -= 1
        return answer(h, state="waiting", name="admin", secret="s3cret", room=None)
    S.room.inside = True
    answer(h, secret="s3cret")


@on("/Monarth/Together/Do", "POST")
def _(h):
    if not S.room or not S.room.inside:
        bad(404, "no_room")
    if not S.room.owner and S.room.may == "none" and S.room.lead != "d2":
        bad(403, "no_playback")
    S.room.do(h.json({}))
    answer(h)


@on("/Monarth/Together/Ready", "POST")
def _(h):
    r, o = S.room, h.json({})
    if r and r.line and r.line["loading"] and r.line["key"] == o["key"]:
        r.set(o["key"], r.line["position"], True, 500)
        r.tell()
    h.ok({"now": ms(), "rev": r.rev})


@on("/Monarth/Together/Here", "POST")
def _(h):
    if not S.room or not S.room.inside:
        bad(404, "no_room")
    h.ok({"now": ms(), "rev": S.room.rev, "queueRev": S.room.qrev})


@on("/Monarth/Together/Mix", "PUT DELETE")
def _(h):
    r = S.room
    if not r or not r.inside:
        bad(404, "no_room")
    if r.lead != ("d1" if r.owner else "d2"):
        bad(403, "not_yours")
    if h.command == "DELETE":
        if r.mix and r.mix["out"] - r.at()[1] > 4000:
            r.mix = None
            r.tell()
        return h.send(204, b"")
    o = h.json({})
    r.offer(o["from"], o["to"], o.get("clip"))
    if r.mix:
        r.says(r.mix["id"], "app", True)
    answer(h)


@on("/Monarth/Together/Mix/Ready", "POST")
def _(h):
    r, o = S.room, h.json({})
    if not r or not r.says(o["id"], "app", o["ready"]):
        bad(409, "changed")
    h.ok({"now": ms(), "rev": r.rev, "on": bool(r.mix and r.mix["on"])})


@on("/Monarth/Together/Queue", "PUT")
def _(h):
    r, o = S.room, h.json({})
    if o["rev"] != r.qrev:
        bad(409, "changed")
    if not r.owner and r.may != "control":
        bad(403, "no_playback")
    had, (key, pos, on) = {x["key"]: x for x in r.queue}, r.at() if r.line else (None, 0, False)
    order = [x["key"] for x in r.queue]
    r.queue = [had.get(x["key"]) or entry(x) for x in o["songs"]]
    keys = [x["key"] for x in r.queue]
    if o.get("play") and o["play"] != key:
        r.set(o["play"], 0, True, 8000, loading=True)
    elif not keys:
        r.line = None
    elif key in keys:
        r.set(key, pos + (ms() - r.line["at"] if r.line["at"] > ms() else 0), on, 0) if r.line["at"] <= ms() else None
    else:
        after = [k for k in order[order.index(key) + 1:] if k in keys] if key else []
        r.set((after or keys)[0], 0, True, 8000, loading=True)
    r.tell(True)
    answer(h)


@on("/Monarth/Together/Add", "POST")
def _(h):
    r, o = S.room, h.json({})
    r.queue.append(entry({"key": "add%d" % (len(r.queue) + 1), "itemId": o["itemId"]}, "kid"))
    r.tell(True)
    h.ok({"state": "accepted", "place": o["place"]})


def room(o):
    """the pretended device: {"start": [songs], "may"}: the host of a room, which the app can join; {"do": …} presses something; {"add": song},
    {"remove": n}, {"end": true}; {"want": true}: a guest wants to listen along with the app"""
    r = S.room
    for n in o.get("away", []):  # these songs aren't in the library (until somebody has them filed)
        i = "50%030d" % n
        if i in S.lib.items:
            S.online[i] = S.lib.items.pop(i)
            S.online[i]["ImageTags"] = {"Primary": "yt-1"}
            S.filed.pop(i, None)
    if "start" in o:
        r = S.room = Room(bool(o.get("own")))  # own: a room on another device of the same person
        r.away = r.owner
        r.may, S.code = o.get("may", "control"), o.get("code", "0427" if S.sw["digits"] else "8HFVCG")
        S.rooms = getattr(S, "rooms", 0) + 1 # (every song in every room has a key of its own)
        r.queue = [entry({"key": "r%dp%d" % (S.rooms, i), "itemId": "50%030d" % n}) for i, n in enumerate(o["start"])]
        r.set(r.queue[0]["key"], o.get("position", 0), True, 600)
    elif "lead" in o:  # the host role goes to d1 (whose invitation it is) or d2
        r.lead = o["lead"]
        r.tell()
    elif "mixother" in o:
        r.other = o["mixother"]
    elif o.get("offer"):  # the pretended host offers a mix of what plays with what is next
        keys = [x["key"] for x in r.queue]
        k = r.at()[0]
        r.offer(k, keys[keys.index(k) + 1])
    elif o.get("want"):
        S.push({"type": "together", "want": True})
    elif o.get("end"):
        S.room = None
        S.push({"type": "together", "room": r.id, "ended": True})
    elif "add" in o:
        r.queue.append(entry({"key": "m%d" % len(r.queue), "itemId": "50%030d" % o["add"]}))
        r.tell(True)
    elif "remove" in o:
        del r.queue[o["remove"]]
        r.tell(True)
    elif "do" in o:
        if o["do"] == "jump":
            o["key"] = r.queue[o["to"]]["key"]
        r.do(o)
    k = r.at() if r and r.line else None
    return {"now": ms(), "at": k, "queue": [x["title"] for x in r.queue] if r else None}


@on("/Monarth/Invite/Now", "PUT")
def _(h):
    if not invited(h):
        raise Bad(404)
    S.now = h.json({})
    h.send(204, b"")


def plan(a, b):
    """what make_mix.py wrote for two songs"""
    fa, fb = (re.sub(r"\D", "", ((S.lib.items.get(x) or {}).get("_file") or "").split(".")[0]) for x in (a, b))
    path = os.path.join(ARGS.media or "/none", "mix-%s-%s.json" % (fa, fb))
    return json.load(open(path)) if os.path.isfile(path) else None


@on("/Monarth/Mix/Queue", "PUT")
def _(h):
    """the songs to come: the answer for each pair, as if it had been asked for"""
    if not S.sw["mix"] or not S.sw["mixahead"]:
        raise Bad(404)
    b = h.json({}) or {}
    ids = b.get("ids")
    if not isinstance(ids, list) or len(ids) > 5 or any(x not in S.lib.items and x not in S.online for x in ids) or ids and not isinstance(b.get("position"), (int, float)):
        raise Bad(400)

    class Told:
        ok = staticmethod(lambda x: x)
    pairs, now = [], time.time()
    for n, (x, y) in enumerate(zip(ids, ids[1:])):
        out = [i for i in (x, y) if i not in S.lib.items]
        if out and (not S.sw["holds"] or n > 1):
            pairs.append({"v": 1, "status": "none", "reason": "not in the library", "a": x, "b": y})
            continue
        for i in out:
            S.held.setdefault(i, now + S.sw["holdSec"])
        there = all(S.held.get(i, 0) <= now for i in out)
        p = dict(mix(Told, x, y) if there else {"v": 1, "status": "pending", "retryIn": 2}, a=x, b=y)
        for i, k in ((x, "A"), (y, "B")):
            if i in S.held and S.held[i] <= now:
                p["held" + k] = "/Monarth/Mix/Held/" + i
                p["size" + k] = os.path.getsize(os.path.join(ARGS.media, S.find(i)["_file"]))
        pairs.append(p)
    h.ok({"v": 1, "ahead": 4, **({"holds": 2} if S.sw["holds"] else {}), "retryIn": 2 if any(p["status"] == "pending" for p in pairs) else None, "pairs": pairs})


@on("/Monarth/Mix/Held/{}")
def _(h, i):
    """a song fetched to be joined, not filed"""
    i = norm(i)
    if S.held.get(i, 9e12) > time.time():
        raise Bad(404)
    it = S.find(i)
    h.file(it["_file"], MIME[it["_file"].rsplit(".", 1)[1]], song=True)


@on("/Monarth/Mix/{}/{}")
def mix(h, a, b):
    """how two songs join: pending the first time, then the plan make_mix.py wrote beside their files"""
    if not S.sw["mix"]:
        raise Bad(404)
    fa, fb = (re.sub(r"\D", "", ((S.lib.items.get(x) or S.online.get(x) or {}).get("_file") or "").split(".")[0]) for x in (a, b))
    path = os.path.join(ARGS.media or "/none", "mix-%s-%s.json" % (fa, fb))
    if not os.path.isfile(path):
        return h.ok({"v": 1, "status": "none"})
    if S.sw["mixslow"] and not getattr(S, "slow", None):
        S.slow = [(a, b), 0]
    if S.sw["mixslow"] and S.slow[0] == (a, b) and S.slow[1] <= S.sw["mixslow"]:
        S.slow[1] += 1
        if S.slow[1] == 1:
            raise Bad(503)
        return h.ok({"v": 1, "status": "pending", "retryIn": 2})
    if (a, b) not in S.mixes:
        S.mixes.add((a, b))
        return h.ok({"v": 1, "status": "pending", "retryIn": 2})
    with open(path) as f:
        plan = json.load(f)
    if "levels" in plan:  # (written by hand for one kind of join: as it is)
        return h.ok(plan)
    # how much of each song is heard, and of its voice (here the voices change over a little later). "levels": "scratch": at once;
    # "first" or "second": only that song's voice is heard until the end or from the start; "chops": cuts of the second song before it plays; "round": a bar of three lines goes round, then at once
    kind = S.sw["levels"]
    ends = lambda t, at, long=6: max(0.0, min(1.0, 0.5 + (t - at) / long))
    ts = [i / 2 for i in range(int(plan["joinB"] * 2) + 1)] + [plan["joinB"]]
    def level(t):
        x, y = (ends(t, 5.2, 0.8),) * 2 if kind in ("scratch", "round") else (ends(t, 4.6), {"first": 0, "second": 1}.get(kind, ends(t, 5.6)))
        return [t] + [round(v, 3) for v in (1 - x ** 2, 1 - (1 - x) ** 2, 1 - y ** 2, 1 - (1 - y) ** 2)]
    plan["levels"] = [level(t) for t in ts]
    plan["levels"][0][1:], plan["levels"][-1][1:] = [1, 0, 1, 0], [0, 1, 0, 1]
    if kind == "round":
        o = plan["outA"]
        plan["loop"] = [0.5, 5.2, o - 8, o + 4]
        plan["mapA"] = [[0, o], [0.5, o + 0.5], [0.501, o - 8], [5.2, o - 3.3]]
    if kind != "first":  # ("first" is a clip from before they had names)
        plan["effect"], plan["effectLabel"] = {"chops": ("chop", "Fader chop"), "scratch": ("cut", "Clean cut")}.get(kind, ("swap", "Bass swap 64"))
    if kind == "chops":  # the first song's words stop early, and the second one comes in cut up: it plays through only from 6 s on
        o = plan["outA"]; at = lambda t: plan["inB"] - plan["joinB"] + t
        plan["mapA"] = [[0, o], [1.5, o + 1.5]]
        plan["map"] = [[2, "B", at(6)], [2.8, "B", at(6.8)], [2.801, "B", at(6)], [4.4, "B", at(7.6)], [4.401, "B", at(6)], [5.999, "B", at(7.598)], [6, "B", at(6)]]
    if kind == "throw":  # a snare thrown: the first song is caught at 4 s, its voice gone from 3 s on; the second plays, sung, from 5 s on
        o = plan["outA"]
        plan["mapA"] = [[0, o], [4, o + 4]]
        plan["map"] = [[5, "B", plan["inB"] - plan["joinB"] + 5]]
        plan["effect"], plan["effectLabel"] = "throw", "Snare throw"
        plan["levels"] = [[0, 1, 0, 1, 0], [3, 1, 0, 1, 0], [3.1, 1, 0, 0, 0], [4.9, 0.6, 0, 0, 0], [5, 0, 1, 0, 1], [plan["joinB"], 0, 1, 0, 1]]
    if kind == "leads":  # the first one's singer stops at 2.1 s, long before the second one's comes in
        plan["effect"], plan["effectLabel"], plan["stems"], plan["solo"], plan["quietA"] = "leads", "Drummer leads", True, 7, 2.1
        plan["levels"] = [[0, 1, 0, 1, 0], [2, 0.9, 0.3, 1, 0], [6.9, 0.6, 0.7, 1, 0], [7, 0.3, 0.9, 0, 1], [plan["joinB"], 0, 1, 0, 1]]
    if kind == "early":  # the second one's voice over the first one's music, both said to be loud
        plan["effect"], plan["effectLabel"], plan["solo"] = "early", "Voice first 32", 2
        plan["levels"] = [[0, 1, 0, 1, 0], [2, 0.6, 0.4, 0.8, 0.8], [8, 0.4, 0.6, 0.8, 0.8], [plan["joinB"], 0, 1, 0, 1]]
    small = path[:-5] + ".m4a"
    if os.path.isfile(small):
        plan["low"] = {"clipBytes": os.path.getsize(small)}
    fine = path[:-5] + "-high.m4a"
    if os.path.isfile(fine) and S.sw["mixhigh"]:
        plan["high"] = {"clipBytes": os.path.getsize(fine)}
    return h.ok(plan)


@on("/Monarth/Preview/(\\d+)\\.mp3", open_=True)
def _(h, k):
    """a Discover song's short clip"""
    h.file("short-%02d.mp3" % (int(k) % 10), "audio/mpeg")


@on("/JellyUI/Img/w(\\d+)/([a-z])(\\d+)\\.\\w+", open_=True)
def _(h, w, k, n):
    n = int(n)
    own = S.owned(n) if n > 800000 else None
    c = S.lib.catalogue.get(n)
    name = S.lib.items[own]["Name"] if own else c["title"] if c else ""
    h.q = {"maxwidth": w}
    if k == "p":
        # a title in the library has the same poster here
        h.picture(own or "p%d" % n, own + "p1" if own else "p%d" % n, 1000, 1500, name)
    elif k == "l":
        s = service_name("s%d" % n)
        h.picture("l%d" % n, "l%d" % n, *((400, 400, s["name"], "") if s and s["kind"] == "provider" else (600, 240, s["name"] if s else "?", "logo")))
    elif k == "n":
        h.picture(mk(KIND["person"], n), mk(KIND["person"], n), 1000, 1500, data.person(n - 1))
    else:
        h.picture("%s%d" % (k, n), "%s%d" % (k, n), 1920, 1080, "")


# --- shows

@on("/Shows/NextUp")
def _(h):
    h.ok(result(next_up(h.q), h.q))


@on("/Shows/{}/Seasons")
def _(h, i):
    s = item(i)["Id"]
    l = sorted((x for x in S.lib.items.values() if x["Type"] == "Season" and x["SeriesId"] == s), key=lambda x: x["IndexNumber"] or 999)
    h.ok(result(l, h.q, "ChildCount"))


@on("/Shows/{}/Episodes")
def _(h, i):
    l = episodes(item(i)["Id"], norm(h.q.get("seasonid")))
    if h.q.get("season"):
        l = [e for e in l if str(e["ParentIndexNumber"]) == h.q["season"]]
    h.ok(result(l, h.q))


@on("/MediaSegments/{}")
def _(h, i):
    it, out = item(i), []
    seg = lambda t, a, b: out.append({"Id": hashlib.md5((i + t).encode()).hexdigest(), "ItemId": it["Id"], "Type": t, "StartTicks": a * SEC, "EndTicks": b * SEC})
    if it["Type"] == "Episode":
        if it["IndexNumber"] > 1:
            seg("Recap", 0, 8)
        seg("Intro", 10, 25)
        seg("Outro", 160, data.VIDEO_SEC)
    elif it["Type"] == "Movie":
        seg("Outro", 165, data.VIDEO_SEC)
    want = {v.lower() for k, v in parse_qsl(urlsplit(h.path).query) if k.lower() == "includesegmenttypes"}
    out = [s for s in out if not want or s["Type"].lower() in want]
    h.ok({"Items": out, "TotalRecordCount": len(out), "StartIndex": 0})


# --- search

@on("/JellyUI/Find")
def _(h):
    time.sleep(float(S.sw["slowFind"]))
    out = []
    for text in (h.q.get("q"), h.q.get("alt")):
        w = loose(text).split()
        for x in S.lib.items.values():
            if w and x["Type"] in ("Movie", "Series", "MusicAlbum", "Audio", "Playlist", "MusicArtist") and x not in out:
                words = loose(" ".join([x["Name"], x.get("AlbumArtist") or "", " ".join(x.get("Artists") or [])] if x["Type"] in ("Audio", "MusicAlbum") else [x["Name"]]))
                if all(k in words for k in w):
                    out.append(x)
    s = loose(h.q.get("q"))
    out.sort(key=lambda x: (loose(x["Name"]) != s, not loose(x["Name"]).startswith(s), s not in loose(x["Name"])))
    kinds, few = {}, []
    for x in out:  # so that 200 songs don't push a film off the end
        kinds[x["Type"]] = kinds.get(x["Type"], 0) + 1
        if kinds[x["Type"]] <= 30:
            few.append(x)
    h.ok({"items": [show(x, "RunTimeTicks") for x in few[:int(h.q.get("limit") or 80)]]})


@on("/JellyUI/Suggest")
def _(h):
    import difflib
    names = {loose(x["Name"]): x["Name"] for x in S.lib.items.values() if x["Type"] in ("Movie", "Series", "MusicArtist", "MusicAlbum")}
    m = difflib.get_close_matches(loose(h.q.get("q")), list(names), 1, 0.6)
    h.ok({"suggestion": names[m[0]] if m else None})


@on("/JellyUI/Shows")
def _(h):
    s, page = loose(h.q.get("q")), int(h.q.get("page") or 1)
    l = [tile(t) for t, c in S.lib.catalogue.items() if c["tv"] and s and any(w in loose(c["title"]) for w in s.split())]
    l = l or tiles(s, 14, True)  # a search always finds something, as the real one does
    h.ok({"items": l[(page - 1) * 10:page * 10], "more": len(l) > page * 10})


@on("/Search/Hints")
def _(h):
    t, a, n = h.q.get("searchterm", ""), int(h.q.get("startindex") or 0), int(h.q.get("limit") or 30)
    kinds = {x.lower() for x in split(h.q.get("includeitemtypes"))}
    l = query({"searchterm": t, "includeitemtypes": h.q.get("includeitemtypes", "Movie,Series,Audio,MusicAlbum,MusicArtist"), "local": "1"})
    if "movie" in kinds:
        w = loose(t).split()
        ts = [c["tmdb"] for c in S.lib.catalogue.values() if not c["tv"] and any(k in loose(c["title"]) for k in w)] or [x["id"] for x in tiles(t, 12, False)]
        l += [S.find(mk(KIND["stub"], x)) for x in ts if not S.owned(x)]
    if "audio" in kinds:
        l += [S.found_online(t, k) for k in range(75)]
    out = []
    for x in l[a:a + n]:
        o = show(x)
        o.update(ItemId=x["Id"], PrimaryImageTag=x["ImageTags"].get("Primary"))
        out.append(o)
    h.ok({"SearchHints": out, "TotalRecordCount": len(l)})


@on("/(?:Artists(?:/AlbumArtists)?|Genres|MusicGenres|Persons)")
def _(h):
    k = h.p.lower()
    t = "MusicArtist" if k.startswith("/artists") else "MusicGenre" if k == "/musicgenres" else "Genre" if k == "/genres" else "Person"
    h.ok(result(order([x for x in S.lib.items.values() if x["Type"] == t], dict(h.q, sortby="SortName")), h.q))


# --- playlists

@on("/Playlists", "POST")
def _(h):
    b = h.json({}) or {}
    n = b.get("Name") or h.q.get("name")
    if not n:
        raise Bad(400)
    i = mk(KIND["playlist"], 1000 + len(S.lib.playlists) + int(time.time()) % 100000 * 100)
    S.lib.playlist(i, n, [norm(x) for x in b.get("Ids") or split(h.q.get("ids"))])
    S.shut[i] = not b.get("IsPublic", True)
    h.ok({"Id": i})


def the_list(i):
    i = norm(i)
    if i not in S.lib.playlists:
        raise Bad(404)
    return i


@on("/Playlists/{}")
def _(h, i):
    i = the_list(i)
    h.ok({"OpenAccess": not S.shut.get(i), "Shares": [], "ItemIds": [s for _, s in S.lib.playlists[i]]})


@on("/Playlists/{}", "POST")
def _(h, i):
    i, b = the_list(i), h.json({}) or {}
    if b.get("Name"):
        S.lib.items[i].update(Name=b["Name"], SortName=b["Name"].lower())
    if b.get("IsPublic") is not None:
        S.shut[i] = not b["IsPublic"]


@on("/Monarth/PlaylistCover/{}")
def _(h, i):
    i = the_list(i)
    h.ok({"look": S.looks.get(i, 0), "default": i in S.looks})


@on("/Monarth/PlaylistCover/{}", "POST")
def _(h, i):
    i = the_list(i)
    if i not in S.uploads:
        S.looks[i] = int((h.json({}) or {}).get("look", 0)) % 12
    h.ok({"look": S.looks.get(i, 0), "default": i in S.looks})


@on("/Monarth/PlaylistCover/{}/Image", "POST")
def _(h, i):
    i = the_list(i)
    if h.body[:3] != b"\xff\xd8\xff":
        raise Bad(415)
    S.uploads[i] = h.body
    S.looks.pop(i, None)
    item(i)["ImageTags"] = dict(item(i)["ImageTags"], Primary="up%d" % int(time.time() * 1000))
    h.ok({"look": 0, "default": False})


@on("/Playlists/{}/Users/{}")
def _(h, i, u):
    the_list(i)
    h.ok({"UserId": u, "CanEdit": bool(USERS[h.me][1])})  # everyone else only looks


@on("/Playlists/{}/Items")
def _(h, i):
    l = [(e, S.lib.items[s]) for e, s in S.lib.playlists[the_list(i)] if s in S.lib.items]
    r = result([s for _, s in l], h.q)
    a = r["StartIndex"]
    for k, o in enumerate(r["Items"]):
        o["PlaylistItemId"] = l[a + k][0]
    h.ok(r)


@on("/Playlists/{}/Items", "POST")
def _(h, i):
    i = the_list(i)
    have = {s for _, s in S.lib.playlists[i]}  # (as the real one: a song already there isn't put on twice)
    S.lib.put(i, [norm(x) for x in split(h.q.get("ids")) if S.find(x) and norm(x) not in have])


@on("/Playlists/{}/Items", "DELETE")
def _(h, i):
    i, gone = the_list(i), set(split(h.q.get("entryids")))
    S.lib.playlists[i] = [x for x in S.lib.playlists[i] if x[0] not in gone]
    S.lib.count(i)


@on("/Playlists/{}/Items/{}/Move/(\\d+)", "POST")
def _(h, i, e, to):
    l = S.lib.playlists[the_list(i)]
    k = next((n for n, x in enumerate(l) if x[0] == e), None)
    if k is None:
        raise Bad(404)
    l.insert(int(to), l.pop(k))


# --- songs

MIME = {"mp3": "audio/mpeg", "flac": "audio/flac", "m4a": "audio/mp4", "mp4": "video/mp4", "ts": "video/mp2t"}


@on("/Audio/{}/(?:universal|stream(?:\\.\\w+)?)")
def _(h, i):
    it = item(i)
    if it["Type"] != "Audio":
        raise Bad(404)
    h.file(it["_file"], MIME[it["_file"].rsplit(".", 1)[1]], song=True)


@on("/Audio/{}/Lyrics")
def _(h, i):
    it = item(i)
    how = it.get("_lyrics", "none")
    # (songs with word timings have the plain lines here too)
    if how in ("none", "late", "blocked"):
        raise Bad(404)
    h.ok({"Metadata": {}, "Lyrics": S.lib.plain(it["Id"], how)})


@on("/Monarth/Ttml/{}")
def _(h, i):
    it = item(i)
    v = S.version(it)
    if v == "blocked":
        return h.ok({"blocked": True, "version": v})
    # (who the lyrics came from: every fourth song's nobody knows)
    by = ["LRCLIB", "LRCLIB", "Uploaded", ""][num(it["Id"]) % 4]
    by = {"X_Lyrics_Provider": by} if by else {}
    if v == "none" or (it["Id"] in S.online and it["Id"] not in S.lib.items):
        return h.send(404, **by)
    if (h.headers.get("If-None-Match") or "").strip('W/"') == v.strip('W/"'):
        return h.send(304, ETag='"%s"' % v, **by)
    h.ok({"version": v, "lines": S.lib.ttml(it["Id"], it["_lyrics"])}, ETag='"%s"' % v, X_Lyrics_Version=v, **by)


@on("/Monarth/LyricVersions", "POST")
def _(h):
    out = {}
    for i in (h.json({}) or {}).get("ids") or []:
        s = S.find(i)
        if s:
            out[norm(i)] = S.version(s)
    h.ok(out)


@on("/Monarth/ScoreSettings")
def _(h):
    h.ok({"settings": {"minListenSec": 0.5, "startDownloaded": 60.5, "startLibrary": 40.5}})


@on("/Monarth/Scores")
def _(h):
    h.ok({"scores": S.sw["scores"]})


@on("/Monarth/Score", "POST")
def _(h):
    b = h.json({}) or {}
    if not b.get("id"):
        raise Bad(400)
    S.scores.append(b)
    if b.get("event") in ("like", "unlike") and S.find(b["id"]):
        S.find(b["id"])["_ud"]["IsFavorite"] = b["event"] == "like"


@on("/YtSearch/MyDownloads")
def _(h):
    h.ok({"ids": S.mine})


def plays_text(n):
    for size, word in ((10 ** 9, "B"), (10 ** 6, "M"), (10 ** 3, "K")):
        if n >= size:
            x = n / size
            return ("%.1f" % x if x < 10 else "%d" % x).replace(".0", "") + word + " plays"
    return "1 play" if n == 1 else "%d plays" % n


@on("/YtSearch/Artist/{}/TopSongs")
def _(h, i):
    """67 songs: the artist's own, then others with the artist among theirs. The second piece comes one song short, and the third starts
    with a song that was there before. Later pieces only come with the turn the first one gave."""
    a = item(i)
    at, n = int(h.q.get("offset") or 0), int(h.q.get("limit") or 30)
    if at and h.q.get("turn") != "t-" + norm(i)[-4:]:
        raise Bad(400, "turn")
    if norm(i) not in S.topped:
        time.sleep(S.sw["topSec"])
        S.topped.add(norm(i))
    me = {"Name": a["Name"], "Id": a["Id"]}
    own = [x for x in lib_songs() if any(y["Id"] == a["Id"] for y in x.get("ArtistItems") or [])]
    have = {x["Id"] for x in own}
    l = [(x, None) for x in own] + [(x, x["ArtistItems"]) for x in lib_songs() if x["Id"] not in have]
    l, out = l[:67], []
    for k, (x, others) in enumerate(l):
        if k == 35:
            continue
        o = show(l[0][0] if k == 60 else x, "RunTimeTicks,CanDelete,AlbumArtist")
        if others:
            o["ArtistItems"] = [me] + others
            o["Artists"] = [y["Name"] for y in o["ArtistItems"]]
        p = int(1.4e9 / (k + 1) ** 1.7)
        o.update(GlobalPlays=p, ServerPlays=k % 4, PlaysText=plays_text(p))
        out.append((k, o))
    h.ok({"Items": [o for k, o in out if at <= k < at + n], "Offset": at, "Total": len(l), "More": at + n < len(l), "Complete": at + n >= len(l), "Turn": "t-" + norm(i)[-4:]})


@on("/YtSearch/Ensure/{}", "POST")
def _(h, i):
    i = norm(i)
    if i not in S.online:
        raise Bad(404)
    if i in S.lib.items:
        return h.ok({"saved": True})
    S.filed.setdefault(i, time.time() + S.sw["saveSec"])
    h.ok({"saved": False})


@on("/Sessions/Playing(/Progress|/Stopped)?", "POST")
def _(h, what):
    b = h.json({}) or {}
    it = S.find(b.get("ItemId"))
    if not it:
        return
    u, pos, now = it["_ud"], int(b.get("PositionTicks") or 0), time.time()
    S.playing = {} if what == "/Stopped" else dict(b, Name=it["Name"])
    u["LastPlayedDate"] = b.get("PlayedAt") or iso(datetime.now(timezone.utc))
    if it["Type"] == "Audio":
        if what is None:
            u["PlayCount"] += 1
            u["Played"] = True
            if it["Id"] in S.online:
                S.filed.setdefault(it["Id"], now + S.sw["saveSec"])
            if it["Id"] == mk(KIND["song"], 8) and S.late == 0:
                S.late = now + S.sw["lateLyricsSec"]
        return
    total = it.get("RunTimeTicks") or 0
    if what and total:
        if pos > total * 0.9:
            u.update(Played=True, PlaybackPositionTicks=0, PlayCount=u["PlayCount"] + (what == "/Stopped"))
        else:
            u["PlaybackPositionTicks"] = pos if pos > total * 0.02 else 0


# --- films

@on("/Items/{}/PlaybackInfo", "GET POST")
def _(h, i):
    it = item(i)
    session = hashlib.md5(os.urandom(8)).hexdigest()
    if it["Type"] == "TvChannel":
        n = hashlib.md5((it["Id"] + session).encode()).hexdigest()
        return h.ok({"PlaySessionId": session, "MediaSources": [{"Id": n, "Path": "http://tuner.invalid/%s" % num(it["Id"]), "LiveStreamId": "live-" + n, "IsInfiniteStream": True, "Container": "ts", "SupportsDirectPlay": False,
                     "SupportsDirectStream": False, "SupportsTranscoding": True, "TranscodingUrl": "/LiveTv/Pretend/%s/live.m3u8?PlaySessionId=%s" % (it["Id"], session), "MediaStreams": S.lib.source(n, "x", False)["MediaStreams"]}]})
    if it["Id"].startswith(KIND["stub"]):
        t = num(it["Id"])
        if t not in S.jobs:
            raise Bad(404)
        if not job(t).get("Gate", {}).get("Open", True):
            raise Bad(503)
        ms = S.lib.source(it["Id"], it["Name"])
        ms["Path"] = "http://127.0.0.1/OnDemand/Stream/%d/film.mp4" % t
    elif not it.get("MediaSources"):
        raise Bad(404)
    else:
        ms = json.loads(json.dumps(it["MediaSources"][0]))
    f = os.path.join(ARGS.media or "", it.get("_file") or "video.mp4")
    if ARGS.media and os.path.isfile(f):
        ms["Size"] = os.path.getsize(f)
    b = h.json({}) or {}
    most = int(h.q.get("maxstreamingbitrate") or b.get("MaxStreamingBitrate") or 0) or 10 ** 9
    sub = next((s for s in ms["MediaStreams"] if str(s["Index"]) == h.q.get("subtitlestreamindex")), None)
    if h.q.get("audiostreamindex"):
        ms["DefaultAudioStreamIndex"] = int(h.q["audiostreamindex"])
    burn = sub is not None and not sub.get("IsTextSubtitleStream")
    if most < ms["Bitrate"] or burn or not ms["SupportsDirectPlay"] or h.q.get("enabledirectplay") == "false":
        ms.update(SupportsDirectPlay=False, SupportsDirectStream=False, TranscodingSubProtocol="hls", TranscodingContainer="ts",
                  TranscodingUrl="/videos/%s/master.m3u8?MediaSourceId=%s&PlaySessionId=%s&VideoBitrate=%d" % (it["Id"], ms["Id"], session, min(most, ms["Bitrate"])))
    h.ok({"PlaySessionId": session, "MediaSources": [ms]})


@on("/Videos/{}/stream(?:\\.\\w+)?")
def _(h, i):
    it = S.find(i) or S.find(h.q.get("mediasourceid"))
    if not it:
        raise Bad(404)
    h.file(it.get("_file") or "video.mp4", "video/mp4")


@on("/OnDemand/Stream/(\\d+)(?:/.*)?")
def _(h, t):
    if not S.owned(t) and not job(t).get("Gate", {}).get("Open", True):
        raise Bad(503)
    h.file("video.mp4", "video/mp4")


M3U = "application/vnd.apple.mpegurl"


@on("/Videos/{}/master.m3u8")
def _(h, i):
    q = "&".join("%s=%s" % kv for kv in h.raw.items())
    v = "#EXTM3U\n#EXT-X-VERSION:3\n"
    v += '#EXT-X-STREAM-INF:BANDWIDTH=1200000,AVERAGE-BANDWIDTH=900000,CODECS="avc1.4d401e,mp4a.40.2",RESOLUTION=854x480,FRAME-RATE=25\nmain.m3u8?%s\n' % q
    h.send(200, v.encode(), M3U)


@on("/Videos/{}/main.m3u8")
def _(h, i):
    p = os.path.join(ARGS.media or "", "hls", "main.m3u8")
    if not ARGS.media or not os.path.isfile(p):
        raise Bad(404, "no media")
    key = "?api_key=" + (h.q.get("api_key") or "")
    with open(p) as f:
        h.send(200, "".join("hls1/main/" + l.strip() + key + "\n" if l.strip() and l[0] != "#" else l for l in f).encode(), M3U)


@on("/(?:Videos/[^/]+/hls1/main|LiveTv/Pretend/[^/]+)/(seg\\d+\\.ts)")
def _(h, name):
    h.file("hls/" + name, MIME["ts"])


@on("/LiveTv/Pretend/{}/live.m3u8")
def _(h, i):
    d = os.path.join(ARGS.media or "", "hls")
    n = len([x for x in os.listdir(d) if x.endswith(".ts")]) if ARGS.media and os.path.isdir(d) else 0
    if not n:
        raise Bad(404, "no media")
    # a window of six pieces moving along the film, round and round
    at = int(time.time()) // 6 - 6
    key = "?api_key=" + (h.q.get("api_key") or "")
    out = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:7\n#EXT-X-MEDIA-SEQUENCE:%d\n#EXT-X-DISCONTINUITY-SEQUENCE:%d\n" % (at, (at - 1) // n)
    for k in range(at, at + 6):
        out += ("#EXT-X-DISCONTINUITY\n" if k % n == 0 else "") + "#EXTINF:6.0,\nseg%03d.ts%s\n" % (k % n, key)
    h.send(200, out.encode(), M3U, Cache_Control="no-cache")


@on("/Videos/{}/{}/Subtitles/(\\d+)/(?:\\d+/)?Stream\\.(\\w+)")
def _(h, i, src, n, ext):
    t = lambda s: "%02d:%02d:%02d.000" % (s // 3600, s // 60 % 60, s % 60)
    cue = {"3": lambda s: "It is %d:%02d by the station clock" % (s // 60, s % 60), "4": lambda s: "Il est %d:%02d à l'horloge" % (s // 60, s % 60)}
    out = "WEBVTT\n\n"
    for s in range(2, data.VIDEO_SEC - 4, 4):
        if n == "5":
            if s % 40 == 2:
                out += "%s --> %s\n[a sign: NO GEESE]\n\n" % (t(s), t(s + 3))
        elif n in cue:
            out += "%s --> %s\n%s%s\n\n" % (t(s), t(s + 3), cue[n](s), "\n<i>(a second line, in italics)</i>" if s % 20 == 2 else "")
    h.send(200, out.encode(), "text/vtt; charset=utf-8")


@on("/Videos/{}/Trickplay/(\\d+)/(\\d+)\\.jpg")
def _(h, i, w, n):
    it = item(i)
    s = (it.get("Trickplay") or {}).get(it["Id"], {}).get(w)
    n = int(n)
    if not s or n * 18 >= s["ThumbnailCount"]:
        raise Bad(404)
    h.send(200, pics.sheet(it["Id"], s["Width"], s["Height"], s["TileWidth"], s["TileHeight"], n * 18, s["Interval"], s["ThumbnailCount"]), "image/png")


# --- live television

@on("/LiveTv/Channels")
def _(h):
    l = order([x for x in S.lib.items.values() if x["Type"] == "TvChannel"], h.q)
    h.ok(result(l, h.q, "CurrentProgram" if yes(h.q.get("addcurrentprogram")) else ""))


@on("/LiveTv/Channels/{}")
def _(h, i):
    h.ok(show(item(i), everything=True))


# --- the plugin: home, discover, requests

@on("/JellyUI/Home")
def _(h):
    h.ok(home())


@on("/JellyUI/Discover/(movie|tv)")
def _(h, kind):
    if not S.sw["seerr"]:
        return h.ok({"ready": False, "seerr": False, "sections": []})
    page, tv = int(h.q.get("page") or 1), kind == "tv"
    rows = [("trending", "Trending"), ("popular", "Popular"), ("upcoming", "Coming Soon"), ("genre-28", "Action"), ("genre-35", "Comedy"), ("genre-18", "Drama")]
    out = []
    for n, (i, t) in enumerate(rows):
        l = tiles(kind + i, 60 if n < 3 else 28, tv)[(page - 1) * 20:page * 20]
        if l:
            out.append({"id": i, "title": t, "items": l})
    h.ok({"ready": True, "seerr": True, "sections": out})


@on("/JellyUI/(Genre|Service)/{}")
def _(h, kind, i):
    h.ok(collection(kind.capitalize(), i))


@on("/JellyUI/More/{}/{}")
def _(h, kind, i):
    page = int(h.q.get("page") or 2)
    l = tiles(("sv" if kind == "service" else "g") + i, 120)[(page - 1) * 40:page * 40]
    h.ok({"items": l, "done": page >= 3})


@on("/JellyUI/Title/(movie|tv)/(\\d+)")
def _(h, kind, t):
    h.ok(title(kind, t))


@on("/JellyUI/Season/(\\d+)/(\\d+)")
def _(h, t, n):
    if int(t) not in S.lib.catalogue:
        raise Bad(404)
    h.ok({"episodes": [dict(n=k, name=data.EP_WORDS[(int(t) + k) % 10], overview=data.blurb("%s-%s-%d" % (t, n, k), 2), runtime=42 + k, still="/e%s%02d%02d.jpg" % (t, int(n), k)) for k in range(1, 9)]})


@on("/JellyUI/Requests")
def _(h):
    adm = USERS[h.me][1]
    h.ok({"can": adm, "items": S.requests if adm else []})


@on("/JellyUI/Requests/(\\d+)/(approve|decline)", "POST")
def _(h, i, verb):
    r = next((x for x in S.requests if x["id"] == int(i)), None)
    if not USERS[h.me][1]:
        raise Bad(403)
    if not r:
        raise Bad(404)
    S.requests.remove(r)
    S.notes.insert(0, dict(id="req-%s" % i, kind="approved" if verb == "approve" else "declined", title=r["title"], body="Approved by demo" if verb == "approve" else "Declined by demo", date=iso(datetime.now(timezone.utc)), poster=r["poster"],
                           itemId=None, mediaType=r["type"]))
    h.ok({"ok": True})


@on("/JellyUI/Request", "POST")
def _(h):
    b = h.json({}) or {}
    t = int(b.get("tmdb") or 0)
    if t not in S.lib.catalogue:
        raise Bad(404)
    adm = USERS[h.me][1]
    if adm:
        S.notes.insert(0, dict(id="rq-%d" % t, kind="approved", title=S.lib.catalogue[t]["title"], body="Approved automatically", date=iso(datetime.now(timezone.utc)), poster="/p%d.jpg" % t, itemId=None, mediaType=b.get("type")))
    else:
        S.requests.append(S.asked(100 + len(S.requests) + len(S.notes), t, h.me, 0))
    h.ok({"approved": adm, "status": 2 if adm else 1})


@on("/JellyUI/Notifications")
def _(h):
    h.ok({"items": S.notes})


@on("/JellyUI/Busy/{}")
def _(h, t):
    h.ok({"others": 0})


@on("/JellyUI/Discard/(\\d+)", "POST")
def _(h, t):
    S.jobs.pop(int(t), None)


@on("/OnDemand/Play/(\\d+)", "POST")
def _(h, t):
    if int(t) not in S.lib.catalogue:
        raise Bad(404)
    S.jobs.setdefault(int(t), time.time())
    h.ok(job(t))


@on("/OnDemand/Status/(\\d+)")
def _(h, t):
    h.ok(job(t))


@on("/OnDemand/Force1080/(\\d+)", "POST")
def _(h, t):
    job(t)
    h.ok({"sizeGb": 4.2})


# --- the plugin: music

def lib_songs():
    return [x for x in S.lib.items.values() if x["Type"] == "Audio"]


def listed(l):
    return {"items": [show(x, "RunTimeTicks,CanDelete") for x in l]}


@on("/JellyUI/RecentAlbums")
def _(h):
    h.ok(listed(query({"recursive": "1", "includeitemtypes": "MusicAlbum", "sortby": "DateCreated", "sortorder": "Descending"})[:int(h.q.get("limit") or 40)]))


@on("/JellyUI/Favourites")
def _(h):
    h.ok(listed([x for x in lib_songs() if x["_ud"]["IsFavorite"]]))


@on("/JellyUI/ForYou")
def _(h):
    l = lib_songs()
    random.Random(3).shuffle(l)
    h.ok(listed(l[:40]))


@on("/JellyUI/ShortScores")
def _(h):
    l = sorted(lib_songs(), key=lambda x: -x["_ud"]["PlayCount"])[:int(h.q.get("limit") or 300)]
    h.ok({"items": [{"id": x["Id"], "score": 90 - k * 0.2} for k, x in enumerate(l)]})


def of_genre(g):
    return [x for x in lib_songs() if g.lower() in [y.lower() for y in x["Genres"]]]


@on("/JellyUI/Mixes")
def _(h):
    ms, its = [], {}
    for g in data.MUSIC_GENRES:
        seen = {}
        for s in of_genre(g):
            seen.setdefault(s.get("AlbumId") or s["Id"], s)
        c = list(seen.values())[:4]
        its.update({s["Id"]: s for s in c})
        ms.append({"name": g.lower(), "count": len(of_genre(g)), "covers": [s["Id"] for s in c]})
    h.ok(dict(listed(its.values()), mixes=ms))


@on("/JellyUI/GenreMix", "POST")
def _(h):
    b = h.json({}) or {}
    l = of_genre(b.get("genre") or "")
    no = {norm(x) for x in b.get("exclude") or []}
    l = [x for x in l if x["Id"] not in no]
    rand().shuffle(l)
    h.ok(listed(l[:int(b.get("n") or 100)]))


@on("/JellyUI/Radio", "POST")
def _(h):
    b = h.json({}) or {}
    seed = S.find(b.get("seed"))
    no = {norm(x) for x in b.get("exclude") or []} | {norm(b.get("seed"))}
    g = set((seed or {}).get("Genres") or [])
    l = [x for x in lib_songs() if x["Id"] not in no]
    rand().shuffle(l)
    l.sort(key=lambda x: -len(g & set(x["Genres"])))
    h.ok(listed(l[:int(b.get("n") or 25)]))


# Discover music

def dress(h, o):
    """a Discover song, artist or album as it is sent: its picture is a full address, as the real ones are"""
    if isinstance(o, list):
        return [dress(h, x) for x in o]
    out = {k: dress(h, v) if k in ("topSongs", "tracks") else v for k, v in o.items() if k[0] != "_"}
    if o.get("_art"):
        out["picture" if "topSongs" in o else "artwork"] = "%s/Monarth/Art/%s.png?maxWidth=500" % (h.base(), o["_art"])
    if o.get("seconds"):
        out["preview"] = "%s/Monarth/Preview/%s.mp3" % (h.base(), o["key"][3:])
        n = int(hashlib.md5(o["key"].encode()).hexdigest()[:8], 16)
        out["plays"] = None if n % 5 == 0 else n
        out["playsText"] = None if n % 5 == 0 else plays_text(n)
    return out


def rows():
    ok = [s for s in S.disc if s["key"] not in S.dismissed]
    out = [("for-you", "For You", "songs", ok[:40]), ("new-releases", "New Releases", "songs", sorted(ok, key=lambda s: s["released"], reverse=True)[:30]), ("artists-to-try", "Artists to Try", "artists", S.dartists),
           ("sounds-like", "Sounds Like Your Favourites", "songs", sorted(ok, key=lambda s: -s["sound"])[:30]), ("full-albums", "Full Albums", "albums", S.dalbums),
           ("popular", "Popular Now", "songs", ok[40:80]), ("genre-indie", "Indie for You", "songs", [s for s in ok if "Indie" in s["genres"]])]
    return [(a, b, c, [x for x in d if x["key"] not in S.dismissed]) for a, b, c, d in out]


def row(h, r, a, n):
    i, t, k, l = r
    return dict(id=i, title=t, kind=k, total=len(l), items=dress(h, l[a:a + n]), pending=sum(x.get("status") == "pending" for x in l[a:a + n]))


@on("/Monarth/Discover/Music")
def _(h):
    l = [s for s in S.disc if s["key"] not in S.dismissed]
    a, n = int(h.q.get("offset") or 0), int(h.q.get("limit") or 100)
    if S.sw["building"]:
        return h.ok({"building": True, "seeds": [], "total": 0, "pending": 0, "retryAfter": 3.5, "items": []})
    h.ok({"building": False, "seeds": [{"artist": x, "weight": round(1 - k * 0.1, 2)} for k, x in enumerate(data.ARTISTS[:6])], "total": len(l), "pending": sum(s["status"] == "pending" for s in l), "retryAfter": 20.5,
          "items": dress(h, l[a:a + n])})


@on("/Monarth/Discover/Music/Sections")
def _(h):
    if S.sw["building"]:
        return h.ok({"building": True, "pending": 0, "retryAfter": 3.5, "sections": []})
    h.ok({"building": False, "pending": 0, "sections": [row(h, r, 0, int(h.q.get("limit") or 12)) for r in rows()]})


@on("/Monarth/Discover/Music/Sections/{}")
def _(h, i):
    r = next((x for x in rows() if x[0] == i), None)
    if not r:
        raise Bad(404)
    h.ok(row(h, r, int(h.q.get("offset") or 0), int(h.q.get("limit") or 12)))


@on("/Monarth/Discover/Music/Artist/(\\d+)")
def _(h, i):
    a = next((x for x in S.dartists if x["deezerId"] == int(i)), None)
    if not a:
        raise Bad(404)
    h.ok({"artist": a["artist"], "pending": 0, "items": dress(h, [s for s in S.disc if s["artist"] == a["artist"]])})


@on("/Monarth/Discover/Music/Album/(\\d+)")
def _(h, i):
    a = next((x for x in S.dalbums if x["deezerId"] == int(i)), None)
    if not a:
        raise Bad(404)
    h.ok(dress(h, a))


@on("/Monarth/Discover/Music/Warm", "POST")
def _(h):
    for k in ((h.json({}) or {}).get("keys") or [])[:60]:
        S.warm.setdefault(k, time.time() + 4)


@on("/Monarth/Discover/Music/Dismiss", "POST")
def _(h):
    S.dismissed.add((h.json({}) or {}).get("key"))


class Server(ThreadingHTTPServer):
    daemon_threads = True
    request_queue_size = 128


if __name__ == "__main__":
    a = argparse.ArgumentParser()
    a.add_argument("--port", type=int, default=8770)
    a.add_argument("--host", default="127.0.0.1")
    a.add_argument("--media", default="")
    ARGS = a.parse_args()
    print("Pretend server on http://%s:%d, media: %s" % (ARGS.host, ARGS.port, ARGS.media or "none"), flush=True)
    try:
        Server((ARGS.host, ARGS.port), H).serve_forever()
    except KeyboardInterrupt:
        pass
