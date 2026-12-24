#!/usr/bin/env bash
# The films and shows libraries, their grid, and a page that grows out of its tile and shrinks back.
. "$(dirname "$0")/../lib.sh"
fresh
launch movies
sleep 6
shot movies
swipe 540 1900 540 500
swipe 540 1900 540 500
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
