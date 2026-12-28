#!/usr/bin/env bash
# Listening together to a song that isn't in the library: filed while the one before plays, then mixed in like any other.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../full.sh"
. "$(dirname "$0")/../screen.sh"
room() { curl -fsS -X POST -d "$1" "$SERVER/__room" >/dev/null; }
notes() { adb logcat -d | grep -E "\[(together|player)\]" || true; }
fresh
server_set '{"invite":true,"digits":4,"saveSec":22}' # (filed only once the phone is in the room)
full 5 7 8
key MEDIA_PAUSE; sleep 1
adb logcat -c
room '{"start":[4,9,3],"away":[9],"may":"control"}'
adb shell am start -a android.intent.action.VIEW -d "'monarth://join?secret=s3cret'" >/dev/null; sleep 4
tap_text "Join"; sleep 3; key HOME
for _ in $(seq 25); do ! notes | grep -qE "the next song is filed|a song has been filed" || break; sleep 1; done
notes | grep -qE "the next song is filed|a song has been filed" || { notes | tail -20; fail "the song isn't filed before its turn"; }
room '{"do":"seek","position":2000}'; sleep 3; room '{"offer":true}'
for _ in $(seq 40); do ! notes | grep -q "ms, in a mix" || break; sleep 1; done
notes | tail -30
notes | grep -q "ms, in a mix" || fail "the filed song is not mixed in"
