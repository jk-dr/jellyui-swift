#!/usr/bin/env bash
# A song's own equaliser, from the full screen's menu: turned on, a slider pulled up, kept after a restart.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../full.sh"
. "$(dirname "$0")/../screen.sh"
fresh
own() { full 1 4 9; key MEDIA_PAUSE; sleep 2; tap_text "More"; sleep 1; tap_text "Equaliser"; see "Custom for this song" 10; sleep 1; }
own
see "The equaliser in Settings is off.*"
tap_text "Custom for this song"
see "Preset"; sleep 1
b=$(at "Preset"); y=${b#* }
swipe 170 $((y + 330)) 170 $((y + 200)) 500; sleep 1
see "Your own"
shot song-equaliser
tap_text "Done"; sleep 1; unseen "Preset"
adb shell am force-stop "$PKG"
own
see "Your own"
assert_no_crash
