# What the video tests share. After lib.sh:  . "$(dirname "$0")/../video.sh"      Coordinates are for the phone on its side: 2400 x 1080.
film() { printf 'f1%030d' "$1"; }                               # the pretend server's film number N
episode() { printf 'e9%030d' $(($1 * 10000 + $2 * 100 + $3)); } # show, season, episode
count() { grep -Ec -- "$1" "$LOG" || true; }
# wait_more PATTERN BEFORE [SECONDS]: until more than BEFORE lines match
wait_more() {
  for _ in $(seq "${3:-30}"); do [ "$(count "$1")" -gt "$2" ] && return; sleep 1; done
  fail "no new line within ${3:-30} s: $1"
}
# play ROUTE: opens it, waits for its picture, and puts away the card of hints shown the first time
play() {
  local n; n=$(count '\[video\] playing')
  launch "$1"
  wait_more '\[video\] playing' "$n" "${2:-60}"
  sleep 2
}
pause() { local n; n=$(count '\[video\] paused'); key MEDIA_PAUSE; wait_more '\[video\] paused' "$n" 10; sleep 1; } # its controls then stay up
shut() { tap 1200 330; sleep 1; }                               # a tap on the picture closes what the bar has open
seek_bar() { tap "$1" 869; }                                    # the seek bar, with the controls up
