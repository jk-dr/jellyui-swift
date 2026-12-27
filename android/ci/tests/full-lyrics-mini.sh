#!/usr/bin/env bash
# Lyrics over the small queue: a little smaller, the sung line whole; from line to line, from another app, and from the screen closed.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../full.sh"
fresh
full 8 4 9
shot closed
tap $QUEUE; sleep 2
for n in 1 2 3; do shot small-$n; sleep 1; done
key HOME; sleep 5
adb shell am start -n "$PKG/$ACTIVITY" -e plain 1 >/dev/null; sleep 2
shot returned
sleep 4
shot returned-later
key BACK; sleep 2
shot queue-closed
key BACK; sleep 2
tap $BAR; sleep 3
shot opened-again
assert_no_crash
