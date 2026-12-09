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
SCENES = [
    (4/3, "#7FB3E8", "#E8F1FA", "#FFD36B", "#4F8A5B", "#2F5D3A", None),
    (3/4, "#F2A365", "#FBE3C4", "#FFF1B8", "#8C5A7A", "#4D3352", None),
    (16/9, "#5C7CBF", "#BFD4F2", None, "#6E8B9A", "#3E5664", "#4A79A8"),
    (1.0, "#2E2A5C", "#8A6FB0", "#F6E7A1", "#1F1D3D", "#121027", None),
    (4/3, "#9ED2C6", "#E9F6F2", "#FFFFFF", "#C9A86A", "#8D6E3F", "#3E8E9E"),
    (3/4, "#F5C6CB", "#FFF0F2", "#FF9AA2", "#7FA36B", "#4E6E45", None),
    (4/3, "#B8C6DB", "#F5F7FA", None, "#8A9BB0", "#5C6B80", "#6C8EAD"),
    (3/4, "#FFB347", "#FFE5B4", "#FFF5D6", "#A0522D", "#5E2F17", None),
    (1.0, "#87CEEB", "#E0F6FF", "#FFE066", "#3CB371", "#2E8B57", None),
    (16/9, "#41295A", "#2F0743", "#FFC371", "#1B1B2F", "#0B0B16", "#2A2A5A"),
    (4/3, "#C2E9FB", "#E8F8FF", "#FFFFFF", "#9BC1BC", "#5D8A85", "#4C9BB8"),
    (3/4, "#D4A5A5", "#F7E1D7", "#FFF8E7", "#6B705C", "#3F4238", None),
    (4/3, "#A1C4FD", "#C2E9FB", "#FFF3B0", "#6A994E", "#386641", None),
    (1.0, "#FBC2EB", "#A6C1EE", None, "#7D5BA6", "#4B3B6E", None),
    (3/4, "#84FAB0", "#D8FFE8", "#FFFFFF", "#2D6A4F", "#1B4332", None),
    (4/3, "#FFDEE9", "#B5FFFC", "#FFD6A5", "#9A8C98", "#4A4E69", "#5FA8D3"),
    (16/9, "#F6D365", "#FDA085", "#FFFFFF", "#B5651D", "#6F3B10", None),
    (1.0, "#89F7FE", "#66A6FF", "#FFFFFF", "#3A6EA5", "#1C3D63", "#264D73"),
]


def scene_defs():
    out = []
    for i, (a, s1, s2, sun, h1, h2, water) in enumerate(SCENES):
        vw, vh = 100 * a, 100
        g = [f'<linearGradient id="sky{i}" x1="0" y1="0" x2="0" y2="1">'
             f'<stop offset="0" stop-color="{s1}"/><stop offset="1" stop-color="{s2}"/></linearGradient>']
        body = [f'<rect width="{vw:.1f}" height="{vh}" fill="url(#sky{i})"/>']
        if sun:
            body.append(f'<circle cx="{vw*(0.25+0.5*((i*37)%10)/10):.1f}" cy="{28+(i%3)*6}" r="{9+(i%4)*2}" fill="{sun}"/>')
        y1 = 58 + (i % 5) * 3
        body.append(f'<path d="M0 {y1} Q{vw*0.3:.1f} {y1-22} {vw*0.55:.1f} {y1-4} T{vw:.1f} {y1-12} V{vh} H0Z" fill="{h1}"/>')
        y2 = 74 + (i % 4) * 2
        if water:
            body.append(f'<rect y="{y2}" width="{vw:.1f}" height="{vh-y2}" fill="{water}"/>')
            body.append(f'<rect y="{y2+4}" x="{vw*0.2:.1f}" width="{vw*0.3:.1f}" height="1.2" fill="#FFFFFF" opacity="0.5"/>')
        else:
            body.append(f'<path d="M0 {y2} Q{vw*0.4:.1f} {y2-14} {vw:.1f} {y2-2} V{vh} H0Z" fill="{h2}"/>')
        out.append("".join(g) + f'<symbol id="ph{i}" viewBox="0 0 {vw:.1f} {vh}">' + "".join(body) + '</symbol>')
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
    bar_h = max(60, 26 * fs + 20)
    o.append(f'<circle cx="29" cy="{STATUS+bar_h/2-6}" r="11" fill="{t["fill"]}" opacity="0"/>')
    o.append(f'<circle cx="29" cy="{STATUS+bar_h/2-6}" r="11" fill="none" stroke="{t["ink2"]}" stroke-width="2"/>')
    o.append(text(29, STATUS + bar_h / 2 - 6 + 11 + 11 * fs, "All", 11 * fs, t["ink2"], 400, anchor="middle"))
    o.append(text(60, STATUS + bar_h / 2 + 8 * fs, f"{n_sel} selected", 22 * fs, t["ink"], 600))
    top = STATUS + bar_h
    o.append(text(16, top + 22 * fs, "Today", 16 * fs, t["ink"], 600))
    top += 32 * fs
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
    ph = max(60, 11 * fs + 44)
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
        lab_s = lab if tw(lab, 11 * fs) < cw - 4 else lab.split(" ")[0] + "…"
        o.append(text(cx, y + ph / 2 + 10 + 11 * fs * 0.8, lab_s, 11 * fs, t["ink"], 400, anchor="middle"))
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
    ih = max(48, 22 * fs + 20)
    mh = ih * len(items) + 16
    mx, my = 348 - mw, pill_y - 8 - mh
    sh = '<rect x="{0}" y="{1}" width="{2}" height="{3}" rx="8" fill="rgba(14,16,48,0.16)"/>'.format(mx, my + 3, mw, mh) if t["shadow"] else ""
    o += p + sh + f'<rect x="{mx}" y="{my}" width="{mw}" height="{mh}" rx="8" fill="{t["menu"]}"/>'
    for k, it in enumerate(items):
        iy = my + 8 + ih * k
        o += text(mx + 16, iy + ih / 2 + 5 * fs, it, 15 * fs, t["ink"], 600 if it == "Create" else 400)
        if it == "Create":
            marks.target(mx, iy, mw, ih, 2, side="l")
    marks.call(3, tiles[0][1] + 40, tiles[0][2] + 8)
    return o


def create_sheet(t, fs, n_sel, marks):
    o, tiles = selection_screen(t, fs, n_sel, marks, dim=True)
    rows = [("Collage", "collage"), ("GIF", "gif")] if n_sel <= 6 else [("GIF", "gif")]
    rh = max(72, 22 * fs + 32)
    title_h = 24 * fs
    sh = 16 + 4 + 16 + title_h + 8 + rh * len(rows) + 16 + NAV
    sy = H - sh
    o += (f'<path d="M0 {sy+22} Q0 {sy} 22 {sy} H{W-22} Q{W} {sy} {W} {sy+22} V{H} H0Z" fill="{t["mist"]}"/>'
          f'<rect x="{W/2-16}" y="{sy+16}" width="32" height="4" rx="2" fill="{t["ink2"]}" opacity="0.5"/>')
    o += text(24, sy + 36 + title_h * 0.76, "Create", 18 * fs, t["ink"], 600)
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
        o += text(88, y + rh / 2 + 5 * fs, lab, 16 * fs, t["ink"], 600)
        marks.target(0, y, W, rh, 3 + k if n_sel <= 6 else 3, side="r")
    marks.call(1, W - 20, STATUS + 30)
    marks.call(2, 24 + tw("Create", 18 * fs) + 18, sy + 36 + title_h * 0.5)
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
    bh = max(56, 28 * fs + 20)
    c = t["ink"]
    o = icon("back", 16, STATUS + bh / 2 - 12, c)
    marks.target(4, STATUS + (bh - 48) / 2, 48, 48, n_back, side="r")
    o += text(64, STATUS + bh / 2 + 8 * fs, title, 22 * fs, t["text"] if not dark else "#FFFFFF", 700, "Funnel Display")
    return o, STATUS + bh


def save_button(t, fs, label, marks, n=None, disabled=False):
    bh = max(52, 22 * fs + 26)
    y = H - NAV - 16 - bh
    op = ' opacity="0.38"' if disabled else ""
    o = (f'<g{op}><rect x="16" y="{y}" width="328" height="{bh}" rx="{bh/2}" fill="{t["fill"]}"/>'
         + text(180, y + bh / 2 + 5.5 * fs, label, 15 * fs, t["onb"], 600, anchor="middle") + '</g>')
    marks.target(16, y, 328, bh, n, side="l")
    return o, y


def progress_row(t, fs, label, marks, n_cancel, frac):
    cancel_w = max(88, tw("Cancel", 15 * fs) + 32)
    nl = len(wrap(label, 15 * fs, 328 - 64 - cancel_w))
    bh = max(64, 22 * fs * nl + 28)
    y = H - NAV - 16 - bh
    o = [f'<rect x="16" y="{y}" width="328" height="{bh}" rx="22" fill="{t["mist"]}"/>']
    # loading arc 48 dp: half circle, sphere at progress point
    cx, cy, r = 16 + 12 + 24, y + bh / 2 + 6, 18
    o.append(f'<path d="M{cx-r} {cy} A{r} {r} 0 0 1 {cx+r} {cy}" fill="none" stroke="{t["track"]}" stroke-width="2" stroke-linecap="round"/>')
    a = math.radians(180 + 180 * frac)
    o.append(f'<circle cx="{cx + r*math.cos(a):.2f}" cy="{cy + r*math.sin(a):.2f}" r="6" fill="{t["fill"]}"/>')
    cancel_w = max(88, tw("Cancel", 15 * fs) + 32)
    blk, hh = textblock(16 + 64, y + (bh - 22 * fs * len(wrap(label, 15 * fs, 328 - 64 - cancel_w))) / 2,
                        label, 15 * fs, 22 * fs, t["ink"], 328 - 64 - cancel_w)
    o.append(blk)
    o.append(text(344 - cancel_w / 2, y + bh / 2 + 5.5 * fs, "Cancel", 15 * fs, t["text"], 600, anchor="middle"))
    marks.target(344 - cancel_w, y + (bh - 48) / 2, cancel_w, 48, n_cancel, side="l")
    return "".join(o), y


def message_line(t, fs, msg, bottom, marks, n=None):
    maxw = 328 - 32
    lines = wrap(msg, 15 * fs, maxw)
    mh = 22 * fs * len(lines) + 28
    y = bottom - 12 - mh
    blk, _ = textblock(32, y + 14, msg, 15 * fs, 22 * fs, t["ink"], maxw)
    o = f'<rect x="16" y="{y}" width="328" height="{mh}" rx="22" fill="{t["mist"]}"/>' + blk
    if n:
        marks.call(n, 16, y + mh / 2)
    return o, y


def collage_cells(n, li, x, y, w, h):
    cells = LAYOUTS[n][li][1]
    g = 3
    out = []
    for (cx, cy, cw, ch) in cells:
        out.append((x + cx * w + (g / 2 if cx > 0 else 0), y + cy * h + (g / 2 if cy > 0 else 0),
                    cw * w - (g / 2 if cx > 0 else 0) - (g / 2 if cx + cw < 0.999 else 0),
                    ch * h - (g / 2 if cy > 0 else 0) - (g / 2 if cy + ch < 0.999 else 0)))
    return out


def picker(t, fs, n, sel, y, marks, n_mark):
    o = []
    x = 16
    for k, (name, cells) in enumerate(LAYOUTS[n]):
        o.append(f'<rect x="{x}" y="{y}" width="56" height="56" rx="8" fill="{t["fill"] if k == sel else t["mist"]}"/>')
        for (cx, cy, cw, ch) in cells:
            fill = "rgba(255,255,255,0.92)" if k == sel else t["ink2"]
            op = "1" if k == sel else "0.45"
            o.append(f'<rect x="{x+8+cx*40+1:.2f}" y="{y+8+cy*40+1:.2f}" width="{cw*40-2:.2f}" height="{ch*40-2:.2f}" rx="1.5" fill="{fill}" opacity="{op}"/>')
        if k == sel:
            o.append(sphere(x + 52, y + 4, 12, t["fill"]))
        marks.target(x + 4, y + 4, 48, 48, n_mark if k == (1 if sel == 0 else 0) else None)
        x += 64
    return "".join(o)


def collage_page(t, fs, n, li=0, state=None, marks=None, order=None):
    o = [f'<rect width="{W}" height="{H}" fill="{t["ground"]}"/>']
    tb, top = topbar(t, fs, "Collage", marks, 1)
    o.append(tb)
    if state == "saving":
        bot, by = progress_row(t, fs, f"Saving collage, {min(3,n)} of {n}", marks, 4, min(3, n) / n)
    else:
        bot, by = save_button(t, fs, "Retry" if state == "error" else "Save", marks, 4 if state != "error" else 5,
                              disabled=state in ("drag-over",))
    o.append(bot)
    pk_y = by - 16 - 56
    msg = ""
    if state == "error":
        msg, my = message_line(t, fs, "Not saved: 3 MB free, 9 MB needed.", by, marks, 4)
        pk_y = my - 12 - 56
    if state == "cancelled":
        msg, my = message_line(t, fs, "Cancelled. Nothing was saved.", by, marks, 4)
        pk_y = my - 12 - 56
    pv_top, pv_bot = top + 8, pk_y - 16
    avail_h = pv_bot - pv_top
    cw = 328
    ch = cw * 4 / 3
    if ch > avail_h:
        ch = avail_h
        cw = ch * 3 / 4
    cx0, cy0 = (W - cw) / 2, pv_top + (avail_h - ch) / 2
    dis = ' opacity="0.5"' if state == "saving" else ""
    o.append(f'<g{dis}>')
    o.append(f'<rect x="{cx0-0.5}" y="{cy0-0.5}" width="{cw+1}" height="{ch+1}" fill="#FFFFFF"/>')
    cells = collage_cells(n, li, cx0, cy0, cw, ch)
    order = order or list(range(n))
    lifted = None
    for k, (x, y, w, h) in enumerate(cells):
        pid = order[k]
        if state == "drag-over" and k == 1:
            o.append(f'<rect x="{x}" y="{y}" width="{w}" height="{h}" fill="{t["mist"]}"/>')
            lifted = (pid, x, y, w, h)
            continue
        o.append(photo(pid, x, y, w, h))
        if state == "drag-over" and k == 3:
            o.append(f'<rect x="{x}" y="{y}" width="{w}" height="{h}" fill="{t["fill"]}" opacity="0.42"/>')
            o.append(sphere(x + w / 2, y + h / 2, 40, t["fill"]))
            o.append(icon("swap", x + w / 2 - 12, y + h / 2 - 12, "#FFFFFF"))
            marks.call(3, x + w - 10, y + 10)
    o.append('</g>')
    if lifted:
        pid, x, y, w, h = lifted
        dx, dy = (cells[3][0] - x) * 0.3, (cells[3][1] - y) * 0.3
        s = 1.06
        nx, ny = x + dx - w * (s - 1) / 2, y + dy - h * (s - 1) / 2
        o.append(f'<rect x="{nx+2}" y="{ny+6}" width="{w*s}" height="{h*s}" rx="8" fill="rgba(0,0,0,0.28)"/>')
        o.append(photo(pid, nx, ny, w * s, h * s, 8))
        o.append(f'<circle cx="{nx+w*s*0.55}" cy="{ny+h*s*0.55}" r="20" fill="rgba(90,95,122,0.35)" stroke="#FFFFFF" stroke-width="1.5"/>')
        marks.call(2, nx + 8, ny + 8)
    if state == "drag-before":
        x, y, w, h = cells[1]
        o.append(f'<circle cx="{x+w*0.5}" cy="{y+h*0.5}" r="20" fill="rgba(90,95,122,0.35)" stroke="#FFFFFF" stroke-width="1.5"/>')
        marks.call(2, x + w * 0.5 + 24, y + h * 0.5 - 18)
    if state == "after":
        x, y, w, h = cells[1]
        marks.call(2, x + 10, y + 10)
        x, y, w, h = cells[3]
        marks.call(3, x + 10, y + 10)
    if state not in ("drag-before", "drag-over", "after", "saving"):
        marks.call(2, cx0 + 10, cy0 + 10)
    o.append(f'<g{dis}>' + picker(t, fs, n, li, pk_y, marks, 3 if state in (None, "cancelled") else None) + '</g>')
    o.append(msg)
    return "".join(o)


def gif_page(t, fs, n, state=None, marks=None, speed=0.5):
    o = [f'<rect width="{W}" height="{H}" fill="{t["ground"]}"/>']
    tb, top = topbar(t, fs, "GIF", marks, 1)
    o.append(tb)
    if state == "saving":
        bot, by = progress_row(t, fs, f"Saving GIF, 7 of {n}", marks, 5, 7 / n)
    else:
        bot, by = save_button(t, fs, "Save", marks, 5)
    o.append(bot)
    # speed block
    lab_h = 22 * fs
    end_h = 20 * fs
    sb_h = lab_h + 48 + end_h
    sy = by - 16 - sb_h
    dis = ' opacity="0.5"' if state == "saving" else ""
    o.append(f'<g{dis}>')
    o.append(text(16, sy + lab_h * 0.76, "Speed", 15 * fs, t["ink"], 600))
    val = f"{speed:g} s per photo"
    o.append(text(344, sy + lab_h * 0.76, val, 15 * fs, t["ink2"], 400, anchor="end"))
    ty = sy + lab_h + 24
    frac = (1.0 - speed) / (1.0 - 0.1)  # 1.0 s (slow, left) .. 0.1 s (fast, right)
    tx0, tx1 = 28, 332
    kx = tx0 + (tx1 - tx0) * frac
    o.append(f'<rect x="{tx0}" y="{ty-2}" width="{tx1-tx0}" height="4" rx="2" fill="{t["track"]}"/>')
    o.append(f'<rect x="{tx0}" y="{ty-2}" width="{kx-tx0}" height="4" rx="2" fill="{t["fill"]}"/>')
    o.append(sphere(kx, ty, 22, t["fill"]))
    marks.target(kx - 24, ty - 24, 48, 48, 4)
    o.append(text(16, sy + lab_h + 48 + end_h * 0.76, "Slower", 14 * fs, t["ink2"]))
    o.append(text(344, sy + lab_h + 48 + end_h * 0.76, "Faster", 14 * fs, t["ink2"], anchor="end"))
    # filmstrip
    fy = sy - 16 - 48
    cur = 6
    fw = 36
    start = 16
    for k in range(n):
        x = start + (fw + 2) * k
        if x > 344:
            break
        op = "1" if k == cur else "0.55"
        o.append(f'<g opacity="{op}">' + photo(k, x, fy, fw, 48, 4) + '</g>')
    cx = start + (fw + 2) * cur + fw / 2
    o.append(sphere(cx, fy - 8, 8, t["fill"], halo=True))
    marks.call(3, start + (fw + 2) * cur + fw + 4, fy + 24)
    if (fw + 2) * n > 328:
        o.append(f'<linearGradient id="fade" x1="0" x2="1"><stop offset="0" stop-color="{t["ground"]}" stop-opacity="0"/>'
                 f'<stop offset="1" stop-color="{t["ground"]}"/></linearGradient><rect x="312" y="{fy}" width="48" height="48" fill="url(#fade)"/>')
    # preview: frame shape follows photo 1 (aspect 4/3); others centre-cropped
    pv_top, pv_bot = top + 8, fy - 24
    ah = pv_bot - pv_top
    a = SCENES[0][0]
    pw = 328
    phh = pw / a
    if phh > ah:
        phh = ah
        pw = phh * a
    px, py = (W - pw) / 2, pv_top + (ah - phh) / 2
    o.append(photo(cur, px, py, pw, phh, 8))
    marks.call(2, px + 10, py + 10)
    o.append('</g>')
    return "".join(o)


def viewer(fs, kind, marks):
    t = THEMES["dark"]
    o = [f'<rect width="{W}" height="{H}" fill="#000000"/>']
    o.append(icon("back", 16, STATUS + 16, "#FFFFFF"))
    marks.target(4, STATUS + 4, 48, 48, 1)
    slab_h = max(64, 11 * fs + 48)
    sy = H - NAV - 12 - slab_h
    fy = sy - 12 - 44
    pv_top, pv_bot = STATUS + 64, fy - 20
    if kind == "collage":
        ch = pv_bot - pv_top
        cw = ch * 3 / 4
        if cw > 360:
            cw = 360
            ch = cw * 4 / 3
        x0, y0 = (W - cw) / 2, pv_top + (pv_bot - pv_top - ch) / 2
        o.append(f'<rect x="{x0}" y="{y0}" width="{cw}" height="{ch}" fill="#FFFFFF"/>')
        for k, (x, y, w, h) in enumerate(collage_cells(4, 0, x0, y0, cw, ch)):
            o.append(photo([0, 3, 2, 1][k], x, y, w, h))
    else:
        a = SCENES[0][0]
        pw, ph = 360, 360 / a
        o.append(photo(6, 0, pv_top + (pv_bot - pv_top - ph) / 2, pw, ph))
    marks.call(2, 30, pv_top + 20)
    # filmstrip: new item first (today, newest), sphere above, 2 dp white ring
    for k in range(9):
        x = 16 + 38 * k
        if k == 0:
            o.append(f'<rect x="{x-2}" y="{fy-2}" width="40" height="48" rx="6" fill="#FFFFFF"/>')
            if kind == "collage":
                o.append(f'<rect x="{x}" y="{fy}" width="36" height="44" rx="4" fill="#FFFFFF"/>')
                for j, (cx, cy, cw, ch) in enumerate(collage_cells(4, 0, x, fy, 36, 44)):
                    o.append(photo([0, 3, 2, 1][j], cx, cy, cw, ch))
            else:
                o.append(photo(6, x, fy, 36, 44, 4))
            o.append(sphere(x + 18, fy - 10, 8, "#8C9BFF", halo=False))
        else:
            o.append(photo(k + 3, x, fy, 36, 44, 4))
    # lapis-lit slab
    o.append(f'<rect x="12" y="{sy}" width="336" height="{slab_h}" rx="24" fill="#3448E0"/>')
    acts = [("Edit", "edit"), ("Favourite", "heart"), ("Share", "share"), ("Delete", "delete"), ("More", "more")]
    cw = 328 / len(acts)
    for k, (lab, ic) in enumerate(acts):
        cx = 16 + cw * k + cw / 2
        o.append(icon(ic, cx - 12, sy + slab_h / 2 - 18, "#FFFFFF"))
        lab_s = lab if tw(lab, 11 * fs) < cw - 2 else lab[:4] + "…"
        o.append(text(cx, sy + slab_h / 2 + 10 + 11 * fs * 0.8, lab_s, 11 * fs, "#FFFFFF", 400, anchor="middle"))
    marks.call(3, 30, sy - 10)
    return "".join(o)


# ---------------------------------------------------------------- frame catalogue
COMMON_FS = "200 % font: every sp size doubles; the page grows only where text is (top bar, Save, progress, messages); the preview flexes smaller so Save stays fixed above the navigation inset."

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
                "2 Photo-first preview: exactly what Save writes. 3:4 portrait canvas, 3 dp white gaps (saved JPEG 2160 x 2880 px, gaps 1 % of width, white in both themes). Each cell centre-crops its photo; photo k goes into cell k in pick order.",
                "3 Layout picker: only layouts with exactly " + str(n) + " cells. " + col_notes[n] + " Order: by family, then least crop loss for these photos. Selected layout = lapis field + held sphere. 56 dp tiles, 48 dp targets; scrolls sideways if it does not fit.",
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
            "2 Preview loops the frames as content (frame 7 of 12 shown). Frame shape follows photo 1; other photos are centre-cropped to it; this is exactly what Save writes. With Remove animations on, the preview shows frame 1 still and a Play control (48 dp) instead of looping.",
            "3 Frame strip in pick order: the current frame carries the held sphere above it, the others are at 55 %. Scrolls sideways for up to 50 frames; tapping a frame shows it.",
            "4 Speed: one slider, value shown as \"0.5 s per photo\", ends \"Slower\" (1 s) and \"Faster\" (0.1 s), steps of 0.1 s. The thumb is the held sphere; 48 dp target. TalkBack: \"Speed, 0.5 seconds per photo, slider\".",
            "5 Save fixed 16 dp above the navigation inset. Writes a .gif, longest side 720 px by default.",
        ] + ([COMMON_FS] if fs == 2 else []), lambda t, fs, m: gif_page(t, fs, 12, None, m))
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
        add(f"12-error-low-storage{suffix}", "Error: not enough space", theme, fs, "Retry (1 tap) or Back.", [
            "4 One message line (shared message host, mist, 22 dp radius) with the real reason and numbers: \"Not saved: 3 MB free, 9 MB needed.\" Other failures show their own original reason the same way.",
            "5 The primary button reads \"Retry\" and runs Save again with the same layout and order. Back keeps its meaning.",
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
