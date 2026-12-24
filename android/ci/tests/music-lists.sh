#!/usr/bin/env bash
# An album, a playlist, Favourites, a mix and an artist, each opened from its tile, with their menus.
. "$(dirname "$0")/../lib.sh"
fresh
launch album
sleep 6
shot album
tap_text More
sleep 1
shot album-menu
tap_text "Add all to playlist"
sleep 1
shot album-playlists
tap_text "New playlist…"
sleep 2
typed "Road songs"
sleep 1
shot new-playlist
tap_text Create
wait_request /Playlists
sleep 3
swipe 540 1900 540 700 500
sleep 1
shot album-songs
key BACK
launch music
sleep 7
shot music-new-playlist
tap_text Favourites
sleep 0.15
shot favourites-opening
wait_request /JellyUI/Favourites
sleep 3
shot favourites
swipe 540 700 540 1700 500           # a pull closes a page that grew from its tile
sleep 2
shot favourites-closed
swipe 900 800 350 800 300
sleep 1
tap_text "Everything Loud"
sleep 4
shot playlist
for _ in 1 2 3 4; do swipe 540 1900 540 500 200; done
sleep 1
shot playlist-end
key BACK
launch artist
sleep 8
shot artist
swipe 540 1900 540 600 500
sleep 1
shot artist-songs
assert_no_crash
