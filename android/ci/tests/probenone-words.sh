#!/usr/bin/env bash
# Temporary: which part of the word by word drawing GitHub's phones can't take (left out here: "tgl").
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
fresh
launch play -e songs "$(songs 3 1 2)" -e seek 8 -e show full -e without tgl
sleep 45
shot words
adb shell pidof "$PKG" >/dev/null || fail "the phone or the app is gone"
assert_no_crash
