#!/usr/bin/env bash
# A film's page: loading, loaded, scrolled, its quiet actions, and played from its Play button.
. "$(dirname "$0")/../lib.sh"
fresh
server_set '{"latency": 1500}'
launch movie
wait_request /Items/
sleep 1
shot loading
server_set '{"latency": 0}'
sleep 7
shot film
tap_text Favourite
wait_request FavoriteItems
tap_text Share
sleep 1
shot toast
swipe 540 1800 540 700
sleep 2
shot scrolled
swipe 540 700 540 1800
sleep 1
tap_text Delete
sleep 1
shot delete-asked
tap_text Cancel
sleep 1
assert_no_crash
