#!/usr/bin/env bash
# A song's own equaliser, from the full screen's menu: a dot of the curve pulled up, kept by the account: also there after the app's
# own things are wiped (a new phone), and gone again with Reset.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../full.sh"
. "$(dirname "$0")/../screen.sh"
fresh
own() { full 1 4 9; key MEDIA_PAUSE; sleep 2; tap_text "More"; sleep 1; tap_text "Equaliser"; see "Preset" 10; sleep 1; }
own
see "Flat"; unseen "Reset"
b=$(at "400"); x=${b% *} y=${b#* }                          # the third band, its dot well above its name
swipe "$x" $((y - 300)) "$x" $((y - 450)) 500; sleep 1
see "Your own"; see "Reset"
shot song-equaliser
sleep 3; wait_request /DisplayPreferences/monarth-eq
sleep 2
adb shell am force-stop "$PKG"; adb shell pm clear "$PKG" >/dev/null; sleep 3
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true
own
see "Your own"
tap_text "Reset"; sleep 1
see "Flat"; unseen "Reset"
assert_no_crash
