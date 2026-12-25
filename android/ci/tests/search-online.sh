#!/usr/bin/env bash
# Search: before typing, results as typed, rows found online, recent ones, "did you mean", and Cancel.
. "$(dirname "$0")/../lib.sh"
fresh
launch search
wait_request /JellyUI/Home
sleep 5
shot empty
swipe 540 1900 540 700
sleep 1
shot trending
swipe 540 700 540 2000
sleep 1
tap 540 300
sleep 1
shot keyboard
typed "winter"
wait_request /JellyUI/Find
sleep 3
shot results
key ENTER
sleep 1
shot results-full
[ "$(requests /Search/Hints)" = 0 ] || fail "typing went online"
tap_text "Look for more Movies online"
sleep 0.3
shot looking
wait_request /Search/Hints
sleep 3
shot found-online
swipe 540 1500 540 900 600; sleep 1      # clear of the tab bar
tap_text "Look for more Music online"
sleep 4
shot songs-online
swipe 540 900 540 1700 600; sleep 1
tap_text "A Clock for Winter"
sleep 5
shot film
key BACK
sleep 2
shot back-in-place
tap_text Cancel
sleep 2
shot recent
tap 540 300
typed "lantrn tide"
wait_request /JellyUI/Suggest
sleep 2
shot did-you-mean
key BACK
sleep 1
shot after-back
launch search; sleep 5; tap 540 300; sleep 1
typed "lighthouse"; wait_request /JellyUI/Find; sleep 3; shot books
tap_text "The Lighthouse Accountant"; sleep 4; shot book-page
at_text Read | grep -q . || fail "the book's page did not open"
assert_no_crash
