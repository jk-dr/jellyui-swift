#!/usr/bin/env bash
# Lyrics: words filling, syllables, a line tapped, scrolled by hand, paused, and back from another app.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../full.sh"
fresh
full 20 9 4
for n in 1 2 3 4; do shot mid-line-$n; done
shot before-tap
tap 400 1300; sleep 0.3
shot tapped
sleep 2
shot tapped-later
swipe 400 1300 400 700 300; sleep 1
shot by-hand
sleep 6
shot back-at-the-line
key MEDIA_PAUSE; sleep 1
shot paused
key MEDIA_PLAY; sleep 1
key HOME; sleep 8
adb shell am start -n "$PKG/$ACTIVITY" -e plain 1 >/dev/null; sleep 2
shot returned
sleep 4
shot returned-later
key MEDIA_NEXT; wait_said Playing "^$(song 4) "; sleep 5
shot line-timed
! grep -q "no shader" "$LOG" || fail "the lava shader did not compile"
assert_no_crash
