#!/usr/bin/env bash
# Lyrics in a mix whose first singer stops long before the second one's voice comes: his lines stay where they are. And a song that got
# its lyrics while it waited in the queue, with nobody told: they are there when it starts.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../full.sh"
joins() { grep -c "mix. joined" "$LOG" || true; }
fresh
server_set '{"levels":"leads"}'
launch play -e songs "$(songs 4 9 3)" -e seek 8
wait_said Playing "^$(song 4) "
sleep 1
tap 300 2010
for _ in $(seq 160); do [ "$(joins)" -ge 1 ] && break; sleep 0.25; done
[ "$(joins)" -ge 1 ] || { grep "mix. " "$LOG" | tail; fail "the join did not come"; }
for i in 1 2 3 4 5 6 7 8; do shot "leads-$i"; sleep 0.5; done
wait_said Playing "^$(song 9) " 20
assert_no_crash
adb shell am force-stop "$PKG"; kill "$LOGGER" 2>/dev/null || true
fresh
server_set '{"mix":false,"wordless":[9]}'
launch play -e songs "$(songs 4 9)" -e seek 40
wait_said Playing "^$(song 4) "
sleep 1
tap 300 2010; sleep 3
curl -fsS -X POST "$SERVER/__log/clear" >/dev/null
server_set '{"worded":[9]}'
wait_said Playing "^$(song 9) " 40
sleep 4
shot lyrics-came
asked=$(curl -fsS "$SERVER/__log" | grep -oE "/Ttml/$(song 9)|/Audio/$(song 9)/Lyrics" | wc -l)
[ "$asked" -ge 1 ] || fail "the lyrics that came later were not asked for"
assert_no_crash
