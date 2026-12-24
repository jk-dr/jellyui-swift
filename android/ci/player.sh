# Helpers for the player's tests (tests/player-*.sh), after lib.sh. Songs 13 to 22 are 12 s long, the others 60 s.
song() { printf '50%030d' "$1"; }                        # song 13 -> its id
songs() { local o=; for n in "$@"; do o=$o,$(song "$n"); done; echo "${o#,}"; }

# said KIND: "id seconds paused late" for each report of that kind (Playing, Progress, Stopped), oldest first
said() {
  curl -fsS -G --data-urlencode "path=/Sessions/Playing" --data-urlencode "since=$SINCE" "$SERVER/__log" | python3 -c '
import json, sys
end = {"Playing": "/playing", "Progress": "/playing/progress", "Stopped": "/playing/stopped"}[sys.argv[1]]
for e in json.load(sys.stdin):
    b = e["body"]
    if e["path"].lower() == "/sessions" + end and isinstance(b, dict):
        print(b["ItemId"], int(b["PositionTicks"] / 1e7), "paused" if b["IsPaused"] else "on", "late" if "PlayedAt" in b else "live")' "$1"
}
# wait_said KIND PATTERN [SECONDS]
wait_said() {
  for _ in $(seq "${3:-30}"); do [ "$(said "$1" | grep -Ec -- "$2")" -gt 0 ] && return; sleep 1; done
  said Playing; said Progress; said Stopped
  fail "the app did not say $1 $2 within ${3:-30} s"
}
playing_state() { adb shell dumpsys media_session | grep -A40 "$PKG" | grep -m1 -Eo 'state=(PlaybackState \{state=)?[A-Z]*\(?[0-9]*' || true; }
has_notification() { [ "$(adb shell dumpsys notification --noredact | grep -c "NotificationRecord.*$PKG")" -gt 0 ]; }
