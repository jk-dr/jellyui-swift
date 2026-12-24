# Monarth server and web app: everything the iPhone app is waiting for, in one list (2026-12-22)

You work on the Monarth (JellyUI) server plugin and its web app. This replaces the earlier separate prompts (notifications, Discover split, web changes).

**How to work through it**
- Check what already exists before you build. Some of this may be done, and the web part was last compared with the web app on 2026-12-21.
- Do part A first: it is the only part the iPhone app needs. B is optional, C is the web app only.
- Keep every existing endpoint working as it does now. `/JellyUI/…` and `/Monarth/…` both answer today: add new endpoints under both.
- When you finish, reply with three lists: what you did, what already existed, and what you skipped and why. Say what you tested and what you didn't.

**Already live, nothing to do** (checked against the server on 2026-12-22): square covers for new songs, Discover › Music sections, the `/Monarth/Live` connection, genre `backdrop`s, `director` / `creators` on titles, episode stills, `/JellyUI/ShortScores`.

---

# A. Needed: notifications about a person's own requests

The app has a notifications bell. Admins already get requests waiting for approval, new library titles and server jobs from endpoints that exist. What is missing is a feed for each user about their own requests: approved, declined and ready to watch. The app already calls it once a minute while open; today it gets a 404.

## `GET /JellyUI/Notifications`

Authenticated as the calling Jellyfin user (same auth as the other `/JellyUI/*` endpoints). Answers 200 with:

```json
{
  "items": [
    {
      "id": "req-1234-approved",
      "kind": "approved",
      "title": "Dune: Part Two",
      "body": "Approved by Jack · downloading",
      "date": "2026-12-18T09:41:00Z",
      "poster": "/1pdfLvkbY9ohJlCjQH2CZjjYVvJ.jpg",
      "itemId": null,
      "mediaType": "movie"
    }
  ]
}
```

Fields:

- `id`: unique per event, and the same on every call (the app uses it to tell new from already seen).
- `kind`:
  - `approved`: one of this user's Seerr requests was approved (by an admin or auto-approve). Say who in `body` when
    Seerr knows, and which seasons for TV.
  - `declined`: an admin declined it. Put Seerr's reason in `body` if there is one.
  - `available`: the title (or a requested season) is now in the Jellyfin library. Set `itemId` to the Jellyfin id of
    the film or series so the app can open it.
  - `added`: optional, anything else newly added this user should hear about.
  - anything else is shown as a plain notification.
- `title`: the film or show's name.
- `body`: one short line, e.g. "Approved by Jack · downloading", "Season 2 is ready to watch", "Declined: not
  available in 4K".
- `date`: when it happened, ISO 8601 UTC.
- `poster`: a TMDB poster path (`/abc.jpg`), as in `/JellyUI/Home`. May be null.
- `itemId`: the Jellyfin item id when the title is in the library (needed for `available`), else null.
- `mediaType`: `movie` or `tv`.

Rules:

- Only the caller's own requests: match Seerr's `requestedBy` to the Jellyfin user the same way `/JellyUI/Requests`
  already links Seerr users to Jellyfin users.
- Newest first, at most 50, nothing older than 30 days.
- Build it from Seerr's requests (`/api/v1/request?requestedBy={seerrUserId}&sort=modified`): each status change
  (pending → approved → available, or → declined) is an event dated by Seerr's `updatedAt`. For `available`, find the
  title in Jellyfin by its TMDB id to fill `itemId`.
- Cache per user for 60 seconds (the app asks once a minute while open).
- If Seerr isn't set up, answer `{ "items": [] }` with 200, not an error.

## Please also confirm

Answer these two, and fix them if the answer is no:

1. **Songs only fetched ahead.** `GET /Audio/{id}/stream?static=true&…&prefetch=1` means "might be played". It must not file the song in the library, show it in Recently downloaded or `/YtSearch/MyDownloads`, or count as a play. The song is filed when the app sends `POST /Sessions/Playing` for it.
2. **First request for a song that isn't downloaded.** On 2026-12-19 it answered `503, Retry-After: 1` after about 3 s, and only the next request got audio. Does it now hold the first request open until the first bytes are in?

---

# B. Optional server work

## B1. Discover split into Movies and TV

`GET /JellyUI/Home` mixes films (`t: "m"`) and shows (`t: "s"`) in each section. The Discover pages for Movies and TV need each kind on its own, with enough titles for several rows. Leave `/JellyUI/Home` as it is.

`GET /JellyUI/Discover/{kind}` where `kind` is `movie` or `tv`, optional `?page=N` (default 1).

It answers:

```json
{
  "ready": true,
  "kind": "movie",
  "sections": [
    { "id": "trending",   "title": "Trending Movies",   "items": [ { "t": "m", "id": 123, "title": "…", "year": "2025", "poster": "/abc.jpg", "backdrop": "/def.jpg" } ] },
    { "id": "popular",    "title": "Popular Movies",    "items": [ … ] },
    { "id": "upcoming",   "title": "Coming Soon",       "items": [ … ] },
    { "id": "toprated",   "title": "Top Rated",         "items": [ … ] },
    { "id": "genre-28",   "title": "Action",            "items": [ … ] }
  ]
}
```

Rules:
- Every item in a `movie` answer has `t: "m"`; every item in a `tv` answer has `t: "s"`. No mixing.
- Use Seerr's own separate lists: `/discover/movies`, `/discover/movies/upcoming`, `/discover/tv`, `/discover/tv/upcoming`,
  `/discover/trending` filtered by `mediaType`, and the genre sliders `/discover/movies/genre/{id}` / `/discover/tv/genre/{id}`.
  For TV, "Coming Soon" means new seasons/shows airing soon; "Top Rated" uses the vote-average sort.
- Aim for at least 20 items per section and 5 to 8 sections; add the user's top genres (from what they've watched) as extra rows.
- Leave out titles already in the Jellyfin library only if the item has no library match to open; if it is in the library, keep it
  (the apps open it in the library). Keep the same `poster`/`backdrop` path format as `/JellyUI/Home`, so `/JellyUI/Img/{size}{path}` works.
- Cache each answer for 10 minutes per kind and page, like Home.
- If Seerr isn't set up, answer `{ "ready": false, "seerr": false, "sections": [] }` with status 200.
- `page=N` returns the next 20 of every section (for infinite scrolling later).

The iPhone app doesn't call this yet. Tell us when it is live and we will switch it over.

## B2. More pages in the show search

The app sends `page=1, 2, 3…` to `GET /JellyUI/Shows?q=…` each time the user asks for more shows.

- Accept `page=N` (1-based, default 1) on `GET /JellyUI/Shows?q=…` and pass it to Seerr's `/search?query=…&page=N`, keeping only
  `mediaType == "tv"`. Seerr pages hold 20 mixed results, so keep fetching Seerr pages until at least 10 shows are collected or
  Seerr has no more pages; remember per query where Seerr's paging got to, so page 2 continues from there with no repeats.
- Answer in the same shape as now (`{ "items": [ … ] }`), plus `"page": N, "more": true|false` (`false` once Seerr runs out).
- Leave out shows already in the Jellyfin library (the apps show those in the same row already).
- Cache each query and page for 10 minutes.

---

# C. Web app: match the iPhone app

Colours: pink accent `#f8cccc`. "Control colour" is the text and button colour taken from the cover.

## C1. Full-screen player

1. **Shuffle and repeat.** Shuffle at the far left of the transport row, repeat at the far right; Previous / Play / Next stay centred. Repeat cycles off, all, one ("one" shows a small 1). On: full colour with a small dot under it. Off: 45% opacity. Shuffle doesn't stay on: it reshuffles the songs still to come and pulses once.
2. **Play / pause icon colour.** The round button is filled with the control colour; its icon uses the cover's background colour, never black.
3. **Rounded icons** for play, pause, previous, next, shuffle and repeat, on the full player and the mini player:
   one soft, rounded look instead of sharp corners, in a 24 × 24 viewBox.
   - **Play, pause, previous, next:** filled shapes that are also stroked in the same colour with `stroke-width: 2.2;
     stroke-linejoin: round` (that rounds every corner); previous / next also have a bar stroked at `2.4` with round caps.
     - play: `M8.5 5.8v12.4l9.8-6.2z`
     - pause: `M7.5 5.5h2.6v13H7.5zM13.9 5.5h2.6v13h-2.6z`
     - previous: triangle `M17.5 6.8v10.4L9.6 12z`, bar `M6.5 6.5v11`
     - next: triangle `M6.5 6.8v10.4l7.9-5.2z`, bar `M17.5 6.5v11`
   - **Shuffle and repeat:** lines only (`fill: none; stroke-width: 2; stroke-linecap: round; stroke-linejoin: round`).
     - shuffle: `M4 7h2.5c2 0 3.2 1 4.3 2.7l2.4 4.6c1.1 1.7 2.3 2.7 4.3 2.7H19M16 14l3 3-3 3M4 17h2.5c1.5 0 2.5-.6 3.4-1.6M14.1 8.6c.9-1 1.9-1.6 3.4-1.6H19M16 4l3 3-3 3`
     - repeat: `M4 12V9.5A3.5 3.5 0 0 1 7.5 6H19M16 3l3 3-3 3M20 12v2.5a3.5 3.5 0 0 1-3.5 3.5H5M8 21l-3-3 3-3`
     - repeat one: the repeat path plus `M11 10.6l1.4-1V14.4`
   - Don't use a stock icon set for these (it won't match the rest of the app's look).
4. **Times under the bar.** The progress bar runs the full width. The position and the length sit under its two ends, about 12 px below it.
5. **Song title in bold**, with lyrics on and off.
6. **Lyrics on or off.** One cover moves between its two places: small at the top left with lyrics on, large in the middle with them off (spring, about 0.45 s). The large title stays under the cover, scales with it and fades. The small title stays level with the cover's top right corner, so it leaves past the right edge of the screen and comes back from there, fading. The choice is remembered after the player is closed.
7. **Skipping between a song with lyrics and one without** uses the same movement, while the old cover fades into the new one. The title that leaves keeps the old song's name; the one that comes in has the new song's.
8. **Skipping between two songs with lyrics.** The old lyrics stay still and fade out over 0.22 s as the new ones appear, so the column is never empty. Show "Loading lyrics" only when they take longer than 0.3 s.
9. **Tapping a lyric line** seeks to 1 second before that line.
10. **Lyrics stay lined up after a seek.** Seeking in an MP3 can land up to 0.86 s off in some players. Check that the audio position really matches after a seek, and correct it if not.
11. **Previous** goes back to the start of the song when more than 3 s in, and starts playing even if the song was paused.
12. **Readable text on strong colours.** On vivid covers the control colour is nearly white with only a hint of the cover's opposite colour, almost opaque, and words not yet sung are drawn at about 47% instead of 30%.
13. **A dropped connection** must carry on from the same place, not restart or skip the song.
14. **No cover:** show a music note on a dark square, and use Monarth's dark red and pink for the background. Never keep the last song's colours, and keep the no-connection icon for when the server really can't be reached.
15. **Background: a soft lava lamp** instead of streaks. Ten slow shapes in the cover's colours drift, stretch and bend; small ones are swallowed by big ones and bud off again. Edges are wide and soft. Mostly black covers stay near black. A large shape takes one to two minutes to rise and sink. Colours fade over 0.35 s on a skip and 0.9 s when a song ends by itself. Stop drawing while paused. The exact code is in the appendix; port it to WebGL at a quarter of the screen's size, 30 frames a second.

## C2. Queue

1. With the queue closed, a small up arrow at the bottom of the player opens the small queue.
2. The full queue has a round close button at the bottom right, which closes the queue altogether.
3. Swiping a song to the right removes it.

## C3. Top bar and notifications (mobile)

1. A solid band in the page's background colour behind the phone's status bar (`env(safe-area-inset-top)`), so nothing scrolls behind the time and battery.
2. A bar fixed at the top of every page, with a 10 px fade at its bottom edge. Left: the Monarth logo, with a round back button (36 px) before it on pages you navigated into. Centre: the page's name, and on Home and a library's own page a switcher ("Music ▾"). Right: a bell with a red count badge (`#e0404a`, "9+" past nine).
3. The bell opens a full-height panel. Its title and close button stay fixed and only the list scrolls. Pulling the list down from its top also closes it.
4. Contents: for admins, requests waiting as cards with Approve and Deny, with no heading above them. Then newest first, with times such as "17m" or "3h": newly added films, episodes grouped per show and day, server jobs (running, or finished in the last 2 days, with a server icon: grey, amber while running, red when failed), and the user's own request news from part A. Empty: "You're all caught up".
5. The count is requests waiting plus anything new since the panel was last closed. Finished jobs don't count, failed ones do. Ask on open and every 60 s.
6. Remove Home's old "Pending requests" row.

## C4. Search

1. **Search is a tab** in the bottom bar (Home, Libraries, Search, Settings). Remove the search bar from the top of every page. Cancel slides in beside the box only while it is focused or has text. Typed text is aligned left.
2. **The hint line** changes every 5 s only while the box is empty and not focused. The old line slides up 22 px and fades out while the new one slides up from below, 0.5 s, `cubic-bezier(.22,.61,.36,1)`, clipped to the box.
3. **Nothing typed:** a Discover heading with three tiles in one row (Movies, TV, Music), then Recent searches (the titles, songs and artists opened from a search, up to 20, with Clear), then the Trending and Popular rows from `/JellyUI/Home`.
4. **Text typed:** up to 6 predictions as plain lines, with the typed part in pink and an arrow that puts the line in the box. Then one sideways row per kind: Movies, TV Shows, Music, Artists, Albums, Playlists. Rows that found something come first.
5. **The External tile.** Nothing outside the library is searched until it is tapped. Each tap shows 4 skeleton tiles, then adds 10 more titles from outside the library, each with a small cloud badge. When nothing new comes, it turns grey and says "Nothing more". Sources: Movies from `/Search/Hints` (`includeItemTypes=Movie`, `startIndex`), TV from `/JellyUI/Shows?q=…&page=N`, Music from `/Search/Hints` (`includeItemTypes=Audio`, `startIndex`). It has a small server icon and the caption "External" in pink.
6. **Where the External tile goes in a row:**
   - In a results row that has the cloud ("External") tile, put the results whose name, artist, album artist or series contains **every word typed** first, then the cloud tile (and anything it found), then the looser results. Searching "2023" gives "2023 Summer", then the cloud, then the rest.
   - With no close result the cloud comes first; when every result is close it comes last. The match ignores case and apostrophes, and treats other marks as spaces, as before.
7. **Sizes:** result art at 0.72 of Home's tile size, names 14 px, the line under them 10.5 px, 2 px above each row title.

## C5. Home, artists, genres

1. Home no longer shows Trending, Popular Movies or Popular Series (they are on Search). Remove their setting too.
2. On an artist page, Albums are one row that scrolls sideways, not a grid.
3. When opening an album or artist, don't ask for `RecursiveItemCount`: counting takes this server 3 to 7 s.
4. **Genre tiles** are 210 × 112 with the genre's `backdrop` (TMDB `w780`) and only its name, in bold white. Over the picture, a gradient of the genre's `tint`: 90% at the bottom left, 55%, then 10% at the top right. If `tint` is null, use today's genre colour.
5. **Genre page:** the same picture as a banner (170 px tall, 16 px corners, `w1280`) with the tint at 90%, 50% and 5%. The page's background starts from its normal colour at the top and fades into the genre's colour. Opening a genre grows the page out of its tile, as films and shows do.
6. When a title can't be downloaded, show a greyed-out button that says "Cannot Download" instead of waiting for it to load.

## C6. Discover pages

The pages opened from the Discover tiles are titled Movie Discovery, TV Discovery and Music Discovery. Movies and TV use B1 when it exists; until then, filter `/JellyUI/Home` by `t`.

### Music Discovery

The server now suggests music from each person's listening (full field list in the server's API.md). It gets **its own page, separate from the library**: the Music tile under Search › Discover opens it (it no longer opens the library's Music page). Nothing about it appears on the library's Music page.

Rows: ask `GET /Monarth/Discover/Music/Sections?limit=12` and show its `sections` in the order given, each under its `title`, as one sideways-scrolling row. Each section has an `id`, a `kind` (`songs`, `artists` or `albums`), a `total` and `items`.
- Two looks for song rows. **List rows** (`sounds-like`, `more-from`, `popular-now`, and every `genre-…` / `top-…` row) are songs in columns of five, paged sideways: the same look as "You'll Enjoy" on Music (56 px cover, title, artist, ⋮ menu). **Tile rows** (`for-you`, `new-releases`, `because-…`) use the big square tiles of "Recent Albums". Artists and albums are always tiles.
- When a row is scrolled to its end and has fewer items than `total`, show a skeleton tile there and load the next page: `GET /Monarth/Discover/Music/Sections/{id}?offset={shown}&limit=12`.
- While `building` is true (the first build for a person takes about 2.5 minutes), show skeleton rows and a short line ("Finding music for you. The first time takes a couple of minutes."), and ask again after `retryAfter`. While `pending` > 0, ask again too. When asking again, keep any extra pages already loaded.
- **Artists** tiles: a round picture (`picture`), the name, and the `reason` underneath. Tapping one opens an artist page built from `GET /Monarth/Discover/Music/Artist/{deezerId}`: the round picture, the name, a Play button, and the songs (`items`) as a list. Pending songs are dimmed with a spinner; ask again while `pending` > 0.
- **Albums** tiles: a square cover, the title, and "artist · year · EP/Single" underneath. Tapping one opens an album page built from `GET /Monarth/Discover/Music/Album/{deezerId}`: the cover, the title, "artist · year · n songs", Play, and the numbered `tracks`. Tracks with `inLibrary` say "In library".
- Not interested on an artist or album tile sends its `key` (`artist:{id}` or `album:{id}`) to Dismiss.
- A person with no history gets Popular Now and the Top genre rows from the server, so there is no special empty page beyond "Nothing to suggest yet."

Song tiles:
- Square tiles, the same size as the album tiles: the cover from the song's `artwork` (Deezer; else `catalogArtwork`), the title (with a small "E" badge if `explicit`), the artist underneath.
- Leave out `status: "notfound"`. A song that isn't `ok` (`pending` or `unresolved`) is shown dimmed with a small spinner and can't be played.
- Tapping a ready song plays it, queuing that row's other ready songs after it, like any song (its `id` is a normal Jellyfin id). Show a short note: "Finding it online: the first play can take up to a minute."
- The menu (right-click, or long-press on touch) shows the `reason` text, **Preview** (plays the 30 s `preview` MP3 straight from its address, pausing the main player), **Play**, and **Not interested** (`POST /Monarth/Discover/Music/Dismiss` with `{ "key" }`; remove the tile at once).
- Pulling to refresh, or a refresh button, sends `refresh=true`; keep the old tiles up until the new list is built. Don't send it on every open.
- Only send the Jellyfin token to the Jellyfin server. Load Deezer and Apple covers and previews with no Authorization header.

### Instant play

The server now downloads the Discover songs a person will probably tap ahead of time. The first ~30 s are ready almost at once, and the rest downloads while it plays. Full reference: the server's tools/discover/API.md, section "Instant play".
- Every song has `ready`: `instant`, `fetching` or `online`. Show "Finding it online: the first play can take up to a minute" only for songs that aren't `instant` (a song with `inLibrary: true` counts as instant).
- Follow `retryAfter` on every Discover reply (main page, row pages, artist and album pages). While it's present, ask the same address again after that many seconds and update the songs in place, without reordering or reloading the rows. Stop when it's missing or null.
- As songs that aren't `instant` scroll into view, collect their `key`s and send them together, at most every 4 s and up to 60 keys: `POST /Monarth/Discover/Music/Warm` with `{ "keys": [...] }`. Ignore failures.
- A tapped song plays with the rest of its row queued after it, in the order shown (the server pre-fetches the next 3 of the row).
- Play the file as it is: ask `/Audio/{id}/universal` with `m4a|aac` among the direct-play containers and no low bitrate cap. The cached files are AAC .m4a, and transcoding would bring the wait back. (Checked: the app's current settings already get `audio/mp4` straight through.)
- About 15 s after a Discover song starts (and again at about 40 s if it still has no picture), fetch its details again (`/Items?Ids={id}`) and update the queue, the now-playing screen and the media session. The server files it into the library under the same id, and the album and picture arrive a few seconds later.
- Songs saved with a file name (`ct-…`, `yt-…`, `sc-…`) instead of a title: fetch them again once and replace the saved copy.
- A played song (`inLibrary: true`) stays in its row as a normal song.

---

# Appendix: the lava lamp background

Positions, sizes and colours are worked out once a frame on the CPU (the first file); the shader (the second) draws them. The clock moves 0.17 s per real second while playing.

```swift
import Foundation

/// The lava lamp behind the full-screen player: where each blob is, how big, and its colour. Worked out once a frame here;
/// the shader (Backdrop.metal) only draws them.
/// Lengths are in screen heights: x runs 0...aspect, y runs 0 (top)...1 (bottom).
enum Lava {
    static let bigs = 5, smalls = 5
    static var count: Int { bigs + smalls }

    private static func smooth(_ a: Double, _ b: Double, _ x: Double) -> Double {
        let t = max(0, min(1, (x - a) / (b - a)))
        return t * t * (3 - 2 * t)
    }

    /// x, y, radius, angle, stretch, taper and phase for every shape at time `t`
    static func blobs(_ t: Double, aspect: Double) -> [Float] {
        var x = [Double](), y = [Double](), r = [Double](), vx = [Double](), vy = [Double]()
        func place(_ at: (Double) -> (Double, Double), _ size: Double) {
            let p = at(t), q = at(t + 0.05)
            x.append(p.0); y.append(p.1); r.append(size)
            vx.append((q.0 - p.0) / 0.05); vy.append((q.1 - p.1) / 0.05)
        }
        // the large ones: slow, rising and sinking past each other and past the screen's ends
        let R = [0.182, 0.150, 0.126, 0.168, 0.112]
        for i in 0..<bigs {
            let k = Double(i)
            place({ t in
                let rise = t * (0.30 + 0.047 * k) + k * 2.4
                return (aspect * (0.5 + 0.40 * sin(t * (0.19 + 0.031 * k) + k * 1.9 + 0.6 * sin(rise * 0.5))),
                        0.5 + 0.50 * sin(rise) + 0.05 * sin(rise * 2.3 + k))
            }, R[i] * (1 + 0.08 * sin(t * (0.5 + 0.06 * k) + k * 3)))
        }
        // the small ones wander across them
        let S = [0.080, 0.066, 0.090, 0.062, 0.074]
        for i in 0..<smalls {
            let k = Double(i)
            place({ t in
                (aspect * (0.5 + 0.48 * sin(t * (0.37 + 0.043 * k) + k * 2.71)), 0.5 + 0.54 * sin(t * (0.52 + 0.061 * k) + k * 1.37))
            }, S[i])
        }
        // each points along the way it is going, drawn out by its speed; one about to be swallowed leans into the large one
        var angle = [Double](), stretch = [Double](), taper = [Double]()
        for i in 0..<count {
            let k = Double(i), speed = (vx[i] * vx[i] + vy[i] * vy[i]).squareRoot()
            // (turned by a slow sway of its own, not by its direction alone: that would flip as it turns round)
            angle.append(0.7 * sin(t * (0.23 + 0.03 * k) + k * 2.2) + k * 0.9)
            stretch.append(1.10 + 0.20 * sin(t * (0.31 + 0.027 * k) + k * 1.7) + min(0.25, speed * 0.9))
            taper.append(0.26 * sin(t * (0.27 + 0.021 * k) + k * 2.9))
        }
        // a small one that drifts into a large one is swallowed: it shrinks to nothing as it sinks in, and the large one swells
        // by as much and bulges. On its way out the other side it buds off again.
        for s in bigs..<count {
            let mine = r[s]
            var eaten = 0.0
            for b in 0..<bigs {
                let d = ((x[s] - x[b]) * (x[s] - x[b]) + (y[s] - y[b]) * (y[s] - y[b])).squareRoot()
                let k = 1 - smooth(0.20, 1.10, d / r[b])
                if k > 0 { r[b] = (r[b] * r[b] + k * mine * mine * 1.6).squareRoot(); stretch[b] += 0.10 * k * (1 - k) * 4 }
                eaten = max(eaten, k)
            }
            r[s] = mine * (1 - eaten)
        }
        var out: [Float] = []
        out.reserveCapacity(count * 7)
        for i in 0..<count {
            out += [Float(x[i]), Float(y[i]), Float(r[i]), Float(angle[i]), Float(stretch[i]), Float(taper[i]), Float(t * (0.42 + 0.035 * Double(i)) + Double(i) * 1.93)]
        }
        return out
    }

    /// Monarth's own colours (the logo's deep red, the app's pink, near black): for a song without a cover
    static let monarth: [Float] = {
        let red: [Float] = [0.46, 0.06, 0.09], wine: [Float] = [0.30, 0.04, 0.07], rose: [Float] = [0.62, 0.27, 0.29], pink: [Float] = [0.72, 0.47, 0.47], dark: [Float] = [0.07, 0.03, 0.04]
        return [0.11, 0.025, 0.035] + [red, wine, rose, dark, red, pink, dark, wine, rose, red].flatMap { $0 }
    }()

    /// A cover's colours for the lamp: the background first, then one per blob (r, g, b each).
    /// `cells`: the cover shrunk to 36 colours.
    static func palette(_ cells: [Float]) -> [Float] {
        typealias C = (r: Float, g: Float, b: Float)
        let c: [C] = stride(from: 0, to: cells.count - 2, by: 3).map { (cells[$0], cells[$0 + 1], cells[$0 + 2]) }
        guard !c.isEmpty else { return Array(repeating: 0.15, count: (count + 1) * 3) }
        func lum(_ x: C) -> Float { 0.299 * x.r + 0.587 * x.g + 0.114 * x.b }
        func sat(_ x: C) -> Float { max(x.r, x.g, x.b) - min(x.r, x.g, x.b) }
        func dist(_ a: C, _ b: C) -> Float { let r = a.r - b.r, g = a.g - b.g, b = a.b - b.b; return (r * r * 0.9 + g * g * 1.4 + b * b * 0.7).squareRoot() }
        func scale(_ x: C, _ k: Float) -> C { (x.r * k, x.g * k, x.b * k) }
        let n = Float(c.count)
        let mean: C = (c.reduce(0) { $0 + $1.r } / n, c.reduce(0) { $0 + $1.g } / n, c.reduce(0) { $0 + $1.b } / n)
        // five colours of the cover, as unlike each other as it has: the strongest first, then always the furthest from those taken
        var picked = [c.max { sat($0) * 1.4 + lum($0) * 0.5 < sat($1) * 1.4 + lum($1) * 0.5 }!]
        while picked.count < 5 {
            picked.append(c.max { a, b in
                func score(_ x: C) -> Float { picked.map { dist($0, x) }.min()! * (0.6 + sat(x) + 0.5 * lum(x)) }
                return score(a) < score(b)
            }!)
        }
        // the colour that holds the lamp together: the cover's average, leaning to its strongest colour
        let tone: C = { let p = scale(picked[0], lum(mean) / max(0.02, lum(picked[0]))); return (mean.r * 0.5 + p.r * 0.5, mean.g * 0.5 + p.g * 0.5, mean.b * 0.5 + p.b * 0.5) }()
        // the liquid: that colour, a good way down but not black, so the wax sits in it instead of standing out hard
        var base = scale(tone, min(1.6, 0.26 / max(0.02, lum(tone))))
        let bm = max(base.r, base.g, base.b); if bm > 0.58 { base = scale(base, 0.58 / bm) }
        // how much of the cover is black: from none (a third of it) to nearly all. A mostly black cover keeps a dark lamp, with
        // only what really is bright in it glowing; its near-blacks used to be lifted to the same grey as any other colour
        let black = Float(smooth(0.33, 0.80, Double(c.filter { lum($0) < 0.15 }.count) / Double(c.count)))
        // the wax: bright enough to stand off the liquid, never so bright that the lyrics on it are hard to read
        let wax = picked.map { x -> C in
            let l = max(0.02, lum(x))
            let want = min(0.50 - 0.10 * black, max(0.36 - 0.24 * black, l * 1.05))
            var y = scale(x, min(want / l, 6))
            // a pale cover averages out to grey: what colour there is, is brought up
            let k: Float = 1 + 1.1 * max(0, 1 - sat(y) / 0.45)
            y = (max(0, want + (y.r - want) * k), max(0, want + (y.g - want) * k), max(0, want + (y.b - want) * k))
            // colours far from the lamp's tone (blue wax in an orange lamp) are drawn towards it: related, not clashing
            let near = scale(tone, want / max(0.02, lum(tone)))
            let pull = 0.10 + 0.28 * min(1, dist(y, near) / 0.6)
            y = (y.r + (near.r - y.r) * pull, y.g + (near.g - y.g) * pull, y.b + (near.b - y.b) * pull)
            let m = max(y.r, y.g, y.b)
            if m > 0.95 { y = scale(y, 0.95 / m) }
            // and never so luminous that near-white text is hard to read on it (as the eye sees it: a full red or orange glared)
            func lin(_ v: Float) -> Float { pow(max(0, v), 2.2) }
            let seen = 0.2126 * lin(y.r) + 0.7152 * lin(y.g) + 0.0722 * lin(y.b)
            let strong = min(1, sat(y) / 0.5), most = 0.20 - 0.10 * strong
            if seen > most { y = scale(y, pow(most / seen, 1 / 2.2)) }
            return y
        }
        // how much of a night scene the cover is: 0 with few dark parts, 1 when most of it is dark
        let night = Float(smooth(0.12, 0.48, Double(c.filter { lum($0) < 0.27 }.count) / Double(c.count)))
        // then some of the shapes are its shadows: its own dark colours (black takes a little of the lamp's tone), up to three in
        // ten (more and the whole screen goes dark), so the bright ones glow against them as the lights do in the picture. A bright cover has none.
        let darks = c.filter { lum($0) < 0.27 }.sorted { sat($0) > sat($1) }
        let shade = [0, darks.count / 2].compactMap { darks.indices.contains($0) ? darks[$0] : nil }.map { x -> C in
            let l = lum(x), want = max(0.08 - 0.045 * black, min(0.15, l))
            let t = scale(tone, want / max(0.02, lum(tone))), y = l > 0.02 ? scale(x, want / l) : t
            let y2: C = (y.r * 0.6 + t.r * 0.4, y.g * 0.6 + t.g * 0.4, y.b * 0.6 + t.b * 0.4)
            let m = max(y2.r, y2.g, y2.b)
            return m > 0.4 ? scale(y2, 0.4 / m) : y2
        }
        base = scale(base, (1 - 0.35 * night) * (1 - 0.4 * black))
        let shadows = Array([3, 6, 8, 1, 4].prefix(shade.isEmpty ? 0 : Int((night * 3 + black * 2).rounded())))
        var out: [Float] = [base.r, base.g, base.b]
        let order = [0, 1, 2, 3, 4, 2, 0, 1, 4, 3, 0, 1]
        for i in 0..<count {
            let w = shadows.firstIndex(of: i).map { shade[$0 % shade.count] } ?? wax[order[i % order.count]]
            out += [w.r, w.g, w.b]
        }
        return out
    }

    static func mix(_ a: [Float], _ b: [Float], _ k: Float) -> [Float] {
        k <= 0 || a.count != b.count ? a : (k >= 1 ? b : zip(a, b).map { $0 + ($1 - $0) * k })
    }
}
```

```metal
#include <metal_stdlib>
#include <SwiftUI/SwiftUI_Metal.h>
using namespace metal;

// The player's backdrop: a soft lava lamp in the cover's colours. Each shape has its own outline, which keeps changing: it
// stretches, tapers and bends as it drifts, and shapes that meet flow into one.
// blobs: x, y, radius, angle, stretch, taper, phase each (lengths in screen heights). cols: the liquid's colour, then one
// per blob. Both are worked out once a frame in Lava.swift.

[[ stitchable ]] half4 lava(float2 position, half4 color, float2 size, constant float *blobs, int nb, constant float *cols, int nc) {
    float2 p = position / size.y;
    float3 liquid = float3(cols[0], cols[1], cols[2]);

    float F = 0.0, W = 0.0;
    float3 wax = float3(0.0), around = float3(0.0);
    float A = 0.0;
    int n = nb / 7;
    for (int i = 0; i < n; i++) {
        constant float *b = blobs + i * 7;
        float r = max(b[2], 0.001);
        float2 d = (p - float2(b[0], b[1])) / r;
        float cs = cos(b[3]), sn = sin(b[3]);
        float2 u = float2(cs * d.x + sn * d.y, cs * d.y - sn * d.x); // along the shape is y
        // its own slow bends: waves about as long as the shape, so it leans and bulges but never breaks into streaks
        float ph = b[6];
        u += 0.27 * float2(sin(u.y * 1.25 + ph), sin(u.x * 1.10 + ph * 1.31 + 2.0));
        u.y /= b[4];
        u.x *= b[4] * (1.0 + b[5] * clamp(u.y, -1.3, 1.3)); // narrower at one end: a drop
        float q = dot(u, u);
        float f = exp(1.05 * (1.0 - q)) * smoothstep(0.0, 0.03, r);
        F += f;
        float w = r * r * exp(-0.85 * q) + 1e-6; // colours bleed into each other over a wide band
        W += w;
        int o = 3 + i * 3;
        float3 col = float3(cols[o], cols[o + 1], cols[o + 2]);
        wax += w * col;
        // the liquid has no colour of its own to speak of: every place takes on the colours of the shapes round it, over about
        // a third of the screen, so the whole background shifts from one to the next (one flat colour made the shapes look
        // like splotches on it)
        float2 far = p - float2(b[0], b[1]);
        float a = (0.05 + r) * exp(-dot(far, far) * 11.0) + 1e-5;
        A += a;
        around += a * col;
    }
    wax /= W;
    around /= A;
    liquid = mix(liquid, around * 0.74, 0.80) * (0.92 + 0.16 * p.y); // a little lighter towards the lamp below

    float body = smoothstep(0.05, 2.25, F);         // a wide, soft edge: a shape, but no outline
    float core = smoothstep(1.4, 4.2, F);           // a little brighter towards the middle
    float3 c = mix(liquid, wax * (0.90 + 0.22 * core), body);

    // a pale spot is held down so light lyrics stand out
    float L = dot(c, float3(0.299, 0.587, 0.114));
    c /= 1.0 + max(L - 0.44, 0.0) * 2.2;
    return half4(half3(c), 1.0h);
}
```
