#!/usr/bin/env python3
"""ORG-LIVE (#1788) living albums: pre-build Editorial C design frames.

Annotated S24+ sheets: the phone is 1080 x 2340 px (360 x 780 dp at 3x) on the
left, a notes column on the right. The phone is drawn in dp inside scale(3).
Magenta is annotation only (numbered callouts, dashed 48 dp targets, hatched
system insets). Built the same way as docs/design/same-spot-1774 (PR #1857).

Photos: licence-clean Lorem Picsum stock (Unsplash licence), ids in PHOTOS.
Names, dates and counts are synthetic and kept the same on every frame.

Run:  python3 make_frames.py frames     then   node render.js frames ../../../app/src/main/res/font
"""
import html, os, sys

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = sys.argv[1] if len(sys.argv) > 1 else os.path.join(HERE, "frames")
os.makedirs(OUT, exist_ok=True)
FONT_DIR = os.path.join(HERE, "..", "..", "..", "app", "src", "main", "res", "font")
PH = os.path.relpath(os.path.join(HERE, "photos"), OUT)

W, H = 360, 780
SCALE = 3
STATUS, NAV = 36, 24
SIDE = 20
CW = W - 2 * SIDE
NOTE_X = 1080 + 60
SHEET_W = 1080 + 60 + 900
MAGENTA = "#E0218A"
DATE_TAG = "Drawn 2026-12-11 for atlas-gallery #1788 (ORG-LIVE) · pre-build, not an app capture"

THEMES = {
    "light": dict(ground="#FBFBF8", rule="#E3E4EC", ink="#0E1030", ink2="#5A5F7A", text="#2639C9",
                  fill="#2639C9", chip="#EEEFF4", sheet="#FBFBF8", scrim="#0E1030", scrim_a=0.36,
                  snack="#0E1030", snack_ink="#F2F3F8", snack_act="#8C9BFF", key="#E3E4EC", keybg="#D5D8E2",
                  field="#EEEFF4", off="#B8BCCD"),
    "dark": dict(ground="#000000", rule="#24263A", ink="#F2F3F8", ink2="#9AA0B8", text="#8C9BFF",
                 fill="#3448E0", chip="#16182A", sheet="#0B0C16", scrim="#000000", scrim_a=0.60,
                 snack="#F2F3F8", snack_ink="#0E1030", snack_act="#2639C9", key="#2A2C3E", keybg="#15161F",
                 field="#16182A", off="#4A4E66"),
}

# name: (picsum id, aspect of the file, focus x, focus y[, source file, zoom])
# One look per person on every frame (craft bar K2): Daan = the dark-haired man in a dark jacket seen
# from behind (Picsum 883, 447, 473, 661); Mila = the long-haired blonde woman (777, 778, 646).
# "-close" entries are tighter crops of the same photo (a second shot of the same moment).
PHOTOS = {
    "daan": (883, 1.5, .5, .42), "daan-face": (883, 1.5, .49, .38, "daan", 3.2),
    "daan-lake": (447, 1.4989, .47, .55), "daan-lake-close": (447, 1.4989, .475, .52, "daan-lake", 2.6),
    "daan-mist": (473, 1.4989, .4, .4), "daan-mist-v": (473, 1.4989, .4, .4, "daan-mist", 1.0), "daan-dusk": (661, 1.4989, .58, .62),
    "daan-dusk-close": (661, 1.4989, .575, .55, "daan-dusk", 2.2),
    "mila-lake": (777, 1.5, .45, .5), "mila-face": (777, 1.5, .6, .3, "mila-lake", 2.6),
    "mila-lake-close": (777, 1.5, .6, .5, "mila-lake", 1.8),
    "mila-sun": (778, 1.4989, .5, .5), "mila-field": (646, 1.4989, .5, .45),
    "mumdad": (129, 1.5086, .52, .55), "bo": (237, 1.6706, .45, .42), "sanne": (65, 1.5054, .4, .45),
    "santorini": (49, 1.6166, .5, .5), "garda": (128, 1.4989, .5, .5),
    "s-fjord": (1015, 1.5, .5, .5), "s-canyon": (1016, 1.4989, .5, .5), "s-falls": (1039, 1.4989, .3, .5),
    "s-valley": (1043, 1.4989, .5, .5), "s-river": (1044, 1.7766, .5, .5), "s-hills": (1018, 1.3333, .5, .5),
    "s-cliff": (849, 1.3333, .5, .5), "s-coast": (851, 1.6588, .5, .5), "s-bay": (10, 1.4989, .5, .5),
    "s-pebbles": (13, 1.4989, .5, .5), "s-rocks": (14, 1.4989, .5, .5), "s-shore": (16, 1.4989, .5, .5),
    "s-arches": (1050, 1.4989, .5, .5), "s-steps": (199, 1.4989, .5, .5), "s-sand": (215, 1.3333, .5, .5),
    "s-waves": (640, 1.4989, .5, .5),
}

# Album "Daan by the water": rule Daan + Water. 37 matches + 1 pinned (Bo, added by hand) = 38 photos.
DAAN_SEA = [("daan-lake", 1.5), ("daan-mist-v", .75), ("daan-dusk", 1.5), ("bo", 1.2), ("daan-lake-close", .8),
            ("daan-dusk-close", 1.0), ("daan-mist", 1.5), ("daan-face", 1.0)]
DAAN_ALL = [("daan-lake", 1.5), ("daan-mist-v", .75), ("daan-dusk", 1.5), ("daan-lake-close", .8),
            ("daan-dusk-close", 1.0), ("daan-mist", 1.5)]
SUMMER = [("s-river", 1.7766), ("s-falls", .75), ("s-cliff", 1.3333), ("s-valley", 1.5), ("s-coast", 1.6588),
          ("s-hills", 1.3333), ("s-steps", 1.0), ("s-arches", 1.5), ("garda", 1.5), ("s-sand", .75)]
COAST = [("daan-lake", 1.5), ("mila-lake-close", .8), ("daan-dusk", 1.5), ("daan-mist-v", .75), ("mila-face", 1.0),
         ("daan-lake-close", 1.0), ("daan-dusk-close", 1.5)]


# ---------------------------------------------------------------- helpers
def esc(s):
    return html.escape(s, quote=True)


def sz(s, fs):
    """Android 14+ non-linear font scaling, approximated (as in world-start-1777 / same-spot-1774)."""
    if fs == 1:
        return s
    k = min(1.0, max(0.0, (s - 14) / 16))
    return s * (fs - (fs - 1) * 0.6 * k)


def text(x, y, s, size, fill, weight=400, family="Funnel Sans", anchor="start", extra=""):
    return (f'<text x="{x:.2f}" y="{y:.2f}" font-family="{family}, sans-serif" font-size="{size:.2f}" '
            f'font-weight="{weight}" fill="{fill}" text-anchor="{anchor}" {extra}>{esc(s)}</text>')


_FONTS = {}


def tw(s, size, family="Funnel Sans", weight=400, spacing=0.0):
    """Advance width in dp, measured with the app's own Funnel TTFs (variable weight axis)."""
    from PIL import ImageFont
    key = (family, weight)
    if key not in _FONTS:
        fn = "funnel_display.ttf" if family == "Funnel Display" else "funnel_sans.ttf"
        f = ImageFont.truetype(os.path.join(FONT_DIR, fn), 100)
        f.set_variation_by_axes([weight])
        _FONTS[key] = f
    if family == "Funnel Display" and weight >= 700 and spacing == 0.0:
        spacing = -0.045
    return (_FONTS[key].getlength(s) / 100 + spacing * len(s)) * size


def wrap(s, size, maxw, family="Funnel Sans", weight=400):
    words, lines, cur = s.split(" "), [], ""
    for w_ in words:
        t = (cur + " " + w_).strip()
        if tw(t, size, family, weight) <= maxw or not cur:
            cur = t
        else:
            lines.append(cur)
            cur = w_
    if cur:
        lines.append(cur)
    return lines


_ids = [0]


def uid(p):
    _ids[0] += 1
    return f"{p}{_ids[0]}"


def photo(name, x, y, w, h, r=4):
    """Photo cropped to (w, h) around its focus point, never stretched."""
    p = PHOTOS[name]
    _, a, fx, fy = p[:4]
    src = p[4] if len(p) > 4 else name
    zoom = p[5] if len(p) > 5 else 1.0
    if w / h > a:
        iw, ih = w, w / a
    else:
        iw, ih = h * a, h
    iw, ih = iw * zoom, ih * zoom
    ix = min(x, max(x + w - iw, x + w / 2 - fx * iw))
    iy = min(y, max(y + h - ih, y + h / 2 - fy * ih))
    cid = uid("c")
    return (f'<clipPath id="{cid}"><rect x="{x:.2f}" y="{y:.2f}" width="{w:.2f}" height="{h:.2f}" rx="{r}"/></clipPath>'
            f'<image clip-path="url(#{cid})" href="{PH}/{src}.jpg" x="{ix:.2f}" y="{iy:.2f}" width="{iw:.2f}" '
            f'height="{ih:.2f}" preserveAspectRatio="none"/>')


class Marks:
    def __init__(self):
        self.items, self.targets = [], []

    def target(self, x, y, w, h, n=None):
        self.targets.append((x, y, w, h))
        if n is not None:
            self.items.append((n, x + w - 2, y + 2))

    def call(self, n, x, y):
        self.items.append((n, x, y))

    def svg(self):
        o = []
        for (x, y, w, h) in self.targets:
            o.append(f'<rect x="{x:.2f}" y="{y:.2f}" width="{w:.2f}" height="{h:.2f}" fill="none" '
                     f'stroke="{MAGENTA}" stroke-width="0.8" stroke-dasharray="3 2"/>')
        for (n, x, y) in self.items:
            x = min(max(x, 10), W - 10)
            y = min(max(y, STATUS + 10), H - 10)
            o.append(f'<circle cx="{x:.2f}" cy="{y:.2f}" r="8" fill="{MAGENTA}" stroke="#FFFFFF" stroke-width="1.2"/>')
            o.append(text(x, y + 3.6, str(n), 10, "#FFFFFF", 700, anchor="middle"))
        return "".join(o)


def statusbar(t, ground=True):
    o = []
    if ground:
        o.append(f'<rect x="0" y="0" width="{W}" height="{STATUS}" fill="{t["ground"]}" opacity="0.94"/>')
    c = t["ink"]
    o.append(text(22, 24, "18:42", 14, c, 600))
    x = W - 22
    o.append(f'<rect x="{x-22:.1f}" y="13" width="20" height="10" rx="2.5" fill="none" stroke="{c}" stroke-width="1.2"/>')
    o.append(f'<rect x="{x-20:.1f}" y="15" width="13" height="6" rx="1.2" fill="{c}"/>')
    o.append(f'<path d="M{x-44} 23 L{x-30} 23 L{x-30} 11 Z" fill="{c}"/>')
    return "".join(o)


def insets():
    pid = uid("h")
    return (f'<defs><pattern id="{pid}" width="6" height="6" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">'
            f'<rect width="2" height="6" fill="{MAGENTA}" opacity="0.30"/></pattern></defs>'
            f'<rect x="0" y="0" width="{W}" height="{STATUS}" fill="url(#{pid})"/>'
            f'<rect x="0" y="{H-NAV}" width="{W}" height="{NAV}" fill="url(#{pid})"/>')


def handle(t):
    return f'<rect x="{W/2-54}" y="{H-14}" width="108" height="4" rx="2" fill="{t["ink"]}" opacity="0.55"/>'


# ---------------------------------------------------------------- glyphs
def g_back(cx, cy, c):
    return (f'<path d="M{cx+4} {cy-8} L{cx-4} {cy} L{cx+4} {cy+8}" fill="none" stroke="{c}" '
            f'stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"/>')


def g_close(cx, cy, c):
    return (f'<path d="M{cx-7} {cy-7} L{cx+7} {cy+7} M{cx+7} {cy-7} L{cx-7} {cy+7}" stroke="{c}" '
            f'stroke-width="2.2" stroke-linecap="round"/>')


def g_more(cx, cy, c):
    return "".join(f'<circle cx="{cx}" cy="{cy+d}" r="2" fill="{c}"/>' for d in (-6, 0, 6))


def g_search(cx, cy, c, r=6.5, sw=2):
    return (f'<circle cx="{cx-2}" cy="{cy-2}" r="{r}" fill="none" stroke="{c}" stroke-width="{sw}"/>'
            f'<path d="M{cx+r*.7:.1f} {cy+r*.7:.1f} L{cx+r*1.3:.1f} {cy+r*1.3:.1f}" stroke="{c}" stroke-width="{sw+.2}" stroke-linecap="round"/>')


def g_plus(cx, cy, c, s=6, sw=2):
    return (f'<path d="M{cx-s} {cy} L{cx+s} {cy} M{cx} {cy-s} L{cx} {cy+s}" stroke="{c}" stroke-width="{sw}" '
            f'stroke-linecap="round"/>')


def g_living(cx, cy, c, r=5):
    """Living marker: a ring with a small arrow, read as 'keeps updating'. Ink, never lapis."""
    return (f'<path d="M{cx+r} {cy} A{r} {r} 0 1 1 {cx+r*0.3:.2f} {cy-r*0.95:.2f}" fill="none" stroke="{c}" '
            f'stroke-width="1.5" stroke-linecap="round"/>'
            f'<path d="M{cx+r*0.3-2.2:.2f} {cy-r*0.95-2.4:.2f} L{cx+r*0.3+0.6:.2f} {cy-r*0.95:.2f} '
            f'L{cx+r*0.3-2.6:.2f} {cy-r*0.95+2.1:.2f}" fill="none" stroke="{c}" stroke-width="1.5" '
            f'stroke-linecap="round" stroke-linejoin="round"/>')


def g_pin(cx, cy):
    """Pinned ('Added by you') tile mark: white disc, ink hand-placed pin."""
    return (f'<circle cx="{cx}" cy="{cy}" r="9" fill="#FFFFFF" opacity="0.94"/>'
            f'<path d="M{cx-3} {cy-5} L{cx+3} {cy-5} L{cx+2} {cy-1} L{cx+4} {cy+1} L{cx-4} {cy+1} L{cx-2} {cy-1} Z '
            f'M{cx} {cy+1} L{cx} {cy+6}" fill="#0E1030" stroke="#0E1030" stroke-width="1.2" stroke-linejoin="round"/>')


def g_warn(cx, cy, c):
    return (f'<path d="M{cx} {cy-7} L{cx+8} {cy+6} L{cx-8} {cy+6} Z" fill="none" stroke="{c}" stroke-width="1.6" '
            f'stroke-linejoin="round"/><rect x="{cx-0.9}" y="{cy-3}" width="1.8" height="5" rx=".9" fill="{c}"/>'
            f'<circle cx="{cx}" cy="{cy+4}" r="1" fill="{c}"/>')


def g_check(cx, cy, c, sw=2):
    return (f'<path d="M{cx-5} {cy} L{cx-1.5} {cy+3.5} L{cx+5} {cy-3.5}" fill="none" stroke="{c}" '
            f'stroke-width="{sw}" stroke-linecap="round" stroke-linejoin="round"/>')


def g_share(cx, cy, c):
    pts = [(cx + 6, cy - 7), (cx - 6, cy), (cx + 6, cy + 7)]
    o = [f'<path d="M{pts[0][0]} {pts[0][1]} L{pts[1][0]} {pts[1][1]} L{pts[2][0]} {pts[2][1]}" fill="none" stroke="{c}" stroke-width="1.6"/>']
    o += [f'<circle cx="{x}" cy="{y}" r="2.6" fill="{c}"/>' for x, y in pts]
    return "".join(o)


def g_album_add(cx, cy, c):
    return (f'<rect x="{cx-9}" y="{cy-8}" width="15" height="15" rx="2" fill="none" stroke="{c}" stroke-width="1.7"/>'
            f'<path d="M{cx+9} {cy-4} L{cx+9} {cy+10} L{cx-5} {cy+10}" fill="none" stroke="{c}" stroke-width="1.7"/>'
            + g_plus(cx - 1.5, cy - 0.5, c, 3.5, 1.6))


def g_remove(cx, cy, c):
    return (f'<rect x="{cx-9}" y="{cy-8}" width="15" height="15" rx="2" fill="none" stroke="{c}" stroke-width="1.7"/>'
            f'<path d="M{cx+9} {cy-4} L{cx+9} {cy+10} L{cx-5} {cy+10}" fill="none" stroke="{c}" stroke-width="1.7"/>'
            f'<path d="M{cx-5} {cy-0.5} L{cx+2} {cy-0.5}" stroke="{c}" stroke-width="1.7" stroke-linecap="round"/>')


# ---------------------------------------------------------------- building blocks
def top_bar(t, m, left="back", right=(), title=None, fs=1, n_back=None):
    """48 dp top bar under the status bar. right: list of ('more',) | ('icon', name) | ('text', label, active)."""
    o = []
    y0, cy = STATUS, STATUS + 24
    if left == "back":
        o.append(g_back(24, cy, t["ink"]))
        m.target(0, y0, 48, 48, n_back)
    elif left == "close":
        o.append(g_close(24, cy, t["ink"]))
        m.target(0, y0, 48, 48, n_back)
    if title:
        o.append(text(56, cy + 6, title, sz(18, fs), t["ink"], 600))
    x = W - 4
    for r in reversed(right):
        if r[0] == "more":
            o.append(g_more(x - 24, cy, t["ink"]))
            m.target(x - 48, y0, 48, 48, r[1] if len(r) > 1 else None)
            x -= 48
        elif r[0] == "search":
            o.append(g_search(x - 24, cy, t["ink"]))
            m.target(x - 48, y0, 48, 48)
            x -= 48
        elif r[0] == "text":
            label, active = r[1], r[2]
            fsz = sz(15, fs)
            w_ = max(48, tw(label, fsz, weight=600) + 24)
            c = t["text"] if active == "on" else (t["off"] if active == "off" else t["ink"])
            o.append(text(x - w_ / 2, cy + fsz * 0.35, label, fsz, c, 600, anchor="middle"))
            m.target(x - w_, y0, w_, 48, r[3] if len(r) > 3 else None)
            x -= w_
    return "".join(o), STATUS + 48


def headline(t, fs, title, count=None, eyebrow=None, y=None, sub=None, size=52, lead=54, m=None, n=None):
    """Editorial page head: optional eyebrow, Funnel Display 700 52/54 sp title, count on its baseline, sub line."""
    o = []
    y = y if y is not None else STATUS + 56
    if eyebrow:
        efs = sz(13, fs)
        ex = SIDE
        if eyebrow[0] == "living":
            o.append(g_living(SIDE + 6, y + efs * 0.55, t["ink2"]))
            ex = SIDE + 17
        o.append(text(ex, y + efs, eyebrow[1], efs, t["ink2"], 600, extra='letter-spacing="0.2"'))
        y += efs + 14
    hfs, hl = sz(size, fs), sz(lead, fs)
    lines = wrap(title, hfs, CW, "Funnel Display", 700)
    for k, ln in enumerate(lines):
        o.append(text(SIDE, y + hfs * 0.80 + k * hl, ln, hfs, t["ink"], 700, "Funnel Display",
                      extra=f'letter-spacing="{-0.045*hfs:.2f}"'))
    base = y + hfs * 0.80 + (len(lines) - 1) * hl
    y = y + len(lines) * hl
    if count:
        cfs = sz(22, fs)
        lastw = tw(lines[-1], hfs, "Funnel Display", 700)
        if SIDE + lastw + 10 + tw(count, cfs, "Funnel Display", 500) <= W - SIDE:
            o.append(text(SIDE + lastw + 10, base, count, cfs, t["ink2"], 500, "Funnel Display"))
        else:
            o.append(text(SIDE, y + cfs * 0.9, count, cfs, t["ink2"], 500, "Funnel Display"))
            y += cfs * 1.3
    if m is not None and n is not None:
        m.call(n, W - 14, base - hfs * 0.5)
    if sub:
        sfs = sz(14, fs)
        for k, ln in enumerate(wrap(sub, sfs, CW)):
            o.append(text(SIDE, y + 6 + sfs + k * sfs * 1.4, ln, sfs, t["ink2"]))
            y += sfs * 1.4
        y += 8
    return "".join(o), y


def rule_line(t, y):
    return f'<rect x="{SIDE}" y="{y:.2f}" width="{CW}" height="1" fill="{t["rule"]}"/>'


def chip_w(c, fs):
    f = sz(14, fs)
    w_ = tw(c["label"], f, weight=600) + 28
    if c.get("avatar"):
        w_ += 26
    if c.get("kind") == "add":
        w_ += f * 0.9
    if c.get("kind") == "error":
        w_ += f * 1.3
    return w_


def chips(t, fs, items, y, m, x0=SIDE, maxw=CW, ns=None):
    """Rule chips. Visible 36 dp, target 48 dp. kind: rule | add | error | off."""
    o = []
    f = sz(14, fs)
    h = max(36, f * 1.3 + 16)
    x, row_y = x0, y
    for i, c in enumerate(items):
        w_ = chip_w(c, fs)
        if x + w_ > x0 + maxw and x > x0:
            x = x0
            row_y += h + 8
        kind = c.get("kind", "rule")
        if kind == "add":
            o.append(f'<rect x="{x+.5:.2f}" y="{row_y+.5:.2f}" width="{w_-1:.2f}" height="{h-1:.2f}" rx="{h/2:.2f}" '
                     f'fill="none" stroke="{t["ink2"]}" stroke-width="1"/>')
            o.append(g_plus(x + 14 + f * 0.3, row_y + h / 2, t["ink"], f * 0.32, 1.7))
            o.append(text(x + 14 + f * 0.9, row_y + h / 2 + f * 0.35, c["label"], f, t["ink"], 600))
        elif kind == "error":
            o.append(f'<rect x="{x+.5:.2f}" y="{row_y+.5:.2f}" width="{w_-1:.2f}" height="{h-1:.2f}" rx="{h/2:.2f}" '
                     f'fill="none" stroke="{t["ink"]}" stroke-width="1.2" stroke-dasharray="4 3"/>')
            o.append(g_warn(x + 17, row_y + h / 2, t["ink"]))
            o.append(text(x + 17 + f * 1.3, row_y + h / 2 + f * 0.35, c["label"], f, t["ink2"], 600))
        else:
            o.append(f'<rect x="{x:.2f}" y="{row_y:.2f}" width="{w_:.2f}" height="{h:.2f}" rx="{h/2:.2f}" fill="{t["chip"]}"/>')
            tx = x + 14
            if c.get("avatar"):
                o.append(photo(c["avatar"], x + 6, row_y + (h - 26) / 2, 26, 26, r=13))
                tx = x + 40
            o.append(text(tx, row_y + h / 2 + f * 0.35, c["label"], f, t["ink"], 600))
        m.target(x, row_y + h / 2 - max(48, h) / 2, w_, max(48, h), ns[i] if ns and i < len(ns) else None)
        x += w_ + 8
    return "".join(o), row_y + h


def justified(items, y, x0=SIDE, width=CW, target=118, gap=2, bottom=H, marks=None):
    """Justified real-shape rows (Editorial §3): each row fills the width, heights follow the aspects."""
    o, rows, cur = [], [], []
    for it in items:
        cur.append(it)
        tot = sum(a for _, a in cur)
        if width / tot <= target * 1.05 or len(cur) == 4:
            rows.append(cur)
            cur = []
    if cur:
        rows.append(cur)
    boxes = []
    for r in rows:
        tot = sum(a for _, a in r)
        h = (width - gap * (len(r) - 1)) / tot
        if r is rows[-1] and len(r) < 2:
            h = min(h, target)
        x = x0
        for name, a in r:
            w_ = a * h
            if y < bottom:
                o.append(photo(name, x, y, w_, h, r=4))
            boxes.append((name, x, y, w_, h))
            x += w_ + gap
        y += h + gap
    return "".join(o), y, boxes


def hero(name, y, h=228):
    return photo(name, SIDE, y, CW, h, r=4), y + h


def nav_slab(t, fs, m, n=None):
    """Live Quiet Frame v3 slab: Pictures | Collections (active white pill) + search sphere."""
    o = []
    nfs = 14 * min(fs, 1.5)   # nav labels cap at 150 %, as Material navigation does
    pad = 36 if fs == 1 else 24
    sh = max(56, nfs * 1.4 + 28)
    pw1 = tw("Pictures", nfs, weight=600) + pad
    pw2 = tw("Collections", nfs, weight=600) + pad
    sw = pw1 + pw2 + 16
    sx = W / 2 - (sw + 8 + sh) / 2
    sy = H - NAV - 12 - sh
    o.append(f'<rect x="{sx:.2f}" y="{sy:.2f}" width="{sw:.2f}" height="{sh:.2f}" rx="24" fill="{t["fill"]}"/>')
    ph = sh - 12
    o.append(f'<rect x="{sx+10+pw1:.2f}" y="{sy+6:.2f}" width="{pw2:.2f}" height="{ph:.2f}" rx="{min(20, ph/2):.2f}" fill="#FFFFFF"/>')
    o.append(text(sx + 6 + pw1 / 2, sy + sh / 2 + nfs * 0.35, "Pictures", nfs, "#FFFFFF", 600, anchor="middle"))
    o.append(text(sx + 10 + pw1 + pw2 / 2, sy + sh / 2 + nfs * 0.35, "Collections", nfs, "#2639C9", 600, anchor="middle"))
    qx, qy = sx + sw + 8 + sh / 2, sy + sh / 2
    o.append(f'<circle cx="{qx:.2f}" cy="{qy:.2f}" r="{sh/2:.2f}" fill="{t["fill"]}"/>')
    o.append(g_search(qx + 1, qy + 1, "#FFFFFF", 7, 2.2))
    if n is not None:
        m.call(n, sx + 4, sy + 2)
    return "".join(o), sy


def snackbar(t, fs, msg, action, m, slab_top, n=None):
    f = sz(14, fs)
    lines = wrap(msg, f, CW - 32 - (tw(action, f, weight=600) + 28 if action else 0))
    h = max(48, 24 + len(lines) * f * 1.35)
    y = slab_top - 10 - h
    o = [f'<rect x="{SIDE-4}" y="{y:.2f}" width="{CW+8}" height="{h:.2f}" rx="8" fill="{t["snack"]}"/>']
    for k, ln in enumerate(lines):
        o.append(text(SIDE + 12, y + h / 2 + f * 0.35 - (len(lines) - 1) * f * 0.675 + k * f * 1.35, ln, f, t["snack_ink"], 500))
    if action:
        aw = tw(action, f, weight=600) + 28
        o.append(text(W - SIDE + 4 - aw / 2, y + h / 2 + f * 0.35, action, f, t["snack_act"], 700, anchor="middle"))
        m.target(W - SIDE + 4 - aw, y + h / 2 - 24, aw, 48, n)
    elif n is not None:
        m.call(n, W - SIDE - 8, y + 4)
    return "".join(o), y


def scrim(t):
    return f'<rect x="0" y="0" width="{W}" height="{H}" fill="{t["scrim"]}" opacity="{t["scrim_a"]}"/>'


def sheet_bg(t, top, bottom=H):
    return (f'<path d="M0 {top+22} Q0 {top} 22 {top} L{W-22} {top} Q{W} {top} {W} {top+22} L{W} {bottom} L0 {bottom} Z" '
            f'fill="{t["sheet"]}"/>'
            f'<rect x="{W/2-16}" y="{top+8}" width="32" height="4" rx="2" fill="{t["ink2"]}" opacity="0.5"/>')


KB_H = 296   # IME height incl. 24 dp gesture inset (synthetic, Gboard-like; not measured)


def keyboard(t, top=None):
    top = H - KB_H if top is None else top
    o = [f'<rect x="0" y="{top}" width="{W}" height="{H-top}" fill="{t["keybg"]}"/>']
    o.append(f'<rect x="0" y="{top}" width="{W}" height="40" fill="{t["keybg"]}"/>')
    for k, wd in enumerate(["mila", "Daan", "dark"]):
        o.append(text(W / 6 + k * W / 3, top + 26, wd, 14, t["ink2"], 500, anchor="middle"))
    rows = ["qwertyuiop", "asdfghjkl", "zxcvbnm"]
    ky = top + 46
    kw, kh, g = 31.4, 44, 4.6
    for r, row in enumerate(rows):
        n = len(row)
        x = (W - (n * kw + (n - 1) * g)) / 2
        for ch in row:
            o.append(f'<rect x="{x:.2f}" y="{ky:.2f}" width="{kw}" height="{kh}" rx="6" fill="{t["key"]}"/>')
            o.append(text(x + kw / 2, ky + 28, ch, 19, t["ink"], 400, anchor="middle"))
            x += kw + g
        ky += kh + 10
    o.append(f'<rect x="10" y="{ky-54:.2f}" width="42" height="{kh}" rx="6" fill="{t["key"]}"/>')
    o.append(f'<rect x="{W-52}" y="{ky-54:.2f}" width="42" height="{kh}" rx="6" fill="{t["key"]}"/>')
    o.append(f'<rect x="10" y="{ky:.2f}" width="52" height="{kh}" rx="6" fill="{t["key"]}"/>')
    o.append(text(36, ky + 27, "?123", 14, t["ink"], 600, anchor="middle"))
    o.append(f'<rect x="70" y="{ky:.2f}" width="{W-148}" height="{kh}" rx="6" fill="{t["key"]}"/>')
    o.append(f'<rect x="{W-70}" y="{ky:.2f}" width="60" height="{kh}" rx="22" fill="{t["fill"]}"/>')
    o.append(g_search(W - 40, ky + 22, "#FFFFFF", 6, 2))
    return "".join(o)


def arc(t, x, y, frac):
    """Held-sphere loading arc (Quiet Frame: the sphere climbs an arc beside a plain count)."""
    import math
    r = 7
    a = math.pi * (1 - frac)
    ex, ey = x + r + r * math.cos(a), y - r * math.sin(a) + r
    return (f'<path d="M{x} {y+r} A{r} {r} 0 0 1 {x+2*r} {y+r}" fill="none" stroke="{t["rule"]}" stroke-width="2"/>'
            f'<path d="M{x} {y+r} A{r} {r} 0 0 1 {ex:.2f} {ey:.2f}" fill="none" stroke="{t["fill"]}" stroke-width="2"/>'
            f'<circle cx="{ex:.2f}" cy="{ey:.2f}" r="3.2" fill="{t["fill"]}"/>')


def button(t, x, y, w_, label, fs, kind="primary", m=None, n=None):
    f = sz(15, fs)
    h = max(48, f * 1.3 + 22)
    if kind == "primary":
        o = f'<rect x="{x:.2f}" y="{y:.2f}" width="{w_:.2f}" height="{h:.2f}" rx="{h/2:.2f}" fill="{t["fill"]}"/>'
        o += text(x + w_ / 2, y + h / 2 + f * 0.35, label, f, "#FFFFFF", 600, anchor="middle")
    elif kind == "disabled":
        o = f'<rect x="{x:.2f}" y="{y:.2f}" width="{w_:.2f}" height="{h:.2f}" rx="{h/2:.2f}" fill="{t["chip"]}"/>'
        o += text(x + w_ / 2, y + h / 2 + f * 0.35, label, f, t["off"], 600, anchor="middle")
    else:
        o = (f'<rect x="{x+.5:.2f}" y="{y+.5:.2f}" width="{w_-1:.2f}" height="{h-1:.2f}" rx="{h/2:.2f}" fill="none" '
             f'stroke="{t["ink2"]}" stroke-width="1"/>')
        o += text(x + w_ / 2, y + h / 2 + f * 0.35, label, f, t["ink"], 600, anchor="middle")
    if m is not None:
        m.target(x, y, w_, h, n)
    return o, y + h


# ---------------------------------------------------------------- screens
ALBUMS = [("Santorini", "santorini", "412 photos", False), ("Lake Garda", "garda", "206 photos", False),
          ("Bo", "bo", "311 photos", False)]
FOLDERS = [("Camera", "s-bay", "9.412 photos"), ("Screenshots", "s-pebbles", "1.203 items"),
           ("WhatsApp Images", "mila-sun", "2.087 photos")]


def albums_home(t, fs, m, after=False, menu=False):
    o = [f'<rect width="{W}" height="{H}" fill="{t["ground"]}"/>']
    bar, y = top_bar(t, m, left="back", right=[("search",), ("more", 2 if menu else None)], fs=fs)
    o.append(bar)
    albums = list(ALBUMS)
    if after:
        albums = [("Daan by the water", "daan", "38 photos", True)] + albums
    h, y = headline(t, fs, "Albums", f"{len(albums)} albums", y=y + 4)
    o.append(h)
    sfs = sz(18, fs)
    y += 18
    o.append(text(SIDE, y + sfs * 0.8, "Albums", sfs, t["ink"], 600, "Funnel Display"))
    y += sfs + 12
    cols = 2 if fs >= 1.5 else 3
    gap = 8
    cw = (CW - gap * (cols - 1)) / cols
    tfs, cfs = sz(14, fs), sz(12, fs)
    maxl = 2 if fs > 1 else 1

    def row_h(row):
        nl = max(len(wrap(a[0], tfs, cw - 2, weight=600)[:maxl]) for a in row)
        return cw + 8 + tfs * 1.3 * nl + cfs * 1.45 * (2 if any(a[3] for a in row) else 1) + 18
    for i, (name, ph, count, living) in enumerate(albums):
        cx = SIDE + (i % cols) * (cw + gap)
        if i and i % cols == 0:
            y += row_h(albums[i - cols:i])
        o.append(photo(ph, cx, y, cw, cw, r=4))
        lines = wrap(name, tfs, cw - 2, weight=600)
        if fs == 1 and len(lines) > 1:   # live card: one line, cut at the card width with an ellipsis (A3)
            cut = name
            while tw(cut + "…", tfs, weight=600) > cw - 4:
                cut = cut[:-1]
            lines = [cut.rstrip() + "…"]
        lines = lines[:2]
        for k, ln in enumerate(lines):
            o.append(text(cx + 2, y + cw + 8 + tfs + k * tfs * 1.3, ln, tfs, t["ink"], 600))
        ly = y + cw + 8 + tfs + (len(lines) - 1) * tfs * 1.3 + cfs * 1.45
        o.append(text(cx + 3, ly, count, cfs, t["ink2"]))
        if living:
            o.append(g_living(cx + 8, ly + cfs * 1.45 - cfs * 0.35, t["ink2"], 4.5))
            o.append(text(cx + 17, ly + cfs * 1.45, "Living, 3 new", cfs, t["ink2"], 600))
            m.call(3, cx + cw - 8, y + 8)
        m.target(cx, y, cw, cw + 8 + tfs * 1.3 * len(lines) + cfs * 1.45 * (2 if living else 1) + 6)
    last = albums[(len(albums) - 1) // cols * cols:]
    y += row_h(last) + 16
    o.append(rule_line(t, y - 12))
    o.append(text(SIDE, y + sfs * 0.8, "Folders", sfs, t["ink"], 600, "Funnel Display"))
    y += sfs + 12
    for i, (name, ph, count) in enumerate(FOLDERS[:cols]):
        cx = SIDE + i * (cw + gap)
        o.append(photo(ph, cx, y, cw, cw, r=4))
        o.append(text(cx + 2, y + cw + 8 + tfs, name if tw(name, tfs, weight=600) < cw else name[:9] + "…", tfs, t["ink"], 600))
    s, slab_top = nav_slab(t, fs, m)
    o.append(s)
    if menu:
        mf = sz(15, fs)
        items = ["Select", "New album", "Hide albums"]
        mw, rh = 200, max(48, mf * 1.3 + 22)
        mx, my = W - 8 - mw, STATUS + 44
        o.append(f'<rect x="{mx+1}" y="{my+3}" width="{mw}" height="{rh*len(items)+12}" rx="12" fill="#000" opacity="0.10"/>')
        o.append(f'<rect x="{mx}" y="{my}" width="{mw}" height="{rh*len(items)+12}" rx="12" fill="{t["sheet"]}" '
                 f'stroke="{t["rule"]}" stroke-width="1"/>')
        for k, it in enumerate(items):
            iy = my + 6 + k * rh
            o.append(text(mx + 18, iy + rh / 2 + mf * 0.35, it, mf, t["ink"], 500))
            m.target(mx, iy, mw, rh, 1 if it == "New album" else None)
    o.append(statusbar(t))
    return "".join(o)


def new_album_sheet(t, fs, m):
    o = [albums_home(t, fs, Marks()), scrim(t)]
    f = sz(15, fs)
    rows = [("Album", "You add the photos", False), ("Living album", "Fills itself from rules", True)]
    rh = max(64, f * 1.3 + sz(13, fs) * 1.3 + 26)
    hfs = sz(32, fs)
    bw1 = tw("Choose rules", sz(15, fs), weight=600) + 40
    bw2 = tw("Cancel", sz(15, fs), weight=600) + 40
    bh = max(48, f * 1.3 + 22)
    stacked = bw1 + bw2 + 8 > CW   # 200 %: one full-width button; Back or a drag down closes the sheet
    content = 20 + hfs * 1.15 + 16 + 56 + 12 + rh * 2 + 12 + bh + 16
    top = H - KB_H - content
    o.append(sheet_bg(t, top, H - KB_H))
    y = top + 24
    o.append(text(SIDE, y + hfs * 0.85, "New album", hfs, t["ink"], 700, "Funnel Display",
                  extra=f'letter-spacing="{-0.03*hfs:.2f}"'))
    y += hfs * 1.15 + 16
    o.append(f'<rect x="{SIDE}" y="{y}" width="{CW}" height="56" rx="12" fill="{t["field"]}"/>')
    o.append(f'<rect x="{SIDE}" y="{y+54}" width="{CW}" height="2" rx="1" fill="{t["fill"]}"/>')
    nm = "Daan by the water"
    o.append(text(SIDE + 16, y + 34, nm, sz(16, fs), t["ink"], 500))
    cx = SIDE + 16 + tw(nm, sz(16, fs), weight=500) + 2
    o.append(f'<rect x="{cx:.2f}" y="{y+18}" width="1.6" height="22" fill="{t["fill"]}"/>')
    m.target(SIDE, y, CW, 56, 1)
    y += 56 + 12
    for k, (label, sub, sel) in enumerate(rows):
        ry = y + k * rh
        o.append(f'<circle cx="{SIDE+12}" cy="{ry+rh/2}" r="10" fill="none" stroke="{t["text"] if sel else t["ink2"]}" stroke-width="2"/>')
        if sel:
            o.append(f'<circle cx="{SIDE+12}" cy="{ry+rh/2}" r="5" fill="{t["text"]}"/>')
        o.append(text(SIDE + 36, ry + rh / 2 - 3, label, f, t["ink"], 600))
        o.append(text(SIDE + 36, ry + rh / 2 + sz(13, fs) + 1, sub, sz(13, fs), t["ink2"]))
        m.target(SIDE - 4, ry, CW + 8, rh, 2 if sel else None)
    y += rh * 2 + 12
    if stacked:   # 200 %: full-width buttons, primary first
        b, _ = button(t, SIDE, y, CW, "Choose rules", fs, m=m, n=3)
        o.append(b)
    else:
        b, _ = button(t, W - SIDE - bw1, y, bw1, "Choose rules", fs, m=m, n=3)
        o.append(b)
        b, _ = button(t, W - SIDE - bw1 - 8 - bw2, y, bw2, "Cancel", fs, kind="ghost", m=m)
        o.append(b)
    o.append(keyboard(t))
    o.append(statusbar(t, ground=False))
    return "".join(o)


def album_page(t, fs, m, title, count, rules, items, *, draft=False, save="on", eyebrow=True, sub=None,
               hero_name=None, scroll=0, body=None, chip_ns=None, head_n=None, pins=(), sel=None, edit_n=None,
               chip_y_out=None, slab=True):
    """Living album page (draft before Save, or saved). Returns svg, slab_top, y_after."""
    o = [f'<rect width="{W}" height="{H}" fill="{t["ground"]}"/>']
    g = []
    y = STATUS + 48 + 6 - scroll
    h, y = headline(t, fs, title, count, eyebrow=("living", "Living album") if eyebrow else None, y=y, sub=sub,
                    m=m, n=head_n)
    g.append(h)
    y += 14
    ch, y = chips(t, fs, rules, y, m, ns=chip_ns)
    if chip_y_out is not None:
        chip_y_out.append(y)
    g.append(ch)
    y += 16
    g.append(rule_line(t, y))
    y += 16
    boxes = []
    if body is not None:
        b, y = body(y)
        g.append(b)
    else:
        if hero_name:
            hh, y = hero(hero_name, y, min(228, 228))
            g.append(hh)
            boxes.append((hero_name, SIDE, y - 228, CW, 228))
            y += 2
        r, y, bx = justified(items, y)
        g.append(r)
        boxes += bx
        for nm in pins:
            for (n_, x_, y_, w_, h_) in boxes:
                if n_ == nm:
                    g.append(g_pin(x_ + 14, y_ + h_ - 14))
        if sel:
            for (n_, x_, y_, w_, h_) in boxes:
                if n_ in sel:
                    g.append(f'<rect x="{x_+1:.2f}" y="{y_+1:.2f}" width="{w_-2:.2f}" height="{h_-2:.2f}" rx="4" '
                             f'fill="none" stroke="{t["fill"]}" stroke-width="3"/>')
                    g.append(f'<circle cx="{x_+w_-14:.2f}" cy="{y_+14:.2f}" r="10" fill="{t["fill"]}" stroke="#FFFFFF" stroke-width="2"/>')
                    g.append(g_check(x_ + w_ - 14, y_ + 14, "#FFFFFF"))
                else:
                    g.append(f'<circle cx="{x_+w_-14:.2f}" cy="{y_+14:.2f}" r="9" fill="none" stroke="#FFFFFF" stroke-width="2"/>')
    o.append("".join(g))
    slab_top = H
    if slab:
        s, slab_top = nav_slab(t, fs, m)
        o.append(s)
    o.append(f'<rect x="0" y="{STATUS}" width="{W}" height="48" fill="{t["ground"]}" opacity="0.96"/>')
    if sel:
        bar, _ = top_bar(t, m, left="close", title=f"{len(sel)} selected", right=[("more",)], fs=fs)
    elif draft:
        bar, _ = top_bar(t, m, left="back", right=[("text", "Save", save, 4 if save == "on" else 4)], fs=fs)
    else:
        bar, _ = top_bar(t, m, left="back", right=[("text", "Edit rules", "on", edit_n), ("more",)], fs=fs)
    o.append(bar)
    o.append(statusbar(t))
    return "".join(o), slab_top, y, boxes


R_DAAN = {"label": "Daan", "avatar": "daan-face"}
R_SEA = {"label": "Water"}
R_ADD = {"label": "Rule", "kind": "add"}


def rule_sheet(t, fs, m, mode="choose", page=None):
    """Shared rule sheet over the album page. mode: choose | search | edit."""
    o = [page, scrim(t)]
    hfs = sz(32, fs)
    f = sz(15, fs)
    if mode == "search":
        top = 212 if fs == 1 else STATUS + 60
        bottom = H - KB_H
    elif mode == "edit":
        top = STATUS + 96 if fs == 1 else STATUS + 20
        bottom = H
    else:
        top = 236 if fs == 1 else STATUS + 60
        bottom = H
    o.append(sheet_bg(t, top, bottom))
    y = top + 26
    title = {"choose": "Choose a rule", "search": None, "edit": "Edit rules"}[mode]
    if title:
        o.append(text(SIDE, y + hfs * 0.85, title, hfs, t["ink"], 700, "Funnel Display",
                      extra=f'letter-spacing="{-0.03*hfs:.2f}"'))
        m.call(1, W - 30, y + hfs * 0.4)
        y += hfs * 1.15 + 14
    else:
        m.call(1, W - 30, top + 12)
    # search field
    fh = 48
    o.append(f'<rect x="{SIDE}" y="{y}" width="{CW}" height="{fh}" rx="{fh/2}" fill="{t["field"]}"/>')
    o.append(g_search(SIDE + 24, y + fh / 2, t["ink2"], 6, 1.8))
    fcid = uid("f")
    o.append(f'<clipPath id="{fcid}"><rect x="{SIDE+40}" y="{y}" width="{CW-56}" height="{fh}"/></clipPath><g clip-path="url(#{fcid})">')
    if mode == "search":
        o.append(text(SIDE + 44, y + fh / 2 + f * 0.35, "da", f, t["ink"], 500))
        o.append(f'<rect x="{SIDE+44+tw("da", f, weight=500)+2:.2f}" y="{y+14}" width="1.6" height="20" fill="{t["fill"]}"/>')
        o.append("</g>")
        o.append(g_close(W - SIDE - 24, y + fh / 2, t["ink2"]))
    else:
        o.append(text(SIDE + 44, y + fh / 2 + f * 0.35, "Find a person, place or date", f, t["ink2"]))
    o.append("</g>")
    m.target(SIDE, y, CW, fh, 2 if mode != "edit" else None)
    y += fh + 18
    lf = sz(13, fs)
    if mode == "choose":
        o.append(text(SIDE, y + lf, "People · recently used", lf, t["ink2"], 600))
        y += lf + 12
        ppl = [("Daan", "daan-face"), ("Mila", "mila-face"), ("Mum and Dad", "mumdad"), ("Bo", "bo"), ("Sanne", "sanne")]
        pw = 62 if fs == 1 else 76
        n_fit = int((CW + 10) // (pw + 10))
        for k, (nm, ph) in enumerate(ppl[:n_fit - 1] if n_fit <= len(ppl) else ppl):
            px = SIDE + k * (pw + 10)
            o.append(photo(ph, px, y, pw, pw, r=4))
            nl_ = wrap(nm, sz(13, fs), pw + 6, weight=600)[:2]
            for j, ln in enumerate(nl_):
                o.append(text(px + pw / 2, y + pw + 6 + sz(13, fs) + j * sz(13, fs) * 1.25, ln, sz(13, fs), t["ink"], 600, anchor="middle"))
            m.target(px - 2, y, pw + 4, pw + 10 + sz(13, fs) * 1.25 * len(nl_), 3 if k == 0 else None)
        # More people
        px = SIDE + min(n_fit - 1, len(ppl)) * (pw + 10) if n_fit <= len(ppl) else None
        if px is not None and px + pw <= W - SIDE + 2:
            o.append(f'<rect x="{px}" y="{y}" width="{pw}" height="{pw}" rx="4" fill="{t["chip"]}"/>')
            o.append(text(px + pw / 2, y + pw / 2 + 5, "38", sz(15, fs), t["ink"], 700, "Funnel Display", anchor="middle"))
            o.append(text(px + pw / 2, y + pw + 6 + sz(13, fs), "More", sz(13, fs), t["ink"], 600, anchor="middle"))
            m.target(px - 2, y, pw + 4, pw + 8 + sz(13, fs) * 1.25, 4)
        y += pw + 14 + sz(13, fs) * (2.6 if fs > 1 else 1.4) + 10
        o.append(text(SIDE, y + lf, "Dates", lf, t["ink2"], 600))
        y += lf + 10
        ch, y = chips(t, fs, [{"label": "This year"}, {"label": "Summer 2026"}, {"label": "Last 12 months"},
                              {"label": "Choose dates", "kind": "add"}], y, m, ns=[None, None, None, 5])
        o.append(ch)
        y += 18
        o.append(text(SIDE, y + lf, "Places and things", lf, t["ink2"], 600))
        y += lf + 10
        ch, y = chips(t, fs, [{"label": "Water"}, {"label": "Mountains"}, {"label": "Santorini"},
                              {"label": "Videos"}], y, m, ns=[6])
        o.append(ch)
    elif mode == "search":
        res = [("Daan", "daan-face", "Person · 862 photos"), ("Daan and Mila", "mila-face", "People group · 214 photos"),
               ("Dam Square", "s-steps", "Place · 41 photos"), ("Dates in 2026", None, "Date")]
        ry = y
        for k, (nm, ph, sub) in enumerate(res):
            subl = wrap(sub, lf, CW - 62)
            rh = max(64, f * 1.3 + lf * 1.3 * len(subl) + 24)
            if ry + 30 > bottom:
                break
            if ph:
                o.append(photo(ph, SIDE, ry + (rh - 44) / 2, 44, 44, r=4))
            else:
                o.append(f'<rect x="{SIDE}" y="{ry+(rh-44)/2}" width="44" height="44" rx="4" fill="{t["chip"]}"/>')
                o.append(text(SIDE + 22, ry + rh / 2 + 6, "31", 16, t["ink"], 700, "Funnel Display", anchor="middle"))
            # bold the matched prefix
            o.append(f'<text x="{SIDE+58}" y="{ry+rh/2-2-(len(subl)-1)*lf*0.65:.2f}" font-family="Funnel Sans, sans-serif" font-size="{f:.2f}" fill="{t["ink"]}">'
                     f'<tspan font-weight="700">{esc(nm[:2])}</tspan><tspan font-weight="400">{esc(nm[2:])}</tspan></text>')
            for j, ln in enumerate(subl):
                o.append(text(SIDE + 58, ry + rh / 2 + lf + 2 + j * lf * 1.3 - (len(subl) - 1) * lf * 0.65, ln, lf, t["ink2"]))
            m.target(SIDE - 4, ry, CW + 8, rh, 3 if k == 0 else None)
            if k:
                o.append(f'<rect x="{SIDE+58}" y="{ry}" width="{CW-58}" height="1" fill="{t["rule"]}"/>')
            ry += rh
        o.append(keyboard(t))
    else:  # edit
        o.append(text(SIDE, y + lf, "People", lf, t["ink2"], 600))
        y += lf + 10
        ch, y = chips(t, fs, [{"label": "Daan", "avatar": "daan-face"}, {"label": "Mila", "avatar": "mila-face"},
                              {"label": "Person", "kind": "add"}], y, m, ns=[None, 2])
        o.append(ch)
        y += 10
        # Together / Either segmented
        sh_ = max(44, sz(14, fs) * 1.3 + 20)
        o.append(f'<rect x="{SIDE}" y="{y}" width="{CW}" height="{sh_}" rx="{sh_/2}" fill="{t["chip"]}"/>')
        o.append(f'<rect x="{SIDE+4}" y="{y+4}" width="{CW/2-4}" height="{sh_-8}" rx="{(sh_-8)/2}" fill="{t["fill"]}"/>')
        o.append(text(SIDE + CW / 4 + 2, y + sh_ / 2 + sz(14, fs) * 0.35, "Either", sz(14, fs), "#FFFFFF", 600, anchor="middle"))
        o.append(text(SIDE + CW * 3 / 4, y + sh_ / 2 + sz(14, fs) * 0.35, "Together", sz(14, fs), t["ink"], 600, anchor="middle"))
        m.target(SIDE, y + sh_ / 2 - 24, CW / 2, 48, 3)
        m.target(SIDE + CW / 2, y + sh_ / 2 - 24, CW / 2, 48)
        y += sh_ + 20
        o.append(text(SIDE, y + lf, "Places and things", lf, t["ink2"], 600))
        y += lf + 10
        ch, y = chips(t, fs, [{"label": "Water"}, {"label": "Place or thing", "kind": "add"}], y, m)
        o.append(ch)
        y += 20
        o.append(text(SIDE, y + lf, "Dates", lf, t["ink2"], 600))
        y += lf + 10
        ch, y = chips(t, fs, [{"label": "2024 to 2026"}, {"label": "Dates", "kind": "add"}], y, m, ns=[4])
        o.append(ch)
        y += 22
        o.append(rule_line(t, y))
        y += 14
        cfs = sz(22, fs)
        o.append(text(SIDE, y + cfs, "61 photos", cfs, t["ink"], 600, "Funnel Display"))
        m.call(5, SIDE + tw("61 photos", cfs, "Funnel Display", 600) + 14, y + cfs * 0.5)
        y += cfs + 8
        for k, (ph, a) in enumerate(COAST[:4]):
            o.append(photo(ph, SIDE + k * (CW / 4 + 0.5), y + 4, CW / 4 - 2, 56, r=4))
        y += 72
        bh = max(48, sz(15, fs) * 1.3 + 22)
        bar = H - NAV - 12 - bh
        o.append(f'<rect x="0" y="{bar-12:.2f}" width="{W}" height="{H-bar+12:.2f}" fill="{t["sheet"]}"/>')
        if y > bar - 12:
            o.append(f'<rect x="0" y="{bar-12:.2f}" width="{W}" height="1" fill="{t["rule"]}"/>')
        b, _ = button(t, SIDE, bar, CW, "Save rules", fs, m=m, n=6)
        o.append(b)
    o.append(statusbar(t, ground=False))
    return "".join(o)


def kb_page(t, fs, m):
    page, _, _, _ = album_page(t, fs, Marks(), "Daan by the water", None, [R_ADD], [], draft=True, save="off",
                               body=lambda y: ("", y))
    return rule_sheet(t, fs, m, "search", page)


def empty_block(t, fs, y, title, line, actions, m, ns=(), sphere=None):
    o = []
    tf = sz(22, fs)
    y += 30
    if sphere is not None:
        o.append(arc(t, SIDE, y - 2, sphere))
        tx = SIDE + 24
    else:
        tx = SIDE
    for ln in wrap(title, tf, CW - (tx - SIDE), "Funnel Display", 600):
        o.append(text(tx, y + tf * 0.9, ln, tf, t["ink"], 600, "Funnel Display"))
        y += tf * 1.2
    y += 4
    lf = sz(15, fs)
    if line:
        for ln in wrap(line, lf, CW):
            o.append(text(SIDE, y + lf * 1.1, ln, lf, t["ink2"]))
            y += lf * 1.45
    y += 16
    x = SIDE
    for k, (label, kind) in enumerate(actions):
        w_ = tw(label, sz(15, fs), weight=600) + 44
        if x + w_ > W - SIDE:
            x = SIDE
            y += 56
        b, _ = button(t, x, y, w_, label, fs, kind=kind, m=m, n=ns[k] if k < len(ns) else None)
        o.append(b)
        x += w_ + 10
    return "".join(o), y + 56


def selection_bar(t, fs, m):
    """Shared selection bar (ONE-9) in the slab's place: icon over name, 48 dp+ each."""
    f = sz(12, fs) if fs == 1 else 12 * 1.5
    items = [("Share", g_share), ("Add to album", g_album_add), ("Remove", g_remove), ("More", g_more)]
    bh = 72 if fs == 1 else 84
    by = H - NAV - 8 - bh
    o = [f'<rect x="12" y="{by}" width="{W-24}" height="{bh}" rx="24" fill="{t["fill"]}"/>']
    iw = (W - 24) / len(items)
    for k, (lab, gl) in enumerate(items):
        cx = 12 + iw * k + iw / 2
        o.append(gl(cx, by + 26, "#FFFFFF"))
        o.append(text(cx, by + 52 + (6 if fs > 1 else 0), lab, f, "#FFFFFF", 600, anchor="middle"))
        m.target(12 + iw * k, by, iw, bh, 2 if lab == "Remove" else None)
    return "".join(o)


# ---------------------------------------------------------------- frames
def body_for(key, t, fs):
    m = Marks()
    if key == "01-albums-new":
        return albums_home(t, fs, m, menu=True), m
    if key == "02-new-album-kind":
        return new_album_sheet(t, fs, m), m
    if key == "03-rules-none":
        page, _, _, _ = album_page(t, fs, Marks(), "Daan by the water", None, [R_ADD], [], draft=True, save="off",
                                   body=lambda y: ("", y))
        return rule_sheet(t, fs, m, "choose", page), m
    if key == "04-rule-search-keyboard":
        return kb_page(t, fs, m), m
    if key == "05-preview-one-rule":
        s, _, _, _ = album_page(t, fs, m, "Daan by the water", "862", [R_DAAN, R_ADD], DAAN_ALL, draft=True,
                                hero_name="daan", chip_ns=[2, 3], head_n=1)
        return s, m
    if key == "06-album-saved":
        s, _, _, _ = album_page(t, fs, m, "Daan by the water", "38", [R_DAAN, R_SEA, R_ADD], DAAN_SEA,
                                sub="3 added this week", hero_name="daan", chip_ns=[3, 3, 4], head_n=2, edit_n=1,
                                pins=("bo",))
        return s, m
    if key == "07-edit-rules-three":
        page, _, _, _ = album_page(t, fs, Marks(), "Daan by the water", "38", [R_DAAN, R_SEA, R_ADD], DAAN_SEA,
                                   sub="3 added this week", hero_name="daan")
        return rule_sheet(t, fs, m, "edit", page), m
    if key == "08-no-matches-yet":
        def body(y):
            return empty_block(t, fs, y, "No matching photos yet", None,
                               [("Edit rules", "ghost")], m, ns=(3,))
        s, _, _, _ = album_page(t, fs, m, "Japan, April 2027", None, [{"label": "1 to 14 April 2027"}, R_ADD], [],
                                body=body, chip_ns=[2], head_n=1)
        return s, m
    if key == "09-ten-thousand":
        s, _, _, _ = album_page(t, fs, m, "Every summer", "10.248", [{"label": "June to August"},
                                {"label": "Any year"}, R_ADD], SUMMER, sub="58 added this week",
                                hero_name="s-fjord", head_n=1, chip_ns=[2])
        return s, m
    if key == "10-pinned-added":
        s, slab_top, _, bx = album_page(t, fs, m, "Daan by the water", "38", [R_DAAN, R_SEA, R_ADD], DAAN_SEA,
                                        sub="3 added this week", hero_name="daan", pins=("bo",), scroll=200)
        sn, _ = snackbar(t, fs, "Added to album", None, m, slab_top, n=2)
        for (n_, x_, y_, w_, h_) in bx:
            if n_ == "bo":
                m.call(1, x_ + 30, y_ + h_ - 14)
        return s + sn, m
    if key == "11-remove-selected":
        s, _, _, _ = album_page(t, fs, m, "Daan by the water", "38", [R_DAAN, R_SEA, R_ADD], DAAN_SEA,
                                sub="3 added this week", hero_name="daan", scroll=200,
                                sel=("daan-dusk",), slab=False)
        return s + selection_bar(t, fs, m), m
    if key == "12-removed-undo":
        s, slab_top, _, _ = album_page(t, fs, m, "Daan by the water", "37", [R_DAAN, R_SEA, R_ADD],
                                       [x for x in DAAN_SEA if x[0] != "daan-dusk"],
                                       sub="3 added this week", hero_name="daan", pins=("bo",), head_n=1)
        sn, _ = snackbar(t, fs, "Removed from album", "Undo", m, slab_top, n=2)
        return s + sn, m
    if key == "13-rule-unavailable":
        def body(y):
            b, y2 = empty_block(t, fs, y, "This rule is unavailable",
                                "Water can't be checked right now. Photos you added stay in the album.",
                                [("Retry", "primary"), ("Edit rules", "ghost")], m, ns=(3, 4))
            ph = photo("bo", SIDE, y2 + 10, 150, 100, r=4) + g_pin(SIDE + 14, y2 + 96)
            return b + ph, y2 + 110
        s, _, _, _ = album_page(t, fs, m, "Daan by the water", "1", [R_DAAN, {"label": "Water", "kind": "error"}, R_ADD],
                                [], body=body, chip_ns=[None, 2], head_n=1, scroll=0 if fs == 1 else 200)
        return s, m
    if key == "14-limited-access":
        def body(y):
            b, y2 = empty_block(t, fs, y - 18, "Atlas can see 24 of these photos",
                                "Android only shares the photos you picked with Atlas.",
                                [("Choose more photos", "primary")], m, ns=(2,))
            r, y3, _ = justified(DAAN_SEA[:4], y2 + 6)
            return b + r, y3
        s, _, _, _ = album_page(t, fs, m, "Daan by the water", "24", [R_DAAN, R_SEA, R_ADD], [], body=body, head_n=1)
        return s, m
    if key == "15-no-access":
        def body(y):
            return empty_block(t, fs, y, "Atlas can't see your photos",
                               "Allow access so this album can fill itself.",
                               [("Allow access", "primary")], m, ns=(2,))
        s, _, _, _ = album_page(t, fs, m, "Daan by the water", None, [R_DAAN, R_SEA, R_ADD], [], body=body, head_n=1)
        return s, m
    if key == "16-updating":
        def body(y):
            b, y2 = empty_block(t, fs, y - 24, "Updating album", None, [], m, sphere=0.6)
            m.call(1, W - 30, y2 - 60)
            hh, y3 = hero("daan", y2 - 36)
            r, y4, _ = justified(DAAN_SEA[:5], y3 + 2)
            return b + hh + r, y4
        s, _, _, _ = album_page(t, fs, m, "Daan by the water", "38", [R_DAAN, R_SEA, R_ADD], [], body=body)
        return s, m
    if key == "17-update-failed":
        def body(y):
            b, y2 = empty_block(t, fs, y - 24, "Couldn't update this album",
                                "The photo index stopped at 4.212 of 12.305. Showing the last result.",
                                [("Retry", "primary")], m, ns=(1,))
            hh, y3 = hero("daan", y2 + 4)
            return b + hh, y3
        s, _, _, _ = album_page(t, fs, m, "Daan by the water", "38", [R_DAAN, R_SEA, R_ADD], [], body=body)
        return s, m
    if key == "18-long-name":
        s, _, _, _ = album_page(t, fs, m, "Mila and Daan by the lakes and the sea, every summer", "61",
                                [{"label": "Mila or Daan", "avatar": "mila-face"}, R_SEA, {"label": "2024 to 2026"}, R_ADD],
                                COAST, hero_name="mila-lake", head_n=1, chip_ns=[2])
        return s, m
    if key == "19-albums-after-save":
        return albums_home(t, fs, m, after=True), m
    raise KeyError(key)


NOTES = {
    "01-albums-new": ("Albums, More open", "Collections → Albums → More (⋮) → New album", [
        (1, "Entry is the live one: Albums More (⋮) → New album (AtlasAlbumsScreen header menu, ORG-2). No new button, hub or banner. Select stays first (ONE-3)."),
        (2, "More target 48 × 48 dp. The menu is the existing anchored header menu; each row ≥ 48 dp."),
        ("·", "Page head follows Editorial §1: 'Albums' 52/54 sp Funnel Display 700, count on the same baseline, then the live Albums and Folders sections with square cover cards (4 dp radius)."),
    ]),
    "02-new-album-kind": ("New album sheet: name and kind", "tap New album", [
        (1, "The live NameSheet ('New album', name field, IME open) gains one choice. No second sheet or dialog is added: the kind is chosen in the same place the name is typed."),
        (2, "Two rows, whole row is the target (≥ 64 dp): 'Album · You add the photos' and 'Living album · Fills itself from rules'. The sub-lines say what each does once, in plain words, in the chooser only (not on screens)."),
        (3, "With Living album chosen the primary button reads 'Choose rules' (one lapis action). With Album it reads 'Create' as today. Back, a drag down or Cancel closes the sheet; no album is made. At 200 % the button is full width and Cancel is left to Back and the drag (the sheet must fit above the keyboard)."),
    ]),
    "03-rules-none": ("Draft, no rules: Choose a rule", "Choose rules", [
        (1, "Shared rule sheet (the same chip vocabulary as Search #1757): 32/36 sp Funnel Display title. The draft page stays visible above it, so the album name is anchored context."),
        (2, "Search field finds every person, group, place, thing and date (inline search; no 'More' maze). Opens the IME (frame 04)."),
        (3, "Suggestions are labelled 'recently used' and ordered by last use. No confidence or ranking is invented. Tap Daan → frame 05."),
        (4, "'38 More' opens the full People list (A to Z) inside this sheet."),
        (5, "'Choose dates' opens the shared date-range picker."),
        (6, "Category rules (Water, Mountains …) come from the #1757 resolver (slice 2). Until it merges, these chips are not offered."),
        ("·", "Save in the page top bar is disabled (no valid rule). Back closes the sheet first, then leaves the draft; nothing is stored until Save."),
    ]),
    "04-rule-search-keyboard": ("Rule search, keyboard open", "tap the search field, type 'da'", [
        (1, "Sheet grows to just below the album name; the IME (synthetic 296 dp incl. gesture inset, not measured) pushes it up. The name stays visible above the sheet."),
        (2, "Query field with clear (×). Results are grouped by kind in one list: person, people group, place, date. The typed part is bold."),
        (3, "Each result row ≥ 64 dp. Tap Daan → adds the chip and closes the sheet (frame 05)."),
        ("·", "Back stack: Back 1 hides the keyboard; Back 2 clears the search (frame 03); Back 3 closes the sheet keeping any chips; Back 4 leaves the draft."),
    ]),
    "05-preview-one-rule": ("Preview, one rule", "tap Daan", [
        (1, "Headline is the album name, count on its baseline: '862' is the real number of Daan's photos (People index), not an estimate."),
        (2, "Rule chip: tap opens the sheet on that rule (edit or remove)."),
        (3, "'+ Rule' adds another rule (same sheet). Unlike kinds combine with AND, the same kind with OR."),
        (4, "Save is enabled once one valid rule exists, even with zero matches. One lapis action: Save."),
        ("·", "Preview shows the real photos: one hero (Editorial: ≥ 3 photos) then justified real-shape rows, 2 dp gaps, 4 dp radius."),
    ]),
    "06-album-saved": ("Living album page", "Save, then Collections → Albums → Daan by the water", [
        (1, "One lapis action: 'Edit rules' opens the rule sheet (frame 07). More holds Select, Cover photo, Rename, Hide, Delete album (ONE-10)."),
        (2, "Eyebrow 'Living album' with the living mark in ink-secondary (not lapis: it is a kind, not an active state). Title 52/54 sp; count '38' on the baseline."),
        (3, "Rule chips summarise the rule: Daan AND Water. Tapping one opens Edit rules on it."),
        (4, "'+ Rule' = add a rule."),
        ("·", "'3 added this week' is shown only when computed from durable first-seen times of new matches; otherwise the line is omitted."),
        ("·", "The pin mark (white disc) marks a photo added by hand that does not match the rules (Bo the dog, from the same trip). It stays when the rules change."),
    ]),
    "07-edit-rules-three": ("Edit rules, three kinds", "tap Edit rules", [
        (1, "The same shared sheet, titled 'Edit rules', grouped by kind: People, Places and things, Dates."),
        (2, "Mila added: two people of one kind."),
        (3, "Explicit choice for two or more people: 'Either of them' (OR, default) or 'Together' (both in the photo). Never implied."),
        (4, "Date range '2024 to 2026'. Kinds combine with AND."),
        (5, "Live count with four real photos: what Save will show. 61 = (Daan OR Mila) AND Water AND 2024–26, plus pins, minus removals."),
        (6, "'Save rules' is the sheet's one lapis action. Pins and removals survive any rule change."),
    ]),
    "08-no-matches-yet": ("One rule, no matches yet", "a trip album made in advance", [
        (1, "A valid rule with zero matches is allowed and saved: the album fills itself on the trip. Count is omitted at 0."),
        (2, "Date chip '1 to 14 April 2027'."),
        (3, "'No matching photos yet' + 'Edit rules' (ghost; the top-bar Edit rules stays the one lapis action). No illustration, no tagline."),
    ]),
    "09-ten-thousand": ("10.248 matches", "rule 'June to August, any year'", [
        (1, "Big counts use the Dutch thousands dot as the rest of Atlas does ('10.248'). The page is a lazy grid: rows are paged, never 10k nodes."),
        (2, "Date rules show plain ranges. '58 added this week' only from durable first-seen data."),
        ("·", "Hero = most recent matching photo with a subject; then justified rows."),
    ]),
    "10-pinned-added": ("Pinned photo (added by hand)", "viewer or selection → Add to album → Daan by the water", [
        (1, "The added photo, Bo the dog on that trip, does not match (no Daan, no water). It is a pin: it shows with the white pin mark and stays when rules change or a rescan runs."),
        (2, "The one shared snackbar above the slab: 'Added to album'. No dialog."),
        ("·", "Count 38 = 37 matches + 1 pin. 'Add to album' is the existing sheet (B1-B7); living albums appear in its list like manual ones."),
    ]),
    "11-remove-selected": ("Select a matching photo to remove", "long-press a photo (or More → Select)", [
        (1, "Selection uses the shared held-sphere mark (lapis sphere, 2 dp white halo) and the shared selection bar in the slab's place (ONE-9)."),
        (2, "'Remove' = remove from this album. For a matching photo it records an exclusion; the file is never touched (no Android dialog, nothing deleted)."),
    ]),
    "12-removed-undo": ("Removed, with Undo", "tap Remove", [
        (1, "Count drops 38 → 37 at once. The photo stays out after any rescan or rule edit."),
        (2, "Shared snackbar 'Removed from album' with Undo (≥ 48 dp). Undo restores the exact prior state (the exclusion is dropped)."),
    ]),
    "13-rule-unavailable": ("A rule is unavailable", "category index missing or failed", [
        (1, "Only what can be shown truthfully: '1' = the one pinned photo. A missing rule never matches everything and never empties pins."),
        (2, "The affected chip is dashed with a warning mark, so you see which rule is down."),
        (3, "'Retry' asks the shared #1757 resolver again."),
        (4, "'Edit rules' opens the sheet on that rule (remove or change it)."),
        ("·", "Copy: title 'This rule is unavailable' (brief) + one sentence naming the rule and that hand-added photos stay."),
    ]),
    "14-limited-access": ("Limited photo access", "Android 14 'Allow limited access'", [
        (1, "Count shows only what Atlas can see (24). Album membership is not changed: refs outside the grant are kept, not dropped."),
        (2, "'Choose more photos' opens Android's own picker; Atlas adds no dialog on top."),
    ]),
    "15-no-access": ("No photo access", "permission denied or revoked", [
        (1, "No count, no photos, no fake empty state."),
        (2, "'Allow access' goes to the shared permission flow already used by Pictures."),
    ]),
    "16-updating": ("Updating", "first build, rescan, or rule change", [
        (1, "'Updating album' beside the held-sphere arc (Quiet Frame loading). The last complete result stays visible and usable; nothing blanks."),
        ("·", "Shown only while a run is actually in progress; it disappears when the result is written."),
    ]),
    "17-update-failed": ("Update failed", "resolver or index error", [
        (1, "'Couldn't update this album' + the real reason in one sentence + Retry. The last complete result stays, with pins and removals intact. The raw error goes to Help and diagnostics."),
    ]),
    "18-long-name": ("Long name, three rules", "a long album name", [
        (1, "The headline wraps; it is never cut. The count moves under the title when it doesn't fit on the last line."),
        (2, "'Mila or Daan' reads the People choice aloud (Either). With 'Together' the chip reads 'Mila and Daan'."),
    ]),
    "19-albums-after-save": ("Albums after Save", "Back from the album page", [
        (3, "The living album is a normal card in Albums, first by recent use. Under its count: the living mark and 'Living, 3 new' (ink-secondary). No badge colour, no separate section."),
        ("·", "Living albums sort, hide, rename, export and restore with manual albums (ORG-7)."),
    ]),
}


def notes_svg(key, theme, fs):
    name, route, notes = NOTES[key]
    o = []
    x = NOTE_X
    o.append(text(x, 90, f"ORG-LIVE #1788 · {key}", 30, "#0E1030", 700, "Funnel Display"))
    o.append(text(x, 136, f"{name} · {theme} · font {int(fs*100)} %", 24, "#5A5F7A"))
    o.append(text(x, 172, f"Route: {route}", 21, "#0E1030", 600))
    o.append(text(x, 204, DATE_TAG, 18, "#5A5F7A"))
    y = 250
    for n, s in notes:
        o.append(f'<circle cx="{x+16}" cy="{y+12}" r="16" fill="{MAGENTA if n != "·" else "#5A5F7A"}"/>')
        o.append(text(x + 16, y + 19, str(n), 18, "#FFFFFF", 700, anchor="middle"))
        lines = wrap(s, 21, 820)
        for k, ln in enumerate(lines):
            o.append(text(x + 46, y + 20 + k * 30, ln, 21, "#0E1030"))
        y += 30 * len(lines) + 24
    if fs > 1:
        for ln in ["200 %: Android 14 non-linear scaling (52 sp headline → ~73 sp, 14 sp → 28 sp).",
                   "Everything scales; only the navigation slab labels cap at 150 % (as Material",
                   "navigation does). Text wraps, rows grow, photos keep their size, targets ≥ 48 dp.",
                   "Pages and sheets scroll; the Edit rules sheet keeps Save rules pinned above the slab."]:
            o.append(text(x, y + 10, ln, 20, "#5A5F7A"))
            y += 30
    y += 24
    o.append(f'<rect x="{x}" y="{y}" width="40" height="24" fill="{MAGENTA}" opacity="0.30"/>')
    o.append(text(x + 52, y + 18, "hatched: status bar 36 dp / gesture inset 24 dp (from WindowInsets)", 19, "#5A5F7A"))
    o.append(f'<rect x="{x}" y="{y+40}" width="40" height="24" fill="none" stroke="{MAGENTA}" stroke-width="2" stroke-dasharray="6 4"/>')
    o.append(text(x + 52, y + 58, "dashed: touch target, drawn at its real dp size (≥ 48 dp)", 19, "#5A5F7A"))
    o.append(text(x, 2232, "Photos: Lorem Picsum stock (Unsplash licence). Fictional cast, one look on every frame:", 18, "#5A5F7A"))
    o.append(text(x, 2260, "Daan = dark-haired man in a dark jacket, seen from behind by the water; Mila = long-haired", 18, "#5A5F7A"))
    o.append(text(x, 2288, "blonde woman. Close-ups are crops of the same shots. Counts and dates are synthetic.", 18, "#5A5F7A"))
    return "".join(o)


def render_sheet(key, theme="light", fs=1):
    t = THEMES[theme]
    body, m = body_for(key, t, fs)
    cid = uid("phone")
    svg = (f'<svg xmlns="http://www.w3.org/2000/svg" width="{SHEET_W}" height="2340" viewBox="0 0 {SHEET_W} 2340">'
           f'<rect width="{SHEET_W}" height="2340" fill="#FAFAFC"/>'
           f'<clipPath id="{cid}"><rect width="{W}" height="{H}"/></clipPath>'
           f'<g transform="scale({SCALE})"><g clip-path="url(#{cid})">{body}{handle(t)}{insets()}{m.svg()}</g></g>'
           f'<line x1="1080" y1="0" x2="1080" y2="2340" stroke="#D0D3E0" stroke-width="2"/>'
           f'{notes_svg(key, theme, fs)}</svg>')
    suffix = "-" + theme + ("-font200" if fs > 1 else "")
    fn = f"{key}{suffix}.svg"
    with open(os.path.join(OUT, fn), "w") as f:
        f.write(svg)
    return fn


KEYS = list(NOTES)
FONT200 = ["01-albums-new", "02-new-album-kind", "03-rules-none", "04-rule-search-keyboard", "05-preview-one-rule",
           "06-album-saved", "07-edit-rules-three", "08-no-matches-yet", "12-removed-undo", "13-rule-unavailable",
           "18-long-name", "19-albums-after-save"]

if __name__ == "__main__":
    only = sys.argv[2:] if len(sys.argv) > 2 else None
    out = []
    for k in KEYS:
        if only and k not in only:
            continue
        for th in ("light", "dark"):
            out.append(render_sheet(k, th))
            if k in FONT200:
                out.append(render_sheet(k, th, 2))
    print(len(out), "frames")
