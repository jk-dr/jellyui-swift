#!/usr/bin/env bash
# Temporary: a lighter soft edge for the word by word drawing ("3").
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
fresh
launch play -e songs "$(songs 3 1 2)" -e seek 8 -e show full -e without 3
for n in 1 2 3 4 5; do sleep 9; shot words; done
adb shell pidof "$PKG" >/dev/null || fail "the phone or the app is gone"
assert_no_crash
