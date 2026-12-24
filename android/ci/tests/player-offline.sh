#!/usr/bin/env bash
# The server goes away mid-song: the song and the saved next one play on, and what was played is reported once it is back.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
fresh
launch play -e songs "$(songs 1 13 200 201)"
wait_said Playing "^$(song 1) "
wait_log "\[tee\] saved $(song 1)" 30
sleep 20                                              # the next song is fetched ahead
server_set '{"down": true}'
shot offline
wait_log "playing $(song 13) at 0 s" 80
sleep 15
server_set '{"down": false}'
wait_said Stopped "^$(song 13) .* late" 60
assert_no_crash
