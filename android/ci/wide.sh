# What the tests of tablets and folding phones share: the simulated phone made larger. After lib.sh and screen.sh:  . "$(dirname "$0")/../wide.sh"
# (nothing here is at a fixed place: things are found by their words)

as_phone() { adb shell settings put system user_rotation 0; adb shell wm size reset; adb shell wm density reset; }
# after `fresh`, whose own trap this takes the place of: the phone is itself again however the test ends
trap 'as_phone >/dev/null 2>&1 || true; kill ${LOGGER:-} 2>/dev/null || true' EXIT
trap 'exit 143' TERM INT
adb shell settings put system accelerometer_rotation 0
as_phone; sleep 2

size() { adb shell wm size "$1"; adb shell wm density "$2"; sleep "${3:-4}"; }
tablet() { size 1600x2560 320; }       # 800 x 1280 dp
unfolded() { size 1840x2208 420; }     # 701 x 841 dp
folded() { adb shell wm size reset; adb shell wm density reset; sleep 4; }
upright() { turn 0; }
sideways() { turn 1; }
# (a fresh phone may take the first turn back: asked again until its screen is that way round)
turn() {
  local n
  for n in 1 2 3; do
    adb shell cmd window user-rotation lock "$1" >/dev/null 2>&1 || true
    adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation "$1"; sleep 4
    adb shell dumpsys window displays | grep -q "mCurrentRotation=ROTATION_$(( $1 * 90 ))" && return 0
  done
  adb shell dumpsys window displays | grep -m3 -i "rotation" || true
  fail "the screen did not turn ($1)"
}

# nodes PYTHON: runs it for every thing on screen: t (its words), k (its class), x1 y1 x2 y2, W H (the screen)
nodes() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
  adb exec-out cat /sdcard/ui.xml 2>/dev/null | python3 -c '
import re, sys, html
W = H = 0
code = compile(sys.argv[1], "nodes", "exec")
for n in re.findall(r"<node [^>]*>", sys.stdin.read()):
    a = dict(re.findall(r"([\w-]+)=\"([^\"]*)\"", n))
    x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", a["bounds"]))
    W = max(W, x2); H = max(H, y2)
    t = html.unescape(a.get("content-desc") or a.get("text") or ""); k = a.get("class", "")
    exec(code)' "$1" | head -1 || true
}
# the name of the first whole picture tile under the header, right of a side rail
top_tile() { nodes 'if t and y1 > H * 0.12 and y2 < H * 0.8 and x1 > 10 and (y2 - y1) > (x2 - x1) * 1.3 and (x2 - x1) > 120: print(t)'; }
# the first words well under the header, right of a side rail (a page of rows: a row's title or a tile's name)
top_words() { nodes 'if t and y1 > H * 0.2 and y2 < H * 0.6 and x1 > 10 and y2 - y1 > 20: print(t)'; }
# the middle of the box to type in, and what is in it
box() { nodes 'if "EditText" in k: print((x1 + x2) // 2, (y1 + y2) // 2)'; }
box_says() { nodes 'if "EditText" in k: print(a.get("text", ""))'; }
# down N: scrolls the middle of the page
down() {
  local s w h; s=$(adb shell wm size | tail -1 | grep -Eo '[0-9]+x[0-9]+'); w=${s%x*}; h=${s#*x}
  [ "$(adb shell settings get system user_rotation | tr -d '\r')" = 0 ] || { s=$w; w=$h; h=$s; }
  for _ in $(seq "${1:-1}"); do swipe $((w * 6 / 10)) $((h * 7 / 10)) $((w * 6 / 10)) $((h * 3 / 10)) 400; sleep 1; done
}
# still TEXT WHAT: the tile at the top before is on screen after a change of size
still() { [ -n "$1" ] || fail "nothing found before: $2"; [ -n "$(at_text "$1")" ] || fail "$2: \"$1\" is no longer in view"; }
