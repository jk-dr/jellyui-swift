#!/usr/bin/env bash
# The photo viewer: opening, paging, zoom, favourite, information, sharing, slideshow, pulling it closed, a home video.
. "$(dirname "$0")/../lib.sh"
fresh
launch photos
wait_request /Images/Primary
sleep 6
tap 540 1100
sleep 0.2; shot opening
wait_log 'photos.*at [0-9]+ of'
sleep 3; shot viewer
swipe 900 1200 150 1200 200; sleep 2; shot next
tap_text Favourite; wait_request /FavoriteItems/; sleep 1; shot favourite
tap_text Info; sleep 3; shot info
key BACK; sleep 1
# two taps: in, sharper, moved about, and out
adb shell "input tap 540 1000 & sleep 0.12; input tap 540 1000; wait"; sleep 4; shot zoomed
swipe 700 1300 400 1000 400; sleep 2; shot zoomed-moved
adb shell "input tap 540 1000 & sleep 0.12; input tap 540 1000; wait"; sleep 2; shot zoomed-out
tap 540 1000; sleep 1; shot bare
tap 540 1000; sleep 1
tap_text Share; wait_request /Download; sleep 4; shot share; key BACK; sleep 1
tap_text Slideshow; sleep 1; shot slideshow
n=$(grep -cE 'photos.*at [0-9]+ of' "$LOG"); sleep 8
[ "$(grep -cE 'photos.*at [0-9]+ of' "$LOG")" -gt "$n" ] || fail "the slideshow stands still"
shot slideshow-later
tap 540 1000; sleep 1; tap_text Pause; sleep 1
swipe 540 900 560 1900 250; sleep 0.1; shot pulled; sleep 2; shot closed
# turned sideways
tap 540 1100; sleep 3
adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 4; shot sideways
adb shell settings put system user_rotation 0; sleep 3
key BACK; sleep 2; shot back
tap_text Videos; sleep 4; tap 150 1100; sleep 3; shot video-in-viewer
tap_text Play; sleep 5; shot video-playing
assert_no_crash
