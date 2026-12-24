#!/usr/bin/env bash
# A download stopped half way: nothing of it stays. Then one that is carried on after the app was ended.
. "$(dirname "$0")/../lib.sh"
fresh
server_set '{"videoBps": 60000}'
launch movie
sleep 6
at=$(at_text Download)
[ -n "$at" ] || fail "no Download button"
# shellcheck disable=SC2086
tap $at
sleep 6
shot downloading
# shellcheck disable=SC2086
tap $at
sleep 1
shot asked
tap_text "Stop download"
sleep 3
shot stopped
left=$(adb shell run-as "$PKG" ls files/Offline | tr -d '\r' | grep -v downloads.json || true)
[ -z "$left" ] || fail "left behind: $left"
# shellcheck disable=SC2086
tap $at
sleep 6
adb shell am force-stop "$PKG"
part=$(adb shell run-as "$PKG" ls -l files/Offline | grep '\.part' || true)
[ -n "$part" ] || fail "no part kept: nothing to carry on from"
server_set '{"videoBps": 0}'
launch downloads
sleep 3
shot carrying-on
wait_log '\[download\].*done' 90
sleep 2
shot done
assert_no_crash
