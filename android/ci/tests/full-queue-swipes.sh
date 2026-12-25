#!/usr/bin/env bash
# Five songs swiped out of the queue one after another, on a phone that draws only a picture or two a second: each swipe counts, none is taken for a hold.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../full.sh"
fresh
full 5 4 9 3 1 2 6 11 12 13 14
key MEDIA_PAUSE; sleep 1
tap $QUEUE; sleep 2
swipe 1030 1100 1030 150 250; sleep 3
shot before
for n in 1 2 3 4 5; do swipe 200 490 900 490 400; sleep 3; shot after-$n; done
tap 400 490                                               # 4, then 11: the first one left after it
wait_said Playing "^$(song 11) " 15
assert_no_crash
