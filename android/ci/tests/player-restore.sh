#!/usr/bin/env bash
# The queue, the place in the song and where its next songs come from survive the app being stopped.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
fresh
launch play -e songs "$(songs 1 2)" -e more random
wait_said Progress "^$(song 1) " 30
sleep 7
launch music                                          # stopped, and opened again
sleep 8
[ "$(said Playing | wc -l)" -eq 1 ] || fail "it played by itself when opened again"
shot restored
key MEDIA_PLAY
wait_log "playing $(song 1) at [1-9][0-9]* s" 30
key MEDIA_NEXT
wait_said Playing "^$(song 2) " 15
key MEDIA_NEXT                                        # a song that was added to the queue by itself
for _ in $(seq 20); do [ "$(said Playing | awk '{print $1}' | sort -u | wc -l)" -ge 3 ] && break; sleep 1; done
[ "$(said Playing | awk '{print $1}' | sort -u | wc -l)" -ge 3 ] || fail "nothing after the first two songs"
adb shell am force-stop "$PKG"
sleep 2
adb shell am start -n "$PKG/$ACTIVITY" -e plain 1 >/dev/null
sleep 8
assert_no_crash
