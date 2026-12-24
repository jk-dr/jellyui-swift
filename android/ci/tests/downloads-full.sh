#!/usr/bin/env bash
# A film downloaded with the app in the background, then the Downloads page, and again with the server gone.
. "$(dirname "$0")/../lib.sh"
fresh
launch downloads
sleep 5
shot nothing-yet
server_set '{"videoBps": 400000}'
launch movie
sleep 6
tap_text Download
sleep 5
shot film-downloading
key HOME
sleep 4
adb shell cmd statusbar expand-notifications
sleep 2
shot notification
adb shell cmd statusbar collapse
server_set '{"videoBps": 0}'
wait_log '\[download\].*done' 120
launch downloads
sleep 5
shot done
server_set '{"down": true}'
launch downloads
sleep 12
shot offline
launch movies
sleep 12
shot library-offline
assert_no_crash
