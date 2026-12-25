#!/usr/bin/env bash
# send.sh PROJECT APKS OUT MODEL,VERSION [MODEL,VERSION...]: runs the smoothness test on real phones in Firebase Test Lab
# (gcloud signed in; the free plan allows a few phones a day, so each one named here is one of them) and fetches the results.
set -euo pipefail
gcloud=${GCLOUD:-$HOME/Library/Android/gcloud/g}; project=$1; apks=$2; out=$3; shift 3
devices=(); for d in "$@"; do devices+=(--device "model=${d%,*},version=${d#*,},locale=en,orientation=portrait"); done
dir=smooth-$(date +%Y%m%d-%H%M%S); mkdir -p "$out"
"$gcloud" firebase test android run --project "$project" --type instrumentation --app "$apks/app-perf.apk" --test "$apks/perf-debug.apk" \
  "${devices[@]}" --timeout 20m --num-flaky-test-attempts 0 --results-dir "$dir" \
  --directories-to-pull /sdcard/Android/data/app.monarth.perftest/files/smooth 2>&1 | tee "$out/run.txt" || true
bucket=$(sed -nE 's#.*storage/browser/([^/]+)/.*#\1#p' "$out/run.txt" | head -1)
"$gcloud" storage cp -r "gs://$bucket/$dir" "$out" --project "$project"
find "$out" -name results.txt -exec cat {} +
