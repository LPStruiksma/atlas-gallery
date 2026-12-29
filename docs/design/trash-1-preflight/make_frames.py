#!/usr/bin/env python3
"""TRASH-1 (#1188) Trash screen: pre-build design frames on One Atlas structure + Editorial C look.

Answers design preflight B1-B6 (https://github.com/LPStruiksma/atlas-gallery/issues/1188#issuecomment-7681451013)
at spec rev 3 (https://github.com/LPStruiksma/atlas-gallery/issues/1188#issuecomment-7682242476).
Helpers come from docs/design/org-live/make_frames.py (ORG-LIVE #1788, PR #1917, passed on C).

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
DATE_TAG = "Drawn 2026-12-13 for atlas-gallery #1188 (TRASH-1) · spec rev 3 · pre-build, not an app capture"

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


# ---------------------------------------------------------------- content (synthetic, fixed on every frame)
# (photo, kind, duration). Trash holds what people really delete: a receipt shot, a pocket photo of feet,
# a blurred phone, a burst near-copy, a zoo clip. Video tiles carry the duration badge; photos don't.
FEW = [
    ("Deleted for good in 29 days", [("p431", "photo", None), ("p103", "photo", None), ("p1084", "video", "0:38")]),
    ("Deleted for good in 3 days", [("p160", "photo", None), ("p95", "photo", None)]),
]
UNKNOWN = [
    ("Deleted for good in 29 days", [("p431", "photo", None), ("p103", "photo", None), ("p1084", "video", "0:38")]),
    ("Deletion date unavailable", [("p63", "photo", None), ("p1060", "video", "0:21")]),
]
MANY = [
    ("Deleted for good in 30 days", [("p292", "photo", None), ("p1080", "photo", None), ("p77", "video", "0:12"),
                                     ("p42", "photo", None), ("p225", "photo", None), ("p365", "photo", None),
                                     ("s-steps", "photo", None), ("p63", "photo", None), ("s-sand", "photo", None),
                                     ("p1060", "video", "0:21"), ("p82", "photo", None), ("p106", "photo", None)]),
    ("Deleted for good in 29 days", [("p431", "photo", None), ("p103", "photo", None), ("p1084", "video", "0:38"),
                                     ("s-cliff", "photo", None), ("s-hills", "photo", None), ("s-river", "photo", None),
                                     ("s-valley", "photo", None), ("s-bay", "photo", None)]),
    ("Deleted for good in 3 days", [("p160", "photo", None), ("p95", "photo", None), ("s-coast", "photo", None),
                                    ("s-falls", "photo", None)]),
]
MANY_COUNTS = {"Deleted for good in 30 days": "81 photos and 6 videos", "Deleted for good in 29 days": "102 photos and 4 videos",
               "Deleted for good in 3 days": "21 photos"}
BULK_COUNTS = {"Deleted for good in 30 days": "1.912 photos and 40 videos",
               "Deleted for good in 29 days": "371 photos and 2 videos", "Deleted for good in 3 days": "21 photos"}


def plural(n, one, many):
    return f"{n} {one if n == 1 else many}"


def count_line(items):
    p = sum(1 for _, k, _ in items if k == "photo")
    v = sum(1 for _, k, _ in items if k == "video")
    parts = []
    if p:
        parts.append(plural(p, "photo", "photos"))
    if v:
        parts.append(plural(v, "video", "videos"))
    return " and ".join(parts)


def sections_svg(t, fs, m, groups, y, *, sel=None, selecting=False, counts=None, bottom=H, tb=None):
    """Sections newest first; each: section title (Display 600 18 sp), plain count, justified real-shape rows."""
    o = []
    tfs, cfs = sz(18, fs), sz(13, fs)
    for gi, (title, items) in enumerate(groups):
        if gi:
            y += 22
        lines = wrap(title, tfs, CW, "Funnel Display", 600)
        for k, ln in enumerate(lines):
            o.append(text(SIDE, y + tfs * 0.85 + k * tfs * 1.18, ln, tfs, t["ink"], 600, "Funnel Display"))
        if tb is not None:
            tb.append(("section", title, y))
        y += tfs * 1.18 * len(lines) + 2
        cl = (counts or {}).get(title, count_line(items))
        o.append(text(SIDE, y + cfs * 1.05, cl, cfs, t["ink2"]))
        y += cfs * 1.5 + 10
        r, y2, boxes = justified([(n, PHOTOS[n][1] if k == "photo" else (0.75 if n in ("p1060",) else PHOTOS[n][1]))
                                  for n, k, _ in items], y, target=86 if fs == 1 else 118, bottom=bottom)
        o.append(r)
        kinds = {n: (k, d) for n, k, d in items}
        for (n, x_, y_, w_, h_) in boxes:
            if y_ > bottom:
                continue
            k, d = kinds[n]
            if k == "video":
                o.append(video_badge(x_, y_, w_, h_, d, fs))
            if selecting:
                if sel and n in sel:
                    o.append(sphere(x_ + w_ - 15, y_ + 15, t))
                else:
                    o.append(ring(x_ + w_ - 15, y_ + 15))
            if tb is not None:
                tb.append(("tile", n, k, x_, y_, w_, h_))
        y = y2
    return "".join(o), y


def head(t, fs, m, title, count, y, empty_label=None, notice=None, notice_action=None, n_empty=None, n_notice=None,
         n_head=None, size=52, lead=54):
    """Editorial head: 52/54 sp ink headline, count on its baseline, optional notice and Empty control, 1 dp rule."""
    o = []
    h, y = headline(t, fs, title, count, y=y, m=m, n=n_head, size=size, lead=lead)
    o.append(h)
    if notice:
        nf = sz(15, fs)
        y += 10
        for ln in wrap(notice, nf, CW):
            o.append(text(SIDE, y + nf * 1.05, ln, nf, t["ink"], 500))
            y += nf * 1.42
        if n_notice is not None:
            m.call(n_notice, W - 14, y - nf)
        if notice_action:
            label, kind = notice_action
            bw = min(CW, tw(label, sz(15, fs), weight=600) + 44)
            b, y = button(t, SIDE, y + 10, bw, label, fs, kind=kind, m=m)
            o.append(b)
    if empty_label:
        ef = sz(15, fs)
        bw = min(CW, tw(empty_label, ef, weight=600) + 44)
        y += 14
        b, y = button(t, SIDE, y, bw, empty_label, fs, kind="ghost", m=m, n=n_empty)
        o.append(b)
    y += 16
    o.append(rule_line(t, y))
    return "".join(o), y + 18


def chrome(t, fs, m, *, sel_n=None, more=True, n_back=None, title=None, select_all=False, n_more=None):
    o = [f'<rect x="0" y="{STATUS}" width="{W}" height="48" fill="{t["ground"]}" opacity="0.96"/>']
    if sel_n is not None:
        right = [("text", "Select all", "ink")] if select_all else []
        bar, _ = top_bar(t, m, left="close", title=None, right=right, fs=fs, n_back=n_back)
    else:
        bar, _ = top_bar(t, m, left="back", title=title, right=[("more", n_more)] if more else [], fs=fs, n_back=n_back)
    o.append(bar)
    o.append(statusbar(t))
    return "".join(o)


def page(t, fs, m, groups=FEW, *, count=None, scroll=0, empty_label="auto", notice=None, notice_action=None,
         sel=None, selecting=False, counts=None, n_empty=None, n_back=None, n_notice=None, n_head=None, n_more=None,
         slab=True, tb=None, body=None, title_override=None):
    o = [f'<rect width="{W}" height="{H}" fill="{t["ground"]}"/>']
    n_items = sum(len(i) for _, i in groups)
    count = count if count is not None else plural(n_items, "item", "items")
    if empty_label == "auto":
        empty_label = f"Empty Trash, {count}" if groups else None
    y = STATUS + 48 + 6 - scroll
    if selecting:
        hd, y = head(t, fs, m, title_override or f"{len(sel or [])} selected", None, y, None, notice, notice_action,
                     n_head=n_head, size=32, lead=36)
    else:
        hd, y = head(t, fs, m, "Trash", count if groups or count else None, y, empty_label, notice, notice_action,
                     n_empty, n_notice, n_head)
    o.append(hd)
    if body is not None:
        b, y = body(y)
        o.append(b)
    else:
        s, y = sections_svg(t, fs, m, groups, y, sel=sel, selecting=selecting, counts=counts, tb=tb)
        o.append(s)
    slab_top = H
    if slab and not selecting:
        s, slab_top = nav_slab(t, fs, m)
        o.append(s)
    return o, slab_top


def trash_select_bar(t, fs, m, n_label, n_restore=None, n_delete=None):
    """Trash selection bar in the slab's place: two named text actions (ONE_ATLAS Trash set: Restore, Delete forever)."""
    f = sz(15, fs)
    bh = max(48, f * 1.3 + 22)
    rl, dl = "Restore", f"Delete forever, {n_label}"
    rw, dw = tw(rl, f, weight=600) + 44, tw(dl, f, weight=600) + 44
    stacked = rw + dw + 10 > CW
    tot = (bh * 2 + 10 if stacked else bh) + 28
    top = H - NAV - tot
    o = [f'<rect x="0" y="{top}" width="{W}" height="{H-top}" fill="{t["ground"]}"/>',
         f'<rect x="0" y="{top}" width="{W}" height="1" fill="{t["rule"]}"/>']
    y = top + 14
    if stacked:
        b, y2 = button(t, SIDE, y, CW, rl, fs, "primary", m, n_restore)
        o.append(b)
        b, _ = button(t, SIDE, y2 + 10, CW, dl, fs, "ghost", m, n_delete)
        o.append(b)
    else:
        rw = CW - dw - 10
        b, _ = button(t, SIDE, y, rw, rl, fs, "primary", m, n_restore)
        o.append(b)
        b, _ = button(t, SIDE + rw + 10, y, dw, dl, fs, "ghost", m, n_delete)
        o.append(b)
    return "".join(o), top


def consent_placeholder(t, fs, m, title, body_line, ok, n=None):
    """Android-owned consent dialog: a placeholder, labelled as such on the frame (magenta)."""
    o = [scrim(t)]
    f = sz(15, fs)
    bw = W - 48
    tl = wrap(title, sz(20, fs), bw - 48)
    bl = wrap(body_line, f, bw - 48) if body_line else []
    hgt = 28 + len(tl) * sz(20, fs) * 1.3 + 12 + len(bl) * f * 1.45 + 24 + 48 + 18
    x, y = 24, (H - hgt) / 2
    o.append(f'<rect x="{x}" y="{y:.2f}" width="{bw}" height="{hgt:.2f}" rx="28" fill="#ECEEF4" stroke="{MAGENTA}" '
             f'stroke-width="1.4" stroke-dasharray="5 3"/>')
    yy = y + 28
    for ln in tl:
        o.append(text(x + 24, yy + sz(20, fs) * 0.9, ln, sz(20, fs), "#1B1C22", 500, "Roboto, Arial"))
        yy += sz(20, fs) * 1.3
    yy += 12
    for ln in bl:
        o.append(text(x + 24, yy + f, ln, f, "#45464F", 400, "Roboto, Arial"))
        yy += f * 1.45
    yy += 24
    o.append(text(x + bw - 24, yy + 30, ok, f, "#3F51B5", 600, "Roboto, Arial", anchor="end"))
    o.append(text(x + bw - 24 - tw(ok, f, weight=600) - 36, yy + 30, "Cancel", f, "#3F51B5", 600, "Roboto, Arial", anchor="end"))
    m.target(x + bw - 24 - tw(ok, f, weight=600) - 36 - tw("Cancel", f, weight=600) - 12, yy + 6,
             tw("Cancel", f, weight=600) + 24, 48, None)
    m.target(x + bw - 24 - tw(ok, f, weight=600) - 12, yy + 6, tw(ok, f, weight=600) + 24, 48, None)
    lab = "ANDROID SYSTEM DIALOG · PLACEHOLDER"
    o.append(f'<rect x="{x}" y="{y-26:.2f}" width="{tw(lab, 10, weight=700)+20:.2f}" height="20" rx="4" fill="{MAGENTA}"/>')
    o.append(text(x + 10, y - 12, lab, 10, "#FFFFFF", 700))
    if n is not None:
        m.call(n, x + bw - 4, y + 4)
    return "".join(o)


# ---------------------------------------------------------------- screens
def s_entry(t, fs, m):
    """Collections landing, scrolled to the 'Look after your library' band; Trash row pressed."""
    o = [f'<rect width="{W}" height="{H}" fill="{t["ground"]}"/>']
    nf, cf = sz(18, fs), sz(13, fs)
    y = STATUS + 48 + 6 - (372 if fs == 1 else 610)
    h, y = headline(t, fs, "Collections", None, y=y)
    o.append(h)
    y += 14
    o.append(rule_line(t, y))
    y += 22

    def row(name, count, strip, y, lit=False, glyph=None, n=None):
        rh_top = y
        if lit:
            o.append(f'<rect x="0" y="{y-12:.2f}" width="{W}" height="{nf*1.2+cf*1.5+(80 if strip else 0)+24:.2f}" '
                     f'fill="{t["chip"]}"/>')
        o.append(text(SIDE, y + nf * 0.85, name, nf, t["ink"], 600, "Funnel Display"))
        o.append(g_chev(W - SIDE - 4, y + nf * 0.55, t["ink2"]))
        y += nf * 1.2
        if glyph:
            o.append(glyph(SIDE + 6, y + cf * 0.6, t["ink2"]))
            o.append(text(SIDE + 18, y + cf * 1.05, count, cf, t["ink2"]))
        else:
            o.append(text(SIDE, y + cf * 1.05, count, cf, t["ink2"]))
        y += cf * 1.5 + 8
        if strip:
            x = SIDE
            for k, (ph, kind, d) in enumerate(strip):
                a = PHOTOS[ph][1]
                w_ = 72 * a
                if x + w_ > W - SIDE:
                    w_ = W - SIDE - x
                o.append(photo(ph, x, y, w_, 72, r=4))
                if kind == "video":
                    o.append(video_badge(x, y, w_, 72, d, fs))
                x += w_ + 2
                if x >= W - SIDE - 4:
                    break
            y += 80
        m.target(0, rh_top - 12, W, y - rh_top + 12, n)
        return y + 16

    y = row("Albums", "14 albums", [("santorini", "photo", None), ("garda", "photo", None), ("bo", "photo", None)], y)
    y = row("People and pets", "23 people and 2 pets", [("mila-sun", "photo", None), ("daan-lake", "photo", None),
                                                         ("bo", "photo", None)], y)
    y = row("Places", "38 places", [("s-fjord", "photo", None), ("santorini", "photo", None), ("s-coast", "photo", None)], y)
    y += 6
    o.append(rule_line(t, y))
    y += 18
    bf = sz(15, fs)
    o.append(text(SIDE, y + bf, "Look after your library", bf, t["ink2"], 600))
    y += bf + 22
    y = row("Clean up", "41 suggestions", [("s-sand", "photo", None), ("s-steps", "photo", None), ("p82", "photo", None)], y)
    y = row("Trash", "5 items", [("p431", "photo", None), ("p103", "photo", None), ("p1084", "video", "0:38"),
                                 ("p160", "photo", None)], y, lit=True, n=1)
    y = row("Hidden", "2 albums and 1 person", None, y, glyph=g_lock, n=2)
    s, slab_top = nav_slab(t, fs, m, n=3)
    o.append(s)
    o.append(f'<rect x="0" y="0" width="{W}" height="{STATUS+48}" fill="{t["ground"]}"/>')
    o.append(f'<rect x="0" y="{STATUS+47}" width="{W}" height="1" fill="{t["rule"]}"/>')
    o.append(text(SIDE, STATUS + 24 + sz(18, fs) * 0.35, "Collections", sz(18, fs), t["ink"], 700, "Funnel Display"))
    o.append(g_gear(W - 28, STATUS + 24, t["ink"]))
    m.target(W - 52, STATUS, 48, 48, 4)
    o.append(statusbar(t))
    return "".join(o)


def s_loading(t, fs, m):
    def body(y):
        b, y = empty_block(t, fs, y, "Loading Trash", None, [], m, sphere=0.45)
        return b, y
    o, _ = page(t, fs, m, [], count="", empty_label=None, body=body, n_head=1)
    o.append(chrome(t, fs, m, more=False, n_back=2))
    return "".join(o)


def s_empty(t, fs, m):
    def body(y):
        o = []
        cy = y + 150
        o.append(f'<path d="M{W/2-46} {cy+30} Q{W/2-40} {cy+4} {W/2-18} {cy+6} L{W/2+18} {cy+6} Q{W/2+40} {cy+4} '
                 f'{W/2+46} {cy+30}" fill="none" stroke="{t["ink2"]}" stroke-width="2.4" stroke-linecap="round"/>')
        o.append(sphere(W / 2, cy - 12, t, r=16))
        f = sz(22, fs)
        o.append(text(W / 2, cy + 74, "Trash is empty.", f, t["ink"], 600, "Funnel Display", anchor="middle"))
        m.call(1, min(W - 12, W / 2 + tw('Trash is empty.', f, 'Funnel Display', 600) / 2 + 14), cy + 50)
        return "".join(o), cy + 100
    o, _ = page(t, fs, m, [], count="", empty_label=None, body=body)
    o.append(chrome(t, fs, m, more=False))
    return "".join(o)


def s_limited(t, fs, m):
    g = [("Deleted for good in 29 days", [("p431", "photo", None), ("p103", "photo", None), ("p1084", "video", "0:38")])]
    o, _ = page(t, fs, m, g, notice="Showing Trash only for the photos and videos you allowed Atlas to see.",
                notice_action=("Choose more photos", "primary"), n_notice=1, n_empty=2)
    o.append(chrome(t, fs, m))
    return "".join(o)


def s_error(t, fs, m):
    def body(y):
        return empty_block(t, fs, y, "Couldn't read Trash",
                           "Android's media store didn't answer within 10 seconds.", [("Retry", "primary")], m, ns=(1,))
    o, _ = page(t, fs, m, [], count="", empty_label=None, body=body)
    o.append(chrome(t, fs, m, more=False, n_back=2))
    return "".join(o)


def s_few(t, fs, m):
    o, _ = page(t, fs, m, FEW, n_empty=1, n_head=3, n_more=4)
    o.append(chrome(t, fs, m, n_more=4))
    return "".join(o)


def s_many(t, fs, m):
    o, _ = page(t, fs, m, MANY, count="214 items", counts=MANY_COUNTS, scroll=0, n_empty=1)
    o.append(chrome(t, fs, m))
    return "".join(o)


def s_unknown(t, fs, m):
    o, _ = page(t, fs, m, UNKNOWN, n_empty=None)
    o.append(chrome(t, fs, m))
    m.call(1, W - 14, 470 if fs == 1 else 600)
    return "".join(o)


def s_select(t, fs, m):
    sel = {"p431", "p160"}
    o, _ = page(t, fs, m, FEW, sel=sel, selecting=True, n_head=2)
    b, _ = trash_select_bar(t, fs, m, "2", n_restore=3, n_delete=4)
    o.append(b)
    o.append(chrome(t, fs, m, sel_n=2, n_back=1, select_all=True))
    return "".join(o)


def s_bulk(t, fs, m):
    sel = {n for _, items in MANY for n, _, _ in items}
    o, _ = page(t, fs, m, MANY, sel=sel, selecting=True, counts=BULK_COUNTS, title_override="2.346 selected", n_head=1)
    b, _ = trash_select_bar(t, fs, m, "2.346", n_delete=2)
    o.append(b)
    o.append(chrome(t, fs, m, sel_n=2346, select_all=False))
    return "".join(o)


def s_continue(t, fs, m):
    g = [("Deleted for good in 29 days", [("p431", "photo", None), ("p103", "photo", None), ("p1084", "video", "0:38"),
                                          ("s-cliff", "photo", None), ("s-hills", "photo", None), ("s-river", "photo", None)]),
         ("Deleted for good in 3 days", [("p160", "photo", None), ("p95", "photo", None), ("s-coast", "photo", None)])]
    o, _ = page(t, fs, m, g, count="346 items", counts={"Deleted for good in 29 days": "321 photos and 4 videos",
                                                         "Deleted for good in 3 days": "21 photos"},
                notice="2.000 deleted for good. 346 of your selection are still in Trash.",
                notice_action=("Delete forever, 346", "ghost"), empty_label=None, n_notice=1)
    o.append(chrome(t, fs, m))
    m.call(2, SIDE + 200, 268)
    return "".join(o)


def s_consent(t, fs, m):
    o, _ = page(t, fs, m, FEW)
    o.append(chrome(t, fs, m))
    o.append(consent_placeholder(t, fs, m, "Allow Atlas to permanently delete these 5 items?",
                                 "", "Allow", n=1))
    return "".join(o)


def s_cancelled(t, fs, m):
    o, slab_top = page(t, fs, m, FEW)
    sb, _ = snackbar(t, fs, "Cancelled. Everything is still in Trash.", None, m, slab_top, n=1)
    o.append(sb)
    o.append(chrome(t, fs, m))
    return "".join(o)


def s_partial(t, fs, m):
    g = [("Deleted for good in 3 days", [("p160", "photo", None), ("p95", "photo", None)])]
    o, _ = page(t, fs, m, g, notice="3 restored. 2 are still in Trash: Android stopped the request (provider error 'unable to update row').",
                notice_action=("Restore again, 2 items", "primary"), n_notice=1)
    o.append(chrome(t, fs, m))
    return "".join(o)


def s_restored(t, fs, m):
    g = [("Deleted for good in 3 days", [("p160", "photo", None), ("p95", "photo", None)])]
    o, slab_top = page(t, fs, m, g)
    sb, _ = snackbar(t, fs, "3 restored to Camera.", None, m, slab_top, n=1)
    o.append(sb)
    o.append(chrome(t, fs, m))
    return "".join(o)


def s_preview(t, fs, m, kind="photo"):
    ph = "garda" if kind == "photo" else "p1060"
    o = [f'<rect width="{W}" height="{H}" fill="#000000"/>']
    a = PHOTOS[ph][1]
    py = STATUS + 48
    ph_h = W / a
    o.append(photo(ph, 0, py, W, ph_h, r=0))
    if kind == "video":
        cy = py + ph_h / 2
        o.append(f'<circle cx="{W/2}" cy="{cy}" r="28" fill="#000" opacity="0.45"/>' + g_play(W / 2 + 2, cy, "#FFFFFF", 2.2))
        m.target(W / 2 - 28, cy - 28, 56, 56, 4)
        sy = py + ph_h - 22
        o.append(f'<rect x="{SIDE}" y="{sy}" width="{CW}" height="3" rx="1.5" fill="#FFFFFF" opacity="0.35"/>'
                 f'<rect x="{SIDE}" y="{sy}" width="{CW*0.19:.2f}" height="3" rx="1.5" fill="#FFFFFF"/>'
                 f'<circle cx="{SIDE+CW*0.19:.2f}" cy="{sy+1.5}" r="6" fill="#FFFFFF"/>')
        o.append(text(SIDE, sy - 8, "0:04", 12, "#FFFFFF", 600))
        o.append(text(W - SIDE, sy - 8, "0:21", 12, "#FFFFFF", 600, anchor="end"))
    top = py + ph_h + 16
    o.append(f'<path d="M0 {top+22} Q0 {top} 22 {top} L{W-22} {top} Q{W} {top} {W} {top+22} L{W} {H} L0 {H} Z" '
             f'fill="{t["ground"]}"/>')
    y = top + 28
    df = sz(12.5, fs)
    date = "Sunday 9 August 2026, 19:14" if kind == "photo" else "Saturday 12 December 2026, 10:02"
    o.append(text(SIDE, y + df, date, df, t["text"], 600))
    y += df + 12
    hf = sz(32, fs)
    place = "Lake Garda" if kind == "photo" else "Utrecht"
    for ln in wrap(place, hf, CW, "Funnel Display", 700):
        o.append(text(SIDE, y + hf * 0.85, ln, hf, t["ink"], 700, "Funnel Display", extra=f'letter-spacing="{-0.03*hf:.2f}"'))
        y += hf * 1.1
    lf = sz(15, fs)
    exp = "Deleted for good in 29 days" if kind == "photo" else "Deleted for good in 30 days"
    m.call(1, W - 14, y + 4)
    for ln in wrap(exp, lf, CW):
        o.append(text(SIDE, y + lf + 4, ln, lf, t["ink2"], 500))
        y += lf * 1.4
    y += 22
    rl, dl = "Restore", "Delete forever"
    f = sz(15, fs)
    rw, dw = tw(rl, f, weight=600) + 44, tw(dl, f, weight=600) + 44
    if rw + dw + 10 > CW:
        b, y2 = button(t, SIDE, y, CW, rl, fs, "primary", m, 2)
        o.append(b)
        b, _ = button(t, SIDE, y2 + 10, CW, dl, fs, "ghost", m, 3)
        o.append(b)
    else:
        rw = CW - dw - 10
        b, _ = button(t, SIDE, y, rw, rl, fs, "primary", m, 2)
        o.append(b)
        b, _ = button(t, SIDE + rw + 10, y, dw, dl, fs, "ghost", m, 3)
        o.append(b)
    o.append(f'<rect x="0" y="0" width="{W}" height="{STATUS+48}" fill="#000000"/>')
    o.append(g_back(24, STATUS + 24, "#FFFFFF"))
    m.target(0, STATUS, 48, 48, 5)
    o.append(text(22, 24, "18:42", 14, "#FFFFFF", 600))
    o.append(f'<rect x="{W-44}" y="13" width="20" height="10" rx="2.5" fill="none" stroke="#FFFFFF" stroke-width="1.2"/>'
             f'<rect x="{W-42}" y="15" width="13" height="6" rx="1.2" fill="#FFFFFF"/>')
    return "".join(o)


def s_talkback(t, fs, m):
    tb = []
    o, slab_top = page(t, fs, Marks(), FEW, tb=tb)
    o.append(chrome(t, fs, Marks()))
    m.call(1, 24, STATUS + 10)
    m.call(2, 150, STATUS + 80)
    m.call(3, 250, STATUS + 150)
    k = 4
    for item in tb:
        if item[0] == "section":
            m.call(k, W - 30, item[2] + 8)
        else:
            _, n, kind, x_, y_, w_, h_ = item
            m.call(k, x_ + w_ / 2, y_ + h_ / 2)
        k += 1
    m.call(k, 120, slab_top + 8)
    return "".join(o)


SCREENS = {
    "01-entry": s_entry, "02-loading": s_loading, "03-empty": s_empty, "04-limited": s_limited, "05-error": s_error,
    "06-few": s_few, "07-many": s_many, "08-preview-photo": lambda t, fs, m: s_preview(t, fs, m, "photo"),
    "09-preview-video": lambda t, fs, m: s_preview(t, fs, m, "video"), "10-selected": s_select,
    "11-bulk-scope": s_bulk, "12-consent": s_consent, "13-cancelled": s_cancelled, "14-continue": s_continue,
    "15-partial": s_partial, "16-restored": s_restored, "17-unknown-expiry": s_unknown, "18-talkback": s_talkback,
}


def body_for(key, t, fs):
    m = Marks()
    return SCREENS[key](t, fs, m), m


# ---------------------------------------------------------------- notes
NOTES = {
    "01-entry": ("Entry: Collections → Trash", "Collections (slab) → scroll to 'Look after your library' → Trash", [
        (1, "Trash is a place, so it is a row on the Collections page, never a menu item (ONE_ATLAS: menus hold actions only). Row = name, plain count, strip of its newest items at real shape (Editorial §6). Pressed state shown."),
        (2, "Hidden sits beside it in the same band. No photos in the Hidden row (lock mark only)."),
        (3, "Slab visible, Collections lit: Trash belongs to Collections, and its page keeps the slab lit the same way."),
        (4, "Settings gear in the Collections header (ONE_ATLAS §5)."),
        ("·", "Today: CollectionsLanding.kt already renders a Hidden row after the sections, so TRASH-1 adds Trash as the next row there (API 30+ only; API 29 shows no row). When ONE-5 #1219 lands, the same row moves into its 'Look after your library' band unchanged. No interim menu entry, so nothing moves out of a menu later (answers B2)."),
    ]),
    "02-loading": ("Loading", "open Trash", [
        (1, "Headline at once; no count and no Empty control until the query returns, so nothing claims 'empty' while loading."),
        (2, "Back returns to Collections. The held-sphere arc is the shared loading mark (Quiet Frame)."),
    ]),
    "03-empty": ("Confirmed empty", "query returned zero rows with full access", [
        (1, "Shared empty state (AtlasEmptyState: the held sphere) and only 'Trash is empty.' No explainer line, no Empty control, no count."),
        ("·", "Shown only when visibility is complete. With limited access the limited frame (04) shows instead, even at zero rows."),
    ]),
    "04-limited": ("Limited access", "Android 14+ 'Allow limited access'", [
        (1, "Plain disclosure, a state and not a tagline: Atlas sees Trash only for the items the person allowed. 'Choose more photos' opens Android's own picker; it is the one lapis action."),
        (2, "Empty names the visible count ('3 items') and acts only on those 3 frozen rows; it never implies items outside the grant are removed."),
    ]),
    "05-error": ("Query or read error", "MediaStore query fails or times out", [
        (1, "Title says what failed; the sentence is the real reason from the exception (here a timeout); Retry reloads. Full raw error goes to Help and diagnostics. Back stays."),
    ]),
    "06-few": ("Few items", "Trash with 5 items", [
        (1, "'Empty Trash, 5 items' names the exact visible count on its own control. Tap freezes those 5 URIs and goes straight to Android consent: no Atlas dialog (ONE_ATLAS §3, answers B4). Ink outline, not lapis: it is destructive, not the primary. Kept in the head, out of the thumb zone, on purpose."),
        (3, "Editorial head: 'Trash' Funnel Display 700 52/54 sp in ink, count on its baseline in Display 500 22 sp ink-secondary, 1 dp rule closes the block (answers B1)."),
        (4, "More holds the one action 'Select' (long-press works too)."),
        ("·", "Sections newest first, titled by real DATE_EXPIRES: 'Deleted for good in N days' (brief copy). Expiry is per section, not under every tile. Tiles: justified real shapes, 2 dp gaps, 4 dp radius; videos carry a play mark and duration, photos none. No hero: a Trash page has nothing to celebrate."),
    ]),
    "07-many": ("Many items", "214 items, lazy grid", [
        (1, "Empty names the full visible total. Scrolling never selects or deletes anything. Section counts are real totals; only the first rows are drawn."),
    ]),
    "08-preview-photo": ("Photo preview", "tap a photo tile", [
        (1, "Editorial viewer: photo on black, details sheet in paper below: date in brand-text 12.5 sp, place as 32 sp headline, then the expiry line in plain words."),
        (2, "Restore: the one lapis action. Acts on this item only, through createTrashRequest(false) consent."),
        (3, "Delete forever: ink outline, opens Android's delete consent for this one URI."),
        (5, "Back returns to the Trash page at the same scroll position."),
    ]),
    "09-preview-video": ("Video preview", "tap a video tile", [
        (1, "Same sheet as the photo preview; expiry line from that item's own DATE_EXPIRES."),
        (2, "Restore (lapis) and (3) Delete forever act on this item only."),
        (4, "Play target 56 dp; scrubber with elapsed and total time."),
        (5, "Back returns to Trash."),
    ]),
    "10-selected": ("Selection", "long-press a tile, or More → Select", [
        (1, "Select is an abandonable task: a cross, not a Back arrow. System Back also clears the selection first."),
        (2, "Head becomes '2 selected' at the Editorial sub-screen size (Display 700 32/36 sp, ink), so the count never wraps at 200 %; Select all on the right."),
        (3, "Restore: lapis, the one primary, in the thumb zone."),
        (4, "'Delete forever, 2' names count and consequence on the control, then goes straight to Android consent (B4). 'Delete' alone stays the move-to-Trash word elsewhere (B5)."),
        ("·", "Held sphere with a 2 dp white halo marks each chosen tile; no tick (B3). Unchosen tiles show a white ring. The bar takes the slab's place while selecting."),
    ]),
    "11-bulk-scope": ("Explicit bulk scope", "Select all on 2.346 items", [
        (1, "Count is exact and frozen at the tap of an action; rows arriving later are not added."),
        (2, "'Delete forever, 2.346': Android takes at most 2.000 URIs per request, so this sends 2.000 first; the rest waits for an explicit second tap (frame 14). Never silently dropped."),
    ]),
    "12-consent": ("Android consent", "Empty Trash, 5 items → createDeleteRequest", [
        (1, "Android's own dialog. The magenta label marks this as a placeholder: Android owns the wording, the result and dismissal. Atlas adds nothing on top and claims success only from the result code, then requeries."),
    ]),
    "13-cancelled": ("Consent cancelled", "Cancel in the Android dialog", [
        (1, "One shared snackbar: 'Cancelled. Everything is still in Trash.' Page is requeried; nothing else changes."),
    ]),
    "14-continue": ("Explicit continuation", "first 2.000 approved and confirmed by requery", [
        (1, "What happened and what is left, in numbers from the requery. No automatic second request."),
        (2, "'Delete forever, 346' re-validates the frozen remainder and asks Android again. Leaving the page keeps the 346 in Trash."),
    ]),
    "15-partial": ("Partial result", "provider stops part way", [
        (1, "Truthful split from the requery: 3 restored, 2 still here, and the real provider reason. Further batches stop. 'Restore again, 2 items' retries only those two."),
    ]),
    "16-restored": ("Restored", "Restore approved", [
        (1, "Snackbar names where the items went back (their original folder, here Camera). Pictures and Collections refresh from the provider."),
    ]),
    "17-unknown-expiry": ("Unknown expiry", "DATE_EXPIRES null for some rows", [
        (1, "Rows without an expiry form their own section 'Deletion date unavailable' (brief copy). Unknown is never shown as 0 days or as a promise."),
    ]),
    "18-talkback": ("TalkBack order", "screen reader on", [
        ("·", "Numbers = focus order: 1 Back, 2 'Trash, heading, 5 items', 3 'Empty Trash, 5 items, button', 4 section heading 'Deleted for good in 29 days, 2 photos and 1 video', then each tile ('Photo, deleted 12 December', 'Video, 38 seconds'), next section, then the slab."),
        ("·", "In selection each tile reads 'selected' or 'not selected'; count changes are announced ('2 selected'). No gesture-only actions; every target ≥ 48 dp."),
    ]),
}

FONT200 = ["01-entry", "03-empty", "04-limited", "05-error", "06-few", "08-preview-photo", "10-selected", "14-continue",
           "15-partial", "13-cancelled"]


def notes_svg(key, theme, fs):
    name, route, notes = NOTES[key]
    o = []
    x = NOTE_X
    o.append(text(x, 90, f"TRASH-1 #1188 · {key}", 30, "#0E1030", 700, "Funnel Display"))
    o.append(text(x, 136, f"{name} · {theme} · font {int(fs*100)} %", 24, "#5A5F7A"))
    for k, ln in enumerate(wrap(f"Route: {route}", 21, 840, weight=600)):
        o.append(text(x, 172 + k * 28, ln, 21, "#0E1030", 600))
    o.append(text(x, 232, DATE_TAG, 18, "#5A5F7A"))
    y = 276
    for n, s in notes:
        o.append(f'<circle cx="{x+16}" cy="{y+12}" r="16" fill="{MAGENTA if n != "·" else "#5A5F7A"}"/>')
        o.append(text(x + 16, y + 19, str(n), 18, "#FFFFFF", 700, anchor="middle"))
        lines = wrap(s, 21, 820)
        for k, ln in enumerate(lines):
            o.append(text(x + 46, y + 20 + k * 30, ln, 21, "#0E1030"))
        y += 30 * len(lines) + 24
    if fs > 1:
        for ln in ["200 %: Android 14 non-linear scaling (52 sp headline → ~73 sp, 15 sp → ~30 sp).",
                   "All text scales; only the slab labels and video durations cap at 150 % (as",
                   "Material navigation does). Text wraps, buttons stack full width, photos keep",
                   "their size, targets stay ≥ 48 dp, the page scrolls."]:
            o.append(text(x, y + 10, ln, 20, "#5A5F7A"))
            y += 30
    y += 24
    o.append(f'<rect x="{x}" y="{y}" width="40" height="24" fill="{MAGENTA}" opacity="0.30"/>')
    o.append(text(x + 52, y + 18, "hatched: status bar 36 dp / gesture inset 24 dp (from WindowInsets)", 19, "#5A5F7A"))
    o.append(f'<rect x="{x}" y="{y+40}" width="40" height="24" fill="none" stroke="{MAGENTA}" stroke-width="2" stroke-dasharray="6 4"/>')
    o.append(text(x + 52, y + 58, "dashed: touch target, drawn at its real dp size (≥ 48 dp)", 19, "#5A5F7A"))
    o.append(text(x, 2232, "Photos: Lorem Picsum stock (Unsplash licence): everyday shots people really", 18, "#5A5F7A"))
    o.append(text(x, 2260, "delete (receipt, pocket shot, blurred phone, zoo clip). The same items keep the", 18, "#5A5F7A"))
    o.append(text(x, 2288, "same section and type on every frame. Counts and dates are synthetic.", 18, "#5A5F7A"))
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
    fn = f"{key}-{theme}{'-font200' if fs > 1 else ''}.svg"
    with open(os.path.join(OUT, fn), "w") as f:
        f.write(svg)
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
