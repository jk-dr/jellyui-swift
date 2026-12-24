#!/usr/bin/env bash
# The Music page, from its chips to the last row, a row paged sideways and brought back by a refresh.
. "$(dirname "$0")/../lib.sh"
fresh
launch music
sleep 1
shot opening
wait_request /JellyUI/ShortScores
sleep 6
shot top
swipe 540 1900 540 900 600
sleep 2
shot quick-play
swipe 900 1400 200 1400 200
sleep 2
shot quick-play-next                 # the second column, lined up 28 dp in
swipe 540 1000 540 2000 400
swipe 540 700 540 1900 700
sleep 4
swipe 540 1900 540 900 600
sleep 2
shot quick-play-reset                # refreshed: back at the first column
for n in 1 2 3; do swipe 540 1900 540 700 600; sleep 2; shot "down-$n"; done
swipe 540 600 540 2100 150
swipe 540 600 540 2100 150
swipe 540 600 540 2100 150
swipe 540 600 540 2100 150
swipe 540 600 540 2100 150
swipe 540 600 540 2100 150
sleep 3
tap_text "Shuffle all"
sleep 2
[ "$(requests /Items)" -gt 5 ] || fail "nothing was asked for"
tap_text "Shuffle downloads"
wait_request /YtSearch/MyDownloads
sleep 3
shot shuffled
assert_no_crash
