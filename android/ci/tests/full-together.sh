#!/usr/bin/env bash
# Listening together: joining with the code, keeping to the server's moment, what others press, and what a guest may not.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../full.sh"
. "$(dirname "$0")/../screen.sh"
room() { curl -fsS -X POST -d "$1" "$SERVER/__room" >/dev/null; }
notes() { adb logcat -d | grep "\[together\]" || true; }
asked() { curl -fsS -G --data-urlencode "path=/Together/$1" "$SERVER/__log" | python3 -c 'import json, sys; print(" ".join(str((e["body"] or {}).get(sys.argv[1], "")) for e in json.load(sys.stdin)))' "$2"; }
title() { for _ in $(seq 15); do adb shell dumpsys media_session | grep -q "description=$1" && return 0; sleep 1; done; return 1; }
fresh
server_set '{"invite":true,"digits":4}'
full 5 4 9 3
key MEDIA_PAUSE; sleep 1 # (the screen can only be read while the words stand still)
room '{"start":[8,3,10],"may":"control"}'
tap $SHARE; sleep 2; shot menu
# the camera first (nothing to read before it here), then the boxes
adb shell pm grant "$PKG" android.permission.CAMERA
tap_text "Join Invitation"; sleep 4; shot join
see "Camera. Point it"
for _ in $(seq 10); do adb logcat -d | grep -q "the camera is on" && break; sleep 1; done
adb logcat -d | grep -q "the camera is on" || fail "the camera does not start"
shot camera; tap_text "Manual Code"; sleep 2; see "Scan QR Code"; sleep 1; adb shell input text 1111; sleep 3; shot wrong
see "That code doesn" 15
room '{"do":"seek","position":3000}' # (getting here can take a slow computer longer than the song lasts)
adb shell input text 0427; sleep 6; shot joined
notes | grep -q "in, as a guest, 3 songs" || fail "the code does not join"
title "Late Words" || fail "the host's song does not play"
# it finds its moment
for _ in $(seq 25); do ! notes | grep -q "off -\?[0-9]\{1,2\} ms" || break; sleep 1; done
notes | tail -20
notes | grep -q "off -\?[0-9]\{1,2\} ms" || fail "never within a tenth of a second of the host"
# what others press
room '{"do":"seek","position":3000}'; sleep 4 # (a song lasts a minute: not to end by itself in here)
room '{"do":"pause"}'; sleep 3; shot paused
adb shell dumpsys media_session | grep -q "state=PAUSED" || fail "the host's pause does not pause here"
room '{"do":"play"}'; sleep 3
room '{"do":"next"}'; title "Two Voices" || fail "the host's skip is not followed"
# what is pressed here goes to the server, and comes back
key MEDIA_NEXT; title "Quiet Ending" || fail "a skip here does nothing"
asked Do do | grep -q next || fail "the server was not asked to skip"
# a mix: only once this phone has said that it has it, and then at the same moment as everybody
mixed() {
  room '{"end":true}'; sleep 3; key MEDIA_PAUSE; sleep 1; adb logcat -c
  room '{"start":[4,9,3],"may":"control"}'
  adb shell am start -a android.intent.action.VIEW -d "'monarth://join?secret=s3cret'" >/dev/null; sleep 4
  tap_text "Join"; sleep 3
  key HOME; sleep 2 # (as in a pocket: this computer draws the full screen so slowly that the sound itself falls behind)
  room '{"offer":true}'
  for _ in $(seq 12); do ! notes | grep -q "mix: everybody has it" || break; sleep 1; done
  room '{"do":"seek","position":45000}'; sleep 3; room '{"do":"seek","position":4000}'; sleep 2; room '{"offer":true}'
  for _ in $(seq 40); do ! notes | grep -q "ms, in a mix" || break; sleep 1; done
  sleep 8; notes | tail -20
  adb shell am start -n "$PKG/app.monarth.android.MainActivity" >/dev/null; sleep 4; shot mixed
  notes | grep -q "mix: dropped, moved" && [ "$(notes | grep -c "mix: everybody has it")" -ge 2 ] && notes | grep -q "off -\?[0-9]\{1,2\} ms, in a mix"
}
mixed || mixed || fail "the shared mix is not played, or not at its moment"
# nothing allowed: the buttons are dim, and nothing happens
room '{"end":true}'; sleep 3; shot ended
notes | grep -q "out" || fail "the end was not noticed"
key MEDIA_PAUSE; sleep 1
room '{"start":[8,3,10],"may":"none"}'
adb shell am start -a android.intent.action.VIEW -d "'monarth://join?secret=s3cret'" >/dev/null; sleep 5; shot link
tap_text "Join"; sleep 6
key MEDIA_NEXT; sleep 1; shot locked
sleep 2; title "Late Words" || fail "a guest without permission skipped"
# the host's phone is lost: this one stands in for it, and may skip until it is back
room '{"lead":"d2"}'; sleep 2; key MEDIA_NEXT; title "Two Voices" || fail "the one who stands in for the host can't skip"
room '{"lead":"d1"}'; sleep 2; key MEDIA_NEXT; sleep 3; shot back; title "Two Voices" || fail "it may still skip with the host back"
assert_no_crash
