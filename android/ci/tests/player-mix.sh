#!/usr/bin/env bash
# Songs that run into one another: what is heard is exactly the join the server made, the next song is shown and told at its moment;
# a pause in a join carries on from there, and skipping in one starts the next song.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
joins() { grep -c "mix. joined" "$LOG" || true; }
wait_joins() { for _ in $(seq "${2:-60}"); do [ "$(joins)" -lt "$1" ] || return 0; sleep 0.5; done; grep "\[mix\]" "$LOG" | tail -20; fail "join $1 did not come"; }
# the queues the server was told: the songs' numbers, the second, paused or on, and its answer
queued() {
  curl -fsS -G --data-urlencode "path=/Monarth/Mix/Queue" --data-urlencode "since=$SINCE" "$SERVER/__log" | python3 -c '
import json, sys
for e in json.load(sys.stdin):
    b = e["body"]
    print(",".join(str(int(x[-6:])) for x in b["ids"]) or "none", int(b.get("position") or 0), "paused" if b.get("paused") else "on", e["status"])'
}
wait_queued() { for _ in $(seq "${2:-15}"); do [ "$(queued | grep -Ec -- "$1")" -gt 0 ] && return; sleep 1; done; queued; fail "the server was not told $1"; }
command -v ffmpeg >/dev/null || { sudo apt-get update -q; sudo apt-get install -yq --no-install-recommends ffmpeg; } >/dev/null 2>&1 || fail "no ffmpeg to compare with"
fresh
server_set '{"mixhigh": false}' # (sample by sample only the full clip can be compared)
launch play -e songs "$(songs 4 9 3)" -e seek 13 -e tap 1
wait_said Playing "^$(song 9) " 60
sleep 14
adb exec-out run-as "$PKG" cat files/heard.pcm >"$OUT/heard.pcm"
grep "\[mix\]" "$LOG" | sed 's/.*\[mix\]/mix/' || true
python3 "$(dirname "$0")/../heard.py" "$MEDIA" 04 09 "$OUT/heard.pcm" || fail "what was heard is not the join"
rm -f "$OUT/heard.pcm"
said Stopped | grep -q "^$(song 4) \(59\|60\) " || { said Stopped; fail "the first song was not told as played to its end"; }
shot second-song
wait_queued "^4,9,3 [0-9]+ on 200"; wait_queued "^9,3 [0-9]+ on 200"
# with a "high" clip, that one is used on Wi-Fi
server_set '{"mixhigh": true}'
adb shell am force-stop "$PKG"; adb exec-out run-as "$PKG" rm -rf cache/mixes
n=$(joins)
launch play -e songs "$(songs 9 3 1)" -e seek 14
wait_joins $((n + 1))
key MEDIA_PAUSE; sleep 3
wait_queued "^9,3,1 [0-9]+ paused 200"
[ "$(said Progress | grep -Ec "^$(song 9) [0-9]+ paused")" -gt 0 ] || { said Progress; fail "the pause was not told at once"; }
[ "$(said Playing | grep -c "^$(song 3) ")" = 0 ] || fail "the next song was shown while paused"
key MEDIA_PLAY
wait_said Playing "^$(song 3) " 20
[ "$(grep -c "mix. ready.*high clip" "$LOG")" -gt 0 ] || fail "the high clip was not used on Wi-Fi"
adb shell am force-stop "$PKG"
# back to the start of the song while its join waits: the join is ready again at once, and comes
ready() { grep -c "mix. ready" "$LOG" || true; }
r=$(ready)
launch play -e songs "$(songs 1 7 8)" -e seek 12
for _ in $(seq 60); do [ "$(ready)" -gt "$r" ] && break; sleep 0.5; done
r=$(ready); [ "$(joins)" = $((n + 1)) ] || fail "the join came before the song was sent back"
key MEDIA_PREVIOUS
for _ in $(seq 8); do [ "$(ready)" -gt "$r" ] && break; sleep 0.5; done
[ "$(ready)" -gt "$r" ] || { grep "mix. " "$LOG" | tail -8; fail "the join was not ready again after going back"; }
wait_joins $((n + 2)) 90
key MEDIA_NEXT
wait_said Playing "^$(song 7) 0 " 10
# an older server, that only answers for one pair at a time; on mobile data the small copy of the clip is used, and is found in both songs
adb shell am force-stop "$PKG"
adb exec-out run-as "$PKG" rm -rf cache/mixes
n=$(joins)
server_set '{"mixahead": false}'
adb shell svc wifi disable; sleep 4
launch play -e songs "$(songs 4 9 3)" -e seek 13
wait_joins $((n + 1))
adb shell svc wifi enable
last=$(grep "\[mix\]" "$LOG" | sed 's/.*\[mix\]/mix/' | tail -6); echo "$last"
wait_queued " 404$"
case "$last" in *"small clip"*) ;; *) fail "the small clip was not used on mobile data" ;; esac
case "$last" in *"isn't in"*) fail "the small clip was not found in a song" ;; esac
wait_said Playing "^$(song 9) " 20
assert_no_crash
