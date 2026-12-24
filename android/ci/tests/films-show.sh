#!/usr/bin/env bash
# A show's page: buttons, seasons, episodes, another season, scrolled to its end.
. "$(dirname "$0")/../lib.sh"
fresh
launch show
wait_request /Episodes
sleep 6
shot show
swipe 540 1900 540 700
sleep 2
shot cast
swipe 540 1900 540 500
sleep 2
shot episodes
swipe 540 2000 540 300
swipe 540 2000 540 300
sleep 2
shot end
assert_no_crash
