#!/usr/bin/env bash
# With the server gone: libraries as last seen, a film that can't be downloaded, a page never opened.
. "$(dirname "$0")/../lib.sh"
fresh
launch movies
sleep 6
launch movie
sleep 6
server_set '{"down": true}'
launch movies
sleep 12
shot movies
swipe 540 1900 540 700
sleep 2
shot movies-scrolled
launch movie
sleep 12
shot film
launch show
sleep 12
shot show-never-opened
server_set '{"down": false}'
sleep 12
shot back-online
assert_no_crash
