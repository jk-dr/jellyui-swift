#!/usr/bin/env python3
"""Whether what the player sent out runs from one song into the next exactly as the join says, sample by sample.

    heard.py MEDIA A B HEARD.pcm     (A, B: numbers of songs, as in mix-A-B.json; the sound is 16 bit stereo)"""
import array, json, subprocess, sys

media, a, b, heard = sys.argv[1:5]
j = json.load(open("%s/mix-%s-%s.json" % (media, a, b)))
R = j["rate"]


def pcm(f):
    return array.array("h", subprocess.run(["ffmpeg", "-v", "error", "-i", "%s/%s" % (media, f), "-f", "s16le", "-ac", "2", "-ar", str(R), "-"], check=True, stdout=subprocess.PIPE).stdout)


H = array.array("h"); H.frombytes(open(heard, "rb").read()[:]) if len(open(heard, "rb").read()) % 2 == 0 else sys.exit("half a sample")
A, B, C = pcm("song-%s.mp3" % a), pcm("song-%s.mp3" % b), pcm("mix-%s-%s.flac" % (a, b))
at = round(5.0 * R)  # a place in the clip where both songs sound: found in what was heard
ref = C[2 * at:2 * (at + 1500)]
best, off = None, None
for p in range(len(H) // 2 - 1500):
    if abs(H[2 * p] - ref[0]) > 60 or abs(H[2 * p + 200] - ref[200]) > 60 or abs(H[2 * p + 1001] - ref[1001]) > 60:
        continue
    e = sum(abs(H[2 * p + k] - ref[k]) for k in range(0, 3000, 3))
    if best is None or e < best:
        best, off = e, p - at
if best is None or best > 1000 * 60:
    sys.exit("the clip was not heard (%s)" % best)
print("heard %.1f s; the clip starts at %.3f s" % (len(H) / 2 / R, off / R))
bad = False


def same(what, src, shift, t0, t1):
    """what was heard from clip second t0 to t1 is `src` from there plus `shift`"""
    global bad
    i0, n = round(t0 * R), round((t1 - t0) * R)
    d = round(shift * R)
    worst, where = 0, 0
    for i in range(i0, i0 + n):
        for c in (0, 1):
            h = H[2 * (off + i) + c]
            x = abs(h - src[2 * (i + d) + c])
            if x > worst:
                worst, where = x, i / R
    print("%-34s %7.3f to %7.3f s: at most %d of 32768 off (at %.4f)" % (what, t0, t1, worst, where))
    bad = bad or worst > 80


same("the first song, before", A, j["outA"], -4, 0)
same("the first song into the clip", A, j["outA"], 0, 1.0)
same("the clip", C, 0, 0.8, j["joinB"] + 0.4)
same("the second song", B, j["inB"] - j["joinB"], j["joinB"], min(j["joinB"] + 6, len(H) / 2 / R - off / R - 0.1))
sys.exit("the join is not exact" if bad else 0)
