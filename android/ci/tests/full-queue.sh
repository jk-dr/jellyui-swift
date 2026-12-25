#!/usr/bin/env bash
# The queue: small, full, a row tapped, swiped out, held for its menu, carried to another place, and closed.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../full.sh"
fresh
full 5 4 9 3 1 2 6 11 12 13 14
key MEDIA_PAUSE; sleep 1                                 # (a slow phone takes longer over this than the song lasts)
tap $QUEUE; sleep 2
shot small
swipe 1030 1100 1030 150 250; sleep 3
shot full
swipe 200 490 900 490 400; sleep 2                       # song 9 out
shot one-removed
hold 400 490 1500; sleep 4                               # (a phone this slow puts the menu up seconds later)
shot menu
key BACK; sleep 4                                        # (its menu gone, or that takes the finger)
finger DOWN 400 490; sleep 4; for y in 520 560 620 680 720; do finger MOVE 400 $y; done; sleep 1
shot carried
finger UP 400 720; sleep 2                                # song 3 one row down: 4, 1, 3
shot put-down
tap 400 490                                               # the row under the playing one
wait_said Playing "^$(song 1) " 15
sleep 2
shot tapped
tap 975 2244; sleep 2
shot closed-by-x
tap $QUEUE; sleep 2
tap 400 1905
wait_said Playing "^$(song 3) " 15
sleep 1
shot small-tapped
swipe 540 1750 540 2350 500; sleep 2                      # up to the songs before it, then past the top
swipe 540 1750 540 2350 500; sleep 2
shot pulled-shut
tap $QUEUE; sleep 2
key BACK; sleep 2
shot back-closes-the-queue
key BACK; sleep 2
shot back-closes-the-screen
[ "$(said Playing | grep -c "^$(song 9) ")" -eq 0 ] || fail "the removed song played"
assert_no_crash
