#!/usr/bin/env python3
"""TRIP-ROUTE (#1786) pre-build design frames.

Annotated S24+ frames (1080 x 2340 px = 360 x 780 dp at 3x) drawn as SVG, in the
same way as docs/design/same-spot-1774 and world-start-1777. The phone is drawn in
dp inside scale(3); notes sit in a column on the right. Magenta marks are
annotation only; green boxes are TalkBack focus stops.

Photos: licence-clean Lorem Picsum stock (Unsplash licence). The trip, its dates,
stops and counts are synthetic. The coastline is Natural Earth 1:50m land
(public domain): iceland-50m.json holds the Iceland rings cut from world-atlas land-50m.json.

Run: python3 make_frames.py OUTDIR   then   node render.js OUTDIR FONTDIR
"""
import html, json, math, os, sys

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
GREEN = "#1E8E3E"

THEMES = {
    "light": dict(ground="#FBFBF8", rule="#E3E4EC", ink="#0E1030", ink2="#5A5F7A",
                  text="#2639C9", fill="#2639C9", land="#EEEEE8", coast="#D5D7E2",
                  ring="#FFFFFF", shadow="#0E1030"),
    "dark": dict(ground="#000000", rule="#24263A", ink="#F2F3F8", ink2="#9AA0B8",
                 text="#8C9BFF", fill="#3448E0", land="#10121E", coast="#2C2F45",
                 ring="#F2F3F8", shadow="#000000"),
}
PLAYER = dict(bar="#000000", ink2="#9AA0B8", text="#8C9BFF")

# ---------------------------------------------------------------- synthetic trip
# One trip, 6 days, 5 GPS stops (day 5's photos carry no location).
# (day, weekday, date, photos, cover, day photos, lat, lon or None)
DAYS = [
    (1, "Saturday", "7 March", 14, "p1019", ["p1019", "p612", "p1053"], 64.147, -21.940),
    (2, "Sunday", "8 March", 31, "p938", ["p938", "p1044", "p557"], 64.327, -20.120),
    (3, "Monday", "9 March", 38, "p1035", ["p1035", "p509", "p928", "p573", "p1039", "p1018"], 63.532, -19.511),
    (4, "Tuesday", "10 March", 42, "p1052", ["p1052", "p515", "p969"], 63.402, -19.044),
    (5, "Wednesday", "11 March", 19, "p964", ["p964", "p1036", "p559"], None, None),
    (6, "Thursday", "12 March", 47, "p905", ["p905", "p901", "p1022", "p908"], 64.048, -16.180),
]
TRIP = "Iceland"
YEAR = "March 2026"
TOTAL = sum(d[3] for d in DAYS)            # 191
STOPS = [d for d in DAYS if d[6] is not None]
META = f"{len(DAYS)} days · {len(STOPS)} stops · {TOTAL} photos"
# Cover placement relative to the stop point (dp). The build uses a deterministic
# greedy placer (alternate above/below along the path, >= 6 dp between covers,
# leader <= 64 dp); these are its output for this trip.
COVER_OFF = {1: (4, -60), 2: (6, -60), 3: (-22, 58), 4: (36, 54), 6: (-6, -58)}
COVER_R = 26          # 52 dp photo circle inside a 56 dp target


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


def circle_photo(name, cx, cy, r):
    cid = uid("cc")
    return (f'<clipPath id="{cid}"><circle cx="{cx:.2f}" cy="{cy:.2f}" r="{r}"/></clipPath>'
            f'<g clip-path="url(#{cid})"><image href="{PH}/{name}.jpg" x="{cx-r*1.5:.2f}" y="{cy-r:.2f}" '
            f'width="{r*3:.2f}" height="{r*2:.2f}" preserveAspectRatio="xMidYMid slice"/></g>')


class Marks:
    def __init__(self):
        self.items, self.targets, self.focus = [], [], []

    def target(self, x, y, w, h, n=None):
        self.targets.append((x, y, w, h))
        if n is not None:
            self.items.append((n, x + w - 2, y + 2))

    def call(self, n, x, y):
        self.items.append((n, x, y))

    def svg(self):
        o = []
        for (x, y, w, h, r) in self.focus:
            o.append(f'<rect x="{x:.2f}" y="{y:.2f}" width="{w:.2f}" height="{h:.2f}" rx="{r}" fill="none" '
                     f'stroke="{GREEN}" stroke-width="2.5"/>')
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


# ---------------------------------------------------------------- glyphs
def g_back(cx, cy, c):
    return (f'<path d="M{cx+4} {cy-9} L{cx-5} {cy} L{cx+4} {cy+9}" fill="none" stroke="{c}" '
            f'stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"/>')


def g_close(cx, cy, c):
    return (f'<path d="M{cx-7} {cy-7} L{cx+7} {cy+7} M{cx+7} {cy-7} L{cx-7} {cy+7}" stroke="{c}" '
            f'stroke-width="2.2" stroke-linecap="round"/>')


def g_play(cx, cy, c, s=1.0):
    return f'<path d="M{cx-5*s} {cy-7*s} L{cx+7*s} {cy} L{cx-5*s} {cy+7*s} Z" fill="{c}"/>'


def g_pause(cx, cy, c):
    return (f'<rect x="{cx-6}" y="{cy-7}" width="4" height="14" rx="1" fill="{c}"/>'
            f'<rect x="{cx+2}" y="{cy-7}" width="4" height="14" rx="1" fill="{c}"/>')


def g_prev(cx, cy, c):
    return (f'<rect x="{cx-8}" y="{cy-7}" width="2.4" height="14" fill="{c}"/>'
            f'<path d="M{cx+7} {cy-7} L{cx-4} {cy} L{cx+7} {cy+7} Z" fill="{c}"/>')


def g_next(cx, cy, c):
    return (f'<rect x="{cx+5.6}" y="{cy-7}" width="2.4" height="14" fill="{c}"/>'
            f'<path d="M{cx-7} {cy-7} L{cx+4} {cy} L{cx-7} {cy+7} Z" fill="{c}"/>')


def g_open(cx, cy, c):
    return (f'<path d="M{cx-6} {cy-1} L{cx-6} {cy-6} L{cx-1} {cy-6} M{cx+6} {cy+1} L{cx+6} {cy+6} L{cx+1} {cy+6} '
            f'M{cx-6} {cy-6} L{cx-1} {cy-1} M{cx+6} {cy+6} L{cx+1} {cy+1}" fill="none" stroke="{c}" '
            f'stroke-width="1.8" stroke-linecap="round"/>')


def g_search(cx, cy, c):
    return (f'<circle cx="{cx-2}" cy="{cy-2}" r="7" fill="none" stroke="{c}" stroke-width="2"/>'
            f'<path d="M{cx+3} {cy+3} L{cx+8} {cy+8}" stroke="{c}" stroke-width="2.2" stroke-linecap="round"/>')


# ---------------------------------------------------------------- map
def load_land():
    clip = os.path.join(HERE, "iceland-50m.json")
    if os.path.exists(clip):
        return json.load(open(clip))
    tj = json.load(open(os.path.join(HERE, "land-50m.json")))
    sx, sy = tj["transform"]["scale"]
    tx, ty = tj["transform"]["translate"]
    arcs = []
    for a in tj["arcs"]:
        x = y = 0
        pts = []
        for dx, dy in a:
            x += dx; y += dy
            pts.append((x * sx + tx, y * sy + ty))
        arcs.append(pts)

    def ring(idx):
        pts = []
        for i in idx:
            a = arcs[i] if i >= 0 else arcs[~i][::-1]
            pts.extend(a if not pts else a[1:])
        return pts

    rings = []

    def geom(g):
        if g["type"] == "GeometryCollection":
            for gg in g["geometries"]:
                geom(gg)
        elif g["type"] == "Polygon":
            rings.extend(ring(r) for r in g["arcs"])
        elif g["type"] == "MultiPolygon":
            for p in g["arcs"]:
                rings.extend(ring(r) for r in p)
    geom(tj["objects"]["land"])
    return rings


LAND = load_land()


class Proj:
    """Equirectangular at the trip's mean latitude, fitted to the stops."""

    def __init__(self, top, height, padx=50, pady=70, width=W, left=0):
        lat0 = sum(d[6] for d in STOPS) / len(STOPS)
        self.k = math.cos(math.radians(lat0))
        xs = [d[7] * self.k for d in STOPS]
        ys = [-d[6] for d in STOPS]
        self.sc = min((width - 2 * padx) / (max(xs) - min(xs)), (height - 2 * pady) / (max(ys) - min(ys)))
        self.cx, self.cy = (min(xs) + max(xs)) / 2, (min(ys) + max(ys)) / 2
        self.ox, self.oy = left + width / 2, top + height / 2
        self.top, self.h, self.left, self.w = top, height, left, width

    def __call__(self, lat, lon):
        return (self.ox + (lon * self.k - self.cx) * self.sc, self.oy + (-lat - self.cy) * self.sc)


def land_svg(pr, t):
    paths = []
    for r in LAND:
        lons = [p[0] for p in r]; lats = [p[1] for p in r]
        if min(lons) < -26 or max(lons) > -12 or min(lats) < 62.5 or max(lats) > 67.5:
            continue    # Iceland and its islets only
        d = "M" + " L".join(f"{x:.1f} {y:.1f}" for x, y in (pr(la, lo) for lo, la in r)) + " Z"
        paths.append(d)
    cid, gid, mid = uid("m"), uid("fg"), uid("fm")
    # land fades out over 28 dp at the top and bottom edges, so the map has no hard cut
    f0, f1 = 28 / pr.h, 1 - 28 / pr.h
    return (f'<defs><linearGradient id="{gid}" x1="0" y1="0" x2="0" y2="1">'
            f'<stop offset="0" stop-color="#fff" stop-opacity="0"/><stop offset="{f0:.3f}" stop-color="#fff" stop-opacity="1"/>'
            f'<stop offset="{f1:.3f}" stop-color="#fff" stop-opacity="1"/><stop offset="1" stop-color="#fff" stop-opacity="0"/>'
            f'</linearGradient><mask id="{mid}"><rect x="{pr.left}" y="{pr.top}" width="{pr.w}" height="{pr.h}" fill="url(#{gid})"/></mask></defs>'
            f'<clipPath id="{cid}"><rect x="{pr.left}" y="{pr.top}" width="{pr.w}" height="{pr.h}"/></clipPath>'
            f'<g clip-path="url(#{cid})" mask="url(#{mid})"><path d="{" ".join(paths)}" fill="{t["land"]}" stroke="{t["coast"]}" '
            f'stroke-width="0.8" stroke-linejoin="round"/></g>')


def dotted(pts, color, width=2.4, gap=5.2, opacity=1.0):
    d = "M" + " L".join(f"{x:.2f} {y:.2f}" for x, y in pts)
    return (f'<path d="{d}" fill="none" stroke="{color}" stroke-width="{width}" stroke-linecap="round" '
            f'stroke-dasharray="0 {gap}" opacity="{opacity}"/>')


def route_map(t, top, height, m=None, selected=None, label_fs=1.0, mode="page", travelled=None, notes=None,
              talkback=None):
    """mode page: route page. mode play: player interstitial (dark ground)."""
    extra = min(sz(12.5, label_fs), 12.5 * 1.5) - 12.5
    pr = Proj(top, height)
    pr.oy += 6 + extra        # stop labels never touch the rule above the map
    o = [f'<rect x="0" y="{top}" width="{W}" height="{height}" fill="{t["ground"]}"/>', land_svg(pr, t)]
    pts = [pr(d[6], d[7]) for d in STOPS]
    if mode == "play" and travelled is not None:
        i, f = travelled          # leg i -> i+1, fraction f
        a, b = pts[i], pts[i + 1]
        mx, my = a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f
        o.append(dotted(pts[i:], t["ink2"], opacity=0.8))
        done = pts[:i + 1] + [(mx, my)]
        o.append(f'<path d="M{" L".join(f"{x:.2f} {y:.2f}" for x, y in done)}" fill="none" stroke="{t["text"]}" '
                 f'stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"/>')
    else:
        o.append(dotted(pts, t["ink2"]))
    # stop points first, then leaders and covers on top
    for (x, y) in pts:
        o.append(f'<circle cx="{x:.2f}" cy="{y:.2f}" r="3.6" fill="{t["ink"]}" stroke="{t["ground"]}" stroke-width="1.6"/>')
    lf = min(sz(12.5, label_fs), 12.5 * 1.5)
    for k, d in enumerate(STOPS):
        day = d[0]
        x, y = pts[k]
        dx, dy = COVER_OFF[day]
        cx, cy = x + dx, y + dy
        dim = mode == "play" and travelled is not None and k > travelled[0] + 1
        is_next = mode == "play" and travelled is not None and k == travelled[0] + 1
        r = COVER_R + (6 if is_next else 0)
        ang = math.atan2(cy - y, cx - x)
        ex, ey = cx - math.cos(ang) * (r + 2), cy - math.sin(ang) * (r + 2)
        o.append(f'<line x1="{x:.2f}" y1="{y:.2f}" x2="{ex:.2f}" y2="{ey:.2f}" stroke="{t["ink2"]}" stroke-width="1"/>')
        g = [f'<circle cx="{cx:.2f}" cy="{cy+1.5:.2f}" r="{r+2.5}" fill="{t["shadow"]}" opacity="0.18"/>',
             circle_photo(d[4], cx, cy, r)]
        sel = selected == day or is_next
        ring = t["fill"] if sel else t["ring"]
        g.append(f'<circle cx="{cx:.2f}" cy="{cy:.2f}" r="{r+1.25}" fill="none" stroke="{ring}" '
                 f'stroke-width="{3 if sel else 2.5}"/>')
        o.append(f'<g opacity="{0.45 if dim else 1}">{"".join(g)}</g>')
        # day label: above a cover that sits above its point, below one that sits below
        lab = f"Day {day}"
        ly = cy - r - 7 if dy < 0 else cy + r + 6 + lf
        lc = t["text"] if sel else t["ink"]
        o.append(f'<g opacity="{0.45 if dim else 1}">'
                 + text(cx, ly, lab, lf, lc, 600, anchor="middle",
                        extra=f'stroke="{t["ground"]}" stroke-width="3" paint-order="stroke"') + '</g>')
        if m is not None and mode == "page":
            m.target(cx - 28, cy - 28, 56, 56)
        if talkback is not None:
            talkback.append((cx - 31, cy - 31 - (0 if dy > 0 else lf + 6), 62, 62 + lf + 6, 31))
    return "".join(o), pr, pts


# ---------------------------------------------------------------- route page
def day_card(t, d, x, y, w, fs, m, selected=False):
    ph = w * 2 / 3
    o = [photo(d[4], x, y, w, ph, 4)]
    if selected:
        o.append(f'<rect x="{x-2:.2f}" y="{y-2:.2f}" width="{w+4:.2f}" height="{ph+4:.2f}" rx="6" fill="none" '
                 f'stroke="{t["fill"]}" stroke-width="2.5"/>')
    lf, sf = sz(14, fs), sz(12.5, fs)
    yy = y + ph + 8 + lf
    o.append(text(x, yy, f"Day {d[0]}", lf, t["text"] if selected else t["ink"], 600))
    lines = wrap(f"{d[2]} · {d[3]} photos", sf, w)
    for k, ln in enumerate(lines):
        o.append(text(x, yy + 4 + sf * 1.1 + k * sf * 1.3, ln, sf, t["ink2"]))
    yy += 4 + len(lines) * sf * 1.3
    if d[6] is None:
        o.append(text(x, yy + sf * 1.05, "No location", sf, t["ink2"]))
        yy += sf * 1.3
    hgt = yy - y + 4
    m.target(x, y, w, hgt)
    return "".join(o), hgt


def play_button(t, fs, m, y=None):
    bh = max(52, sz(16, fs) * 1.3 + 24)
    by = H - NAV - 12 - bh if y is None else y
    o = [f'<defs><linearGradient id="pg" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="{t["ground"]}" stop-opacity="0"/>'
         f'<stop offset="0.45" stop-color="{t["ground"]}" stop-opacity="1"/></linearGradient></defs>'
         f'<rect x="0" y="{by-28}" width="{W}" height="{H-by+28}" fill="url(#pg)"/>',
         f'<rect x="20" y="{by}" width="{W-40}" height="{bh}" rx="{bh/2}" fill="{t["fill"]}"/>']
    bf = sz(16, fs)
    label = "Play the trip"
    lw = tw(label, bf, weight=600)
    x0 = W / 2 - (lw + 22) / 2
    o.append(g_play(x0 + 6, by + bh / 2, "#FFFFFF", 0.9))
    o.append(text(x0 + 22, by + bh / 2 + bf * 0.36, label, bf, "#FFFFFF", 600))
    m.target(20, by, W - 40, bh)
    return "".join(o), by


def header(t, fs, m, title=TRIP, right=YEAR, meta=META, sub=False):
    o = []
    y = STATUS + 4
    o.append(g_back(36, y + 24, t["ink"]))
    m.target(12, y, 48, 48)
    y += 48 + 6
    hf = sz(32 if sub else 52, fs)
    rf = sz(22, fs)
    x0 = 20
    tl = wrap(title, hf, W - 40, "Funnel Display", 700)
    for k, ln in enumerate(tl):
        y += hf * (0.92 if k == 0 else 1.04)
        o.append(text(x0, y, ln, hf, t["ink"], 700, "Funnel Display", extra=f'letter-spacing="{-0.045*hf:.2f}"'))
    if right:
        if tw(tl[-1], hf, "Funnel Display", 700) + 16 + tw(right, rf, "Funnel Display", 500) <= W - 40:
            o.append(text(W - 20, y, right, rf, t["ink2"], 500, "Funnel Display", anchor="end"))
        else:
            y += rf * 1.3
            o.append(text(x0, y, right, rf, t["ink2"], 500, "Funnel Display"))
    if meta:
        mf = sz(14, fs)
        for k, ln in enumerate(wrap(meta, mf, W - 40)):
            y += mf * (1.7 if k == 0 else 1.3)
            o.append(text(x0, y, ln, mf, t["ink2"]))
    y += 14
    o.append(f'<rect x="20" y="{y:.2f}" width="{W-40}" height="1" fill="{t["rule"]}"/>')
    return "".join(o), y


def route_page(theme, fs=1, selected=None, strip_scroll=0, talkback=False):
    t = THEMES[theme]
    m = Marks()
    o = [f'<rect width="{W}" height="{H}" fill="{t["ground"]}"/>']
    hd, y = header(t, fs, m)
    tb = []
    map_top = y + 1
    map_h = 300
    rm, pr, pts = route_map(t, map_top, map_h, m, selected, fs, talkback=tb if talkback else None)
    o.append(rm)
    o.append(hd)
    y = map_top + map_h + 14
    sf = sz(18, fs)
    sec_y = y
    o.append(text(20, y + sf, "Follow the route", sf, t["ink"], 600, "Funnel Display", extra='letter-spacing="-0.3"'))
    y += sf * 1.3 + 12
    cw = 140 if fs == 1 else 200
    x = 20 - strip_scroll
    cards = []
    for d in DAYS:
        if x > W:
            break
        c, hgt = day_card(t, d, x, y, cw, fs, m, selected == d[0])
        cards.append((x, y, cw, hgt))
        o.append(c)
        x += cw + 12
    pb, by = play_button(t, fs, m)
    o.append(pb)
    o.append(statusbar(t["ink"]))
    o.append(handle(t["ink"]))
    m.targets = [tg for tg in m.targets if tg[1] < by - 4 or tg[2] > 200]
    if talkback:
        m.items, m.targets = [], []
        m.focus.append((10, STATUS + 2, 52, 52, 8)); m.call(1, 14, STATUS + 6)
        m.focus.append((14, STATUS + 56, W - 28, map_top - STATUS - 60, 8)); m.call(2, 18, STATUS + 62)
        for k, f in enumerate(tb):
            m.focus.append(f); m.call(3 + k, f[0] + 6, f[1] + 6)
        n = 3 + len(tb)
        m.focus.append((14, sec_y - 4, 180, sf * 1.3 + 8, 6)); m.call(n, 18, sec_y)
        for k, (cx, cy, cw_, ch) in enumerate(cards):
            if cx + cw_ > W:
                continue
            m.focus.append((cx - 4, cy - 4, cw_ + 8, ch + 6, 6)); m.call(n + 1 + k, cx + 8, cy + 8)
        m.focus.append((16, by - 4, W - 32, 60, 30)); m.call(n + 3, 30, by)
    return "".join(o), m, dict(map_top=map_top, pts=pts, by=by, sec_y=sec_y, cards=cards)


# ---------------------------------------------------------------- day page
def day_page(theme, fs=1, day=3):
    t = THEMES[theme]
    m = Marks()
    d = DAYS[day - 1]
    o = [f'<rect width="{W}" height="{H}" fill="{t["ground"]}"/>']
    hd, y = header(t, fs, m, title=TRIP, right="2026", meta=None, sub=True)
    o.append(hd)
    y += 22
    # Editorial day lede: large light day-of-month in brand-text + two lines
    nf, lf, cf = sz(44, fs), sz(14, fs), sz(12.5, fs)
    num = d[2].split()[0]
    o.append(text(20, y + nf * 0.82, num, nf, t["text"], 300, "Funnel Display"))
    lx = 20 + tw(num, nf, "Funnel Display") + 14
    l1 = f"{d[1]}, day {day} of {len(DAYS)}"
    if fs == 1:
        o.append(text(lx, y + nf * 0.82 - cf * 1.45, l1, lf, t["ink"], 600))
        o.append(text(lx, y + nf * 0.82, f"{d[3]} photos", cf, t["ink2"]))
        y += nf + 16
    else:
        y += nf * 0.9 + 6
        for k, ln in enumerate(wrap(l1, lf, W - 40)):
            y += lf * 1.25
            o.append(text(20, y, ln, lf, t["ink"], 600))
        y += cf * 1.35
        o.append(text(20, y, f"{d[3]} photos", cf, t["ink2"]))
        y += 16
    lede_y = y
    # hero: full content width, up to 228 dp
    hh = 214
    o.append(photo(d[5][0], 20, y, W - 40, hh, 4))
    m.target(20, y, W - 40, hh)
    y += hh + 2
    # justified real-shape rows; the last row is more frames of the same falls (a day
    # at a waterfall holds several near-repeats), cropped as the phone would show them
    rows = [[(d[5][1], 1.5, "xMidYMid"), (d[5][2], 1.5, "xMidYMid")],
            [(d[5][3], 1.5, "xMidYMid"), (d[5][4], 1.5, "xMidYMid"), (d[5][5], 1.5, "xMidYMid")],
            [(d[5][0], 0.75, "xMidYMid"), (d[5][1], 1.0, "xMinYMid"), (d[5][2], 1.33, "xMaxYMid")]]
    for row in rows:
        tot = sum(a for _, a, _ in row)
        avail = W - 40 - 2 * (len(row) - 1)
        rh = avail / tot
        x = 20
        for name, a, anc in row:
            w_ = rh * a
            o.append(photo(name, x, y, w_, rh, 4, anc))
            x += w_ + 2
        y += rh + 2
    o.append(statusbar(t["ink"]))
    o.append(handle(t["ink"]))
    return "".join(o), m, dict(lede_y=lede_y)


# ---------------------------------------------------------------- player
def progress(y, current_seg, playing_frac=0.4):
    """Segments grouped per day: up to 4 best photos per day, 6 dp between days."""
    groups = [min(4, len(d[5])) for d in DAYS]
    n = sum(groups)
    gaps = (n - len(groups)) * 2 + (len(groups) - 1) * 6
    sw = (W - 24 - gaps) / n
    o = []
    x = 12
    k = 0
    for g in groups:
        for j in range(g):
            col = "#FFFFFF" if k < current_seg else "#5A5F7A"
            o.append(f'<rect x="{x:.2f}" y="{y}" width="{sw:.2f}" height="3" rx="1.5" fill="{col}"/>')
            if k == current_seg:
                o.append(f'<rect x="{x:.2f}" y="{y}" width="{sw*playing_frac:.2f}" height="3" rx="1.5" fill="#FFFFFF"/>')
            x += sw + 2
            k += 1
        x += 4
    return "".join(o)


def seg_of(day, idx):
    return sum(min(4, len(d[5])) for d in DAYS[:day - 1]) + idx


def player_chrome(m, fs, title, sub, playing=True, seg=0, frac=0.4, show_open=True, single=False):
    o = []
    tf, sf = sz(16, fs), sz(12.5, fs)
    tl = wrap(title, tf, W - 24 - 104, "Funnel Display", 600)
    sl = wrap(sub, sf, W - 24 - 104) if sub else []
    top_h = 12 + 3 + 10 + max(48, len(tl) * tf * 1.25 + len(sl) * sf * 1.35 + 8) + 6
    o.append(f'<rect x="0" y="0" width="{W}" height="{STATUS+top_h}" fill="#000000" opacity="0.68"/>')
    y = STATUS + 12
    if single:
        o.append(progress_single(y, seg, frac))
    else:
        o.append(progress(y, seg, frac))
    y += 3 + 10
    ty = y + (48 - (len(tl) * tf * 1.25 + len(sl) * sf * 1.35)) / 2 if len(tl) + len(sl) <= 2 else y + 4
    for k, ln in enumerate(tl):
        o.append(text(16, ty + tf + k * tf * 1.25, ln, tf, "#FFFFFF", 600, "Funnel Display"))
    for k, ln in enumerate(sl):
        o.append(text(16, ty + len(tl) * tf * 1.25 + sf * 1.15 + k * sf * 1.35, ln, sf, PLAYER["ink2"]))
    bx = W - 12 - 96
    o.append((g_pause if playing else g_play)(bx + 24, y + 24, "#FFFFFF"))
    m.target(bx, y, 48, 48)
    o.append(g_close(bx + 72, y + 24, "#FFFFFF"))
    m.target(bx + 48, y, 48, 48)
    # bottom bar
    bh = 68
    by = H - NAV - bh + 10
    o.append(f'<rect x="0" y="{by-10}" width="{W}" height="{H-by+10}" fill="#000000" opacity="0.68"/>')
    o.append(g_prev(12 + 24, by + 24, "#FFFFFF"))
    m.target(12, by, 48, 48)
    o.append(g_next(W - 12 - 24, by + 24, "#FFFFFF"))
    m.target(W - 60, by, 48, 48)
    if show_open:
        of = sz(14, fs)
        lw = tw("Open photo", of, weight=500) + 24
        ox = W / 2 - lw / 2
        o.append(g_open(ox + 8, by + 24, "#FFFFFF"))
        o.append(text(ox + 24, by + 24 + of * 0.36, "Open photo", of, "#FFFFFF", 500))
        m.target(ox - 12, by, lw + 24, 48)
    return "".join(o), STATUS + top_h, by - 10


def progress_single(y, seg, frac):
    n = 9
    sw = (W - 24 - (n - 1) * 3) / n
    o = []
    for k in range(n):
        x = 12 + k * (sw + 3)
        o.append(f'<rect x="{x:.2f}" y="{y}" width="{sw:.2f}" height="3" rx="1.5" fill="{"#FFFFFF" if k < seg else "#5A5F7A"}"/>')
        if k == seg:
            o.append(f'<rect x="{x:.2f}" y="{y}" width="{sw*frac:.2f}" height="3" rx="1.5" fill="#FFFFFF"/>')
    return "".join(o)


def player_photo(day, idx, fs=1, playing=True):
    m = Marks()
    d = DAYS[day - 1]
    o = [f'<rect width="{W}" height="{H}" fill="#000000"/>']
    ph = W / 1.5
    o.append(photo(d[5][idx], 0, (H - ph) / 2, W, ph))
    c, top, bot = player_chrome(m, fs, TRIP, f"Day {day} · {d[1]} {d[2]}", playing, seg_of(day, idx), 0.45 if playing else 0.45)
    o.append(c)
    o.append(statusbar("#FFFFFF"))
    o.append(handle("#FFFFFF"))
    return "".join(o), m, dict(top=top, bot=bot, ph_top=(H - ph) / 2)


def player_between(leg=1, frac=0.55, reduced=False):
    """Between day 2 and day 3: the route on black, the marker travelling."""
    t = THEMES["dark"]
    m = Marks()
    o = [f'<rect width="{W}" height="{H}" fill="#000000"/>']
    nxt = STOPS[leg + 1]
    rm, pr, pts = route_map(t, 170, 330, mode="play", travelled=(leg, 1.0 if reduced else frac))
    o.append(rm)
    if not reduced:
        a, b = pts[leg], pts[leg + 1]
        mx, my = a[0] + (b[0] - a[0]) * frac, a[1] + (b[1] - a[1]) * frac
        o.append(f'<circle cx="{mx:.2f}" cy="{my:.2f}" r="9" fill="{t["text"]}" opacity="0.25"/>'
                 f'<circle cx="{mx:.2f}" cy="{my:.2f}" r="5" fill="{t["text"]}" stroke="#000" stroke-width="1.5"/>')
    # day lede under the map, Editorial grammar on black
    y = 548
    num = nxt[2].split()[0]
    o.append(text(24, y + 40, num, 52, t["text"], 300, "Funnel Display"))
    lx = 24 + tw(num, 52, "Funnel Display") + 16
    o.append(text(lx, y + 18, f"{nxt[1]}, day {nxt[0]}", 16, "#FFFFFF", 600))
    o.append(text(lx, y + 40, f"{nxt[3]} photos", 13, PLAYER["ink2"]))
    c, top, bot = player_chrome(m, 1, TRIP, "Day 2 → Day 3", True, seg_of(3, 0), 0.0, show_open=False)
    o.append(c)
    o.append(statusbar("#FFFFFF"))
    o.append(handle("#FFFFFF"))
    return "".join(o), m, dict(pts=pts, top=top, bot=bot)


def player_single(fs=1):
    m = Marks()
    o = [f'<rect width="{W}" height="{H}" fill="#000000"/>']
    ph = W / 1.5
    o.append(photo("p1019", 0, (H - ph) / 2, W, ph))
    c, top, bot = player_chrome(m, fs, "14 – 15 February", None, True, 2, 0.6, single=True)
    o.append(c)
    o.append(statusbar("#FFFFFF"))
    o.append(handle("#FFFFFF"))
    return "".join(o), m, dict(top=top, bot=bot)


# ---------------------------------------------------------------- reference (Atlas Stories today)
def ref_sheet():
    """Two phones at 2x: the live Stories grid and the live player (AtlasStoriesScreen.kt)."""
    s = 2.0
    o = []
    # phone A: grid
    a = [f'<rect width="{W}" height="{H}" fill="#FFFFFF"/>', statusbar("#1C1B1F")]
    a.append(g_back(34, STATUS + 26, "#1C1B1F"))
    a.append(text(64, STATUS + 34, "Stories", 24, "#1C1B1F", 600, "Roboto"))
    a.append(g_search(W - 34, STATUS + 26, "#1C1B1F"))
    tiles = [("p1052", "On this day", "3 years ago · 9 moments"), ("p905", "March 2026", "Last month · 24 moments"),
             ("p1035", "Recent favourites", "18 moments"), ("p938", "Weekend away", "Your story · 12 moments")]
    tw_ = (W - 32 - 12) / 2
    for k, (p, ttl, cap) in enumerate(tiles):
        x = 16 + (k % 2) * (tw_ + 12)
        y = STATUS + 64 + (k // 2) * (tw_ + 72)
        a.append(photo(p, x, y, tw_, tw_, 12))
        a.append(f'<rect x="{x+8}" y="{y+tw_-30}" width="78" height="22" rx="11" fill="#000" opacity="0.55"/>')
        a.append(text(x + 16, y + tw_ - 15, cap.split(" · ")[-1], 11, "#FFFFFF", 500, "Roboto"))
        a.append(text(x, y + tw_ + 22, ttl, 16, "#1C1B1F", 500, "Roboto"))
        a.append(text(x, y + tw_ + 40, cap.split(" · ")[0], 11.5, "#49454F", 400, "Roboto"))
    # phone B: player
    b = [f'<rect width="{W}" height="{H}" fill="#000000"/>', photo("p1052", 0, (H - W / 1.5) / 2, W, W / 1.5)]
    b.append(f'<rect x="0" y="0" width="{W}" height="{STATUS+80}" fill="#000" opacity="0.68"/>')
    n = 9
    sw = (W - 24 - (n - 1) * 3) / n
    for k in range(n):
        b.append(f'<rect x="{12+k*(sw+3):.2f}" y="{STATUS+12}" width="{sw:.2f}" height="3" rx="1.5" fill="{"#FFFFFF" if k <= 2 else "#808080"}"/>')
    b.append(text(16, STATUS + 56, "On this day", 16, "#FFFFFF", 500, "Roboto"))
    b.append(g_pause(W - 12 - 72, STATUS + 50, "#FFFFFF"))
    b.append(g_close(W - 12 - 24, STATUS + 50, "#FFFFFF"))
    b.append(f'<rect x="0" y="{H-NAV-68}" width="{W}" height="{68+NAV}" fill="#000" opacity="0.68"/>')
    b.append(g_prev(36, H - NAV - 34, "#FFFFFF"))
    b.append(g_open(W / 2 - 44, H - NAV - 34, "#FFFFFF"))
    b.append(text(W / 2 - 28, H - NAV - 29, "Open photo", 14, "#FFFFFF", 500, "Roboto"))
    b.append(g_next(W - 36, H - NAV - 34, "#FFFFFF"))
    b.append(statusbar("#FFFFFF"))
    for k, body in enumerate((a, b)):
        cid = uid("rp")
        x = 30 + k * (W * s * 0.72 + 40)
        o.append(f'<g transform="translate({x} 330) scale({s*0.72})"><clipPath id="{cid}"><rect width="{W}" height="{H}" rx="18"/></clipPath>'
                 f'<g clip-path="url(#{cid})">{"".join(body)}</g><rect width="{W}" height="{H}" rx="18" fill="none" stroke="#D0D3E0" stroke-width="1.5"/></g>')
    return "".join(o)


# ---------------------------------------------------------------- notes
DATE_TAG = "1080 × 2340 px (360 × 780 dp @3x, S24+). Magenta = annotation only."

NOTES = {
    "01-route": ("Route page (trip with 2+ GPS day stops)", [
        (1, "Opened from Collections → Stories → the trip's tile. It replaces only the first screen of a qualifying trip story; the Stories grid, its search and the existing player stay as they are. No third tab, no new entry point."),
        (2, "Editorial headline: trip name Funnel Display 700 52 sp, tracking −0.045 em, ink; \"March 2026\" Funnel Display 500 22 sp ink-secondary on the same baseline; then a factual line: days, stops, photos. 1 dp rule closes the block. The name is the story's own title (the user renamed this trip); an unnamed trip shows its dates (\"7 – 12 March\"), never a guessed place."),
        (3, "The route is the hero: full-bleed, 300 dp. The backdrop is drawn on the phone from a bundled coastline (Natural Earth 1:50m land, public domain): land a shade off paper, coast 0.8 dp. No network map, no streets, no place names, no tiles."),
        (4, "Each GPS day is one stop: an exact point (3.6 dp ink dot) and a 52 dp round cover of that day's best photo on a short leader, so stops 25 km apart (days 3 and 4) never hide each other. Covers are the tap targets (56 dp); the dotted line is decoration, not a control, and is straight on purpose: it connects observed places, it does not claim a road."),
        (5, "\"Follow the route\": every day of the trip in order, including days without a stop (day 5: \"No location\"). Card = real-shape 3:2 photo, 4 dp radius, \"Day N\" 14 sp ink, date and count 12.5 sp ink-secondary. Swipe sideways; tap opens that day (frame 03)."),
        (6, "\"Play the trip\" is the one lapis element on the page, 52 dp, pinned above the gesture inset with a short paper fade so it is always in view with the route. It starts the existing Stories player (frames 04–06)."),
    ]),
    "02-day-selected": ("Back from day 3: route restored with day 3 selected", [
        (1, "Back from the day page lands here: same scroll, the strip scrolled so day 3 is in view, and day 3 marked as the selected one. Selection is the only other lapis on the page (2.5–3 dp ring on cover and card, day label in brand-text) because it is an active state."),
        (2, "Tapping a cover on the map and tapping a card in the strip do the same thing: open that day. Both are kept so the map and the list never disagree."),
        (3, "The selection survives rotation, process death and a theme change (saved with the story key and its playback fingerprint). If the trip changed meanwhile (photos deleted, hidden or trashed), the page re-plans and drops a selection that no longer exists."),
    ]),
    "03-day": ("A day of the trip (day 3)", [
        (1, "Sub-page grammar from Editorial: trip name 32 sp as the headline, year on its baseline, rule. Back returns to the route (frame 02)."),
        (2, "The Pictures day lede, reused as is: day of month large and light in brand-text, then weekday with \"day 3 of 6\" and the real count. No caption is invented."),
        (3, "Hero: the day's best photo full content width (214 dp, 4 dp radius), then justified real-shape rows with 2 dp gaps, exactly the Pictures day page. Tapping a photo opens the shared viewer with this day as its items."),
        (4, "This is the Pictures day page filtered to one trip day, not a new grid. It scrolls; selection mode, pinch and the viewer behave as on Pictures."),
    ]),
    "04-between": ("Play the trip: travelling between days", [
        (1, "The existing Stories player, extended: before each new day the route is shown on black for 1.6 s and a lapis line travels from the last stop to the next one; the next cover grows to 64 dp with a lapis ring, later stops are dimmed."),
        (2, "The Editorial day lede on black names where the trip is going: date number, weekday and day, real photo count."),
        (3, "Progress segments are grouped per day (6 dp between days, 2 dp inside a day): up to 4 best photos per day, the same pick rule as other stories. The between-days moment has no segment of its own; Open photo hides while it shows."),
        (4, "Remove animations on: no travelling line and no growing cover. The finished route with the next stop selected is shown still for 1 s, then the photos cut in. Tapping right skips it; tapping left goes back to the last photo of the day before."),
    ]),
    "05-playing": ("Play the trip: a photo playing", [
        (1, "Unchanged player controls: progress, title, pause, close at the top; previous, Open photo, next at the bottom; tap the left third for back, elsewhere for next; 5 s per photo; videos open in the gallery player; Back closes."),
        (2, "Added: one line under the title, \"Day 3 · Monday 9 March\" 12.5 sp ink-secondary, so you always know where on the trip you are. Type is Funnel (Editorial); the bars keep their live 68 % black."),
        (3, "Closing (×, Back, or the end of the last day) returns to the route page, with the last day played selected as in frame 02."),
    ]),
    "06-paused": ("Play the trip: paused", [
        (1, "Pause turns into Play; the segment stops where it was (here 45 %). Open photo also pauses before it opens the viewer, as it does today, so nothing plays behind it."),
        (2, "Leaving the app pauses and saves the position (story key, index, playing = false); coming back never starts on its own."),
    ]),
    "07-fallback": ("Trip with fewer than 2 GPS stops: the normal story", [
        (1, "A trip whose photos give 0 or 1 stop (one place, no GPS, GPS redacted or 0,0, or only one day with location) has no route page. Tapping its tile starts the existing Stories player directly, exactly as every story does today: no empty map, no \"no route\" message."),
        (2, "Its title is its dates; progress is the usual one-segment-per-photo bar, without day groups or a day line."),
        (3, "Location access revoked while the route page is open (MEDIA-LOCATION-1 #1460): the next catalogue publication changes the grant epoch, the deck re-plans and the page is replaced by this behaviour. A stale route is never drawn."),
    ]),
    "08-talkback": ("TalkBack focus order", [
        (1, "\"Back to Stories, button\"."),
        (2, "Headline as one heading: \"Iceland, March 2026, 6 days, 5 stops, 191 photos\"."),
        (3, "Stops 3–7: each cover is one stop in day order, \"Day 1, Saturday 7 March, 14 photos, button\". The map backdrop and the dotted line are not focusable."),
        (8, "\"Follow the route\" heading, then each day card: \"Day 1, 7 March, 14 photos, button\"; day 5 adds \"no location\". The list is the full, non-visual alternative to the map, so swiping through it reaches every day."),
        (11, "\"Play the trip, button\" last, so it is never read before the content it plays."),
    ]),
}

FS_NOTES = {
    "01-route": ["200 %: Android 14 non-linear scaling (52 sp → ~73 sp, 14 sp → 28 sp).",
                 "\"March 2026\" moves to its own line; the meta line wraps. The map keeps",
                 "its height; its day labels are capped at 150 % (map labels, like chip",
                 "labels) and TalkBack reads the full text. The page scrolls under the",
                 "pinned Play button, which grows to fit its label."],
    "03-day": ["200 %: the day lede stacks (number, then two wrapped lines); photos",
               "keep their size, rows stay justified."],
    "05-playing": ["200 %: title and day line wrap; the top bar grows, buttons stay 48 dp,",
                   "the photo is not resized (it stays fitted and centred)."],
}


def notes_svg(key, theme, fs, extra_title=""):
    name, notes = NOTES[key]
    o = []
    x = NOTE_X
    o.append(text(x, 90, f"TRIP-ROUTE #1786 · {key}{extra_title}", 30, "#0E1030", 700, "Funnel Display"))
    th = "player, same in both themes" if key.startswith(("04", "05", "06", "07")) else theme
    o.append(text(x, 136, f"{name} · {th} · font {int(fs*100)} %", 24, "#5A5F7A"))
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
        for ln in FS_NOTES.get(key, []):
            o.append(text(x, y + 10, ln, 20, "#5A5F7A"))
            y += 30
        y += 10
    if key.startswith(("04", "05", "06", "07")):
        o.append(text(x, y + 20, "The player ground is #000000 in both themes; this frame is the same in dark.", 20, "#5A5F7A"))
        y += 40
    y += 20
    o.append(f'<rect x="{x}" y="{y}" width="40" height="24" fill="{MAGENTA}" opacity="0.30"/>')
    o.append(text(x + 52, y + 18, "hatched: status bar 36 dp / gesture inset 24 dp (read from WindowInsets)", 19, "#5A5F7A"))
    o.append(f'<rect x="{x}" y="{y+40}" width="40" height="24" fill="none" stroke="{MAGENTA}" stroke-width="2" stroke-dasharray="6 4"/>')
    o.append(text(x + 52, y + 58, "dashed: touch target, measured in dp (all ≥ 48 dp)", 19, "#5A5F7A"))
    if key == "08-talkback":
        o.append(f'<rect x="{x}" y="{y+80}" width="40" height="24" rx="4" fill="none" stroke="{GREEN}" stroke-width="3"/>')
        o.append(text(x + 52, y + 98, "green: TalkBack focus stop, numbered in order", 19, "#5A5F7A"))
    o.append(text(x, 2232, "Photos: Lorem Picsum (Unsplash licence). Trip, dates, stops and counts are synthetic.", 18, "#5A5F7A"))
    o.append(text(x, 2260, "Coastline: Natural Earth 1:50m land (public domain). Stop positions: Reykjavík, Gullfoss,", 18, "#5A5F7A"))
    o.append(text(x, 2288, "Skógafoss, Vík, Jökulsárlón; shown on the frames only as positions, never as names.", 18, "#5A5F7A"))
    return "".join(o)


# ---------------------------------------------------------------- states
def body_for(key, theme, fs):
    if key == "01-route":
        b, m, g = route_page(theme, fs)
        m.call(1, 60, STATUS + 14)
        m.call(2, 14, g["map_top"] - 40)
        m.call(3, W - 16, g["map_top"] + 16)
        p = g["pts"][2]
        m.call(4, p[0] + 12, p[1] - 6)
        m.call(5, 190, g["sec_y"] + 8)
        m.call(6, W - 30, g["by"] + 8)
        return b, m
    if key == "02-day-selected":
        b, m, g = route_page(theme, fs, selected=3, strip_scroll=230)
        m.call(1, 230, g["map_top"] + 216)
        m.call(2, 30, g["sec_y"] + 40)
        m.call(3, W - 16, g["map_top"] + 16)
        return b, m
    if key == "03-day":
        b, m, g = day_page(theme, fs)
        m.call(1, 60, STATUS + 14)
        m.call(2, 14, g["lede_y"] - 50)
        m.call(3, W - 30, g["lede_y"] + 14)
        m.call(4, W - 30, g["lede_y"] + 250)
        return b, m
    if key == "04-between":
        b, m, g = player_between()
        p = g["pts"][2]
        m.call(1, p[0] + 40, p[1] + 20)
        m.call(2, 14, 560)
        m.call(3, W - 20, STATUS + 22)
        m.call(4, W / 2, 660)
        return b, m
    if key == "05-playing":
        b, m, g = player_photo(3, 0, fs)
        m.call(1, W / 2, g["bot"] + 4)
        m.call(2, 200, g["top"] - 20)
        m.call(3, W - 36, STATUS + 70)
        return b, m
    if key == "06-paused":
        b, m, g = player_photo(3, 1, fs, playing=False)
        m.call(1, W - 96, STATUS + 70)
        m.call(2, W / 2, 330)
        return b, m
    if key == "07-fallback":
        b, m, g = player_single(fs)
        m.call(1, W / 2, 300)
        m.call(2, 200, STATUS + 20)
        m.call(3, W / 2, 560)
        return b, m
    if key == "08-talkback":
        b, m, g = route_page(theme, fs, talkback=True)
        return b, m
    raise KeyError(key)


def sheet(key, theme="light", fs=1):
    body, m = body_for(key, theme, fs)
    cid = uid("phone")
    svg = (f'<svg xmlns="http://www.w3.org/2000/svg" width="{SHEET_W}" height="2340" viewBox="0 0 {SHEET_W} 2340">'
           f'<rect width="{SHEET_W}" height="2340" fill="#FAFAFC"/>'
           f'<clipPath id="{cid}"><rect width="{W}" height="{H}"/></clipPath>'
           f'<g transform="scale({SCALE})"><g clip-path="url(#{cid})">{body}{insets()}{m.svg()}</g></g>'
           f'<line x1="1080" y1="0" x2="1080" y2="2340" stroke="#D0D3E0" stroke-width="2"/>'
           f'{notes_svg(key, theme, fs)}</svg>')
    suffix = ("-dark" if theme == "dark" else "") + ("-font200" if fs > 1 else "")
    fn = f"{key}{suffix}.svg"
    with open(os.path.join(OUT, fn), "w") as f:
        f.write(svg)
    return fn


REF_NOTES = [
    ("Observed: Atlas Stories today", [
        "Source: live main, featurestories/AtlasStoriesScreen.kt + StoriesHost.kt (read 2026-12-11).",
        "Entry: Collections → \"Stories\" row → Stories grid (back, title, search; 2 columns;",
        "tile = square cover, moment count, title, caption). Empty and loading states shared.",
        "Tapping a tile opens the full-screen player at once; there is no story page in between.",
        "Player: black; top bar 68 % black with one 3 dp segment per moment, title, pause, close;",
        "bottom bar previous, Open photo, next; tap left third = back, else next; 5 s per photo;",
        "videos via Media3; Back closes; position saved with grant epoch, catalogue revision",
        "and a story fingerprint; a revoked grant or replaced catalogue closes the player.",
    ]),
    ("What TRIP-ROUTE keeps", [
        "The grid, its search, the tile and the entry point. The player and every control,",
        "gesture, timing, pause/resume, Open photo, Back and the saved-position rules.",
        "The grant/catalogue vetoes and hidden/trash/excluded filtering from StoryPlanner.",
    ]),
    ("What it adapts, and why", [
        "A qualifying trip (≥ 2 GPS day stops) opens on a route page first (frames 01–03),",
        "because a trip's meaning is where it went; Play the trip then enters the same player.",
        "Player: progress grouped per day, a day line, and a 1.6 s between-days route",
        "moment (frames 04–06). Type moves to Funnel per Editorial; colours stay.",
        "Trips with < 2 stops keep today's behaviour exactly (frame 07).",
    ]),
    ("Caveats", [
        "The grid and player are drawn from code, not a device capture, and still use",
        "Material type: restyling them is the Editorial BRAND units' job, not this unit's.",
        "Samsung Stories was not behaviour-tested (featurestories/README.md); no parity",
        "claim is made. Trip grouping itself comes from EVENTS-0 #670, not this unit.",
    ]),
]


def ref():
    o = [f'<svg xmlns="http://www.w3.org/2000/svg" width="{SHEET_W}" height="2340" viewBox="0 0 {SHEET_W} 2340">',
         f'<rect width="{SHEET_W}" height="2340" fill="#FAFAFC"/>']
    o.append(text(40, 90, "TRIP-ROUTE #1786 · 00-reference", 30, "#0E1030", 700, "Funnel Display"))
    o.append(text(40, 136, "Reference row: the Atlas Stories host and player this unit extends (as built on main)", 24, "#5A5F7A"))
    o.append(text(40, 300, "Stories grid (StoriesHost → AtlasStoriesScreen)", 22, "#0E1030", 600))
    o.append(text(40 + W * 2 * 0.72 + 40, 300, "Story player (StoryPlayback)", 22, "#0E1030", 600))
    o.append(ref_sheet())
    y = 340 + H * 2 * 0.72 + 80
    o.append(text(40, y, "Both phones drawn at 0.48 scale; the live player looks the same in both themes.", 20, "#5A5F7A"))
    x = NOTE_X
    y = 230
    for title, lines in REF_NOTES:
        o.append(text(x, y, title, 24, "#0E1030", 700, "Funnel Display"))
        y += 38
        for ln in lines:
            o.append(text(x, y, ln, 20, "#0E1030"))
            y += 30
        y += 26
    o.append('</svg>')
    with open(os.path.join(OUT, "00-reference.svg"), "w") as f:
        f.write("".join(o))
    return "00-reference.svg"


if __name__ == "__main__":
    out = [ref()]
    for theme in ("light", "dark"):
        out.append(sheet("01-route", theme))
        out.append(sheet("01-route", theme, 2))
        out.append(sheet("02-day-selected", theme))
        out.append(sheet("03-day", theme))
    out.append(sheet("03-day", "light", 2))
    out.append(sheet("04-between"))
    out.append(sheet("05-playing"))
    out.append(sheet("05-playing", "light", 2))
    out.append(sheet("06-paused"))
    out.append(sheet("07-fallback"))
    out.append(sheet("08-talkback", "light"))
    out.append(sheet("08-talkback", "dark"))
    print(len(out), "frames")
