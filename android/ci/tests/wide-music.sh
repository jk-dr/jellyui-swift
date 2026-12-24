#!/usr/bin/env bash
# A tablet both ways: Music, an album, an artist, a playlist, Discover, with a song playing.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../screen.sh"
fresh
. "$(dirname "$0")/../wide.sh"
tablet
for r in music album; do launch $r; sleep 8; shot $r-upright; sideways; shot $r-sideways; upright; done
sideways
tap_text "Play"
sleep 4; shot album-playing
down 1; shot album-scrolled
for r in artist playlist discover-music discover-movies; do launch $r; sleep 8; shot $r-sideways; done
assert_no_crash
