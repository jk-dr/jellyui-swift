#!/usr/bin/env bash
# The home screen widget: hosted for real by a debug page (its buttons work, it follows the player), and pictures of each size and state.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../screen.sh"
fresh
launch play -e songs "$(songs 1 2 3)"
wait_said Playing "^$(song 1) " 30
adb shell appwidget grantbind --package "$PKG" --user 0
adb shell am start -n "$PKG/app.monarth.android.WidgetActivity" >/dev/null
wait_log '\[widget\] hosted, updates every 0 ms' 20
wait_log '\[widget\] drawn' 60
sleep 5
shot playing
tap_like 'Pause$'                                     # (the first on the page is the real one; the pictures under it stay as drawn)
wait_said Progress "^$(song 1) [0-9]+ paused" 15
see 'Play$' 30
shot paused
tap_like 'Next$'
wait_said Playing "^$(song 2) " 20
sleep 4
tap_like 'Add to favourites$'
wait_request "FavoriteItems/$(song 2)" 15
see 'Remove from favourites$' 30
shot favourite
assert_no_crash
