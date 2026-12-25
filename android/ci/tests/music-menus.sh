#!/usr/bin/env bash
# A song's menu: from its three dots and by holding the row; favourite, delete (asked first), playlists.
. "$(dirname "$0")/../lib.sh"
fresh
launch music
wait_request /JellyUI/RecentAlbums
sleep 6
scroll_to "Test Signals"
tap_text "Test Signals"
sleep 4
scroll_to "More for Two Voices"
tap_text "More for Middle Hush"
sleep 1
shot song-menu
tap_text "Add to playlist"
sleep 1
shot song-playlists
tap_text "Kitchen Radio"
wait_request /Playlists/
sleep 1
hold 400 1500 900
sleep 1
shot held
key BACK
sleep 1
tap_text "More for Two Voices"
sleep 1
tap_text "Delete from storage"
sleep 1
shot delete-ask
tap_text Delete
sleep 3
shot deleted
tap_text "More for Line By Line"
sleep 1
tap_text "Go to artist"      # the page of the song's artist
sleep 3
shot artist
assert_no_crash
