# Prompt: split Discover into Movies and TV (JellyUI plugin)

Paste this to whoever (or whichever AI session) works on the JellyUI server plugin.

---

The JellyUI plugin's `GET /JellyUI/Home` returns `sections: [{ title, items: [{ t, id, title, year, poster, backdrop }] }]`,
where `t` is `"m"` (film) or `"s"` (show). Today each section (Trending, Popular, …) mixes films and shows, and the apps
filter them on the phone. The new Discover screens (Search › Discover › Movies / TV) need each kind on its own, with
enough titles to fill several rows.

Please add an endpoint, keeping `/JellyUI/Home` exactly as it is so older apps keep working:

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

The iOS app's `DiscoverScreen` (ios/JellyUI/SearchLive.swift) currently filters `/JellyUI/Home`; once this endpoint exists it
should call `/JellyUI/Discover/movie` or `/JellyUI/Discover/tv` instead and show each section as a row.

## Also: page the show search (`/JellyUI/Shows`)

The apps' search ends its TV Shows row in a cloud tile; each tap asks for the next page of shows Seerr finds and shows 10 more.
Today `/JellyUI/Shows?q=` returns one fixed list, so later taps find nothing new.

- Accept `page=N` (1-based, default 1) on `GET /JellyUI/Shows?q=…` and pass it to Seerr's `/search?query=…&page=N`, keeping only
  `mediaType == "tv"`. Seerr pages hold 20 mixed results, so keep fetching Seerr pages until at least 10 shows are collected or
  Seerr has no more pages; remember per query where Seerr's paging got to, so page 2 continues from there with no repeats.
- Answer in the same shape as now (`{ "items": [ … ] }`), plus `"page": N, "more": true|false` (`false` once Seerr runs out).
- Leave out shows already in the Jellyfin library (the apps show those in the same row already).
- Cache each query and page for 10 minutes.

The iOS app already sends `page` (ios/JellyUI/SearchLive.swift, `fetchShows`), so it works as soon as the plugin does.
