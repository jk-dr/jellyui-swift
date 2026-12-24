#!/usr/bin/env bash
# The three dots of a long silence, before the first line and in the middle of a song.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../full.sh"
fresh
full 4 1
shot first-dots
sleep 4
shot first-dots-later
sleep 4
shot first-line
full 22 2
shot middle-dots
sleep 4
shot middle-dots-later
sleep 7
shot after-the-dots
assert_no_crash
