#!/usr/bin/env bash
# Changing the password, Quick Connect, sharing the log, reset, clearing pictures, signing out.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../screen.sh"
fresh
launch settings-account
see "Change password" 30
tap_text "Change password"
see "Current password"
shot password
tap_text "Current password"; typed "wrong"
tap_text "New password"; typed "other"
tap_text "Repeat new password"; typed "different"
keyboard_away
tap_text "Save"
see "The new passwords do not match"
shot password-mismatch
tap_text "New password"; key MOVE_END; for _ in 1 2 3 4 5; do key DEL; done; typed "different"
keyboard_away
tap_text "Save"
see "The current password is wrong"
tap_text "Current password"; key MOVE_END; for _ in 1 2 3 4 5; do key DEL; done; typed "demo"
keyboard_away
tap_text "Save"
see "Password changed" 10
shot password-changed

tap_text "Quick Connect"
see "Enter the code"
shot quick-connect
tap_text "Code"; typed "999999"; tap_text "Sign it in"
see "That code was not found"
tap_text "Quick Connect"; see "Enter the code"
tap_text "Code"; typed "123456"; tap_text "Sign it in"
see "Device signed in"
assert_no_crash

launch settings-about
see "Share debug log" 20
tap_text "Share debug log"
sleep 4
shot share
key BACK
sleep 1
reach "Reset all settings"
tap_text "Reset all settings"
see "Every setting goes back"
shot reset
tap_text "Reset"
see "All settings are back"
assert_no_crash

launch notifications         # (its pictures are what there is to clear)
sleep 8
launch settings-storage
sleep 5
reach "Clear pictures and lyrics"
tap_text "Clear pictures and lyrics"
see "They load again"
shot clear-ask
tap_text "Clear"
sleep 2
shot cleared

launch settings-account
see "Change password" 20
reach "Sign out"
tap_text "Sign out"
sleep 1
shot sign-out
tap_text "Sign out"          # (the button of the question: it is the only window now)
wait_request /Sessions/Logout
sleep 2
shot signed-out
assert_no_crash
