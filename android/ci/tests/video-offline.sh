#!/usr/bin/env bash
# A film saved on the phone plays with the server gone; a streamed one comes back by itself when the server does.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../video.sh"
fresh
launch "kept-$(film 1)"
wait_log '\[tour\] kept$' 60
server_set '{"down": true}'
wait_log '\[video\] playing' 90
sleep 3; shot saved-film
tap 1200 540; pause; tap_text Subtitles; sleep 1; shot saved-tracks
server_set '{"down": false}'
sleep 2
server_set '{"videoBps": 400000}'
play "play-$(film 5)" 90
server_set '{"down": true}'
pause
n=$(count '\[video\] playing')
key MEDIA_PLAY; wait_more '\[video\] playing' "$n"; seek_bar 2100
n=$(count '\[video\] playing')
sleep 5; shot waiting
wait_log '\[video\] error' 120
sleep 20; shot lost
server_set '{"down": false, "videoBps": 0}'
wait_more '\[video\] playing' "$n" 60
sleep 3; shot found
assert_no_crash
