# New songs: use the real cover, not a video frame

**Problem:** songs the server files from YouTube or SoundCloud keep the video's thumbnail as their picture. Example: the album "Gyaru" by osk has a 720×404 frame as its Primary image. It looks blurry on the player and isn't square. Many recently added songs have the same kind of picture, and it never gets replaced.

**What we need**

1. **When a song is filed**, set its cover from the catalogue, not the video:
   - Discover songs already have one: `artwork` (Deezer, 1000×1000), else `catalogArtwork`.
   - Other YouTube / SoundCloud / catalogue songs: look the release up by artist, title and length on Deezer, then Apple Music. Accept it only when the artist and title match and the length is within 3 seconds.
   - Embed the cover in the file's tags **and** set it as the Primary image of the song and of the album it is filed under. Otherwise a library scan can bring the video frame back.
   - If nothing matches, keep the video frame but crop it to a centred square, from the largest thumbnail available (`maxresdefault`).
2. **Fix the songs already filed.** Go through songs and albums whose Primary image isn't square (width ÷ height over 1.05) or is under 500 px, and replace them the same way. Skip any picture someone set by hand.
3. **Tell the app.** Setting the image must change `ImageTags.Primary` (Jellyfin does this when the image is saved through its own API). The app puts that tag in the picture's address, so a new tag is what makes it load the new cover. If the cover is replaced after the song was filed, send `{"type":"songSaved","id":"<song id>"}` on `/Monarth/Live` again: the app then fetches the song's details.

**Check:** `GET /Items/{id}/Images/Primary` for a song filed today is square and at least 600×600, and so is its album's.
