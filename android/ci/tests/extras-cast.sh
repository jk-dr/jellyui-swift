#!/usr/bin/env bash
# Chromecast with no Chromecast: nothing is found, no button shows, nothing breaks; the film and the music play on the phone.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../video.sh"
. "$(dirname "$0")/../screen.sh"
fresh
launch cast
wait_log 'cast: near false, on false' 40
play "play-$(film 1)"
pause
shot film
[ -z "$(at 'Play on$')" ] || fail "a cast button with nothing to cast to"
launch nowplaying
sleep 6
shot music
assert_no_crash
