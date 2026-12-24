#!/usr/bin/env bash
# The bell and its panel: the count, every kind of line, requests answered, closing, errors, no connection.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../screen.sh"
fresh
launch home
wait_request /JellyUI/Notifications
wait_request /ScheduledTasks
sleep 3
shot bell
see "Notifications, "
tap_like "Notifications, "
sleep 2
see "Approve"
shot panel
tap_text "Approve"
wait_request /approve
sleep 1
tap_text "Deny"
wait_request /decline
sleep 1
shot answered
swipe 540 1900 540 700
sleep 1
shot scrolled
tap_text "Close"
sleep 1
unseen "Approve"
shot seen                    # no count any more
tap_text "Notifications"
sleep 1
server_set '{"fail": {"/JellyUI/Requests/": 500}}'
tap_text "Approve"
see "Could not approve"
shot error
swipe 540 900 540 2000 250   # pulled down from its top: closes
sleep 1
unseen "Approve"
shot pulled-away
tap_text "Notifications"
sleep 1
key BACK
sleep 1
unseen "Approve"
assert_no_crash

server_set '{"down": true}'
tap_text "Notifications"
see "Come back online" 20
shot offline
assert_no_crash
