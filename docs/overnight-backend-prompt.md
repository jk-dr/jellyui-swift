# Monarth server: what the iPhone app needs (2026-12-21)

The app has had a big round of page changes. These are the server pieces it now relies on or would use. Each item says what the app does today without it, so nothing breaks if you do them in any order.

## 1. Request answer: was it approved on its own?

`POST /JellyUI/Request` (body `{"type": "tv"|"movie", "tmdb": 123}`)

After a request the app shows one of two messages, each with a haptic:
- "Series will begin downloading" (or "Movie will begin downloading"), with a tick
- "An Administrator will need to manually approve your request", with an hourglass

Please answer with JSON that says which one applies:

```json
{ "approved": true, "status": 2 }
```

- `approved`: true when Seerr approved it straight away (the user has auto-approve, or is an admin).
- `status`: Seerr's request status (1 pending, 2 approved). Optional if `approved` is sent.

The app reads `approved` first, then `autoApproved`, then `status == 2`, then `request.status == 2`. Today it gets no JSON it understands, so everyone except admins sees the "Administrator" message.

The app no longer asks which seasons to request. A TV request is the whole series, as before.

## 2. Director and creator

The app now shows one line under the tags, `Director: …` for films and `Created by: …` for shows. The director is no longer in the cast row.

- Library items: the app uses Jellyfin `People` of type `Director` or `Creator`. Many shows have no `Creator` entries, so their line is missing. Could the plugin fill `Creator` for series from TMDB `created_by` when it refreshes metadata, or return it on a plugin endpoint?
- Seerr titles (`GET /JellyUI/Title/{kind}/{tmdb}`): `director` is used for both kinds. For TV, please put TMDB `created_by` names (comma separated) in `director`, or add a `creators` field.

## 3. Songs fetched ahead must not be filed into the library

When the next song in the queue isn't on the server yet (a Discover or YouTube/SoundCloud song), the app now asks for it ahead of time only so playback has no gap. It sends:

```
GET /Audio/{id}/stream?static=true&deviceId=…&prefetch=1
```

The player only buffers about the first 10 seconds of that request. Please:

- treat `prefetch=1` as "might be played", not "is being played": don't file the song into the library, don't add it to "Recently downloaded" or `/YtSearch/MyDownloads`, and don't count it as a play;
- serve the start of the file as fast as possible (the first ~10 s is all that is needed), and keep the copy in the temporary cache only;
- file it as usual once the app sends `POST /Sessions/Playing` for that item. That is the moment the person really starts it.

Today these songs show up in Recently downloaded even when they were never played.

## 4. Continue Watching: episode pictures

The cards now show the episode's own still (`/Items/{episodeId}/Images/Primary`) and fall back to the series backdrop. Many episodes downloaded by the on-demand plugin have no Primary image, so they fall back. Please make sure the plugin's episode refresh fetches the TMDB still for each episode as its Primary image.

## 5. Plays made offline

With no connection, the app keeps each finished song's `POST /Sessions/Playing/Stopped` body (ItemId, PositionTicks) and sends them all when the server answers again, maybe hours later. Monarth Score events were already kept and sent later the same way.

- Please accept a late Stopped report with no matching open session. It should still count the play and set last played. Jellyfin does this today, but a Monarth hook that ignores stops without a session would drop them.
- If you'd prefer the real time of the play, the app can add `"PlayedAt": "<ISO time>"` to each queued body. Say if the plugin will read it.

## 6. Later: Share and Watch Party

These buttons are on every film and show page now, but they only say "coming soon". Nothing is needed yet. When you're ready:
- Share: a link that opens the title on the web app (`/item/{id}`), with an optional time.
- Watch Party: a room id that keeps play, pause and seek in step across people. The `/Monarth/Live` socket could carry this.

The Edit button (admins) also says "coming soon". It would need an endpoint to change a title's name, year, overview and pictures.

## 7. Optional: a library's offline-friendly summary

Offline, the app greys out anything not on the phone. It builds its own "You'll Enjoy" row from saved songs and local play counts. Nothing is needed, but `GET /JellyUI/ShortScores` (or similar) could return the top 200 ids rather than 80. The app would then save that ranking and use it offline.
