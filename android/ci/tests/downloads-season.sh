#!/usr/bin/env bash
# A season downloaded two at a time, one server error and its retry, and a converted film.
. "$(dirname "$0")/../lib.sh"
fresh
server_set '{"videoBps": 150000}'
launch show
wait_request /Episodes
sleep 6
tap_text "Download Season 1"
sleep 4
shot season
launch downloads
sleep 5
shot queue
server_set '{"videoBps": 0}'
for _ in $(seq 90); do [ "$(grep -Ec '\[download\].*done' "$LOG")" -ge 3 ] && break; sleep 1; done
sleep 3
shot saved
swipe 540 1900 540 700
sleep 1
shot saved-scrolled
server_set '{"fail": {"/Videos": 500}}'
launch movie
sleep 6
tap_text Download
wait_log '\[download\].*failed' 30
sleep 1
shot failed
server_set '{"fail": {}}'
tap_text "Download failed, try again"
sleep 6
shot tried-again
assert_no_crash
