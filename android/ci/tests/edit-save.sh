#!/usr/bin/env bash
# Edits reach the server: a film's words, year, genres and picture; a song's title and artists. Wrong values and errors are told.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../screen.sh"
FILM=f1000000000000000000000000000004   # the first by name of the pretend films and songs
SONG=50000000000000000000000000000144
fresh
launch edit-movie
see "Change picture" 25
tap_text "Title"; sleep 2; key MOVE_END; typed " Again"; sleep 2
keyboard_away
reach "Year"
tap_text "Year"; sleep 2; key MOVE_END; key DEL
keyboard_away
tap_text "Save"
see "The year needs four digits"
shot wrong-year
tap_text "Year"; sleep 2; key MOVE_END; typed "8"
keyboard_away
into "Add to genres" "Pirates"; shot genre-box
keyboard_away
tap_text "Remove Drama"
sleep 1
shot changed
server_set "{\"fail\": {\"/Items/$FILM\": 500}}"
tap_text "Save"
see "The server couldn.t do that"
shot refused
server_set '{"fail": {}}'
tap_text "Save"
server_has "$FILM" 'o["Name"]' "A Clock for Winter Again"
server_has "$FILM" 'o["ProductionYear"]' 2008
server_has "$FILM" '"Pirates" in o["Genres"] and "Drama" not in o["Genres"]' True
server_has "$FILM" 'sorted(o["LockedFields"])' "['Genres', 'Name']"
sleep 2
unseen "Change picture"
shot saved
assert_no_crash

launch edit-movie                       # a picture the server finds
see "Change picture" 25
tap_text "Change picture"
sleep 1
shot picture-menu
tap_text "Find one online"
see "Picture from" 15
sleep 2
shot pictures
tap_like "Picture from"
sleep 2
shot picture-chosen
tap_text "Save"
wait_request /RemoteImages/Download
server_has "$FILM" 'o["ImageTags"]["Primary"][:2]' up
launch edit-movie
see "Change picture" 25
sleep 3
shot picture-saved
assert_no_crash

launch edit-song
see "Change picture" 25
# (a slow phone may still be sliding the page up: tapped again until the box has the keyboard, or the words go elsewhere)
for _ in 1 2 3 4; do
  sleep 2; tap_text "Title"; sleep 2
  [ "$(adb shell dumpsys input_method | grep -c 'mInputShown=true')" -eq 0 ] || break
done
sleep 1; key MOVE_END; typed " Live"; see "Amber Avenue Live" 10
keyboard_away
into "Add to artists" "Guest Pigeon"
keyboard_away
tap_text "Save"
server_has "$SONG" 'o["Name"]' "Amber Avenue Live"
server_has "$SONG" '"Guest Pigeon" in o["Artists"]' True
sleep 2
shot song-saved
assert_no_crash
