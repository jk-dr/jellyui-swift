#!/usr/bin/env bash
# Playlists: a new one made with songs put in, taken off and dragged; then renamed, looked at and deleted.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
fresh
launch music
wait_request /JellyUI/ShortScores
sleep 5
shot music
for _ in $(seq 8); do [ -z "$(at_text "Create playlist")" ] || break; swipe 900 850 200 850 200; sleep 2; done
shot row-end
tap_text "Create playlist"
sleep 2
shot new
typed "Road trip"
key BACK                                                   # the keyboard away
sleep 1
tap_text "Add songs"
sleep 3
shot choose
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
adb shell cat /sdcard/ui.xml | grep -Eo 'content-desc="[^"]*, [^"]*" [^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | sed -E 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]"/\1 \2 \3 \4/' | awk '$2 > 300 {print int(($1+$3)/2), int(($2+$4)/2)}' | sed -n 1,4p >"$OUT/songs.txt" # (not the button at the top)
[ "$(wc -l <"$OUT/songs.txt")" -ge 4 ] || fail "no songs to choose from"
while read -r x y; do tap "$x" "$y" </dev/null; sleep 0.4; done <"$OUT/songs.txt"
shot chosen
tap_text Done
sleep 2
shot four
# the last one drawn up to the top by its handle
handles() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true; adb shell cat /sdcard/ui.xml | grep -Eo 'content-desc="Move [^"]*" [^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | sed -E 's/content-desc="Move ([^"]*)".*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]"/\2 \3 \4 \5 \1/' | awk '{x=int(($1+$3)/2); y=int(($2+$4)/2); $1=$2=$3=$4=""; print x, y, $0}'; }
handles >"$OUT/before.txt"; cat "$OUT/before.txt"
[ "$(wc -l <"$OUT/before.txt")" = 4 ] || fail "not four songs in the list"
read -r x y1 _ < <(sed -n 1p "$OUT/before.txt"); read -r _ y4 last < <(sed -n 4p "$OUT/before.txt")
adb shell input swipe "$x" "$y4" "$x" "$((y1 - 30))" 1500
sleep 2
handles >"$OUT/after.txt"; cat "$OUT/after.txt"
shot dragged
read -r _ _ top < <(sed -n 1p "$OUT/after.txt")
[ "$top" = "$last" ] || fail "the dragged song is not at the top: $top"
tap_text Create
wait_request /Monarth/PlaylistCover/ 20                      # its own cover, made of its songs
wait_request /Playlists
sleep 4
shot made
curl -fsS -G --data-urlencode "path=/Playlists" --data-urlencode "since=$SINCE" "$SERVER/__log" | python3 -c '
import json, sys
b = [e["body"] for e in json.load(sys.stdin) if e["body"] and "Ids" in e["body"]]
assert b and b[-1]["Name"] == "Road trip" and len(b[-1]["Ids"]) == 4, b
print("made with", len(b[-1]["Ids"]), "songs")' || fail "the server was not given the playlist"
for _ in $(seq 8); do [ -z "$(at_text "Road trip")" ] || break; swipe 200 850 900 850 200; sleep 2; done
# held on the main page: its menu
read -r x y < <(at_text "Road trip" | head -1)
adb shell input swipe "$x" "$((y - 150))" "$x" "$((y - 150))" 900; sleep 1.5
shot held
for w in Play Shuffle "Add to queue" "Edit playlist" "Delete playlist"; do [ -n "$(at_text "$w")" ] || fail "no $w in the held playlist's menu"; done
tap_text Shuffle
wait_said Playing "." 20
sleep 1
shot shuffled
tap_text "Road trip"
sleep 3
shot page
tap_text "Edit playlist"
sleep 3
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
tap_text "Remove $top"
sleep 1
handles >"$OUT/before.txt"
read -r x y1 _ < <(sed -n 1p "$OUT/before.txt"); read -r _ y3 _ < <(sed -n 3p "$OUT/before.txt")
adb shell input swipe "$x" "$y1" "$x" "$((y3 + 30))" 1500
sleep 1
shot edited
tap_text Save
sleep 4
shot saved
[ "$(requests /Move/)" -ge 1 ] || fail "the new order was not sent"
tap_text More
sleep 1
shot menu
tap_text "Delete playlist"
sleep 1
shot ask
tap_text Delete
sleep 4
shot deleted
[ -z "$(at_text "Road trip")" ] || fail "the deleted playlist is still there"
assert_no_crash
