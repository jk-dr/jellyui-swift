#!/usr/bin/env bash
# The tags over the full screen's bar: how good the sound is, and who the lyrics came from (the server says it, and it is kept for the
# next time; Monarth where it timed the words itself). Five seconds into the song they run into one another and are an information sign;
# a tap parts them for a moment. They make room for "Mixing" and for "Downloading". Once the next mix is there, "Mix Ready" is
# the third of them.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../full.sh"
fresh
full 5 9 5
wait_log "tone. [0-9]+ kbps .*mp"
wait_log "lyrics. by Monarth"
shot kbps-and-monarth
for i in 1 2 3 4 5 6; do sleep 1; shot "closing-$i"; done
tap 540 1841 # (the sign, over the bar)
wait_log "tags. tapped"
for i in 1 2 3; do shot "tapped-$i"; done
sleep 6; shot closed-again
assert_no_crash
full 5 5 7
wait_log "tone. Lossless .*flac"
shot lossless
assert_no_crash
full 5 4 9
wait_log "lyrics. by LRCLIB"
sleep 1; shot line-by-line
kept() { adb shell run-as "$PKG" cat "cache/Lyrics/$(song 4).p" 2>/dev/null; }
[ "$(kept)" = LRCLIB ] || fail "the provider was not kept: $(kept)"
server_set '{"levels":"leads"}'
full 8 4 9 3
for _ in $(seq 80); do grep -q "mix. ready" "$LOG" && break; sleep 0.25; done
sleep 1; shot mix-ready
for _ in $(seq 160); do grep -q "mix. joined" "$LOG" && break; sleep 0.25; done
grep -q "mix. joined" "$LOG" || { grep "mix. " "$LOG" | tail; fail "the join did not come"; }
for i in 1 2 3 4 5 6 7 8; do shot "mixing-$i"; sleep 0.5; done
assert_no_crash
# a song the server is still downloading says so, until it is saved
adb shell am force-stop "$PKG"
server_set '{"saveSec":25}'
curl -fsS -X POST -d '{"away":[9]}' "$SERVER/__room" >/dev/null
full 5 9 3
sleep 2; shot downloading
sleep 25; shot downloaded
assert_no_crash
