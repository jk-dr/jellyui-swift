#!/usr/bin/env bash
# A song the server doesn't have yet: its first bytes are waited for, it plays, is filed, and its details are fetched again.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
fresh
a=$(printf 'd5%030d' 1); b=$(printf 'd5%030d' 2)
server_set "{\"fail\": {\"/Audio/$a\": 503}}"         # "downloading, ask again"
launch play -e songs "$a,$b"
wait_request "/Audio/$a/stream"
sleep 4
[ "$(said Playing | wc -l)" -eq 0 ] || fail "it was reported as playing before it could be"
shot fetching
server_set '{"fail": {}}'
wait_said Playing "^$a " 15
wait_request "/YtSearch/Ensure/$a"
wait_said Progress "^$a [1-9][0-9]* on" 30
[ "$(requests "/YtSearch/Ensure/$b")" -eq 0 ] || fail "the next song was filed before it was played"
key MEDIA_NEXT
wait_said Playing "^$b " 20
assert_no_crash
