#!/usr/bin/env bash
# The app as people get it (made smaller, without the tests' own doors): signed in by hand, then a song, a film, a book, search and settings.
export PKG=app.monarth.android
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../screen.sh"
adb install -r -g "${RELEASE_APK:?}" >/dev/null || fail "it does not install"
fresh
start() { adb shell am start -W -n "$PKG/$ACTIVITY" >>"$OUT/launch.txt" 2>&1; sleep "${1:-10}"; }
start
see "Enter the address" 30
tap_like "192.168"; sleep 2
# (a busy keyboard can drop letters: typed again until it is all there)
for _ in 1 2 3; do
  typed "10.0.2.2:8770"; sleep 2; [ -z "$(at "10.0.2.2:8770")" ] || break
  key MOVE_END; adb shell "input keyevent $(printf 'DEL %.0s' $(seq 20))"; sleep 1
done
key ENTER
see "Username" 30
tap_text "Username"; sleep 2; typed "demo"; sleep 1
keyboard_away
tap_text "Password"; sleep 2; typed "demo"; sleep 1; key ENTER
wait_request /Users/AuthenticateByName
wait_request /JellyUI/Home
sleep 12; shot home
assert_no_crash

tap_text Music; sleep 12; shot music
tap_text "Shuffle all"
wait_request /Sessions/Playing 60
sleep 5; shot playing
[ "$(adb shell dumpsys media_session | grep -c "state=PLAYING")" -gt 0 ] || fail "no song is playing"
swipe 300 2010 300 900 400; sleep 10; shot full-screen     # the bar, up: the full screen player
key BACK; sleep 4; key MEDIA_PAUSE; sleep 2
assert_no_crash

adb shell am force-stop "$PKG"; sleep 1; start 14           # still signed in, the song still there
shot again
tap_text Movies; sleep 12; shot movies
tap_like "The Lantern Tide"; sleep 8; shot film
tap_like Resume                                              # (seen in part)
wait_request /MediaSegments 60
sleep 12; shot film-playing
key BACK; sleep 4; key BACK; sleep 4
assert_no_crash

adb shell am force-stop "$PKG"; sleep 1; start 14
sleep 4; swipe 540 1500 540 600 400; sleep 3                          # (well clear of the playback bar)
tap_text Books; sleep 10
[ -n "$(at "The Lighthouse Acc|Pocket Guide|Notes on")" ] || { swipe 540 1500 540 900 600; sleep 3; tap_text Books; sleep 10; }
shot books
tap_like "The Lighthouse Acc|Pocket Guide|Notes on"; sleep 6; tap_like "Read|Continue"; sleep 14; shot book
assert_no_crash

adb shell am force-stop "$PKG"; sleep 1; start 14
tap_text Search; sleep 5; tap 540 300; sleep 3; typed "winter"; wait_request /JellyUI/Find 60; sleep 5; shot search
key BACK; sleep 2; key BACK; sleep 2
start 6; tap_text Settings; sleep 5; shot settings
assert_no_crash
