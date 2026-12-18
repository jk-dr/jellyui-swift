# Prompt: a notifications feed in the Monarth (JellyUI) server plugin

The Monarth apps now have a notifications bell at the top right of every page. Admins already get three kinds of
notification from endpoints that exist today:

- requests waiting for approval (`GET /JellyUI/Requests`, answered with `POST /JellyUI/Requests/{id}/approve|decline`)
- titles newly added to the library (Jellyfin's own `/Items` sorted by `DateCreated`)
- the server's jobs (Jellyfin's `/ScheduledTasks`)

What is missing is a feed for **each user about their own requests**: approved, declined, and ready to watch.
Please add one endpoint to the plugin.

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

## Already in the app

`ios/JellyUI/Notifications.swift` already calls this endpoint and shows what it returns (`kind` picks the icon: green
tick for approved, red cross for declined, sparkles for available). Until it exists the call fails quietly and users
just see no request notifications.
