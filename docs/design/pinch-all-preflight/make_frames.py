#!/usr/bin/env python3
"""PINCH-ALL (#1643): pre-build design frames for pinch-resizable People and Albums, brief PINCH-ALL-r3b.

Brief: https://github.com/LPStruiksma/atlas-gallery/issues/1643#issuecomment-7852801368 (extends r3a
https://github.com/LPStruiksma/atlas-gallery/issues/1643#issuecomment-7572792480); answers preflight
https://github.com/LPStruiksma/atlas-gallery/issues/1643#issuecomment-7574647473 items 1, 5, 6 and 8.
Helpers come from docs/design/trash-1-preflight/make_frames.py (TRASH-1, ORG-LIVE lineage).

Annotated S24+ sheets: the phone is 1080 x 2340 px (360 x 780 dp at 3x) on the left, a notes column
on the right. Magenta is annotation only (numbered callouts, dashed 48 dp targets, hatched insets).
Photos: Lorem Picsum stock (Unsplash licence), see photos/. Counts and dates are synthetic.

Run:  python3 make_frames.py frames     then   node render.js frames ../../../app/src/main/res/font
"""
import html, math, os, sys

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = sys.argv[1] if len(sys.argv) > 1 else os.path.join(HERE, "frames")
OUT = os.path.abspath(OUT)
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
DATE_TAG = "Drawn 2026-12-18 for atlas-gallery #1643 (PINCH-ALL) · brief r3b · pre-build, not an app capture"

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


def _aspect(name):
    from PIL import Image
    w, h = Image.open(os.path.join(HERE, "photos", name + ".jpg")).size
    return w / h


# name: (picsum id, aspect, focus x, focus y). Aspects are read from the files.
_IDS = {"garda": 128, "santorini": 49, "s-bay": 10, "s-coast": 851, "s-falls": 1039, "s-fjord": 1015,
        "s-hills": 1018, "s-river": 1044, "s-valley": 1043, "s-cliff": 849, "s-sand": 215, "s-steps": 199,
        "mila-sun": 778, "daan-lake": 447, "bo": 237}
for _i in (431, 292, 1080, 103, 160, 95, 82, 106, 77, 63, 1084, 42, 225, 365, 1060):
    _IDS[f"p{_i}"] = _i
PHOTOS = {k: (v, _aspect(k), .5, .5) for k, v in _IDS.items()}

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



# ---------------------------------------------------------------- TRASH-1 glyphs
def g_gear(cx, cy, c):
    o = [f'<circle cx="{cx}" cy="{cy}" r="6.2" fill="none" stroke="{c}" stroke-width="2"/>',
         f'<circle cx="{cx}" cy="{cy}" r="2.2" fill="none" stroke="{c}" stroke-width="1.8"/>']
    for k in range(8):
        a = k * math.pi / 4
        o.append(f'<path d="M{cx+6.2*math.cos(a):.2f} {cy+6.2*math.sin(a):.2f} L{cx+9*math.cos(a):.2f} '
                 f'{cy+9*math.sin(a):.2f}" stroke="{c}" stroke-width="2.6" stroke-linecap="round"/>')
    return "".join(o)


def g_play(cx, cy, c, s=1.0):
    return f'<path d="M{cx-3.5*s:.2f} {cy-5*s:.2f} L{cx+5*s:.2f} {cy} L{cx-3.5*s:.2f} {cy+5*s:.2f} Z" fill="{c}"/>'


def g_lock(cx, cy, c):
    return (f'<rect x="{cx-6}" y="{cy-1}" width="12" height="9" rx="2" fill="none" stroke="{c}" stroke-width="1.7"/>'
            f'<path d="M{cx-3.5} {cy-1} L{cx-3.5} {cy-4} A3.5 3.5 0 0 1 {cx+3.5} {cy-4} L{cx+3.5} {cy-1}" fill="none" '
            f'stroke="{c}" stroke-width="1.7"/>')


def g_chev(cx, cy, c):
    return (f'<path d="M{cx-3} {cy-6} L{cx+3} {cy} L{cx-3} {cy+6}" fill="none" stroke="{c}" stroke-width="1.8" '
            f'stroke-linecap="round" stroke-linejoin="round"/>')


def sphere(x, y, t, r=9):
    """Held sphere selection mark (Quiet Frame): lapis sphere, 2 dp white halo, no tick."""
    return (f'<circle cx="{x:.2f}" cy="{y:.2f}" r="{r+2}" fill="#FFFFFF"/>'
            f'<circle cx="{x:.2f}" cy="{y:.2f}" r="{r}" fill="{t["fill"]}"/>'
            f'<circle cx="{x-r*0.35:.2f}" cy="{y-r*0.35:.2f}" r="{r*0.32:.2f}" fill="#FFFFFF" opacity="0.28"/>')


def ring(x, y, r=9):
    return (f'<circle cx="{x:.2f}" cy="{y:.2f}" r="{r+1}" fill="#000" opacity="0.18"/>'
            f'<circle cx="{x:.2f}" cy="{y:.2f}" r="{r}" fill="none" stroke="#FFFFFF" stroke-width="2"/>')


def video_badge(x, y, w_, h_, dur, fs=1):
    f = 11 * min(fs, 1.5)
    gid = uid("g")
    return (f'<defs><linearGradient id="{gid}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#000" '
            f'stop-opacity="0"/><stop offset="1" stop-color="#000" stop-opacity="0.55"/></linearGradient></defs>'
            f'<rect x="{x:.2f}" y="{y+h_-26:.2f}" width="{w_:.2f}" height="26" fill="url(#{gid})"/>'
            + g_play(x + 11, y + h_ - 10, "#FFFFFF", 0.85)
            + text(x + 19, y + h_ - 6.2, dur, f, "#FFFFFF", 600))


# ---------------------------------------------------------------- PINCH-ALL content (synthetic, same on every frame)
for _k in ("daan", "mila", "mumdad", "sanne", "joris", "noor", "ravi", "lotte", "pim", "eva", "fien"):
    PHOTOS[_k] = (0, _aspect(_k), .5, .38)

# name, photo count, cover, strip (real shapes on the Expanded row). None name = unnamed group.
PEOPLE = [
    ("Mila Jansen", 1240, "mila", ("mila-sun", "s-bay", "p225")),
    ("Daan de Vries", 1029, "daan", ("daan-lake", "s-fjord", "p365")),
    ("Mum and Dad", 818, "mumdad", ("garda", "santorini", "s-steps")),
    ("Sanne", 607, "sanne", ("s-sand", "s-hills", "p63")),
    ("Joris Bakker", 412, "joris", ("s-coast", "p42", "s-river")),
    ("Noor", 388, "noor", ("s-valley", "p1080", "s-cliff")),
    (None, 196, "pim", ("s-falls", "p106", "p82")),
    ("Ravi", 301, "ravi", ("p292", "s-bay", "p77")),
    ("Lotte", 244, "lotte", ("bo", "s-fjord", "p95")),
    ("Eva", 150, "eva", ("p431", "s-hills", "p160")),
    (None, 88, "fien", ("s-river", "p103", "garda")),
]
LONG = [("Alexandra van den Berg-Oosterhuis", 731, "lotte", ()), (None, 196, "pim", ()),
        ("Mila Jansen", 1240, "mila", ()), ("Grandma Wilhelmina", 655, "mumdad", ()),
        (None, 88, "fien", ()), ("Daan de Vries", 1029, "daan", ())]
ANCHOR = 7   # Ravi: the same person stays under the fingers across the pinch
ANCHOR_Y = 380   # dp: where the anchor person's top sits on the pinch frames (02-04)

# name, count, cover, pinned
ALBUMS = [("Camera", 4812, "p292", True), ("Screenshots", 961, "p42", True), ("Garda 2024", 214, "garda", False),
          ("Santorini", 188, "santorini", False), ("Family", 402, "mumdad", False), ("WhatsApp Images", 1503, "p82", False),
          ("Hiking", 96, "s-hills", False), ("Coast walks", 77, "s-coast", False), ("Fjords", 133, "s-fjord", False),
          ("Bo", 61, "bo", False), ("Downloads", 54, "p106", False), ("Waterfalls", 28, "s-falls", False),
          ("River", 31, "s-river", False), ("Valley", 19, "s-valley", False), ("Cliffs", 22, "s-cliff", False),
          ("Bay", 17, "s-bay", False)]
ALBUM_ANCHOR = 4   # Family


def num(n):
    return f"{n:,}"


def hard_wrap(s, size, maxw, weight=400):
    """Word wrap; a single word wider than the tile breaks between letters (never shrinks, never ellipsis)."""
    out = []
    for ln in wrap(s, size, maxw, weight=weight):
        while tw(ln, size, weight=weight) > maxw and len(ln) > 1:
            k = len(ln)
            while k > 1 and tw(ln[:k], size, weight=weight) > maxw:
                k -= 1
            out.append(ln[:k])
            ln = ln[k:]
        out.append(ln)
    return out


def g_view(cx, cy, c):
    """View icon (ONE_ATLAS §3: one icon opens the shared View sheet)."""
    return "".join(f'<rect x="{cx+dx-7.5:.1f}" y="{cy+dy-7.5:.1f}" width="6.5" height="6.5" rx="1.6" fill="none" '
                   f'stroke="{c}" stroke-width="1.8"/>' for dx in (0, 8.5) for dy in (0, 8.5))


def g_down(cx, cy, c):
    return (f'<path d="M{cx-4} {cy-2} L{cx} {cy+2} L{cx+4} {cy-2}" fill="none" stroke="{c}" stroke-width="1.6" '
            f'stroke-linecap="round" stroke-linejoin="round"/>')


def set_orient(landscape):
    global W, H, CW
    W, H = (780, 360) if landscape else (360, 780)
    CW = W - 2 * SIDE


def page_head(t, fs, m, title, icons, *, back=False, order=None, status=None, status_kind=None, ns=None):
    """Header as on main: big lapis title with the icons on its line (People: View, Search, More)."""
    ns = ns or {}
    o = []
    y0 = STATUS + 4
    tf = sz(44, fs)
    x0 = SIDE
    if back:
        o.append(g_back(24, y0 + 28, t["ink"]))
        m.target(0, y0 + 4, 48, 48, ns.get("back"))
        x0 = 52
    o.append(text(x0, y0 + 14 + tf * 0.8, title, tf, t["text"], 700, "Funnel Display", extra=f'letter-spacing="{-0.045*tf:.2f}"'))
    x = W - 4
    cy = y0 + 28
    for ic in reversed(icons):
        if ic == "more":
            o.append(g_more(x - 24, cy, t["ink"]))
        elif ic == "search":
            o.append(g_search(x - 24, cy, t["ink"]))
        elif ic == "view":
            o.append(g_view(x - 24, cy, t["ink"]))
        m.target(x - 48, cy - 24, 48, 48, ns.get(ic))
        x -= 48
    y = y0 + 14 + tf * 1.05
    if order:
        of = sz(15, fs)
        ow = tw(order, of, weight=600)
        o.append(text(SIDE, y + 12 + of, order, of, t["ink"], 600))
        o.append(g_down(SIDE + ow + 10, y + 12 + of * 0.65, t["ink"]))
        m.target(SIDE - 4, y + 12 + of * 0.5 - 24, ow + 30, 48, ns.get("order"))
        y += 12 + of + 14
    if status:
        sf = sz(15, fs)
        sx = SIDE
        if status_kind is not None:
            o.append(arc(t, SIDE, y + 4, status_kind))
            sx = SIDE + 24
        for k, ln in enumerate(wrap(status, sf, CW - (sx - SIDE))):
            o.append(text(sx, y + 6 + sf * (k + 1) * 1.15, ln, sf, t["ink2"]))
        y += 6 + sf * 1.15 * len(wrap(status, sf, CW - (sx - SIDE))) + 14
    return "".join(o), y


def expanded_rows(t, fs, m, y, people=PEOPLE, bottom=None, marks=None, ns=None):
    """Expanded = today's People rows (PeopleHomeScreen.kt: name, count, three real-shape photos)."""
    bottom = bottom or 10000
    o, tops = [], {}
    for i, (name, count, cover, strip) in enumerate(people):
        if y > bottom:
            break
        tops[i] = y
        nf, cf = sz(20, fs), sz(14, fs)
        label = name or "Add name"
        lines = wrap(label, nf, CW, weight=700)
        for k, ln in enumerate(lines):
            o.append(text(SIDE, y + nf * 0.95 + k * nf * 1.2, ln, nf, t["ink"] if name else t["text"], 700))
        y += nf * 1.2 * len(lines) + 6
        o.append(text(SIDE, y + cf, f"{num(count)} photos", cf, t["ink2"]))
        y += cf * 1.4 + 10
        sh = 84
        ws = [sh * PHOTOS[cover][1]] + [sh * PHOTOS[p][1] for p in strip[:2]]
        scale = min(1.0, (CW - 8) / sum(ws))
        x = SIDE
        for k, p in enumerate((cover,) + tuple(strip[:2])):
            o.append(photo(p, x, y, ws[k] * scale, sh, r=6))
            x += ws[k] * scale + 4
        m.target(SIDE, tops[i], CW, y + sh - tops[i], (ns or {}).get(i))
        y += sh + 26
    return "".join(o), y, tops


def compact_grid(t, fs, m, y, people=PEOPLE, cols=2, bottom=None, ns=None, lift=None):
    """Compact = alternate photo-led roster: rounded-square real-photo cover, name, count; 'Add name' unnamed."""
    bottom = bottom or 10000
    gap = 12
    tw_ = (CW - gap * (cols - 1)) / cols
    o, tops = [], {}
    rows = [people[i:i + cols] for i in range(0, len(people), cols)]
    idx = 0
    for row in rows:
        if y > bottom:
            break
        row_h = 0
        for c, (name, count, cover, _) in enumerate(row):
            x = SIDE + c * (tw_ + gap)
            tops[idx] = y
            o.append(photo(cover, x, y, tw_, tw_, r=10))
            ty = y + tw_ + 8
            nf, cf = sz(16, fs), sz(13, fs)
            if name:
                lines = hard_wrap(name, nf, tw_, 600)
                for k, ln in enumerate(lines):
                    o.append(text(x, ty + nf * 0.95 + k * nf * 1.22, ln, nf, t["ink"], 600))
                ty += nf * 1.22 * len(lines) + 4
                o.append(text(x, ty + cf, f"{num(count)} photos", cf, t["ink2"]))
                ty += cf * 1.4
                m.target(x, y, tw_, ty - y, (ns or {}).get(idx))
            else:
                ah = max(48, nf * 1.3 + 16)
                o.append(text(x, ty + ah / 2 + nf * 0.35 - 4, "Add name", nf, t["text"], 700))
                m.target(x, ty - 4, tw_, ah, (ns or {}).get(("add", idx)))
                ty += ah - 4
                o.append(text(x, ty + cf, f"{num(count)} photos", cf, t["ink2"]))
                ty += cf * 1.4
                m.target(x, y, tw_, tw_, (ns or {}).get(idx))
            row_h = max(row_h, ty - y)
            idx += 1
        y += row_h + 22
    return "".join(o), y, tops


def album_grid(t, fs, m, y, cols=3, bottom=None, ns=None, lift=None, albums=ALBUMS):
    bottom = bottom or 10000
    gap = {2: 14, 3: 10, 4: 8}[cols]
    a = (CW - gap * (cols - 1)) / cols
    o, tops, lifted = [], {}, ""
    for r in range(0, len(albums), cols):
        if y > bottom:
            break
        row_h = 0
        for c, (name, count, cover, pinned) in enumerate(albums[r:r + cols]):
            i = r + c
            x = SIDE + c * (a + gap)
            tops[i] = y
            nf, cf = sz({2: 16, 3: 14, 4: 13}[cols], fs), sz({2: 13, 3: 12, 4: 12}[cols], fs)
            if lift == i:
                # the place it leaves: a quiet outline; the held tile floats above, slightly larger
                o.append(f'<rect x="{x:.2f}" y="{y:.2f}" width="{a:.2f}" height="{a:.2f}" rx="8" fill="none" '
                         f'stroke="{t["ink2"]}" stroke-width="1.2" stroke-dasharray="4 3"/>')
                lx, ly = x + a * 0.55, y + a * 0.35
                lifted = (f'<rect x="{lx-a*0.04+3:.2f}" y="{ly-a*0.04+6:.2f}" width="{a*1.08:.2f}" height="{a*1.08:.2f}" rx="9" '
                          f'fill="#000" opacity="0.22"/>' + photo(cover, lx - a * 0.04, ly - a * 0.04, a * 1.08, a * 1.08, r=9)
                          + text(lx, ly + a * 1.04 + nf, name, nf, t["ink"], 600))
                row_h = max(row_h, a + 8 + nf * 1.25 + cf * 1.4)
                continue
            o.append(photo(cover, x, y, a, a, r=8))
            if pinned:
                o.append(g_pin(x + a - 14, y + 14))
            ty = y + a + 7
            lines = hard_wrap(name, nf, a, 600)
            if cols == 4 and fs == 1:
                lines = lines[:2]
            for k, ln in enumerate(lines):
                o.append(text(x, ty + nf * 0.95 + k * nf * 1.2, ln, nf, t["ink"], 600))
            ty += nf * 1.2 * len(lines) + 3
            o.append(text(x, ty + cf, num(count), cf, t["ink2"]))
            ty += cf * 1.4
            m.target(x, y, a, max(48, ty - y), (ns or {}).get(i))
            row_h = max(row_h, ty - y)
        y += row_h + 18
    return "".join(o), y, tops, lifted


def fingers(cx, cy, spread, inward=True):
    """Two touch points (annotation, magenta) with arrows showing the pinch direction."""
    o = []
    for s in (-1, 1):
        fx, fy = cx + s * spread * 0.35, cy + s * spread
        o.append(f'<circle cx="{fx:.1f}" cy="{fy:.1f}" r="15" fill="{MAGENTA}" opacity="0.22" stroke="{MAGENTA}" stroke-width="1.5"/>')
        d = -s if inward else s
        ax, ay = fx, fy + d * 30
        o.append(f'<path d="M{fx:.1f} {fy + d*17:.1f} L{ax:.1f} {ay:.1f}" stroke="{MAGENTA}" stroke-width="2" stroke-linecap="round"/>')
        o.append(f'<path d="M{ax-5:.1f} {ay - d*6:.1f} L{ax:.1f} {ay:.1f} L{ax+5:.1f} {ay - d*6:.1f}" fill="none" stroke="{MAGENTA}" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>')
    return "".join(o)


def anchor_line(y, label):
    return (f'<path d="M0 {y:.1f} L{W} {y:.1f}" stroke="{MAGENTA}" stroke-width="1.2" stroke-dasharray="6 4"/>'
            f'<rect x="{W-118}" y="{y-17:.1f}" width="114" height="15" rx="3" fill="{MAGENTA}"/>'
            + text(W - 61, y - 6, label, 9.5, "#FFFFFF", 700, anchor="middle"))


def view_sheet(t, fs, m, choices, selected, ns, extra=None):
    """Shared AtlasViewSheet (ONE-2 #1210): title View, section Tile size, one row per stop, selected by lapis dot."""
    tf, sf, rf = sz(22, fs), sz(13, fs), sz(16, fs)
    rh = max(56, rf * 1.3 + 24)
    h = 28 + tf * 1.3 + 18 + sf * 1.6 + len(choices) * rh + (rh + sf * 1.6 + 8 if extra else 0) + NAV + 24
    top = H - h
    o = [scrim(t), sheet_bg(t, top)]
    y = top + 28
    o.append(text(SIDE, y + tf * 0.9, "View", tf, t["ink"], 700, "Funnel Display"))
    o.append(g_close(W - 28, y + tf * 0.45, t["ink"]))
    m.target(W - 52, y + tf * 0.45 - 24, 48, 48, ns.get("close"))
    y += tf * 1.3 + 18
    o.append(text(SIDE, y + sf, "TILE SIZE", sf, t["ink2"], 700, extra='letter-spacing="0.8"'))
    y += sf * 1.6
    for k, (label, hint) in enumerate(choices):
        on = k == selected
        o.append(text(SIDE + 30, y + rh / 2 + rf * 0.35 - (sf * 0.6 if hint else 0), label, rf, t["ink"], 700 if on else 500))
        if hint:
            o.append(text(SIDE + 30, y + rh / 2 + rf * 0.35 + sf * 0.9, hint, sf, t["ink2"]))
        o.append(f'<circle cx="{SIDE+9}" cy="{y+rh/2:.2f}" r="8.5" fill="none" stroke="{t["text"] if on else t["ink2"]}" stroke-width="1.8"/>')
        if on:
            o.append(f'<circle cx="{SIDE+9}" cy="{y+rh/2:.2f}" r="4.5" fill="{t["fill"]}"/>')
        m.target(SIDE - 8, y, CW + 16, rh, ns.get(k))
        y += rh
    if extra:
        y += 8
        o.append(text(SIDE, y + sf, extra[0], sf, t["ink2"], 700, extra='letter-spacing="0.8"'))
        y += sf * 1.6
        o.append(text(SIDE, y + rh / 2 + rf * 0.35, extra[1], rf, t["ink"], 500))
        o.append(f'<rect x="{W-SIDE-40}" y="{y+rh/2-12:.2f}" width="40" height="24" rx="12" fill="{t["chip"]}" stroke="{t["ink2"]}" stroke-width="1.2"/>'
                 f'<circle cx="{W-SIDE-28}" cy="{y+rh/2:.2f}" r="7" fill="{t["ink2"]}"/>')
        m.target(SIDE - 8, y, CW + 16, rh, ns.get("extra"))
    return "".join(o)


def ground(t):
    return f'<rect width="{W}" height="{H}" fill="{t["ground"]}"/>'


PEOPLE_ICONS = ("view", "search", "more")
PEOPLE_ORDER = "Most photos first"


def people_page(t, fs, m, mode, *, scroll=0, status="Up to date", status_kind=None, ns=None, people=PEOPLE, slab=True):
    ns = ns or {}
    o = [ground(t)]
    body = []
    head, y = page_head(t, fs, m, "People", PEOPLE_ICONS, order=PEOPLE_ORDER, status=status, status_kind=status_kind, ns=ns)
    if mode == "E":
        rows, _, tops = expanded_rows(t, fs, m, y - scroll, people, ns=ns.get("tiles"))
    else:
        rows, _, tops = compact_grid(t, fs, m, y - scroll, people, cols=4 if W > 500 else 2, ns=ns.get("tiles"))
    if scroll:
        o.append(rows)
        o.append(f'<rect width="{W}" height="{y:.1f}" fill="{t["ground"]}"/>')
        o.append(head)
    else:
        o.append(head)
        o.append(rows)
    o.append(statusbar(t))
    if slab:
        s, _ = nav_slab(t, fs, m, ns.get("slab"))
        o.append(s)
    return "".join(o), tops, y


# ---------------------------------------------------------------- screens
def s_people_e(t, fs, m):
    b, tops, _ = people_page(t, fs, m, "E", ns={"view": 1, "search": 2, "more": 3, "order": 4, "tiles": {0: 5}, "slab": 6})
    return b


def s_people_pinch(t, fs, m):
    b, tops, _ = people_page(t, fs, m, "E", scroll=_anchor_scroll(t, fs, "E"))
    y = tops[ANCHOR]
    m.call(1, W - 20, y + 40)
    m.call(2, 40, y - 12)
    return b + fingers(W * 0.5, y + 60, 46, inward=True) + anchor_line(y, "Ravi top")


# Both layouts are scrolled so Ravi's top sits on ANCHOR_Y: the Expanded row before, the Compact tile after.
def _anchor_scroll(t, fs, mode="C"):
    mm = Marks()
    _, tops, _ = people_page(t, fs, mm, mode)
    return max(0, tops[ANCHOR] - ANCHOR_Y)


def s_people_c(t, fs, m):
    sc = _anchor_scroll(t, fs)
    b, tops, _ = people_page(t, fs, m, "C", scroll=sc, ns={"view": 1, "tiles": {ANCHOR: 2, ("add", 6): 3}, "slab": 5})
    m.call(4, W - 20, tops[ANCHOR] - 8)
    return b + anchor_line(tops[ANCHOR], "Ravi top")


def s_people_cross(t, fs, m):
    """Mid-gesture: the leaving Expanded layer fades while the arriving Compact layer settles around the anchor."""
    sc = _anchor_scroll(t, fs)
    mm = Marks()
    e, tops_e, _ = people_page(t, fs, mm, "E", scroll=_anchor_scroll(t, fs, "E"), slab=False)
    c, tops_c, _ = people_page(t, fs, mm, "C", scroll=sc, slab=False)
    slab, _ = nav_slab(t, fs, m)
    m.call(1, W - 20, tops_e[ANCHOR] + 40)
    m.call(2, 40, tops_e[ANCHOR] + 120)
    return (f'<g opacity="1">{c}</g><g opacity="0.45">{e}</g>' + slab
            + fingers(W * 0.5, tops_e[ANCHOR] + 70, 30, inward=True) + anchor_line(tops_e[ANCHOR], "Ravi top"))


def s_people_view(t, fs, m):
    sc = _anchor_scroll(t, fs)
    b, _, _ = people_page(t, fs, Marks(), "C", scroll=sc)
    return b + view_sheet(t, fs, m, [("Expanded", "Name, count and three photos per person"), ("Compact", "Two people side by side")],
                          1, {"close": 1, 0: 2, 1: 3})


def s_albums_view(t, fs, m):
    b = albums_page(t, fs, Marks(), 3)
    return b + view_sheet(t, fs, m, [("Large", None), ("Medium", None), ("Small", None)], 1, {"close": 1, 0: 2, 1: 3, 2: 4})


def s_people_names(t, fs, m):
    b, tops, _ = people_page(t, fs, m, "C", people=LONG, ns={"tiles": {0: 1, ("add", 1): 2, 3: 3}})
    return b


def s_people_scan(t, fs, m):
    b, _, _ = people_page(t, fs, m, "C", status="Finding people: 1,204 of 8,310 photos", status_kind=0.15, ns={"tiles": {0: 2}})
    m.call(1, W - 20, STATUS + 130)
    return b


def s_people_loading(t, fs, m):
    o = [ground(t)]
    head, y = page_head(t, fs, m, "People", PEOPLE_ICONS, order=PEOPLE_ORDER, status="Loading people", status_kind=0.4)
    o.append(head)
    for k in range(3):
        x = SIDE + (k % 2) * ((CW - 12) / 2 + 12)
        yy = y + (k // 2) * 220
        o.append(f'<rect x="{x:.1f}" y="{yy:.1f}" width="{(CW-12)/2:.1f}" height="{(CW-12)/2:.1f}" rx="10" fill="{t["chip"]}"/>')
    m.call(1, W - 20, y - 10)
    o.append(statusbar(t))
    s, _ = nav_slab(t, fs, m)
    o.append(s)
    return "".join(o)


def s_people_none(t, fs, m):
    o = [ground(t)]
    head, y = page_head(t, fs, m, "People", PEOPLE_ICONS, ns={"view": 2})
    o.append(head)
    e, _ = empty_block(t, fs, y, "No people yet", "Atlas finds faces in your photos on this phone. Nothing leaves it.",
                       [("Find people", "primary")], m, ns=(1,))
    o.append(e)
    o.append(statusbar(t))
    s, _ = nav_slab(t, fs, m)
    o.append(s)
    return "".join(o)


def s_people_one(t, fs, m):
    b, _, _ = people_page(t, fs, m, "C", people=PEOPLE[:1], ns={"tiles": {0: 1}, "view": 2})
    return b


def s_people_search(t, fs, m):
    o = [ground(t), statusbar(t)]
    y = STATUS + 8
    ff = sz(16, fs)
    fh = max(48, ff * 1.3 + 20)
    o.append(g_back(24, y + fh / 2, t["ink"]))
    m.target(0, y + fh / 2 - 24, 48, 48, 3)
    o.append(f'<rect x="52" y="{y}" width="{W-52-SIDE}" height="{fh:.1f}" rx="{fh/2:.1f}" fill="{t["field"]}"/>')
    o.append(text(72, y + fh / 2 + ff * 0.35, "mi", ff, t["ink"], 500))
    o.append(f'<rect x="{72+tw("mi", ff, weight=500)+2:.1f}" y="{y+fh/2-ff*0.6:.1f}" width="1.6" height="{ff*1.2:.1f}" fill="{t["fill"]}"/>')
    o.append(g_close(W - SIDE - 22, y + fh / 2, t["ink2"]))
    m.target(W - SIDE - 46, y + fh / 2 - 24, 48, 48, 4)
    y += fh + 14
    cf = sz(14, fs)
    o.append(text(SIDE, y + cf, "2 people", cf, t["ink2"]))
    y += cf + 14
    res = [p for p in PEOPLE + LONG if p[0] and "mi" in p[0].lower()][:3]
    res = [PEOPLE[0], LONG[3]]
    g, _, _ = compact_grid(t, fs, m, y, res, ns={0: 1})
    o.append(g)
    o.append(keyboard(t))
    m.call(2, W - 20, H - KB_H - 10)
    return "".join(o)


def s_people_land(t, fs, m):
    sc = 0
    b, tops, _ = people_page(t, fs, m, "C", ns={"view": 1, "tiles": {0: 2}})
    return b


def albums_page(t, fs, m, cols, *, ns=None, lift=None, scroll=0):
    ns = ns or {}
    o = [ground(t)]
    head, y = page_head(t, fs, m, "Albums", ("view", "more"), back=True, order="Custom order", ns=ns)
    g, _, tops, lifted = album_grid(t, fs, m, y - scroll, cols, ns=ns.get("tiles"), lift=lift)
    if scroll:
        o += [g, f'<rect width="{W}" height="{y:.1f}" fill="{t["ground"]}"/>', head]
    else:
        o += [head, g]
    o.append(lifted)
    o.append(statusbar(t))
    s, _ = nav_slab(t, fs, m, ns.get("slab"))
    o.append(s)
    albums_page.tops = tops
    return "".join(o)


def _album_scroll(t, fs, cols):
    mm = Marks()
    albums_page(t, fs, mm, 3)
    ref = albums_page.tops[ALBUM_ANCHOR]
    albums_page(t, fs, mm, cols)
    return max(0, albums_page.tops[ALBUM_ANCHOR] - ref)


def s_albums(cols):
    def f(t, fs, m):
        sc = _album_scroll(t, fs, cols) if cols == 2 else 0
        tiles = {ALBUM_ANCHOR: 5} if sc else {ALBUM_ANCHOR: 5, 0: 6}
        b = albums_page(t, fs, m, cols, scroll=sc, ns={"back": 1, "view": 2, "more": 3, "order": 4, "tiles": tiles})
        y = albums_page.tops[ALBUM_ANCHOR]
        return b + anchor_line(y, "Family top")
    return f


def s_albums_drag(t, fs, m):
    b = albums_page(t, fs, m, 3, lift=ALBUM_ANCHOR)
    m.call(1, W * 0.75, albums_page.tops[ALBUM_ANCHOR] + 40)
    m.call(2, SIDE + 50, albums_page.tops[ALBUM_ANCHOR] + 20)
    return b


def s_talkback(t, fs, m):
    sc = _anchor_scroll(t, fs)
    b, tops, _ = people_page(t, fs, m, "C", scroll=0, ns={"view": 1, "search": 2, "more": 3, "order": 4,
                                                          "tiles": {0: 5, 1: 6, 2: 7, 3: 8}, "slab": 9})
    return b


SCREENS = {
    "01-people-expanded": s_people_e, "02-people-pinch-in": s_people_pinch, "03-people-crossfade": s_people_cross,
    "04-people-compact": s_people_c, "05-people-view-sheet": s_people_view, "06-people-long-unnamed": s_people_names,
    "07-people-scan": s_people_scan, "08-people-loading": s_people_loading, "09-people-none": s_people_none,
    "10-people-one": s_people_one, "11-people-search-keyboard": s_people_search, "12-people-landscape": s_people_land,
    "13-albums-large": s_albums(2), "14-albums-medium": s_albums(3), "15-albums-small": s_albums(4),
    "16-albums-view-sheet": s_albums_view, "17-albums-hold-reorder": s_albums_drag, "18-talkback-order": s_talkback,
}
LANDSCAPE = {"12-people-landscape"}


def body_for(key, t, fs):
    m = Marks()
    return SCREENS[key](t, fs, m), m


# ---------------------------------------------------------------- notes
NOTES = {
    "01-people-expanded": ("People, Expanded (default, unchanged)", "Collections → People", [
        (1, "View: the one View icon (ONE_ATLAS §3). It replaces nothing and adds no third icon besides Search; More stays last. Opens the shared View sheet (frame 05)."),
        (2, "Search and (3) More exactly as on main."),
        (4, "Sort stays on the page as the quiet order line (SORT-UI #1797), not in the View sheet."),
        (5, "Expanded is today's row from PeopleHomeScreen.kt: name (Funnel Sans 700 20 sp), count, three real-shape photos. Default for everyone; nothing changes until the person pinches or picks Compact."),
        (6, "Slab as on main."),
    ]),
    "02-people-pinch-in": ("Pinch in on Expanded", "two fingers close over Ravi", [
        (1, "The pinch is claimed only once the span passes touch slop (as the photo grid does). Before that a one-finger scroll or tap keeps working; once claimed, no tile opens and no long-press starts until both fingers lift."),
        (2, "Anchor: the person under the fingers' centre (Ravi). The dashed line is that row's top. The arriving layout keeps the same person's top on this line (frame 04), so the face you aimed at stays where it was."),
        ("·", "Threshold: one snap per gesture, with the photo grid's light haptic tick at the moment it commits. Pinch out on Compact returns to Expanded around the same anchor."),
    ]),
    "03-people-crossfade": ("Mid-gesture crossfade", "fingers still moving", [
        (1, "Both layouts are drawn: the leaving Expanded rows fade out (here at 45 %) while Compact settles under them, both pinned to the anchor line. Never a blank frame, never a spinner (lesson from Pictures pinch #1836)."),
        (2, "Reduced motion (Android 'Remove animations'): no crossfade. The layout swaps at the threshold in one frame, around the same anchor, with the same haptic tick."),
        ("·", "Accessibility: on commit TalkBack announces 'Compact' (or 'Expanded'), the same words as the View sheet."),
    ]),
    "04-people-compact": ("People, Compact", "after the pinch in (frame 02)", [
        (1, "View icon unchanged; the sheet now shows Compact selected."),
        (2, "Ravi: same person, tile top on the same line as their Expanded row top (anchor). Rounded-square real photo, name, count. No circles, no fabricated faces."),
        (3, "Unnamed group: 'Add name' in lapis is its own 48 dp target (opens naming), the cover opens the group."),
        (4, "Two across at S24+ portrait. Gaps 12 dp; names wrap instead of shrinking."),
        (5, "The stop is stored for People only, across restarts. Albums and Pictures keep their own."),
    ]),
    "05-people-view-sheet": ("View sheet, People", "View icon (or the TalkBack action)", [
        (1, "Shared AtlasViewSheet from ONE-2 #1210, the same part Pictures uses. Close or swipe down."),
        (2, "Expanded and (3) Compact: the exact same two stops as the pinch, same transition and anchor (top visible person). Selected = lapis dot and weight; a choice applies at once and closes nothing else."),
        ("·", "This is the accessible non-gesture route r3a asked for: every density reachable without two fingers."),
    ]),
    "06-people-long-unnamed": ("Long and unnamed names", "Compact, edge cases", [
        (1, "A long name wraps to as many lines as it needs; the row grows. Never ellipsised, never smaller text."),
        (2, "'Add name' on each unnamed group, own target."),
        (3, "Tiles in a row align at the cover top; uneven text lengths push the next row down."),
    ]),
    "07-people-scan": ("Active scan", "Find people running", [
        (1, "The status line keeps its place under the order line with the held-sphere arc and a plain count. New people appear in the grid as found; density and anchor are not disturbed."),
        (2, "Pinch and View work during a scan."),
    ]),
    "08-people-loading": ("Loading", "first open after start", [
        (1, "Headline and icons at once; quiet placeholders in the current stop's shape (Compact here), so the layout does not jump when people arrive."),
    ]),
    "09-people-none": ("No people", "nothing found yet", [
        (1, "Shared empty state: one line, one action. Pinch does nothing here (no tiles)."),
        (2, "View icon stays: the chosen stop is kept for when people arrive."),
    ]),
    "10-people-one": ("One person", "library with one person", [
        (1, "Compact with a single tile sits at the left; no stretching to full width."),
        (2, "View unchanged."),
    ]),
    "11-people-search-keyboard": ("Search with keyboard", "Search → type 'mi'", [
        (1, "Results use the current People stop (Compact here) and stay above the keyboard; the list scrolls."),
        (2, "Keyboard (synthetic Gboard-like, 296 dp). Pinch is off while the field has focus: no two-finger gesture under an open keyboard."),
        (3, "Back closes search and returns to the same scroll position, and (4) clear empties the field."),
    ]),
    "12-people-landscape": ("Landscape, Compact", "rotate the phone", [
        (1, "View icon unchanged."),
        (2, "Compact fills the wider window responsively (four across here). The View sheet label stays 'Compact', never 'two across', so it is true at every width (r3a item 2)."),
        ("·", "Expanded in landscape keeps its rows. Rotation keeps the stop and the anchor person."),
    ]),
    "13-albums-large": ("Albums, Large (A2)", "pinch out on Medium", [
        (1, "Back, (2) View, (3) More, (4) order line as on main."),
        (5, "Anchor: Family, the album under the fingers; its top stays on the dashed line through the change from Medium."),
        (6, "Pinned albums keep their pin mark at every size."),
        ("·", "Two across, 16 sp names."),
    ]),
    "14-albums-medium": ("Albums, Medium (A3, default)", "Collections → Albums", [
        (5, "Three across is what main's 96 dp adaptive grid gives on S24+ (source comment: three 96 dp covers on 360 dp after gutters); Medium keeps it, so the default looks unchanged."),
        (6, "Pinned albums first, pin mark on the cover."),
        ("·", "200 %: names wrap between words; one word wider than the tile (Screenshots, Santorini) breaks inside the word as Android text does. Never ellipsised, never smaller."),
        ("·", "Pinch out → Large, pinch in → Small, one step per gesture with the haptic tick."),
    ]),
    "15-albums-small": ("Albums, Small (A4)", "pinch in on Medium", [
        (5, "Four across. Names wrap to two lines at 100 %, all lines at 200 %; the count stays."),
        ("·", "Targets stay ≥ 48 dp: each tile is ~74 dp wide."),
    ]),
    "16-albums-view-sheet": ("View sheet, Albums", "View icon", [
        (1, "Same shared sheet."),
        (2, "Large, (3) Medium, (4) Small = the pinch stops A2/A3/A4. Stored for Albums only."),
    ]),
    "17-albums-hold-reorder": ("Hold to reorder (unchanged)", "long-press Family and drag", [
        (1, "Existing hold-to-reorder keeps working at every size: the held tile lifts and follows one finger. A second finger during a drag does not start a pinch."),
        (2, "The place it leaves shows as a quiet outline. Accessibility actions Move earlier / Move later and Choose cover stay on each tile."),
        ("·", "A pinch never starts a reorder: long-press is ignored while two pointers are down."),
    ]),
    "18-talkback-order": ("TalkBack order", "screen reader on", [
        ("·", "Numbers = focus order: 1 View ('View options'), 2 Search, 3 More, 4 order line, then each person ('Mila Jansen, 1,240 photos'), the unnamed group's 'Add name' after its cover, 9 the slab."),
        ("·", "A custom action 'Make tiles larger / smaller' on the list mirrors the pinch; the View sheet is the visible route."),
    ]),
}

FONT200 = ["01-people-expanded", "04-people-compact", "05-people-view-sheet", "06-people-long-unnamed",
           "14-albums-medium", "16-albums-view-sheet"]


def notes_svg(key, theme, fs, x=NOTE_X, top=0, width=840):
    name, route, notes = NOTES[key]
    o = []
    o.append(text(x, top + 90, f"PINCH-ALL #1643 · {key}", 30, "#0E1030", 700, "Funnel Display"))
    o.append(text(x, top + 136, f"{name} · {theme} · font {int(fs*100)} %", 24, "#5A5F7A"))
    for k, ln in enumerate(wrap(f"Route: {route}", 21, width, weight=600)):
        o.append(text(x, top + 172 + k * 28, ln, 21, "#0E1030", 600))
    o.append(text(x, top + 232, DATE_TAG, 18, "#5A5F7A"))
    y = top + 276
    for n, s in notes:
        o.append(f'<circle cx="{x+16}" cy="{y+12}" r="16" fill="{MAGENTA if n != "·" else "#5A5F7A"}"/>')
        o.append(text(x + 16, y + 19, str(n), 18, "#FFFFFF", 700, anchor="middle"))
        lines = wrap(s, 21, width - 20)
        for k, ln in enumerate(lines):
            o.append(text(x + 46, y + 20 + k * 30, ln, 21, "#0E1030"))
        y += 30 * len(lines) + 24
    if fs > 1:
        for ln in ["200 %: Android 14 non-linear scaling. All text scales and wraps; only slab",
                   "labels cap at 150 % (as Material navigation does). Photos keep their size,",
                   "targets stay ≥ 48 dp, the page scrolls."]:
            o.append(text(x, y + 10, ln, 20, "#5A5F7A"))
            y += 30
    y += 24
    o.append(f'<rect x="{x}" y="{y}" width="40" height="24" fill="{MAGENTA}" opacity="0.30"/>')
    o.append(text(x + 52, y + 18, "hatched: status bar 36 dp / gesture inset 24 dp", 19, "#5A5F7A"))
    o.append(f'<rect x="{x}" y="{y+40}" width="40" height="24" fill="none" stroke="{MAGENTA}" stroke-width="2" stroke-dasharray="6 4"/>')
    o.append(text(x + 52, y + 58, "dashed: touch target at its real dp size (≥ 48 dp)", 19, "#5A5F7A"))
    o.append(f'<path d="M{x} {y+92} L{x+40} {y+92}" stroke="{MAGENTA}" stroke-width="2" stroke-dasharray="6 4"/>')
    o.append(text(x + 52, y + 98, "dashed line: same-ID anchor (top of the person or album under the fingers)", 19, "#5A5F7A"))
    o.append(text(x, top + 2260, "Photos: Lorem Picsum stock (Unsplash licence). Names, counts synthetic.", 18, "#5A5F7A"))
    return "".join(o)


def render_sheet(key, theme="light", fs=1):
    land = key in LANDSCAPE
    set_orient(land)
    t = THEMES[theme]
    body, m = body_for(key, t, fs)
    cid = uid("phone")
    phone = (f'<clipPath id="{cid}"><rect width="{W}" height="{H}"/></clipPath>'
             f'<g transform="scale({SCALE})"><g clip-path="url(#{cid})">{body}{handle(t)}{insets()}{m.svg()}</g></g>')
    if land:
        sw, sh = 2340, 2340
        notes = notes_svg(key, theme, fs, x=60, top=1100, width=2200)
        sep = '<line x1="0" y1="1080" x2="2340" y2="1080" stroke="#D0D3E0" stroke-width="2"/>'
    else:
        sw, sh = SHEET_W, 2340
        notes = notes_svg(key, theme, fs)
        sep = '<line x1="1080" y1="0" x2="1080" y2="2340" stroke="#D0D3E0" stroke-width="2"/>'
    svg = (f'<svg xmlns="http://www.w3.org/2000/svg" width="{sw}" height="{sh}" viewBox="0 0 {sw} {sh}">'
           f'<rect width="{sw}" height="{sh}" fill="#FAFAFC"/>{phone}{sep}{notes}</svg>')
    fn = f"{key}-{theme}{'-font200' if fs > 1 else ''}.svg"
    with open(os.path.join(OUT, fn), "w") as f:
        f.write(svg)
    set_orient(False)
    return fn


if __name__ == "__main__":
    only = sys.argv[2:] if len(sys.argv) > 2 else None
    out = []
    for k in NOTES:
        if only and k not in only:
            continue
        for th in ("light", "dark"):
            out.append(render_sheet(k, th))
            if k in FONT200:
                out.append(render_sheet(k, th, 2))
    print(len(out), "frames")
