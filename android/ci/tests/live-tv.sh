#!/usr/bin/env bash
# Live TV: channels, the guide, a favourite, the filter, and a channel opened.
. "$(dirname "$0")/../lib.sh"
fresh
launch live
wait_request /LiveTv/Channels
sleep 5
shot channels
swipe 540 1900 540 900
sleep 1
tap_text "Add to favourites"
wait_request FavoriteItems
sleep 1
shot favourite
launch live
sleep 5
tap 540 270
sleep 1
typed "night"
sleep 1
shot filtered
key BACK
launch live
sleep 5
swipe 540 1900 540 700
sleep 1
tap 300 1200
sleep 5
shot watching
assert_no_crash
