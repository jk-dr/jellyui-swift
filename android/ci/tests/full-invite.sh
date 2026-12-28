#!/usr/bin/env bash
# "Invite to queue": from the share menu; whoever has the code is in, songs wait for an answer; what is accepted is in the queue once; stopping ends it.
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
tap_text "Create Invitation"; sleep 3; shot setup
tap_text "Approve songs"; sleep 2; shot choices; tap_text "Not in library"; sleep 1
tap_text "Start inviting"; sleep 3; shot going
# (all at once, and the first look's answer comes last: what it says is old by then)
server_set '{"invitelate":1}'
guest '{"name":"Sam"}'; guest '{"name":"Alex","song":8,"external":true}'; guest '{"name":"Alex","song":10,"external":true}'; sleep 4; shot asked
[ -n "$(at_text "Late Words")" ] || fail "the request is not shown"
tap_text "Add Late Words"; sleep 3; shot added
[ -z "$(at_text "Late Words")" ] || fail "an accepted request is still shown"
key BACK; sleep 2
guest '{"name":"Kim"}'; sleep 2; shot told
[ -z "$(at_text "Wants to join")" ] || fail "a guest still waits for an answer"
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
assert_no_crash
