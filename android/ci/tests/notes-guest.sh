#!/usr/bin/env bash
# Someone who isn't an administrator sees only what happened to their own requests.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../screen.sh"
fresh
launch notifications -e user guest -e pass guest
sleep 6
shot guest                   # only the person's own requests
unseen "Approve$"
assert_no_crash
