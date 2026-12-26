#!/usr/bin/env bash
# The buttons and the progress bar: seek, previous starts the song again, next, repeat, shuffle, the menu and its favourite.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
. "$(dirname "$0")/../full.sh"
fresh
full 30 4 9 3
shot controls
tap 700 1880; sleep 1                                     # about two thirds along the bar
shot sought
now_at 4 35 59
tap 340 2050; sleep 1                                     # previous: back to the start, playing
now_at 4 0 14
tap 740 2050
wait_said Playing "^$(song 9) " 15
tap 340 2050; sleep 1; tap 340 2050                       # twice: the song before
now_at 4 0 14
tap 975 2050; sleep 1
shot repeat-all
tap 975 2050; sleep 1
shot repeat-one
tap $MORE; sleep 1
shot menu
tap 500 1560                                              # Add to favourites, third in the menu
wait_request FavoriteItems 10
tap $MORE; sleep 1
shot menu-favourite
assert_no_crash
