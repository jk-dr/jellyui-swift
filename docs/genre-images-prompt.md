# Prompt: pictures for the genre tiles (Monarth / JellyUI server plugin)

The Home page's **Genres** row (web and iOS) draws each genre as a plain colour gradient. Seerr shows a picture for
every genre on its own Discover page, and we want the same pictures on our tiles. Please check whether this is
possible and easy through Seerr's API, and if so add it to the plugin.

## Where Seerr's pictures come from (please confirm on our Seerr version)

Seerr (Overseerr / Jellyseerr) has a "genre slider" endpoint that its own Discover page uses for these cards:

- `GET /api/v1/discover/genreslider/movie`
- `GET /api/v1/discover/genreslider/tv`

Each returns a list of genres, each with `id` (the TMDB genre id), `name`, and `backdrops`: a list of TMDB backdrop
paths (`/abc123.jpg`) from popular titles in that genre. Seerr builds its card from the first backdrop.

Questions to answer first:

1. Do these two endpoints exist and answer on our Seerr, with the API key the plugin already uses?
2. Do the genre ids match the ids the plugin already sends in `/JellyUI/Home`'s `genres` (TMDB genre ids)? If the
   plugin's genres are Jellyfin's genre names instead, match by name (case-insensitive), and note any that don't match
   (TMDB's "Science Fiction" vs Jellyfin's "Sci-Fi" and so on).
3. Roughly how long do they take? (They should be cached, see below.)

## What to add

In `GET /JellyUI/Home`, add one field to each entry of `genres`:

```json
{ "id": "878", "name": "Science Fiction", "count": 80, "backdrop": "/5Eom4WkH9Y6bE7wqIGkfjDvRbeJ.jpg" }
```

- `backdrop`: a TMDB backdrop path, the first of Seerr's `backdrops` for that genre (movie list first, then tv for
  genres that only exist there). Null when Seerr has none.
- Optionally also send the whole list as `backdrops` (the apps use the first one; a later version may rotate them).
- Cache the genre-slider answers for 24 hours (they change slowly); don't make Home wait on Seerr if the cache is
  empty: send `backdrop: null` and fill the cache in the background.
- If Seerr isn't set up or the endpoints fail, leave `backdrop` out or null. Nothing else changes.

The same field would be welcome on the genre page (`/JellyUI/Genre/{id}`) as a header picture, but Home is the
priority.

## Already in the apps

- iOS: `HomeGenre` already reads `backdrop` (or the first of `backdrops`). When it's there, the tile shows that picture
  (TMDB `w300`), darkened towards the bottom so the genre's name stays readable; without it, the colour gradient stays.
- Web: same design to build: the backdrop fills the 210×84 tile with `object-fit: cover`, a gradient from 15% to 75%
  black top to bottom over it, the name and count on top as now.

Please report back what you found for questions 1 to 3, even if the answer is that it's not possible.
