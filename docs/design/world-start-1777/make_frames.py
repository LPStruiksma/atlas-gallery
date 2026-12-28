#!/usr/bin/env python3
"""WORLD-START (#1777) pre-build design frames.

Draws annotated S24+ frames (1080 x 2340 px = 360 x 780 dp at 3x) as SVG.
The phone is drawn in dp inside scale(3); notes sit in a column to the right.
Photos: licence-clean Lorem Picsum / Unsplash stock in ./photos (ids in README).
Globe: land-points.json, a Fibonacci lattice of points inside Natural Earth
110m land (public domain), the same kind of bundled point set the build ships.

Run: python3 make_frames.py OUTDIR  (then node render.js OUTDIR FONTDIR)
"""
import html, json, math, os, sys

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = sys.argv[1] if len(sys.argv) > 1 else HERE
os.makedirs(OUT, exist_ok=True)
PHOTO_HREF = os.path.relpath(os.path.join(HERE, "photos"), OUT)

W, H = 360, 780            # dp
SCALE = 3
STATUS, NAV = 36, 24       # drawn inset values (dp); the build reads WindowInsets
NOTE_X = 1080 + 60
SHEET_W = 1080 + 60 + 880
MAGENTA = "#E0218A"

THEMES = {
    "light": dict(ground="#FFFFFF", mist="#F2F3F8", ink="#0E1030", ink2="#5A5F7A",
                  fill="#2639C9", text="#2639C9", onb="#FFFFFF", track="#DADDEA",
                  globe_in="#F4F5FA", globe_out="#E4E7F2", land="#5A5F7A", land_op=0.42,
                  chip="#FFFFFF", chip_ink="#0E1030", idle="#9AA0B8", shadow=True),
    "dark": dict(ground="#000000", mist="#14152A", ink="#F2F3F8", ink2="#9AA0B8",
                 fill="#3448E0", text="#8C9BFF", onb="#FFFFFF", track="#2E3150",
                 globe_in="#1A1D40", globe_out="#0A0B1C", land="#9AA0B8", land_op=0.50,
                 chip="#14152A", chip_ink="#F2F3F8", idle="#5A5F7A", shadow=False),
}

LAND = json.load(open(os.path.join(HERE, "land-points.json")))

# Synthetic place clusters (no real GPS). n = photos in the cluster.
PLACES = {
    "Amsterdam":  (52.37, 4.90, 2140, "164"),
    "Lisbon":     (38.72, -9.14, 610, "308"),
    "Lake Garda": (45.60, 10.60, 880, "10"),
    "Santorini":  (36.40, 25.40, 420, "49"),
    "Tuscany":    (43.30, 11.30, 300, "116"),
    "Dolomites":  (46.40, 11.80, 260, "287"),
    "London":     (51.50, -0.13, 190, "122"),
    "Porto":      (41.15, -8.61, 140, "244"),
    "Barcelona":  (41.39, 2.17, 120, "57"),
    "Copenhagen": (55.68, 12.57, 90, "188"),
    "Marrakech":  (31.63, -7.99, 80, "28"),
    "New York":   (40.71, -74.0, 160, "122"),
    "Reykjavik":  (64.15, -21.9, 60, "29"),
}
LON0, LAT0 = 6.0, 40.0     # globe view centre


# ---------------------------------------------------------------- helpers
def esc(s):
    return html.escape(s, quote=True)


def sz(s, fs):
    """Android 14+ non-linear font scaling, approximated: small sizes scale fully,
    large ones less (30 sp at 200 % lands near 42 sp, not 60)."""
    if fs == 1:
        return s
    k = min(1.0, max(0.0, (s - 14) / 16))
    return s * (fs - (fs - 1) * 0.6 * k)


def text(x, y, s, size, fill, weight=400, family="Funnel Sans", anchor="start", extra=""):
    return (f'<text x="{x:.2f}" y="{y:.2f}" font-family="{family}, sans-serif" font-size="{size:.2f}" '
            f'font-weight="{weight}" fill="{fill}" text-anchor="{anchor}" {extra}>{esc(s)}</text>')


def tw(s, size, family="Funnel Sans", weight=400):
    k = 0.52 if family == "Funnel Sans" else 0.47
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


def centred_block(y_top, s, size, line, fill, maxw, weight=400, family="Funnel Sans"):
    lines = wrap(s, size, maxw, family, weight)
    out = [text(W / 2, y_top + line * k + line * 0.74, ln, size, fill, weight, family, "middle")
           for k, ln in enumerate(lines)]
    return "".join(out), line * len(lines)


_ids = [0]


def uid(p):
    _ids[0] += 1
    return f"{p}{_ids[0]}"


def photo(pid, x, y, w, h, r=0):
    href = f"{PHOTO_HREF}/picsum-{pid}.jpg"
    img = (f'<image href="{href}" x="{x:.2f}" y="{y:.2f}" width="{w:.2f}" height="{h:.2f}" '
           f'preserveAspectRatio="xMidYMid slice"/>')
    if not r:
        return img
    cid = uid("c")
    return (f'<clipPath id="{cid}"><rect x="{x:.2f}" y="{y:.2f}" width="{w:.2f}" height="{h:.2f}" rx="{r}"/></clipPath>'
            f'<g clip-path="url(#{cid})">{img}</g>')


class Marks:
    def __init__(self):
        self.items, self.targets = [], []

    def target(self, x, y, w, h, n=None):
        self.targets.append((x, y, w, h))
        if n is not None:
            self.items.append((n, x + w, y))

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


def statusbar(t):
    o = [text(22, 24, "9:41", 14, t["ink"], 600)]
    x = W - 22
    o.append(f'<rect x="{x-22:.1f}" y="13" width="20" height="10" rx="2.5" fill="none" stroke="{t["ink"]}" stroke-width="1.2"/>')
    o.append(f'<rect x="{x-20:.1f}" y="15" width="13" height="6" rx="1.2" fill="{t["ink"]}"/>')
    o.append(f'<path d="M{x-44} 23 L{x-30} 23 L{x-30} 11 Z" fill="{t["ink"]}"/>')
    return "".join(o)


def insets():
    pid = uid("h")
    return (f'<defs><pattern id="{pid}" width="6" height="6" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">'
            f'<rect width="2" height="6" fill="{MAGENTA}" opacity="0.35"/></pattern></defs>'
            f'<rect x="0" y="0" width="{W}" height="{STATUS}" fill="url(#{pid})"/>'
            f'<rect x="0" y="{H-NAV}" width="{W}" height="{NAV}" fill="url(#{pid})"/>')


def gesture_handle(t):
    return f'<rect x="{W/2-54}" y="{H-14}" width="108" height="4" rx="2" fill="{t["ink"]}" opacity="0.55"/>'


# ---------------------------------------------------------------- globe
def project(lat, lon, cx, cy, R):
    p, l = math.radians(lat), math.radians(lon - LON0)
    p0 = math.radians(LAT0)
    cosc = math.sin(p0) * math.sin(p) + math.cos(p0) * math.cos(p) * math.cos(l)
    x = math.cos(p) * math.sin(l)
    y = math.cos(p0) * math.sin(p) - math.sin(p0) * math.cos(p) * math.cos(l)
    return cx + R * x, cy - R * y, cosc


def held_sphere(cx, cy, d, fill, halo="#FFFFFF", hw=1.5):
    return (f'<circle cx="{cx:.2f}" cy="{cy:.2f}" r="{d/2+hw:.2f}" fill="{halo}"/>'
            f'<circle cx="{cx:.2f}" cy="{cy:.2f}" r="{d/2:.2f}" fill="{fill}"/>')


def globe(t, cx, cy, R, lit, bloom=None, chips=(), chip_scale=1.0, marks=None, arc=None,
          arc_state="active"):
    """lit: list of place names already found. bloom: name lighting up now.
    arc: progress 0..1 or None (unknown total), drawn as a track under the globe."""
    gid = uid("g")
    o = [f'<defs><radialGradient id="{gid}" cx="42%" cy="36%" r="70%">'
         f'<stop offset="0" stop-color="{t["globe_in"]}"/><stop offset="1" stop-color="{t["globe_out"]}"/>'
         f'</radialGradient></defs>',
         f'<circle cx="{cx}" cy="{cy}" r="{R}" fill="url(#{gid})"/>']
    if t["shadow"]:
        o.append(f'<circle cx="{cx}" cy="{cy}" r="{R-0.5}" fill="none" stroke="{t["track"]}" stroke-width="1"/>')
    dots = []
    for lat, lon in LAND:
        x, y, c = project(lat, lon, cx, cy, R)
        if c <= 0.02:
            continue
        op = t["land_op"] * (0.35 + 0.65 * c)
        dots.append(f'<circle cx="{x:.1f}" cy="{y:.1f}" r="0.95" fill-opacity="{op:.2f}"/>')
    o.append(f'<g fill="{t["land"]}">' + "".join(dots) + "</g>")
    # place clusters
    pos = {}
    for name in lit:
        lat, lon, n, _ = PLACES[name]
        x, y, c = project(lat, lon, cx, cy, R)
        if c <= 0.05:
            continue
        pos[name] = (x, y)
        d = 4.5 + 3.2 * math.log10(max(n, 10)) - 3.2
        d = max(4.5, min(d * R / 140, 10))
        if name == bloom:
            bid = uid("b")
            o.append(f'<defs><radialGradient id="{bid}"><stop offset="0" stop-color="{t["fill"]}" stop-opacity="0.55"/>'
                     f'<stop offset="1" stop-color="{t["fill"]}" stop-opacity="0"/></radialGradient></defs>'
                     f'<circle cx="{x:.2f}" cy="{y:.2f}" r="{d*2.6:.2f}" fill="url(#{bid})"/>')
        o.append(held_sphere(x, y, d, t["fill"], halo=t["ground"] if t is THEMES["light"] else "#FFFFFF",
                             hw=1.4 if t is THEMES["light"] else 1.2))
    # photo chips: (name, dx, dy) offset of chip anchor from place
    for (name, side, dy) in chips:
        if name not in pos:
            continue
        x, y = pos[name]
        s = chip_scale
        fs = sz(13, s)
        ph = 26 * min(s, 1.3)
        h = max(ph + 6, fs * 1.5 + 8)
        w = ph + 6 + 8 + tw(name, fs, weight=600) + 10
        cxp = x + 9 if side == "r" else x - 9 - w
        cxp = min(max(cxp, 10), W - 10 - w)
        cyp = y - h / 2 + dy
        if t["shadow"]:
            o.append(f'<rect x="{cxp:.2f}" y="{cyp+1:.2f}" width="{w:.2f}" height="{h:.2f}" rx="{h/2:.2f}" '
                     f'fill="#0E1030" opacity="0.10"/>')
        o.append(f'<rect x="{cxp:.2f}" y="{cyp:.2f}" width="{w:.2f}" height="{h:.2f}" rx="{h/2:.2f}" '
                 f'fill="{t["chip"]}" fill-opacity="{0.96 if t["shadow"] else 0.88}"/>')
        o.append(photo(PLACES[name][3], cxp + 3, cyp + (h - ph) / 2, ph, ph, r=ph / 2))
        o.append(text(cxp + ph + 3 + 8, cyp + h / 2 + fs * 0.35, name, fs, t["chip_ink"], 600))
        if marks is not None and name == chips[0][0]:
            marks.call(5, cxp + w, cyp)
    # progress arc under the globe
    if arc is not False:
        ar = R + 14
        a0, a1 = math.radians(200), math.radians(340)   # sweep under the globe, left to right
        def pt(a):
            return cx + ar * math.cos(a), cy - ar * math.sin(a)
        def arcpath(fa, fb):
            (x0, y0), (x1, y1) = pt(fa), pt(fb)
            large = 1 if abs(fb - fa) > math.pi else 0
            return f'M{x0:.2f} {y0:.2f} A{ar} {ar} 0 {large} 0 {x1:.2f} {y1:.2f}'
        o.append(f'<path d="{arcpath(a0, a1)}" fill="none" stroke="{t["track"]}" stroke-width="4" stroke-linecap="round"/>')
        col = t["fill"] if arc_state == "active" else t["idle"]
        if arc is None:
            # unknown total: sphere sits at the start, no fill, no invented percentage
            sx, sy = pt(a0)
        else:
            ae = a0 + (a1 - a0) * arc
            if arc > 0:
                o.append(f'<path d="{arcpath(a0, ae)}" fill="none" stroke="{col}" stroke-width="4" stroke-linecap="round"/>')
            sx, sy = pt(ae)
        o.append(held_sphere(sx, sy, 14, col, halo=t["ground"], hw=2))
        if marks is not None:
            marks.call(2, sx + 12, sy + 10)
    return "".join(o), pos


# ---------------------------------------------------------------- screens
def world_start(t, fs, st):
    """st: dict(title, stats, count, progress, lit, bloom, chips, done, button_primary,
    retry, arc_state)."""
    m = Marks()
    o = [f'<rect width="{W}" height="{H}" fill="{t["ground"]}"/>', statusbar(t)]
    # bottom-up layout so Start browsing never scrolls away
    btn_fs = sz(16, fs)
    btn_h = max(56, btn_fs * 1.4 + 24)
    btn_y = H - NAV - 16 - btn_h
    bx, bw = 16, W - 32
    if st.get("done"):
        o.append(f'<rect x="{bx}" y="{btn_y:.2f}" width="{bw}" height="{btn_h:.2f}" rx="24" fill="{t["fill"]}"/>')
        o.append(text(W / 2, btn_y + btn_h / 2 + btn_fs * 0.35, "Start browsing", btn_fs, t["onb"], 600, anchor="middle"))
    else:
        o.append(f'<rect x="{bx}" y="{btn_y:.2f}" width="{bw}" height="{btn_h:.2f}" rx="24" fill="{t["mist"]}"/>')
        o.append(text(W / 2, btn_y + btn_h / 2 + btn_fs * 0.35, "Start browsing", btn_fs, t["ink"], 600, anchor="middle"))
    m.target(bx, btn_y, bw, btn_h, 1)
    y = btn_y - 12
    if st.get("retry"):
        rfs = sz(15, fs)
        rh = max(48, rfs * 1.4 + 16)
        rw = tw("Try again", rfs, weight=600) + 40
        ry = y - rh
        o.append(text(W / 2, ry + rh / 2 + rfs * 0.35, "Try again", rfs, t["text"], 600, anchor="middle"))
        m.target(W / 2 - rw / 2, ry, rw, rh, 7)
        y = ry - 8
    # text stack, measured top-down from a computed top
    tfs, tl = sz(30, fs), sz(30, fs) * 1.2
    bfs, bl = sz(15, fs), sz(15, fs) * 1.45
    cfs, cl = sz(14, fs), sz(14, fs) * 1.45
    maxw = W - 48
    tlines = wrap(st["title"], tfs, maxw, "Funnel Display", 700)
    blines = wrap(st["stats"], bfs, maxw)
    clines = wrap(st["count"], cfs, maxw)
    block_h = tl * len(tlines) + 8 + bl * len(blines) + 6 + cl * len(clines)
    ty = y - 20 - block_h
    for k, ln in enumerate(tlines):
        o.append(text(W / 2, ty + tl * k + tl * 0.78, ln, tfs, t["ink"], 700, "Funnel Display", "middle",
                      'letter-spacing="-0.9"'))
    yy = ty + tl * len(tlines) + 8
    for k, ln in enumerate(blines):
        o.append(text(W / 2, yy + bl * k + bl * 0.72, ln, bfs, t["ink"], 400, anchor="middle"))
    m.call(3, W / 2 + min(tw(blines[0], bfs), maxw) / 2 + 12, yy + 4)
    yy += bl * len(blines) + 6
    for k, ln in enumerate(clines):
        o.append(text(W / 2, yy + cl * k + cl * 0.72, ln, cfs, t["ink2"], 400, anchor="middle"))
    m.call(6, W / 2 - min(tw(clines[0], cfs), maxw) / 2 - 12, yy + 6)
    text_top = ty
    # wordmark + globe in the space above
    top = STATUS + 8 + (48 if fs == 1 else 0)
    bottom = text_top - 36 - 21          # arc + held sphere sit under the globe
    R = min(158, (bottom - top) / 2)
    cy = bottom - R
    if fs == 1:
        # the wordmark sits midway in the room left above the globe
        wfs = 22
        wy = (STATUS + (cy - R)) / 2 + wfs * 0.35
        o.append(text(W / 2, wy, "Atlas", wfs, t["text"], 800, "Funnel Display", "middle", 'letter-spacing="-0.66"'))
    chips = st.get("chips", ())
    if fs > 1 and len(chips) > 2:
        chips = (chips[0], chips[-1])
    g, pos = globe(t, W / 2, cy, R, st["lit"], st.get("bloom"), chips,
                   chip_scale=min(fs, 1.5), marks=m, arc=st["progress"], arc_state=st.get("arc_state", "active"))
    o.append(g)
    if st["lit"] and pos:
        name = st.get("mark_place") or list(pos)[0]
        if name in pos:
            m.call(4, pos[name][0] - 12, pos[name][1] + 12)
    o.append(gesture_handle(t))
    return "".join(o), m


def justified_rows(rows, y0, width, gap=2):
    out, y = [], y0
    for r in rows:
        tot = sum(x[1] for x in r)
        h = (width - gap * (len(r) - 1)) / tot
        x = 0
        for pid, a in r:
            w = a * h
            out.append(photo(pid, x, y, w, h))
            x += w + gap
        y += h + gap
    return "".join(out), y


def mini_arc(t, x, y, p):
    """Loading glyph from QF v3: the held sphere climbing an arc (20 dp box)."""
    r = 8
    cx, cy = x + 10, y + 14
    a0, a1 = math.radians(180), math.radians(0)
    def pt(a):
        return cx + r * math.cos(a), cy - r * math.sin(a)
    (x0, y0), (x1, y1) = pt(a0), pt(a1)
    ae = a0 + (a1 - a0) * p
    xe, ye = pt(ae)
    return (f'<path d="M{x0:.2f} {y0:.2f} A{r} {r} 0 0 1 {x1:.2f} {y1:.2f}" fill="none" stroke="{t["track"]}" stroke-width="2" stroke-linecap="round"/>'
            f'<path d="M{x0:.2f} {y0:.2f} A{r} {r} 0 0 1 {xe:.2f} {ye:.2f}" fill="none" stroke="{t["fill"]}" stroke-width="2" stroke-linecap="round"/>'
            + held_sphere(xe, ye, 6, t["fill"], halo=t["ground"], hw=1.2))


TODAY = [[("164", 1.29), ("308", 0.78), ("10", 1.5)],
         [("49", 1.29), ("216", 0.75), ("287", 1.5)]]
SUNDAY = [[("244", 1.29), ("177", 0.78), ("235", 1.5)],
          [("116", 1.5), ("57", 0.67), ("28", 1.29)],
          [("338", 0.78), ("29", 1.5), ("103", 1.5)]]


def pictures_early(t, fs):
    m = Marks()
    o = [f'<rect width="{W}" height="{H}" fill="{t["ground"]}"/>']
    tfs = sz(38, fs)
    y = STATUS + 10 + tfs * 0.9
    o.append(text(16, y, "Pictures", tfs, t["text"], 700, "Funnel Display", extra='letter-spacing="-1.1"'))
    lfs = sz(14, fs)
    ly = y + 12
    o.append(mini_arc(t, 16, ly, 7140 / 12305))
    lines = wrap("Reading photos, 7.140 of 12.305", lfs, W - 60)
    for k, ln in enumerate(lines):
        o.append(text(42, ly + 18 + k * lfs * 1.45, ln, lfs, t["ink2"]))
    m.call(2, W - 24, ly + 12)
    y = ly + 18 + (len(lines) - 1) * lfs * 1.45 + 22
    dfs = sz(16, fs)
    o.append(text(16, y + dfs * 0.9, "Today", dfs, t["ink"], 600))
    y += dfs * 1.4 + 10
    rows, y2 = justified_rows(TODAY, y, W)
    o.append(rows)
    m.call(3, W - 14, y + 14)
    y2 += 10
    o.append(text(16, y2 + dfs * 0.9, "Sunday 7 December", dfs, t["ink"], 600))
    y2 += dfs * 1.4 + 10
    rows, _ = justified_rows(SUNDAY, y2, W)
    o.append(rows)
    # navigation slab: Pictures (active) | Collections, plus search sphere
    nfs = 14 * min(fs, 1.5)     # nav labels cap at 150 %, as Material navigation does
    pad = 36 if fs == 1 else 24
    sh = max(56, nfs * 1.4 + 28)
    pw1 = tw("Pictures", nfs, weight=600) + pad
    pw2 = tw("Collections", nfs, weight=600) + pad
    sw = pw1 + pw2 + 16
    sx = W / 2 - (sw + 8 + sh) / 2
    sy = H - NAV - 12 - sh
    m.call(4, sx + 4, sy + 2)
    o.append(f'<rect x="{sx:.2f}" y="{sy:.2f}" width="{sw:.2f}" height="{sh:.2f}" rx="24" fill="{t["fill"]}"/>')
    ph = sh - 12
    o.append(f'<rect x="{sx+6:.2f}" y="{sy+6:.2f}" width="{pw1:.2f}" height="{ph:.2f}" rx="{min(20, ph/2):.2f}" fill="#FFFFFF"/>')
    o.append(text(sx + 6 + pw1 / 2, sy + sh / 2 + nfs * 0.35, "Pictures", nfs, "#2639C9", 600, anchor="middle"))
    o.append(text(sx + 10 + pw1 + pw2 / 2, sy + sh / 2 + nfs * 0.35, "Collections", nfs, "#FFFFFF", 600, anchor="middle"))
    qx, qy = sx + sw + 8 + sh / 2, sy + sh / 2
    o.append(f'<circle cx="{qx:.2f}" cy="{qy:.2f}" r="{sh/2:.2f}" fill="{t["fill"]}"/>')
    o.append(f'<circle cx="{qx-2:.2f}" cy="{qy-2:.2f}" r="7" fill="none" stroke="#FFFFFF" stroke-width="2.2"/>'
             f'<path d="M{qx+3:.2f} {qy+3:.2f} L{qx+8:.2f} {qy+8:.2f}" stroke="#FFFFFF" stroke-width="2.4" stroke-linecap="round"/>')
    o.append(f'<rect x="0" y="0" width="{W}" height="{STATUS}" fill="{t["ground"]}" opacity="0.92"/>')
    o.append(statusbar(t))
    o.append(gesture_handle(t))
    return "".join(o), m


# ---------------------------------------------------------------- states
CHIPS_MID = (("Amsterdam", "l", -18), ("Lake Garda", "r", -6), ("Lisbon", "l", 10), ("Santorini", "r", 18))
LIT_MID = ["Amsterdam", "Lisbon", "Lake Garda", "Santorini", "Tuscany", "Dolomites", "London",
           "Porto", "Barcelona", "Copenhagen"]
LIT_ALL = list(PLACES)

STATES = {
    "01-start": dict(
        name="Start, total not known yet",
        title="Finding your places", stats="People come after the photos are read.",
        count="1.204 photos read, all on this phone", progress=None, lit=["Amsterdam"],
        chips=(("Amsterdam", "l", -4),), mark_place="Amsterdam"),
    "02-mid-scan": dict(
        name="Mid-scan, places and people counted",
        title="Finding your places", stats="41 places and 23 people so far",
        count="7.140 of 12.305 photos, all on this phone", progress=7140 / 12305,
        lit=LIT_MID, bloom="Porto", chips=CHIPS_MID, mark_place="Porto"),
    "03-no-gps": dict(
        name="Done, no photo has a place",
        title="No places in your photos", stats="23 people found",
        count="12.305 photos read, all on this phone", progress=1.0, lit=[], done=True),
    "04-done": dict(
        name="Done",
        title="All photos read", stats="63 places and 31 people",
        count="12.305 photos, all on this phone", progress=1.0, lit=LIT_ALL,
        chips=CHIPS_MID, done=True, mark_place="Marrakech"),
    "06-interrupted": dict(
        name="Interrupted scan, safe exit",
        title="Reading paused", stats="41 places and 23 people so far",
        count="Stopped at 7.140 of 12.305 photos", progress=7140 / 12305, lit=LIT_MID,
        chips=CHIPS_MID, retry=True, arc_state="idle"),
    "07-remove-animations": dict(
        name="Remove animations, settled frame",
        title="Finding your places", stats="41 places and 23 people so far",
        count="7.140 of 12.305 photos, all on this phone", progress=7140 / 12305,
        lit=LIT_MID, chips=CHIPS_MID, mark_place="Porto"),
}

NOTES = {
    "01-start": [
        (1, "Start browsing: 328 × 56 dp (min 48), 16 dp above the gesture inset, never scrolls. Neutral mist fill while reading: lapis stays on the active progress. Tap or Back opens Pictures; the scan keeps running."),
        (2, "Total not known yet (MediaStore count pending): the held sphere waits at the start of the arc, no fill, no percentage, no invented denominator."),
        (3, "People index not started is said in words, never shown as \"0 people\"."),
        (4, "First GPS cluster lit as a lapis held sphere with a white halo. Clusters come from photo GPS only; size grows with photo count (4.5 to 10 dp)."),
        (5, "Place chip: the cluster's latest photo (26 dp circle) + name, Funnel Sans 600 13 sp. Photos carry the screen."),
        (6, "Count is the real number of photos read so far. \"all on this phone\" states the offline promise once, in place of a banner."),
    ],
    "02-mid-scan": [
        (1, "Start browsing always visible, 56 dp, neutral until the scan is done."),
        (2, "Arc = photos read / total (7.140 of 12.305 = 58 %), lapis fill + held sphere 14 dp with 2 dp halo (QF v3 Loading: the sphere climbs an arc). Never moves backwards: progress is max(read) from the scan's own counter."),
        (3, "Places and people counts only go up. A rescan that merges clusters keeps the shown number until the merged count is higher."),
        (4, "Porto is lighting up now: one soft lapis bloom (300 ms) then it settles to a held sphere. No flashing, no camera move: the globe itself never rotates on its own."),
        (5, "At most 4 photo chips, for the 4 biggest clusters, placed on the open side. Smaller clusters stay as spheres; TalkBack reads them as a list."),
        (6, "TalkBack: one live region, polite, at most every 5 s: \"Finding your places. 41 places and 23 people so far. 7.140 of 12.305 photos.\""),
    ],
    "03-no-gps": [
        (1, "Scan done, so Start browsing becomes the primary lapis button (the only active thing left)."),
        (2, "Arc full, sphere at the end."),
        (3, "People found still shown: the screen does not go empty."),
        (4, "No pins at all: the globe stays unlit. Nothing is invented for photos without GPS."),
        (6, "Same frame when location access is not granted (MEDIA-LOCATION-1 #1460 / PR #1722 not yet merged: Android returns redacted coordinates). The globe never triggers a permission prompt."),
    ],
    "04-done": [
        (1, "Done: Start browsing turns lapis (primary). It does not auto-advance; the person decides when to leave."),
        (2, "Arc complete, sphere at the end."),
        (3, "Final counts, plain words, no \"so far\"."),
        (4, "Far clusters (New York, Reykjavik, Marrakech) light up at the limb; the back of the globe is not drawn."),
        (5, "Chips unchanged from mid-scan so nothing jumps at the end."),
        (6, "Shown once. Later launches go straight to Pictures; a reinstall (fresh app data) shows it again."),
    ],
    "06-interrupted": [
        (1, "Start browsing stays the main exit: the scan resumes by itself on the next launch or when Atlas returns to the foreground."),
        (2, "Arc and sphere switch to idle grey: blue only while something is active. Position kept, never reset."),
        (3, "Counts found so far are kept."),
        (6, "Plain reason line: where it stopped. No error codes on screen; the full stop reason goes to the scan log."),
        (7, "Try again: text button, 48 dp tall, restarts the scan from where it stopped."),
    ],
    "07-remove-animations": [
        (1, "Same layout and targets as mid-scan."),
        (2, "With Remove animations on, the arc jumps to the new value and the sphere moves without easing."),
        (4, "No bloom: a new place appears directly as a settled held sphere (compare Porto in 02)."),
        (6, "Live-region text identical to 02; nothing depends on motion to be understood."),
    ],
    "05-start-browsing-early": [
        (2, "After Start browsing (or Back) at any stage: Pictures in one step. The scan keeps running; its progress uses the QF v3 loading glyph (sphere climbing a small arc) beside a plain count. No banner, no blocking sheet."),
        (3, "Pictures is fully usable now: day zoom, justified real-shape rows, 2 dp gaps."),
        (4, "Navigation slab as live QF v3: Pictures active (white pill, lapis text), Collections, search sphere."),
        (1, "200 %: nav labels cap at 150 % (Material navigation rule) so the slab still fits 360 dp; titles, dates and the loading count scale fully."),
        (6, "Back on Pictures exits Atlas as today. The world-start screen is never shown again on this install; rotation does not restart or duplicate the scan (scan is owned by the existing indexer, not the screen)."),
    ],
}


def notes_svg(key, theme, fs, state_name):
    o = []
    x = NOTE_X
    o.append(text(x, 90, f"WORLD-START #1777 · {key}", 30, "#0E1030", 700, "Funnel Display"))
    o.append(text(x, 136, f"{state_name} · {theme} · font {int(fs*100)} %", 24, "#5A5F7A", 400))
    o.append(text(x, 176, "1080 × 2340 px (360 × 780 dp @3x, S24+). Magenta = annotation only.", 20, "#5A5F7A"))
    y = 230
    for n, s in NOTES[key]:
        o.append(f'<circle cx="{x+16}" cy="{y+12}" r="16" fill="{MAGENTA}"/>')
        o.append(text(x + 16, y + 19, str(n), 18, "#FFFFFF", 700, anchor="middle"))
        lines = wrap(s, 21, 800)
        for k, ln in enumerate(lines):
            o.append(text(x + 46, y + 20 + k * 30, ln, 21, "#0E1030"))
        y += 30 * len(lines) + 26
    if fs > 1:
        o.append(text(x, y + 10, "200 %: Android 14 non-linear scaling (30 sp title → ~42 sp, 14 sp → 28 sp).", 20, "#5A5F7A"))
        o.append(text(x, y + 40, "Globe shrinks first; text wraps; Start browsing grows to fit and stays", 20, "#5A5F7A"))
        o.append(text(x, y + 70, "on screen without scrolling. Place chips cap at 150 % and show the 2 largest.", 20, "#5A5F7A"))
        y += 100
    # inset legend
    y += 20
    o.append(f'<rect x="{x}" y="{y}" width="40" height="24" fill="{MAGENTA}" opacity="0.35"/>')
    o.append(text(x + 52, y + 18, "hatched: status bar 36 dp / gesture inset 24 dp (read from WindowInsets)", 19, "#5A5F7A"))
    o.append(f'<rect x="{x}" y="{y+40}" width="40" height="24" fill="none" stroke="{MAGENTA}" stroke-width="2" stroke-dasharray="6 4"/>')
    o.append(text(x + 52, y + 58, "dashed: touch target, measured in dp", 19, "#5A5F7A"))
    o.append(text(x, 2290, "Photos: Lorem Picsum (Unsplash licence). Places and counts are synthetic.", 18, "#5A5F7A"))
    return "".join(o)


def sheet(key, theme, fs):
    t = THEMES[theme]
    if key == "05-start-browsing-early":
        body, m = pictures_early(t, fs)
        name = "Start browsing early, Pictures"
    else:
        st = STATES[key]
        body, m = world_start(t, fs, st)
        name = st["name"]
    cid = uid("phone")
    svg = (f'<svg xmlns="http://www.w3.org/2000/svg" width="{SHEET_W}" height="2340" viewBox="0 0 {SHEET_W} 2340">'
           f'<rect width="{SHEET_W}" height="2340" fill="#FAFAFC"/>'
           f'<clipPath id="{cid}"><rect width="{W}" height="{H}"/></clipPath>'
           f'<g transform="scale({SCALE})"><g clip-path="url(#{cid})">{body}{insets()}{m.svg()}</g></g>'
           f'<line x1="1080" y1="0" x2="1080" y2="2340" stroke="#D0D3E0" stroke-width="2"/>'
           f'{notes_svg(key, theme, fs, name)}</svg>')
    suffix = "" if (theme, fs) == ("light", 1) else ("-dark" if fs == 1 else ("-font200" if theme == "light" else "-dark-font200"))
    fn = f"{key}{suffix}.svg"
    with open(os.path.join(OUT, fn), "w") as f:
        f.write(svg)
    return fn


if __name__ == "__main__":
    keys = list(STATES) + ["05-start-browsing-early"]
    for k in sorted(keys):
        for theme in ("light", "dark"):
            sheet(k, theme, 1)
        sheet(k, "light", 2)
    sheet("02-mid-scan", "dark", 2)
    print("ok")
