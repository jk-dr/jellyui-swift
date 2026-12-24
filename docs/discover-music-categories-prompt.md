# Music discovery: what the app still needs from the server

The iPhone app now has a separate **Discover › Music** page (apart from the library). Today it builds every row itself from the single list `GET /Monarth/Discover/Music` returns, about 130 songs:

- For You: the first 20, in the server's order
- Sounds Like Your Favourites: `sound` > 0.3, best first
- Because You Play {artist}: grouped by `because.artist`, in `seeds` order, for artists with 3 or more songs, at most 6 rows
- New Artists: `kind: "new-artist"`
- More From Artists You Play: `kind: "more-from"`

That's enough for a first page, but the same 130 songs appear across every row, so the page feels thin and repetitive. It also can't have the usual categories of a music app. What's missing, most useful first:

1. **Sections from the server.** `GET /Monarth/Discover/Music/Sections` should return
   `{ "sections": [ { "id", "title", "kind", "total", "items": [ ...same song shape... ] } ] }`.
   - Each section should page on its own: `GET /Monarth/Discover/Music/Sections/{id}?offset=&limit=`.
   - The server then chooses the categories and their order, and the web and the app show the same thing.
   - Each section needs its own pool of songs, rather than one list of 130 cut into slices, so the rows don't all repeat each other.
2. **Genre and mood.** Add `genres: [String]` to each song (Deezer has the album's genre), and optionally a mood or energy value. Then the server can make rows such as "Hip-Hop for You", "Electronic for You" and "Chill".
3. **New releases.** Add `released: "YYYY-MM-DD"` to each song. Add a "New Releases" section: songs or singles from the last 4–8 weeks by artists the person plays, newest first.
4. **Artists to try.** Return artists, not only songs: `{ "artist", "picture", "because", "topSongs": [song…] }`. Deezer gives artist pictures and related artists. The app would show a row of round artist tiles; tapping one shows their top songs to play.
5. **Albums and EPs.** Whole releases the server lacks by artists the person plays (cover, year, track list as songs), for a "Full Albums" row.
6. **Charts or trending, not based on history.** A "Popular Now" section from Deezer's charts (by country if possible). This also gives a person with no listening history (`total: 0`) something to see, instead of an empty page.
7. **More songs per person.** About 130 songs in total is too few once they're split into 8–10 rows. 300 or more would let each row hold 20 different songs.

Everything else can stay as it is: the song shape, `status`/`pending`/`retryAfter`, `preview`, `reason`, `because`, `sound`, Dismiss, and the first play fetching the song. The app keeps its own rows as a fallback when `/Sections` isn't there.
