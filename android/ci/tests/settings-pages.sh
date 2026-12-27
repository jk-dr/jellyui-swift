#!/usr/bin/env bash
# Every page of Settings, its search, and that choices are kept.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../screen.sh"
fresh
launch settings
see "Search settings" 30
sleep 2
shot first
tap_text "Search settings"
typed "skip"
sleep 1
see "Intros"
shot search
tap_text "Clear"
typed "zzz"
see "No setting called"
shot search-none
tap_text "Clear"
typed "pass"
keyboard_away
tap_text "Password"          # a hit opens the page it is on
see "Change password"
shot search-opened
for p in account home playback subtitles music downloads photos storage about; do
  launch "settings-$p"
  sleep 5
  shot "$p"
  swipe 540 1800 540 700
  sleep 1
  shot "$p-end"
  assert_no_crash
done

launch settings-playback
see "Quality on Wi-Fi" 20
tap_text "Quality on Wi-Fi"
see "6 Mbps"
shot quality-menu
tap_text "6 Mbps"
sleep 1
tap_text "Skip back, more"
tap_text "Play next episode"
sleep 1
shot playback-changed
launch settings-subtitles
see "Text size, more" 20
tap_text "Text size, more"
tap_text "Text size, more"
tap_text "Bold text"
tap_text "Dark background"
sleep 1
shot subtitles-changed
launch settings
sleep 4
shot first-changed           # Playback says 6 Mbps
launch settings-playback     # kept after a restart
see "Skip back, 15 s" 20
assert_no_crash
# how many mixes the server keeps: a number below what it has asks first
launch settings-music
see "Mixes kept" 20
shot mixes-kept
tap_text "Mixes kept"
see "250"
tap_text "250"
see "Keep only 250 mixes?" 10
shot mixes-ask
tap_text "Remove"
see ".*245 on your server.*" 10
shot mixes-set
assert_no_crash
# the equaliser: a preset, and a slider pulled up
launch settings-music
see "Equaliser" 20
swipe 540 1500 540 700 600; sleep 1
tap_text "Equaliser"
see "Preset" 10
tap_text "Preset"
tap_text "Bass boost"
see "Bass boost"
sleep 1; shot equaliser
launch settings-music        # kept after a restart
swipe 540 1500 540 700 600; sleep 1
see "Bass boost" 20
assert_no_crash
