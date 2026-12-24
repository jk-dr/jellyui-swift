#!/usr/bin/env bash
# The rows of Discover music that open pages: an album the library lacks, with its songs numbered and played.
. "$(dirname "$0")/../lib.sh"
fresh
launch discover-music
wait_request /Monarth/Discover/Music/Sections
sleep 5
scroll_to "Full Albums"
shot full-albums
swipe 540 1600 540 1200 600
sleep 1
shot before-album
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
at=$(adb exec-out cat /sdcard/ui.xml | python3 -c '
import re, sys
m = re.search(r"text=\"[^\"]* · 20\d\d[^\"]*\"[^>]*bounds=\"\[(\d+),(\d+)\]", sys.stdin.read())
print(int(m.group(1)) + 100, int(m.group(2)) - 150) if m else None')
[ -n "$at" ] || fail "no album tile"
# shellcheck disable=SC2086
tap $at
wait_request /Discover/Music/Album
sleep 3
shot album
tap_text Play
sleep 3
shot album-playing
swipe 540 1900 540 700 500
sleep 1
shot album-songs
assert_no_crash
