#!/usr/bin/env bash
# Home from top to bottom, a genre's page (opened from its tile, endless, closed by pulling down) and a service's page.
. "$(dirname "$0")/../lib.sh"
fresh
launch home
wait_request /JellyUI/Home
wait_request /JellyUI/Img
sleep 8
shot home
sleep 8                              # the libraries' pictures have changed and drifted
shot home-later
swipe 540 1700 540 700 600
sleep 2
shot home-scrolled
swipe 540 1700 540 700 600; sleep 2       # the genres are the last row: at the very end
tap_text Action
sleep 0.2
shot genre-opening
wait_request /JellyUI/Genre
sleep 3
shot genre
tap_text Shows
sleep 2
shot genre-shows
tap_text All
for _ in $(seq 20); do swipe 540 1900 540 500 250; sleep 0.5; [ "$(requests /JellyUI/More)" = 0 ] || break; done
wait_request /JellyUI/More
sleep 3
shot genre-scrolled
for _ in $(seq 25); do swipe 540 700 540 2000 150; [ -z "$(at_text Movies)" ] || [ -n "$(at_text All)" ] || break; done
sleep 2
shot genre-closed                    # pulled past its top: back on Home
for _ in 1 2 3 4; do [ -z "$(at_text Pinflix)" ] || break; swipe 540 700 540 1900 300; sleep 2; done
tap_text Pinflix
wait_request /JellyUI/Service
sleep 3
shot service
key BACK
sleep 2
shot home-again
assert_no_crash
