#!/usr/bin/env bash
# The full screen dragged down: it always closes, or comes back; never stays half way. The library menu under its title.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../screen.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../video.sh"
. "$(dirname "$0")/../full.sh"
fresh
full 5 4 9 3
shot open
adb shell dumpsys window | grep -iE "exclusion" | head -5 || true
for i in 1 2 3 4 5 6 7 8; do                              # let go at different speeds and places
  n=$(count '\[full\] closed')
  swipe 540 150 540 $((900 + i * 120)) $((120 + i * 60))
  wait_more '\[full\] closed' "$n" 8
  sleep 1; [ $((i % 4)) != 0 ] || shot closed-$i
  adb shell am start -n "$PKG/$ACTIVITY" -a app.monarth.android.PLAYER >/dev/null; sleep 3
done
n=$(count '\[full\] closed')
finger DOWN 540 150; for y in 300 500 700 900; do finger MOVE 540 $y; done; finger CANCEL 540 900; sleep 2   # cut short by the system
shot cut-short
[ "$(count '\[full\] closed')" = "$n" ] || fail "a drag cut short closed the screen"
key MEDIA_PAUSE; sleep 1
swipe 540 150 540 1500 250; wait_more '\[full\] closed' "$n" 8
launch music; sleep 8
tap 540 190; sleep 2; shot library-menu
assert_no_crash
