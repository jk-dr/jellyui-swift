#!/usr/bin/env bash
# Search while the server is still answering, and with it gone: what is on the phone (a downloaded film) shows, and stays in its place.
. "$(dirname "$0")/../lib.sh"
fresh
launch movie
sleep 6
tap_text Download
wait_log '\[download\].*done' 90
# what the phone has shows first; the server's answer goes in around it without moving it
server_set '{"slowFind": 14}'
launch search
sleep 6
tap 540 300; sleep 1
typed "c"; sleep 3
shot phone-first
was=$(at_text "A Clock for Winter"); [ -n "$was" ] || fail "the saved film did not show before the server answered"
[ -z "$(at_text "Copper Wolves")" ] || fail "the server had answered already"
sleep 13
shot server-too
[ -n "$(at_text "Copper Wolves")" ] || fail "the server's finds did not show"
now=$(at_text "A Clock for Winter"); [ "$was" = "$now" ] || fail "the saved film moved: $was, then $now"
server_set '{"slowFind": 0}'
server_set '{"down": true}'
launch search
sleep 12
shot empty
tap 540 300
sleep 1
typed "clock"
sleep 2
shot saved-only
assert_no_crash
