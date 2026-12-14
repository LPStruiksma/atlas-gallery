#!/usr/bin/env python3
"""PINCH-ALL (#1643): pre-build design frames for pinch-to-resize on People, Albums and the picker grids.

Answers the BLOCKING design preflight r3a
(https://github.com/LPStruiksma/atlas-gallery/issues/1643#issuecomment-7574647473): annotated S24+ 1080 x 2340
frames of every pinch step, light and dark plus 200% font, each step with its View-sheet twin, in the
Editorial look (docs/design/EDITORIAL.md). Helpers follow docs/design/trash-1-preflight/make_frames.py.

The phone is 1080 x 2340 px (360 x 780 dp at 3x) on the left; notes are in the column on the right. Magenta
is annotation only (finger points and the focal mark on the pinch frames). Photos: Lorem Picsum stock
(Unsplash licence), see README.md. Names and counts are synthetic.

Run:  python3 make_frames.py frames   then   sh render.sh frames
"""
import html, os, sys

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.abspath(sys.argv[1] if len(sys.argv) > 1 else os.path.join(HERE, "frames"))
os.makedirs(OUT, exist_ok=True)
FONT_DIR = os.path.join(HERE, "..", "..", "..", "app", "src", "main", "res", "font")
PH = os.path.relpath(os.path.join(HERE, "photos"), OUT)

W, H, SCALE = 360, 780, 3
STATUS, NAV, SIDE = 36, 24, 20
CW = W - 2 * SIDE
NOTE_X, SHEET_W = 1140, 2040
MAGENTA = "#E0218A"
DATE_TAG = "Drawn 2026-12-14 for atlas-gallery #1643 (PINCH-ALL) · pre-build, not an app capture"

THEMES = {
    "light": dict(ground="#FBFBF8", rule="#E3E4EC", ink="#0E1030", ink2="#5A5F7A", text="#2639C9",
                  fill="#2639C9", sheet="#FBFBF8", scrim="#0E1030", scrim_a=0.36, chip="#EEEFF4",
                  noteground="#FFFFFF"),
    "dark": dict(ground="#000000", rule="#24263A", ink="#F2F3F8", ink2="#9AA0B8", text="#8C9BFF",
                 fill="#3448E0", sheet="#0B0C16", scrim="#000000", scrim_a=0.60, chip="#16182A",
                 noteground="#0B0C16"),
}

# People: portrait file, name, photo count. Sorted by count, as People home sorts today.
PEOPLE = [
    ("f1027a", "Sanne", 2184), ("f64a", "Mila", 1912), ("f1005a", "Daan", 1407), ("f823a", "Noor", 1066),
    ("f836a", "Amara Okonkwo-Bakker", 874), ("f838a", "Lieke", 812), ("f838b", "Fenna", 790),
    ("f832a", "Mei", 655), ("f237a", "Bo", 604), ("f996a", "Julia", 512), ("f978a", "Eva", 433),
    ("f804a", "Ruben", 388), ("f777a", "Femke", 341), ("f453a", "Tomás", 296), ("f1062a", "Otis", 255),
    ("f453b", "Jasper", 212), ("f513a", "Opa Henk", 198), ("f1001a", "Bram", 176), ("f1012a", "Thijs", 151),
    ("f1011a", "Isa", 133), ("f669a", "Sem", 120), ("f399a", "Lotte", 96), ("f169a", "Pip", 88),
    ("f342a", "Finn", 71), ("f338a", "Joris", 64), ("f65a", "Roos", 52), ("f395a", "Marco", 41),
]
PEOPLE_TOTAL = 214
HIDDEN = [("f395a", "Marco", 41), ("f65a", "Roos", 52), ("f338a", "Joris", 64), ("f342a", "Finn", 71),
          ("f169a", "Pip", 88), ("f399a", "Lotte", 96)]
ALBUMS = [
    ("santorini", "Camera", 8412), ("garda", "Favourites", 316), ("s-fjord", "Norway 2024", 642),
    ("s-valley", "Yosemite", 488), ("s-hills", "Isle of Skye", 371), ("s-cliff", "Dorset coast", 254),
    ("s-falls", "Waterfalls", 97), ("s-sand", "Beach days", 233), ("s-arches", "Sea arches", 58),
    ("s-canyon", "Red rocks", 141), ("s-pebbles", "Pebble beach", 36), ("s-river", "River hike", 122),
    ("s-waves", "Waves", 44), ("s-shore", "Shore walks", 77), ("s-steps", "Dune steps", 29),
    ("s-rocks", "Rock pools", 63), ("s-bay", "Bay trail", 85), ("s-coast", "From the air", 19),
]

# Step ladders. cols: (gap, name sp, count style, row gap, name lines)
PEOPLE_STEPS = {2: (16, 16, "long", 22, 2), 3: (12, 14, "long", 18, 2), 4: (10, 13, "short", 16, 1),
                5: (8, 12, None, 14, 1)}
PEOPLE_LABEL = {2: "Large", 3: "Medium", 4: "Small", 5: "Smallest"}
ALBUM_STEPS = {2: (16, 16, "long", 22, 2), 3: (12, 14, "long", 18, 2), 4: (10, 13, "short", 16, 1)}
ALBUM_LABEL = {2: "Large", 3: "Medium", 4: "Small"}


def esc(s):
    return html.escape(s, quote=True)


def sz(s, fs):
    """Android 14+ non-linear font scaling, approximated as in the TRASH-1 frames."""
    if fs == 1:
        return s
    k = min(1.0, max(0.0, (s - 14) / 16))
    return s * (fs - (fs - 1) * 0.6 * k)


_FONTS = {}


def tw(s, size, family="Funnel Sans", weight=400):
    from PIL import ImageFont
    key = (family, weight)
    if key not in _FONTS:
        fn = "funnel_display.ttf" if family == "Funnel Display" else "funnel_sans.ttf"
        f = ImageFont.truetype(os.path.join(FONT_DIR, fn), 100)
        f.set_variation_by_axes([weight])
        _FONTS[key] = f
    sp = -0.045 if family == "Funnel Display" and weight >= 700 else 0.0
    return (_FONTS[key].getlength(s) / 100 + sp * len(s)) * size


def text(x, y, s, size, fill, weight=400, family="Funnel Sans", anchor="start"):
    ls = ' letter-spacing="-0.045em"' if family == "Funnel Display" and weight >= 700 else ""
    return (f'<text x="{x:.2f}" y="{y:.2f}" font-family="{family}, sans-serif" font-size="{size:.2f}" '
            f'font-weight="{weight}" fill="{fill}" text-anchor="{anchor}"{ls}>{esc(s)}</text>')


def ellipsize(s, size, maxw, weight=400):
    if tw(s, size, weight=weight) <= maxw:
        return s
    while s and tw(s + "…", size, weight=weight) > maxw:
        s = s[:-1]
    return s.rstrip() + "…"


def hyphenate(word, size, maxw, weight):
    """Hyphens.Auto stand-in: break a word that cannot fit, keeping 3+ letters on each side."""
    for k in range(len(word) - 3, 2, -1):
        if tw(word[:k] + "-", size, weight=weight) <= maxw:
            return [word[:k] + "-", word[k:]]
    return [word]


def wrap(s, size, maxw, lines, weight=400):
    words, out, cur = [], [], ""
    for w_ in s.split(" "):
        words += hyphenate(w_, size, maxw, weight) if lines > 1 and tw(w_, size, weight=weight) > maxw else [w_]
    for w_ in words:
        t = cur + w_ if cur.endswith("-") else (cur + " " + w_).strip()
        if cur.endswith("-"):
            out.append(cur)
            cur = w_
        elif tw(t, size, weight=weight) <= maxw or not cur:
            cur = t
        else:
            out.append(cur)
            cur = w_
        continue
    out.append(cur)
    if len(out) > lines:
        out = out[:lines - 1] + [" ".join(out[lines - 1:])]
    out[-1] = ellipsize(out[-1], size, maxw, weight)
    return [ellipsize(l, size, maxw, weight) for l in out]


_ids = [0]


def uid(p):
    _ids[0] += 1
    return f"{p}{_ids[0]}"


def photo(name, x, y, w, h, r=4):
    """Photo cropped to fill (w, h) around its centre, never stretched."""
    from PIL import Image
    iw0, ih0 = Image.open(os.path.join(HERE, "photos", name + ".jpg")).size
    a = iw0 / ih0
    iw, ih = (w, w / a) if w / h > a else (h * a, h)
    cid = uid("c")
    return (f'<clipPath id="{cid}"><rect x="{x:.2f}" y="{y:.2f}" width="{w:.2f}" height="{h:.2f}" rx="{r}"/></clipPath>'
            f'<image clip-path="url(#{cid})" href="{PH}/{name}.jpg" x="{x + (w - iw) / 2:.2f}" '
            f'y="{y + (h - ih) / 2:.2f}" width="{iw:.2f}" height="{ih:.2f}" preserveAspectRatio="none"/>')


# ---------------------------------------------------------------- chrome
def status(t):
    c = t["ink"]
    return (text(SIDE, 24, "9:41", 13, c, 600) +
            f'<rect x="{W - 58}" y="15" width="20" height="10" rx="2.5" fill="none" stroke="{c}" stroke-width="1.2"/>'
            f'<rect x="{W - 56}" y="17" width="14" height="6" rx="1" fill="{c}"/>'
            f'<path d="M{W - 80} 25 l7 -10 l7 10 z" fill="{c}"/>')


def icon(kind, cx, cy, c):
    s = f'fill="none" stroke="{c}" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"'
    if kind == "back":
        return f'<path d="M{cx + 7} {cy} H{cx - 7} M{cx - 1} {cy - 6} L{cx - 7} {cy} L{cx - 1} {cy + 6}" {s}/>'
    if kind == "close":
        return f'<path d="M{cx - 7} {cy - 7} L{cx + 7} {cy + 7} M{cx + 7} {cy - 7} L{cx - 7} {cy + 7}" {s}/>'
    if kind == "search":
        return f'<circle cx="{cx - 2}" cy="{cy - 2}" r="6.5" {s}/><path d="M{cx + 3} {cy + 3} L{cx + 8} {cy + 8}" {s}/>'
    if kind == "view":  # the shared View entry (sliders)
        return (f'<path d="M{cx - 8} {cy - 5} H{cx + 8} M{cx - 8} {cy + 5} H{cx + 8}" {s}/>'
                f'<circle cx="{cx + 3}" cy="{cy - 5}" r="2.6" fill="{c}"/><circle cx="{cx - 3}" cy="{cy + 5}" r="2.6" fill="{c}"/>')
    if kind == "more":
        return "".join(f'<circle cx="{cx}" cy="{cy + d}" r="1.9" fill="{c}"/>' for d in (-6, 0, 6))
    return ""


def topbar(t, lead="back", actions=("search", "view", "more")):
    o = [icon(lead, 28, STATUS + 28, t["ink"])] if lead else []
    x = W - 28
    for a in reversed(actions):
        o.append(icon(a, x, STATUS + 28, t["ink"]))
        x -= 48
    return "".join(o)


def headline(t, fs, title, count, y_top, size=52):
    s = sz(size, fs)
    lines = wrap(title, s, CW - 20, 2, 700) if fs > 1 or tw(title, s, "Funnel Display", 700) > CW else [title]
    o, y = [], y_top
    for i, ln in enumerate(lines):
        y += s * (1.0 if i == 0 else 1.04)
        o.append(text(SIDE, y, ln, s, t["ink"], 700, "Funnel Display"))
    if count:
        cs = sz(22, fs)
        lw = tw(lines[-1], s, "Funnel Display", 700)
        if SIDE + lw + 10 + tw(count, cs, "Funnel Display", 500) <= W - SIDE:
            o.append(text(SIDE + lw + 10, y, count, cs, t["ink2"], 500, "Funnel Display"))
        else:
            y += cs * 1.3
            o.append(text(SIDE, y, count, cs, t["ink2"], 500, "Funnel Display"))
    y += 16
    o.append(f'<rect x="{SIDE}" y="{y:.2f}" width="{CW}" height="1" fill="{t["rule"]}"/>')
    return "".join(o), y + 1


def slab(t):
    y = H - NAV - 8 - 56
    fade = uid("g")
    return (f'<linearGradient id="{fade}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="{t["ground"]}" stop-opacity="0"/>'
            f'<stop offset="0.45" stop-color="{t["ground"]}" stop-opacity="1"/></linearGradient>'
            f'<rect x="0" y="{y - 40}" width="{W}" height="{H - y + 40}" fill="url(#{fade})"/>'
            f'<rect x="{SIDE}" y="{y}" width="248" height="56" rx="28" fill="{t["fill"]}"/>'
            + text(SIDE + 66, y + 33, "Pictures", 15, "#FFFFFF", 500, anchor="middle").replace('fill="#FFFFFF"', 'fill="#FFFFFF" fill-opacity="0.72"')
            + f'<rect x="{SIDE + 132}" y="{y + 6}" width="110" height="44" rx="22" fill="#FFFFFF" fill-opacity="0.18"/>'
            + text(SIDE + 187, y + 33, "Collections", 15, "#FFFFFF", 700, anchor="middle")
            + f'<circle cx="{W - SIDE - 28}" cy="{y + 28}" r="28" fill="{t["fill"]}"/>'
            + icon("search", W - SIDE - 27, y + 29, "#FFFFFF"))


def navpill(t):
    return f'<rect x="{W / 2 - 54}" y="{H - 12}" width="108" height="4" rx="2" fill="{t["ink"]}" fill-opacity="0.5"/>'


# ---------------------------------------------------------------- grids
def count_text(n, style, unit):
    if style == "long":
        return f"{n:,} {unit}"
    if style == "short":
        return f"{n:,}"
    return None


def grid(t, fs, items, cols, steps, y0, unit, clip_bottom, start=0, xf=""):
    gap, ns, cstyle, rgap, nlines = steps[cols]
    tile = (CW - (cols - 1) * gap) / cols
    nsz, csz = sz(ns, fs), sz(12, fs)
    o, y, i = [], y0, start
    cid = uid("g")
    o.append(f'<clipPath id="{cid}"><rect x="0" y="{y0 - 4}" width="{W}" height="{clip_bottom - y0 + 4}"/></clipPath><g clip-path="url(#{cid})"><g transform="{xf}">')
    rows = []
    while y < clip_bottom and i < len(items):
        row_h = 0
        for c in range(cols):
            if i >= len(items):
                break
            img, name, n = items[i]
            x = SIDE + c * (tile + gap)
            o.append(photo(img, x, y, tile, tile))
            ty = y + tile + 8
            for ln in wrap(name, nsz, tile, nlines, 600):
                ty += nsz * 1.05
                o.append(text(x, ty, ln, nsz, t["ink"], 600))
                ty += nsz * 0.25
            ct = count_text(n, cstyle, unit)
            if ct and tw(ct, csz) > tile:  # the long count never ellipsizes: it falls back to the number
                ct = count_text(n, "short", unit)
            if ct:
                ty += csz * 1.05
                o.append(text(x, ty, ellipsize(ct, csz, tile), csz, t["ink2"], 400))
            row_h = max(row_h, ty - y)
            i += 1
        rows.append((y, tile))
        y += row_h + rgap
    o.append("</g></g>")
    return "".join(o), rows, tile


# ---------------------------------------------------------------- notes column
def notes(t, title, sub, ladder, active, items, extra=""):
    o = [f'<rect x="1080" y="0" width="{SHEET_W - 1080}" height="{H * SCALE}" fill="{t["noteground"]}"/>',
         f'<rect x="1080" y="0" width="2" height="{H * SCALE}" fill="{t["rule"]}"/>']
    y = 120
    for ln in wrap(title, 54 / 1, 860 / 1, 3, 700):
        o.append(text(NOTE_X, y, ln, 54, t["ink"], 700, "Funnel Display"))
        y += 60
    o.append(text(NOTE_X, y + 4, sub, 26, t["ink2"], 500))
    y += 70
    if ladder:
        x = NOTE_X
        for s in ladder:
            on = s == active
            o.append(f'<rect x="{x}" y="{y}" width="120" height="84" rx="12" fill="{t["fill"] if on else "none"}" '
                     f'stroke="{t["fill"] if on else t["ink2"]}" stroke-width="2"/>')
            o.append(text(x + 60, y + 56, f"{s}", 40, "#FFFFFF" if on else t["ink2"], 700, "Funnel Display", "middle"))
            x += 140
        o.append(text(x + 4, y + 52, "across", 26, t["ink2"]))
        y += 140
    for k, it in enumerate(items, 1):
        o.append(f'<circle cx="{NOTE_X + 20}" cy="{y - 9}" r="20" fill="{MAGENTA}"/>')
        o.append(text(NOTE_X + 20, y, str(k), 22, "#FFFFFF", 700, anchor="middle"))
        for ln in wrap(it, 27, 800, 12):
            o.append(text(NOTE_X + 60, y, ln, 27, t["ink"]))
            y += 38
        y += 22
    o.append(extra)
    o.append(text(NOTE_X, H * SCALE - 60, DATE_TAG, 20, t["ink2"]))
    return "".join(o)


# ---------------------------------------------------------------- screens
def people_page(t, fs, cols, items=PEOPLE, title="People", count=f"{PEOPLE_TOTAL}", lead="back",
                actions=("search", "view", "more"), with_slab=True, head_size=52, tabs=None, xf=""):
    o = [f'<rect width="{W}" height="{H}" fill="{t["ground"]}"/>', status(t), topbar(t, lead, actions)]
    y = STATUS + 56
    hl, y = headline(t, fs, title, count, y - 6, head_size)
    o.append(hl)
    if tabs:
        ts = sz(15, fs)
        x = SIDE
        y += 8
        for k, tab in enumerate(tabs):
            on = k == 1
            o.append(text(x, y + 30, tab, ts, t["ink"] if on else t["ink2"], 700 if on else 500))
            wdt = tw(tab, ts, weight=700)
            if on:
                o.append(f'<rect x="{x}" y="{y + 40}" width="{wdt:.1f}" height="2" rx="1" fill="{t["fill"]}"/>')
            x += wdt + 28
        y += 48
        o.append(f'<rect x="0" y="{y}" width="{W}" height="1" fill="{t["rule"]}"/>')
    bottom = H - NAV - 8 - 56 - 8 if with_slab else H - NAV
    g, rows, tile = grid(t, fs, items, eff(cols, fs), PEOPLE_STEPS, y + 20, "photos", bottom, xf=xf)
    o.append(g)
    if with_slab:
        o.append(slab(t))
    o.append(navpill(t))
    return "".join(o), rows, tile


def albums_page(t, fs, cols, xf=""):
    o = [f'<rect width="{W}" height="{H}" fill="{t["ground"]}"/>', status(t),
         topbar(t, None, ("search", "view", "more"))]
    hl, y = headline(t, fs, "Albums", f"{len(ALBUMS)}", STATUS + 50)
    o.append(hl)
    g, rows, tile = grid(t, fs, ALBUMS, eff(cols, fs), ALBUM_STEPS, y + 20, "items", H - NAV - 8 - 56 - 8, xf=xf)
    o.append(g)
    o.append(slab(t))
    o.append(navpill(t))
    return "".join(o), rows, tile


def view_sheet(t, fs, labels, active, disabled=()):
    """The shared ONE-2 View sheet, Tile size section only (the only applicable section on these hosts)."""
    rows = [s for s in labels if s not in disabled]
    ls, ss = sz(16, fs), sz(13, fs)
    row_h = max(56, ls * 1.25 + ss * 1.3 + 18)
    ts = sz(32, fs)
    h = 24 + ts + 28 + sz(14, fs) * 1.4 + 12 + row_h * len(rows) + 24 + NAV
    y0 = H - h
    o = [f'<rect width="{W}" height="{H}" fill="{t["scrim"]}" fill-opacity="{t["scrim_a"]}"/>',
         f'<path d="M0 {y0 + 22} Q0 {y0} 22 {y0} H{W - 22} Q{W} {y0} {W} {y0 + 22} V{H} H0 Z" fill="{t["sheet"]}"/>',
         f'<rect x="{W / 2 - 16}" y="{y0 + 10}" width="32" height="4" rx="2" fill="{t["ink2"]}" fill-opacity="0.5"/>']
    y = y0 + 24 + ts
    o.append(text(SIDE, y, "View", ts, t["ink"], 700, "Funnel Display"))
    o.append(icon("close", W - 36, y - ts * 0.35, t["ink"]))
    y += 28 + sz(14, fs)
    o.append(text(SIDE, y, "Tile size", sz(14, fs), t["ink2"], 600))
    y += sz(14, fs) * 0.4 + 12
    for s in rows:
        on = s == active
        ty = y + (row_h - (ls * 1.25 + ss * 1.3)) / 2 + ls
        o.append(text(SIDE + 8, ty, labels[s], ls, t["ink"], 700 if on else 400))
        o.append(text(SIDE + 8, ty + ss * 1.35, f"{s} across", ss, t["ink2"]))
        cx, cy = W - SIDE - 20, y + row_h / 2
        if on:
            o.append(f'<circle cx="{cx}" cy="{cy}" r="12" fill="{t["fill"]}"/>'
                     f'<path d="M{cx - 5} {cy} l3.5 3.5 l6.5 -7" fill="none" stroke="#FFFFFF" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>')
        else:
            o.append(f'<circle cx="{cx}" cy="{cy}" r="11" fill="none" stroke="{t["ink2"]}" stroke-width="2"/>')
        y += row_h
    o.append(navpill(t))
    return "".join(o)


def pinch_marks(fx, fy, spread, outward=True):
    o = [f'<circle cx="{fx}" cy="{fy}" r="5" fill="none" stroke="{MAGENTA}" stroke-width="2"/>',
         f'<path d="M{fx - 9} {fy} H{fx + 9} M{fx} {fy - 9} V{fy + 9}" stroke="{MAGENTA}" stroke-width="1.5"/>']
    for d in (-1, 1):
        px, py = fx + d * spread * 0.7, fy + d * spread
        o.append(f'<circle cx="{px:.1f}" cy="{py:.1f}" r="15" fill="{MAGENTA}" fill-opacity="0.18" stroke="{MAGENTA}" stroke-width="2" stroke-dasharray="4 3"/>')
        ax, ay = (px + d * 14, py + d * 20) if outward else (px - d * 14, py - d * 20)
        o.append(f'<path d="M{px:.1f} {py:.1f} L{ax:.1f} {ay:.1f}" stroke="{MAGENTA}" stroke-width="2.5" marker-end="url(#arr)"/>')
    return "".join(o)


ARROW = (f'<defs><marker id="arr" viewBox="0 0 10 10" refX="5" refY="5" markerWidth="5" markerHeight="5" orient="auto-start-reverse">'
         f'<path d="M0 0 L10 5 L0 10 z" fill="{MAGENTA}"/></marker></defs>')


def sheet(name, t, phone, note):
    svg = (f'<svg xmlns="http://www.w3.org/2000/svg" width="{SHEET_W}" height="{H * SCALE}" viewBox="0 0 {SHEET_W} {H * SCALE}">'
           f'{ARROW}<g transform="scale({SCALE})"><clipPath id="phone"><rect width="{W}" height="{H}"/></clipPath>'
           f'<g clip-path="url(#phone)">{phone}</g></g>{note}</svg>')
    with open(os.path.join(OUT, name + ".svg"), "w") as f:
        f.write(svg)


# ---------------------------------------------------------------- scenes
VARIANTS = [("light", 1), ("dark", 1), ("light", 2), ("dark", 2)]


def tag(theme, fs):
    return theme + ("-font200" if fs == 2 else "")


def people_ladder(fs):
    return [2, 3] if fs >= 1.5 else [2, 3, 4, 5]


def eff(cols, fs):
    """Above 150% font the densest offered step is 3 across; a saved denser step shows as 3 and is kept."""
    return min(cols, 3) if fs >= 1.5 else cols


def album_ladder(fs):
    return [2, 3] if fs >= 1.5 else [2, 3, 4]


COMMON_PEOPLE = [
    "Pinch out makes portraits bigger, pinch in makes them smaller. The grid snaps to the next step once the fingers pass 1.25x or 0.8x, with the same light haptic tick as the photo grid (one tick per step, never more).",
    "The person under the fingers stays where it is: after the snap the grid scrolls so that tile keeps its screen position.",
    "The step is remembered for People home across restarts (its own preference key, separate from Albums and the photo grid).",
    "A pinch never opens a person: a tap is only a tap when one finger went down and up without a second pointer.",
]


def scene_people(cols):
    for theme, fs in VARIANTS:
        if fs == 2 and cols not in (3, 4):
            continue
        t = THEMES[theme]
        phone, _, tile = people_page(t, fs, cols)
        gap, ns, cstyle, _, nlines = PEOPLE_STEPS[cols]
        info = [f"{cols} across: portrait {tile:.0f} dp square, 4 dp corners (Editorial portraits are rounded squares). "
                f"Name Funnel Sans 600 {ns} sp, up to {nlines} line{'s' if nlines > 1 else ''}; "
                + ("count line '1,066 photos'." if cstyle == "long" else "count shortened to the number." if cstyle == "short"
                   else "the count line drops at this densest step; the name stays.")]
        if fs == 2 and cols > 3:
            info = ["200% font with a saved step of 4: above 150% font the densest step offered is 3 across, because at 4 and 5 across a "
                    "24 sp name no longer fits a column ('Ruben' becomes 'Ru…'). The grid shows 3 across; the saved 4 is kept and comes back when the font size drops."]
        elif fs == 2:
            info.append("200% font: 3 across is the densest step offered above 150% font, so names stay whole words. Pinching in at 3 gives no tick.")
        sheet(f"people-{cols}-{tag(theme, fs)}", t, phone,
              notes(t, f"People · {cols} across" if eff(cols, fs) == cols else f"People · saved {cols}, shown at 3",
                    f"{PEOPLE_LABEL[cols]} · {theme}{' · 200% font' if fs == 2 else ''}",
                    people_ladder(fs), eff(cols, fs), info + COMMON_PEOPLE))


def scene_people_view(cols):
    for theme, fs in VARIANTS:
        if fs == 2 and cols not in (3, 4):
            continue
        t = THEMES[theme]
        phone, _, _ = people_page(t, fs, cols)
        dis = (4, 5) if fs >= 1.5 else ()
        phone += view_sheet(t, fs, PEOPLE_LABEL, eff(cols, fs), dis)
        sheet(f"people-{cols}-view-{tag(theme, fs)}", t, phone,
              notes(t, f"People · View sheet twin", f"{PEOPLE_LABEL[cols]} selected · {theme}{' · 200% font' if fs == 2 else ''}",
                    people_ladder(fs), eff(cols, fs), [
                        "The accessible non-gesture route: the View action in the top bar opens the shared ONE-2 View sheet. On People it has one section, Tile size, with the same steps as the pinch.",
                        "Choosing a size applies at once behind the scrim; there is no Apply. Back, close, scrim or a downward drag close the sheet and focus returns to View.",
                        f"TalkBack: each row reads '{PEOPLE_LABEL[cols]}, {cols} across, selected, {eff(cols, fs) - 1} of {2 if fs >= 1.5 else 4}'. "
                        "The grid also offers 'Bigger' and 'Smaller' custom actions so a screen-reader user can change the step without opening the sheet.",
                    ] + (["200% font: Small and Smallest are left out (see the People 4 across 200% frame); a saved Small shows Medium selected until the font size drops. Rows grow with the text; the sheet scrolls if it ever exceeds the screen."] if fs == 2 else [])))


def scene_people_pinch():
    for theme, fs in VARIANTS[:2]:
        t = THEMES[theme]
        base, rows, tile = people_page(t, fs, 3)
        # Live scale 1.18x around the fingers' focal point (on Noor, row 2 column 1), before the snap to 2 across.
        fx, fy = SIDE + tile / 2, rows[1][0] + tile / 2
        k = 1.18
        phone, _, _ = people_page(t, fs, 3, xf=f"translate({fx:.2f} {fy:.2f}) scale({k}) translate({-fx:.2f} {-fy:.2f})")
        phone += pinch_marks(fx, fy, 46)
        sheet(f"people-pinch-3to2-{theme}", t, phone,
              notes(t, "People · pinching out from 3 to 2", f"mid-gesture · {theme}", [2, 3, 4, 5], 3, [
                  "While the fingers move, only the grid scales live around their midpoint (magenta cross), like the photo grid; the title, top bar and slab stay still. Nothing is re-laid out mid-gesture.",
                  "Past 1.25x the grid snaps to 2 across with one light tick. Releasing below the threshold springs back to 3 across with no tick.",
                  "Noor, under the fingers, is the anchor: in the 2 across result Noor's portrait keeps the same top edge on screen.",
                  "Scrolling with one finger is unchanged. A second finger landing mid-scroll stops the fling and starts the pinch.",
                  "Magenta marks are annotation only: finger points, direction, focal point.",
              ]))


COMMON_ALBUMS = [
    "Same gesture, thresholds and haptic tick as People and the photo grid. Albums keep their own remembered step.",
    "Long-press still starts reorder: a long-press needs one still finger for the long-press timeout, and a second finger cancels it and starts a pinch instead. During a drag-reorder, pinch is ignored.",
    "A pinch never opens an album, and the tile under the fingers stays in view after the snap.",
]


def scene_albums(cols):
    for theme, fs in VARIANTS:
        if fs == 2 and cols not in (2, 3):
            continue
        t = THEMES[theme]
        phone, _, tile = albums_page(t, fs, cols)
        gap, ns, cstyle, _, _ = ALBUM_STEPS[cols]
        sheet(f"albums-{cols}-{tag(theme, fs)}", t, phone,
              notes(t, f"Albums · {cols} across", f"{ALBUM_LABEL[cols]} · {theme}{' · 200% font' if fs == 2 else ''}",
                    album_ladder(fs), cols, [
                        f"{cols} across: cover {tile:.0f} dp square, 4 dp corners. Name Funnel Sans 600 {ns} sp; "
                        + ("count '642 items'" if cstyle == "long" else "count shortened to the number")
                        + ("; at 200% the count falls back to the number when '642 items' does not fit, and a long word is hyphenated over two lines." if fs == 2 else "."),
                        "Replaces the fixed GridCells.Adaptive(96 dp) grid. The ladder is in columns, so the result is the same on every S24+ and only grows in landscape.",
                    ] + COMMON_ALBUMS + ([
                        "Landscape and unfolded: each step keeps its tile width (2 -> 4, 3 -> 6, 4 -> 8 across on a 780 dp wide window) so a step means the same size everywhere.",
                    ] if fs == 1 else [])))


def scene_albums_view(cols):
    for theme, fs in VARIANTS:
        if fs == 2 and cols != 3:
            continue
        t = THEMES[theme]
        phone, _, _ = albums_page(t, fs, cols)
        phone += view_sheet(t, fs, ALBUM_LABEL, cols, (4,) if fs >= 1.5 else ())
        sheet(f"albums-{cols}-view-{tag(theme, fs)}", t, phone,
              notes(t, "Albums · View sheet twin", f"{ALBUM_LABEL[cols]} selected · {theme}{' · 200% font' if fs == 2 else ''}",
                    album_ladder(fs), cols, [
                        "View in the Albums top bar opens the shared View sheet with Tile size: Large, Medium, Small. If the host already shows a sort in View, Tile size is added below it as its own section.",
                        "Applies at once, no Apply; the pinch and the sheet write the same remembered step.",
                        "TalkBack: rows read with position and state, and the grid offers Bigger and Smaller custom actions.",
                    ] + (["200% font: Small (4 across) is left out, as on People: above 150% font 3 across is the densest step."] if fs == 2 else [])))


def scene_albums_pinch():
    for theme, fs in VARIANTS[:2]:
        t = THEMES[theme]
        base, rows, tile = albums_page(t, fs, 3)
        fx, fy = SIDE + tile / 2, rows[1][0] + tile / 2
        k = 0.86
        phone, _, _ = albums_page(t, fs, 3, xf=f"translate({fx:.2f} {fy:.2f}) scale({k}) translate({-fx:.2f} {-fy:.2f})")
        phone += pinch_marks(fx, fy, 30, outward=False)
        sheet(f"albums-pinch-3to4-{theme}", t, phone,
              notes(t, "Albums · pinching in from 3 to 4", f"mid-gesture · {theme}", [2, 3, 4], 3, [
                  "Pinch in scales the grid down live around the fingers. Past 0.8x it snaps to 4 across with one light tick.",
                  "At 4 across, a further pinch in does nothing and gives no tick; the ladder ends there. The same goes for pinching out at 2.",
                  "The album between the fingers (Yosemite) is the anchor and stays in view after the snap.",
                  "Magenta marks are annotation only.",
              ]))


def scene_merge():
    for theme, fs in VARIANTS:
        t = THEMES[theme]
        cols = 4
        phone, _, _ = people_page(t, fs, cols, items=PEOPLE[1:], title="Merge Sanne with", count=None,
                                  lead="close", actions=(), with_slab=False, head_size=32)
        sheet(f"merge-with-4-{tag(theme, fs)}", t, phone,
              notes(t, "Merge with · follows People", f"People step 4 · {theme}{' · 200% font' if fs == 2 else ''}",
                    people_ladder(fs), eff(cols, fs), [
                        "The Merge with picker (today GridCells.Fixed(3) in PersonPageScreen.kt) uses the People home step, read from the same preference. Here People is set to Small, so the picker is 4 across.",
                        "No gesture of its own: a pinch here would compete with the task (choose one person), and the step is already the user's choice from People.",
                        "Same tile, name and count rules per step as People home; Sanne herself is left out of the list as today.",
                        "Task page: the cross abandons the merge; no slab.",
                    ] + (["200% font: the saved People step 4 shows as 3 across here too, so names stay whole."] if fs == 2 else [])))


def scene_hidden():
    for theme, fs in VARIANTS[:2] + VARIANTS[2:3]:
        t = THEMES[theme]
        phone, _, _ = people_page(t, fs, 4, items=HIDDEN, title="Hidden", count=f"{len(HIDDEN)}",
                                  actions=("more",), with_slab=False, head_size=32)
        sheet(f"hidden-4-{tag(theme, fs)}", t, phone,
              notes(t, "Hidden people · follows People", f"People step 4 · {theme}{' · 200% font' if fs == 2 else ''}",
                    people_ladder(fs), eff(4, fs), [
                        "Hidden people use the People home step, as the Merge with picker does. No gesture of its own: the list is short and is a place you visit to unhide.",
                        "Same tile rules per step; at 5 across the count line drops here too.",
                    ]))


def scene_picker():
    for theme, fs in VARIANTS[:2] + VARIANTS[2:3]:
        t = THEMES[theme]
        phone, _, _ = people_page(t, fs, 4, title="Choose a photo", count=None, lead="close", actions=(),
                                  with_slab=False, head_size=32, tabs=["Pictures", "People"])
        sheet(f"picker-people-4-{tag(theme, fs)}", t, phone,
              notes(t, "Picker People tab · follows People", f"People step 4 · {theme}{' · 200% font' if fs == 2 else ''}",
                    people_ladder(fs), eff(4, fs), [
                        "The external picker (another app asked Atlas for a photo) shows its People tab at the People home step.",
                        "No gesture of its own and no View action: the picker is a short task, and the step travels from People.",
                        "If the picker opens before People home was ever pinched, the default step is 3 across, today's layout.",
                    ]))


def main():
    for c in (2, 3, 4, 5):
        scene_people(c)
        scene_people_view(c)
    scene_people_pinch()
    for c in (2, 3, 4):
        scene_albums(c)
        scene_albums_view(c)
    scene_albums_pinch()
    scene_merge()
    scene_hidden()
    scene_picker()
    print(len([f for f in os.listdir(OUT) if f.endswith(".svg")]), "frames")


if __name__ == "__main__":
    main()
