#!/usr/bin/env bash
# The full screen player on a tablet and a folding phone: beside the lyrics or the queue, in a column, parted at the fold, and kept as it was when the window changes.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../screen.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../full.sh"
fresh
. "$(dirname "$0")/../wide.sh"
# (Android gives the screen's contents only while nothing moves: the song is paused to find a button by its name, then goes on)
press() { key MEDIA_PAUSE; sleep 2; tap_text "$1"; sleep 1; key MEDIA_PLAY; sleep 2; }
paused_see() { key MEDIA_PAUSE; sleep 2; see "$1" 25; key MEDIA_PLAY; sleep 1; }
# whole NAME...: these are on screen, not cut off by its edge
whole() {
  local b h
  for b in "$@"; do h=$(nodes "if t == '$b': print(y2 - y1)"); [ "${h:-0}" -ge 60 ] || fail "cut off, or not there: $b (${h:-0} px)"; done
}
keys_whole() { key MEDIA_PAUSE; sleep 2; whole Shuffle Previous Play Next "Repeat off" Lyrics "${1:-Open queue}" More "Song position"; key MEDIA_PLAY; sleep 1; }

tablet
full 4 4 9 3 1 2 6 11 12 13 14; shot upright-lyrics
press "Open queue"; shot upright-queue
# turned with the queue open: it is beside the player, the same song goes on
sideways; shot sideways-queue; paused_see "Close queue"
press "Lyrics"; shot sideways-lyrics
press "Lyrics"; shot sideways-neither
keys_whole
press "Lyrics"
# a folding phone shut, opened, and shut again
upright; folded; shot folded; unfolded; shot unfolded; folded
[ "$(said Playing | grep -c "^$(song 4) ")" -eq 1 ] || fail "the song began again when the window changed"
# a low window (the phone's part of a split screen), then a tablet's
size 1080x1100 420; shot low; keys_whole
size 1200x1920 320; sideways; shot sideways-low; keys_whole
assert_no_crash
# a swipe down over the cover closes it
swipe 400 200 400 1000 200; sleep 1; key MEDIA_PAUSE; sleep 2; shot swiped-down; see "Open the player"
upright; folded
assert_no_crash
