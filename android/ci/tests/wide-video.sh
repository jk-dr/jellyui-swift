#!/usr/bin/env bash
# A film on a tablet and on a folding phone: it goes on playing when the screen changes, and stands over the fold when half open.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../screen.sh"
. "$(dirname "$0")/../video.sh"
fresh
. "$(dirname "$0")/../wide.sh"
tablet
play "play-$(film 5)"; sleep 5; shot tablet-upright
sideways; shot tablet-sideways
n=$(requests PlaybackInfo); p=$(count '\[video\] playing')
unfolded; shot unfolded
folded; sleep 2; shot folded
[ "$(requests PlaybackInfo)" -eq "$n" ] || fail "the film was opened again when the screen changed"
assert_no_crash
key BACK; sleep 3; shot closed

# half open like a laptop, then like a book (as the emulator does not fold, the app is told it is)
upright; unfolded
launch "play-$(film 5)" -e fold table; sleep 12; shot half-open
pause; sleep 1; shot half-open-paused
tap_text Speed; sleep 1; shot half-open-speed
launch "play-$(film 5)" -e fold book; sleep 12; pause; shot book-paused
launch album -e fold book; sleep 7; shot book-album
sideways; launch settings -e fold book; sleep 7; shot book-settings
assert_no_crash
