#!/usr/bin/env bash
# The player bar: its menu, a tap and a swipe up open the full screen, a swipe that turned back doesn't, back closes it.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../full.sh"
fresh
launch play -e songs "$(songs 4 12 5)"
wait_said Playing "^$(song 4) "
sleep 3
shot bar
hold $BAR 900; sleep 1
shot menu
key BACK; sleep 1
carry 300 2010 300 1700; finger MOVE 300 1900; finger MOVE 300 2000; finger UP 300 2005; sleep 2
shot turned-back-stays-closed
tap 300 2010; sleep 3
wait_log "player.*open"
shot opened
key BACK; sleep 2
shot closed
swipe 300 2010 300 1300 250; sleep 3
shot swiped-open
swipe 1030 700 1030 1700 250; sleep 2
shot swiped-shut
key MEDIA_NEXT; wait_said Playing "^$(song 12) "; sleep 2
shot long-title-bar
key MEDIA_NEXT; wait_said Playing "^$(song 5) "; sleep 2
shot next-colour
assert_no_crash
