# For the server: a live connection that tells the app the moment lyrics are ready (iPhone app, 2026-12-20)

**Goal:** the lyrics of a song played for the first time appear the instant the server has them, with no asking every few seconds. The app holds one WebSocket open to the server while it's in use, and the server sends a short message when something the app is waiting for is done.

The app side is **already built** against the spec below. Until the endpoint exists (today the path lands on Jellyfin's own socket, see below), the app notices, stops trying until it's next opened, and keeps its current fallback: asking for lyrics every 3 s, and `POST /YtSearch/Ensure/{id}` every 2 s.

## Endpoint

`GET /Monarth/Live` as a **WebSocket upgrade** (`wss://` on the public address, `ws://` on plain http).

- **Auth:** the user's Jellyfin token as `api_key=` in the query (the app also sends the usual `Authorization: MediaBrowser … Token="…"` header). Reject with 401 if it's missing or wrong.
- **Query:** `deviceId={the app's device id}`, for logs only.
- One connection per open app. The app reconnects after a drop: after 2 s, then 4, 8 … up to 60 s.
- **Keep-alive:** the app sends a WebSocket **ping** every 25 s. Answer with the normal pong (ASP.NET does this by itself). Close connections that are silent for 90 s.

**Watch out: Jellyfin takes every WebSocket path.** Today `wss://…/Monarth/Live` (or any made-up path, such as `/Monarth/NoSuchThing`) already returns `101` and is Jellyfin's own socket: it sends `{"MessageType":"ForceKeepAlive","Data":60}`. Jellyfin's WebSocket middleware catches all upgrade requests before routing. So the plugin has to claim `/Monarth/Live` **ahead of** that middleware (for example an `IStartupFilter` registered from the plugin's `IPluginServiceRegistrator` that maps the path first). Otherwise use another route the middleware leaves alone.

**First message: `{"type":"hello","v":1}`.** Send it as soon as the socket opens. The app only treats the connection as Monarth's after this. If it sees Jellyfin's `ForceKeepAlive` first, it closes the socket and keeps polling until it's next opened, which is what happens today.

**Why not Jellyfin's own `/socket`:** its message types are a fixed enum (`SessionMessageType`), so a plugin can't add "lyrics ready" cleanly. A small endpoint of the plugin's own is simpler and can carry more later. If you'd rather use `/socket` anyway, tell me the exact message shape and I'll switch the app.

## Messages: server to app

Text frames, one JSON object each. Item ids are **32 lowercase hex characters, no dashes**. The app ignores types it doesn't know, so you can add more later.

```json
{ "type": "lyricsReady",   "id": "193cc4eb8535c9edca522113ff0fd465", "version": "lrc-…" }
{ "type": "lyricsChanged", "id": "193cc4eb8535c9edca522113ff0fd465", "version": "w-…" }
{ "type": "songSaved",     "id": "193cc4eb8535c9edca522113ff0fd465" }
```

| Type | Send it when | What the app does |
|---|---|---|
| `lyricsReady` | A song that had **no** lyrics now has some (line-timed or word-timed), so `GET /Monarth/Ttml/{id}` or `/Audio/{id}/Lyrics` would now return them. | If that song is playing, fetches and shows its lyrics at once. |
| `lyricsChanged` | A song's lyric **version** changed (re-timed by the aligner, edited, line-timed to word-timed). | Fetches the new version if the song is on screen (a 304 if it already has it). |
| `songSaved` | An online song (YouTube, SoundCloud, catalogue, or a Discover song) has been filed into the library: the moment `/YtSearch/Ensure/{id}` would first say `saved: true`. | Stops polling Ensure, re-fetches the item (name, picture, album), and seeks on the library copy (`&lib=1`) from then on. |

**Who gets them:** send each message to **every live connection of the user who played or requested the song**. Sending lyric messages to all of that user's connections is fine. They're tiny, and the app ignores songs it isn't showing.

## The part that makes it fast (from `lyrics-new-songs-prompt.md`)

The live message removes the last 0–3 s. The big wait is that lyrics are only looked up **after** the song is downloaded and filed. Please also:

1. Look up lyrics (LRCLIB or the plugin's provider, from title, artist, album and length) **as soon as a stream starts** for an unfiled song, and when a Discover song is pre-fetched.
2. Serve those line-timed lyrics from `GET /Monarth/Ttml/{id}` right away, then send **`lyricsReady`**.
3. When the aligner later produces word timings, serve the new version and send **`lyricsChanged`**.

## Later (optional)

The same connection can replace other polling:
- `{"type":"notification"}` when the bell's list changes (new request, download done, server job), instead of the app re-asking `/JellyUI/Notifications`.
- `{"type":"discoverReady","keys":[…]}` when pre-fetched Discover songs turn `instant`.

The app will pick these up when you say they're live.
