#!/usr/bin/env python3
"""Monarth's icons: one set for Android, iPhone and the web, drawn on a 24 x 24 grid with a line 2 wide, round ends and soft corners.

Each icon is up to three paths:
  line   drawn as a line, 2 wide, round caps and joins
  solid  filled, and traced with the same line, so its corners are soft too
  holed  filled (even-odd), nothing traced: solid icons with something cut out of them

Run it after a change: it writes the Android vectors, the iPhone's images, and web/ (one .svg each, a sprite and icons.json).
"""
import json, math, os, shutil

def n(v): s = f"{v:.2f}".rstrip("0").rstrip("."); return "0" if s in ("-0", "") else s
def ring(x, y, r): return f"M{n(x-r)} {n(y)}a{n(r)} {n(r)} 0 1 0 {n(2*r)} 0a{n(r)} {n(r)} 0 1 0 {n(-2*r)} 0z"
def box(x, y, w, h, r):
    a = f"a{n(r)} {n(r)} 0 0 1 "
    return f"M{n(x+r)} {n(y)}h{n(w-2*r)}{a}{n(r)} {n(r)}v{n(h-2*r)}{a}{n(-r)} {n(r)}h{n(2*r-w)}{a}{n(-r)} {n(-r)}v{n(2*r-h)}{a}{n(r)} {n(-r)}z"
def dot(x, y): return f"M{n(x)} {n(y)}h.01"
def arms(x, y, ends, w=2.0):
    """The outline of lines that meet in one point, with round ends: to cut out of a solid shape."""
    h = w / 2; ends = sorted(ends, key=lambda e: math.atan2(e[1] - y, e[0] - x)); d = ""
    for i, (ex, ey) in enumerate(ends):
        t = math.atan2(ey - y, ex - x); u = math.atan2(ends[(i+1) % len(ends)][1] - y, ends[(i+1) % len(ends)][0] - x)
        sx, sy = math.sin(t) * h, -math.cos(t) * h
        d += f"{'L' if d else 'M'}{n(ex+sx)} {n(ey+sy)}A{n(h)} {n(h)} 0 0 1 {n(ex-sx)} {n(ey-sy)}"
        gap = (u - t) % (2 * math.pi)
        if gap < math.pi - .01: r = h / math.sin(gap / 2); m = t + gap / 2; d += f"L{n(x+r*math.cos(m))} {n(y+r*math.sin(m))}"
        elif gap > math.pi + .01: d += f"L{n(x-sx)} {n(y-sy)}A{n(h)} {n(h)} 0 0 1 {n(x+math.sin(u)*h)} {n(y-math.cos(u)*h)}"
    return d + "z"
def bar(x1, y1, x2, y2, w=2.0): return arms((x1+x2)/2, (y1+y2)/2, [(x1, y1), (x2, y2)], w)
def cog(teeth=8, r=8.6, deep=1.15, k=1.6):
    p = []
    for i in range(teeth * 12):
        a = 2 * math.pi * i / (teeth * 12); q = r + deep * math.tanh(k * math.cos(teeth * a)) / math.tanh(k)
        p.append(f"{n(12 + q * math.sin(a))} {n(12 - q * math.cos(a))}")
    return "M" + "L".join(p) + "z"

ALL = ring(12, 12, 9); FULL = ring(12, 12, 10); SLASH = "M4.5 4.5l15 15"
SCREEN = box(3, 5, 18, 14, 3.5); PILE = box(6.5, 3.5, 14, 13, 3.2) + "M16.5 20.5H7A3.5 3.5 0 0 1 3.5 17V7.5"
HEART = "M12 20.2C5.6 15.7 3 12.5 3 8.9A4.9 4.9 0 0 1 12 6.2A4.9 4.9 0 0 1 21 8.9C21 12.5 18.4 15.7 12 20.2z"
MARK = "M6.5 6A2.5 2.5 0 0 1 9 3.5h6A2.5 2.5 0 0 1 17.5 6v13.3a.8.8 0 0 1-1.25.66L12 17l-4.25 2.96a.8.8 0 0 1-1.25-.66z"
BELL = "M6 10a6 6 0 0 1 12 0c0 4 1 5.4 1.9 6.5a.9.9 0 0 1-.7 1.5H4.8a.9.9 0 0 1-.7-1.5C5 15.4 6 14 6 10z"
CLOUD = "M7 18.5h10.5a4 4 0 0 0 .6-7.95A5.5 5.5 0 0 0 7.4 9.1A4.75 4.75 0 0 0 7 18.5z"
LOOP = "M4 12V9.5A3.5 3.5 0 0 1 7.5 6H19M16 3l3 3-3 3M20 12v2.5a3.5 3.5 0 0 1-3.5 3.5H5M8 21l-3-3 3-3"
LETTER = "M3.5 18L8.5 6l5 12M5.2 14h6.6"
EYE = "M2.8 12C4.7 8 8 5.8 12 5.8C16 5.8 19.3 8 21.2 12C19.3 16 16 18.2 12 18.2C8 18.2 4.7 16 2.8 12z" + ring(12, 12, 2.7)
SPEAKER = "M11.5 5.4v13.2a.8.8 0 0 1-1.35.58L6.6 16H4.5A1.5 1.5 0 0 1 3 14.5v-5A1.5 1.5 0 0 1 4.5 8h2.1l3.55-3.18a.8.8 0 0 1 1.35.58z"
RAYS = "".join(f"M{n(12+a*math.cos(t))} {n(12+a*math.sin(t))}L{n(12+b*math.cos(t))} {n(12+b*math.sin(t))}" for t in [i*math.pi/4 for i in range(8)] for a, b in [(7.9, 9.4)])
SPARKS = "".join(dot(12+7.6*math.cos(i*math.pi/4), 12+7.6*math.sin(i*math.pi/4)) for i in range(8))

ICONS = {  # name: (line, solid, holed)
 # moving about
 "close": ("M6.5 6.5l11 11M17.5 6.5l-11 11",), "check": ("M5 12.7l4.5 4.5L19 7.5",), "plus": ("M12 5v14M5 12h14",), "minus": ("M5 12h14",),
 "chevronDown": ("M6.5 9.5l5.5 5.5 5.5-5.5",), "chevronUp": ("M6.5 14.5L12 9l5.5 5.5",), "chevronRight": ("M9.5 6.5l5.5 5.5-5.5 5.5",),
 "back": ("M10.5 5.5L4 12l6.5 6.5M4.5 12H20",), "arrowDown": ("M12 4.5v15M6 13.5l6 6 6-6",), "unfold": ("M8 9.5l4-4 4 4M8 14.5l4 4 4-4",),
 "sort": ("M8 19V5M4.5 8.5L8 5l3.5 3.5M16 5v14M12.5 15.5L16 19l3.5-3.5",), "slide": ("M5 8h14M15.5 4.5L19 8l-3.5 3.5M19 16H5M8.5 12.5L5 16l3.5 3.5",),
 "undo": ("M8.5 5l-4 4 4 4M5 9h8.5a5.5 5.5 0 0 1 0 11H9",), "refresh": ("M19.5 12a7.5 7.5 0 1 1-2.2-5.3L19.5 9M19.5 4.5V9H15",),
 "replay": ("M4.5 12a7.5 7.5 0 1 0 2.2-5.3L4.5 9M4.5 4.5V9H9",), "expand": ("M14.5 4H20v5.5M20 4l-6 6M9.5 20H4v-5.5M4 20l6-6",),
 "rotate": (box(8.5, 6.5, 7, 11, 2) + "M16.5 2.8a9.8 9.8 0 0 1 4.6 5.7M21.6 5.2l-.5 3.3-3.2-.9M7.5 21.2a9.8 9.8 0 0 1-4.6-5.7M2.4 18.8l.5-3.3 3.2.9",),
 "search": (ring(10.8, 10.8, 6.3) + "M15.5 15.5l4.5 4.5",), "more": ("", ring(5.5, 12, .7) + ring(12, 12, .7) + ring(18.5, 12, .7)),
 "moreV": ("", ring(12, 5.5, .7) + ring(12, 12, .7) + ring(12, 18.5, .7)), "sliders": ("M4 7h8.5M17.5 7H20M4 17h2.5M11.5 17H20" + ring(15, 7, 2.5) + ring(9, 17, 2.5),),
 "list": ("M9 6.5h11M9 12h11M9 17.5h11" + dot(4.5, 6.5) + dot(4.5, 12) + dot(4.5, 17.5),),
 "share": ("M12 14.5V4M8 7.5l4-4 4 4M7.5 11H7a2.5 2.5 0 0 0-2.5 2.5V18A2.5 2.5 0 0 0 7 20.5h10a2.5 2.5 0 0 0 2.5-2.5v-4.5A2.5 2.5 0 0 0 17 11h-.5",),
 "signOut": ("M10 4H7a3 3 0 0 0-3 3v10a3 3 0 0 0 3 3h3M15.5 8l4 4-4 4M19 12H9.5",),
 # the tabs
 "home": ("", "", "M3 10.6a3 3 0 0 1 1.2-2.4l6-4.5a3 3 0 0 1 3.6 0l6 4.5a3 3 0 0 1 1.2 2.4V18a3.5 3.5 0 0 1-3.5 3.5h-2a.8.8 0 0 1-.8-.8V17a2.7 2.7 0 0 0-5.4 0v3.7a.8.8 0 0 1-.8.8h-2A3.5 3.5 0 0 1 3 18z"),
 "homeLine": ("M4 10.9a2 2 0 0 1 .8-1.6l6-4.5a2 2 0 0 1 2.4 0l6 4.5a2 2 0 0 1 .8 1.6V18a2.5 2.5 0 0 1-2.5 2.5h-11A2.5 2.5 0 0 1 4 18zM9.5 20v-3.5a2.5 2.5 0 0 1 5 0V20",),
 "libraries": ("", box(4, 5, 2.4, 14, .6) + box(9.8, 5, 2.4, 14, .6) + "M15.7 6.3l2.3-.6 3 12.4-2.3.6z"),
 "settings": ("", "", cog() + ring(12, 12, 3.1)),
 # states
 "checkCircle": (ALL + "M8 12.4l2.8 2.8L16 9.7",), "checkCircleFill": ("", "", FULL + arms(10.7, 15.2, [(7.8, 12.3), (16.1, 9.5)])),
 "xCircle": (ALL + "M9 9l6 6M15 9l-6 6",), "xCircleFill": ("", "", FULL + arms(12, 12, [(8.8, 8.8), (15.2, 15.2), (15.2, 8.8), (8.8, 15.2)])),
 "plusCircleFill": ("", "", FULL + arms(12, 12, [(12, 7.6), (12, 16.4), (7.6, 12), (16.4, 12)])), "minusCircle": (ALL + "M8 12h8",),
 "stopCircle": (ALL, box(10.2, 10.2, 3.6, 3.6, .4)), "info": (ALL + "M12 11.2v5" + dot(12, 7.8),), "playCircle": (ALL, "M10.7 9.6v4.8l3.9-2.4z"),
 "block": (ALL + "M5.8 5.8l12.4 12.4",), "clock": (ALL + "M12 7v5.2l3.4 2",),
 "warning": ("M10.4 4.6L3 17.4a1.9 1.9 0 0 0 1.6 2.8h14.8a1.9 1.9 0 0 0 1.6-2.8L13.6 4.6a1.85 1.85 0 0 0-3.2 0zM12 9.5v4.2" + dot(12, 16.9),),
 "hourglass": ("M7 3.5h10M7 20.5h10M8 3.5v3C8 9 12 10 12 12C12 10 16 9 16 6.5v-3M8 20.5v-3C8 15 12 14 12 12C12 14 16 15 16 17.5v3",),
 "wifiOff": (SLASH + "M2.8 9.6a13.5 13.5 0 0 1 3.7-2.5M11 5.6a13.5 13.5 0 0 1 10.2 4M6 13.2a9 9 0 0 1 4-2.2M15.3 11.7a9 9 0 0 1 2.7 1.5M9.2 16.5a4.6 4.6 0 0 1 4-1.2" + dot(12, 19.8),),
 "heart": ("", HEART), "heartLine": (HEART,), "heartOff": (HEART + SLASH,),
 "thumbDown": ("M7.5 4.5v9H5A1.5 1.5 0 0 1 3.5 12V6A1.5 1.5 0 0 1 5 4.5zM7.5 13.5l3.6 6.3c1.5 0 2.4-1 2.4-2.4v-2.9H18a2 2 0 0 0 2-2.4l-1.2-6a2 2 0 0 0-2-1.6H7.5",),
 "bell": ("M10 21h4", BELL), "bellLine": (BELL + "M10 21h4",), "bellOff": (BELL + "M10 21h4" + SLASH,),
 "bookmark": ("", MARK), "bookmarkLine": (MARK,),
 "sparkles": ("M18.5 15.5v4M16.5 17.5h4", "M10.5 5C11.2 9 12.8 10.6 16.8 11.3C12.8 12 11.2 13.6 10.5 17.6C9.8 13.6 8.2 12 4.2 11.3C8.2 10.6 9.8 9 10.5 5z"),
 # saving
 "download": ("M12 4v11M7 10.5l5 5 5-5M5 20h14",), "downloadCircle": (ALL + "M12 7.5v8.8M8.5 12.9l3.5 3.5 3.5-3.5",),
 "downloadCircleFill": ("", "", FULL + arms(12, 16.4, [(12, 7.4), (8.4, 12.8), (15.6, 12.8)])), "downloaded": ("M5 10.5l4.5 4.5L19 5.5M5 20h14",),
 "cloud": (CLOUD,), "cloudAdd": (CLOUD + "M12 10.6v4.6M9.7 12.9h4.6",), "cloudDown": ("M6.6 17A4.6 4.6 0 0 1 7.3 7.9A5.6 5.6 0 0 1 18 9.3A4 4 0 0 1 17.8 17M12 11.5V20M8.8 17l3.2 3.2 3.2-3.2",),
 "server": (box(4, 4, 16, 7, 2.5) + box(4, 13, 16, 7, 2.5) + dot(8, 7.5) + dot(8, 16.5),),
 "storage": ("M4.5 6.5a7.5 3 0 1 0 15 0a7.5 3 0 1 0-15 0M4.5 6.5v11a7.5 3 0 0 0 15 0v-11M4.5 12a7.5 3 0 0 0 15 0",),
 # people and tools
 "person": (ring(12, 8, 4) + "M4.5 20.3a7.5 6.3 0 0 1 15 0",), "people": (ring(9, 8.5, 3.5) + "M3 19.5a6 5.5 0 0 1 12 0M15.7 5.2a3.5 3.5 0 0 1 0 6.6M17.6 14.3a6 5.5 0 0 1 3.4 5.2",),
 "lock": (box(5, 10.5, 14, 10, 3) + "M8 10.5V8a4 4 0 0 1 8 0v2.5",), "unlock": (box(5, 10.5, 14, 10, 3) + "M8 10.5V8a4 4 0 0 1 7.7-1.5",),
 "eye": (EYE,), "eyeOff": (EYE + SLASH,), "edit": ("M4.5 19.5l.9-4L15.8 5.1a2.15 2.15 0 0 1 3.05 3.05L8.5 18.6zM13.7 7.2l3 3",),
 "trash": ("M4.5 7h15M9.5 7V5.5A1.5 1.5 0 0 1 11 4h2a1.5 1.5 0 0 1 1.5 1.5V7M6.5 7l.75 11.1A2 2 0 0 0 9.25 20h5.5a2 2 0 0 0 2-1.9L17.5 7M10.2 11v5M13.8 11v5",),
 "touch": ("M9 12.5V5.8a1.8 1.8 0 0 1 3.6 0V11l4.2.9a2.6 2.6 0 0 1 2 3l-.5 3a3 3 0 0 1-3 2.6h-2.6a3.5 3.5 0 0 1-2.8-1.4L6 14.6a1.6 1.6 0 0 1 2.3-2.2z",),
 "phone": (box(6.5, 2.5, 11, 19, 3) + "M11 18.2h2",), "calendar": (box(3.5, 5, 17, 15.5, 3.5) + "M3.5 10h17M8 3v4M16 3v4",),
 "doc": ("M6 5.5A2.5 2.5 0 0 1 8.5 3h4.7a2 2 0 0 1 1.4.6l2.8 2.8a2 2 0 0 1 .6 1.4v10.7a2.5 2.5 0 0 1-2.5 2.5h-7A2.5 2.5 0 0 1 6 18.5zM9.5 12.5h5M9.5 16.5h3.5",),
 "speed": ("M5.2 18.5a9 9 0 1 1 13.6 0M12 14l4-4.7", ring(12, 14, .5)), "sun": (ring(12, 12, 4) + RAYS,), "sunLow": (ring(12, 12, 3.4) + SPARKS,),
 "textSize": ("M3 18L8 6l5 12M4.7 14h6.6M14.7 18l3-7.2 3 7.2M15.8 15.6h3.8",), "textUp": (LETTER + "M18 6v6M15 9h6",), "textDown": (LETTER + "M15 9h6",),
 # films, pictures and books
 "film": (box(3.5, 4.5, 17, 15, 3.5) + "M8 4.5v15M16 4.5v15M3.5 12H8M16 12h4.5",), "tv": (box(3, 4.5, 18, 12.5, 3.2) + "M8.5 20.5h7",),
 "shows": (SCREEN, "M10.7 9.9v4.2l3.4-2.1z"), "liveTv": (box(3, 8, 18, 12, 3.2) + "M8 3.5l4 4.5 4-4.5",),
 "video": (box(2.5, 6.5, 13, 11, 3) + "M15.5 11.2l3.9-2.6a.75.75 0 0 1 1.15.62v5.56a.75.75 0 0 1-1.15.62l-3.9-2.6",),
 "episodes": (PILE, "M12.2 8.2v3.6l3-1.8z"), "similar": (box(8, 8, 12.5, 12.5, 3) + "M4.9 15.7a2.5 2.5 0 0 1-1.4-2.2v-7a3 3 0 0 1 3-3h7a2.5 2.5 0 0 1 2.2 1.4",),
 "subtitles": (SCREEN + "M7 11.5h4M14.3 11.5H17M7 15h2.5M12.8 15H17",), "subtitlesFill": ("", "", box(2, 4, 20, 16, 4.5) + bar(7, 11.5, 11, 11.5) + bar(14.3, 11.5, 17, 11.5) + bar(7, 15, 9.5, 15) + bar(12.8, 15, 17, 15)),
 "pip": (SCREEN, box(13, 12.6, 4, 2.4, .5)), "quality": (SCREEN + "M7 9.7v4.6M10.7 9.7v4.6M7 12h3.7M14 9.7v4.6h.9a2.3 2.3 0 0 0 0-4.6z",),
 "cast": ("M3.5 8v-.5A2.5 2.5 0 0 1 6 5h12a2.5 2.5 0 0 1 2.5 2.5v9A2.5 2.5 0 0 1 18 19h-3M3.5 15.2A3.8 3.8 0 0 1 7.3 19M3.5 11.4a7.6 7.6 0 0 1 7.6 7.6" + dot(3.6, 18.9),),
 "castOn": ("M3.5 8v-.5A2.5 2.5 0 0 1 6 5h12a2.5 2.5 0 0 1 2.5 2.5v9A2.5 2.5 0 0 1 18 19h-3M3.5 15.2A3.8 3.8 0 0 1 7.3 19M3.5 11.4a7.6 7.6 0 0 1 7.6 7.6" + dot(3.6, 18.9), "M9.5 9h7v6h-2.3A11 11 0 0 0 9.5 9.9z"),
 "photo": (box(3.5, 4.5, 17, 15, 3.5) + "M4 16.6l3.6-3.4a1.8 1.8 0 0 1 2.5 0l5.9 5.9M13.3 16.3l1.4-1.3a1.8 1.8 0 0 1 2.4 0l3 2.8", ring(14.8, 9.4, .7)),
 "photos": (PILE + "M7 13.8l2.7-2.5a1.7 1.7 0 0 1 2.3 0l5 4.8", ring(15.6, 8, .5)), "folder": ("M3.5 8A2.5 2.5 0 0 1 6 5.5h2.8a2 2 0 0 1 1.5.7l.9 1.1a2 2 0 0 0 1.5.7H18a2.5 2.5 0 0 1 2.5 2.5V16a2.5 2.5 0 0 1-2.5 2.5H6A2.5 2.5 0 0 1 3.5 16z",),
 "book": ("M12 7C10.2 5.5 7.6 5 4.8 5A1.3 1.3 0 0 0 3.5 6.3v10.4A1.3 1.3 0 0 0 4.8 18C7.6 18 10.2 18.5 12 20C13.8 18.5 16.4 18 19.2 18a1.3 1.3 0 0 0 1.3-1.3V6.3A1.3 1.3 0 0 0 19.2 5C16.4 5 13.8 5.5 12 7zM12 7v13",),
 # playing
 "play": ("", "M8.5 5.8v12.4l9.8-6.2z"), "pause": ("", "M7.5 5.8h2.4v12.4H7.5zM14.1 5.8h2.4v12.4h-2.4z"), "stop": ("", box(7.2, 7.2, 9.6, 9.6, .8)),
 "skipPrev": ("M6.3 6.5v11", "M17.5 7v10l-7.6-5z"), "skipNext": ("M17.7 6.5v11", "M6.5 7v10l7.6-5z"), "forward": ("", "M5 7.6v8.8l5.8-4.4zM13.2 7.6v8.8l5.8-4.4z"),
 "shuffle": ("M4 7h2.5c2 0 3.2 1 4.3 2.7l2.4 4.6c1.1 1.7 2.3 2.7 4.3 2.7H19M16 14l3 3-3 3M4 17h2.5c1.5 0 2.5-.6 3.4-1.6M14.1 8.6c.9-1 1.9-1.6 3.4-1.6H19M16 4l3 3-3 3",),
 "repeat": (LOOP,), "repeatOne": (LOOP + "M11 10.6l1.4-1v4.8",),
 "music": ("M9 17.5V7.1a2 2 0 0 1 1.6-2l6-1.2A2 2 0 0 1 19 5.9v9.6" + ring(6.5, 17.5, 2.5) + ring(16.5, 15.5, 2.5),),
 "musicVideo": (SCREEN + "M11.3 14.5V9.2l3.6-.9v4.9" + ring(9.9, 14.5, 1.4) + ring(13.5, 13.2, 1.4),), "album": (ALL + ring(12, 12, 2.6),),
 "playlist": ("M4 6h11.5M4 11h8M4 16h5M17 17.3V8.2c.5 1.6 1.7 2.4 3.5 2.6" + ring(14.7, 17.3, 2.3),), "queueAdd": ("M4 6.5h14M4 11.5h9M4 16.5h6M17.5 13v7M14 16.5h7",),
 "playNext": ("M12 6.5h8M4 12h16M4 17.5h11", "M5 4.9v3.2l2.6-1.6z"), "clear": ("M4 6.5h16M4 12h9M4 17.5h6M15.5 14.5l5 5M20.5 14.5l-5 5",),
 "lyrics": ("M7 3.5h10a4 4 0 0 1 4 4v6a4 4 0 0 1-4 4h-5.2l-3.7 3.1c-.5.42-1.1.1-1.1-.5v-2.6a4 4 0 0 1-4-4v-6a4 4 0 0 1 4-4zM7.4 8.8h9.2M7.4 12.3h5",),
 "mix": (ring(8.7, 12, 5.7) + ring(15.3, 12, 5.7), "M12 7.6a5.7 5.7 0 0 1 0 8.8a5.7 5.7 0 0 1 0-8.8z"),
 "radio": ("M8.1 15.9a5.5 5.5 0 0 1 0-7.8M15.9 8.1a5.5 5.5 0 0 1 0 7.8M5 19a9.9 9.9 0 0 1 0-14M19 5a9.9 9.9 0 0 1 0 14", ring(12, 12, .9)),
 "wave": ("M4 10.2v3.6M8 6.5v11M12 3.5v17M16 7.5v9M20 10.2v3.6",), "waveLow": ("M6 10.5v3M12 7.5v9M18 10.5v3",),
 "volume": ("M15.5 9a4.2 4.2 0 0 1 0 6M18.3 6.2a8.2 8.2 0 0 1 0 11.6", SPEAKER), "speakers": (box(6, 3, 12, 18, 3.5) + ring(12, 14.3, 3) + dot(12, 7.2),),
}
ICONS = {k: tuple(list(v) + [""] * (3 - len(v))) for k, v in ICONS.items()}

def svg(k, color="currentColor", size=24):
    line, solid, holed = ICONS[k]; o = ""
    if holed: o += f'<path fill="{color}" fill-rule="evenodd" d="{holed}"/>'
    s = f'stroke="{color}" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"'
    if solid: o += f'<path fill="{color}" {s} d="{solid}"/>'
    if line: o += f'<path fill="none" {s} d="{line}"/>'
    return f'<svg xmlns="http://www.w3.org/2000/svg" width="{size}" height="{size}" viewBox="0 0 24 24">{o}</svg>'

here = os.path.dirname(os.path.abspath(__file__)); root = os.path.join(here, "..", "..")
def put(p, s):
    p = os.path.join(root, p); os.makedirs(os.path.dirname(p), exist_ok=True)
    if not os.path.exists(p) or open(p).read() != s: open(p, "w").write(s)

def web():
    for k in ICONS: put(f"design/icons/web/{k}.svg", svg(k) + "\n")
    put("design/icons/web/sprite.svg", '<svg xmlns="http://www.w3.org/2000/svg">\n' + "\n".join(svg(k).replace('<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24"', f'<symbol id="{k}"').replace("</svg>", "</symbol>") for k in ICONS) + "\n</svg>\n")
    put("design/icons/web/icons.json", json.dumps({k: {a: b for a, b in zip(("line", "solid", "holed"), v) if b} for k, v in ICONS.items()}, indent=1) + "\n")

def android():
    out = ["package app.monarth.android", "", "// Written by design/icons/icons.py: change the icons there.", "", "import androidx.compose.ui.graphics.vector.ImageVector", "", "/** Monarth's own icons: one line, 2 of 24 wide, with round ends and soft corners. */", "object Ic {"]
    for k, v in ICONS.items(): out.append(f'    val {k}: ImageVector by lazy {{ glyph("{k}", "{v[0]}", "{v[1]}", "{v[2]}") }}')
    out.append("    /** by name (Icon) */\n    fun named(name: String): ImageVector? = when (name) {")
    out += [f'        "{k}" -> {k}' for k in ICONS] + ["        else -> null\n    }\n}\n"]
    put("android/app/src/main/java/app/monarth/android/Icons.kt", "\n".join(out))
    for f, k in dict(ic_heart="heart", ic_heart_empty="heartLine", ic_home="home", ic_library="libraries", ic_next="skipNext", ic_pause="pause", ic_phone="phone", ic_play="play", ic_playing="music", ic_previous="skipPrev", ic_shuffle="shuffle").items():
        line, solid, holed = ICONS[k]; s = 'android:strokeColor="#FFFFFFFF" android:strokeWidth="2" android:strokeLineCap="round" android:strokeLineJoin="round" '; o = ""
        if holed: o += f'    <path android:fillColor="#FFFFFFFF" android:fillType="evenOdd" android:pathData="{holed}" />\n'
        if solid: o += f'    <path android:fillColor="#FFFFFFFF" {s}android:pathData="{solid}" />\n'
        if line: o += f'    <path {s}android:pathData="{line}" />\n'
        put(f"android/app/src/main/res/drawable/{f}.xml", f'<?xml version="1.0" encoding="utf-8"?>\n<!-- written by design/icons/icons.py -->\n<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24">\n{o}</vector>\n')

def iphone():
    d = "ios/JellyUI/Assets.xcassets/Icons"
    put(d + "/Contents.json", '{\n  "info" : { "author" : "xcode", "version" : 1 },\n  "properties" : { "provides-namespace" : false }\n}\n')
    for k in ICONS:
        put(f"{d}/ic.{k}.imageset/icon.svg", svg(k, "#000000") + "\n")
        put(f"{d}/ic.{k}.imageset/Contents.json", '{\n  "images" : [ { "filename" : "icon.svg", "idiom" : "universal" } ],\n  "info" : { "author" : "xcode", "version" : 1 },\n  "properties" : { "preserves-vector-representation" : true, "template-rendering-intent" : "template" }\n}\n')

if __name__ == "__main__":
    web(); android(); iphone(); print(len(ICONS), "icons")
