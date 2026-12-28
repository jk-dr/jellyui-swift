#!/usr/bin/env bash
# "Invite to queue": from the share menu; guests and songs wait for an answer; what is accepted is in the queue once; stopping ends it.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../full.sh"
guest() { curl -fsS -X POST -d "$1" "$SERVER/__guest" >/dev/null; }
fresh
server_set '{"invite":true}'
full 5 4 9 3
key MEDIA_PAUSE; sleep 1
tap $SHARE; sleep 2; shot menu
tap_text "Invite to queue"; sleep 3; shot setup
tap_text "Start inviting"; sleep 3; shot going
guest '{"name":"Sam"}'; guest '{"name":"Alex","song":8}'; guest '{"name":"Alex","song":10,"external":true}'; sleep 4; shot asked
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
guest '{"name":"Alex","song":2}'; sleep 3; shot asks
tap 540 170; sleep 3; shot window
assert_no_crash
