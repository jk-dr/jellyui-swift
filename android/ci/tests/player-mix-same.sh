#!/usr/bin/env bash
# The same song twice in the queue: it runs into itself like any other, and is told as heard twice.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
fresh
launch play -e songs "$(songs 4 4 9)" -e seek 13 -e show full
wait_said Playing "^$(song 4) "
for _ in $(seq 60); do ! grep -q "mix. joined" "$LOG" || break; sleep 0.5; done
grep -q "mix. joined" "$LOG" || { grep "\[mix\]" "$LOG" | tail -8; fail "the song did not run into itself"; }
for _ in $(seq 24); do [ "$(said Playing | grep -c "^$(song 4) ")" -lt 2 ] || break; sleep 0.5; done
[ "$(said Playing | grep -c "^$(song 4) ")" = 2 ] || { said Playing; fail "the second time was not told"; }
said Stopped | grep -q "^$(song 4) \(59\|60\) " || { said Stopped; fail "the first time was not told as played to its end"; }
sleep 3; shot second-time
# (told every ten seconds: the last word may still be about the first time)
for _ in $(seq 14); do l=$(said Progress | tail -1); set -- $l; [ "${2:-99}" -ge 25 ] || break; sleep 1; done
[ "${2:-99}" -lt 25 ] || fail "it is at $l, not near the beginning"
assert_no_crash
