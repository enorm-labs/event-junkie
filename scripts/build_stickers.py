#!/usr/bin/env python3
"""Build the print-ready launch stickers in docs/branding/stickers/ (#481).

The masked raver, one recurring character in two print looks (stencil: violet, black, white; copy shop: cream, black,
yellow). Every design is an Outdoor-Aufkleber on white film, 4/0, built to its datasheet:

  72h      85 x 55 mm, in both looks. The 72-hour hot take from a Berlin club meme, English only.
  quote    85 x 55 mm, stencil. Two German football lines: "Nach der Party ist vor der Party", "Nur nach Hause".
  wanted   85 x 55 mm, copy shop. A classified ad per event type; the QR code opens that type's events.
  mini     50 x 50 mm, stencil. The raver's face alone, the address up the side, no QR code.

Each design is composed as an SVG in millimetres, rendered to an RGB PDF by rsvg-convert, then rewritten as DeviceCMYK
with set ink values. A converter would turn #111111 into a four-ink grey, and small type and QR modules would then
depend on register. Every RGB value in the artwork is therefore a marker for exactly one ink, and an unmapped one fails
the build. A design with cut paths gets them in the CutContour spot colour a die-cut product asks for.

Run it through build-stickers.sh, which pins the packages this imports.
"""

import argparse
import math
import random
import re
import subprocess
import sys
import tempfile
from dataclasses import dataclass
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
BRANDING = REPO / "docs/branding"
GEIST = REPO / "events-frontend/node_modules/@fontsource-variable/geist/files/geist-latin-wght-normal.woff2"
# The logo's face, for the lead beside a QR code. OFL 1.1; the licence sits beside the file.
LOGO_FONT = REPO / "tools/branding/fonts/RubikDistressed-Regular.ttf"

sys.path.insert(0, str(REPO / "scripts"))
from outline_text import outline  # noqa: E402

PT = 72 / 25.4
SITE = "https://event-junkie.de/"

INK, PAPER = "#111111", "#ffffff"
VIOLET_LIGHT = "#823feb"
CREAM, YELLOW = "#f3eee2", "#ffe100"
# The highlighter. Yellow is almost as light as the cream paper, so in grey, or to a colour-blind eye, a yellow strip
# vanishes. A deeper marker stays a step darker than the paper.
MARKER = "#ffbf00"

CMYK = {
    PAPER: (0, 0, 0, 0),  # the white film is the white
    INK: (0, 0, 0, 1),
    VIOLET_LIGHT: (0.65, 0.8, 0, 0),  # outside the CMYK gamut, so it prints duller than on screen
    CREAM: (0, 0.02, 0.08, 0),  # the copy-shop paper
    YELLOW: (0, 0.1, 1, 0),
    MARKER: (0, 0.3, 1, 0),
}


@dataclass(frozen=True)
class Sheet:
    """A product's trim size and the bleed and safe zone its Flyeralarm datasheet sets."""

    w: float
    h: float
    bleed: float
    safe: float
    corner: float = 0.0


MAIN = Sheet(85, 55, 1, 3, corner=2)
MINI = Sheet(50, 50, 1, 4, corner=2)

STAMP = "lockup-club-stamp.svg"

# The masked raver: one recurring character, in two print looks. "Stencil" is violet, black and white with overspray;
# "copy shop" is cream, black and yellow, the yellow out of register, the black with toner dropouts.
STENCIL = {"ground": VIOLET_LIGHT, "skin": PAPER, "ribs": VIOLET_LIGHT, "shirt": VIOLET_LIGHT, "lead": YELLOW}
COPY_SHOP = {"ground": CREAM, "skin": YELLOW, "ribs": CREAM, "shirt": INK, "lead": INK}

# (headline, the footnote it hangs from, the punchline, the page the QR code opens)
HOT_TAKE = (
    ["It’s actually good", "for you to party", "for 72 hours.*"],
    ["*I didn’t say it’s fun.", "Someone has to do it."],
    ["To keep the club", "culture alive."],
)
# Two German football lines, for the spot where they land: the toilets of a pub that shows the match, an exit door.
QUOTES = {
    "nach-der-party": (
        "np",
        "week",
        ["Nach der Party", "ist vor", "der Party."],
        ["Was diese Woche", "noch läuft:"],
        False,
    ),
    "nach-hause": ("nh", "", ["Nur nach Hause", "geh’n wir", "nicht."], ["Wo die Nacht", "weitergeht:"], True),
}
# A classified ad per event type; the QR code opens the events list filtered to that type.
WANTED = {
    "quiz": ("wq", "QUIZ", "Besserwisser", ["für den nächsten Quizabend.", "Recht haben erwünscht."]),
    "party": ("wp", "PARTY", "Durchmacher", ["für die nächste lange Nacht.", "Sonnenaufgang erwünscht."]),
    "kino": ("wk", "SCREENING", "Sitzenbleiber", ["für den nächsten Kinoabend.", "Abspann gucken erwünscht."]),
    "kunst": ("wa", "EXHIBITION", "Rumsteher", ["für die nächste Vernissage.", "Kunstverstand optional."]),
}


def text_path(text, size, x, baseline, weight, anchor="start", room=None):
    d, width, _ = outline(str(GEIST), text, size, x, baseline, 0.0, anchor, weight, 3)
    if room is not None and width > room:
        sys.exit(f"error: {text!r} is {width:.1f} mm wide, the layout leaves {room:.1f}")
    return d


def fitted(text, x, baseline, width, fill):
    """The text set exactly as wide as width, as the address under a QR code is."""
    _, natural, _ = outline(str(GEIST), text, 1.0, 0, 0, 0.0, "start", 640, 3)
    return f'<path d="{text_path(text, width / natural, x, baseline, 640)}" fill="{fill}"/>'


def stamp_mark():
    """The club stamp without its caption: the frame loses the caption's 12 units, so the wordmark sits centred."""
    src = re.sub(r"<!--.*?-->", "", (BRANDING / STAMP).read_text(), flags=re.S)
    src = src.replace(re.findall(r'<path d="[^"]+" fill="currentColor" />', src)[1], "")
    for old, new in (
        ('viewBox="0 0 320 110"', 'viewBox="0 0 320 98"'),
        ('width="320" height="110"', 'width="320" height="98"'),
        ("rotate(-2.5 160 55)", "rotate(-2.5 160 49)"),
        ('height="90"', 'height="78"'),
        ('height="73"', 'height="61"'),
    ):
        assert old in src, old
        src = src.replace(old, new)

    # the wear along the bottom frame moves up with it, each speck's rotation centre too
    def lift(m):
        y = float(m[2])
        return m[0].replace(m[2], f"{y - 12:.1f}") if y > 55 else m[0]

    return re.sub(r'<ellipse cx="([\d.]+)" cy="([\d.]+)"[^>]*>', lift, src)


def nest(src, x, y, width, color, suffix):
    """A brand file inlined as a nested <svg>; its ids get a suffix so two placements cannot collide."""
    view_box = re.search(r'viewBox="([^"]+)"', src).group(1)
    vw, vh = map(float, view_box.split()[2:])
    body = src[src.index(">", src.index("<svg")) + 1 : src.rindex("</svg>")]
    for old in set(re.findall(r'id="([^"]+)"', body)):
        body = body.replace(f'id="{old}"', f'id="{old}-{suffix}"').replace(f"url(#{old})", f"url(#{old}-{suffix})")
    frame = f'x="{x}" y="{y}" width="{width}" height="{width * vh / vw:.3f}" viewBox="{view_box}"'
    return f'<svg {frame} style="color:{color}">{body}</svg>'


def qr_path(url, x, y, size):
    import segno

    qr = segno.make(url, error="q", micro=False)
    m = size / qr.symbol_size(border=0)[0]
    cells = (
        f"M{x + c * m:.3f} {y + r * m:.3f}h{m:.3f}v{m:.3f}h-{m:.3f}z"
        for r, row in enumerate(qr.matrix)
        for c, dark in enumerate(row)
        if dark
    )
    return "".join(cells), m


def document(sheet, inner):
    b = sheet.bleed
    return (
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{sheet.w + 2 * b}mm" height="{sheet.h + 2 * b}mm" '
        f'viewBox="{-b} {-b} {sheet.w + 2 * b} {sheet.h + 2 * b}">{inner}</svg>'
    )


def trimmed(sheet, inner, surface=None, pad=0.0):
    """The sticker as it comes off the sheet, on an optional surface for the preview."""
    s = sheet
    under = f'<rect x="{-pad}" y="{-pad}" width="{s.w + 2 * pad}" height="{s.h + 2 * pad}" fill="{surface}"/>'
    return (
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{s.w + 2 * pad}mm" height="{s.h + 2 * pad}mm" '
        f'viewBox="{-pad} {-pad} {s.w + 2 * pad} {s.h + 2 * pad}">{under if surface else ""}'
        f'<clipPath id="trim"><rect width="{s.w}" height="{s.h}" rx="{s.corner}"/></clipPath>'
        f'<g clip-path="url(#trim)">{inner}</g></svg>'
    )


def ground(sheet, colour):
    b = sheet.bleed
    return f'<rect x="{-b}" y="{-b}" width="{sheet.w + 2 * b}" height="{sheet.h + 2 * b}" fill="{colour}"/>'


RAVER_HEAD = (
    "M50 3 C70 3 83 20 83 45 C83 62 79 76 73 86 C69 93 66 99 66 106 C66 114 67.5 122 69 132 L31 132 "
    "C32.5 122 34 114 34 106 C34 99 31 93 27 86 C21 76 17 62 17 45 C17 20 30 3 50 3 Z"
)
# Two eye holes joined by a narrow bridge, their top edges sloping down to it: the stare from the meme.
RAVER_HOLES = (
    "M23.5 50 C27 42 39 40.5 48.6 47.5 L48.8 53 C42 57.5 29.5 56.5 23.5 50 Z",
    "M76.5 50 C73 42 61 40.5 51.4 47.5 L51.2 53 C58 57.5 70.5 56.5 76.5 50 Z",
)
MOUTH_SHUT = "M44 76 C44 70.5 56 70.5 56 76 C56 82 44 82 44 76 Z"
MOUTH_SINGING = "M42 79 C42 70 58 70 58 79 C58 89 42 89 42 79 Z"
MOUTH_YELL = "M39.5 78 C39.5 67.5 60.5 67.5 60.5 78 C60.5 88.5 39.5 88.5 39.5 78 Z"
MOUTHS = {"shut": MOUTH_SHUT, "singing": MOUTH_SINGING, "yell": MOUTH_YELL}


def dots(rng, n, box, radius, colour):
    x0, y0, x1, y1 = box
    return "".join(
        f'<circle cx="{rng.uniform(x0, x1):.2f}" cy="{rng.uniform(y0, y1):.2f}" r="{rng.uniform(*radius):.2f}" '
        f'fill="{colour}"/>'
        for _ in range(n)
    )


def raver(x, y, h, look, uid, mouth="shut"):
    """The masked raver from a Berlin club meme: a knitted balaclava with a long neck, the head tilted, a deadpan
    squint, a white T-shirt with the club stamp on the chest.

    Drawn after the meme, not traced from it. 100 x 140 units; the T-shirt runs on to 175, into any bleed.
    """
    k = h / 140
    rng = random.Random(72)
    skin, ground_c = look["skin"], look["ground"]
    copy_shop = look is COPY_SHOP
    ribs = "".join(
        f'<path d="M{cx} 0 C{cx + (cx - 50) * 0.22} 40 {cx + (cx - 50) * 0.15} 85 {cx} 130" fill="none" '
        f'stroke="{look["ribs"]}" stroke-width="0.45" stroke-dasharray="1.1 2.6"/>'
        for cx in range(20, 84, 6)
    )
    toner = dots(rng, 240, (17, 3, 83, 129), (0.25, 0.9), ground_c) if copy_shop else ""
    holes = ""
    for d in (*RAVER_HOLES, MOUTHS[mouth]):
        if copy_shop:  # the yellow pass lands off register and leaves a sliver of paper
            holes += f'<path d="{d}" fill="{ground_c}" transform="translate(-1.6 -1)"/>'
        holes += f'<path d="{d}" fill="{skin}"/>'
    lid = f'fill="none" stroke="{INK}" stroke-width="1.6" stroke-linecap="round"'
    inside = {
        "shut": f'<path d="M46 76 C48 74.6 52 74.6 54 76 C52 77.6 48 77.6 46 76 Z" fill="{INK}"/>',
        "singing": f'<path d="M45.5 80 C45.5 74.5 54.5 74.5 54.5 80 C54.5 86 45.5 86 45.5 80 Z" fill="{INK}"/>',
        # The Wazzup yell: the mouth wide open, the tongue hanging out over the knit.
        "yell": f'<path d="M41.2 78 C41.2 69.8 58.8 69.8 58.8 78 C58.8 86.2 41.2 86.2 41.2 78 Z" fill="{INK}"/>'
        f'<path d="M43 80.5 C42.6 90 45.6 101 50 101 C54.4 101 57.4 90 57 80.5 C54 83.6 46 83.6 43 80.5 Z" '
        f'fill="{skin}" stroke="{INK}" stroke-width="1.1" stroke-linejoin="round"/>'
        f'<path d="M50 86 V96" fill="none" stroke="{INK}" stroke-width="0.8" stroke-linecap="round"/>',
    }
    mouth = inside[mouth]
    # Squinting: narrow whites, the irises cut by both lids, the lower lid raised.
    whites = (
        "M29 51 C33 48 41 47.5 45.5 50 C41.5 52.6 33.5 53 29 51 Z",
        "M54.5 50 C59 47.5 67 48 71 51 C66.5 53 58.5 52.6 54.5 50 Z",
    )
    face = ""
    for i, (d, cx) in enumerate(zip(whites, (37.6, 62.4), strict=True)):
        face += (
            f'<clipPath id="eye-{uid}-{i}"><path d="{d}"/></clipPath><path d="{d}" fill="{PAPER}"/>'
            f'<g clip-path="url(#eye-{uid}-{i})"><circle cx="{cx}" cy="50.2" r="2.6" fill="{INK}"/>'
            f'<circle cx="{cx + 0.7}" cy="49.5" r="0.55" fill="{PAPER}"/></g>'
        )
    face += (
        f'<path d="M28.5 51 C33 47.4 41 46.9 46 49.6 M54 49.6 C59 46.9 67 47.4 71.5 51" {lid}/>'
        f'<path d="M30.5 52 C35 53.4 41 53.1 44.5 51.2 M55.5 51.2 C59 53.1 65 53.4 69.5 52" fill="none" '
        f'stroke="{INK}" stroke-width="0.8" stroke-linecap="round"/>' + mouth
    )
    # A crew-neck T-shirt with sloping shoulders.
    shirt = (
        f'<path d="M-14 175 L-14 137 C-6 125 10 119 26 116.5 C37 127.5 63 127.5 74 116.5 C90 119 106 125 114 137 '
        f'L114 175 Z" fill="{PAPER}" stroke="{INK}" stroke-width="2.6" stroke-linejoin="round"/>'
    )
    head = (
        f'<clipPath id="head-{uid}"><path d="{RAVER_HEAD}"/></clipPath>'
        f'<path d="{RAVER_HEAD}" fill="{INK}"/><g clip-path="url(#head-{uid})">{ribs}{toner}</g>'
    )
    # The balaclava runs down into the collar, so the head goes first and the T-shirt over it. The head leans a little.
    # Behind the neck: the dark inside of the T-shirt, so no ground shows round it.
    back = f'<path d="M25 116.5 C36 110 64 110 75 116.5 C64 128 36 128 25 116.5 Z" fill="{INK}"/>'
    tilted = back + f'<g transform="rotate(-8 50 118)">{head}</g>'
    shirt += nest(stamp_mark(), 26.0, 126.8, 48.0, INK, f"tee-{uid}")  # the homepage's club stamp, no caption
    face_g = f'<g transform="rotate(-8 50 118)">{holes}{face}</g>'
    return f'<g transform="translate({x:.3f} {y:.3f}) scale({k:.5f})">{tilted}{shirt}{face_g}</g>'


def path_points(d, steps=24):
    """Points along an absolute M/L/C path, with the unit tangent at each."""
    tokens = re.findall(r"[MLCZ]|-?[\d.]+", d)
    pts, cur, i = [], (0.0, 0.0), 0
    while i < len(tokens):
        op = tokens[i]
        if op == "M":
            cur, i = (float(tokens[i + 1]), float(tokens[i + 2])), i + 3
        elif op == "L":
            end = (float(tokens[i + 1]), float(tokens[i + 2]))
            for j in range(steps):
                t = j / steps
                pts.append(
                    (
                        (cur[0] + (end[0] - cur[0]) * t, cur[1] + (end[1] - cur[1]) * t),
                        (end[0] - cur[0], end[1] - cur[1]),
                    )
                )
            cur, i = end, i + 3
        elif op == "C":
            c1, c2, end = ((float(tokens[i + n]), float(tokens[i + n + 1])) for n in (1, 3, 5))
            for j in range(steps):
                t, u = j / steps, 1 - j / steps
                pt = tuple(
                    u**3 * a + 3 * u * u * t * b + 3 * u * t * t * c + t**3 * e
                    for a, b, c, e in zip(cur, c1, c2, end, strict=True)
                )
                tan = tuple(
                    3 * u * u * (b - a) + 6 * u * t * (c - b) + 3 * t * t * (e - c)
                    for a, b, c, e in zip(cur, c1, c2, end, strict=True)
                )
                pts.append((pt, tan))
            cur, i = end, i + 7
        else:
            i += 1
    return pts


def overspray(x, y, h, seed):
    """Spray-paint mist along the raver's outline: fine dots, densest at the stencil edge, gone within about 2 mm."""
    k = h / 140
    rng = random.Random(seed)
    turn = math.radians(-8)

    def tilt(px, py):
        dx, dy = px - 50, py - 118
        return 50 + dx * math.cos(turn) - dy * math.sin(turn), 118 + dx * math.sin(turn) + dy * math.cos(turn)

    edge = []
    for (px, py), (tx, ty) in path_points(RAVER_HEAD):
        if py > 112:
            continue
        (qx, qy), (ex, ey) = tilt(px, py), tilt(px + tx * 0.01, py + ty * 0.01)
        nx, ny = ey - qy, -(ex - qx)
        if nx * (qx - 50) + ny * (qy - 55) < 0:
            nx, ny = -nx, -ny
        edge.append((qx, qy, nx, ny, 0.0))
    for d in ("M-14 137 C-6 125 10 119 26 116.5", "M74 116.5 C90 119 106 125 114 137"):
        for (px, py), (tx, ty) in path_points(d):
            nx, ny = ty, -tx
            if ny > 0:
                nx, ny = -nx, -ny
            edge.append((px, py, nx, ny, 1.3))
    out = []
    for _ in range(2600):
        px, py, nx, ny, start = rng.choice(edge)
        norm = math.hypot(nx, ny) or 1
        dist = start + rng.expovariate(1 / 2.4)
        jx, jy = rng.gauss(0, 0.8), rng.gauss(0, 0.8)
        cx, cy = px + nx / norm * dist + jx * 0.3, py + ny / norm * dist + jy * 0.3
        r = max(0.03, rng.uniform(0.04, 0.12) * (1.2 - min(dist, 6) / 8))
        out.append(f'<circle cx="{x + cx * k:.2f}" cy="{y + cy * k:.2f}" r="{r:.3f}" fill="{INK}"/>')
    return "".join(out)


def outlined(text, size, x, baseline, room, fill, width):
    """The meme's subtitle: heavy type with a thick black outline behind it."""
    d = text_path(text, size, x, baseline, 800, room=room)
    paint = f'stroke="{INK}" stroke-width="{width}" stroke-linejoin="round" paint-order="stroke"'
    return f'<path d="{d}" fill="{fill}" {paint}/>'


def marked(text, size, x, baseline, room, seed):
    """Black type on a crooked strip of highlighter."""
    d, width, _ = outline(str(GEIST), text, size, x, baseline, 0.0, "start", 860, 3)
    if width > room:
        sys.exit(f"error: {text!r} is {width:.1f} mm wide, the layout leaves {room:.1f}")
    rng = random.Random(seed)
    j = [rng.uniform(-0.4, 0.4) for _ in range(4)]
    top, low = baseline - size * 0.95, baseline + size * 0.32
    strip = (
        f'<path d="M{x - 1.2} {top + j[0]} L{x + width + 1.0} {top - 0.4 + j[1]} L{x + width + 1.5} {low + j[2]} '
        f'L{x - 0.8} {low + 0.3 + j[3]} Z" fill="{MARKER}"/>'
    )
    return strip + f'<path d="{d}" fill="{INK}"/>'


def qr_panel(url, x, y, size, panel):
    qr, _ = qr_path(url, x, y, size)
    q = 1.2
    return (
        f'<rect x="{x - q}" y="{y - q}" width="{size + 2 * q}" height="{size + 2 * q}" rx="0.8" fill="{panel}"/>'
        f'<path d="{qr}" fill="{INK}"/>'
    )


def copy_shop_ground(sheet, seed):
    """Cream paper with photocopier dust."""
    b = sheet.bleed
    return ground(sheet, CREAM) + dots(
        random.Random(seed), int(sheet.w * sheet.h / 33), (-b, -b, sheet.w + b, sheet.h + b), (0.05, 0.18), INK
    )


def hot_take_motif(code, look):
    """The 72-hour hot take from a Berlin club meme. English only; the punchline is the biggest line."""
    s = MAIN
    url = f"{SITE}?s={code}"
    x = s.safe + 1
    room = 46 - x
    heads, footnote, punch = HOT_TAKE
    if look is STENCIL:
        art = ground(s, VIOLET_LIGHT) + overspray(49.0, 2.0, 50.0, 1)
        art += raver(49.0, 2.0, 50.0, look, code)
        for i, t in enumerate(heads):
            art += outlined(t, 4.2, x, 8.6 + i * 5.1, room, YELLOW, 0.9)
        for i, t in enumerate(punch):
            art += outlined(t, 4.9, x, 26.4 + i * 5.5, room, PAPER, 1.0)
        small, panel = PAPER, PAPER
    else:
        art = copy_shop_ground(s, 3) + raver(48.5, 2.0, 50.0, look, code)
        for i, t in enumerate(heads):
            art += f'<path d="{text_path(t, 4.2, x, 8.6 + i * 5.1, 820, room=room)}" fill="{INK}"/>'
        for i, t in enumerate(punch):
            art += marked(t, 4.9, x, 26.6 + i * 5.6, room, i)
        small, panel = INK, CREAM
    # The footnote sits at the foot beside the QR code, the address under it; the club stamp is on the T-shirt.
    art += qr_panel(url, x + 1.2, 35.6, 12.0, panel)
    art += fitted("event-junkie.de", x if look is STENCIL else x + 1.2, 51.0, 14.4 if look is STENCIL else 12.0, small)
    for i, t in enumerate(footnote):
        art += f'<path d="{text_path(t, 2.05, x + 15.4, 44.2 + i * 2.9, 520, room=room - 17.0)}" fill="{small}"/>'
    return document(s, art), trimmed(s, art), url


def quote_motif(name):
    """A German football line in the meme's subtitle style, the raver beside it. Stencil look.

    The line runs over three short lines so it fills the column; the lead sits beside the QR code in the logo's face, an
    arrow pointing at the code."""
    s = MAIN
    code, page, lines, lead, singing = QUOTES[name]
    url = f"{SITE}{page}?s={code}"
    x = s.safe + 1
    room = 46 - x
    art = ground(s, VIOLET_LIGHT) + overspray(49.0, 2.0, 50.0, len(name))
    art += raver(49.0, 2.0, 50.0, STENCIL, code, mouth="singing" if singing else "shut")
    for i, t in enumerate(lines):
        art += outlined(t, 5.3, x, 9.6 + i * 6.6, room, YELLOW, 1.1)
    art += qr_panel(url, x + 1.2, 35.6, 12.0, PAPER)
    art += fitted("event-junkie.de", x, 51.0, 14.4, PAPER)
    art += lead_beside(lead, x + 16.4, 39.6, room - 16.4)
    return document(s, art), trimmed(s, art), url


def lead_beside(lines, x, baseline, room):
    """The lead beside the QR code in Rubik Distressed, with a hand-drawn arrow back to the code."""
    size, step = 2.85, 3.8
    out, widest = "", 0.0
    texts = ""
    for i, t in enumerate(lines):
        d, w, _ = outline(str(LOGO_FONT), t, size, x, baseline + i * step, 0.0, "start", None, 3)
        if w > room:
            sys.exit(f"error: {t!r} is {w:.1f} mm wide, the layout leaves {room:.1f}")
        widest = max(widest, w)
        texts += f'<path d="{d}" fill="{PAPER}"/>'
    y = baseline + (len(lines) - 1) * step + 3.6
    arrow = (
        f"M{x + widest * 0.7:.2f} {y - 0.6:.2f} C{x + widest * 0.5:.2f} {y + 1.6:.2f} {x + 4:.2f} {y + 1.8:.2f} "
        f"{x - 1.6:.2f} {y - 0.2:.2f} M{x - 1.6:.2f} {y - 0.2:.2f} l1.9 -1.4 M{x - 1.6:.2f} {y - 0.2:.2f} l1.4 1.7"
    )
    for colour, w in ((INK, 1.5), (YELLOW, 0.7)):
        line = f'stroke="{colour}" stroke-width="{w}" stroke-linecap="round" stroke-linejoin="round"'
        out += f'<path d="{arrow}" fill="none" {line}/>'
    return out + texts


def wanted_motif(name):
    """A classified ad for one kind of evening, stamped, with tear-off strips. Copy-shop look, German."""
    s = MAIN
    code, event_type, role, lines = WANTED[name]
    url = f"{SITE}events?eventType={event_type}&s={code}"
    x = s.safe + 1
    art = copy_shop_ground(s, len(name) + 10)
    art += f'<path d="{text_path("GESUCHT:", 7.2, x, 11.0, 880, room=54)}" fill="{INK}"/>'
    art += marked(role, 6.0, x, 19.6, 54, len(name))
    for i, t in enumerate(lines):
        art += f'<path d="{text_path(t, 3.0, x, 26.0 + i * 3.9, 560, room=54)}" fill="{INK}"/>'
    art += mugshot(61.0, 3.4, 20.0, 27.0, code)
    # Tear-off strips: dashed cuts, each strip with the address on its side.
    top, strips, sw = 36.6, 5, 11.2
    cut = 'fill="none" stroke="' + INK + '" stroke-width="0.3" stroke-dasharray="1 0.8"'
    art += f'<path d="M{-s.bleed} {top} H{strips * sw}" {cut}/>'
    art += f'<path d="M{strips * sw} {top} V{s.h + s.bleed}" {cut}/>'
    for i in range(strips):
        sx = i * sw
        if i:
            art += f'<path d="M{sx} {top} V{s.h + s.bleed}" {cut}/>'
        label = text_path("event-junkie.de", 1.9, 0, 0, 640)
        cx, cy = sx + sw / 2 + 0.7, top + 1.6
        art += f'<path d="{label}" fill="{INK}" transform="translate({cx:.2f} {cy:.2f}) rotate(90)"/>'
    qs = 14.0
    art += qr_panel(url, s.w - s.safe - 1 - qs, s.h - s.safe - qs, qs, CREAM)
    return document(s, art), trimmed(s, art), url


def mugshot(x, y, w, h, uid):
    """The raver as a wanted photo: a white-bordered print, slightly tilted, held by two strips of yellow tape."""
    m = 1.0  # the print's white border
    clip = (
        f'<clipPath id="mug-{uid}"><rect x="{x + m}" y="{y + m}" width="{w - 2 * m}" height="{h - 2 * m}"/></clipPath>'
    )
    face = raver(x + m - 0.6, y + m + 0.4, (w - 2 * m + 1.2) * 1.4, COPY_SHOP, f"m{uid}")
    photo = (
        f'<rect x="{x}" y="{y}" width="{w}" height="{h}" fill="{PAPER}" stroke="{INK}" stroke-width="0.35"/>'
        f'<rect x="{x + m}" y="{y + m}" width="{w - 2 * m}" height="{h - 2 * m}" fill="{CREAM}"/>'
        f'<g clip-path="url(#mug-{uid})">{face}</g>'
    )
    tape = "".join(
        f'<rect x="{tx - 3.2}" y="{ty - 1.1}" width="6.4" height="2.2" fill="{YELLOW}" fill-opacity="0.85" '
        f'transform="rotate({a} {tx} {ty})"/>'
        for tx, ty, a in ((x + 1.5, y + 0.6, -38), (x + w - 1.5, y + 0.6, 34))
    )
    return f'<defs>{clip}</defs><g transform="rotate(4 {x + w / 2} {y + h / 2})">{photo}{tape}</g>'


def yell(lines, x, baselines, size, room):
    """Heavy outlined letters set one by one: a drawn-out U grows and wobbles, as a yell does."""
    out = ""
    for line, base in zip(lines, baselines, strict=True):
        cx, total = x, 0.0
        for i, ch in enumerate(line):
            grow = 1.0 + 0.05 * i if ch == "U" else 1.0
            d, w, _ = outline(str(GEIST), ch, size * grow, 0, 0, 0.0, "start", 880, 3)
            tilt = (-6 if i % 2 else 5) if ch == "U" else 0
            lift = (0.5 if i % 2 else -0.4) if ch == "U" else 0
            paint = f'stroke="{INK}" stroke-width="1.2" stroke-linejoin="round" paint-order="stroke"'
            out += (
                f'<path d="{d}" fill="{YELLOW}" {paint} '
                f'transform="translate({cx:.2f} {base + lift:.2f}) rotate({tilt} {w / 2:.2f} 0)"/>'
            )
            cx += w + size * 0.02
        total = cx - x
        if total > room:
            sys.exit(f"error: {line!r} is {total:.1f} mm wide, the layout leaves {room:.1f}")
    return out


def wazzup_motif():
    """The Wazzup yell from a beer advert, as Scary Movie parodied it: the raver yells, tongue out. English."""
    s = MAIN
    code = "wz"
    url = f"{SITE}?s={code}"
    x = s.safe + 1
    room = 46 - x
    art = ground(s, VIOLET_LIGHT) + overspray(49.0, 2.0, 50.0, 9)
    art += raver(49.0, 2.0, 50.0, STENCIL, code, mouth="yell")
    art += yell(["WAZZ", "UUUUUUP?!"], x, [12.0, 21.2], 6.1, room)
    art += qr_panel(url, x + 1.2, 35.6, 12.0, PAPER)
    # The answer to the yell sits beside the code it leads to.
    art += outlined("Check", 4.4, x + 16.4, 41.4, room - 16.4, PAPER, 0.9)
    art += outlined("event-junkie.de", 3.1, x + 16.4, 46.6, room - 16.4, PAPER, 0.8)
    return document(s, art), trimmed(s, art), url


def mini_motif():
    """The raver's face alone, the stamp on the T-shirt, the address up the side. No QR code: by the time people see
    this one, the big stickers have told them who it is. For the gaps between other stickers."""
    s = MINI
    x, y, h = 10.0, 3.5, 42.0
    art = ground(s, VIOLET_LIGHT) + overspray(x, y, h, 50) + raver(x, y, h, STENCIL, "mini")
    d = text_path("event-junkie.de", 2.4, 0, 0, 640)
    art += f'<path d="{d}" fill="{PAPER}" transform="translate({s.safe + 2.2} 40.5) rotate(-90)"/>'
    return document(s, art), trimmed(s, art)


def rgb_key(r, g, b):
    return tuple(round(float(v), 3) for v in (r, g, b))


INKS = {rgb_key(*(int(h[i : i + 2], 16) / 255 for i in (1, 3, 5))): cmyk for h, cmyk in CMYK.items()}
COLOUR_OP = re.compile(rb"(-?[\d.]+) (-?[\d.]+) (-?[\d.]+) (rg|RG)\b")


def svg_path_to_pdf(d, sheet):
    """SVG path data in sheet millimetres (M, L, C, Z only) as PDF operators in points, y flipped."""
    out = []
    for op, args in re.findall(r"([MLCZ])([^MLCZ]*)", d):
        nums = [float(v) for v in args.split()]
        pts = [
            f"{(x + sheet.bleed) * PT:.3f} {(sheet.h + sheet.bleed - y) * PT:.3f}"
            for x, y in zip(nums[::2], nums[1::2], strict=True)
        ]
        out.append("h" if op == "Z" else f"{' '.join(pts)} {dict(M='m', L='l', C='c')[op]}")
    return " ".join(out)


def to_cmyk(src, dst, sheet, cuts=()):
    """Rewrite rsvg's RGB operators as CMYK ones and set the boxes; add the cut paths as overprinting CutContour."""
    import pikepdf

    def swap(match):
        key = rgb_key(*match.groups()[:3])
        if key not in INKS:
            sys.exit(f"error: {dst.name}: no CMYK value for rgb {key}; add the colour to CMYK")
        op = b" k" if match.group(4) == b"rg" else b" K"
        return b" ".join(f"{v:g}".encode() for v in INKS[key]) + op

    pdf = pikepdf.open(src)
    # Soft-mask forms hold mask values, not ink, and stay as they are.
    dicts = (o for o in pdf.objects if isinstance(o, pikepdf.Dictionary))
    masks = {o.G.objgen for o in dicts if o.get("/Type") == "/Mask" and "/G" in o}
    page = pdf.pages[0]
    contents = page.obj.Contents
    streams = list(contents) if isinstance(contents, pikepdf.Array) else [contents]
    pending, seen = list(page.Resources.get("/XObject", {}).values()), set()
    while pending:
        form = pending.pop()
        if form.objgen in seen or form.objgen in masks:
            continue
        seen.add(form.objgen)
        streams.append(form)
        if "/Group" in form:
            form.Group.CS = pikepdf.Name.DeviceCMYK
        pending.extend(form.get("/Resources", {}).get("/XObject", {}).values())
    for stream in streams:
        stream.write(COLOUR_OP.sub(swap, stream.read_bytes()))
    if "/Group" in page.obj:
        page.obj.Group.CS = pikepdf.Name.DeviceCMYK
    if cuts:
        tint = pdf.make_indirect(
            pikepdf.Dictionary(FunctionType=2, Domain=[0, 1], C0=[0, 0, 0, 0], C1=[0, 1, 0, 0], N=1)
        )
        res = page.Resources
        res.ColorSpace = res.get("/ColorSpace", pikepdf.Dictionary())
        res.ColorSpace.CSCut = pikepdf.Array(
            [pikepdf.Name.Separation, pikepdf.Name("/CutContour"), pikepdf.Name.DeviceCMYK, tint]
        )
        res.ExtGState = res.get("/ExtGState", pikepdf.Dictionary())
        res.ExtGState.GSCut = pikepdf.Dictionary(Type=pikepdf.Name.ExtGState, OP=True, op=True, OPM=1)
        paths = "\n".join(f"{svg_path_to_pdf(c, sheet)} S" for c in cuts)
        ops = f"Q q /GSCut gs /CSCut CS 1 SCN 1 w\n{paths}\nQ".encode()
        # rsvg leaves its y-flip in force at the end of the page, so its content is wrapped before the cuts are drawn.
        own = streams[: len(streams) - len(seen)]
        page.obj.Contents = pikepdf.Array([pdf.make_stream(b"q"), *own, pdf.make_stream(ops)])
    x0, y0, x1, y1 = (float(v) for v in page.MediaBox)
    b = sheet.bleed * PT
    page.obj.BleedBox = pikepdf.Array([x0, y0, x1, y1])
    page.obj.TrimBox = pikepdf.Array([x0 + b, y0 + b, x1 - b, y1 - b])
    # rsvg stamps a creation date; without it, and with a fixed id, a rebuild on the same pins is byte-identical.
    if "/Info" in pdf.trailer:
        del pdf.trailer["/Info"]
    pdf.save(dst, deterministic_id=True)


def check_qr(png, url):
    """Decode the preview at full size and at a third of it, the closest this gets to a phone at arm's length."""
    import zxingcpp
    from PIL import Image

    image = Image.open(png).convert("RGB")
    for scale in (1, 3):
        small = image.resize((image.width // scale, image.height // scale))
        found = [b.text for b in zxingcpp.read_barcodes(small)]
        if not found or any(text != url for text in found):
            sys.exit(f"error: {png.name} at 1/{scale} decodes as {found}, expected {url}")


PREVIEW_ZOOM = 3  # rsvg-convert at --zoom 1 is 96 dpi, so the previews shrunk by this are true size on a 96 dpi screen
WALLS = {"light wall": "#e4e3df", "dark wall": "#26262a"}
# An 85 mm sticker 3 m away looks as big as an 11 mm one at 40 cm, the distance the true-size rows are read at.
FAR = 0.4 / 3


def contact_sheet(pngs, dst):
    """Every design side by side: true size on a light and a dark wall, in grey, and from 3 m away.

    The grey row shows whether a design reads by lightness alone, not by hue. The far row shows whether the raver and
    the punchline still read from across a room.
    """
    from PIL import Image, ImageDraw, ImageFont, ImageOps

    gap, label_h = 24, 44
    font = ImageFont.load_default(size=26)
    previews = [Image.open(p).convert("RGBA") for p in pngs]

    def scaled(img, factor):
        size = (max(1, round(img.width * factor / PREVIEW_ZOOM)), max(1, round(img.height * factor / PREVIEW_ZOOM)))
        return img.resize(size, Image.LANCZOS)

    def grey(img):
        flat = ImageOps.grayscale(img.convert("RGB")).convert("RGBA")
        flat.putalpha(img.getchannel("A"))
        return flat

    light, dark = WALLS["light wall"], WALLS["dark wall"]
    true = [scaled(p, 1) for p in previews]
    far = [scaled(p, FAR) for p in previews]
    rows = [
        ("True size, light wall", [(0, light, true)]),
        ("True size, dark wall", [(0, dark, true)]),
        ("True size, grey: does it read without colour?", [(0, light, [scaled(grey(p), 1) for p in previews])]),
    ]
    width = gap + sum(img.width + gap for img in true)
    rows.append(("From 3 m away, on a light and a dark wall", [(0, light, far), (width // 2, dark, far)]))

    heights = [label_h + max(img.height for _, _, imgs in bands for img in imgs) + gap for _, bands in rows]
    sheet = Image.new("RGB", (width, sum(heights)), light)
    draw = ImageDraw.Draw(sheet)
    y = 0
    for (label, bands), h in zip(rows, heights, strict=True):
        for x0, wall, imgs in bands:
            draw.rectangle((x0, y, width, y + h), fill=wall)
            x = x0 + gap
            for img in imgs:
                sheet.paste(img, (x, y + label_h), img)
                x += img.width + gap
        draw.text((gap, y + 10), label, font=font, fill=INK if bands[0][1] == light else PAPER)
        y += h
    sheet.save(dst, optimize=True)


def designs():
    """Every design: (file stem, sheet, print SVG, preview SVG, QR URL or None, cut paths)."""
    for code, look in (("h72", STENCIL), ("h7c", COPY_SHOP)):
        bled, preview, url = hot_take_motif(code, look)
        yield f"sticker-72h-{'stencil' if look is STENCIL else 'copyshop'}-en-85x55", MAIN, bled, preview, url, ()
    for name in QUOTES:
        bled, preview, url = quote_motif(name)
        yield f"sticker-{name}-de-85x55", MAIN, bled, preview, url, ()
    for name in WANTED:
        bled, preview, url = wanted_motif(name)
        yield f"sticker-gesucht-{name}-de-85x55", MAIN, bled, preview, url, ()
    bled, preview, url = wazzup_motif()
    yield "sticker-wazzup-en-85x55", MAIN, bled, preview, url, ()
    bled, preview = mini_motif()
    yield "sticker-mini-raver-50x50", MINI, bled, preview, None, ()


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--out", type=Path, default=BRANDING / "stickers", help="output directory")
    args = parser.parse_args()

    if not GEIST.is_file():
        sys.exit(f"error: no Geist at {GEIST.relative_to(REPO)} — run 'npm ci' in events-frontend/")
    version = subprocess.run(["rsvg-convert", "--version"], capture_output=True, text=True, check=True).stdout
    print(f"build-stickers: {version.splitlines()[0]}", file=sys.stderr)
    args.out.mkdir(parents=True, exist_ok=True)

    pngs = []
    with tempfile.TemporaryDirectory() as tmp:
        work = Path(tmp)
        for stem, sheet, bled, preview, url, cuts in designs():
            (work / f"{stem}.svg").write_text(bled)
            (work / f"{stem}-preview.svg").write_text(preview)
            pdf, png = args.out / f"{stem}-cmyk.pdf", args.out / f"{stem}-preview.png"
            run = ["rsvg-convert", "--output"]
            subprocess.run([*run, str(work / f"{stem}.pdf"), "--format", "pdf", str(work / f"{stem}.svg")], check=True)
            subprocess.run([*run, str(png), "--zoom", str(PREVIEW_ZOOM), str(work / f"{stem}-preview.svg")], check=True)
            pngs.append(png)
            to_cmyk(work / f"{stem}.pdf", pdf, sheet, cuts)
            if url:
                check_qr(png, url)
            shown = pdf.relative_to(REPO) if pdf.is_relative_to(REPO) else pdf
            print(f"{shown}  {url or f'{len(cuts)} cut contours'}")
    contact_sheet(pngs, args.out / "contact-sheet.png")


if __name__ == "__main__":
    main()
