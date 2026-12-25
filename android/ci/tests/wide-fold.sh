#!/usr/bin/env bash
# A folding phone opened, turned and shut while a page is scrolled and words are typed: the page, the place and the words stay.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../screen.sh"
fresh
. "$(dirname "$0")/../wide.sh"
launch movies; sleep 7
down 4; sleep 1
t=$(top_words); shot folded-scrolled
unfolded; shot unfolded; still "$t" "opened"
t=$(top_words); sideways; shot unfolded-sideways; still "$t" "turned"
t=$(top_words); upright; still "$t" "turned back"
t=$(top_words); folded; shot folded-again; still "$t" "shut"
assert_no_crash

# a show's page stays open, and so does its season's list
launch show; sleep 7
unfolded; shot show-unfolded; see "Back"
sideways; shot show-sideways; see "Download"
upright; folded; shot show-folded; see "Back"

# what was typed
launch search; sleep 5
tap $(box); sleep 1; typed "the"; sleep 4; shot typed-folded
unfolded; shot typed-unfolded
[ "$(box_says)" = the ] || fail "the words typed are gone: $(box_says)"
folded
[ "$(box_says)" = the ] || fail "the words typed are gone after shutting: $(box_says)"

# a phone stays upright
adb shell settings put system user_rotation 1; sleep 4; shot phone-turned
adb shell dumpsys window displays | grep -q 'cur=1080x2400' || fail "the app turned on a phone"
assert_no_crash
