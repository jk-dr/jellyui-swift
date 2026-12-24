#!/usr/bin/env bash
# Leaving the app pops the film out into a small window, coming back brings it back; the button does the same; closing stops it.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../video.sh"
fresh
play "play-$(film 1)"
tap 1200 540; sleep 1
key HOME
wait_log 'pip true' 15
sleep 3; shot small-window
adb shell am start -n "$PKG/$ACTIVITY" -e plain 1 >/dev/null
wait_log 'pip false' 15
sleep 3; shot back
pause
adb shell cmd statusbar expand-settings; sleep 2; shot system-controls; adb shell cmd statusbar collapse; sleep 1
n=$(count 'pip true')
tap_text More; sleep 1; tap_text "Pop out"
wait_more 'pip true' "$n" 15
sleep 2; shot popped-out
adb shell am start -n "$PKG/$ACTIVITY" -e plain 1 >/dev/null
sleep 3
key BACK
wait_request /Sessions/Playing/Stopped 10
sleep 2; shot closed
assert_no_crash
