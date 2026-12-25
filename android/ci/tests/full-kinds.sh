#!/usr/bin/env bash
# Backing vocals, plain lyrics, a blocked sheet, lyrics that arrive late, a very long title, a song with none.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../full.sh"
fresh
full 8 3
for n in 1 2 3; do shot backing-$n; sleep 1; done
full 5 6
shot unsynced
swipe 400 1500 400 700 400; sleep 1
shot unsynced-scrolled
full 5 7
sleep 2
shot blocked
full 0 8
shot late-loading
sleep 14
shot late-arrived
full 10 12
shot long-title
tap $LYRICS; sleep 2
shot long-title-large
full 5 5
shot no-lyrics
# a song known to have none opens on its cover, and the server isn't asked
[ "$(requests "/Audio/$(song 5)/Lyrics")" = 0 ] || fail "lyrics were asked for a song that has none"
tap $MORE; sleep 1; shot menu    # no Play next, no Shuffle or Repeat; the deletes last
key BACK; sleep 1
curl -fsS -X POST -d "{\"type\":\"lyricsReady\",\"id\":\"$(song 5)\",\"hasLyrics\":true}" "$SERVER/__push"; echo
wait_request "/Audio/$(song 5)/Lyrics" 10   # word that it has them now
sleep 2; shot told-of-lyrics
assert_no_crash
