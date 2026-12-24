#!/usr/bin/env bash
# The icon's long-press menu (Shuffle, Search, Downloads): signed out, with the app closed, and while it runs.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../video.sh"
shortcut() { adb shell am start -n "$PKG/app.monarth.android.ShortcutActivity" -a "app.monarth.android.$1" >>"$OUT/launch.txt" 2>&1; }
fresh
shortcut SHUFFLE                                      # signed out: only the sign-in page
wait_log '\[shortcut\] shuffle: signed out' 30
sleep 3
shot signed-out
assert_no_crash
[ "$(adb shell dumpsys shortcut | grep -Ec 'id=(shuffle|search|downloads)')" -ge 3 ] || fail "Android does not list the three shortcuts"

launch home                                           # signs in
wait_request /UserViews
sleep 4
for s in SEARCH:search DOWNLOADS_PAGE:downloads SHUFFLE:shuffle; do
  adb shell am force-stop "$PKG"                      # each from a closed app
  sleep 1
  n=$(count "\[shortcut\] ${s#*:}\$")
  shortcut "${s%:*}"
  wait_more "\[shortcut\] ${s#*:}\$" "$n" 30
  sleep 6
  shot "cold-${s#*:}"
  assert_no_crash
done
wait_said Playing . 30

pid=$(adb shell pidof "$PKG")                         # and with the app running, the full player open over the page
n=$(count '\[shortcut\] downloads$')
adb shell am start -n "$PKG/$ACTIVITY" -a app.monarth.android.PLAYER >/dev/null
sleep 3
shot player
shortcut DOWNLOADS_PAGE
wait_more '\[shortcut\] downloads$' "$n" 15
sleep 3
shot warm-downloads
[ "$(adb shell pidof "$PKG")" = "$pid" ] || fail "the app was started again"
[[ $(playing_state) == *PLAYING* || $(playing_state) == *3* ]] || fail "the music stopped: $(playing_state)"
assert_no_crash
