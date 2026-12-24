#!/usr/bin/env bash
# Home and Music with the server gone: what was saved shows at once, what can't be used is grey, and all comes back.
. "$(dirname "$0")/../lib.sh"
fresh
launch home
wait_request /JellyUI/Home
sleep 10
launch music
wait_request /JellyUI/Mixes
sleep 6
server_set '{"down": true}'
launch home
sleep 2
shot home-at-once
sleep 8
shot home-offline
launch music
sleep 10
shot music-offline
launch album
sleep 6
shot album-offline
server_set '{"down": false}'
sleep 12
shot album-back
launch home
sleep 6
shot home-back
assert_no_crash
