# Prompt: match the web version to the iOS app (Monarth / JellyUI web)

The web app's source is not in this repository (only a minified copy from the server, in the ignored `web-src/`). Paste this
to whoever works on the web app's source. The iOS app (ios/JellyUI) already does all of it and can be used as the reference.

---

Please make these changes to the JellyUI web app:

1. **Full-screen player: shuffle and repeat.** On the full-screen Now Playing screen, add a shuffle button at the far left of
   the transport row (left of Previous, near the screen's left edge) and a repeat button at the far right (right of Next, near
   the right edge). The Previous / Play / Next group stays centred. Shuffle toggles shuffling of the songs still to come.
   Repeat cycles off → all → one; "one" shows the repeat icon with a small 1. When on, the icon is full colour with a small dot
   under it; when off it is faint (about 45% opacity). Use the same colour as the other controls (the colour taken from the
   cover).

2. **Play / pause icon colour.** The big round play/pause button is filled with the control colour; its icon must not be
   black. Use the song's background colour (the colour from the album art that fills the screen behind the controls), so it
   changes with every song.

3. **Search bar text on the left.** In the search bar, the placeholder may stay centred, but once the user types, the text
   is aligned left (the field's `text-align` becomes `left` when it has a value).

4a. **Search is a tab (mobile layout).** Remove the search bar and the dark gradient along the top of every page. Add a
   **Search** tab to the bottom navigation bar (Home, Libraries, Search, Settings, with a magnifier icon). The search page is that
   tab's first page: its search box sits at the top, and a **Cancel** button slides in beside it only while the box is focused or
   has text (Cancel clears and unfocuses). Results open inside the Search tab, with the round back button. Pages at the top of a
   tab move up into the room the bar used to take; pages opened from them keep room for the back button.

4. **Placeholder line held while searching.** The header search bar's line changes every 5 s ("What do you want to watch?",
   "…listen to?", "…read?", …). While the search is open it must not change: the search keeps the line it opened with, and the
   rotation carries on only after the search is closed. (With search as a tab, the rotating line is the search box's own
   placeholder: it changes every 5 s only while the box is empty and not focused.)

5. **Search as a page of carousels.** Replace the list of results with a full page laid out like the Home page:
   - With nothing typed: a **Discover** heading and three tiles in one row: **Movies**, **TV**, **Music** (no Books)
     (coloured gradient tiles with a large faint icon, inset 28 px from the screen edges like the rows' titles and tiles); they
     open the trending Movies / TV pages and the Music library. Under them: a **Recent searches** carousel of the titles, songs and artists the
     user opened from a search (newest first, up to 20, a Clear button and "Remove from recent" on long press), then the
     Trending / Popular rows from `/JellyUI/Home`. No list of recent search words.
   - With text typed: no Discover buttons. First up to 6 **predictions** as plain lines of text (a small magnifier, the name
     with the typed part in pink, a ↖ arrow at the right); tapping one puts it in the box. They are names from the results and
     earlier searches that start with what was typed, then ones that contain it.
   - Then one titled row per kind, each a sideways-scrolling carousel: **Movies**, **TV Shows**, **Music** (songs), then
     Artists, Albums, Playlists. No Books row. Tiles show the name (typed part in pink) and a line under it: posters for
     films/shows, round pictures for artists, square covers for songs, albums and playlists. Tapping a song plays it.
   - **Cloud tile.** Movies, TV Shows and Music each end in one more tile the same size as the row's tiles: a dark tile with a
     dashed outline and a line-drawn cloud with a plus inside it (pink), and no caption. Nothing outside the library is
     searched until it is tapped. A tap shows 4 skeleton tiles in its place, then adds the next **10** titles found outside
     the library to the same row, each with a small cloud badge at its top right, and the cloud tile comes back at the end so
     the user can keep asking. When a page brings nothing new the tile turns grey and says "Nothing more". Typing again starts
     over. Sources: Movies → Seerr films (`/Search/Hints` with `includeItemTypes=Movie`, `startIndex`, keeping items with no
     length); TV → Seerr shows (`/JellyUI/Shows?q=…&page=N`, see discover-split-prompt.md); Music → YouTube / SoundCloud
     through yt-dlp (`/Search/Hints` with `includeItemTypes=Audio`, `startIndex`). Leave out anything already in the row.
     This replaces the old "Search Movie / TV show providers" and "Load song providers" rows.
   - The Discover › Movies / TV pages: until the plugin has `/JellyUI/Discover/{kind}` (see discover-split-prompt.md), take
     `/JellyUI/Home`'s sections and keep only items with `t == "m"` (Movies) or `t == "s"` (TV).

6. **Rounded player icons.** On the full-screen player (and the mini player), redraw play, pause, previous, next, shuffle and
   repeat so they all share one soft, rounded look instead of sharp corners. In a 24 × 24 viewBox:
   - **Play, pause, previous, next:** filled shapes that are also stroked in the same colour with `stroke-width: 2.2;
     stroke-linejoin: round` (that rounds every corner); previous / next also have a bar stroked at `2.4` with round caps.
     - play: `M8.5 5.8v12.4l9.8-6.2z`
     - pause: `M7.5 5.5h2.6v13H7.5zM13.9 5.5h2.6v13h-2.6z`
     - previous: triangle `M17.5 6.8v10.4L9.6 12z`, bar `M6.5 6.5v11`
     - next: triangle `M6.5 6.8v10.4l7.9-5.2z`, bar `M17.5 6.5v11`
   - **Shuffle and repeat:** lines only (`fill: none; stroke-width: 2; stroke-linecap: round; stroke-linejoin: round`).
     - shuffle: `M4 7h2.5c2 0 3.2 1 4.3 2.7l2.4 4.6c1.1 1.7 2.3 2.7 4.3 2.7H19M16 14l3 3-3 3M4 17h2.5c1.5 0 2.5-.6 3.4-1.6M14.1 8.6c.9-1 1.9-1.6 3.4-1.6H19M16 4l3 3-3 3`
     - repeat: `M4 12V9.5A3.5 3.5 0 0 1 7.5 6H19M16 3l3 3-3 3M20 12v2.5a3.5 3.5 0 0 1-3.5 3.5H5M8 21l-3-3 3-3`
     - repeat one: the repeat path plus `M11 10.6l1.4-1V14.4`
   - Don't use a stock icon set for these (it won't match the rest of the app's look).

8. **Band behind the phone's status bar (mobile).** With no header bar at the top any more, put a solid band in the page
   background colour behind the status bar (the height of the top safe area, `env(safe-area-inset-top)`), fading out over
   10 px below it, fixed above the scrolling page and not catching taps, so the time, signal and battery are never covered by
   pictures scrolling under them.

## 9. A fixed MONARTH bar with notifications, on every page

- A bar fixed at the top of every page (under the phone's status-bar band from item 8); pages scroll under it, with a
  10px fade at its bottom edge into the page.
- Left: the wordmark **MONARTH** in Mukta Mahee Bold (Google Fonts, weight 700), 15px, letter-spacing 1.8px, in the
  app's pink (#f8cccc) on a badge of the app's deep red **#6b1f2e** (the Favourites tile's colour), 28px tall, 10px
  side padding, 7px corner radius. On a page you navigated into, a round back button (36px) sits before it.
- Centre, on a library's own page only: the library switcher ("Music ▾", 19px bold), moved up from the page title.
  The page no longer repeats the library's name as a big title.
- Right: a bell (stroke icon, pink) with a red count badge (#e0404a, white 10px bold, "9+" past nine).
- Tapping the bell opens a full-height **Notifications** panel:
  - **Waiting for approval** (admins): each Seerr request as a card: poster, title, "Series · 2021 · Season 1",
    "Requested by …", and Approve (green) / Deny (red) pills. This replaces Home's old "Pending requests" row, which is
    removed.
  - Then, with no heading of its own, the rest, newest first, with a time ("17m", "3h", "4d"):
    - newly added films ("Added to Movies") and episodes grouped per show and day ("20 new episodes · S4E1, S4E3…"),
      with their poster; tapping opens the title.
    - the server's jobs from `/ScheduledTasks`: running, or finished in the last 2 days, with a **server-rack icon**
      (grey when finished, amber while running, red when failed). Not a tick.
    - each user's own request news (approved, declined, ready to watch) from the plugin's `GET /JellyUI/Notifications`
      (see `docs/notifications-prompt.md`).
  - Empty: a bell-slash icon and "You're all caught up".
- The count: requests waiting, plus anything new since the panel was last closed (failed jobs count; routine finished
  jobs do not). Asked for on open and every 60 seconds.

## 10. Genre tiles with pictures

Latest: the plugin now also sends `tint` ("#82171A" or null) on each Home genre and on `/Monarth/Genre/{id}`, taken
on the server from that genre's picture. Over the picture, draw a gradient of the tint from 90% at the bottom-left
corner, through 55%, to 10% at the top-right; the genre name in white. Use the same on the genre page's banner (90% →
50% → 5%). If `tint` is null, fall back to today's genre colour. This replaces the multiply layer described next.

Update: tiles are now 210×112 (row height 112), show only the genre's name (bold, no "80 titles" line, on the tiles or
the genre page's banner), and the picture carries the genre's own colour: today's two-colour gradient laid over it at
55% with `mix-blend-mode: multiply`, then a gradient from the genre colour at 25% at the top to `rgba(0,0,0,.7)` at
the bottom.

Once the plugin sends `backdrop` on each Home genre (see `docs/genre-images-prompt.md`), the Genres row's tiles show it:
the TMDB backdrop (`w300`) fills the 210×84 tile (`object-fit: cover`, 12px corners), with a gradient over it from
`rgba(0,0,0,.15)` at the top to `rgba(0,0,0,.75)` at the bottom, and the genre name and count on top as now. Without a
backdrop, keep today's colour gradient.

The plugin now sends it (live): `GET /Monarth/Home` genres carry `backdrop` (string or null) and `backdrops` (array);
genre ids are name slugs such as `crime`. Use TMDB `w780` for the tiles. `GET /Monarth/Genre/{id}` also has `backdrop`:
show it at the top of the genre page as a banner, full width inside the 28px page inset, 170px tall, 16px corners,
with a gradient from `rgba(0,0,0,.1)` to `rgba(0,0,0,.8)` top to bottom and the genre's name (30px bold, pink) and
"80 titles" over it at the bottom left (16px in). TMDB `w1280` for the banner.

## 11. Search box hint: slide, don't swap

The empty search box's line ("What do you want to watch?", "…listen to?") changes every 5 seconds. The old line slides
up out of the box (22px up, fading out) while the new one slides up from below (from 22px down, fading in), 0.5s,
`cubic-bezier(.22,.61,.36,1)`, clipped to the box. It never changes while the box is focused.

## 12. Search results: sizes and order (latest)

- Result art is drawn at 0.72 of the Home page's tile size (was 0.6); the name under a tile is 12px and the artist/year
  line 10.5px; row titles keep their size. Rows sit close together: 2px above each row title, tile row height = art +
  33px.
- Rows that found something come first, in their usual order (Movies, TV Shows, Music, Artists, Albums, Playlists);
  rows with nothing but the cloud tile follow them (searching "mona lisa" shows Music and Albums above empty Movies and
  TV Shows).
- A downloaded song's blue edge uses the tile's own corner radius (8px; round for artists).
- The cloud tile (search past the library) has a caption line like the tiles beside it: a small server-rack icon and, centred under the tile,
  "External" in the pink accent, the same size as the tile names (14px; names were meant to be 14px too, not 16). Every row, including one with only the cloud tile, keeps the same room for its
  captions, so the gap to the next row title is the same everywhere.
- The Discover › Music tile's background mark is two joined eighth notes (♫), set in from the corner so none of it is cut off.

## 13. Home and artist pages (latest)

- Home no longer shows Trending, Popular Movies or Popular Series (they are on Search now). Remove the settings switch for them too.
- On an artist page the Albums are one row that scrolls sideways (the same tiles and row as Recent Albums on Music), not a grid.
- Opening an album or artist: ask for the item with `/Items?Ids={id}&Fields=…` and do NOT ask for `RecursiveItemCount` (or use `/Users/{uid}/Items/{id}`, which always includes it): counting every song under an album or artist takes this server 3 to 7 seconds.
