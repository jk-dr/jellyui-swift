#!/usr/bin/env bash
# The tags over the full screen's bar: how good the sound is, and who the lyrics came from (the server says it, and it is kept for the
# next time; Monarth where it timed the words itself). They make room for "Mixing".
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../full.sh"
fresh
full 5 9 5
wait_log "tone. [0-9]+ kbps .*mp"
wait_log "lyrics. by Monarth"
shot kbps-and-monarth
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
for _ in $(seq 160); do grep -q "mix. joined" "$LOG" && break; sleep 0.25; done
grep -q "mix. joined" "$LOG" || { grep "mix. " "$LOG" | tail; fail "the join did not come"; }
for i in 1 2 3 4 5 6 7 8; do shot "mixing-$i"; sleep 0.5; done
assert_no_crash
