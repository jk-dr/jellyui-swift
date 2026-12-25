#!/usr/bin/env bash
# The keyboard, up for the search box, goes away when the full player opens, and stays away after it.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../screen.sh"
up() { [ "$(adb shell dumpsys input_method | grep -c 'mInputShown=true')" -gt 0 ]; }
fresh
launch mini
sleep 8
tap_text Search; sleep 2
tap 540 300
for _ in 1 2 3 4 5 6 7 8; do up && break; sleep 1; done
up || fail "no keyboard for the search box"
shot typing
adb shell am start -n "$PKG/$ACTIVITY" -a app.monarth.android.PLAYER >/dev/null
sleep 4
shot full
! up || fail "the keyboard stayed over the full player"
key BACK; sleep 3
shot back
! up || fail "the keyboard came back with the page"
assert_no_crash
