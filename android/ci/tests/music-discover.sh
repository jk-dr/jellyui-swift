#!/usr/bin/env bash
# Discover music: the rows, a preview, a dismissed song, an artist and an album the library lacks.
. "$(dirname "$0")/../lib.sh"
fresh
launch discover-music
wait_request /Monarth/Discover/Music/Sections
sleep 5
shot top
hold 250 800 900
sleep 1
shot tile-menu
tap_text Preview
wait_request /Monarth/Preview
sleep 1
shot previewing
hold 250 800 900
sleep 1
tap_text "Not interested"
wait_request /Music/Dismiss
sleep 1
shot dismissed
wait_request /Music/Warm
for n in 1 2 3 4; do swipe 540 1900 540 800 600; sleep 2; shot "down-$n"; done
fresh
launch discover-music
sleep 6
scroll_to "Artists to Try"
swipe 540 1400 540 1100 500          # its row well on the screen
sleep 1
shot artists
server_set '{"building": true}'
adb shell pm clear "$PKG" >/dev/null
launch discover-music
sleep 6
shot building
assert_no_crash
