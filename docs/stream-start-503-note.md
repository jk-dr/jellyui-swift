# For the server: the stream start answers 503 first, not audio (iPhone app, 2026-12-19)

STREAM-START-API.md says a song that isn't downloaded yet gets audio as soon as the first 64 KB are in. On the live server, the **first** request for a cold YouTube song gets this instead:

```
GET /Audio/{id}/stream?static=true      (Range: bytes=0-200, or bytes=0-1 as AVPlayer sends)
-> 503, Retry-After: 1, no body, after about 2.4-3.4 s
```

The next request, 1 s later, gets `206 audio/mp4` in about 0.1 s. Tested on three fresh Tame Impala search results. `/YtSearch/Progress` read "Saving the song", 5.4% right after the 503.

- **Why it matters:** AVPlayer doesn't retry a 503. It fails the item, so on the iPhone a cold song took about 7 s (fail, then the app's fallback load).
- **What the app does now:** before it hands an online song to the player, it sends `Range: bytes=0-1` every 0.5 s until it gets a 200/206 (30 s at most), then plays. The start should be about 3 s.
- **What would be better:** hold the first request until the first bytes are in, as the document describes, instead of 503. The app's workaround stays harmless either way.

**`prefetch=1`:** a request with `prefetch=1` for a cold song also got 503, and a second try 0.3 s later got 503 again. So the app no longer pre-loads the next song when it's an online song that isn't downloaded. It's loaded when it becomes the current song, with a short gap. If the server pre-downloaded the next queued online song when it sees `prefetch=1` (without filing it), the app could go back to gapless for those.
