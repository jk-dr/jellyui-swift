#!/usr/bin/env bash
# One swipe up from no queue: a short one opens the small queue, a long one to the top of the screen the full queue. Quick alone is not enough.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../full.sh"
fresh
full 5 4 9 3 1 2 6 11
key MEDIA_PAUSE; sleep 1
swipe 1030 1100 1030 800 250; sleep 4
shot short
launch play -e songs "$(songs 4 9 3 1 2 6 11)" -e seek 5 -e show full; sleep 12
key MEDIA_PAUSE; sleep 1
swipe 1030 1500 1030 800 80; sleep 4                      # very quick, not long: the small queue as well
shot quick
launch play -e songs "$(songs 4 9 3 1 2 6 11)" -e seek 5 -e show full; sleep 12
key MEDIA_PAUSE; sleep 1
swipe 1030 1600 1030 150 400; sleep 4
shot long
tap 400 490                                               # the full queue's second row
wait_said Playing "^$(song 9) " 15
assert_no_crash
