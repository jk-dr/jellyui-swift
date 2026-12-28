#!/usr/bin/env bash
# The row under play: mixing, lyrics, queue, share. The first two fill in while they are on; mixing is the Crossfade setting; share lists
# where the song can play. On a server that doesn't mix, the first is not there.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../full.sh"
fresh
full 5 4 9 3
key MEDIA_PAUSE; sleep 1
shot both-on
tap $DJ; sleep 2; shot mixing-off
tap $LYRICS; sleep 3; shot both-off
tap $LYRICS; sleep 2; tap $DJ; sleep 2; shot both-on-again
tap $SHARE; sleep 2; shot share
[ -n "$(at_text "Speakers and headphones")" ] || fail "share does not list the speakers"
key BACK; sleep 1
tap $QUEUE; sleep 3; shot queue
server_set '{"mix":false}'
full 5 4 9 3
key MEDIA_PAUSE; sleep 1
shot no-mixing
tap 288 $KEYS; sleep 3; shot no-mixing-lyrics
assert_no_crash
