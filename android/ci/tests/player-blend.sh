#!/usr/bin/env bash
# The full screen while two songs run into one another: both songs' lyrics, the colours going over; and the bar at the end of the queue.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../full.sh"
joins() { grep -c "mix. joined" "$LOG" || true; }
fresh
launch play -e songs "$(songs 4 9 3)" -e seek 8
wait_said Playing "^$(song 4) "
sleep 1
tap 300 2010; sleep 2
shot before
for _ in $(seq 160); do [ "$(joins)" -ge 1 ] && break; sleep 0.25; done
[ "$(joins)" -ge 1 ] || { grep "mix. " "$LOG" | tail; fail "the join did not come"; }
for i in 1 2 3 4 5 6; do shot "mix-$i"; sleep 0.7; done
wait_said Playing "^$(song 9) " 20
sleep 5
shot after
adb shell am force-stop "$PKG"
# the queue has played to its end: the bar stays there, and play starts the song again
launch play -e songs "$(songs 2)" -e seek 54
wait_said Playing "^$(song 2) "
tap 300 2010
wait_said Stopped "^$(song 2) (59|60) " 40
sleep 2
shot at-the-end
n=$(said Playing | grep -c "^$(song 2) ")
key MEDIA_PLAY; sleep 3
[ "$(said Playing | grep -c "^$(song 2) ")" -gt "$n" ] || { said Playing; fail "play did not start the song again"; }
shot from-the-start
assert_no_crash
# the next song has no lyrics: the cover glides to its large place as the songs go over; then the other way round
for n in 9 4; do
  adb shell am force-stop "$PKG"; kill "$LOGGER" 2>/dev/null || true
  fresh
  server_set "{\"wordless\":[$n]}"
  launch play -e songs "$(songs 4 9 3)" -e seek 8
  wait_said Playing "^$(song 4) "
  sleep 1
  tap 300 2010
  for _ in $(seq 160); do [ "$(joins)" -ge 1 ] && break; sleep 0.25; done
  [ "$(joins)" -ge 1 ] || { grep "mix. " "$LOG" | tail; fail "the join did not come"; }
  for i in 1 2 3 4 5 6; do shot "glide-$n-$i"; sleep 0.4; done
  wait_said Playing "^$(song 9) " 20
  sleep 5
  shot "glide-$n-after"
done
assert_no_crash
# the first song's words stop early and the second one comes in cut up: the bar goes on, the lines wait at the next real one
adb shell am force-stop "$PKG"; kill "$LOGGER" 2>/dev/null || true
fresh
server_set '{"levels":"chops"}'
launch play -e songs "$(songs 4 9 3)" -e seek 8
wait_said Playing "^$(song 4) "
sleep 1
tap 300 2010
for _ in $(seq 160); do [ "$(joins)" -ge 1 ] && break; sleep 0.25; done
[ "$(joins)" -ge 1 ] || { grep "mix. " "$LOG" | tail; fail "the join did not come"; }
for i in 1 2 3 4 5 6 7 8; do shot "chops-$i"; sleep 0.5; done
wait_said Playing "^$(song 9) " 20
assert_no_crash
