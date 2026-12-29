#!/usr/bin/env bash
# The debug log of a person's phone: what the phone is, the time, a hold-up, a crash, a freeze, being killed; and never the server's address.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../screen.sh"
fresh
kept() { adb exec-out run-as "$PKG" cat files/debug.log 2>/dev/null; }
shared() { adb exec-out run-as "$PKG" cat cache/share/monarth-log.txt 2>/dev/null; }
# has WHAT PATTERN: waits until the log kept on the phone has it
has() { for _ in $(seq 25); do [ "$(kept | grep -cE "$2")" -eq 0 ] || return 0; sleep 1; done; kept | tail -40; fail "the log has no $1"; }

launch holdup
has "date" "\[app\] start, 20[0-9-]+ [0-9:]+ [+-]"
has "hold-up" "\[slow\] [0-9]+ ms on settings"
key HOME; has "sum of the pictures" "\[slow\] [0-9]+ pictures drawn"
assert_no_crash

# killed without a word, the app in front: what it had logged is kept
launch home; sleep 14
adb shell run-as "$PKG" kill -9 "$(adb shell pidof "$PKG")"; sleep 3
launch home
has "kill" "\[ended\] .*killed \(signal 9\)"

# a crash (one made by Android), with where it was
adb shell am crash "$PKG"; sleep 4; key BACK
[ "$(kept | grep -c "\[crash\]")" -gt 0 ] || fail "the crash is not kept"
launch home
has "end by a crash" "\[ended\] .*: crashed"

# a freeze: Android ends the app once a touch has waited 5 s
launch freeze; sleep 3
for _ in 1 2 3; do tap 540 1200; sleep 1; done
for _ in $(seq 40); do [ -n "$(adb shell pidof "$PKG")" ] || break; sleep 1; done
launch settings-about
has "freeze" "\[ended\] .*: froze"
has "place of the freeze" "Tour"

see "Share debug log" 20; tap_text "Share debug log"; sleep 5; shot share
shared | head -8
[ "$(shared | grep -cE "^Monarth 1\.0\.0 \([0-9]+, [0-9a-f]{8}\), installed 20")" -eq 1 ] || fail "the app's version is not in it"
[ "$(shared | grep -cE ", Android [0-9]+ \([0-9]+\)")" -eq 1 ] || fail "the phone is not in it"
[ "$(shared | grep -c "10\.0\.2\.2")" -eq 0 ] || fail "the server's address is in it"
