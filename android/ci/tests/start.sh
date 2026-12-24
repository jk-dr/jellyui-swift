#!/usr/bin/env bash
# The app starts, signs in and shows Home.
. "$(dirname "$0")/../lib.sh"
GLASS=1
fresh
launch home
wait_request /Users/AuthenticateByName
wait_request /UserViews
wait_request /Images/
sleep 5
shot home
swipe 540 1800 540 700
sleep 2
shot home-scrolled
assert_no_crash
