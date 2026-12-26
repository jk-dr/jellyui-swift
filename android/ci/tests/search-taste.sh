#!/usr/bin/env bash
# Search puts songs that are listened to first and disliked ones last; a playlist found or opened before has its whole menu when held.
. "$(dirname "$0")/../lib.sh"
fresh
songs() { for n in "$@"; do printf '"5%031d": %s' "${n%%=*}" "${n#*=}"; [ "$n" = "${*: -1}" ] || printf ', '; done; }
server_set "{\"scores\": {$(songs 217=99 26=2)}}"
launch search
sleep 5
tap 540 300
wait_request /Monarth/Scores
sleep 1
typed "islands"
wait_request /JellyUI/Find
sleep 3
shot ranked
read -r x _ < <(at_text "Northern Islands") || true
[ -n "${x:-}" ] && [ "$x" -lt 400 ] || fail "the song listened to is not the first: ${x:-not on screen}"
[ -z "$(at_text "Crooked Islands")" ] || fail "the disliked song is at the front"
tap_text Cancel
sleep 1
tap 540 300
typed "kitchen"
sleep 4
key BACK                                                   # the keyboard away
sleep 1
shot playlist-found
at=$(at_text "Kitchen Radio"); [ -n "$at" ] || fail "the playlist was not found"
# shellcheck disable=SC2086
hold $at
sleep 2
shot playlist-held
for w in Play Shuffle "Add to queue" "Add to playlist"; do [ -n "$(at_text "$w")" ] || fail "its menu has no $w"; done
key BACK; sleep 1
tap_text "Kitchen Radio"; sleep 4
key BACK; sleep 2
tap_text Cancel; sleep 2
shot recent
at=$(at_text "Kitchen Radio"); [ -n "$at" ] || fail "the playlist is not in the recent row"
# shellcheck disable=SC2086
hold $at
sleep 2
shot recent-held
for w in Play "Add to queue" "Remove from recent"; do [ -n "$(at_text "$w")" ] || fail "its menu in the recent row has no $w"; done
assert_no_crash
