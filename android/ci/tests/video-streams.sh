#!/usr/bin/env bash
# The ways a film opens: converted, with picture subtitles, one that does not play as it is, live television, not in the library yet.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../video.sh"
fresh
play "play-$(film 2)"
wait_request master.m3u8
tap 1200 540; sleep 4; tap 1200 330; sleep 1; shot converted
play "play-$(film 3)"
wait_log 'sub 6' 5
pause; tap_text Subtitles; sleep 1; shot picture-subtitles
play "play-$(film 39)"
wait_log 'convert 1' 5
shot fallback
play "play-$(film 4)"
pause; adb shell input swipe 600 869 1700 869 5000 & sleep 4; shot stills-of-the-file; wait $!
play "play-c4$(printf %030d 1)"
sleep 2; tap 1200 330; sleep 1; shot live
assert_no_crash
n=$(count '\[video\] playing')
launch tmdb-900002
wait_request /OnDemand/Play/
sleep 2; shot preparing
sleep 4; shot preparing-more
wait_more '\[video\] playing' "$n" 60
shot prepared
sleep 3; shot on-demand
assert_no_crash
