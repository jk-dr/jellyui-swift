#!/usr/bin/env bash
# An endless queue asks for more songs as it runs low, and never plays one twice.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
fresh
launch play -e songs "$(songs 1 2)" -e more downloads
wait_said Playing "^$(song 1) "
sleep 4
for _ in $(seq 56); do key MEDIA_NEXT; sleep 0.7; done  # past the first 50 it was given
sleep 4
all=$(said Playing | awk '{print $1}' | wc -l); different=$(said Playing | awk '{print $1}' | sort -u | wc -l)
say "$all songs, $different different"
[ "$all" -ge 50 ] || fail "the queue ran out after $all songs"
[ "$all" -eq "$different" ] || fail "a song came twice"
assert_no_crash
