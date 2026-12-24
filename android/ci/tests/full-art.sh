#!/usr/bin/env bash
# The cover taken between its two places, held half way, let go, and what other swipes there still do.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../full.sh"
fresh
full 10 4 5
shot small
carry 100 200 330 580
shot half-way
finger MOVE 540 950; sleep 1
shot nearly-large
finger UP 540 950; sleep 2
shot large
carry 540 1000 330 620
shot half-way-back
finger UP 330 620; sleep 2
shot after-the-way-back
tap $LYRICS; sleep 2
shot by-button
key MEDIA_NEXT; wait_said Playing "^$(song 5) "; sleep 3
shot song-without-lyrics
carry 540 1000 200 400
shot stuck
finger UP 200 400; sleep 2
shot back-in-place
swipe 560 1100 560 500 250; sleep 2
shot swipe-up-opens-the-queue
swipe 540 700 540 1300 250; sleep 2
shot swipe-down-closes-only-the-queue
assert_no_crash
