#!/usr/bin/env bash
# A tablet both ways: Home, the libraries, a film, a show, the downloads and Live TV.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../screen.sh"
fresh
. "$(dirname "$0")/../wide.sh"
tablet
for r in home movies movie show; do
  launch $r; sleep 8; shot $r-upright
  sideways; shot $r-sideways
  if [ $r = show ] || [ $r = movies ]; then down 2; shot $r-scrolled; fi
  upright
done
sideways
for r in live downloads genre; do launch $r; sleep 8; shot $r-sideways; done
[ -z "$(at_text "An error has occurred")" ] || fail "the genre did not load"
assert_no_crash
