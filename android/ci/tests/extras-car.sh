#!/usr/bin/env bash
# What a car lists and plays, asked for as a car asks (a media browser on the app's own service; see TourExtras.kt).
. "$(dirname "$0")/../lib.sh"
fresh
launch car
wait_log 'car: done' 120
grep -o 'car: .*' "$LOG" | sort -u | head -60
wait_log 'car: tabs Home, Library, On this phone' 1
wait_log 'car: groups Quick Play' 1
wait_log 'car: home has [1-9]' 1
wait_log 'car: library has 4' 1
for l in playlists albums artists; do wait_log "car: $l has [1-9]" 1; done
wait_log 'car: cover read, address hidden: true' 1
wait_log 'car: tapped plays true, queue ([2-9]|[1-9][0-9])' 1
wait_log 'car: search 0, found [1-9]' 1
wait_log 'car: said plays true, asked "([^"]+)", album "\1"' 1
shot said
assert_no_crash
