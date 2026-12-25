#!/usr/bin/env bash
# The reader as an e-reader: a download kept, bookmarks, a highlight, finding words, its settings.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../screen.sh"
. "$(dirname "$0")/../video.sh"
fresh
launch books
wait_request /Images/Primary; sleep 8
tap_text "The Lighthouse Accountant"; sleep 4
tap_text Download; wait_request /Download; see "Downloaded" 20; shot downloaded
launch downloads; sleep 6; see "The Lighthouse Accountant"; shot downloads-page
server_set '{"down": true}'      # from the phone's own copy
launch books; sleep 8; tap_text "The Lighthouse Accountant"; sleep 4
tap_text Read; wait_log 'book.*part 1/5 page 1/'; sleep 4
tap 1000 1200; sleep 2; tap 540 1200; sleep 1
tap_text "Bookmark this page"; sleep 1; shot ribbon
tap_text "Search in the book"; sleep 1; typed "back room"; wait_log 'book.*found 1$'; sleep 1; shot found
tap 540 500; wait_log 'book.*part 4/5 page 1/'; sleep 2; shot found-on-the-page
tap 540 1200; sleep 1; shot way-back
tap_like "Back to "; wait_log 'book.*part 1/5 page 2/'; sleep 1
tap 540 1200; sleep 1
tap_text "Contents, bookmarks and highlights"; sleep 1; tap_text Bookmarks; sleep 1; shot bookmarks
tap_text Highlights; sleep 1; see "Hold a word"; shot no-highlights
key BACK; sleep 1; tap 540 1200; sleep 1
# (the bar over the words is Android's own window: its button is tapped by place, second after Android's own Define, or first. Tried second first: that is Copy when there is no Define, which does no harm)
n=$(count 'book.*marks 1')
try=0
for x in 400 400 160; do
  try=$((try + 1)); hold 400 1000 900; sleep 3; shot picked-out-$try
  tap $x 885; sleep 4
  [ "$(count 'book.*marks 1')" -le "$n" ] || break
done
wait_more 'book.*marks 1' "$n" 5; sleep 1; shot highlighted
tap 540 1900; sleep 1; shot bars
tap_text "Reading settings"; sleep 1; shot settings
tap_text Grey; sleep 1; swipe 850 1687 250 1687 400; sleep 1; tap_text Casual; sleep 2; shot grey-round
swipe 540 2000 540 1500 400; sleep 1; tap_text Wide; tap_text Open; sleep 2; shot wide-open
swipe 540 2000 540 1300 400; sleep 1; tap_text "Pages left"; sleep 1; shot settings-end
tap_text Reset; sleep 2; key BACK; sleep 1; shot reset
assert_no_crash
launch books; sleep 8; tap_text "The Lighthouse Accountant"; sleep 8; shot kept   # bookmark and highlight are still there
assert_no_crash
