# For the server: lyrics for a song the moment it starts playing (iPhone app, 2026-12-20)

**Goal:** a song played for the first time (a YouTube/SoundCloud/catalogue result, or a Discover song) should have lyrics on screen within a second or two of starting, like a library song.

**What happens today:**
- Once a song has lyrics, `GET /Monarth/Ttml/{id}` and `GET /Audio/{id}/Lyrics` both answer in about 0.1 s. Measured on two songs filed yesterday and on an old library song.
- For a song that's still being downloaded and filed, both answer "none" (404, or no lines) until the server has filed it and looked its lyrics up. That's tens of seconds into the song or more.
- The app now asks again every 3 s for 90 s while it shows "Loading lyrics", and once more when `/YtSearch/Ensure/{id}` says `saved: true`. So lyrics appear as soon as the server has them. The wait is the server's.

**What would make it near-instant:** the server already knows the title, artist, album and length the moment it starts a download (it's in the search result or the Discover entry). Lyrics are a few KB of text and don't need the audio.

1. **When a stream starts for a song that isn't filed yet,** look up its lyrics at the same time as the download, not after filing. Use LRCLIB (`/api/get?track_name=&artist_name=&album_name=&duration=`) or whichever lyric provider the plugin uses, keyed by the same item id.
2. **Answer `GET /Monarth/Ttml/{id}` with those line-timed lyrics straight away,** using the usual `{version, lines}` with line timings only (version e.g. `"lrc-…"`). Then put the word-timed version up when the aligner has run, with a new version as today. The app already picks up a version change (it re-checks a playing song and gets `.lyricsChanged`).
3. **Same for Discover pre-fetch:** when a song is pre-fetched into the hidden cache, fetch its lyrics too, so an `instant` song has lyrics at once as well.
4. **Optional:** let `GET /Monarth/Ttml/{id}` answer **`202` with `Retry-After`** while a lookup is running, and a real 404 only when no provider has lyrics. Then the app can stop waiting early for songs that have none, instead of after 90 s.

**Don't** hold the request open for long. The app shows "Loading lyrics" and asks again by itself.
