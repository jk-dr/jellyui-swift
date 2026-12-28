# Helpers for the full screen's tests (tests/full-*.sh), after lib.sh and player.sh. The lava behind it never stops moving, so
# Android gives no screen contents there: everything is found by its place (1080 x 2400, whichever navigation bar the phone has).
BAR="540 2010"                                            # the player bar over the tab bar
KEYS=2200                                                 # the row of four under play: mixing, lyrics, queue, share; the menu is at the top right
DJ="217 $KEYS"; LYRICS="432 $KEYS"; QUEUE="648 $KEYS"; SHARE="863 $KEYS"; MORE="988 157"

# full SECONDS SONG...: plays these songs, goes to that second and opens the full screen
full() {
  local at=$1 n; shift; n=$(grep -c "tour. full screen" "$LOG" || true)
  launch play -e songs "$(songs "$@")" -e seek "$at" -e show full; wait_said Playing "^$(song "$1") "
  for _ in $(seq 30); do [ "$(grep -c "tour. full screen" "$LOG")" -le "$n" ] || { sleep 2; return 0; }; sleep 1; done
  fail "the full screen did not open"
}
finger() { adb shell input motionevent "$1" "$2" "$3"; }  # finger DOWN|MOVE|UP X Y
# carry X1 Y1 X2 Y2: a finger goes down at the first place and slowly to the second, and stays there (finger UP lets go)
carry() { finger DOWN "$1" "$2"; local k; for k in 1 2 3 4 5 6 7 8; do finger MOVE $(($1 + ($3 - $1) * k / 8)) $(($2 + ($4 - $2) * k / 8)); done; sleep 1; }
# now_at SONG FROM TO: the app's last word on where it is lies between these seconds of this song
now_at() {
  local l; for _ in $(seq 14); do l=$(said Progress | tail -1); set -- "$1" "$2" "$3" $l; [ "${4:-}" != "$(song "$1")" ] || [ "${5:-0}" -lt "$2" ] || [ "${5:-0}" -gt "$3" ] || return 0; sleep 1; done
  fail "it is at '$l', not song $1 between $2 and $3 s"
}
