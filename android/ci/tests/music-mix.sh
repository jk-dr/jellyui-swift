#!/usr/bin/env bash
# A genre mix: its strip of drifting covers, and its songs.
. "$(dirname "$0")/../lib.sh"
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
assert_no_crash
