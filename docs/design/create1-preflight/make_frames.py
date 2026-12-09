#!/usr/bin/env python3
"""CREATE-1 (#1596) design preflight frames.

Draws annotated S24+ 1080x2340 px (360x780 dp at 3x) frames as SVG. The
phone is drawn in dp inside scale(3); notes sit in a column to the right.
Synthetic photo placeholders only. Run: python3 gen.py OUTDIR
"""
import math, os, sys, html

OUT = sys.argv[1]
os.makedirs(OUT, exist_ok=True)

W, H = 360, 780            # dp
SCALE = 3
STATUS, NAV = 36, 24       # drawn inset values (dp); implementation reads WindowInsets
NOTE_X = 1080 + 60
SHEET_W = 1080 + 60 + 880
MAGENTA = "#E0218A"

THEMES = {
    "light": dict(ground="#FFFFFF", mist="#F2F3F8", ink="#0E1030", ink2="#5A5F7A",
                  fill="#2639C9", text="#2639C9", onb="#FFFFFF", onb2="#DCE1FF",
                  pill="rgba(255,255,255,0.90)", menu="#FFFFFF", track="#DADDEA",
                  scrim="rgba(14,16,48,0.32)", shadow=True),
    "dark": dict(ground="#000000", mist="#14152A", ink="#F2F3F8", ink2="#9AA0B8",
                 fill="#3448E0", text="#8C9BFF", onb="#FFFFFF", onb2="#DCE1FF",
                 pill="rgba(20,21,42,0.80)", menu="#1E2040", track="#2E3150",
                 scrim="rgba(0,0,0,0.55)", shadow=False),
}

# ---------------------------------------------------------------- photos
# Synthetic scenes: (aspect w/h, sky top, sky bottom, sun, hill1, hill2, water)
from scenes import scene, COMMON
SCENES = [(1.3333333333333333, 'alpine'), (0.75, 'dusk'), (1.7777777777777777, 'lake'), (0.75, 'city'), (1.3333333333333333, 'beach'), (0.75, 'forest'), (1.3333333333333333, 'field'), (0.75, 'dunes'), (1.0, 'snow'), (1.7777777777777777, 'city'), (1.3333333333333333, 'lake'), (0.75, 'alpine'), (1.3333333333333333, 'dusk'), (1.0, 'field'), (0.75, 'beach'), (1.3333333333333333, 'forest'), (1.7777777777777777, 'dunes'), (0.75, 'snow')]


def scene_defs():
    out = [COMMON]
    for i, (a, kind) in enumerate(SCENES):
        vw = 100 * a
        g, body = scene(i, kind, vw)
        out.append(g + f'<symbol id="ph{i}" viewBox="0 0 {vw:.1f} 100">' + body + '</symbol>')
    return "".join(out)


_clip = [0]


def photo(i, x, y, w, h, r=0, extra=""):
    i %= len(SCENES)
    a = SCENES[i][0]
    s = (f'<svg x="{x:.2f}" y="{y:.2f}" width="{w:.2f}" height="{h:.2f}" viewBox="0 0 {100*a:.1f} 100" '
         f'preserveAspectRatio="xMidYMid slice" {extra}><use href="#ph{i}" width="{100*a:.1f}" height="100"/></svg>')
    if r:
        _clip[0] += 1
        cid = f"c{_clip[0]}"
        return (f'<clipPath id="{cid}"><rect x="{x:.2f}" y="{y:.2f}" width="{w:.2f}" height="{h:.2f}" rx="{r}"/></clipPath>'
                f'<g clip-path="url(#{cid})">{s}</g>')
    return s


# ---------------------------------------------------------------- text
def sz(s, fs):
    """Android 14+ non-linear font scaling, approximated: small sizes scale fully,
    large ones less (22 sp at 200 % lands near 37 sp, not 44)."""
    if fs == 1:
        return s
    k = min(1.0, max(0.0, (s - 14) / 16))
    return s * (fs - (fs - 1) * 0.6 * k)


def esc(s):
    return html.escape(s, quote=True)


def text(x, y, s, size, fill, weight=400, family="Funnel Sans", anchor="start", extra=""):
    return (f'<text x="{x:.2f}" y="{y:.2f}" font-family="{family}, sans-serif" font-size="{size:.2f}" '
            f'font-weight="{weight}" fill="{fill}" text-anchor="{anchor}" {extra}>{esc(s)}</text>')


def tw(s, size, family="Funnel Sans"):
    k = 0.53 if family == "Funnel Sans" else 0.56
    return len(s) * size * k


def wrap(s, size, maxw, family="Funnel Sans"):
    words, lines, cur = s.split(" "), [], ""
    for w_ in words:
        t = (cur + " " + w_).strip()
        if tw(t, size, family) <= maxw or not cur:
            cur = t
        else:
            lines.append(cur)
            cur = w_
    if cur:
        lines.append(cur)
    return lines


def textblock(x, y_top, s, size, line, fill, maxw, weight=400, family="Funnel Sans", anchor="start"):
    lines = wrap(s, size, maxw, family)
    out = []
    for k, ln in enumerate(lines):
        out.append(text(x, y_top + line * k + line * 0.74, ln, size, fill, weight, family, anchor))
    return "".join(out), line * len(lines)


# ---------------------------------------------------------------- marks
class Marks:
    def __init__(self):
        self.items = []   # (n, x, y) dp anchor for callout
        self.targets = []

    def target(self, x, y, w, h, n=None, side="r"):
        self.targets.append((x, y, w, h))
        if n is not None:
            self.items.append((n, x + w if side == "r" else x, y))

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


def sphere(cx, cy, d, fill, num=None, halo=True, numsize=None):
    o = []
    if halo:
        o.append(f'<circle cx="{cx:.2f}" cy="{cy:.2f}" r="{d/2+2:.2f}" fill="#FFFFFF"/>')
    o.append(f'<circle cx="{cx:.2f}" cy="{cy:.2f}" r="{d/2:.2f}" fill="{fill}"/>')
    if num is not None:
        ns = numsize or d * 0.5
        o.append(text(cx, cy + ns * 0.36, str(num), ns, "#FFFFFF", 600, anchor="middle"))
    return "".join(o)


def empty_ring(cx, cy, d):
    return (f'<circle cx="{cx:.2f}" cy="{cy:.2f}" r="{d/2:.2f}" fill="rgba(0,0,0,0.18)" '
            f'stroke="#FFFFFF" stroke-width="2"/>')


def insets(t):
    hatch = ('<pattern id="hatch" width="6" height="6" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">'
             '<rect width="6" height="6" fill="rgba(224,33,138,0.06)"/>'
             f'<line x1="0" y1="0" x2="0" y2="6" stroke="{MAGENTA}" stroke-opacity="0.35" stroke-width="1"/></pattern>')
    o = [hatch,
         f'<rect x="0" y="0" width="{W}" height="{STATUS}" fill="url(#hatch)"/>',
         f'<rect x="0" y="{H-NAV}" width="{W}" height="{NAV}" fill="url(#hatch)"/>']
    # status bar glyphs + gesture handle, in the theme's ink
    ink = t["ink"]
    o.append(text(20, 24, "9:41", 13, ink, 600))
    o.append(f'<rect x="318" y="15" width="22" height="11" rx="3" fill="none" stroke="{ink}" stroke-width="1.2"/>'
             f'<rect x="320" y="17" width="14" height="7" rx="1.5" fill="{ink}"/>')
    o.append(f'<rect x="{W/2-54}" y="{H-NAV/2-2}" width="108" height="4" rx="2" fill="{ink}" opacity="0.6"/>')
    return "".join(o)


def viewer_insets():
    t = dict(THEMES["dark"])
    return insets(t)


# ---------------------------------------------------------------- icons (24 dp box)
def icon(name, x, y, c, s=24):
    k = s / 24
    g = f'<g transform="translate({x:.2f},{y:.2f}) scale({k:.3f})" fill="none" stroke="{c}" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">'
    p = {
        "back": '<path d="M20 12H5M11 5l-7 7 7 7"/>',
        "share": '<circle cx="18" cy="5" r="2.5"/><circle cx="6" cy="12" r="2.5"/><circle cx="18" cy="19" r="2.5"/><path d="M8.2 10.8l7.6-4.4M8.2 13.2l7.6 4.4"/>',
        "delete": '<path d="M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13"/>',
        "album": '<rect x="4" y="6" width="13" height="13" rx="2"/><path d="M8 3h11a2 2 0 0 1 2 2v11M10.5 9.5v6M7.5 12.5h6"/>',
        "more": '<circle cx="12" cy="5" r="1.2" fill="C"/><circle cx="12" cy="12" r="1.2" fill="C"/><circle cx="12" cy="19" r="1.2" fill="C"/>'.replace('"C"', f'"{c}"'),
        "edit": '<path d="M4 20h4L19 9l-4-4L4 16v4z"/>',
        "heart": '<path d="M12 20s-7-4.4-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.6-7 10-7 10z"/>',
        "swap": '<path d="M7 7h11l-3-3M17 17H6l3 3"/>',
        "play": '<path d="M8 5l11 7-11 7z" fill="C"/>'.replace('"C"', f'"{c}"'),
    }[name]
    return g + p + '</g>'


# ---------------------------------------------------------------- grid behind selection
def justified(ids, top, row_h, width=W, gap=2):
    rows, cur, out = [], [], []
    for i in ids:
        cur.append(i)
        tot = sum(SCENES[j % len(SCENES)][0] * row_h for j in cur) + gap * (len(cur) - 1)
        if tot >= width:
            rows.append(cur)
            cur = []
    if cur:
        rows.append(cur)
    y = top
    for r in rows:
        aspects = [SCENES[j % len(SCENES)][0] for j in r]
        hh = (width - gap * (len(r) - 1)) / sum(aspects)
        if r is rows[-1] and hh > row_h * 1.3:
            hh = row_h
        x = 0
        for j, a in zip(r, aspects):
            out.append((j, x, y, a * hh, hh))
            x += a * hh + gap
        y += hh + gap
    return out


def selection_screen(t, fs, n_sel, marks, dim=False):
    o = [f'<rect width="{W}" height="{H}" fill="{t["ground"]}"/>']
    # top selection bar
    bar_h = max(60, sz(26, fs) + 20)
    o.append(f'<circle cx="29" cy="{STATUS+bar_h/2-6}" r="11" fill="{t["fill"]}" opacity="0"/>')
    o.append(f'<circle cx="29" cy="{STATUS+bar_h/2-6}" r="11" fill="none" stroke="{t["ink2"]}" stroke-width="2"/>')
    o.append(text(29, STATUS + bar_h / 2 - 6 + 11 + sz(11, fs), "All", sz(11, fs), t["ink2"], 400, anchor="middle"))
    o.append(text(60, STATUS + bar_h / 2 + sz(8, fs), f"{n_sel} selected", sz(22, fs), t["ink"], 600))
    top = STATUS + bar_h
    o.append(text(16, top + sz(22, fs), "Today", sz(16, fs), t["ink"], 600))
    top += sz(32, fs)
    ids = list(range(24))
    row_h = 112 if n_sel <= 6 else 84
    tiles = justified(ids, top, row_h)
    for k, (j, x, y, w, h) in enumerate(tiles):
        if y > H:
            break
        o.append(photo(j, x, y, w, h))
        if k < n_sel:
            o.append(sphere(x + 17, y + 17, 22, t["fill"], k + 1))
        else:
            o.append(empty_ring(x + 17, y + 17, 22))
    if dim:
        o.append(f'<rect width="{W}" height="{H}" fill="{t["scrim"]}"/>')
    return "".join(o), tiles


def pill(t, fs, marks, more_n=None):
    ph = max(60, sz(11, fs) + 44)
    y = H - NAV - 8 - ph
    o = []
    if t["shadow"]:
        o.append(f'<rect x="12" y="{y+3}" width="336" height="{ph}" rx="{ph/2}" fill="rgba(14,16,48,0.12)"/>')
    o.append(f'<rect x="12" y="{y}" width="336" height="{ph}" rx="{ph/2}" fill="{t["pill"]}"/>')
    acts = [("Share", "share"), ("Delete", "delete"), ("Add to album", "album"), ("More", "more")]
    cw = 328 / 4
    for k, (lab, ic) in enumerate(acts):
        cx = 16 + cw * k + cw / 2
        o.append(icon(ic, cx - 12, y + ph / 2 - 18, t["ink"]))
        lab_s = lab if tw(lab, sz(11, fs)) < cw - 4 else lab.split(" ")[0] + "…"
        o.append(text(cx, y + ph / 2 + 10 + sz(11, fs) * 0.8, lab_s, sz(11, fs), t["ink"], 400, anchor="middle"))
        if lab == "More":
            marks.target(16 + cw * k, y + (ph - 48) / 2 if ph > 48 else y, cw, max(48, ph - 8), more_n)
    return "".join(o), y


# ---------------------------------------------------------------- frames
FRAMES = []


def frame(fid, title, theme, fs, taps, notes):
    def deco(fn):
        FRAMES.append(dict(id=fid, title=title, theme=theme, fs=fs, taps=taps, notes=notes, fn=fn))
        return fn
    return deco


def more_menu(t, fs, n_sel, marks):
    o, tiles = selection_screen(t, fs, n_sel, marks)
    p, pill_y = pill(t, fs, marks, 1)
    items = ["Favourite", "Create", "Copy to folder", "Move to folder"]
    mw = 200 if fs == 1 else 280
    ih = max(48, sz(22, fs) + 20)
    mh = ih * len(items) + 16
    mx, my = 348 - mw, pill_y - 8 - mh
    sh = '<rect x="{0}" y="{1}" width="{2}" height="{3}" rx="8" fill="rgba(14,16,48,0.16)"/>'.format(mx, my + 3, mw, mh) if t["shadow"] else ""
    o += p + sh + f'<rect x="{mx}" y="{my}" width="{mw}" height="{mh}" rx="8" fill="{t["menu"]}"/>'
    for k, it in enumerate(items):
        iy = my + 8 + ih * k
        o += text(mx + 16, iy + ih / 2 + sz(5, fs), it, sz(15, fs), t["ink"], 600 if it == "Create" else 400)
        if it == "Create":
            marks.target(mx, iy, mw, ih, 2, side="l")
    marks.call(3, tiles[0][1] + 40, tiles[0][2] + 8)
    return o


def create_sheet(t, fs, n_sel, marks):
    o, tiles = selection_screen(t, fs, n_sel, marks, dim=True)
    rows = [("Collage", "collage"), ("GIF", "gif")] if n_sel <= 6 else [("GIF", "gif")]
    rh = max(72, sz(22, fs) + 32)
    title_h = sz(24, fs)
    sh = 16 + 4 + 16 + title_h + 8 + rh * len(rows) + 16 + NAV
    sy = H - sh
    o += (f'<path d="M0 {sy+22} Q0 {sy} 22 {sy} H{W-22} Q{W} {sy} {W} {sy+22} V{H} H0Z" fill="{t["mist"]}"/>'
          f'<rect x="{W/2-16}" y="{sy+16}" width="32" height="4" rx="2" fill="{t["ink2"]}" opacity="0.5"/>')
    o += text(24, sy + 36 + title_h * 0.76, "Create", sz(18, fs), t["ink"], 600)
    ry = sy + 36 + title_h + 8
    sel = [tl for tl in tiles[:n_sel]]
    for k, (lab, kind) in enumerate(rows):
        y = ry + rh * k
        tx, ty = 24, y + (rh - 48) / 2
        if kind == "collage":
            cells = LAYOUTS[n_sel][0][1]
            for c, (cx, cy, cw, ch) in enumerate(cells):
                o += photo(sel[c][0], tx + cx * 48 + 0.75, ty + cy * 48 + 0.75, cw * 48 - 1.5, ch * 48 - 1.5, 2)
        else:
            for d in range(2, -1, -1):
                o += f'<rect x="{tx+d*4-0.5}" y="{ty-d*4+4-0.5}" width="41" height="41" rx="8" fill="{t["mist"]}"/>'
                o += photo(sel[d][0], tx + d * 4, ty - d * 4 + 4, 40, 40, 8)
        o += text(88, y + rh / 2 + sz(5, fs), lab, sz(16, fs), t["ink"], 600)
        marks.target(0, y, W, rh, 3 + k if n_sel <= 6 else 3, side="r")
    marks.call(1, W - 20, STATUS + 30)
    marks.call(2, 24 + tw("Create", sz(18, fs)) + 18, sy + 36 + title_h * 0.5)
    return o


# Collage layouts: N -> list of (name, cells in unit space)
def grid(cols, rows):
    return [(c / cols, r / rows, 1 / cols, 1 / rows) for r in range(rows) for c in range(cols)]


LAYOUTS = {
    2: [("Side by side", grid(2, 1)), ("Stacked", grid(1, 2)), ("Large and small", [(0, 0, 1, 2/3), (0, 2/3, 1, 1/3)])],
    3: [("One over two", [(0, 0, 1, .5), (0, .5, .5, .5), (.5, .5, .5, .5)]),
        ("One beside two", [(0, 0, .5, 1), (.5, 0, .5, .5), (.5, .5, .5, .5)]),
        ("Three rows", grid(1, 3)), ("Three columns", grid(3, 1))],
    4: [("Two by two", grid(2, 2)), ("One over three", [(0, 0, 1, .6)] + [(k/3, .6, 1/3, .4) for k in range(3)]),
        ("One beside three", [(0, 0, .6, 1)] + [(.6, k/3, .4, 1/3) for k in range(3)]), ("Four rows", grid(1, 4))],
    5: [("Two over three", [(0, 0, .5, .5), (.5, 0, .5, .5)] + [(k/3, .5, 1/3, .5) for k in range(3)]),
        ("One beside four", [(0, 0, .5, 1), (.5, 0, .25, .5), (.75, 0, .25, .5), (.5, .5, .25, .5), (.75, .5, .25, .5)]),
        ("Three over two", [(k/3, 0, 1/3, .5) for k in range(3)] + [(0, .5, .5, .5), (.5, .5, .5, .5)])],
    6: [("Two by three", grid(2, 3)), ("Three by two", grid(3, 2)),
        ("Two over four", [(0, 0, .5, .5), (.5, 0, .5, .5)] + [(k/4, .5, .25, .5) for k in range(4)])],
}


def topbar(t, fs, title, marks, n_back=None, dark=False):
    bh = max(56, sz(28, fs) + 20)
    c = t["ink"]
    o = icon("back", 16, STATUS + bh / 2 - 12, c)
    marks.target(4, STATUS + (bh - 48) / 2, 48, 48, n_back, side="r")
    o += text(64, STATUS + bh / 2 + sz(8, fs), title, sz(22, fs), t["text"] if not dark else "#FFFFFF", 700, "Funnel Display")
    return o, STATUS + bh


def save_button(t, fs, label, marks, n=None, disabled=False):
    bh = max(52, sz(22, fs) + 26)
    y = H - NAV - 16 - bh
    op = ' opacity="0.38"' if disabled else ""
    o = (f'<g{op}><rect x="16" y="{y}" width="328" height="{bh}" rx="{bh/2}" fill="{t["fill"]}"/>'
         + text(180, y + bh / 2 + sz(5.5, fs), label, sz(15, fs), t["onb"], 600, anchor="middle") + '</g>')
    marks.target(16, y, 328, bh, n, side="l")
    return o, y


def progress_row(t, fs, label, marks, n_cancel, frac):
    cancel_w = max(88, tw("Cancel", sz(15, fs)) + 32)
    nl = len(wrap(label, sz(15, fs), 328 - 64 - cancel_w))
    bh = max(64, sz(22, fs) * nl + 28)
    y = H - NAV - 16 - bh
    o = [f'<rect x="16" y="{y}" width="328" height="{bh}" rx="22" fill="{t["mist"]}"/>']
    # loading arc 48 dp: half circle, sphere at progress point
    cx, cy, r = 16 + 12 + 24, y + bh / 2 + 6, 18
    o.append(f'<path d="M{cx-r} {cy} A{r} {r} 0 0 1 {cx+r} {cy}" fill="none" stroke="{t["track"]}" stroke-width="2" stroke-linecap="round"/>')
    a = math.radians(180 + 180 * frac)
    o.append(f'<circle cx="{cx + r*math.cos(a):.2f}" cy="{cy + r*math.sin(a):.2f}" r="6" fill="{t["fill"]}"/>')
    cancel_w = max(88, tw("Cancel", sz(15, fs)) + 32)
    blk, hh = textblock(16 + 64, y + (bh - sz(22, fs) * len(wrap(label, sz(15, fs), 328 - 64 - cancel_w))) / 2,
                        label, sz(15, fs), sz(22, fs), t["ink"], 328 - 64 - cancel_w)
    o.append(blk)
    o.append(text(344 - cancel_w / 2, y + bh / 2 + sz(5.5, fs), "Cancel", sz(15, fs), t["text"], 600, anchor="middle"))
    marks.target(344 - cancel_w, y + (bh - 48) / 2, cancel_w, 48, n_cancel, side="l")
    return "".join(o), y


G = 16          # one spacing value between preview, caption/strip, picker and Save
RADIUS = 12     # one corner radius for both previews (collage and GIF)


def message_line(t, fs, msg, bottom, marks, n=None, action=None, n_action=None):
    act_w = (tw(action, sz(15, fs)) + 32) if action else 0
    stacked = bool(action) and len(wrap(msg, sz(15, fs), 328 - 32 - act_w)) > 2
    maxw = 328 - 32 - (0 if stacked else act_w)
    lines = wrap(msg, sz(15, fs), maxw)
    th = sz(22, fs) * len(lines)
    mh = (th + 28 + 48) if stacked else max(th + 28, 56 if action else 0)
    y = bottom - G - mh
    ty = y + 14 if stacked else y + (mh - th) / 2
    blk, _ = textblock(32, ty, msg, sz(15, fs), sz(22, fs), t["ink"], maxw)
    o = f'<rect x="16" y="{y}" width="328" height="{mh}" rx="22" fill="{t["mist"]}"/>' + blk
    if action:
        ay = (y + mh - 48) if stacked else y + (mh - 48) / 2
        o += text(344 - act_w / 2, ay + 24 + sz(5.5, fs), action, sz(15, fs), t["text"], 600, anchor="middle")
        marks.target(344 - act_w, ay, act_w, 48, n_action, side="l")
    if n:
        marks.call(n, 16, y + 10)
    return o, y


def collage_cells(n, li, x, y, w, h, g=3):
    cells = LAYOUTS[n][li][1]
    out = []
    for (cx, cy, cw, ch) in cells:
        out.append((x + cx * w + (g / 2 if cx > 0 else 0), y + cy * h + (g / 2 if cy > 0 else 0),
                    cw * w - (g / 2 if cx > 0 else 0) - (g / 2 if cx + cw < 0.999 else 0),
                    ch * h - (g / 2 if cy > 0 else 0) - (g / 2 if cy + ch < 0.999 else 0)))
    return out


def rounded_group(x, y, w, h, r, inner):
    _clip[0] += 1
    cid = f"c{_clip[0]}"
    return (f'<clipPath id="{cid}"><rect x="{x:.2f}" y="{y:.2f}" width="{w:.2f}" height="{h:.2f}" rx="{r}"/></clipPath>'
            f'<g clip-path="url(#{cid})">{inner}</g>')


def mini_collage(n, li, order, x, y, w, h, r):
    inner = f'<rect x="{x}" y="{y}" width="{w}" height="{h}" fill="#FFFFFF"/>'
    for k, (cx, cy, cw, ch) in enumerate(collage_cells(n, li, x, y, w, h, g=1.5)):
        inner += photo(order[k], cx, cy, cw, ch)
    return rounded_group(x, y, w, h, r, inner)


def picker(t, fs, n, sel, y, marks, n_mark, order):
    """F1: every tile is the user's photos in that layout. Selected = 2 dp ink ring + held sphere."""
    k = len(LAYOUTS[n])
    tile, gap = 56, 14
    total = k * tile + (k - 1) * gap
    x = (W - total) / 2 if total <= 328 else 16
    o = []
    for j in range(k):
        o.append(mini_collage(n, j, order, x, y, tile, tile, 8))
        if j == sel:
            o.append(f'<rect x="{x-4}" y="{y-4}" width="{tile+8}" height="{tile+8}" rx="11" fill="none" stroke="{t["ink"]}" stroke-width="2"/>')
            o.append(sphere(x + tile + 1, y - 1, 12, t["fill"]))
        marks.target(x + 4, y + 4, 48, 48, n_mark if j == (1 if sel == 0 else 0) else None)
        x += tile + gap
    return "".join(o)


def collage_page(t, fs, n, li=0, state=None, marks=None, order=None):
    order = order or list(range(n))
    o = [f'<rect width="{W}" height="{H}" fill="{t["ground"]}"/>']
    tb, top = topbar(t, fs, "Collage", marks, 1)
    o.append(tb)
    if state == "saving":
        bot, by = progress_row(t, fs, f"Saving collage, {min(3,n)} of {n}", marks, 4, min(3, n) / n)
    else:
        bot, by = save_button(t, fs, "Free up space" if state == "error" else "Save", marks,
                              4 if state != "error" else 5, disabled=state == "drag-over")
    o.append(bot)
    floor = by
    msg = ""
    if state == "error":
        msg, floor = message_line(t, fs, "Not saved: 3 MB free, 9 MB needed.", by, marks, 4, "Retry", 6)
    if state == "cancelled":
        msg, floor = message_line(t, fs, "Cancelled. Nothing was saved.", by, marks, 4)
    pk_y = floor - G - 56
    hint = state in (None, "drag-before")
    hint_h = sz(20, fs) if hint else 0
    area_top = top + G
    area_bot = pk_y - G - (hint_h + G / 2 if hint else 0)
    ah = area_bot - area_top
    cw, ch = 328, 328 * 4 / 3
    if ch > ah:
        ch, cw = ah, ah * 3 / 4
    cx0, cy0 = (W - cw) / 2, area_top + (ah - ch) / 2
    dis = ' opacity="0.5"' if state == "saving" else ""
    cells = collage_cells(n, li, cx0, cy0, cw, ch)
    inner = f'<rect x="{cx0}" y="{cy0}" width="{cw}" height="{ch}" fill="#FFFFFF"/>'
    lifted = None
    for k, (x, y, w, h) in enumerate(cells):
        pid = order[k]
        if state == "drag-over" and k == 1:
            inner += f'<rect x="{x}" y="{y}" width="{w}" height="{h}" fill="{t["mist"]}"/>'
            lifted = (pid, x, y, w, h)
            continue
        inner += photo(pid, x, y, w, h)
        if state == "drag-over" and k == 3:
            inner += f'<rect x="{x}" y="{y}" width="{w}" height="{h}" fill="{t["fill"]}" opacity="0.42"/>'
            inner += sphere(x + w / 2, y + h / 2, 40, t["fill"]) + icon("swap", x + w / 2 - 12, y + h / 2 - 12, "#FFFFFF")
            marks.call(3, x + w - 12, y + h - 12)
    o.append(f'<g{dis}>' + rounded_group(cx0, cy0, cw, ch, RADIUS, inner) + '</g>')
    if lifted:
        pid, x, y, w, h = lifted
        dx, dy = (cells[3][0] - x) * 0.3, (cells[3][1] - y) * 0.3
        s = 1.06
        nx, ny = x + dx - w * (s - 1) / 2, y + dy - h * (s - 1) / 2
        o.append(f'<rect x="{nx+2}" y="{ny+6}" width="{w*s}" height="{h*s}" rx="{RADIUS}" fill="rgba(0,0,0,0.28)"/>')
        o.append(photo(pid, nx, ny, w * s, h * s, RADIUS))
        o.append(f'<circle cx="{nx+w*s*0.55}" cy="{ny+h*s*0.55}" r="20" fill="rgba(90,95,122,0.35)" stroke="#FFFFFF" stroke-width="1.5"/>')
        marks.call(2, nx + 10, ny + 10)
    if state == "drag-before":
        x, y, w, h = cells[1]
        o.append(f'<circle cx="{x+w*0.5}" cy="{y+h*0.5}" r="20" fill="rgba(90,95,122,0.35)" stroke="#FFFFFF" stroke-width="1.5"/>')
        marks.call(2, x + w * 0.5 + 24, y + h * 0.5 - 18)
    if state == "after":
        marks.call(2, cells[1][0] + 12, cells[1][1] + 12)
        marks.call(3, cells[3][0] + 12, cells[3][1] + 12)
    if state not in ("drag-before", "drag-over", "after", "saving"):
        marks.call(2, cx0 + 12, cy0 + 12)
    if hint:
        hy = cy0 + ch + G / 2
        o.append(text(W / 2, hy + hint_h * 0.75, "Hold a photo to move it", sz(14, fs), t["ink2"], 400, anchor="middle"))
        if state is None:
            marks.call(5 if n else 5, W / 2 + tw("Hold a photo to move it", sz(14, fs)) / 2 + 14, hy + hint_h * 0.45)
    o.append(f'<g{dis}>' + picker(t, fs, n, li, pk_y, marks, 3 if state in (None, "cancelled") else None, order) + '</g>')
    o.append(msg)
    return "".join(o)


GIF_PORTRAIT = [1, 3, 17, 7, 11, 14, 5, 9, 0, 2, 12, 6]
GIF_LANDSCAPE = [0, 4, 2, 6, 10, 12, 15, 1, 3, 5, 7, 9]


def gif_page(t, fs, n, state=None, marks=None, speed=0.5, frames=None):
    frames = frames or GIF_PORTRAIT
    o = [f'<rect width="{W}" height="{H}" fill="{t["ground"]}"/>']
    tb, top = topbar(t, fs, "GIF", marks, 1)
    o.append(tb)
    if state == "saving":
        bot, by = progress_row(t, fs, f"Saving GIF, 7 of {n}", marks, 5, 7 / n)
    else:
        bot, by = save_button(t, fs, "Save", marks, 5)
    o.append(bot)
    lab_h, end_h = sz(22, fs), sz(20, fs)
    sb_h = lab_h + 48 + end_h
    sy = by - G - sb_h
    dis = ' opacity="0.5"' if state == "saving" else ""
    o.append(f'<g{dis}>')
    o.append(text(16, sy + lab_h * 0.76, "Speed", sz(15, fs), t["ink"], 600))
    o.append(text(344, sy + lab_h * 0.76, f"{speed:g} s per photo", sz(15, fs), t["ink2"], 400, anchor="end"))
    ty = sy + lab_h + 24
    frac = (1.0 - speed) / 0.9
    tx0, tx1 = 28, 332
    kx = tx0 + (tx1 - tx0) * frac
    o.append(f'<rect x="{tx0}" y="{ty-2}" width="{tx1-tx0}" height="4" rx="2" fill="{t["track"]}"/>')
    o.append(f'<rect x="{tx0}" y="{ty-2}" width="{kx-tx0}" height="4" rx="2" fill="{t["fill"]}"/>')
    o.append(sphere(kx, ty, 22, t["fill"]))
    marks.target(kx - 24, ty - 24, 48, 48, 4)
    o.append(text(16, sy + lab_h + 48 + end_h * 0.76, "Slower", sz(14, fs), t["ink2"]))
    o.append(text(344, sy + lab_h + 48 + end_h * 0.76, "Faster", sz(14, fs), t["ink2"], anchor="end"))
    # F2: preview + strip are one group that takes the height between header and Speed, centred in it
    strip_h, strip_gap = 48, 20        # 20 = 12 dp gap + 8 dp for the sphere above the current frame
    area_top, area_bot = top + G, sy - G
    a = SCENES[frames[0]][0]
    pw = 328
    ph = pw / a
    maxph = area_bot - area_top - strip_gap - strip_h
    if ph > maxph:
        ph, pw = maxph, maxph * a
    gh = ph + strip_gap + strip_h
    py = area_top + (area_bot - area_top - gh) / 2
    px = (W - pw) / 2
    cur = 6
    o.append(photo(frames[cur], px, py, pw, ph, RADIUS))
    marks.call(2, px + 12, py + 12)
    fy = py + ph + strip_gap
    fw = 36
    for k in range(n):
        x = 16 + (fw + 2) * k
        if x > 344:
            break
        op = "1" if k == cur else "0.55"
        o.append(f'<g opacity="{op}">' + photo(frames[k % len(frames)], x, fy, fw, 48, 4) + '</g>')
    cx = 16 + (fw + 2) * cur + fw / 2
    o.append(sphere(cx, fy - 9, 8, t["fill"]))
    marks.call(3, 16 + (fw + 2) * cur + fw + 4, fy + 24)
    if (fw + 2) * n > 328:
        o.append(f'<linearGradient id="fade" x1="0" x2="1"><stop offset="0" stop-color="{t["ground"]}" stop-opacity="0"/>'
                 f'<stop offset="1" stop-color="{t["ground"]}"/></linearGradient><rect x="312" y="{fy}" width="48" height="48" fill="url(#fade)"/>')
    o.append('</g>')
    return "".join(o)


def viewer(fs, kind, marks):
    o = [f'<rect width="{W}" height="{H}" fill="#000000"/>']
    o.append(icon("back", 16, STATUS + 16, "#FFFFFF"))
    marks.target(4, STATUS + 4, 48, 48, 1)
    slab_h = max(64, sz(11, fs) + 48)
    sy = H - NAV - 12 - slab_h
    fy = sy - 12 - 44
    pv_top, pv_bot = STATUS + 64, fy - 20
    order = [0, 3, 2, 1]
    if kind == "collage":
        ch = pv_bot - pv_top
        cw = ch * 3 / 4
        if cw > 360:
            cw = 360
            ch = cw * 4 / 3
        x0, y0 = (W - cw) / 2, pv_top + (pv_bot - pv_top - ch) / 2
        inner = f'<rect x="{x0}" y="{y0}" width="{cw}" height="{ch}" fill="#FFFFFF"/>'
        for k, (x, y, w, h) in enumerate(collage_cells(4, 0, x0, y0, cw, ch)):
            inner += photo(order[k], x, y, w, h)
        o.append(inner)
    else:
        a = SCENES[GIF_PORTRAIT[0]][0]
        ph = pv_bot - pv_top
        pw = ph * a
        o.append(photo(GIF_PORTRAIT[6], (W - pw) / 2, pv_top, pw, ph))
    marks.call(2, 30, pv_top + 20)
    # filmstrip scrolled so the new item is centred; older items follow to the right
    cx0 = W / 2 - 18
    for k in range(6):
        x = cx0 + 38 * k
        if k == 0:
            o.append(f'<rect x="{x-2}" y="{fy-2}" width="40" height="48" rx="6" fill="#FFFFFF"/>')
            if kind == "collage":
                o.append(mini_collage(4, 0, order, x, fy, 36, 44, 4))
            else:
                o.append(photo(GIF_PORTRAIT[0], x, fy, 36, 44, 4))
            o.append(sphere(x + 18, fy - 10, 8, "#8C9BFF", halo=False))
        else:
            o.append(photo(k + 6, x, fy, 36, 44, 4))
    o.append(f'<rect x="12" y="{sy}" width="336" height="{slab_h}" rx="24" fill="#3448E0"/>')
    acts = [("Edit", "edit"), ("Favourite", "heart"), ("Share", "share"), ("Delete", "delete"), ("More", "more")]
    cw = 328 / len(acts)
    for k, (lab, ic) in enumerate(acts):
        cx = 16 + cw * k + cw / 2
        o.append(icon(ic, cx - 12, sy + slab_h / 2 - 18, "#FFFFFF"))
        o.append(text(cx, sy + slab_h / 2 + 10 + sz(11, fs) * 0.8, lab, sz(11, fs), "#FFFFFF", 400, anchor="middle"))
    marks.call(3, W / 2 + 40, fy - 12)
    return "".join(o)



# ---------------------------------------------------------------- frame catalogue
COMMON_FS = "200 % font, drawn with Android 14+ non-linear scaling (small text doubles, large text less: the 22 sp title lands near 37 sp). The page grows only where text is (top bar, Save, progress, messages); the preview flexes smaller so Save stays fixed above the navigation inset."

TAPS_COLLAGE = "Long-press a photo (enter selection) · tap 3 more photos · More (1) · Create (2) · Collage (3) · Save (4) = four taps after selecting."
TAPS_GIF = "More (1) · Create (2) · GIF (3) · Save (4)."


def add(fid, title, theme, fs, taps, notes, draw):
    FRAMES.append(dict(id=fid, title=title, theme=theme, fs=fs, taps=taps, notes=notes, draw=draw))


SEL_NOTES_MORE = [
    "1 More on the existing selection pill (Share, Delete, Add to album, More). Unchanged pill; 48 dp target shown.",
    "2 \"Create\" is one new item in the existing More menu, directly after Favourite. Shown only for 2 to 50 selected photos; with 1, or 51 or more, or any video in the selection, the item is absent (no disabled row). If ONE-9 #1226 moves More first, Create keeps its item and position there.",
    "3 The ordered pick numbers (held sphere, 2 dp white halo) are the order of photos in the collage cells and GIF frames.",
]


def build_catalogue():
    for theme, fs, suffix in [("light", 1, ""), ("dark", 1, "-dark"), ("light", 2, "-font200")]:
        add(f"01-more-menu{suffix}", "Selection, More menu with Create (4 photos)", theme, fs, TAPS_COLLAGE, SEL_NOTES_MORE + ([
            "200 % font: the menu widens to 280 dp and rows grow; the existing pill keeps one line per label (maxLines 1, so \"Add to album\" ends in an ellipsis as it does on main today; not changed by this unit)."] if fs == 2 else []),
            lambda t, fs, m: more_menu(t, fs, 4, m))
        add(f"02-create-sheet-2to6{suffix}", "Create sheet, 2 to 6 photos (4 selected)", theme, fs, TAPS_COLLAGE, [
            "1 The selection stays visible and intact behind the scrim; pick numbers 1 to 4 remain. Swipe down, tap the scrim or Back closes the sheet and returns to the same selection.",
            "2 Sheet: shared View-sheet style (22 dp top radius, mist surface, handle). Title \"Create\" (Funnel Sans 600, 18/24 sp).",
            "3 Collage row first: its thumbnail is the default layout already filled with the selected photos (visual first, no description line). Whole row is the 48 dp+ target (72 dp tall).",
            "4 GIF row second: thumbnail stacks the first three picks. Tap opens the GIF page.",
            "Sheet bottom padding = navigation inset + 16 dp. No Cancel button: the sheet is a chooser (One Atlas: a sheet to choose).",
        ], lambda t, fs, m: create_sheet(t, fs, 4, m))
    add("03-create-sheet-7to50", "Create sheet, 7 to 50 photos (12 selected)", "light", 1, TAPS_GIF, [
        "1 12 photos selected: a collage takes at most 6, so the Collage row is hidden, not disabled. Only GIF shows.",
        "3 GIF is the only row; it still needs one tap (no auto-skip), so the sheet means the same thing at every count.",
        "Outside 2 to 50 photos (1, or 51 and more) Create is not in More at all; a selection with a video also hides it (video-to-GIF is out of this unit).",
    ], lambda t, fs, m: create_sheet(t, fs, 12, m))
    col_notes = {
        2: "2 photos: Side by side (default), Stacked, Large and small.",
        3: "3 photos: One over two (default), One beside two, Three rows, Three columns.",
        4: "4 photos: Two by two (default), One over three, One beside three, Four rows.",
        5: "5 photos: Two over three (default), One beside four, Three over two.",
        6: "6 photos: Two by three (default), Three by two, Two over four.",
    }
    for n in [2, 3, 4, 5, 6]:
        for theme, fs, suffix in ([("light", 1, ""), ("dark", 1, "-dark"), ("light", 2, "-font200")] if n == 4 else [("light", 1, "")]):
            add(f"04-collage-{n}{suffix}", f"Collage page, {n} photos, default layout", theme, fs, TAPS_COLLAGE, [
                "1 Back arrow (48 dp): returns to the Create sheet over the same selection; nothing is written, so no Discard dialog (One Atlas: no dialog for an undoable step).",
                "2 Photo-first preview: exactly what Save writes. It takes all the height between the header and the controls, centred, with one 16 dp spacing between preview, caption, picker and Save. On screen it has the same 12 dp corners as the GIF preview and no outer line; the saved JPEG stays square-cornered, 2160 x 2880 px, with white inner gaps (1 % of width). Each cell centre-crops its photo; photo k goes into cell k in pick order.",
                "5 First open only: one quiet caption under the canvas, \"Hold a photo to move it\" (Funnel Sans 14 sp, ink-secondary). It goes away after the first swap and does not come back. No banner, no dialog.",
                "3 Layout picker: each tile is the user's own photos in that layout, in the current order. Only layouts with exactly " + str(n) + " cells. " + col_notes[n] + " Order: by family, then least crop loss for these photos. Selected = 2 dp ring in ink plus the held sphere (Quiet Frame forbids lapis as a thin outline, so the ring is ink and the sphere carries the lapis). 56 dp tiles, 48 dp targets, row centred when it fits, scrolls sideways when it does not.",
                "4 Save (primary, lapis fill) fixed 16 dp above the navigation inset at every font size.",
                "Title \"Collage\": compact page header, Funnel Display 700 22/28 sp brand-text. Deviation from the 38/44 screen title, so the preview keeps the space (a task page, not a home screen).",
            ] + ([COMMON_FS] if fs == 2 else []),
                lambda t, fs, m, n=n: collage_page(t, fs, n, 0, None, m))
    add("05-swap-before", "Swap: long-press a cell (4 photos)", "light", 1, "Optional: long-press cell 2, drag to cell 4, release. Taps still four.", [
        "2 Long-press (400 ms) on a cell lifts it; a plain tap does nothing (no accidental swap).",
        "TalkBack: each cell is \"Photo 2 of 4\" with custom actions \"Swap photo 2 with photo 1\", \"... with photo 3\", \"... with photo 4\". No drag needed.",
    ], lambda t, fs, m: collage_page(t, fs, 4, 0, "drag-before", m))
    add("06-swap-drag-over", "Swap: dragging over the destination", "light", 1, "Same gesture, mid-drag.", [
        "2 Source photo lifts 6 % with a shadow and follows the finger (200 ms lift; cut when Remove animations is on). Its slot shows the mist surface.",
        "3 Destination under the finger: lapis field at 42 % plus a held sphere with the swap glyph. Only one destination lights at a time.",
        "4 Save is dimmed only while the finger is down; releasing outside any cell cancels the drag and the photo returns.",
    ], lambda t, fs, m: collage_page(t, fs, 4, 0, "drag-over", m))
    add("07-swap-after", "Swap: after release", "light", 1, "Result of the swap.", [
        "2 3 Photos of cells 2 and 4 have traded places; the others did not move. Only the preview changed; no source file is touched.",
        "TalkBack announces \"Swapped photo 2 with photo 4\". The pick numbers in the selection behind are unchanged (the collage keeps its own order).",
        "Changing the layout keeps the current photo order.",
    ], lambda t, fs, m: collage_page(t, fs, 4, 0, "after", m, order=[0, 3, 2, 1]))
    for theme, fs, suffix in [("light", 1, ""), ("dark", 1, "-dark"), ("light", 2, "-font200")]:
        add(f"08-gif-preview{suffix}", "GIF page, 12 photos, preview with Speed", theme, fs, TAPS_GIF, [
            "1 Back arrow: returns to the Create sheet over the same selection.",
            "2 Preview loops the frames as content (frame 7 of 12 shown), 12 dp corners. Frame shape follows photo 1 (here portrait 3:4); other photos are centre-cropped to it; this is exactly what Save writes. Preview and strip are one group that takes all the height between the header and Speed, centred in it. With Remove animations on, the preview shows frame 1 still and a Play control (48 dp) instead of looping.",
            "3 Frame strip sits directly under the preview, in pick order: the current frame carries the held sphere above it, the others are at 55 %. Scrolls sideways for up to 50 frames; tapping a frame shows it.",
            "4 Speed: one slider, value shown as \"0.5 s per photo\", ends \"Slower\" (1 s) and \"Faster\" (0.1 s), steps of 0.1 s. The thumb is the held sphere; 48 dp target. TalkBack: \"Speed, 0.5 seconds per photo, slider\".",
            "5 Save fixed 16 dp above the navigation inset. Writes a .gif, longest side 720 px by default.",
        ] + ([COMMON_FS] if fs == 2 else []), lambda t, fs, m: gif_page(t, fs, 12, None, m))
    add("08-gif-preview-landscape", "GIF page, photo 1 is landscape", "light", 1, TAPS_GIF, [
        "2 When photo 1 is landscape the frame is 4:3. Preview and strip stay one group, centred in the height between the header and Speed, so the strip sits directly under the preview and the space is shared above and below the group, not left as one void.",
        "3 Frame strip directly under the preview; held sphere above the current frame.",
        "4 5 Speed and Save do not move.",
    ], lambda t, fs, m: gif_page(t, fs, 12, None, m, frames=GIF_LANDSCAPE))
    for theme, fs, suffix in [("light", 1, ""), ("dark", 1, "-dark"), ("light", 2, "-font200")]:
        add(f"09-saving-collage{suffix}", "Saving collage, progress and Cancel", theme, fs, "After Save (tap 4).", [
            "1 Back arrow stays live and means Cancel.",
            "4 Save turns into the held-sphere progress line: the sphere climbs the arc beside \"Saving collage, 3 of 6\" style count (photos drawn). Cancel sits in the same line, 48 dp, right.",
            "Work runs off the main thread. The file is written as a pending MediaStore item (IS_PENDING=1) and only published at the end; Cancel, a failure or the process dying deletes the pending row, so no partial file or ghost tile is left.",
            "Preview and picker dim to 50 % and ignore touches while saving.",
        ] + ([COMMON_FS] if fs == 2 else []), lambda t, fs, m: collage_page(t, fs, 6, 0, "saving", m))
    add("10-saving-gif", "Saving GIF, progress and Cancel", "light", 1, "After Save (tap 4).", [
        "5 Same progress line as the collage: \"Saving GIF, 7 of 12\" counts encoded frames. Cancel right, 48 dp; Back also cancels.",
        "Same pending-write rule: nothing appears in Pictures until the GIF is complete.",
    ], lambda t, fs, m: gif_page(t, fs, 12, "saving", m))
    for kind in ["collage", "gif"]:
        add(f"11-saved-{kind}", f"Saved: viewer opens the new {kind}", "dark", 1, "Automatic after saving; no extra tap.", [
            "1 Back from the viewer returns to Pictures, scrolled to the new item at the top of today. The selection has ended (the task is done).",
            "2 The new " + ("JPEG" if kind == "collage" else ".gif") + " is a new item saved beside the newest source photo (same folder); every source photo is unchanged.",
            "3 Standard viewer: black ground, lapis-lit slab (#3448E0), filmstrip with the #8C9BFF sphere above the new item. No toast or banner.",
        ] + (["The .gif animates here once ANIM-1 #1590 (PR #1723) lands; before that it shows its first frame."] if kind == "gif" else []),
            lambda t, fs, m, kind=kind: viewer(fs, kind, m))
    for theme, fs, suffix in [("light", 1, ""), ("dark", 1, "-dark"), ("light", 2, "-font200")]:
        add(f"12-error-low-storage{suffix}", "Error: not enough space", theme, fs, "Free up space (1 tap), Retry, or Back.", [
            "4 One message line (shared message host, mist, 22 dp radius) with the real reason and numbers: \"Not saved: 3 MB free, 9 MB needed.\" Other failures show their own original reason the same way, with Retry only.",
            "5 Primary becomes \"Free up space\": it opens Atlas Clean up > Storage (ONE_ATLAS.md). Coming back with Back returns to this page with layout and order intact.",
            "6 \"Retry\" stays available as a text button in the message line (48 dp) and runs Save again with the same layout and order.",
            "Nothing was written (pending row deleted). The configuration and the selection behind are intact.",
        ] + ([COMMON_FS] if fs == 2 else []), lambda t, fs, m: collage_page(t, fs, 4, 0, "error", m))
    add("13-cancelled", "Cancelled", "light", 1, "After Cancel during saving.", [
        "4 Message line \"Cancelled. Nothing was saved.\" for 4 s (longer when the system accessibility timeout asks for it); then it goes away on its own.",
        "Layout, photo order and selection are exactly as before Save. Save is ready again.",
    ], lambda t, fs, m: collage_page(t, fs, 4, 0, "cancelled", m))


# ---------------------------------------------------------------- render
LEGEND = [
    (MAGENTA, "dashed", "48 dp touch target (drawn as the real hit area)"),
    (MAGENTA, "hatch", "system inset band: status 36 dp, gesture nav 24 dp (drawn values; build reads WindowInsets)"),
    (MAGENTA, "dot", "numbered callout, see notes"),
]


def notes_column(f):
    o = []
    x = NOTE_X
    y = 70
    o.append(text(x, y, "CREATE-1 · " + f["id"], 30, "#0E1030", 700, "Funnel Display"))
    y += 52
    for ln in wrap(f["title"], 34, 840, "Funnel Display"):
        o.append(text(x, y, ln, 34, "#2639C9", 700, "Funnel Display"))
        y += 44
    y += 8
    meta = f"Theme {f['theme']} · font {int(f['fs']*100)} % · S24+ 1080 x 2340 px = 360 x 780 dp at 3x"
    o.append(text(x, y, meta, 24, "#5A5F7A"))
    y += 44
    for ln in wrap("Tap path: " + f["taps"], 26, 840):
        o.append(text(x, y, ln, 26, "#0E1030", 600))
        y += 36
    y += 16
    for note in f["notes"]:
        lines = wrap(note, 26, 820)
        for k, ln in enumerate(lines):
            o.append(text(x, y, ln, 26, "#0E1030"))
            y += 36
        y += 14
    y = max(y + 20, 2340 - 330)
    o.append(f'<line x1="{x}" y1="{y-30}" x2="{x+840}" y2="{y-30}" stroke="#DADDEA" stroke-width="2"/>')
    o.append(f'<rect x="{x}" y="{y-14}" width="36" height="22" fill="none" stroke="{MAGENTA}" stroke-width="2.4" stroke-dasharray="9 6"/>')
    o.append(text(x + 52, y + 4, "48 dp touch target (real hit area)", 24, "#0E1030"))
    y += 40
    o.append(f'<rect x="{x}" y="{y-14}" width="36" height="22" fill="url(#hatchN)"/>')
    o.append(text(x + 52, y + 4, "system inset: status 36 dp, nav 24 dp (drawn values;", 24, "#0E1030"))
    y += 32
    o.append(text(x + 52, y + 4, "the build reads WindowInsets)", 24, "#0E1030"))
    y += 40
    o.append(f'<circle cx="{x+18}" cy="{y-4}" r="14" fill="{MAGENTA}"/>' + text(x + 18, y + 4, "1", 18, "#FFFFFF", 700, anchor="middle"))
    o.append(text(x + 52, y + 4, "callout, matches the numbered note", 24, "#0E1030"))
    y += 48
    for ln in wrap("Synthetic placeholders only. Design proposal drawn from main fbeb4d4 tokens (QUIET_FRAME.md, ONE_ATLAS.md, SamsungSelectionChrome.kt); not a render of app code. Samsung-specific behaviour: unverified.", 22, 840):
        o.append(text(x, y, ln, 22, "#5A5F7A"))
        y += 30
    return "".join(o)


def render(f):
    _clip[0] = 0
    t = THEMES[f["theme"]]
    marks = Marks()
    body = f["draw"](t, f["fs"], marks)
    defs = scene_defs()
    hatchN = ('<pattern id="hatchN" width="12" height="12" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">'
              '<rect width="12" height="12" fill="rgba(224,33,138,0.06)"/>'
              f'<line x1="0" y1="0" x2="0" y2="12" stroke="{MAGENTA}" stroke-opacity="0.35" stroke-width="2"/></pattern>')
    ins = insets(t) if f["theme"] == "light" or "saved" not in f["id"] else insets(THEMES["dark"])
    svg = (f'<svg xmlns="http://www.w3.org/2000/svg" width="{SHEET_W}" height="2340" viewBox="0 0 {SHEET_W} 2340">'
           f'<defs>{defs}{hatchN}</defs>'
           f'<rect width="{SHEET_W}" height="2340" fill="#FAFAFC"/>'
           f'<clipPath id="phone"><rect width="1080" height="2340"/></clipPath>'
           f'<g clip-path="url(#phone)"><g transform="scale({SCALE})">{body}{ins}{marks.svg()}</g></g>'
           f'<rect x="0.5" y="0.5" width="1079" height="2339" fill="none" stroke="#B9BCCB"/>'
           f'{notes_column(f)}</svg>')
    with open(os.path.join(OUT, f["id"] + ".svg"), "w") as fh:
        fh.write(svg)


build_catalogue()
for f in FRAMES:
    render(f)
print(len(FRAMES), "frames")
with open(os.path.join(OUT, "frames.txt"), "w") as fh:
    fh.write("\n".join(f["id"] + "\t" + f["title"] for f in FRAMES) + "\n")
