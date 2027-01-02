#!/usr/bin/env python3
"""SAME-SPOT (#1774) pre-build design frames.

Annotated S24+ frames (1080 x 2340 px = 360 x 780 dp at 3x) drawn as SVG, in the
same way as docs/design/world-start-1777. The phone is drawn in dp inside
scale(3); notes sit in a column on the right. Magenta marks are annotation only.

Photos: licence-clean Lorem Picsum (Unsplash licence). The "earlier visits" are
crops and colour grades of the same stock photo standing in for other days at
the same spot (stock has no one place photographed over several years).

Run: python3 make_frames.py OUTDIR   then   node render.js OUTDIR FONTDIR
"""
import html, os, sys

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = sys.argv[1] if len(sys.argv) > 1 else os.path.join(HERE, "frames")
os.makedirs(OUT, exist_ok=True)
PH = os.path.relpath(os.path.join(HERE, "photos"), OUT)

W, H = 360, 780
SCALE = 3
STATUS, NAV = 36, 24
NOTE_X = 1080 + 60
SHEET_W = 1080 + 60 + 900
MAGENTA = "#E0218A"
DETAILS_FRACTION = 0.42      # live VIEWER_DETAILS_PANEL_FRACTION

THEMES = {
    "light": dict(ground="#FBFBF8", rule="#E3E4EC", ink="#0E1030", ink2="#5A5F7A",
                  text="#2639C9", fill="#2639C9"),
    "dark": dict(ground="#000000", rule="#24263A", ink="#F2F3F8", ink2="#9AA0B8",
                 text="#8C9BFF", fill="#3448E0"),
}
VIEWER = dict(slab="#3448E0", ink2="#9AA0B8", soft="#DCE1FF")

# Synthetic sample data. Photo aspect: all stock here is 3:2.
SPOTS = {
    "oia": dict(now="oia-now", date="Saturday 5 December 2026, 18:42",
                date_nl="zaterdag 5 december 2026 om 18:42",
                visits=[("oia-2019", "2019", "14 August", "14 augustus"),
                        ("oia-2022", "2022", "3 May", "3 mei"),
                        ("oia-2024", "2024", "29 September", "29 september")]),
    "fjord": dict(now="fjord-now", date="Sunday 9 August 2026, 11:05",
                  date_nl="zondag 9 augustus 2026 om 11:05",
                  visits=[("fjord-2021", "2021", "17 July", "17 juli"),
                          ("fjord-2023", "2023", "2 June", "2 juni")]),
    "castle": dict(now="castle-now", date="Friday 21 August 2026, 16:20",
                   date_nl="vrijdag 21 augustus 2026 om 16:20", visits=[]),
}
STRIP = ["strip-10", "strip-28", "strip-29", "oia-now", "strip-57", "strip-103", "strip-116"]


# ---------------------------------------------------------------- helpers
def esc(s):
    return html.escape(s, quote=True)


def sz(s, fs):
    """Android 14+ non-linear font scaling, approximated (as in world-start-1777)."""
    if fs == 1:
        return s
    k = min(1.0, max(0.0, (s - 14) / 16))
    return s * (fs - (fs - 1) * 0.6 * k)


def text(x, y, s, size, fill, weight=400, family="Funnel Sans", anchor="start", extra=""):
    return (f'<text x="{x:.2f}" y="{y:.2f}" font-family="{family}, sans-serif" font-size="{size:.2f}" '
            f'font-weight="{weight}" fill="{fill}" text-anchor="{anchor}" {extra}>{esc(s)}</text>')


def tw(s, size, family="Funnel Sans", weight=400):
    k = 0.52 if family == "Funnel Sans" else 0.50
    if weight >= 600:
        k += 0.03
    return len(s) * size * k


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


def photo(name, x, y, w, h, r=0, anchor="xMidYMid"):
    img = (f'<image href="{PH}/{name}.jpg" x="{x:.2f}" y="{y:.2f}" width="{w:.2f}" height="{h:.2f}" '
           f'preserveAspectRatio="{anchor} slice"/>')
    cid = uid("c")
    return (f'<clipPath id="{cid}"><rect x="{x:.2f}" y="{y:.2f}" width="{w:.2f}" height="{h:.2f}" rx="{r}"/></clipPath>'
            f'<g clip-path="url(#{cid})">{img}</g>')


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
            x = min(max(x, 10), W - 10); y = min(max(y, 10), H - 10)
            o.append(f'<circle cx="{x:.2f}" cy="{y:.2f}" r="8" fill="{MAGENTA}" stroke="#FFFFFF" stroke-width="1.2"/>')
            o.append(text(x, y + 3.6, str(n), 10, "#FFFFFF", 700, anchor="middle"))
        return "".join(o)


def statusbar(fill):
    o = [text(22, 24, "18:42", 14, fill, 600)]
    x = W - 22
    o.append(f'<rect x="{x-22:.1f}" y="13" width="20" height="10" rx="2.5" fill="none" stroke="{fill}" stroke-width="1.2"/>')
    o.append(f'<rect x="{x-20:.1f}" y="15" width="13" height="6" rx="1.2" fill="{fill}"/>')
    o.append(f'<path d="M{x-44} 23 L{x-30} 23 L{x-30} 11 Z" fill="{fill}"/>')
    return "".join(o)


def insets():
    pid = uid("h")
    return (f'<defs><pattern id="{pid}" width="6" height="6" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">'
            f'<rect width="2" height="6" fill="{MAGENTA}" opacity="0.30"/></pattern></defs>'
            f'<rect x="0" y="0" width="{W}" height="{STATUS}" fill="url(#{pid})"/>'
            f'<rect x="0" y="{H-NAV}" width="{W}" height="{NAV}" fill="url(#{pid})"/>')


def handle(fill):
    return f'<rect x="{W/2-54}" y="{H-14}" width="108" height="4" rx="2" fill="{fill}" opacity="0.55"/>'


# ---------------------------------------------------------------- glyphs (24 dp, white)
def g_back(cx, cy, c="#FFFFFF"):
    return (f'<path d="M{cx+4} {cy-9} L{cx-5} {cy} L{cx+4} {cy+9}" fill="none" stroke="{c}" '
            f'stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"/>')


def g_info(cx, cy, c="#FFFFFF"):
    return (f'<circle cx="{cx}" cy="{cy}" r="9.5" fill="none" stroke="{c}" stroke-width="1.8"/>'
            f'<rect x="{cx-1}" y="{cy-1.5}" width="2" height="6.5" rx="1" fill="{c}"/>'
            f'<circle cx="{cx}" cy="{cy-5}" r="1.3" fill="{c}"/>')


def g_more(cx, cy, c="#FFFFFF"):
    return "".join(f'<circle cx="{cx}" cy="{cy+d}" r="2" fill="{c}"/>' for d in (-6, 0, 6))


def g_similar(cx, cy, c="#FFFFFF"):
    return (f'<rect x="{cx-10}" y="{cy-9}" width="16" height="14" rx="2" fill="none" stroke="{c}" stroke-width="1.8"/>'
            f'<path d="M{cx-8} {cy+2} L{cx-4} {cy-3} L{cx} {cy+1}" fill="none" stroke="{c}" stroke-width="1.6"/>'
            f'<circle cx="{cx+5}" cy="{cy+5}" r="4" fill="#000000" stroke="{c}" stroke-width="1.8"/>'
            f'<path d="M{cx+8} {cy+8} L{cx+11} {cy+11}" stroke="{c}" stroke-width="2" stroke-linecap="round"/>')


def g_heart(cx, cy, c="#FFFFFF"):
    return (f'<path d="M{cx} {cy+8} C{cx-12} {cy} {cx-10} {cy-9} {cx-4.5} {cy-8} C{cx-2} {cy-7.6} {cx} {cy-5} {cx} {cy-4} '
            f'C{cx} {cy-5} {cx+2} {cy-7.6} {cx+4.5} {cy-8} C{cx+10} {cy-9} {cx+12} {cy} {cx} {cy+8} Z" '
            f'fill="none" stroke="{c}" stroke-width="1.8" stroke-linejoin="round"/>')


def g_edit(cx, cy, c="#FFFFFF"):
    return (f'<path d="M{cx-8} {cy+8} L{cx-7} {cy+3} L{cx+4} {cy-8} L{cx+8} {cy-4} L{cx-3} {cy+7} Z" fill="none" '
            f'stroke="{c}" stroke-width="1.8" stroke-linejoin="round"/>')


def g_share(cx, cy, c="#FFFFFF"):
    pts = [(cx + 6, cy - 7), (cx - 6, cy), (cx + 6, cy + 7)]
    o = [f'<path d="M{pts[0][0]} {pts[0][1]} L{pts[1][0]} {pts[1][1]} L{pts[2][0]} {pts[2][1]}" fill="none" stroke="{c}" stroke-width="1.6"/>']
    o += [f'<circle cx="{x}" cy="{y}" r="3" fill="#3448E0" stroke="{c}" stroke-width="1.8"/>' for x, y in pts]
    return "".join(o)


def g_trash(cx, cy, c="#FFFFFF"):
    return (f'<path d="M{cx-8} {cy-6} L{cx+8} {cy-6} M{cx-3} {cy-6} L{cx-3} {cy-9} L{cx+3} {cy-9} L{cx+3} {cy-6} '
            f'M{cx-6} {cy-6} L{cx-5} {cy+9} L{cx+5} {cy+9} L{cx+6} {cy-6}" fill="none" stroke="{c}" '
            f'stroke-width="1.8" stroke-linejoin="round" stroke-linecap="round"/>')


# ---------------------------------------------------------------- viewer pieces
def photo_fit(name, top, bottom, zoom=1.0, cx=0.5, cy=0.5):
    """3:2 photo fitted to width inside [top, bottom], or zoomed around (cx, cy)."""
    h = W / 1.5
    y = top + (bottom - top - h) / 2
    if zoom == 1.0:
        return photo(name, 0, y, W, h), y, h
    zw, zh = W * zoom, h * zoom
    zx, zy = W / 2 - zw * cx, (top + bottom) / 2 - zh * cy
    cid = uid("z")
    return (f'<clipPath id="{cid}"><rect x="0" y="{top}" width="{W}" height="{bottom-top}"/></clipPath>'
            f'<g clip-path="url(#{cid})"><image href="{PH}/{name}.jpg" x="{zx:.2f}" y="{zy:.2f}" '
            f'width="{zw:.2f}" height="{zh:.2f}" preserveAspectRatio="none"/></g>'), top, bottom - top


def top_chrome(m, label=None, sub=None, fs=1, marks=None):
    o = [f'<defs><linearGradient id="tg" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#000" stop-opacity="0.72"/>'
         f'<stop offset="1" stop-color="#000" stop-opacity="0"/></linearGradient></defs>'
         f'<rect x="0" y="0" width="{W}" height="{STATUS+72}" fill="url(#tg)"/>']
    y = STATUS + 8
    o.append(g_back(12 + 24 + 2, y + 24))
    m.target(12, y, 48, 48)
    if label:
        lf, sf = sz(15, fs), sz(12.5, fs)
        if fs == 1:
            o.append(text(64, y + 22 - (sf * 0.3 if sub else -4), label, lf, "#FFFFFF", 600))
            if sub:
                o.append(text(64, y + 22 + sf * 1.2, sub, sf, VIEWER["ink2"]))
        else:
            o[0] = o[0].replace(f'height="{STATUS+72}"', f'height="{STATUS+140}"')
            o.append(text(20, y + 48 + 4 + lf, label, lf, "#FFFFFF", 600))
            if sub:
                o.append(text(20, y + 48 + 8 + lf + sf * 1.1, sub, sf, VIEWER["ink2"]))
    xs = [W - 12 - 48 * (k + 1) - 4 * k for k in range(3)]
    for x, g in zip(xs, (g_info, g_more, g_similar)):
        o.append(g(x + 24, y + 24))
        m.target(x, y, 48, 48)
    return "".join(o)


def slab(m):
    sw = 4 * 48 + 4 * 4 + 8
    sx, sy, sh = W / 2 - sw / 2, H - NAV - 10 - 56, 56
    o = [f'<rect x="{sx:.2f}" y="{sy}" width="{sw}" height="{sh}" rx="24" fill="{VIEWER["slab"]}"/>']
    for k, g in enumerate((g_heart, g_edit, g_share, g_trash)):
        x = sx + 6 + k * 52
        o.append(g(x + 24, sy + 28))
        m.target(x, sy + 4, 48, 48)
    return "".join(o), sy


def filmstrip(items, current, bottom):
    """Live strip: 48 dp items, 40 x 48 dp tiles, 8 dp radius, 2 dp white ring on the current one."""
    top = bottom - 64
    o = []
    cx = W / 2
    for k, name in enumerate(items):
        x = cx - 24 + (k - current) * 48 + 4
        if x < -48 or x > W:
            continue
        o.append(photo(name, x, top + 8, 40, 48, 8))
        if k == current:
            o.append(f'<rect x="{x-1:.2f}" y="{top+7}" width="42" height="50" rx="9" fill="none" stroke="#FFFFFF" stroke-width="2"/>')
    return "".join(o), top


def peek(spot, bottom, m, fs, notes_at=None):
    """Same-spot row in the bottom chrome: type on the existing scrim, three visit photos.
    At large font the words take the full width and the photos move to a second line."""
    vis = spot["visits"]
    lf, sf = sz(14, fs), sz(12.5, fs)
    years = [v[1] for v in vis]
    when = "In " + (", ".join(years[:-1]) + " and " + years[-1] if len(years) > 1 else years[0])
    n = len(vis)
    thumbs_w = n * 48
    o = []
    if fs == 1:
        text_w = W - 16 - 16 - thumbs_w - 8
        l1 = wrap("You stood here before", lf, text_w, weight=600)
        l2 = wrap(when, sf, text_w)
        th = len(l1) * lf * 1.3 + len(l2) * sf * 1.35
        h = max(56, th + 16)
        top = bottom - h
        ty = top + (h - th) / 2
        tx, thumbs_y = 16, top + h / 2 - 24
        m.target(12, top + (h - max(48, th)) / 2, text_w + 4, max(48, th))
    else:
        l1 = wrap("You stood here before", lf, W - 32, weight=600)
        text_w = W - 16 - 16 - thumbs_w - 12
        l2 = wrap(when, sf, text_w)
        h1 = len(l1) * lf * 1.3 + 8
        h2 = max(48, len(l2) * sf * 1.35)
        h = h1 + h2 + 12
        top = bottom - h
        ty = top + 4
        tx, thumbs_y = 16, top + h1 + 4 + (h2 - 48) / 2
        m.target(12, top + 2, W - 24, h1)
    for k, ln in enumerate(l1):
        o.append(text(16, ty + lf * 1.0 + k * lf * 1.3, ln, lf, "#FFFFFF", 600))
    if fs == 1:
        ty2 = ty + len(l1) * lf * 1.3
        for k, ln in enumerate(l2):
            o.append(text(16, ty2 + sf * 1.05 + k * sf * 1.35, ln, sf, VIEWER["soft"]))
        x0 = W - 16 - thumbs_w
    else:
        x0 = 12
        lx = x0 + thumbs_w + 12
        ly = thumbs_y + 24 - len(l2) * sf * 1.35 / 2
        for k, ln in enumerate(l2):
            o.append(text(lx, ly + sf * 1.0 + k * sf * 1.35, ln, sf, VIEWER["soft"]))
    for k, v in enumerate(vis):
        x = x0 + k * 48
        o.append(photo(v[0], x + 4, thumbs_y + 4, 40, 40, 4))
        m.target(x, thumbs_y, 48, 48)
    if notes_at:
        m.call(notes_at[0], 14, top + 4)
        m.call(notes_at[1], x0 + thumbs_w - 4, thumbs_y + 2)
    return "".join(o), top


def bottom_chrome(m, spot=None, fs=1, strip=STRIP, current=3, peek_marks=None, show_peek=True):
    o = []
    s, sy = slab(m)
    f, ftop = filmstrip(strip, current, sy - 2)
    top = ftop
    p = ""
    if spot and spot["visits"] and show_peek:
        p, top = peek(spot, ftop, m, fs, peek_marks)
    o.append(f'<defs><linearGradient id="bg" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#000" stop-opacity="0"/>'
             f'<stop offset="1" stop-color="#000" stop-opacity="0.8"/></linearGradient></defs>'
             f'<rect x="0" y="{top-24}" width="{W}" height="{H-top+24}" fill="url(#bg)"/>')
    o += [p, f, s]
    return "".join(o), top


def viewer(spot_key, fs=1, chrome=True, zoom=1.0, strip=STRIP, current=3, label=None, sub=None,
           photo_name=None, peek_marks=(1, 2), show_peek=True):
    spot = SPOTS[spot_key]
    m = Marks()
    o = [f'<rect width="{W}" height="{H}" fill="#000000"/>']
    p, py, ph = photo_fit(photo_name or spot["now"], 0, H, zoom, 0.62, 0.42)
    o.append(p)
    if chrome:
        b, btop = bottom_chrome(m, spot, fs, strip, current, peek_marks, show_peek)
        o.append(b)
        o.append(top_chrome(m, label, sub, fs))
    o.append(statusbar("#FFFFFF"))
    o.append(handle("#FFFFFF"))
    return "".join(o), m


# ---------------------------------------------------------------- details
def details(spot_key, theme, fs=1, nl=False, talkback=False, show_section=True, scroll=0):
    t = THEMES[theme]
    spot = SPOTS[spot_key]
    m = Marks()
    panel_top = H - H * DETAILS_FRACTION
    o = [f'<rect width="{W}" height="{H}" fill="#000000"/>']
    p, py, ph = photo_fit(spot["now"], STATUS, panel_top - 6)
    o.append(p)
    o.append(f'<rect x="0" y="{panel_top:.2f}" width="{W}" height="{H-panel_top:.2f}" fill="{t["ground"]}"/>')
    x0, cw = 24, W - 48
    idx = len(o)
    y = panel_top + 20
    # live order: "Details" label, capture date headline (opens the day), then rows
    lf = sz(16, fs)
    o.append(text(x0, y + lf, "Details", lf, t["text"], 600))
    y += lf * 1.4 + 12
    hf = sz(24, fs)
    date = spot["date_nl"] if nl else spot["date"]
    lines = wrap(date, hf, cw - 40, "Funnel Display", 600)
    for k, ln in enumerate(lines):
        o.append(text(x0, y + hf + k * hf * 1.2, ln, hf, t["ink"], 600, "Funnel Display", extra='letter-spacing="-0.4"'))
    # day chevron (live #1653 rev 2)
    cy = y + hf * 0.62 + (len(lines) - 1) * hf * 1.2
    o.append(f'<path d="M{W-24-16} {cy-6} L{W-24-10} {cy} L{W-24-16} {cy+6}" fill="none" stroke="{t["ink2"]}" stroke-width="2" stroke-linecap="round"/>')
    tb = []
    tb.append((y, "date"))
    y += len(lines) * hf * 1.2 + 16
    vis = spot["visits"] if show_section else []
    rule_y = y
    if vis:
        o.append(f'<rect x="{x0}" y="{y:.2f}" width="{cw}" height="1" fill="{t["rule"]}"/>')
        y += 16
        sf = sz(18, fs)
        cf = sz(14, fs)
        count = f"{len(vis)} visits" if not nl else f"{len(vis)} bezoeken"
        title = "You stood here before" if not nl else "Hier stond je eerder"
        stacked = fs > 1
        tl = wrap(title, sf, cw if stacked else cw - tw(count, cf) - 12, "Funnel Display", 600)
        for k, ln in enumerate(tl):
            o.append(text(x0, y + sf + k * sf * 1.25, ln, sf, t["ink"], 600, "Funnel Display", extra='letter-spacing="-0.3"'))
        if stacked:
            o.append(text(x0, y + len(tl) * sf * 1.25 + cf * 1.1, count, cf, t["ink2"]))
            y += cf * 1.45
        else:
            o.append(text(W - 24, y + sf, count, cf, t["ink2"], 400, anchor="end"))
        m.call(1, x0 - 12, y + 4)
        tb.append((y, "title"))
        y += len(tl) * sf * 1.25 + 10
        n = len(vis)
        yf, df = sz(14, fs), sz(12.5, fs)
        if fs > 1:
            # 200 %: one visit per row so dates never squeeze; thumb 104 x 78 dp.
            for k, (name, year, day, day_nl) in enumerate(vis):
                o.append(photo(name, x0, y, 104, 78, 4))
                tx = x0 + 104 + 16
                ty = y + 39 - (yf * 1.3 + df * 1.3) / 2
                o.append(text(tx, ty + yf, year, yf, t["ink"], 600))
                o.append(text(tx, ty + yf * 1.3 + df * 1.05, day_nl if nl else day, df, t["ink2"]))
                m.target(x0, y, cw, 78)
                if k == 0:
                    m.call(2, x0 + 10, y + 10)
                tb.append((y, f"visit{k}"))
                y += 78 + 10
            y += 6
        else:
            gap = 8
            tile_w = (cw - gap * (n - 1)) / n if n == 3 else (cw - gap) / 2
            tile_h = tile_w * 0.75 if n == 3 else tile_w * 0.62
            for k, (name, year, day, day_nl) in enumerate(vis):
                x = x0 + k * (tile_w + gap)
                o.append(photo(name, x, y, tile_w, tile_h, 4))
                o.append(text(x, y + tile_h + 8 + yf, year, yf, t["ink"], 600))
                dl = wrap(day_nl if nl else day, df, tile_w)
                for j, ln in enumerate(dl):
                    o.append(text(x, y + tile_h + 8 + yf * 1.3 + df * 1.05 + j * df * 1.3, ln, df, t["ink2"]))
                th_ = tile_h + 8 + yf * 1.3 + len(dl) * df * 1.3 + 4
                m.target(x, y, tile_w, max(48, th_))
                if k == 0:
                    m.call(2, x + 10, y + 10)
                tb.append((y, f"visit{k}"))
            y += tile_h + 8 + yf * 1.3 + 2 * df * 1.3 + 14
    # next live rows: Name, Path (continue below the fold)
    rf, vf = sz(12, fs), sz(14, fs)
    for label, value in (("Name", "IMG_20261205_184211.jpg"), ("Path", "DCIM/Camera"), ("Size", "3,4 MB")):
        if y > H:
            break
        o.append(text(x0, y + 9 + rf, label, rf, t["ink2"], 500))
        o.append(text(x0, y + 9 + rf * 1.3 + vf * 1.05, value, vf, t["ink"]))
        y += 18 + rf * 1.3 + vf * 1.4
    if scroll == "auto":
        scroll = rule_y - panel_top - 12
    if scroll:
        cid = uid("s")
        body = "".join(o[idx:])
        del o[idx:]
        o.append(f'<clipPath id="{cid}"><rect x="0" y="{panel_top:.2f}" width="{W}" height="{H-panel_top:.2f}"/></clipPath>'
                 f'<g clip-path="url(#{cid})"><g transform="translate(0 {-scroll})">{body}</g></g>')
        m.items = [(n, x, yy - scroll) for (n, x, yy) in m.items]
        m.targets = [(x, yy - scroll, w, h) for (x, yy, w, h) in m.targets if yy - scroll + h > panel_top]
    o.append(f'<rect x="0" y="0" width="{W}" height="{STATUS}" fill="#000000" opacity="0.35"/>')
    o.append(statusbar("#FFFFFF"))
    o.append(handle(t["ink"]))
    if talkback:
        m.items = []
        m.targets = []
        for k, (yy, kind) in enumerate(tb):
            if kind.startswith("visit"):
                i = int(kind[5:])
                n = len(vis)
                tile_w = (cw - 8 * (n - 1)) / n if n == 3 else (cw - 8) / 2
                xx = x0 + i * (tile_w + 8)
                o.append(f'<rect x="{xx-3:.2f}" y="{yy-3:.2f}" width="{tile_w+6:.2f}" height="{tile_w*0.75+52:.2f}" rx="6" fill="none" stroke="#1E8E3E" stroke-width="2.5"/>')
                m.call(k + 1, xx + 12, yy + 12)
            else:
                o.append(f'<rect x="{x0-4}" y="{yy-4:.2f}" width="{cw+8}" height="{36 if kind=="date" else 30}" rx="6" fill="none" stroke="#1E8E3E" stroke-width="2.5"/>')
                m.call(k + 1, x0 - 8, yy + 6)
    return "".join(o), m


# ---------------------------------------------------------------- states
DATE_TAG = "1080 × 2340 px (360 × 780 dp @3x, S24+). Magenta = annotation only."

NOTES = {
    "01-viewer-3-visits": ("Viewer, chrome on, 3 earlier visits", [
        (1, "\"You stood here before\" is one more line of the existing bottom chrome, directly above the filmstrip, on the same black scrim: type, no box, no card, no icon. Funnel Sans 600 14 sp white, then \"In 2019, 2022 and 2024\" 12.5 sp #DCE1FF. Tapping the words opens Details (same swipe-up surface) with the visits in view."),
        (2, "Up to three visit photos, 40 dp, 4 dp radius (Editorial), each inside its own 48 dp target. Oldest left, newest right. Tapping one opens that visit (frame 07). No lapis: nothing here is active."),
        (3, "The row is only there when the finder has a confirmed answer: GPS on both photos within 150 m and a different calendar day. Location never leaves the phone; there is no map, place name lookup or network call."),
        (4, "It lives inside the chrome's AnimatedVisibility, so one tap on the photo hides it with the rest of the chrome (frame 05) and Details hides it like the other chrome (frame 02)."),
        (5, "A portrait photo runs under this row as it already runs under the filmstrip; the row adds 56 dp to the chrome and the photo is never moved or resized for it."),
    ]),
    "02-details-3-visits": ("Details open, 3 earlier visits", [
        (1, "Section in the one live Details surface (swipe up or the info button), straight under the capture date and above the file rows: 1 dp rule, \"You stood here before\" Funnel Display 600 18 sp, count \"3 visits\" 14 sp ink-secondary on the same baseline."),
        (2, "Three visits at equal width, 4:3 crop of the visit photo, 4 dp radius, 8 dp gaps. Year Funnel Sans 600 14 sp ink; day and month 12.5 sp ink-secondary in the phone's locale. Whole column is the target (≥ 48 dp). Oldest first, so it reads as a line through time."),
        (3, "Ground follows Editorial: paper #FBFBF8 in light, black in dark. No sheet window, scrim, handle or corner (live #details-motion: one surface, no swap mid-drag). Only Funnel type, ink and rule: lapis stays for the brand-text \"Details\" label already there."),
        (4, "Nothing is reserved while the finder runs: the section is composed only if the answer was known when Details opened, so rows never jump under the finger. It is a cheap on-device lookup that normally finishes before the viewer settles."),
        (5, "More than three earlier visit days: the row shows the earliest, the latest and the one nearest the middle; the count says the real number (\"5 visits\") and the visit viewer (07) holds all of them."),
    ]),
    "03-details-2-visits": ("Details open, 2 earlier visits", [
        (1, "Same section, count \"2 visits\"."),
        (2, "Two visits share the width (2 columns), 4:3-ish wider crop; still oldest first. One visit: a single column at the two-column width, left aligned, never stretched full width."),
        (3, "Different place and season from frame 02 to show the crop rule: the crop centres the part of the photo the finder matched (visual descriptor when present), else the photo centre."),
    ]),
    "04-no-match": ("No match: nothing is shown", [
        (1, "Photo with GPS but no earlier photo within 150 m on another day: no row in the chrome, no section in Details, no empty state, no \"0 visits\". Details looks exactly as it does today."),
        (2, "The same frame covers: no GPS in the photo; coordinates 0,0; malformed or out-of-range GPS; only same-day photos at the spot; and an earlier photo whose only link is visual similarity (look alone never makes a match)."),
    ]),
    "05-chrome-hidden": ("Chrome hidden (one tap)", [
        (1, "One tap on the photo hides top chrome, filmstrip, slab and the same-spot row together (same 200 ms CHROME_EXIT). Another tap brings all of them back."),
        (2, "Nothing about same-spot stays on the photo: no dot, badge or hint."),
    ]),
    "06-zoomed": ("Pinch zoom", [
        (1, "The first frame of a pinch (scale > 1) removes the same-spot row; it does not come back while zoomed, so it never covers the photo while you look closely. The rest of the chrome behaves as today."),
        (2, "Zooming back to fit shows the row again only if the chrome is still on. Unzoom with the chrome hidden reveals nothing."),
        (3, "TalkBack: the row leaves the focus order while zoomed."),
    ]),
    "07-visit-open": ("A visit opened (2019)", [
        (1, "Tapping a visit opens the shared viewer again on top, with the same-spot set as its items: every earlier visit day plus today's photo, oldest first. Swipe or use the filmstrip to walk through the years at this spot."),
        (2, "Top chrome adds one label: \"Same spot\" and the visit's month and year, 12.5 sp ink-secondary. No new buttons; the action slab and ring-only filmstrip are the live ones."),
        (3, "No same-spot row inside this viewer: it never chains to a further set."),
        (4, "Back (arrow, system Back or predictive back) closes this viewer and returns to the photo you started on, in the state you left: Details open at the same scroll (frame 08), or the viewer with chrome on and zoom at fit."),
    ]),
    "08-back-restored": ("Back from the visit", [
        (1, "Back lands on the original photo with Details still open and scrolled exactly as before (same surface, same scroll state)."),
        (2, "Coming from the chrome row instead, Back lands on the viewer with chrome on, at fit zoom, as in frame 01."),
    ]),
    "09-finding": ("Opened before the finder answered", [
        (1, "If Details opens before the finder has answered (very large library, cold start), the section is simply absent, exactly as in frame 04: no skeleton, spinner or placeholder, never a guess."),
        (2, "The answer appears the next time Details or the chrome is shown for this photo. Nothing is inserted into an open Details surface, so the rows never move under a finger."),
    ]),
    "10-no-location-access": ("Location not readable", [
        (1, "Until Atlas can read photo locations (MEDIA-LOCATION-1 #1460 / PR #1722, ACCESS_MEDIA_LOCATION), Android hands back redacted coordinates. Those are treated as no GPS: no row, no section, never a fake match."),
        (2, "Same when the permission is revoked later: the next query returns redacted values, stored same-spot answers for this photo are dropped and the row disappears. Same-spot never asks for a permission itself and adds no second permission path."),
    ]),
    "11-talkback": ("TalkBack focus order", [
        (1, "\"Details\" heading, then the date (\"Saturday 5 December 2026, 18:42, button, open this day\")."),
        (2, "Section heading: \"You stood here before, 3 visits\" (heading)."),
        (3, "Stops 3 to 5: each visit is one focus stop, oldest first: \"14 August 2019, earlier visit, button\". Year and day are merged into it; the photo itself is not a separate stop."),
        (6, "Then the existing rows (Name, Path, …) unchanged. In the viewer the chrome row reads \"You stood here before, in 2019, 2022 and 2024, button, opens details\" and each photo \"14 August 2019, button\"."),
    ]),
}


def notes_svg(key, theme, fs, nl=False):
    name, notes = NOTES[key]
    o = []
    x = NOTE_X
    o.append(text(x, 90, f"SAME-SPOT #1774 · {key}", 30, "#0E1030", 700, "Funnel Display"))
    extra = " · Dutch dates" if nl else ""
    o.append(text(x, 136, f"{name} · {theme} · font {int(fs*100)} %{extra}", 24, "#5A5F7A"))
    o.append(text(x, 176, DATE_TAG, 20, "#5A5F7A"))
    y = 230
    for n, s in notes:
        o.append(f'<circle cx="{x+16}" cy="{y+12}" r="16" fill="{MAGENTA}"/>')
        o.append(text(x + 16, y + 19, str(n), 18, "#FFFFFF", 700, anchor="middle"))
        lines = wrap(s, 21, 820)
        for k, ln in enumerate(lines):
            o.append(text(x + 46, y + 20 + k * 30, ln, 21, "#0E1030"))
        y += 30 * len(lines) + 26
    if fs > 1:
        for ln in ["200 %: Android 14 non-linear scaling (18 sp → ~30 sp, 14 sp → 28 sp).",
                   "Text wraps, rows grow; photos keep their size; targets stay ≥ 48 dp.",
                   "Nothing is capped or ellipsized in this unit."] + (
                   ["Visits switch from three columns to one row each (104 × 78 dp photo,",
                    "year and date beside it), so a long localized date never squeezes."] if key.startswith(("02", "03")) else []) + (
                   ["The chrome row puts the words on their own line and the photos with the",
                    "years on a second line."] if key.startswith("01") else []) + (
                   ["\"Same spot\" moves below the buttons so it never collides with them."] if key.startswith("07") else []) + (
                   ["Details is shown scrolled up so the section is in view; \"Details\" and",
                    "the date sit above it, exactly as in the 100 % frame."] if key.startswith(("02", "03")) else []):
            o.append(text(x, y + 10, ln, 20, "#5A5F7A"))
            y += 30
    if theme == "light" and key in ("01-viewer-3-visits", "05-chrome-hidden", "06-zoomed", "07-visit-open", "10-no-location-access"):
        o.append(text(x, y + 20, "Viewer ground is #000000 in both themes; this frame is the same in dark.", 20, "#5A5F7A"))
        y += 40
    y += 20
    o.append(f'<rect x="{x}" y="{y}" width="40" height="24" fill="{MAGENTA}" opacity="0.30"/>')
    o.append(text(x + 52, y + 18, "hatched: status bar 36 dp / gesture inset 24 dp (read from WindowInsets)", 19, "#5A5F7A"))
    o.append(f'<rect x="{x}" y="{y+40}" width="40" height="24" fill="none" stroke="{MAGENTA}" stroke-width="2" stroke-dasharray="6 4"/>')
    o.append(text(x + 52, y + 58, "dashed: touch target, measured in dp", 19, "#5A5F7A"))
    if key == "11-talkback":
        o.append(f'<rect x="{x}" y="{y+80}" width="40" height="24" rx="4" fill="none" stroke="#1E8E3E" stroke-width="3"/>')
        o.append(text(x + 52, y + 98, "green: TalkBack focus stop, numbered in order", 19, "#5A5F7A"))
    o.append(text(x, 2260, "Photos: Lorem Picsum (Unsplash licence). Earlier visits are crops and grades of the same", 18, "#5A5F7A"))
    o.append(text(x, 2288, "stock photo standing in for other days at one spot. Dates and counts are synthetic.", 18, "#5A5F7A"))
    return "".join(o)


SCROLL200 = {False: 205, True: 245}


def body_for(key, theme, fs, nl):
    if key == "01-viewer-3-visits":
        b, m = viewer("oia", fs)
        m.call(4, W / 2, STATUS + 32)
        m.call(5, W - 14, 520)
        m.call(3, W / 2, 300)
        return b, m
    if key == "02-details-3-visits":
        b, m = details("oia", theme, fs, nl, scroll="auto" if fs > 1 else 0)
        m.call(3, W - 14, H - H * DETAILS_FRACTION + 14)
        return b, m
    if key == "03-details-2-visits":
        b, m = details("fjord", theme, fs, nl, scroll="auto" if fs > 1 else 0)
        m.call(3, W / 2, 200)
        return b, m
    if key == "04-no-match":
        b, m = details("castle", theme, fs, nl)
        m.call(1, W - 14, H - H * DETAILS_FRACTION + 14)
        m.call(2, W / 2, 200)
        return b, m
    if key == "05-chrome-hidden":
        b, m = viewer("oia", fs, chrome=False)
        m.call(1, W / 2, 400)
        m.call(2, W / 2, 560)
        return b, m
    if key == "06-zoomed":
        b, m = viewer("oia", fs, zoom=2.6, show_peek=False, peek_marks=None)
        m.call(1, 24, H - NAV - 10 - 56 - 64 - 14)
        return b, m
    if key == "07-visit-open":
        strip = ["oia-2019", "oia-2022", "oia-2024", "oia-now"]
        b, m = viewer("oia", fs, strip=strip, current=0, label="Same spot", sub="August 2019",
                      photo_name="oia-2019", show_peek=False, peek_marks=None)
        m.call(1, W / 2 + 20, H - NAV - 10 - 56 - 40)
        m.call(2, 150, STATUS + 22 if fs == 1 else STATUS + 70)
        m.call(4, 14, STATUS + 14)
        m.call(3, W / 2, 420)
        return b, m
    if key == "08-back-restored":
        b, m = details("oia", theme, fs, nl)
        m.items = []
        m.call(1, W - 14, H - H * DETAILS_FRACTION + 14)
        return b, m
    if key == "09-finding":
        b, m = details("oia", theme, fs, nl, show_section=False)
        m.call(1, W - 14, H - H * DETAILS_FRACTION + 14)
        return b, m
    if key == "10-no-location-access":
        b, m = viewer("oia", fs, show_peek=False, peek_marks=None)
        m.call(1, 24, H - NAV - 10 - 56 - 64 - 14)
        return b, m
    if key == "11-talkback":
        return details("oia", theme, fs, nl, talkback=True)
    raise KeyError(key)


def sheet(key, theme="light", fs=1, nl=False):
    body, m = body_for(key, theme, fs, nl)
    cid = uid("phone")
    svg = (f'<svg xmlns="http://www.w3.org/2000/svg" width="{SHEET_W}" height="2340" viewBox="0 0 {SHEET_W} 2340">'
           f'<rect width="{SHEET_W}" height="2340" fill="#FAFAFC"/>'
           f'<clipPath id="{cid}"><rect width="{W}" height="{H}"/></clipPath>'
           f'<g transform="scale({SCALE})"><g clip-path="url(#{cid})">{body}{insets()}{m.svg()}</g></g>'
           f'<line x1="1080" y1="0" x2="1080" y2="2340" stroke="#D0D3E0" stroke-width="2"/>'
           f'{notes_svg(key, theme, fs, nl)}</svg>')
    suffix = ("-dark" if theme == "dark" else "") + ("-font200" if fs > 1 else "") + ("-nl" if nl else "")
    fn = f"{key}{suffix}.svg"
    with open(os.path.join(OUT, fn), "w") as f:
        f.write(svg)
    return fn


VIEWER_ONLY = ["01-viewer-3-visits", "05-chrome-hidden", "06-zoomed", "07-visit-open", "10-no-location-access"]
DETAILS_KEYS = ["02-details-3-visits", "03-details-2-visits", "04-no-match", "08-back-restored",
                "09-finding", "11-talkback"]

if __name__ == "__main__":
    out = []
    for k in VIEWER_ONLY:
        out.append(sheet(k))
    for k in DETAILS_KEYS:
        out.append(sheet(k, "light"))
        out.append(sheet(k, "dark"))
    for k in ("01-viewer-3-visits", "07-visit-open"):
        out.append(sheet(k, "light", 2))
    for k in ("02-details-3-visits", "03-details-2-visits"):
        out.append(sheet(k, "light", 2))
        out.append(sheet(k, "dark", 2))
    out.append(sheet("02-details-3-visits", "light", 2, nl=True))
    out.append(sheet("02-details-3-visits", "dark", 1, nl=True))
    print(len(out), "frames")
