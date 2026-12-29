#!/usr/bin/env bash
# The next song isn't in the library: the server fetches it, it is mixed in like any other, and it is filed only once it is heard.
. "$(dirname "$0")/../lib.sh"
. "$(dirname "$0")/../player.sh"
asked() { curl -fsS "$SERVER/__log" | grep -oE "/YtSearch/Ensure/|/Monarth/Mix/Held/|/Audio/$(song 9)/Lyrics" | sort | uniq -c | tr -s ' ' || true; }
away() { curl -fsS -X POST -d '{"away":[9]}' "$SERVER/__room" >/dev/null; }
joins() { grep -c "mix. joined" "$LOG" || true; }
notes() { grep -E "\[(mix|player|songcache)\]" "$LOG" | sed 's/.*\[\(mix\|player\|songcache\)\]/\1/' | tail -20; }
fresh
away
launch play -e songs "$(songs 4 9 3)" -e seek 2
for _ in $(seq 40); do grep -q "mix. ready" "$LOG" && break; sleep 0.5; done
notes
grep -q "mix. ready" "$LOG" || fail "the outside song's mix is not ready"
case "$(asked)" in *Held*) ;; *) asked; fail "the held file was not fetched" ;; esac
case "$(asked)" in *Ensure*|*Lyrics*) asked; fail "the song was filed before it was heard" ;; esac
for _ in $(seq 80); do [ "$(joins)" -lt 1 ] || break; sleep 0.5; done
[ "$(joins)" -ge 1 ] || { notes; fail "the outside song was not mixed in"; }
wait_said Playing "^$(song 9) " 20
for _ in $(seq 20); do case "$(asked)" in *Ensure*) break ;; esac; sleep 0.5; done
case "$(asked)" in *Ensure*) ;; *) asked; notes; fail "the song was not filed once heard" ;; esac
shot heard
# an older server, that doesn't fetch songs: filed while the one before plays, as before
adb shell am force-stop "$PKG"
fresh
server_set '{"holds": false}'
away
n=$(joins)
launch play -e songs "$(songs 4 9 3)" -e seek 2
for _ in $(seq 100); do [ "$(joins)" -le "$n" ] || break; sleep 0.5; done
notes
[ "$(joins)" -gt "$n" ] || fail "with an older server the song was not mixed in"
case "$(asked)" in *Held*) asked; fail "an older server was asked for a held file" ;; esac
assert_no_crash
