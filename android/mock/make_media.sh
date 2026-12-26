#!/usr/bin/env bash
# Makes the pretend server's songs and films with ffmpeg (test tones and a test picture with a running clock).
# Usage: make_media.sh DIR      The names and lengths are the ones data.py expects.
set -euo pipefail
out=${1:?where to put the files}
mkdir -p "$out/hls"
ff() { ffmpeg -hide_banner -loglevel error -nostdin -y "$@"; }

# a run of short notes: base pitch, steps between notes, seconds
notes() { echo "aevalsrc='0.25*sin(2*PI*t*$1*pow(2,mod(floor(t*2)*$2,13)/12))*exp(-3*mod(t,0.5))':s=44100:d=$3"; }

for i in $(seq 0 23); do
  n=$(printf %02d "$i"); src=$(notes $((165 + i * 14)) $((3 + i % 5 * 2)) 60)
  case $i in
    5) ff -f lavfi -i "$src" -ac 2 -c:a flac "$out/song-$n.flac" ;;
    11) ff -f lavfi -i "$src" -ac 2 -c:a aac -b:a 96k -movflags +faststart "$out/song-$n.m4a" ;;
    *) ff -f lavfi -i "$src" -ac 2 -c:a libmp3lame -b:a 96k "$out/song-$n.mp3" ;;
  esac
done
for i in $(seq 0 9); do
  ff -f lavfi -i "$(notes $((220 + i * 30)) 5 12)" -ac 2 -c:a libmp3lame -b:a 96k "$out/short-$(printf %02d "$i").mp3"
done

# songs that run into one another (server.py: /Monarth/Mix)
python3 -I "$(dirname "$0")/make_mix.py" "$out"

# the film: 3 minutes, a key picture every 2 s, two sound tracks
ff -f lavfi -i "testsrc2=size=854x480:rate=25:duration=180" -f lavfi -i "$(notes 220 7 180)" -f lavfi -i "$(notes 330 4 180)" \
  -map 0:v -map 1:a -map 2:a -c:v libx264 -preset veryfast -crf 30 -profile:v main -pix_fmt yuv420p -g 50 -keyint_min 50 -sc_threshold 0 \
  -c:a aac -b:a 64k -ac 2 -metadata:s:a:0 language=eng -metadata:s:a:1 language=fra -movflags +faststart -shortest "$out/video.mp4"
# the same film in 6 s pieces, for the converted and the live streams
ff -i "$out/video.mp4" -map 0:v -map 0:a:0 -c copy -f hls -hls_time 6 -hls_list_size 0 -hls_playlist_type vod \
  -hls_segment_filename "$out/hls/seg%03d.ts" "$out/hls/main.m3u8"
# a short upright clip for the photo library
ff -f lavfi -i "testsrc2=size=480x854:rate=25:duration=20" -f lavfi -i "$(notes 262 5 20)" -c:v libx264 -preset veryfast -crf 30 \
  -profile:v main -pix_fmt yuv420p -g 50 -c:a aac -b:a 64k -ac 2 -movflags +faststart -shortest "$out/clip.mp4"
du -sh "$out"
