# Helpers for the scenario scripts in tests/. Each one starts with:  . "$(dirname "$0")/../lib.sh"
# Coordinates are pixels on a 1080 x 2400 screen.
set -euo pipefail

PKG=${PKG:-app.monarth.android.debug}
ACTIVITY=${ACTIVITY:-app.monarth.android.MainActivity}
SERVER=${SERVER:-http://127.0.0.1:8770}         # the pretend server, from this computer
APP_SERVER=${APP_SERVER:-http://10.0.2.2:8770}  # the same one, from inside the emulator
OUT=${OUT:-$PWD/android-results}
TEST=$(basename "$0" .sh)
LOG=$OUT/logcat-$TEST.txt
SHOTS=0
SINCE=$(date +%s)
mkdir -p "$OUT/shots"

say() { echo "[$TEST] $*"; }
fail() { say "FAIL: $*"; shot failed || true; exit 1; }

# the app as if just installed, the server's data and switches as at the start, a new log
fresh() {
  curl -fsS -X POST -d '{"reset":true}' "$SERVER/__set" >/dev/null
  curl -fsS -X POST "$SERVER/__log/clear" >/dev/null
  adb shell pm clear "$PKG" >/dev/null; sleep 3             # (Android, still clearing the old one away, would take a new one with it)
  adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true
  adb logcat -c || true
  adb logcat -v threadtime >"$LOG" 2>/dev/null &
  LOGGER=$!
  trap 'kill $LOGGER 2>/dev/null || true' EXIT
  SINCE=$(date +%s)
}

# (plain panels in place of glass, which GitHub's phones, without a graphics chip, take seconds to draw. GLASS=1 before a launch: the real glass)
# launch ROUTE [more `am start` arguments]: starts the app anew, signed in to the pretend server, on that screen
launch() {
  local route=$1 out plain try; shift
  plain=(-e plain 1); [ -z "${GLASS:-}" ] || plain=()
  for try in 1 2; do
  adb shell am force-stop "$PKG"; sleep 1                  # (Android, still clearing the old one away, would take the new one with it)
  out=$(timeout 45 adb shell am start -W -n "$PKG/$ACTIVITY" -e route "$route" -e server "$APP_SERVER" -e user demo -e pass demo ${plain[@]+"${plain[@]}"} "$@" 2>&1) || true
  echo "$out" >>"$OUT/launch.txt"
  [[ $out != *"Status: ok"* ]] || break
  done
  [[ $out == *"Status: ok"* ]] || fail "the app did not start on $route: $out"
}

# shot NAME: a screenshot, numbered in the order taken
shot() {
  SHOTS=$((SHOTS + 1))
  adb exec-out screencap -p >"$OUT/shots/$TEST-$(printf %02d "$SHOTS")-$1.png"
}

tap() { adb shell input tap "$1" "$2"; }
hold() { adb shell input swipe "$1" "$2" "$1" "$2" "${3:-800}"; }              # hold X Y [MS]
swipe() { adb shell input swipe "$1" "$2" "$3" "$4" "${5:-300}"; }             # swipe X1 Y1 X2 Y2 [MS]
key() { adb shell input keyevent "$1"; }                                       # key BACK, key HOME, key MEDIA_PAUSE
typed() { adb shell input text "${1// /%s}"; }                                 # typed "two words" (letters and numbers)

# at_text TEXT: prints where the middle of the first thing is whose text or description is exactly TEXT (nothing if there is none now)
at_text() {
  # (gone first: a screen that moves can't be read, and the last reading would be taken for this one)
  adb shell "rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml" >/dev/null 2>&1 || true
  adb exec-out cat /sdcard/ui.xml 2>/dev/null | python3 -c '
import re, sys, html
for n in re.findall(r"<node [^>]*>", sys.stdin.read()):
    a = dict(re.findall(r"([\w-]+)=\"([^\"]*)\"", n))
    if sys.argv[1] in (html.unescape(a.get("text", "")), html.unescape(a.get("content-desc", ""))):
        x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", a["bounds"]))
        if x2 - x1 < 6 or y2 - y1 < 6: continue   # (scrolled out of view)
        print((x1 + x2) // 2, (y1 + y2) // 2)
        break' "$1" || true
}
# tap_text TEXT: taps it, once it is there.
# (Android gives no screen contents while something on it never stops moving: use tap X Y there.)
tap_text() {
  local at
  for _ in 1 2 3 4 5 6 7 8 9 10 11 12; do
    at=$(at_text "$1")
    # shellcheck disable=SC2086
    if [ -n "$at" ]; then tap $at; return; fi
    sleep 1
  done
  fail "nothing on screen says \"$1\""
}

# scroll_to TEXT: moves the page up until something that says exactly TEXT is well on the screen
scroll_to() {
  local y
  for _ in 1 2 3 4 5 6 7 8 9 10 11 12 13 14; do
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
    y=$(adb exec-out cat /sdcard/ui.xml 2>/dev/null | python3 -c '
import re, sys, html
for n in re.findall(r"<node [^>]*>", sys.stdin.read()):
    a = dict(re.findall(r"([\w-]+)=\"([^\"]*)\"", n))
    if sys.argv[1] in (html.unescape(a.get("text", "")), html.unescape(a.get("content-desc", ""))):
        _, y1, _, y2 = map(int, re.findall(r"-?\d+", a["bounds"]))
        if 350 < (y1 + y2) // 2 < 1950:
            print(y1)
            break' "$1") || true
    [ -z "$y" ] || return 0
    swipe 540 1700 540 1100 500
    sleep 1
  done
  fail "scrolled down without finding \"$1\""
}

# wait_log PATTERN [SECONDS]: until a line of this test's logcat matches (extended grep)
wait_log() {
  for _ in $(seq "${2:-30}"); do grep -Eq -- "$1" "$LOG" && return; sleep 1; done
  fail "not in logcat within ${2:-30} s: $1"
}

# requests PATH: how many requests whose path contains PATH the server has had since the test began
requests() {
  curl -fsS -G --data-urlencode "path=$1" --data-urlencode "since=$SINCE" "$SERVER/__log" | python3 -c 'import json, sys; print(len(json.load(sys.stdin)))'
}
# wait_request PATH [SECONDS]: until the app has asked the server for it
wait_request() {
  for _ in $(seq "${2:-30}"); do [ "$(requests "$1")" -gt 0 ] && return; sleep 1; done
  fail "the app did not ask for $1 within ${2:-30} s"
}
# server_set JSON: the pretend server's switches, e.g. server_set '{"down": true}'
server_set() { curl -fsS -X POST -d "$1" "$SERVER/__set" >/dev/null; }

assert_no_crash() {
  sleep 1
  # (counted, not `grep -q`: that ends the pipe early, which pipefail takes for "not found")
  if [ "$(grep -A2 'FATAL EXCEPTION' "$LOG" | grep -c "Process: $PKG")" -gt 0 ]; then grep -m1 -A40 'FATAL EXCEPTION' "$LOG"; fail "the app crashed"; fi
  if grep -q ">>> $PKG" "$LOG"; then fail "the app crashed in native code"; fi
  if grep -q "ANR in $PKG" "$LOG"; then grep -m1 -A25 "ANR in $PKG" "$LOG"; fail "the app stopped responding"; fi
  adb shell pidof "$PKG" >/dev/null || fail "the app is not running"
}
