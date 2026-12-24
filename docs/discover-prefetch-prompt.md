# Discover › Music: make suggested songs start instantly

**Goal:** tapping a song on the Discover page should start playback straight away, like a library song. Today the first play waits 10–60 s while the server finds the song on YouTube or SoundCloud and downloads it. The server should do that work ahead of time for the songs a person is likely to tap, keep them in a hidden cache (not the library), and throw them away when they're no longer suggested.

## What to pre-fetch

- **When a person's list is built or rebuilt:** the songs they see first.
  - The first 10 of each song row in `/Sections`: For You, New Releases, Because You Play…, the genre rows, Popular Now, and so on.
  - The 5 `topSongs` of each Artists to Try tile.
  - Most important first: For You and New Releases, then the rest in section order.
- **When the app asks for more** (`/Sections/{id}?offset=…`, `/Artist/{deezerId}`, `/Album/{deezerId}`), pre-fetch the songs in that reply too. An artist or album page means the person is about to tap one.
- **When a song starts playing from a Discover row**, pre-fetch the next 3 songs of the same row. The app queues the row's songs after the one tapped.
- Limit how many downloads run at once so playback and the lyric/sound GPU jobs aren't starved. Songs in the hidden cache should not show up in Jellyfin libraries, search, or Recently Added.

Whole songs are fine. They're a few MB each, and a whole file means seeking and gapless playback work with no special cases. If you'd rather cache only the first 20–30 s and fetch the rest during playback, that works too, as long as playback never stalls at the seam.

## What happens on play

- `GET /Audio/{id}/universal` (and `PlaybackInfo`) for a cached song streams from the cache immediately: no YouTube or SoundCloud lookup, no wait.
- At that point the server files the song into the library as it does now (metadata, art, lyrics timing). The song should keep the **same item id**: the app has it in its queue and in its play history.
- The song drops out of suggestions on the next build, as now. It should not vanish from a list the app already has open.

## Cleaning up ("delete once it passes")

Remove a cached song that hasn't been played when:
- the list is rebuilt and the song is no longer in it (every 6 hours, or `refresh=true`)
- it is dismissed (`/Dismiss` with its key, or `artist:{id}` / `album:{id}` for its artist's or album's songs)
- it is older than 48 hours, whatever else

Also put a size cap on the whole cache (say 5 GB, a setting) and remove the oldest songs first when it's full. Songs that were played are in the library by then, so they aren't affected.

## What the app needs in the API

1. **A per-song readiness field** on every song in `/Discover/Music`, `/Sections`, `/Sections/{id}`, `/Artist/{id}` and `/Album/{id}`:
   - `"ready": "instant"`: cached, so a tap plays at once
   - `"ready": "fetching"`: being pre-fetched now
   - `"ready": "online"`: not cached, so the first play has the usual wait

   `status` stays as it is (`ok` / `pending` / `unresolved` / `notfound`), so `id` still means "playable". The app uses `ready` only to decide whether to show the "Finding it online…" note, and possibly a small mark on instant songs.
2. **Keep `retryAfter` working:** while songs on the page are `fetching`, send a `retryAfter` so the app re-asks and sees them turn `instant`.
3. **Optional hint from the app:** `POST /Monarth/Discover/Music/Warm` with `{ "keys": ["…", "…"] }` for the songs currently on screen, to move them to the front of the pre-fetch queue. It answers 204. The app would send it, throttled, as rows scroll into view. It's not needed if the rules above already cover what's on screen.
4. **A summary block** for debugging, like `soundRerank`: `"prefetch": { "cached": 84, "fetching": 6, "queued": 40, "bytes": 512000000 }`.

## Not wanted

- Don't put pre-fetched songs into the library before they're played. That would fill the library with songs nobody chose, and they'd drop out of the suggestions.
- Don't change ids between the cached copy and the library copy.
