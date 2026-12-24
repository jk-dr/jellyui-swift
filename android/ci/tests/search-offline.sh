#!/usr/bin/env bash
# Search with the server gone: only what is on the phone (a downloaded film).
. "$(dirname "$0")/../lib.sh"
fresh
launch movie
sleep 6
tap_text Download
wait_log '\[download\].*done' 90
server_set '{"down": true}'
launch search
sleep 12
shot empty
tap 540 300
sleep 1
typed "clock"
sleep 2
shot saved-only
assert_no_crash
