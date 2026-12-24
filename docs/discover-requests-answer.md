# Answer for the server: what the iPhone app requests for songs that aren't playing

Taken from the app's code (`ios/JellyUI/Player.swift`, `SongCache.swift`, `LyricsCore.swift`, `NowPlaying.swift`, `Scores.swift`). `{deviceId}` is the app's device id. `api_key` is the user's token in the query, which the app uses for every audio URL.

**Short version:** two things request audio for songs that aren't playing, and both start the moment the current song starts:
- the gapless preload of the next song
- the automatic phone cache, which downloads the next 2 songs and the previous one in full

From this build on, both carry **`prefetch=1`** in the query (see the end). A real start is always followed by **`POST /Sessions/Playing`**, so that's the reliable signal to file on.

## 1. Requests for the NEXT songs in the queue

| What | Request | Songs ahead | When |
|---|---|---|---|
| Gapless preload | `GET /Audio/{id}/universal?userId={uid}&deviceId={deviceId}&container=mp3,aac,m4a\|aac,m4b\|aac,mp4\|aac&transcodingContainer=mp3&transcodingProtocol=http&audioCodec=mp3&maxStreamingBitrate=320000&api_key={token}&prefetch=1` (for an item with no media sources, "virtual": `GET /Audio/{id}/stream?static=true&deviceId={deviceId}&api_key={token}&prefetch=1`) | 1 (the next song) | As soon as the current song is loaded. It's an `AVPlayerItem` inserted into an `AVQueuePlayer`, so AVFoundation opens the connection at once and buffers more as the end nears. It's sent again if the queue changes and the next song is a different one. It's skipped when the next song is already in the phone cache (then it's a local file). |
| Phone cache (automatic, Wi-Fi only by default) | `GET /Audio/{id}/stream?static=true&deviceId={deviceId}&api_key={token}&prefetch=1`, a full download with `URLSession`, at background priority | The next **2** (setting "songs ahead", default 2) **plus the previous 1**, and the current song itself 6 s after it starts | When each song starts (`precache`), at most 2 downloads at a time. On by default, Wi-Fi only by default. |
| Lyrics | `GET /Monarth/Ttml/{id}` (with `If-None-Match` once a version is known). If that's a 404, `GET /Audio/{id}/Lyrics` | The next 2 (phone cache) and the next 1 (the player) | When the current song starts |
| Cover art | `GET /Items/{albumId or id}/Images/Primary?maxHeight=…&quality=…&fillWidth=…&fillHeight=…` at 120, 132, 160, 600 and 700 px | The next 1, and the next 2 once their audio is cached | When the current song starts, or when a cached download finishes |
| Details | none for queued songs (`/Items?Ids=` is used only for the current Discover song, 15 s and 40 s after it starts, and once a launch for kept songs named `ct-…`/`yt-…`/`sc-…`) | none | none |

The app never calls `PlaybackInfo` for songs (it's used only for videos), never calls `/Items/{id}/Download`, and doesn't call `/Users/{user}/Items/{id}` for queued songs.

**Also:** when the app starts with a queue left from last time, it restores the current song paused. That creates its `AVPlayerItem` (`GET /Audio/{id}/universal…`, without `prefetch`, because it is the current song) and preloads the next one (with `prefetch=1`). There's no `/Sessions/Playing` until the person presses play.

## 2. Playback reports

- **`POST /Sessions/Playing`** with `{ "ItemId", "PositionTicks", "IsPaused": false, "CanSeek": true }` is sent for **every song when it starts playing**: a tap, Next or Previous, a song that plays on its own from the queue (gapless included), and repeat. It's not sent when a song is only loaded paused (restore at launch).
- **`POST /Sessions/Playing/Progress`** with the same body every ~10 s while playing, and on pause or resume.
- **`POST /Sessions/Playing/Stopped`** when a song ends or is left (skip, queue replaced, stop, delete).
- **Offline or from the phone cache:** the same calls are made. If there's no connection they fail and are **not retried** (there's no outbox for `/Sessions`). Monarth's own `POST /Monarth/Score` (seconds heard) does have an outbox and is sent when the connection comes back.

## 3. When a song's request fails or is slow

- **Fails** (the item can't play, for example a 404 or an error body): the app retries once with the original file, `GET /Audio/{id}/stream?static=true&deviceId={deviceId}&api_key={token}`. If that fails too, it goes to the next song. After 3 failures in a row it stops, paused. A cached copy that fails is deleted from the phone.
- **Slow** (10–60 s to the first byte): there's no timeout, so the player shows loading and waits. For a preloaded next song this only matters when the current one ends: the queue player then waits for it, so the queue stalls rather than skipping. A failed preload isn't retried until the song becomes the current one.
- A phone-cache download that fails or gets a non-200 reply is dropped silently, with no retry until the next song change.

## 4. PlaybackInfo and universal

Songs are always played from `/Audio/{id}/universal` (or `/stream?static=true` as a fallback or for virtual items) **without** calling PlaybackInfo. PlaybackInfo is used only for videos.

## 5. "Download for offline"

There's no explicit button for songs. The only song downloads are the automatic phone cache above (`/Audio/{id}/stream?static=true`, now with `prefetch=1`), so for songs, a download doesn't mean the person wants the song. Explicit offline downloads exist only for films and episodes (`Downloads.swift`, which uses PlaybackInfo and a video stream).

## What the app now does to help (this build)

- Every request that loads a song **before** it plays carries `prefetch=1` in the query: the gapless preload of the next song, and every phone-cache download. The current song's own request never does.
- Suggested server rule: **don't file a song for a request with `prefetch=1`; file it on `POST /Sessions/Playing` with its `ItemId`** (or on a request without `prefetch=1` that's followed by playback). Preloads still work, from the hidden cache or the online stream, so gapless playback isn't affected.
- If you'd rather the app not preload or cache songs that aren't filed yet (those with `inLibrary` not true), say so. The app can skip them, at the cost of a short gap before each Discover song in a queue.
