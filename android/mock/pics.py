"""Pictures made on the fly: a gradient, a few shapes and the item's name, as PNG. Standard library only."""
import colorsys
import random
import struct
import zlib

_F = {
    " ": "0000000000", "!": "00005F0000", "&": "3649552250", "'": "0005030000", "-": "0808080808", ".": "0060600000",
    "/": "2010080402", ":": "0036360000", "0": "3E5149453E", "1": "00427F4000", "2": "4261514946", "3": "2141454B31",
    "4": "1814127F10", "5": "2745454539", "6": "3C4A494930", "7": "0171090503", "8": "3649494936", "9": "064949291E",
    "A": "7E1111117E", "B": "7F49494936", "C": "3E41414122", "D": "7F4141221C", "E": "7F49494941", "F": "7F09090901",
    "G": "3E4149497A", "H": "7F0808087F", "I": "00417F4100", "J": "2040413F01", "K": "7F08142241", "L": "7F40404040",
    "M": "7F020C027F", "N": "7F0408107F", "O": "3E4141413E", "P": "7F09090906", "Q": "3E4151215E", "R": "7F09192946",
    "S": "4649494931", "T": "01017F0101", "U": "3F4040403F", "V": "1F2040201F", "W": "3F4038403F", "X": "6314081463",
    "Y": "0708700807", "Z": "6151494543",
}
FONT = {k: [int(v[i:i + 2], 16) for i in range(0, 10, 2)] for k, v in _F.items()}


def png(w, h, rows, alpha=False):
    raw = b"".join(b"\0" + bytes(r) for r in rows)

    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6 if alpha else 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw, 3)) + chunk(b"IEND", b""))


def wrap(text, n):
    lines, cur = [], ""
    for word in text.split():
        if cur and len(cur) + 1 + len(word) > n:
            lines.append(cur)
            cur = word
        else:
            cur = (cur + " " + word).strip()
    return (lines + [cur]) if cur else lines


def text(rows, w, h, x, y, s, size, colour):
    """draws `s` with its top left corner at x, y; `size`: pixels per dot"""
    n = len(colour)
    dot = bytes(colour) * size
    for i, ch in enumerate(s.upper()):
        for cx, bits in enumerate(FONT.get(ch, FONT[" "])):
            px = x + (i * 6 + cx) * size
            if px < 0 or px + size > w:
                continue
            for cy in range(7):
                if bits >> cy & 1:
                    for yy in range(max(0, y + cy * size), min(h, y + (cy + 1) * size)):
                        rows[yy][px * n:(px + size) * n] = dot


def block(rows, w, h, label, centre=False, colour=(255, 255, 255)):
    """the label, wrapped, along the bottom (or in the middle)"""
    size = max(1, min(w, h) // 90)
    lines = wrap(label, max(4, int(w * 0.86) // (6 * size)))[:4]
    line = 9 * size
    y = (h - line * len(lines)) // 2 if centre else h - line * len(lines) - max(4, h // 16)
    for k, s in enumerate(lines):
        x = (w - len(s) * 6 * size) // 2 if centre else max(2, w // 16)
        text(rows, w, h, x, y + k * line, s, size, colour)


def picture(seed, w, h, label=""):
    """the same seed always gives the same colours and shapes, at any size"""
    r = random.Random(seed)
    hue, sat = r.random(), r.uniform(0.35, 0.9)
    a = colorsys.hls_to_rgb(hue, r.uniform(0.16, 0.42), sat)
    b = colorsys.hls_to_rgb((hue + r.uniform(0.08, 0.45)) % 1, r.uniform(0.35, 0.68), sat)
    n = w + h
    flip = r.random() < 0.5

    def ramp(c, d):
        out = bytearray(n * 3)
        for i in range(n):
            t = i / (n - 1)
            for k in range(3):
                out[i * 3 + k] = int(255 * (c[k] * (1 - t) + d[k] * t))
        return bytes(out)
    base = ramp(a, b)
    rows = [bytearray(base[3 * (h - y if flip else y):3 * ((h - y if flip else y) + w)]) for y in range(h)]
    for _ in range(r.randint(2, 4)):
        c = colorsys.hls_to_rgb((hue + r.uniform(-0.2, 0.5)) % 1, r.uniform(0.3, 0.75), sat)
        k = r.uniform(0.35, 0.8)
        lut = ramp(tuple(a[i] * (1 - k) + c[i] * k for i in range(3)), tuple(b[i] * (1 - k) + c[i] * k for i in range(3)))
        cx, cy, size = r.uniform(0, 1) * w, r.uniform(0, 0.8) * h, r.uniform(0.12, 0.42) * min(w, h)
        kind = r.choice(["disc", "disc", "bar", "diamond"])
        for y in range(max(0, int(cy - size)), min(h, int(cy + size))):
            dy = y - cy
            if kind == "disc":
                half = max(0.0, size * size - dy * dy) ** 0.5
            elif kind == "diamond":
                half = size - abs(dy)
            else:
                if abs(dy) > size * 0.18:
                    continue
                half = size * 2.2
            x0, x1 = max(0, int(cx - half)), min(w, int(cx + half))
            if x1 > x0:
                o = h - y if flip else y
                rows[y][x0 * 3:x1 * 3] = lut[3 * (o + x0):3 * (o + x1)]
    if label:
        block(rows, w, h, label)
    return png(w, h, rows)


def logo(label, w, h):
    """a title's name in white on nothing"""
    rows = [bytearray(w * 4) for _ in range(h)]
    size = 1
    while size < 40 and len(wrap(label, w // (6 * (size + 1)))) * 9 * (size + 1) <= h and max(len(x) for x in label.split() or ["x"]) * 6 * (size + 1) <= w:
        size += 1
    lines = wrap(label, max(1, w // (6 * size)))
    y = (h - len(lines) * 9 * size) // 2
    for k, s in enumerate(lines):
        text(rows, w, h, (w - len(s) * 6 * size) // 2, y + k * 9 * size, s, size, (255, 255, 255, 255))
    return png(w, h, rows, True)


def sheet(seed, w, h, cols, lines, first, interval, count):
    """one Trickplay sheet: cols x lines stills of w x h, each with its time on it"""
    out = [bytearray(w * cols * 3) for _ in range(h * lines)]
    for i in range(cols * lines):
        n = first + i
        if n >= count:
            break
        sec = n * interval // 1000
        col = colorsys.hls_to_rgb((random.Random(seed).random() + n / count) % 1, 0.32, 0.6)
        band = bytes(int(255 * c) for c in col) * w
        still = [bytearray(band) for _ in range(h)]
        stamp = "%d:%02d" % (sec // 60, sec % 60)
        text(still, w, h, (w - len(stamp) * 36) // 2, (h - 42) // 2, stamp, 6, (255, 255, 255))
        x, y = (i % cols) * w * 3, (i // cols) * h
        for k in range(h):
            out[y + k][x:x + w * 3] = still[k]
    return png(w * cols, h * lines, out)
