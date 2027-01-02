#!/usr/bin/env bash
# An artist's Top Songs: placeholders while the server makes the list, the play counts, more as the row is scrolled, a queue that carries on
# down the list, and the library's own songs when the server can't say.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
asked() { curl -fsS "$SERVER/__log" | python3 -c 'import json,sys
d = json.load(sys.stdin); l = d if isinstance(d, list) else d.get("log") or d.get("requests")
print(sum("/TopSongs" in e["path"] and (e.get("query") or {}).get("offset") == sys.argv[1] and e["status"] == 200 for e in l))' "$1"; }
pieces() { for _ in $(seq 70); do [ "$(asked "$1")" -ge "$2" ] && return; sleep 0.5; done; fail "the songs from $1 on were asked for $(asked "$1") times, not $2"; }
fresh
server_set '{"topSec": 9}'
launch artist
sleep 6
shot waiting
pieces 0 1
sleep 2
shot top
[ "$(asked 30)" = 0 ] || fail "more songs were asked for before the row was scrolled"
swipe 540 1700 540 900 600; sleep 1
shot albums
swipe 540 900 540 1900 600; sleep 1
# to the last songs that are here: those after them are on their way, and a queue started now asks for them itself
# (the swipes end on the placeholders after them, and the slow one goes back a column)
server_set '{"latency": 15000}'
for _ in 1 2 3 4 5 6 7; do swipe 900 1750 120 1750 180; sleep 0.7; done
shot end
swipe 90 1750 1000 1750 700; sleep 1
shot last
tap 500 1750
server_set '{"latency": 0}'
pieces 30 2
sleep 2
shot playing
assert_no_crash
adb shell am force-stop "$PKG"; kill "$LOGGER" 2>/dev/null || true
fresh
server_set '{"fail": {"/YtSearch/Artist": 500}}'
launch artist
wait_request /TopSongs
sleep 5
shot instead
assert_no_crash
