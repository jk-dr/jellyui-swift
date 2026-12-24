#!/usr/bin/env bash
# The editor for each kind, top to bottom, the date and status choices, and leaving with changes.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../screen.sh"
fresh
for k in movie show episode song album; do
  launch "edit-$k"
  see "Change picture" 25
  sleep 2
  shot "$k"
  swipe 60 1900 60 600
  sleep 1
  shot "$k-more"
  swipe 60 1900 60 500
  sleep 1
  shot "$k-end"
  assert_no_crash
done

launch edit-show
see "Change picture" 25
reach "Release date"
tap_like "Release date, "
sleep 2
shot date
tap_text "Cancel"
sleep 1
reach "Status"
tap_like "Status, "
sleep 1
shot status
tap_text "Unreleased"
sleep 3
key BACK                     # something changed: asked first
see "Discard your changes"
shot discard
tap_text "Keep editing"
sleep 1
see "Cancel"
tap_text "Cancel"
see "Discard your changes"
tap_text "Discard"
sleep 1
unseen "Change picture"
assert_no_crash
