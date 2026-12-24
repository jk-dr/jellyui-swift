#!/usr/bin/env bash
# The quick settings tile: opens the app with nothing to play, pauses, plays, and brings the last queue back in a closed app.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../video.sh"
TILE=$PKG/app.monarth.android.PlayTile
fresh
launch home
wait_request /UserViews
adb shell cmd statusbar add-tile "$TILE"
wait_log '\[tile\] added' 20
adb shell cmd statusbar click-tile "$TILE"
wait_log '\[tile\] opens the app' 15
launch play -e songs "$(songs 1 2)"
wait_said Playing "^$(song 1) " 30
wait_log '\[tile\] .*: Playing' 20
adb shell cmd statusbar expand-settings
sleep 3
shot playing
adb shell cmd statusbar collapse
n=$(count '\[tile\] .*: Paused')
adb shell cmd statusbar click-tile "$TILE"
wait_more '\[tile\] .*: Paused' "$n" 15
key HOME
sleep 2
adb shell am kill "$PKG"                              # closed by Android; a press brings the queue back
sleep 2
n=$(count '\[tile\] .*: Playing')
for _ in 1 2 3; do                                    # (the simulated phone's own status bar may just have crashed: pressed again)
  adb shell cmd statusbar click-tile "$TILE"
  for _ in $(seq 15); do [ "$(count '\[tile\] .*: Playing')" -le "$n" ] || break 2; sleep 1; done
done
wait_more '\[tile\] .*: Playing' "$n" 30
sleep 6
assert_no_crash
if grep -q 'not allowed to play in the background' "$LOG"; then fail "Android did not let the tile start the music"; fi
adb shell cmd statusbar expand-settings
sleep 3
shot again
adb shell cmd statusbar collapse
adb shell cmd statusbar remove-tile "$TILE"
