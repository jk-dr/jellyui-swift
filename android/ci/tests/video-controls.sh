#!/usr/bin/env bash
# A film played as it is: resuming, the hints, the controls, every panel of the bar, scrubbing, the touches on the picture, closing.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../video.sh"
fresh
play "play-$(film 5)"
wait_request /Sessions/Playing
[ "$(requests master.m3u8)" -eq 0 ] || fail "a film the phone can play was converted"
shot hints
tap 1200 540; sleep 4   # the card goes, then the controls by themselves
tap 1200 330; sleep 1
shot controls
sleep 5
shot controls-faded
pause
sleep 1
shot paused-cast
tap_text Speed; sleep 1; shot speed
tap_text 1.5x; sleep 1; shot speed-chosen
tap_text 1x; shut
tap_text Subtitles; sleep 1; shot tracks
tap_text "English - SUBRIP"; sleep 3; shot subtitles
tap_text Subtitles; sleep 1
tap_text "French - AAC - Stereo"; sleep 2
[ "$(requests PlaybackInfo)" -eq 1 ] || fail "changing the sound opened the film again"
tap_text More; sleep 1; shot more
tap_text Cast; sleep 2; shot cast
shut
tap_text More; sleep 1; tap_text Similar; sleep 3; shot similar
shut
tap_text More; sleep 1; tap_text Favourite; wait_request FavoriteItems; sleep 1; shot favourite
shut
adb shell input swipe 600 869 1700 869 5000 & sleep 3; shot scrubbing; wait $!
sleep 1; shot scrubbed
key MEDIA_PLAY; sleep 6
adb shell input swipe 900 400 1500 400 4000 & sleep 2.5; shot slide-scrub; wait $!
sleep 2
adb shell input swipe 400 750 400 300 4000 & sleep 2.5; shot slide-brightness; wait $!
sleep 1
adb shell input swipe 1300 400 1300 400 3000 & sleep 2; shot held-fast; wait $!
sleep 1
adb shell 'input tap 2100 450; input tap 2100 450'; shot double-tap
play "play-$(film 5)"                                         # (that was near its end)
pause
tap_text "Forward 30 seconds"; sleep 1; shot skipped
tap_text Lock; sleep 1; shot locked
sleep 4; tap 1200 500; sleep 1; tap 1200 930; sleep 1; shot unlocked   # (by its place: it hides again after 3 s, sooner than the screen can be read)
tap_text More; sleep 1; tap_text Quality; sleep 1; shot quality
for _ in 1 2 3; do [ -z "$(at_text "1 Mbps")" ] || break; swipe 1600 953 800 953 600; sleep 1; done; tap_text "1 Mbps"
wait_request master.m3u8; sleep 4; shot quality-lower
assert_no_crash
adb shell input swipe 1600 300 1600 950 3000 & sleep 2; shot pulled; wait $!
wait_request /Sessions/Playing/Stopped
sleep 2; shot closed
assert_no_crash
