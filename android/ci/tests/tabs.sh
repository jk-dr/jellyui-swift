#!/usr/bin/env bash
# Every main screen opens, signed in once.
. "$(dirname "$0")/../lib.sh"
fresh
for r in home movies shows music live search settings; do
  launch "$r"
  [ "$r" != home ] || wait_request /UserViews
  sleep 6
  shot "$r"
  assert_no_crash
done
