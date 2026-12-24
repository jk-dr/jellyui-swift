#!/usr/bin/env bash
# A PDF, a comic, a kind that can't be opened, and the orders of the library.
. "$(dirname "$0")/../lib.sh"
fresh
launch books
wait_request /Images/Primary
sleep 8
tap_text "The Cloud Repair Manual"; sleep 4
tap_text Read; wait_log 'book.*open pdf at 1/8'; sleep 4; shot pdf
swipe 900 1200 150 1200 200; sleep 2; shot pdf-next
adb shell "input tap 540 900 & sleep 0.12; input tap 540 900; wait"; sleep 3; shot pdf-zoomed
adb shell "input tap 540 900 & sleep 0.12; input tap 540 900; wait"; sleep 2
tap 540 1200; sleep 1; tap_text "Text and colours"; sleep 1; tap_text Sepia; sleep 1; shot pdf-sepia
key BACK; sleep 1; key BACK; sleep 2; shot pdf-closed
tap_text Continue; wait_log 'book.*open pdf at 2/8'; sleep 3; shot pdf-again
key BACK; sleep 2; key BACK; sleep 2
swipe 540 1700 540 900; sleep 2; shot library
tap_text "Captain Turnip Rides Again"; sleep 4
tap_text Read; wait_log 'book.*open cbz at 1/10'; sleep 1; shot comic-bars; sleep 3; shot comic
tap 1040 1200; sleep 2; tap 1040 1200; sleep 2; shot comic-third
adb shell "input tap 540 900 & sleep 0.12; input tap 540 900; wait"; sleep 3; shot comic-zoomed
key BACK; sleep 2; key BACK; sleep 2
swipe 540 1700 540 700; sleep 2
tap_text "An Unreadable Volume"; sleep 4; tap_text Read; sleep 2; shot unreadable
tap_text OK; sleep 1; tap_text "Mark finished"; sleep 2; shot finished
key BACK; sleep 2; shot library-after
assert_no_crash
