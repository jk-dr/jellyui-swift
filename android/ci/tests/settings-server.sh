#!/usr/bin/env bash
# The server's dashboard: every page, a session, a user's rights, Monarth's own settings; closed to everyone else.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../screen.sh"
fresh
launch settings; see "Search settings" 30; reach "Server"; shot settings
tap_text Server; wait_request /JellyUI/Admin/Health; see "2 Sessions Active" 15; sleep 2; shot home
tap_like "Living Room TV"; see "Who"; shot session
swipe 540 1700 540 700; sleep 1; see "Video codec not supported"; shot session-end
key BACK; sleep 1
reach "Restart server"; shot home-end
tap_text "Restart server"; see "Restart the server?"; shot restart; tap_text Cancel; sleep 1
[ "$(requests /System/Restart)" = 0 ] || fail "it restarted without a yes"
for p in users libraries tasks activity logs monarth; do launch "server-$p"; sleep 5; shot "$p"; assert_no_crash; done
launch server-users; see guest 20; tap_like guest; see "Can sign in"; shot user
tap_text Download; wait_request /Policy
curl -fsS "$SERVER/__log?path=/Policy" | python3 -c '
import json, sys
b = json.load(sys.stdin)[-1]["body"]; print(b)
sys.exit(0 if b["EnableContentDownloading"] is False and b["SyncPlayAccess"] == "CreateAndJoinGroups" and b["EnableRemoteAccess"] is True else 1)' || fail "the user's other rights were not sent back whole"
reach "All libraries"; tap_text "All libraries"; sleep 1; see Films; shot chosen-libraries
launch server-logs; see log_2.log 20; tap_like log_2.log; see "Only problems"; sleep 1; shot log
tap_text "Only problems"; sleep 1; shot log-problems
launch server-monarth; see "Find songs online" 20; tap_text "Find songs online"; wait_request /JellyUI/Admin/Settings
tap_text "At once, more"; tap_text "At once, more"; sleep 2; shot features
tap_text "Storage limit"; see "Turn on"; shot warned; tap_text Cancel; sleep 1
curl -fsS "$SERVER/__log?path=/Admin/Settings" | python3 -c '
import json, sys
p = [e["body"] for e in json.load(sys.stdin) if e["method"] == "POST"]; print(p)
sys.exit(0 if p[0] == {"songs.online": False} and p[-1] == {"songs.many": 5.0} and not any("storage.enabled" in x for x in p) else 1)' || fail "not what was chosen"
adb shell pm clear "$PKG" >/dev/null; sleep 3            # someone else, who is no administrator
launch server-home -e user guest -e pass guest; sleep 4; see "Only administrators"; shot guest
assert_no_crash
