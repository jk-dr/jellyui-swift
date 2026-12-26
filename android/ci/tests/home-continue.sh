#!/usr/bin/env bash
# Continue watching: the sideways cards, a pull that refreshes, and a library opened from its tile.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../screen.sh"
fresh
launch home
wait_request /UserItems/Resume
sleep 8
# pull to refresh, begun on the heading, on a card and on a library: each must work (a phone that stalls may miss one: 3 tries)
for from in 580 800 1400; do
  ok=
  for try in 1 2 3; do
    was=$(requests /UserItems/Resume)
    swipe 540 $from 540 $((from + 850)) 700
    sleep 0.3; [ $try$from != 1580 ] || shot refreshing
    sleep 4
    if [ "$(requests /UserItems/Resume)" -gt "$was" ]; then ok=1; echo "pull from $from: refreshed at try $try"; break; fi
    echo "pull from $from: missed at try $try"
  done
  [ -n "$ok" ] || fail "a pull from $from does not refresh"
done
see "^Continue Watching$"             # over the libraries, seen without scrolling
[ "$(at "^Continue Watching$" | cut -d' ' -f2)" -lt 1000 ] || fail "Continue Watching is too far down"
shot continue
tap_text Music                       # its library, in the Libraries tab
sleep 5
shot after-tile
assert_no_crash
