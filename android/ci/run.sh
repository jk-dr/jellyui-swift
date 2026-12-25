#!/usr/bin/env bash
# Runs the scenario scripts on the emulator or phone that adb sees.
#   APK=path/to.apk MEDIA=dir OUT=dir  run.sh [NAME ...]     (no name: every script in tests/)
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd)
export OUT=${OUT:-$PWD/android-results} PKG=${PKG:-app.monarth.android.debug} SERVER=${SERVER:-http://127.0.0.1:8770}
mkdir -p "$OUT/shots"
: >"$OUT/results.txt"

names=("$@")
[ $# -gt 0 ] || for f in "$here"/tests/*.sh; do names+=("$(basename "$f" .sh)"); done

server=
if ! curl -fsS "$SERVER/System/Info/Public" >/dev/null 2>&1; then
  PYTHONUNBUFFERED=1 python3 -I "$here/../mock/server.py" --port 8770 --media "${MEDIA:-}" >"$OUT/server.txt" 2>&1 &
  server=$!
  for _ in $(seq 20); do curl -fsS "$SERVER/System/Info/Public" >/dev/null 2>&1 && break; sleep 1; done
fi

finish() {
  # what Android itself kept of crashes and freezes
  timeout 60 adb logcat -b crash -d >"$OUT/crashes.txt" 2>/dev/null
  timeout 60 adb shell dumpsys dropbox --print data_app_crash data_app_anr data_app_native_crash >"$OUT/dropbox.txt" 2>/dev/null
  if timeout 60 adb root >/dev/null 2>&1; then
    timeout 60 adb wait-for-device
    timeout 60 adb pull /data/anr "$OUT/anr" >/dev/null 2>&1
    timeout 60 adb pull /data/tombstones "$OUT/tombstones" >/dev/null 2>&1
  fi
  [ -z "$server" ] || kill "$server" 2>/dev/null
}
trap finish EXIT

if [ -n "${APK:-}" ] && ! adb install -r -g "$APK"; then echo "FAIL install" | tee -a "$OUT/results.txt"; exit 1; fi
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell settings put global hide_error_dialogs 1
# a cold emulator's own home screen often stops responding: its box would lie over the app, so it is closed and left to settle
sleep 15
for p in com.google.android.apps.nexuslauncher com.google.android.googlequicksearchbox; do adb shell am force-stop $p; done
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null
adb shell input keyevent HOME; sleep 5
# the first start on a fresh phone is slow enough to garble a swipe: one is done before anything is looked at
adb shell am start -W -n "$PKG/app.monarth.android.MainActivity" -e plain 1 >/dev/null 2>&1; sleep 15
adb shell am force-stop "$PKG"; adb shell input keyevent HOME; sleep 3

bad=0
for n in "${names[@]}"; do
  t="$here/tests/$n.sh"
  if ! [[ $n =~ ^[a-zA-Z0-9_-]+$ ]] || [ ! -f "$t" ]; then
    echo "FAIL $n (no such test)" >>"$OUT/results.txt"; bad=1; continue
  fi
  echo "== $n"
  a=$(date +%s)
  if timeout "${LIMIT:-$([ "$n" = release-app ] && echo 600 || echo 420)}" bash "$t"; then r=PASS; else r=FAIL; bad=1; fi
  echo "$r $n ($(($(date +%s) - a)) s)" >>"$OUT/results.txt"
done
echo "== results"; cat "$OUT/results.txt"
exit $bad
