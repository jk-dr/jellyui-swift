#!/usr/bin/env bash
# Episodes: the list, skipping the intro, the next-episode card, the next one starting by itself.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../video.sh"
fresh
play "play-$(episode 1 1 4)"
tap 1200 540
sleep 8
shot skip-intro
tap_text "Skip Intro"
wait_log 'skipped Intro' 5
pause
shot episode-controls
tap_text Episodes; sleep 3; shot episodes
tap_text "Season 2"; sleep 2; shot season
shut
n=$(count '\[video\] playing')
key MEDIA_PLAY; wait_more '\[video\] playing' "$n"
seek_bar 2180
wait_log 'next card' 20
sleep 3; shot next-card
wait_request "/Items/$(episode 1 1 5)/PlaybackInfo" 30
wait_request /Sessions/Playing/Stopped
sleep 6; shot next-episode
assert_no_crash
