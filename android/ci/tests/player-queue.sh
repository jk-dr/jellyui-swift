#!/usr/bin/env bash
# Songs play one after another and are reported; next, previous, pause and play from outside the app; it plays on in the background.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
fresh
launch play -e songs "$(songs 13 14 1 2)"
wait_said Playing "^$(song 13) "
wait_said Stopped "^$(song 13) 1[12] " 30            # its end, by itself
wait_said Playing "^$(song 14) 0 " 5
wait_request /Monarth/Score
shot playing
key MEDIA_NEXT
wait_said Playing "^$(song 1) "
wait_said Progress "^$(song 1) [1-9][0-9]* on" 20
key MEDIA_PAUSE
sleep 3
n=$(said Progress | wc -l); sleep 12
[ "$(said Progress | wc -l)" -eq "$n" ] || fail "it played on after pause"
key MEDIA_PLAY
wait_said Progress "^$(song 1) [1-3][0-9] on" 20
key MEDIA_PREVIOUS                                    # far in: back to the start of the same song
sleep 1
key MEDIA_PREVIOUS                                    # at the start: the song before
wait_said Playing "^$(song 14) 0 " 10
for _ in $(seq 10); do [ "$(said Playing | grep -c "^$(song 14) ")" -ge 2 ] && break; sleep 1; done
[ "$(said Playing | grep -c "^$(song 14) ")" -ge 2 ] || fail "previous did not go back"
key MEDIA_NEXT
sleep 2
key HOME
has_notification || fail "no notification while playing"
wait_said Playing "^$(song 2) " 90                    # song 1 played through with the app away
assert_no_crash
