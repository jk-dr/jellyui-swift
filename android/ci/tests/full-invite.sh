#!/usr/bin/env bash
# "Invite to queue": from the share menu; guests and songs wait for an answer; what is accepted is in the queue once; stopping ends it.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../full.sh"
. "$(dirname "$0")/../screen.sh"
guest() { curl -fsS -X POST -d "$1" "$SERVER/__guest" >/dev/null; }
fresh
server_set '{"invite":true}'
full 5 4 9 3
key MEDIA_PAUSE; sleep 1
tap $SHARE; sleep 2; shot menu
tap_text "Invite to queue"; sleep 3; shot setup
tap_text "Require approval"; sleep 2; shot choices; tap_text "External Only"; sleep 1
tap_text "Start inviting"; sleep 3; shot going
# (all at once, and the first look's answer comes last: what it says is old by then)
server_set '{"invitelate":1}'
guest '{"name":"Sam"}'; guest '{"name":"Alex","song":8,"external":true}'; guest '{"name":"Alex","song":10,"external":true}'; sleep 4; shot asked
[ -n "$(at_text "Late Words")" ] || fail "the request is not shown"
tap_text "Add Late Words"; sleep 3; shot added
[ -z "$(at_text "Late Words")" ] || fail "an accepted request is still shown"
key BACK; sleep 2
guest '{"name":"Kim"}'; sleep 1; shot told
tap $QUEUE; sleep 3; shot queue
tap $QUEUE; sleep 2
# the queue was emptied at the start: only the song that was playing and the accepted one are in it. Past them it waits
[ -z "$(at_text "Two Voices")" ] || fail "the old queue is still there"
key MEDIA_NEXT; sleep 5; shot theirs; key MEDIA_NEXT; sleep 4; shot waiting
adb logcat -d | grep -q "waiting for songs" || fail "it does not wait at the end"
guest '{"name":"Alex","song":2,"external":true}'; sleep 3; shot asks
tap 540 170; sleep 3; shot window
# what the server was told: the accepted song only left its list once it was in the queue
said() { curl -fsS -G --data-urlencode "path=/Invite/Requests/$1" "$SERVER/__log" | python3 -c 'import json, sys; print(sum(1 for e in json.load(sys.stdin) if (e["body"] or {}).get("taken")))'; }
[ "$(said r1)" -ge 1 ] || fail "the server was not told that the song is in the queue"
# a song that needs no OK, with the first two answers lost on their way: it is in the queue, once
key BACK; sleep 1
server_set '{"invitelost":2}'
guest '{"name":"Alex","song":6,"free":true}'; for _ in $(seq 50); do [ "$(said r4)" -lt 1 ] || break; sleep 1; done; shot lost     # (asked again with each look, 15 s apart at most)
[ "$(said r4)" -ge 1 ] || fail "a song whose answer was lost was not confirmed later"
# a song from outside the library, which can't be looked up there yet: it is queued all the same, plays, and is filed
server_set '{"unlisted":true}'
guest '{"name":"Alex","online":"Harbour Lights","free":true}'; for _ in $(seq 25); do [ "$(said r5)" -lt 1 ] || break; sleep 1; done
[ "$(said r5)" -ge 1 ] || fail "an online song was not queued"
key MEDIA_NEXT; sleep 2; key MEDIA_NEXT; sleep 2; key MEDIA_NEXT
wait_request "/YtSearch/Ensure/"; sleep 3; shot online
# guests see what comes next, and what they press is done once
puts() { curl -fsS -G --data-urlencode "path=/Invite/$1" "$SERVER/__log" | python3 -c 'import json, sys; print(len(json.load(sys.stdin)))'; }
[ "$(puts Queue)" -ge 2 ] || fail "guests are not told what comes next"
key MEDIA_PLAY; sleep 2
guest '{"name":"Alex","do":"pause"}'; sleep 3
[ "$(puts Commands/c1)" -ge 1 ] || fail "a guest's press was not confirmed"
paused() { curl -fsS -G --data-urlencode "path=/Invite/Queue" "$SERVER/__log" | python3 -c 'import json, sys; sys.exit(json.load(sys.stdin)[-1]["body"]["playing"])'; }
for _ in $(seq 8); do ! paused || break; sleep 1; done     # (told once it has stayed so for a second)
paused || fail "a guest's pause did not pause, or was not told"
# next or last, and the same song twice: those to come next in the order they were asked for, each with its own request
guest '{"name":"Alex","song":8,"free":true}'; guest '{"name":"Alex","song":8,"free":true,"place":"next"}'; guest '{"name":"Alex","song":6,"free":true,"place":"next"}'
told() { curl -fsS -G --data-urlencode "path=/Invite/Queue" "$SERVER/__log" | python3 -c 'import json, sys; print(" ".join(s.get("rid", "-") for s in [e["body"]["next"] for e in json.load(sys.stdin) if "next" in e["body"]][-1]))'; }
for _ in $(seq 12); do [ "$(told)" != "r7 r8 r6" ] || break; sleep 1; done; shot places
[ "$(told)" = "r7 r8 r6" ] || fail "next and last: the queue is $(told)"
# a song of the queue played at once, then one from outside it; the rest of the queue stays. Guests are told how far it is
curl -fsS -G --data-urlencode "path=/Invite/Queue" "$SERVER/__log" | python3 -c 'import json, sys; b = json.load(sys.stdin)[-1]["body"]; sys.exit(not (b["jump"] and b["duration"] > 0 and b["position"] >= 0))' || fail "guests are not told how far the song is"
guest '{"name":"Alex","do":"jump","key":"g r8"}'
for _ in $(seq 12); do [ "$(told)" != "r6" ] || break; sleep 1; done
[ "$(told)" = "r6" ] || fail "a guest's jump: the queue is $(told)"
# a guest's own permissions
# (paused, for the screen to be read; opened by the notice at the top)
guest '{"name":"Alex","do":"pause"}'; guest '{"name":"Lee"}'; sleep 3; shot banner
[ -n "$(at "Lee wants to join")" ] || fail "nothing says that a guest waits"
tap 540 170; sleep 3; tap_like "Let Alex in"; sleep 3; reach "Alex's permissions"; tap_like "Alex's permissions"; sleep 2; reach "Can skip and pause"; shot theirs-own
tap_text "Can skip and pause"; sleep 2; tap_text "By vote"; sleep 3; shot allowed
curl -fsS -G --data-urlencode "path=/Invite/Guests" "$SERVER/__log" | python3 -c 'import json, sys; sys.exit([e["body"] for e in json.load(sys.stdin) if e["method"] == "PATCH"] != [{"playback": "vote"}])' || fail "a guest's own permission was not sent"
key BACK; sleep 2
guest '{"name":"Alex","song":3,"free":true,"place":"now"}'
for _ in $(seq 12); do adb shell dumpsys media_session | grep -q "description=Two Voices" && break; sleep 1; done; shot at-once
adb shell dumpsys media_session | grep -q "description=Two Voices" || fail "a song asked for at once does not play"
[ "$(told)" = "r6" ] || fail "a song played at once changed the queue: $(told)"
assert_no_crash
