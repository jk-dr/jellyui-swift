#!/usr/bin/env bash
# Start radio plays the chosen song first; from the song that is playing, that one just plays on.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
fresh
launch music
wait_request /JellyUI/RecentAlbums
sleep 6
scroll_to "Test Signals"
tap_text "Test Signals"
sleep 4
scroll_to "More for Line By Line"
tap_text "More for Line By Line"
sleep 1
tap_text "Start radio"
wait_request /JellyUI/Radio
wait_said Playing "^$(song 4) "
sleep 3; shot playing
tap_text "More for Line By Line"
sleep 1
tap_text "Start radio"
sleep 6
n=$(said Playing | wc -l | tr -d ' ')
[ "$n" = 1 ] || { said Playing; fail "the playing song was started again"; }
key MEDIA_NEXT
sleep 6
said Playing
[ "$(said Playing | grep -vc -- "^$(song 4) ")" = 1 ] || fail "the radio does not follow the song"
assert_no_crash
