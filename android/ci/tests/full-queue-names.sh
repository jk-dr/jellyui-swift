#!/usr/bin/env bash
# The name in the full screen, small beside the cover (lyrics) and large under it (no lyrics): a tap lists the album and artist, and
# each opens its page. The three dots no longer have them.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../full.sh"
fresh
full 5 4 9 3
key MEDIA_PAUSE; sleep 1
tap 350 155; sleep 2
shot small-name
tap_text "Go to album"; sleep 5
shot album
full 5 4 9 3
key MEDIA_PAUSE; sleep 1
tap $LYRICS; sleep 3                                      # the lyrics off: the large cover, its name under it
tap 540 1500; sleep 2
shot large-name
tap_text "Go to artist"; sleep 5
shot artist
full 5 4 9 3
key MEDIA_PAUSE; sleep 1                                 # (the screen can only be read while nothing on it moves)
tap $MORE; sleep 2
shot menu
[ -n "$(at_text "Equaliser")" ] || fail "the three dots' menu can't be read"
[ -z "$(at_text "Go to album")" ] || fail "the three dots still have Go to album"
assert_no_crash
