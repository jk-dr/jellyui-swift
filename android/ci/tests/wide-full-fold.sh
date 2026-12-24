#!/usr/bin/env bash
# The full screen player half open, like a book and like a laptop (as the emulator does not fold, the app is told it is).
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../screen.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../full.sh"
fresh
. "$(dirname "$0")/../wide.sh"
press() { key MEDIA_PAUSE; sleep 2; tap_text "$1"; sleep 1; key MEDIA_PLAY; sleep 2; }
# half BOOK|TABLE: the full screen with the lyrics, the queue, and neither
half() {
  local n; n=$(grep -c "tour. full screen" "$LOG" || true)
  launch play -e songs "$(songs 4 9 3 1 2 6)" -e seek 4 -e show full -e fold "$1"
  for _ in $(seq 40); do [ "$(grep -c "tour. full screen" "$LOG" || true)" -le "$n" ] || break; sleep 1; done
  sleep 4; shot "$1-lyrics"
  press "Open queue"; shot "$1-queue"
  press "Close queue"; press "Lyrics"; shot "$1-neither"
  press "Lyrics"
  assert_no_crash
}
unfolded; half table
sideways; half book
# Back: the queue first, then the screen
press "Open queue"; key BACK; sleep 2; shot book-back
key MEDIA_PAUSE; sleep 2; see "Open queue"
key BACK; sleep 3; shot book-closed; see "Open the player"
assert_no_crash
