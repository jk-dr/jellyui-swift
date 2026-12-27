#!/usr/bin/env bash
# A genre mix: its strip of drifting covers, and its songs.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../screen.sh"
fresh
launch music
wait_request /JellyUI/Mixes
sleep 6
scroll_to "Ambient mix"
shot mixes
tap_text "Ambient mix"
wait_request /JellyUI/GenreMix
sleep 3
shot mix
sleep 4
shot mix-later                       # the covers have moved
key BACK
sleep 2
shot back-in-place
hold $(at "Ambient mix") 900; sleep 3   # held: the same menu as a playlist's (the mix's own page never stands still, so its button can't be read)
shot held
see "Add to queue"
n=$(said Playing | grep -c . || true)
tap_text "Shuffle"
for _ in $(seq 20); do [ "$(said Playing | grep -c . || true)" -gt "$n" ] && break; sleep 1; done
[ "$(said Playing | grep -c . || true)" -gt "$n" ] || fail "Shuffle on a mix played nothing"
shot shuffled
assert_no_crash
