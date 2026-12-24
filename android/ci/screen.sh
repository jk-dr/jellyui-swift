# More helpers, for tests that read the screen and the server's library:  . "$(dirname "$0")/../screen.sh"  (after lib.sh)

# at PATTERN: the middle of the first thing on screen whose text or description matches it from its start (nothing if none does)
at() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
  adb exec-out cat /sdcard/ui.xml 2>/dev/null | python3 -c '
import re, sys, html
for n in re.findall(r"<node [^>]*>", sys.stdin.read()):
    a = dict(re.findall(r"([\w-]+)=\"([^\"]*)\"", n))
    if any(re.match(sys.argv[1], html.unescape(a.get(k, ""))) for k in ("text", "content-desc") if a.get(k)):
        x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", a["bounds"]))
        if x2 - x1 < 6 or y2 - y1 < 6: continue   # (scrolled out of view)
        print((x1 + x2) // 2, (y1 + y2) // 2)
        break' "$1" || true
}
# see PATTERN [SECONDS]: until it is on screen
see() { for _ in $(seq "${2:-8}"); do [ -z "$(at "$1")" ] || return 0; sleep 1; done; fail "not on screen: $1"; }
unseen() { sleep 1; [ -z "$(at "$1")" ] || fail "still on screen: $1"; }
tap_like() { see "$1"; local p; for _ in 1 2 3 4; do p=$(at "$1"); [ -n "$p" ] && break; sleep 1; done; [ -n "$p" ] || fail "gone from the screen: $1"; tap ${p% *} ${p#* }; }
# reach PATTERN: scrolls down until it is on screen, clear of the bottom edge
reach() {
  local p
  for _ in 1 2 3 4 5 6 7 8; do p=$(at "$1"); if [ -n "$p" ] && [ "${p#* }" -lt 2080 ]; then return 0; fi; swipe 60 1500 60 1000 400; sleep 1; done
  fail "not found by scrolling: $1"
}
# into NAME TEXT: scrolls to the box with this name, taps it until it is the one typed in, and types
into() {
  local n
  for n in 1 2 3 4; do
    reach "$1"; sleep 1; tap_text "$1"; sleep 2
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
    adb exec-out cat /sdcard/ui.xml >"$OUT/focus-$TEST.xml"
    if python3 -c '
import re, sys, html
box = lambda a: list(map(int, re.findall(r"-?\d+", a["bounds"])))
all = [dict(re.findall(r"([\w-]+)=\"([^\"]*)\"", n)) for n in re.findall(r"<node [^>]*>", open(sys.argv[1]).read())]
named = [box(a) for a in all if sys.argv[2] in (html.unescape(a.get("content-desc", "")), html.unescape(a.get("text", "")))]
on = [box(a) for a in all if a.get("focused") == "true" and "EditText" in a.get("class", "")]
# (the name and the focus may be told of a box and of the box inside it)
sys.exit(not any(f[0] < (n[0] + n[2]) / 2 < f[2] and f[1] <= (n[1] + n[3]) / 2 <= f[3] for n in named for f in on))' "$OUT/focus-$TEST.xml" "$1"; then typed "$2"; return 0; fi
  done
  fail "a tap did not go into: $1"
}
# puts the keyboard away, if it is up (back alone would close the page when it is not)
keyboard_away() { if [ "$(adb shell dumpsys input_method | grep -c 'mInputShown=true')" -gt 0 ]; then key BACK; sleep 1; fi; }

# item ID EXPRESSION: something of an item as the server has it now, e.g. item f1… 'o["Name"]'
item() { curl -fsS -H 'X-Emby-Token: pretend-token-demo' "$SERVER/Items/$1" | python3 -c 'import json, sys; o = json.load(sys.stdin); print(eval(sys.argv[1]))' "$2"; }
# server_has ID EXPRESSION VALUE: until the server has that value
server_has() {
  local got
  for _ in $(seq 15); do got=$(item "$1" "$2"); [ "$got" != "$3" ] || return 0; sleep 1; done
  fail "the server has $2 = $got, not $3"
}
