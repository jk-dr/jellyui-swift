#!/usr/bin/env bash
# Continue watching: the sideways cards, a pull that refreshes, and a library opened from its tile.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../screen.sh"
fresh
launch home
wait_request /UserItems/Resume
sleep 8
swipe 540 600 540 1800 700           # pull to refresh
sleep 0.3
shot refreshing
sleep 5
[ "$(requests /UserItems/Resume)" -gt 1 ] || fail "the pull did not refresh"
see "^Continue Watching$"             # under the libraries, seen without scrolling
[ "$(at "^Continue Watching$" | cut -d' ' -f2)" -lt 1700 ] || fail "Continue Watching is too far down"
shot continue
tap_text Music                       # its library, in the Libraries tab
sleep 5
shot after-tile
assert_no_crash
