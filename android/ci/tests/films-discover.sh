#!/usr/bin/env bash
# Discover films and shows, more of a row on demand, and a title that is not in the library, requested.
. "$(dirname "$0")/../lib.sh"
fresh
launch discover-tv
wait_request /JellyUI/Discover/tv
sleep 5
shot shows
launch discover-movies
wait_request /JellyUI/Discover/movie
sleep 5
shot films
for _ in 1 2 3 4 5 6; do swipe 1000 740 60 740 150; sleep 0.4; done
sleep 2
shot row-further
launch discover-movies
sleep 5
tap 200 740
wait_request /JellyUI/Title/movie
sleep 5
shot title
swipe 540 1800 540 700
sleep 2
shot title-scrolled
launch discover-tv
sleep 5
tap 200 740
wait_request /JellyUI/Title/tv
sleep 5
shot show-title
tap_text Request
wait_request /JellyUI/Request
sleep 1
shot requested
assert_no_crash
