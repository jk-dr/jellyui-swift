#!/usr/bin/env bash
# A stream that is slow, one that is cut, a skip into a part that has not loaded, and a song sent with no length.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"

say "slow"
fresh
server_set '{"audioBps": 5000}'                       # the songs need about 12000
launch play -e songs "$(songs 1 2)"
wait_log "ran dry at" 60
shot slow
server_set '{"audioBps": 0}'
wait_said Progress "^$(song 1) [2-5][0-9] on" 60      # it carries on by itself
assert_no_crash

say "cut"
fresh
server_set '{"cutAudio": 250000, "audioBps": 60000}'
launch play -e songs "$(songs 1 2)"
wait_log "failed at [1-3][0-9] s" 60
server_set '{"cutAudio": 0, "audioBps": 0}'
wait_log "playing $(song 1) at [1-3][0-9] s" 40       # from where it stopped, not from the start
[ "$(said Playing | grep -c "^$(song 1) ")" -eq 1 ] || fail "one play was reported as two"
wait_said Progress "^$(song 1) [2-5][0-9] on" 30
assert_no_crash

say "skip ahead"
fresh
server_set '{"audioBps": 30000}'
launch play -e songs "$(songs 1 2)" -e seek 45
wait_said Progress "^$(song 1) (4[5-9]|5[0-9]) on" 30
[ "$(curl -fsS -G --data-urlencode "path=/Audio/$(song 1)" --data-urlencode "since=$SINCE" "$SERVER/__log" | grep -Eo '"range": "bytes=[1-9][0-9]*-"' | wc -l)" -gt 0 ] || fail "the part skipped to was not asked for"
assert_no_crash

say "no length"
fresh
server_set '{"noLength": true}'
launch play -e songs "$(songs 1 2)"
wait_said Progress "^$(song 1) [1-9][0-9]* on" 40
wait_said Playing "^$(song 2) " 80
assert_no_crash
