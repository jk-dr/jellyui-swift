#!/usr/bin/env bash
# An EPUB: fetched, read, its colours and type, contents, the place kept (here and on the server), and with no connection.
. "$(dirname "$0")/../lib.sh"
fresh
launch books
wait_request /Images/Primary
sleep 8
shot library
tap_text "The Lighthouse Accountant"; sleep 4; shot book
tap_text Read
wait_request /Download
wait_log 'book.*part 1/5 page 1/'
sleep 0.5; shot opened
sleep 3; shot reading
tap 1000 1200; sleep 2; shot second-page
wait_log 'book.*part 1/5'
swipe 900 1200 200 1200 200; sleep 2; shot third-page
swipe 900 1200 700 1210 500; sleep 1; shot let-go # not far enough: it falls back
tap 540 1200; sleep 1; shot bars
tap_text "Contents, bookmarks and highlights"; sleep 1; shot contents
tap_text "What the Tide Brought"
wait_log 'book.*part 3/5 page 1/'; sleep 2; shot chapter
tap 60 1200; wait_log 'book.*part 2/5'; sleep 2; shot back-a-part # the last page of the part before
tap 1000 1200; sleep 3; shot forward-a-part
tap 540 1200; sleep 1; tap_text "Reading settings"; sleep 1; shot look
tap_text Sepia; sleep 2; shot sepia
tap_text Sans; sleep 1; for _ in 1 2 3; do tap_text "Larger text"; done; sleep 2; shot larger-sans
tap_text Paper; sleep 2; key BACK; sleep 1; shot paper
# press and hold picks out words
hold 400 1000 900; sleep 1; shot words
tap 540 1500; sleep 1
wait_request /UserData 20
key BACK; sleep 1; key BACK; sleep 2; shot closed
curl -fsS "$SERVER/__log?path=/UserData" | python3 -c '
import json, sys
t = [e["body"].get("PlaybackPositionTicks", 0) for e in json.load(sys.stdin) if isinstance(e["body"], dict)]
print("places sent", t); sys.exit(0 if t and 3_000_000 < t[-1] < 7_000_000 else 1)' || fail "the server was not told the place"
assert_no_crash
# opened anew, with no connection: the same place
was=$(grep -oE 'part [0-9]+/5 page [0-9]+/[0-9]+' "$LOG" | tail -1)
server_set '{"down": true}'
n=$(grep -cE 'book.*part ' "$LOG")
launch books; sleep 9; shot offline-library
tap_text "The Lighthouse Accountant"; sleep 8; shot offline-reading   # (its card under Continue reading opens the book itself)
[ "$(grep -cE 'book.*part ' "$LOG")" -gt "$n" ] || fail "it did not open with no connection"
say "was at $was, reopened at $(grep -oE 'part [0-9]+/5 page [0-9]+/[0-9]+' "$LOG" | tail -1)"
assert_no_crash
