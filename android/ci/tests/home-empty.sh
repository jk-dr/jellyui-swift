#!/usr/bin/env bash
# Home when the plugin is missing or not set up, when the server is slow, and when it answers with errors.
. "$(dirname "$0")/../lib.sh"
fresh
server_set '{"seerr": false}'
launch home
sleep 8
shot no-seerr
fresh
server_set '{"latency": 2500}'
launch home
sleep 7
shot skeleton
sleep 10
shot slow-in
fresh
server_set '{"fail": {"/UserViews": 500, "/JellyUI/Home": 500}}'
launch home
sleep 10
shot failed
assert_no_crash
