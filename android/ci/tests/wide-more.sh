#!/usr/bin/env bash
# A tablet on its side: the rail, Settings in two parts, search, the notifications at the side, the editor in the middle, photos and books.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../screen.sh"
fresh
. "$(dirname "$0")/../wide.sh"
tablet; sideways
launch settings; sleep 6; shot settings
tap_text Playback; sleep 2; shot settings-playback
see "Quality on Wi-Fi"; see "Search settings"      # the page, and the list beside it
tap_text Subtitles; sleep 2; shot settings-subtitles; unseen "Quality on Wi-Fi"
upright; see "This is how subtitles look|Look"; shot settings-upright
sideways; see "Search settings"
launch home; sleep 6
tap_text "Choose a library"; sleep 1; shot switcher
tap_text Music; sleep 5; shot switched
tap_like "Notifications"; sleep 3; shot notifications
tap_text Close; sleep 2; shot notifications-gone
launch edit-movie; sleep 6; shot editor
upright; shot editor-upright; sideways
launch search; sleep 6; shot search
tap $(box); sleep 1; typed "the"; sleep 5; keyboard_away; sleep 1; shot results
down 1; shot results-scrolled
for r in photos books book; do launch $r; sleep 8; shot $r; done
assert_no_crash
