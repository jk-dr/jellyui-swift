#!/usr/bin/env bash
# The films and shows libraries, their grid, and a page that grows out of its tile and shrinks back.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../screen.sh"
fresh
launch movies
sleep 6
shot movies
swipe 540 1900 540 700
sleep 2
shot categories
for _ in $(seq 18); do swipe 540 1700 540 400 200; done
sleep 2
shot last-categories
tap_text "Everything A to Z"
sleep 3
see "All Movies"
shot everything
swipe 540 1900 540 900
sleep 2
shot grid
tap 540 1100
sleep 0.3
shot opening
sleep 5
shot opened
key BACK
sleep 1.5
shot same-place
launch shows
sleep 6
shot shows
swipe 540 1900 540 500
sleep 2
shot shows-scrolled
assert_no_crash
