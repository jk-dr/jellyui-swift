#!/usr/bin/env bash
# try.sh APKS OUT: runs the smoothness test on the phone or emulator on adb, without glass, and fetches what it wrote.
set -uo pipefail
apks=$1; out=$2; mkdir -p "$out"
for a in "$apks"/*.apk; do adb install -r -g "$a" || exit 1; done
adb logcat -c; adb logcat -v time >"$out/logcat.txt" 2>/dev/null & log=$!
timeout 1500 adb shell am instrument -w -e plain 1 app.monarth.perftest/androidx.test.runner.AndroidJUnitRunner | tee "$out/run.txt"
adb pull /sdcard/Android/data/app.monarth.perftest/files/smooth "$out" || true
kill $log
cat "$out/smooth/results.txt" 2>/dev/null
grep -q "^OK (" "$out/run.txt"
