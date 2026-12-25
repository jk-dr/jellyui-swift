#!/usr/bin/env bash
# The photo library: by date, videos, folders, favourites, a year, more photos across, and with no connection.
. "$(dirname "$0")/../lib.sh"
fresh
launch photos
wait_request /Images/Primary
sleep 6
shot grid
# previews are asked for at the size the squares have (358 px here), not a larger one
curl -fsS "$SERVER/__log?path=/Images/Primary" | python3 -c '
import json, sys
w = {e["query"].get("fillWidth") for e in json.load(sys.stdin) if "fillWidth" in e["query"]}
print("previews asked for at", w); sys.exit(0 if w == {"360"} else 1)' || fail "previews in another size"
for _ in 1 2 3; do swipe 540 1900 540 500 250; done
sleep 2; shot grid-scrolled
for _ in 1 2 3 4 5; do swipe 540 600 540 2100 200; done
sleep 2
tap_text Year; sleep 1; shot years; key BACK; sleep 1
tap_text Videos; sleep 4; shot videos
tap_text Favourites; sleep 4; shot favourites
tap_text Folders; sleep 4; shot folders
tap_text "Coast Trip"; sleep 5; shot folder
# down two folders and back: the same place
tap_text "Day One"; sleep 5; shot folder-in-folder
key BACK; sleep 2; shot folder-again
tap_text "Oldest first"; sleep 1; shot order; tap_text "Newest first"; sleep 4; shot newest-first
# Libraries again: from a folder to the library's own page, and from there it stays (it used to go to Music)
tap_text Libraries; sleep 3; shot libraries-again
[ -n "$(at_text Favourites)" ] || fail "Libraries in a folder didn't go to the photo library"
tap_text Libraries; sleep 3
[ -n "$(at_text Favourites)" ] || fail "Libraries again left the photo library"
tap_text Search; sleep 2; tap_text Libraries; sleep 3   # (Home has a heading called Libraries too)
[ -n "$(at_text Favourites)" ] || fail "coming back to Libraries left the photo library"
assert_no_crash
# five across, as after pinching (a pinch can't be made from here)
adb shell am force-stop "$PKG"
adb shell "run-as $PKG sed -i 's#</map>#<int name=\"photoColumns\" value=\"5\" /></map>#' shared_prefs/monarth.xml"
launch photos; sleep 8; shot five-across
server_set '{"down": true}'
launch photos; sleep 9; shot offline
assert_no_crash
