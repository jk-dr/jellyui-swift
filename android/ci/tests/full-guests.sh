#!/usr/bin/env bash
# "Invite to queue", what guests do: songs next, last or at once, a song of the queue chosen, moving in the song, and a guest's own permissions.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../full.sh"
. "$(dirname "$0")/../screen.sh"
guest() { curl -fsS -X POST -d "$1" "$SERVER/__guest" >/dev/null; }
fresh
server_set '{"invite":true}'
full 5 4 9 3
key MEDIA_PAUSE; sleep 1
tap $SHARE; sleep 2; tap_text "Create Invitation"; sleep 3
tap_text "Approve songs"; sleep 2; tap_text "Not in library"; sleep 1
tap_text "Start inviting"; sleep 3; key BACK; sleep 2
# next or last, and the same song twice: those to come next in the order they were asked for, each with its own request
guest '{"name":"Alex","song":8,"free":true}'; guest '{"name":"Alex","song":8,"free":true,"place":"next"}'; guest '{"name":"Alex","song":6,"free":true,"place":"next"}'
told() { curl -fsS -G --data-urlencode "path=/Invite/Queue" "$SERVER/__log" | python3 -c 'import json, sys; print(" ".join(s.get("rid", "-") for s in [e["body"]["next"] for e in json.load(sys.stdin) if "next" in e["body"]][-1]))'; }
for _ in $(seq 12); do [ "$(told)" != "r2 r3 r1" ] || break; sleep 1; done; shot places
[ "$(told)" = "r2 r3 r1" ] || fail "next and last: the queue is $(told)"
# a song of the queue played at once, then one from outside it; the rest of the queue stays. Guests are told how far it is
curl -fsS -G --data-urlencode "path=/Invite/Queue" "$SERVER/__log" | python3 -c 'import json, sys; b = json.load(sys.stdin)[-1]["body"]; sys.exit(not (b["jump"] and b["duration"] > 0 and b["position"] >= 0))' || fail "guests are not told how far the song is"
guest '{"name":"Alex","do":"jump","key":"g r3"}'
for _ in $(seq 12); do [ "$(told)" != "r1" ] || break; sleep 1; done
[ "$(told)" = "r1" ] || fail "a guest's jump: the queue is $(told)"
# a guest moves in the song: done once, confirmed, and the new place is told
guest '{"name":"Alex","do":"seek","position":21}'
for _ in $(seq 10); do curl -fsS -G --data-urlencode "path=/Invite/Queue" "$SERVER/__log" | python3 -c 'import json, sys; b = json.load(sys.stdin)[-1]["body"]; sys.exit(not (b.get("seek") and 20 <= b["position"] < 40))' && break; sleep 1; done
curl -fsS -G --data-urlencode "path=/Invite/Queue" "$SERVER/__log" | python3 -c 'import json, sys; b = json.load(sys.stdin)[-1]["body"]; sys.exit(not (b.get("seek") and 20 <= b["position"] < 40))' || fail "a guest's move in the song was not done or not told"
# a guest's own permissions
# (paused, for the screen to be read; opened by the notice at the top, about a song that needs an OK)
guest '{"name":"Alex","do":"pause"}'; sleep 2; guest '{"name":"Lee","song":10,"external":true}'; sleep 3; shot banner
[ -n "$(at_text "Quiet Ending")" ] || fail "nothing says that a song waits"
tap 540 170; sleep 3; reach "Alex's permissions"; tap_like "Alex's permissions"; sleep 2; reach "Skip and pause"; shot theirs-own
tap_text "Skip and pause"; sleep 2; tap_text "By vote"; sleep 3; shot allowed
curl -fsS -G --data-urlencode "path=/Invite/Guests" "$SERVER/__log" | python3 -c 'import json, sys; sys.exit([e["body"] for e in json.load(sys.stdin) if e["method"] == "PATCH"] != [{"playback": "vote"}])' || fail "a guest's own permission was not sent"
key BACK; sleep 2
guest '{"name":"Alex","song":3,"free":true,"place":"now"}'
for _ in $(seq 12); do adb shell dumpsys media_session | grep -q "description=Two Voices" && break; sleep 1; done; shot at-once
adb shell dumpsys media_session | grep -q "description=Two Voices" || fail "a song asked for at once does not play"
[ "$(told)" = "r1" ] || fail "a song played at once changed the queue: $(told)"
assert_no_crash
