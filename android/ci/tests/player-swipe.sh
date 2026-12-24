#!/usr/bin/env bash
# Swiped away while playing, the music plays on; swiped away while paused, the notification goes too.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
swipe_away() {
  local t
  t=$(adb shell am stack list | grep "$PKG" | grep -Eo 'taskId=[0-9]+' | head -1 | cut -d= -f2) || true
  [ -n "$t" ] || fail "no task to swipe away"
  adb shell am stack remove "$t"
}
fresh
launch play -e songs "$(songs 1 2)"
wait_said Progress "^$(song 1) " 30
key HOME
swipe_away
n=$(said Progress | wc -l); sleep 25
[ "$(said Progress | wc -l)" -gt "$n" ] || fail "the music stopped when the app was swiped away"
has_notification || fail "the notification went while playing"
key MEDIA_PAUSE
launch music
sleep 6
key MEDIA_PLAY
wait_said Progress "^$(song 1) [3-5][0-9] on" 40
key MEDIA_PAUSE
sleep 2
key HOME
swipe_away
sleep 4
! has_notification || fail "the notification stayed after a paused app was swiped away"
