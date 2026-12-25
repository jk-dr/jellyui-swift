# Testing the Android app

There is no Android emulator on the development Mac: GitHub runs one (`.github/workflows/android.yml`) against a pretend
server (`android/mock/server.py`, invented data only). Each push to `feat/android` that touches `android/` builds the app and runs every test.

## Add a test

Put a script in `android/ci/tests/`, e.g. `player.sh`:

```bash
#!/usr/bin/env bash
# What it checks, in one line.
. "$(dirname "$0")/../lib.sh"
fresh                              # app and server as new
launch nowplaying                  # starts the app on a screen, signed in
wait_request /Sessions/Playing     # the app told the server
shot playing
server_set '{"down": true}'        # the server goes away
tap 540 1900
shot offline
assert_no_crash
```

It passes if it reaches the end. The helpers are explained in `lib.sh`: `fresh launch shot tap tap_text hold swipe key typed
wait_log wait_request requests server_set assert_no_crash fail`. `player.sh` and `full.sh` help the tests of the player and its full screen; `screen.sh` has more, for reading the screen and the
server's library: `see unseen tap_like reach keyboard_away item server_has`. Coordinates are for a 1080 x 2400 screen.
`wide.sh` makes the phone a tablet or a folding phone (`tablet unfolded folded sideways upright`) and puts it back when the test ends.

The server's switches (`server_set`) are listed at the top of `mock/server.py`: slow or cut songs, no connection, chosen errors,
signed out and so on. `curl 127.0.0.1:8770/__log?path=/Sessions` shows what the app sent; `/__push` sends a live message.

## Run and fetch the results

```bash
gh workflow run android.yml --ref feat/android                # every test (works once the workflow is on the main branch)
gh workflow run android.yml --ref feat/android -f test=start  # one (or several: -f test="start tabs")
gh run list --workflow android.yml --limit 5
gh run watch RUN_ID --exit-status
gh run download RUN_ID -n android-results -D results          # screenshots, logcat, crashes, server log, results.txt
gh run download RUN_ID -n monarth-debug-apk -D apk
gh run view RUN_ID --log-failed                               # why a build failed
```

`gh workflow run` needs the workflow file on the default branch. Until then, push to `feat/android` to run it.

In `results/`: `results.txt` (a PASS or FAIL line per test), `shots/TEST-NN-NAME.png`, `logcat-TEST.txt`, `crashes.txt`,
`dropbox.txt`, `anr/`, `tombstones/`, `server.txt` (every request; "NOT ANSWERED" marks an address the pretend server lacks).

## Without GitHub

With a phone or emulator on `adb`: `APK=app-debug.apk MEDIA=dir android/ci/run.sh start`. `MEDIA` is a folder made by
`android/mock/make_media.sh dir` (needs ffmpeg); without it, songs and films answer 404. A real phone also needs
`adb reverse tcp:8770 tcp:8770` and `APP_SERVER=http://127.0.0.1:8770`.

## Smoothness, on real phones

`android/perf` is a test for real phones: it runs the pretend server on the phone itself, scrolls, plays, drags the cover and the
queue, and writes down how many pictures of each part came late (with the glass, and the full screen also without it).
Pushing a change to it builds both apps and tries them on a simulated phone (`android-smooth.yml`; those numbers mean nothing).
Then `gh run download RUN_ID -n smooth-apks -D apks` and `android/perf/send.sh PROJECT apks results MODEL,VERSION` sends them to Firebase Test Lab.
