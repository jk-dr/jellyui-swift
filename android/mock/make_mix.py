#!/usr/bin/env python3
"""The clips and plans of songs that run into one another, from the pretend songs in DIR (needs ffmpeg).

    python3 -I make_mix.py DIR

For each pair: a FLAC that begins as the first song (its own samples for the first second) and ends as the second (its own samples
from joinB on), and the plan the server answers. The second song plays 2 % slower at first, so the plan has a map that bends."""
import array, json, math, os, subprocess, sys

OUT = sys.argv[1]
RATE = 44100
PAIRS = [(4, 9), (9, 3), (3, 1), (1, 7), (7, 8), (4, 4)]
LEAD, OVER, TAIL = 1.2, 8.0, 2.0
SPEED = 0.98


def name(k):
    return os.path.join(OUT, "song-%02d.mp3" % k)


def pcm(k):
    d = subprocess.run(["ffmpeg", "-v", "error", "-i", name(k), "-f", "s16le", "-ac", "2", "-ar", str(RATE), "-"], check=True, stdout=subprocess.PIPE).stdout
    return array.array("h", d)


for a, b in PAIRS:
    A, B = pcm(a), pcm(b)
    outA, first = 25.0 + a / 7, 0.4
    n0, n1, n2 = round(LEAD * RATE), round(OVER * RATE), round(TAIL * RATE)
    a0 = round(outA * RATE)
    clip = array.array("h")
    for i in range(n0 + n1 + n2):
        x = 0.0 if i < n0 else min(1.0, (i - n0) / n1)
        # the second song's place: slow while both play, its own speed after
        at = first * RATE + (min(i - n0, n1) * SPEED + max(0, i - n0 - n1))
        if i >= n0 + n1:
            at = round(at)
        j, f = int(at), at - int(at)
        for c in (0, 1):
            v = 0.0
            if x < 1:
                v += A[2 * (a0 + i) + c] * math.cos(x * math.pi / 2)
            if i >= n0:
                v += (B[2 * j + c] * (1 - f) + (B[2 * j + 2 + c] * f if f else 0)) * math.sin(x * math.pi / 2)
            clip.append(max(-32768, min(32767, round(v))))
    key = "mix-%02d-%02d" % (a, b)
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "s16le", "-ac", "2", "-ar", str(RATE), "-i", "-", "-c:a", "flac", os.path.join(OUT, key + ".flac")], check=True, input=clip.tobytes())
    # the small copy, for mobile data
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", os.path.join(OUT, key + ".flac"), "-c:a", "aac", "-b:a", "128k", os.path.join(OUT, key + ".m4a")], check=True)
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", os.path.join(OUT, key + ".flac"), "-c:a", "aac", "-b:a", "320k", os.path.join(OUT, key + "-high.m4a")], check=True)
    end = LEAD + OVER
    joinB = end + TAIL - 1
    inB = round(first * RATE + n1 * SPEED) / RATE + 1.0
    plan = {"v": 1, "status": "ready", "kind": "beat", "key": key, "clip": "/Monarth/Mix/Clip/%s.flac" % key, "clipBytes": os.path.getsize(os.path.join(OUT, key + ".flac")),
            "rate": RATE, "clipLen": end + TAIL, "outA": outA if round(outA * RATE) == outA * RATE else a0 / RATE, "joinB": joinB, "inB": inB, "switchAt": LEAD + OVER / 2,
            "map": [[0, "A", outA], [LEAD, "B", first], [end, "B", inB - 1.0]], "sizeA": os.path.getsize(name(a)), "sizeB": os.path.getsize(name(b))}
    with open(os.path.join(OUT, key + ".json"), "w") as f:
        json.dump(plan, f)
    print(key, "%.3f" % outA)
