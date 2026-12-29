#!/usr/bin/env python3
"""ONE-14A (#1898) identity task-page frames: See all faces, Cover photo, Same person?,
inline rename (+ merge conflict), Photos used / Choose photos.

Same pipeline as ONE-14 (../one14-fold-frames) and WORLD-START #1777: the phone is drawn in
dp (360 x 780) inside scale(3) -> 1080 x 2340 px, notes column to the right, magenta marks and
hatched bands are annotation only. Light and dark use the Editorial tokens (EDITORIAL.md);
200% font scales EVERY text size (no caps) and reflows; keyboard-open frames collapse the
headline to a compact top-bar title (stated in the notes). BEFORE frames are redrawn from
the current source strings, not emulator captures. AFTER frames are proposals.

Face-consistent dataset: ONE stock portrait (Lorem Picsum 1027) re-cropped at different zoom
and offset stands in for one person's face group; the pair comparison uses two different crops
of it; "other person" tiles use picsum 64 / 823. No real people, no embeddings.

Run: python3 make_frames.py OUTDIR   then   node render.js OUTDIR FONTDIR
"""
import html, os, sys
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = sys.argv[1] if len(sys.argv) > 1 else os.path.join(HERE, "frames")
os.makedirs(OUT, exist_ok=True)
PHOTO_DIR = os.path.join(HERE, "photos")
PHOTO_HREF = os.path.relpath(PHOTO_DIR, OUT)

W, H, SCALE = 360, 780, 3
STATUS, NAV = 36, 24
SHEET_W = 1080 + 60 + 880
MAGENTA = "#E0218A"
KB_H = 276  # IME height in dp (S24+ Gboard, typical)

LIGHT = dict(name="light", ground="#FBFBF8", rule="#E3E4EC", ink="#0E1030", ink2="#5A5F7A",
             brandtxt="#2639C9", brandfill="#2639C9", onbrand="#FFFFFF", mist="#F2F3F8",
             dlg="#F3F4FA", scrim=0.32, sheetbg="#FAFAFC")
DARK = dict(name="dark", ground="#000000", rule="#24263A", ink="#F2F3F8", ink2="#9AA0B8",
            brandtxt="#8C9BFF", brandfill="#3448E0", onbrand="#FFFFFF", mist="#14162A",
            dlg="#1B1D30", scrim=0.5, sheetbg="#FAFAFC")
# Quiet Frame (current app) BEFORE underlay is white / M3 surface in light
QF = dict(LIGHT, ground="#FFFFFF")

_sizes = {}


def esc(s):
    return html.escape(s, quote=True)


def tw(s, size, fam="Funnel Sans", weight=400):
    return len(s) * size * (0.53 + (0.03 if weight >= 600 else 0))


def wrap(s, size, maxw, fam="Funnel Sans", weight=400):
    lines, cur = [], ""
    for w_ in s.split(" "):
        t = (cur + " " + w_).strip()
        if tw(t, size, fam, weight) <= maxw or not cur:
            cur = t
        else:
            lines.append(cur)
            cur = w_
    return lines + ([cur] if cur else [])


class Marks:
    def __init__(self):
        self.items, self.targets = [], []

    def target(self, x, y, w, h, n=None):
        self.targets.append((x, y, w, h))
        if n is not None:
            self.items.append((n, x + w, y))

    def svg(self):
        o = [f'<rect x="{x}" y="{y}" width="{w}" height="{h}" fill="none" stroke="{MAGENTA}" '
             f'stroke-width="0.8" stroke-dasharray="3 2"/>' for (x, y, w, h) in self.targets]
        for (n, x, y) in self.items:
            x = min(max(x, 10), W - 10); y = min(max(y, 10), H - 10)
            o.append(f'<circle cx="{x}" cy="{y}" r="8" fill="{MAGENTA}" stroke="#FFFFFF" stroke-width="1.2"/>')
            o.append(f'<text x="{x}" y="{y+3.6}" font-family="Funnel Sans, sans-serif" font-size="10" '
                     f'font-weight="700" fill="#FFFFFF" text-anchor="middle">{n}</text>')
        return "".join(o)


class Ctx:
    """Drawing context: theme + font scale; every text size goes through here."""

    def __init__(self, th, fs=1.0):
        self.th, self.fs, self.o, self.m, self.n = th, fs, [], Marks(), 0

    def uid(self, p):
        self.n += 1
        return f"{p}{self.n}"

    def add(self, s):
        self.o.append(s)

    # ---- text
    def T(self, x, y, s, size, fill=None, weight=400, fam="Funnel Sans", anchor="start", fixed=False):
        sz = size if fixed else size * self.fs
        fill = fill or self.th["ink"]
        self.add(f'<text x="{x:.2f}" y="{y:.2f}" font-family="{fam}, sans-serif" font-size="{sz:.2f}" '
                 f'font-weight="{weight}" fill="{fill}" text-anchor="{anchor}">{esc(s)}</text>')

    def P(self, x, y, s, size, maxw, fill=None, weight=400, fam="Funnel Sans", lh=1.32, maxlines=None):
        """Wrapped paragraph whose top edge is y; returns bottom y."""
        sz = size * self.fs
        ls = wrap(s, sz, maxw, fam, weight)
        if maxlines and len(ls) > maxlines:
            ls = ls[:maxlines]
            ls[-1] = ls[-1].rstrip() + "…"
        for k, ln in enumerate(ls):
            self.T(x, y + sz * lh * k + sz * 0.95, ln, size, fill, weight, fam)
        return y + sz * lh * len(ls)

    # ---- shapes
    def rect(self, x, y, w, h, fill, r=0, stroke=None, sw=1, op=None):
        st = f' stroke="{stroke}" stroke-width="{sw}"' if stroke else ""
        o = f' opacity="{op}"' if op is not None else ""
        self.add(f'<rect x="{x:.2f}" y="{y:.2f}" width="{w:.2f}" height="{h:.2f}" rx="{r}" fill="{fill}"{st}{o}/>')

    def hline(self, x1, x2, y):
        self.rect(x1, y, x2 - x1, 1, self.th["rule"])

    def photo(self, pid, x, y, w, h, r=8, z=1.0, fx=0.5, fy=0.5, ring=None):
        if pid not in _sizes:
            _sizes[pid] = Image.open(os.path.join(PHOTO_DIR, f"picsum-{pid}.jpg")).size
        iw, ih = _sizes[pid]
        s = max(w / iw, h / ih) * z
        dw, dh = iw * s, ih * s
        ox = min(max(x + w / 2 - fx * dw, x + w - dw), x)
        oy = min(max(y + h / 2 - fy * dh, y + h - dh), y)
        cid = self.uid("c")
        self.add(f'<clipPath id="{cid}"><rect x="{x:.2f}" y="{y:.2f}" width="{w:.2f}" height="{h:.2f}" rx="{r}"/></clipPath>'
                 f'<g clip-path="url(#{cid})"><image href="{PHOTO_HREF}/picsum-{pid}.jpg" x="{ox:.2f}" y="{oy:.2f}" '
                 f'width="{dw:.2f}" height="{dh:.2f}" preserveAspectRatio="none"/></g>')
        if ring:
            self.rect(x - 1.5, y - 1.5, w + 3, h + 3, "none", r + 1.5, ring, 2)

    def sphere(self, cx, cy, r=10, on=True):
        """Held-sphere selection mark (QUIET_FRAME): lapis filled sphere with check; hollow when off."""
        th = self.th
        if on:
            self.add(f'<circle cx="{cx}" cy="{cy}" r="{r}" fill="{th["brandfill"]}" stroke="#FFFFFF" stroke-width="1.5"/>'
                     f'<path d="M{cx-r*0.42} {cy+r*0.02} L{cx-r*0.1} {cy+r*0.36} L{cx+r*0.46} {cy-r*0.34}" fill="none" '
                     f'stroke="#FFFFFF" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"/>')
        else:
            self.add(f'<circle cx="{cx}" cy="{cy}" r="{r}" fill="#000000" fill-opacity="0.25" stroke="#FFFFFF" stroke-width="1.5"/>')

    def statusbar(self):
        ink = self.th["ink"]; x = W - 22
        self.T(22, 24, "9:41", 14, ink, 600, fixed=True)
        self.add(f'<rect x="{x-22}" y="13" width="20" height="10" rx="2.5" fill="none" stroke="{ink}" stroke-width="1.2"/>'
                 f'<rect x="{x-20}" y="15" width="13" height="6" rx="1.2" fill="{ink}"/>'
                 f'<path d="M{x-44} 23 L{x-30} 23 L{x-30} 11 Z" fill="{ink}"/>')

    def back(self, n=None, y=60, close=False):
        ink = self.th["ink"]; x = 16
        if close:
            self.add(f'<path d="M{x+2} {y-9} L{x+20} {y+9} M{x+20} {y-9} L{x+2} {y+9}" stroke="{ink}" stroke-width="2" stroke-linecap="round"/>')
        else:
            self.add(f'<path d="M{x+14} {y-8} L{x+2} {y} L{x+14} {y+8} M{x+2} {y} L{x+22} {y}" fill="none" stroke="{ink}" '
                     f'stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>')
        if n:
            self.m.target(0, y - 24, 56, 48, n)

    def link(self, x, y, s, size, maxw, fill=None, weight=600, n=None, anchor="start", lh=1.25):
        """Text action: wrapped paragraph whose 48 dp target box is centred on the text block."""
        sz = size * self.fs
        ls = wrap(s, sz, maxw, "Funnel Sans", weight)
        bottom = self.P(x if anchor == "start" else x - maxw, y, s, size, maxw, fill, weight, lh=lh) if anchor == "start" else y
        tw_ = max(tw(l, sz, "Funnel Sans", weight) for l in ls)
        h = max(48, bottom - y + 16)
        mid = y + (bottom - y) / 2
        self.m.target(x - 8, mid - h / 2, tw_ + 16, h, n)
        return max(bottom, mid + h / 2)

    def pill(self, x, y, w, label, primary=True, h=None, n=None, size=15, outline=False):
        th = self.th
        h = h or max(56, size * self.fs * 1.9)
        if primary:
            self.rect(x, y, w, h, th["brandfill"], h / 2)
            self.T(x + w / 2, y + h / 2 + size * self.fs * 0.35, label, size, th["onbrand"], 600, anchor="middle")
        elif outline:
            self.rect(x, y, w, h, "none", h / 2, th["rule"], 1.5)
            self.T(x + w / 2, y + h / 2 + size * self.fs * 0.35, label, size, th["ink"], 600, anchor="middle")
        else:
            self.T(x + w / 2, y + h / 2 + size * self.fs * 0.35, label, size, th["brandtxt"], 600, anchor="middle")
        if n:
            self.m.target(x, y, w, h, n)
        return h

    def head(self, y, title, sub=None, size=32, compact=False):
        """Editorial headline (Funnel Display 32 sp on task pages) + rule; returns y after rule."""
        th = self.th
        if compact:
            self.T(56, y + 22 * self.fs * 0.32 + 20, title, 22, th["ink"], 700, "Funnel Display")
            return y + 52
        yy = self.P(20, y, title, size, 320, th["ink"], 700, "Funnel Display", lh=1.12)
        if sub:
            yy = self.P(20, yy + 2, sub, 13, 320, th["ink2"])
        yy += 10
        self.hline(20, 340, yy)
        return yy + 1

    def bottom_bar(self, top, kb=False):
        """Opaque ground under the pinned action so scrolling content is clipped there."""
        base = (H - KB_H) if kb else H
        self.rect(0, top - 12, W, base - top + 12, self.th["ground"])
        self.hline(0, W, top - 12)

    def scrollthumb(self, y0, y1):
        self.rect(W - 5, y0, 3, y1 - y0, self.th["ink2"], 1.5, op=0.5)

    def keyboard(self):
        top = H - NAV - KB_H
        self.rect(0, top, W, KB_H + NAV, "#ECEDF3" if self.th["name"] == "light" else "#1A1B26")
        kc = "#FFFFFF" if self.th["name"] == "light" else "#2B2D3D"
        for r_, n_ in enumerate((10, 9, 7)):
            kw = (W - 16 - (n_ - 1) * 5) / n_
            for k in range(n_):
                self.rect(8 + k * (kw + 5) + (r_ == 1) * 14, top + 14 + r_ * 54, kw, 44, kc, 6)
        self.rect(8, top + 14 + 3 * 54, W - 16, 44, kc, 6)

    def insets(self):
        pid = self.uid("h")
        self.add(f'<defs><pattern id="{pid}" width="6" height="6" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">'
                 f'<rect width="2" height="6" fill="{MAGENTA}" opacity="0.35"/></pattern></defs>'
                 f'<rect x="0" y="0" width="{W}" height="{STATUS}" fill="url(#{pid})"/>'
                 f'<rect x="0" y="{H-NAV}" width="{W}" height="{NAV}" fill="url(#{pid})"/>')

    def start(self, ground=None):
        self.rect(0, 0, W, H, ground or self.th["ground"])
        self.statusbar()


NAME_LONG = "Mila van der Berg-Jansen"

# ------------------------------------------------------------------ face-consistent dataset
# One person = crops of picsum 1027 (zoom, fx, fy). Face sits near (0.76, 0.40) of that image.
MILA = [(1.00, .78, .46), (1.30, .78, .46), (1.55, .78, .46), (1.15, .76, .50), (1.40, .80, .46),
        (1.10, .78, .44), (1.45, .78, .48), (1.25, .80, .48)]
MILA2 = [(1.2, .78, .46), (1.5, .80, .46), (1.1, .76, .48)]   # the "other group" in the pair
OTHERS = [("64", 1.0, .52, .42), ("823", 1.0, .48, .35), ("64", 1.7, .55, .50), ("823", 1.6, .52, .30)]


def mila(c, i, x, y, w, h=None, r=8, ring=None, grp=MILA):
    z, fx, fy = grp[i % len(grp)]
    c.photo("1027", x, y, w, h or w, r, z, fx, fy, ring)


def other(c, i, x, y, w, r=8):
    pid, z, fx, fy = OTHERS[i % len(OTHERS)]
    c.photo(pid, x, y, w, w, r, z, fx, fy)


# ================================================================ 1 See all faces
def seeall_before(c):
    th = c.th
    c.start(QF["ground"])
    c.back()
    c.T(20, 112, "Unknown group", 38, th["brandtxt"], 700, "Funnel Display")
    mila(c, 0, 20, 128, 320, 240)
    c.T(20, 392, "5 photos · not named yet", 14, th["ink2"])
    c.T(20, 436, "See all faces", 15, th["brandtxt"], 600)
    c.pill(20, 460, 320, "Who is this?")
    c.rect(0, 0, W, H, "#000000", op=th["scrim"])
    dx, dy, dw, dh = 28, 150, 304, 460
    c.rect(dx, dy, dw, dh, th["dlg"], 28)
    c.T(dx + 24, dy + 46, "All faces in this group", 22)
    for k in range(5):
        cx, cy = dx + 24 + (k % 2) * 128, dy + 66 + (k // 2) * 126
        mila(c, k, cx, cy, 112, 100)
        c.T(cx, cy + 116, f"Face {k+1} of 5", 12, th["ink2"])
    c.T(dx + dw - 24, dy + dh - 20, "Done", 15, th["brandtxt"], 600, anchor="end")


def seeall_after(c, sel=0, state="normal", kb=False):
    th = c.th
    c.start()
    c.back(1)
    if kb:
        return seeall_name_kb(c)
    count = {"normal": "5 faces · not named yet", "large": "68 faces · not named yet",
             "loading": "Getting faces ready", "failed": "5 faces · 2 can’t load right now"}[state]
    y = c.head(84, "Faces", count)
    # --- hero: the selected face large, with its place in the group
    hh = 188 if c.fs < 1.5 else 120
    if state == "loading":
        c.rect(20, y + 14, 320, hh, th["mist"], 8)
        c.T(180, y + 14 + hh / 2 + 4, "Getting faces ready", 13, th["ink2"], anchor="middle")
    else:
        mila(c, sel, 20, y + 14, 320, hh, 8)
        c.sphere(40, y + 34, 10)
    c.T(20, y + 14 + hh + 20 * c.fs, f"Face {sel+1} of {68 if state=='large' else 5}", 13, th["ink2"])
    gy = y + 14 + hh + 30 + 14 * c.fs
    cols, g = 4, 8
    tile = (320 - g * (cols - 1)) / cols
    total = 68 if state == "large" else 5
    shown = 20 if state == "large" else 5
    for k in range(shown):
        cx, cy = 20 + (k % cols) * (tile + g), gy + (k // cols) * (tile + g)
        if state == "loading":
            c.rect(cx, cy, tile, tile, th["mist"], 6)
        elif state == "failed" and k in (3, 4):
            c.rect(cx, cy, tile, tile, th["mist"], 6, th["rule"])
            c.P(cx + 4, cy + tile / 2 - 12, "Face preview unavailable", 10, tile - 8, th["ink2"], lh=1.2, maxlines=3)
        else:
            mila(c, k, cx, cy, tile, tile, 6, ring=(th["brandfill"] if k == sel else None))
        if k == sel:
            c.sphere(cx + 12, cy + 12, 8)
    rows = (shown + cols - 1) // cols
    ey = gy + rows * (tile + g)
    if state == "large":
        c.scrollthumb(gy, gy + 240)
    elif state == "failed":
        c.link(20, ey + 6, "Retry", 14, 100, th["brandtxt"], 600, n=4)
    else:
        c.link(20, ey + 6, "Some faces are different", 14, 320, th["ink"], 500, n=4)
    top = H - NAV - 16 - 56
    c.bottom_bar(top - 48 if state == "large" else top)
    if state == "large":
        c.link(20, top - 12 - 40, "Show more (24 of 44)", 14, 300, th["brandtxt"], 600, n=4)
    c.pill(20, top, 320, "Who is this?", n=2)


def seeall_name_kb(c):
    """Keyboard open: headline collapses to a compact title; face strip + name field + ranked shortlist + primary stay above the IME."""
    th = c.th
    c.back(1)
    c.T(56, 66 + 4 * (c.fs - 1), "Who is this?", 22 if c.fs < 1.5 else 28, th["ink"], 700, "Funnel Display", fixed=True)
    y = 92 + (8 if c.fs >= 1.5 else 0)
    # face strip (the group stays visible)
    sw = 44
    for k in range(5):
        mila(c, k, 20 + k * (sw + 6), y, sw, sw, 6)
    if c.fs < 1.5:
        c.T(20 + 5 * (sw + 6) + 4, y + 28, "5 faces", 12, th["ink2"])
    y += sw + 14
    # name field: ink underline, lapis only on the caret/active rule
    c.T(20, y + 12, "Name", 12, th["ink2"])
    c.T(20, y + 40 * c.fs ** 0.6, "Mil", 22, th["ink"], 500, "Funnel Display")
    fy = y + 52 * c.fs ** 0.6
    c.rect(20, fy, 320, 2, th["brandfill"])
    c.rect(20 + tw("Mil", 22 * c.fs, "Funnel Display", 500) + 3, fy - 28 * c.fs ** 0.6, 2, 26 * c.fs ** 0.6, th["brandfill"])
    c.m.target(20, y + 18, 320, fy - y - 10, 3)
    y = fy + 14
    y = c.P(20, y, "Looks like someone you know?", 13, 320, th["ink2"], 600) + 8
    rows = 2 if c.fs < 1.5 else 1
    for k in range(rows):
        c.hline(20, 340, y)
        mila(c, k + 5, 20, y + 6, 40, 40, 6)
        c.T(72, y + 22 * c.fs ** 0.8, ["Mila", "Milan"][k], 16, th["ink"], 500)
        c.T(72, y + 22 * c.fs ** 0.8 + 16 * c.fs, ["12 confirmed faces", "3 confirmed faces"][k], 12, th["ink2"])
        c.T(340, y + 30, "Add", 14, th["brandtxt"], 600, anchor="end")
        c.m.target(280, y, 60, 52 * max(1, c.fs * 0.8), 4 if k == 0 else None)
        y += 52 * max(1, c.fs * 0.8)
    top = H - KB_H - 8 - 56 - NAV
    c.pill(20, H - KB_H - NAV - 64, 320, "Create person", h=56, n=2)
    c.keyboard()


# ================================================================ 2 Cover photo
def cover_before(c):
    th = c.th
    c.start(QF["ground"])
    c.back(close=True)
    c.T(56, 66, "Change profile picture", 17, th["ink"], 500)
    c.T(340, 66, "Use automatic", 13, th["brandtxt"], 600, anchor="end")
    cols, g = 3, 4
    t = (W - g * (cols - 1)) / cols
    for k in range(12):
        cx, cy = (k % cols) * (t + g), 92 + (k // cols) * (t + g)
        if k < 7:
            mila(c, k, cx, cy, t, t, 0, ring=None)
        else:
            other(c, k, cx, cy, t, 0)
        if k == 2:
            c.rect(cx + 2, cy + 2, t - 4, t - 4, "none", 0, th["brandfill"], 4)
            c.T(cx + 8, cy + t - 10, "Selected", 11, "#FFFFFF", 600)
    top = H - NAV - 76
    c.rect(0, top - 8, W, 84, th["ground"])
    c.pill(20, top, 320, "Use as profile picture")


def cover_after(c, state="normal"):
    th = c.th
    c.start()
    c.back(1)
    y = c.head(84, "Cover photo", "Mila · choose one face")
    hh = 96
    c.T(20, y + 22, "Current cover" if state == "normal" else "Automatic", 13, th["ink2"], 600)
    y += 30 * c.fs
    if state == "auto":
        c.rect(20, y, hh, hh, th["mist"], 8)
        c.T(20 + hh / 2, y + hh / 2 + 10, "M", 36, th["brandtxt"], 700, "Funnel Display", anchor="middle")
        c.P(20 + hh + 14, y + 4, "No cover chosen. Atlas shows the most recent clear face.", 13, 320 - hh - 14, th["ink2"])
    else:
        mila(c, 0, 20, y, hh, hh, 8)
        c.P(20 + hh + 14, y + 4, "Shown on the person card and in People.", 13, 320 - hh - 14, th["ink2"])
    y += hh + 18
    c.T(20, y + 12, "Pick a new one", 13, th["ink2"], 600)
    if c.fs < 1.5:
        c.T(340, y + 12, "Use automatic", 13, th["brandtxt"], 600, anchor="end")
        c.m.target(236, y - 12, 104, 48, 3)
        y += 24
    else:
        y += 26 * c.fs
        c.T(20, y + 12, "Use automatic", 13, th["brandtxt"], 600)
        c.m.target(20, y - 12, 150, 48, 3)
        y += 22 * c.fs
    cols, g = 3, 8
    t = (320 - g * (cols - 1)) / cols
    for k in range(9):
        cx, cy = 20 + (k % cols) * (t + g), y + (k // cols) * (t + g)
        sel = (k == 2)
        mila(c, k, cx, cy, t, t, 8, ring=(th["brandfill"] if sel else None))
        c.sphere(cx + 14, cy + 14, 9, on=sel) if sel else None
    c.m.target(20 + 2 * (t + g), y, t, t, 4)
    c.scrollthumb(y, y + 150)
    # Cancel stays explicit (abandonable edit), one lapis primary
    if c.fs >= 1.5:
        top = H - NAV - 16 - 120
        c.bottom_bar(top)
        c.pill(20, top, 320, "Use as cover photo", h=56, n=5)
        c.pill(20, top + 62, 320, "Cancel", primary=False, outline=True, h=56, n=2)
    else:
        top = H - NAV - 16 - 56
        c.bottom_bar(top)
        c.pill(20, top, 104, "Cancel", primary=False, outline=True, h=56, n=2, size=15)
        c.pill(134, top, 206, "Use as cover photo", h=56, n=5, size=15)


# ================================================================ 3 Same person?
def same_before(c):
    th = c.th
    c.start(QF["ground"])
    c.back(close=True)
    c.T(56, 66, "Same person?", 22, th["ink"], 500)
    c.T(340, 66, "Undo", 14, th["ink2"], 600, anchor="end")
    mila(c, 0, 20, 100, 150, 190, 8)
    mila(c, 3, 190, 100, 150, 190, 8, grp=MILA2)
    c.T(20, 312, "Unnamed group", 14, th["ink"])
    c.T(190, 312, "Unnamed group", 14, th["ink"])
    c.T(20, 336, "Name first group", 13, th["brandtxt"], 600)
    c.T(190, 336, "Name second group", 13, th["brandtxt"], 600)
    c.T(180, 220, "and", 13, th["ink2"], anchor="middle")
    c.T(20, 400, "Show skipped", 14, th["brandtxt"], 600)
    top = H - NAV - 70
    c.pill(20, top, 96, "No", primary=False, outline=True, h=52)
    c.pill(124, top, 96, "Skip", primary=False, h=52)
    c.pill(228, top, 112, "Yes", h=52)


def same_after(c, state="normal", long=False):
    th = c.th
    c.start()
    c.back(1)
    c.T(340, 66, "Undo", 14, th["ink2"], 600, anchor="end")
    c.m.target(280, 36, 72, 48, 2)
    sub = "Question 3 of 12" if state == "normal" else "Question 3 of 12 · skipped"
    y = c.head(84, "Same person?", sub)
    if state == "empty":
        c.T(20, y + 40, "No open questions.", 16, th["ink"], 500)
        c.T(20, y + 40 + 22 * c.fs, "Show skipped", 14, th["brandtxt"], 600)
        c.m.target(20, y + 40 + 22 * c.fs - 20, 220, 48, 3)
        top = H - NAV - 16 - 56
        c.bottom_bar(top)
        c.pill(20, top, 320, "Back to People", n=1)
        return
    if state == "changed":
        c.T(20, y + 36, "Group changed", 18, th["ink"], 600)
        c.P(20, y + 50, "Return to the question and try again.", 15, 320, th["ink2"])
        top = H - NAV - 16 - 56
        c.bottom_bar(top)
        c.pill(20, top, 320, "Return", n=3)
        return
    # two groups side by side, each with a hero and two more faces
    tw_ = 147
    hh = 170 if c.fs < 1.5 else 84
    for side, x in ((0, 20), (1, 193)):
        grp = MILA if side == 0 else MILA2
        mila(c, 0, x, y + 14, tw_, hh, 8, grp=grp)
        yy = y + 14 + hh + 6
        s = (tw_ - 6) / 2
        if c.fs < 1.5:   # at 200% the extra faces scroll below the fold so names stay above the pinned choices
            mila(c, 1, x, yy, s, s, 6, grp=grp)
            mila(c, 2, x + s + 6, yy, s, s, 6, grp=grp)
    cy = y + 14 + hh * 0.5
    c.add(f'<circle cx="180" cy="{cy:.1f}" r="12" fill="{th["ground"]}" stroke="{th["rule"]}"/>')
    c.T(180, cy + 3.6, "and", 9.5, th["ink2"], 600, anchor="middle", fixed=True)
    ly = y + 14 + hh + 6 + ((tw_ - 6) / 2 if c.fs < 1.5 else 0) + 14
    if long:   # both groups already carry long names: the name replaces 'Unnamed group'; the rename action is the name itself
        ml = 3 if c.fs >= 1.5 else 2
        b1 = c.P(20, ly, "Maria van der Berg-Jansen", 14, tw_ - 24, th["ink"], 500, lh=1.2, maxlines=ml)
        b2 = c.P(193, ly, "Jan-Willem Christiaan Bakker", 14, tw_ - 24, th["ink"], 500, lh=1.2, maxlines=ml)
        c.m.target(12, ly - 8, tw_ + 16, max(b1, b2) - ly + 16, 4)
        c.m.target(185, ly - 8, tw_ + 16, max(b1, b2) - ly + 16, None)
        sy_ = max(b1, b2) + 12
    else:
        b1 = c.P(20, ly, "Unnamed group", 14, tw_, th["ink"], 500, lh=1.2)
        b2 = c.P(193, ly, "Unnamed group", 14, tw_, th["ink"], 500, lh=1.2)
        ny = max(b1, b2) + 2
        n1 = c.P(20, ny, "Name first group", 13, tw_, th["brandtxt"], 600, lh=1.2)
        n2 = c.P(193, ny, "Name second group", 13, tw_, th["brandtxt"], 600, lh=1.2)
        c.m.target(12, ny - 8, tw_ + 16, max(48, max(n1, n2) - ny + 16), 4)
        c.m.target(185, ny - 8, tw_ + 16, max(48, max(n1, n2) - ny + 16), None)
        sy_ = max(n1, n2) + 12
    c.link(20, sy_, "Show skipped", 13, 200, th["ink2"], 500, n=7)
    top = H - NAV - 16 - 56
    if c.fs >= 1.5:
        top = H - NAV - 16 - 120
    c.bottom_bar(top)
    if c.fs >= 1.5:  # 200%: choices stack, Yes first (still one lapis action)
        c.pill(20, top, 320, "Yes", h=56, n=1)
        c.pill(20, top + 62, 150, "No", primary=False, outline=True, h=56, n=5)
        c.pill(190, top + 62, 150, "Skip", primary=False, h=56, n=6)
    else:
        c.pill(20, top, 96, "No", primary=False, outline=True, h=56, n=5)
        c.pill(124, top, 92, "Skip", primary=False, h=56, n=6)
        c.pill(224, top, 116, "Yes", h=56, n=1)


# ================================================================ 4 Rename on the person page
def person_head(c, y, name, face=96, edit=False):
    th = c.th
    mila(c, 0, 20, y, face, face, 12)
    return y + face + 14


def rename_before(c):
    th = c.th
    c.start(QF["ground"])
    # person page behind
    c.T(20, 112, "Mila", 38, th["brandtxt"], 700, "Funnel Display")
    mila(c, 0, 20, 128, 96, 96, 12)
    c.T(20, 252, "128 photos", 14, th["ink2"])
    c.rect(0, 0, W, H, "#000000", op=th["scrim"])
    dx, dy, dw, dh = 12, 140, 336, 330
    c.rect(dx, dy, dw, dh, th["dlg"], 28)
    c.T(dx + 24, dy + 38, "Edit name", 22)
    c.rect(dx + 24, dy + 58, dw - 48, 52, "none", 4, th["ink2"], 1)
    c.T(dx + 36, dy + 91, "Mila", 16)
    c.T(dx + 24, dy + 134, "Name search", 12, th["ink2"], 600)
    for k, nm in enumerate(["Mila", "Milan"]):
        c.T(dx + 24, dy + 164 + k * 34, nm, 15)
    c.T(dx + 24, dy + 238, "More people", 14, th["brandtxt"], 600)
    c.T(dx + dw - 100, dy + dh - 22, "Cancel", 15, th["brandtxt"], 600, anchor="end")
    c.T(dx + dw - 24, dy + dh - 22, "Save", 15, th["brandtxt"], 600, anchor="end")


def rename_after(c, conflict=False, long=False):
    th = c.th
    c.start()
    c.back(1)
    if not conflict:
        # keyboard open: face stays, headline becomes the field, Save/Cancel above the IME
        big = c.fs >= 1.5
        if big:
            mila(c, 0, 20, 88, 56, 56, 8)
            c.T(88, 112, "Name", 12, th["ink2"])
            nm = NAME_LONG if long else "Mila"
            fsz = 22 if long else 32   # long names: the field uses the 22 sp input style so an 11-character token still fits at 200%
            lines = wrap(nm, fsz * c.fs * 1.2, 316, "Funnel Display", 700)
            ly0 = 152
            for k_, ln in enumerate(lines):
                c.T(20, ly0 + fsz * c.fs * 1.15 * (k_ + 0.8), ln, fsz, th["ink"], 700, "Funnel Display")
            fy = ly0 + fsz * c.fs * 1.15 * len(lines) + 6
            c.rect(20, fy, 320, 2, th["brandfill"])
            c.rect(20 + tw(lines[-1], fsz * c.fs, "Funnel Display", 700) + 3, fy - fsz * c.fs, 2, fsz * c.fs * 0.95, th["brandfill"])
            c.m.target(20, ly0 - 6, 320, fy - ly0 + 14, 3)
            y = fy + 18
        else:
            mila(c, 0, 20, 90, 72, 72, 10)
            c.T(106, 100, "Name", 12, th["ink2"])
            nm = NAME_LONG if long else "Mila"
            lines = wrap(nm, 32 * 1.12, 230, "Funnel Display", 700)
            for k_, ln in enumerate(lines):
                c.T(106, 134 + 36 * k_, ln, 32, th["ink"], 700, "Funnel Display")
            fy = 146 + 36 * (len(lines) - 1)
            c.rect(106, fy + 8, 234, 2, th["brandfill"])
            c.rect(106 + tw(lines[-1], 32, "Funnel Display", 700) + 3, fy - 24, 2, 26, th["brandfill"])
            c.m.target(106, 106, 234, fy - 98 + 14, 3)
            y = max(fy + 34, 190)
        if not big:
            c.T(20, y + 14, "People with this name", 13, th["ink2"], 600)
            y += 24 * c.fs
        for k, (nm, sub) in enumerate([("Mila", "128 photos · this person"), ("Milan", "40 photos")][:0 if big else 2]):
            c.hline(20, 340, y)
            c.T(20, y + 24 * c.fs ** 0.8, nm, 16, th["ink"], 500)
            c.T(20, y + 24 * c.fs ** 0.8 + 18 * c.fs, sub, 12, th["ink2"])
            y += 52 * max(1, c.fs * 0.85)
        if not big:
            c.m.target(20, 258, 320, 52, 4)
        by = H - KB_H - NAV - 64
        c.pill(20, by, 150, "Cancel", primary=False, outline=True, h=56, n=2)
        c.pill(180, by, 160, "Save", h=56, n=1)
        c.keyboard()
    else:
        # conflict: the typed name already belongs to someone; both results stay visible, nothing auto-merges
        mila(c, 0, 20, 90, 72, 72, 10)
        c.T(106, 112, "Name", 12, th["ink2"])
        c.T(106, 140, "Sanne", 32, th["ink"], 700, "Funnel Display")
        y = 188
        c.hline(20, 340, y)
        y = c.P(20, y + 14, "There’s already a person called Sanne.", 17, 320, th["ink"], 600, lh=1.3) + 14
        other(c, 2, 20, y, 56, 8)
        c.T(88, y + 22, "Sanne", 15, th["ink"], 600)
        c.T(88, y + 42, "212 photos", 12, th["ink2"])
        mila(c, 0, 190, y, 56, 56, 8)
        c.T(258, y + 22, "Mila", 15, th["ink"], 600)
        c.T(258, y + 42, "128 photos", 12, th["ink2"])
        y += 76 + 14 * c.fs
        c.P(20, y, "Merge puts both in one person. Rename keeps two people with the same name.", 13, 320, th["ink2"])
        by = H - NAV - 16 - 56 - 64 - 64
        c.bottom_bar(by)
        c.pill(20, by, 320, "Merge with Sanne", h=56, n=1)
        c.pill(20, by + 64, 320, "Rename and keep both", primary=False, outline=True, h=56, n=2)
        c.pill(20, by + 128, 320, "Cancel", primary=False, h=56, n=3)


# ================================================================ 5 Photos used / Choose photos
def refs_before(c):
    th = c.th
    c.start(QF["ground"])
    c.T(20, 112, "Swap person", 38, th["brandtxt"], 700, "Funnel Display")
    c.rect(0, 0, W, H, "#000000", op=th["scrim"])
    sy = 170
    c.rect(0, sy, W, H - sy, th["dlg"], 28)
    c.T(24, sy + 44, "Photos used for Mila", 20)
    c.T(W - 24, sy + 44, "Close", 14, th["brandtxt"], 600, anchor="end")
    for k in range(6):
        cx, cy = 24 + (k % 3) * 108, sy + 70 + (k // 3) * 108
        mila(c, k, cx, cy, 100, 100, 6)
    c.T(24, sy + 316, "Add photos", 15, th["brandtxt"], 600)
    c.T(24, sy + 350, "Forget photos for Mila", 15, th["ink"], 500)


def refs_after(c, mode="used"):
    th = c.th
    c.start()
    c.back(1)
    if mode == "used":
        y = c.head(84, "Photos used", "for Mila · 8 of 12")
        cols, g = 3, 8
        t = (320 - g * (cols - 1)) / cols
        for k in range(8):
            cx, cy = 20 + (k % cols) * (t + g), y + 14 + (k // cols) * (t + g)
            mila(c, k, cx, cy, t, t, 8)
            c.add(f'<circle cx="{cx+t-18}" cy="{cy+18}" r="11" fill="#000" fill-opacity="0.45"/>'
                  f'<path d="M{cx+t-23} {cy+13} L{cx+t-13} {cy+23} M{cx+t-13} {cy+13} L{cx+t-23} {cy+23}" stroke="#fff" stroke-width="1.8" stroke-linecap="round"/>')
            if k == 0:
                c.m.target(cx + t - 48, cy, 48, 48, 3)
        ey = y + 14 + 3 * (t + g)
        c.scrollthumb(y + 14, y + 190)
        top = H - NAV - 16 - 56 - 56
        c.bottom_bar(top)
        c.pill(20, top, 320, "Add photos", h=56, n=1)
        c.rect(0, top + 56, 0, 0, "none")
        bt = c.P(20, top + 56 + 10, "Forget photos for Mila", 14, 320, th["ink"], 500, lh=1.2)
        mid = (top + 56 + 10 + bt) / 2
        c.m.target(12, mid - 24, tw("Forget photos for Mila", 14 * c.fs) + 16, 48, 2)
    else:
        # choose photos at the 12-photo cap: counter explains why the rest are dimmed; Next stays reachable
        y = c.head(84, "Choose photos", "Which one is Mila?")
        y = c.P(20, y + 10, "Choose 3 to 12 photos of one person. 12 chosen, remove one to pick another.", 13, 320, th["ink2"]) + 12
        y = c.link(20, y + 12, "Sort: Newest first", 13, 300, th["brandtxt"], 600, n=3) - 4
        cols, g = 4, 6
        t = (320 - g * (cols - 1)) / cols
        for k in range(20):
            cx, cy = 20 + (k % cols) * (t + g), y + (k // cols) * (t + g)
            if k < 12:
                mila(c, k, cx, cy, t, t, 6)
                c.sphere(cx + 13, cy + 13, 8)
            else:
                other(c, k, cx, cy, t, 6)
                c.rect(cx, cy, t, t, th["ground"], 6, op=0.6)
        c.m.target(20, y, t, t, 4)
        c.scrollthumb(y, y + 190)
        top = H - NAV - 16 - 56
        c.bottom_bar(top)
        c.pill(20, top, 320, "Next", h=56, n=1)


# ================================================================ sheets
# key, title, kind, before/after fn, theme, fs, kb, extra args, source/proposal, marks, path, rubric
def spec():
    L, D = LIGHT, DARK
    P = []

    def add(key, title, kind, fn, th, fs, text, marks, path, rubric, **kw):
        P.append(dict(key=key, title=title, kind=kind, fn=fn, th=th, fs=fs, text=text, marks=marks,
                      path=path, rubric=rubric, kw=kw))

    sa_b = "AlertDialog, UnknownFacesReviewScreen.kt:456-511: 'All faces in this group', 'Face N of M', 'Done'."
    sa_p = ("Task page 'Faces': Editorial 32 sp headline, selected face as hero, 4-up face grid, held sphere on the "
            "selected face, 'Who is this?' pinned as the one lapis action. Selection, group and naming context stay.")
    sa_m = ["1 Back arrow returns to the exact unknown group (scroll, selection, naming context).",
            "2 'Who is this?' = the existing naming step; nothing auto-names.",
            "4 'Some faces are different' = existing split action (UnknownFacesReviewScreen.kt:724)."]
    sa_path = "Origin: Unknown group > See all faces. Back = group at the same position. No save/cancel here: browsing only."
    add("01-see-all-faces", "See all faces", "before", seeall_before, QF, 1, sa_b, [], sa_path, "context")
    add("01-see-all-faces-light", "See all faces", "after", seeall_after, L, 1, sa_p, sa_m, sa_path, "#1 #3 #8")
    add("01-see-all-faces-dark", "See all faces", "after", seeall_after, D, 1, sa_p, sa_m, sa_path, "#8 dark")
    add("01-see-all-faces-light-200", "See all faces, 200% font", "after", seeall_after, L, 2.0, sa_p + " At 200% the hero shrinks to 120 dp, the grid scrolls, 'Who is this?' stays pinned.", sa_m, sa_path, "#6 font")
    add("01-see-all-faces-light-keyboard", "See all faces: naming, keyboard open", "after", seeall_after, L, 1,
        "Who is this? with the IME open. The headline collapses to a 22 sp top-bar title; the face strip, the name field, the shortlist ('Looks like someone you know?': existing match list, 'Add') and 'Create person' all stay above the keyboard. Shortlist = the existing matches; when there are none it shows 'Find a person' (existing search), never a fake ranking.",
        ["1 Back.", "2 'Create person' stays above the IME.", "3 Name field.", "4 'Add' puts this group on that person (existing)."],
        "Origin: See all faces > Who is this?. Back closes the IME first, then returns. Cancel = Back, no change.", "#1 #2 #6", kb=True)
    add("01-see-all-faces-light-200-keyboard", "See all faces: naming, 200% font, keyboard open", "after", seeall_after, L, 2.0,
        "Densest page at 200% with the IME open: compact 22 sp title, face strip, field, shortlist (one row, the rest scrolls) and 'Create person' all stay above the keyboard; the shortlist caption wraps.",
        ["1 Back.", "2 'Create person' stays above the IME.", "3 Name field.", "4 'Add' puts this group on that person (existing)."],
        "Origin: See all faces > Who is this?. Back closes the IME first, then returns. Cancel = Back, no change.", "#6 font + keyboard", kb=True)
    add("01-see-all-faces-light-68", "See all faces: 68 faces", "after", seeall_after, L, 1,
        "Large group: grid scrolls, 'Show more (24 of 44)' is the existing paging action (SPLIT_GRID_PAGE_FACES); hero and 'Who is this?' stay put.",
        sa_m, sa_path, "#6 huge library", state="large")
    add("01-see-all-faces-light-states", "See all faces: failed images", "after", seeall_after, L, 1,
        "Two faces cannot load: tiles say 'Face preview unavailable' (existing string); Retry is a text action; the group, selection and 'Who is this?' are untouched. Loading state ('Getting faces ready') is the second state in this sheet's dark twin.",
        sa_m, sa_path, "#6 error", state="failed")
    add("01-see-all-faces-dark-loading", "See all faces: loading", "after", seeall_after, D, 1,
        "Loading: skeleton hero and tiles in the 'mist' surface, existing copy 'Getting faces ready'; Back and 'Who is this?' remain reachable.",
        sa_m, sa_path, "#6 loading", state="loading")

    cv_b = "Full-screen PersonFaceCoverChooser.kt:56-110: 'Change profile picture', Close, 'Use automatic', grid with 'Selected', 'Use as profile picture'."
    cv_p = ("Navigated task 'Cover photo' (decided name, ONE_ATLAS 3A): current cover as orientation, candidate faces, held sphere on the chosen one, "
            "'Use automatic' kept, explicit Cancel + one lapis 'Use as cover photo'. Same selection and save semantics.")
    cv_m = ["1 Back = cancel, no change.", "2 Cancel stays explicit (abandonable edit).", "3 'Use automatic' keeps clearing the choice.",
            "4 Candidate tile: 3-up, 48 dp+.", "5 Save applies and returns to the person at the same scroll."]
    cv_path = "Origin: Person page > Change cover photo (also from People). Save = apply + return; Cancel/Back = return unchanged; position restored."
    add("02-cover-photo", "Cover photo", "before", cover_before, QF, 1, cv_b, [], cv_path, "context")
    add("02-cover-photo-light", "Cover photo", "after", cover_after, L, 1, cv_p, cv_m, cv_path, "#1 #3 #8")
    add("02-cover-photo-dark", "Cover photo", "after", cover_after, D, 1, cv_p, cv_m, cv_path, "#8 dark")
    add("02-cover-photo-light-200", "Cover photo, 200% font", "after", cover_after, L, 2.0, cv_p + " 200%: grid scrolls under the pinned Cancel/Save row.", cv_m, cv_path, "#6 font")
    add("02-cover-photo-light-auto", "Cover photo: no cover chosen", "after", cover_after, L, 1,
        "Missing current cover: the 'Current cover' slot shows the automatic face (initial on mist) and says so; 'Use automatic' is the way back.", cv_m, cv_path, "#6 missing cover", state="auto")

    sp_b = "Full-screen SamePersonQueueScreen.kt:709-786: Close, 'Same person?', 'Undo', two groups, 'Name first/second group', 'No' 'Skip' 'Yes', 'Show skipped'."
    sp_p = ("Navigated page 'Same person?': both groups visible together (hero + two more faces each) so the comparison is real; "
            "'Yes' is the one lapis action, 'No' and 'Skip' stay, Undo and naming each group stay. Back restores queue position, filters and scroll.")
    sp_m = ["1 'Yes' (merge groups into one person, as today).", "2 Undo (existing).", "3 Show skipped.",
            "4 Name this group (existing).", "5 'No' (not one person).", "6 'Skip'.", "7 Show skipped (existing)."]
    sp_path = "Origin: People > 'Help Atlas get people right'. Back returns to People at the same queue position, filter and scroll. Nothing merges without 'Yes'."
    add("03-same-person", "Same person?", "before", same_before, QF, 1, sp_b, [], sp_path, "context")
    add("03-same-person-light", "Same person?", "after", same_after, L, 1, sp_p, sp_m, sp_path, "#1 #3 #8")
    add("03-same-person-dark", "Same person?", "after", same_after, D, 1, sp_p, sp_m, sp_path, "#8 dark")
    add("03-same-person-light-200", "Same person?, 200% font", "after", same_after, L, 2.0, sp_p + " 200%: choices stack (Yes, then No/Skip), content scrolls above them.", sp_m, sp_path, "#6 font")
    add("03-same-person-light-200-longnames", "Same person?: long names, 200% font", "after", same_after, L, 2.0,
        "Two named groups with long names in half-width columns at 200%: names wrap to at most three lines and end in an ellipsis, the full name is the accessibility label; choices stay pinned.",
        sp_m, sp_path, "#6 long name + font", long=True)
    add("03-same-person-light-changed", "Same person?: group changed", "after", same_after, L, 1,
        "Existing failure copy: 'Group changed', 'Return to the question and try again.', 'Return'. No decision is applied.", sp_m, sp_path, "#6 error", state="changed")
    add("03-same-person-dark-empty", "Same person?: no open questions", "after", same_after, D, 1,
        "Empty queue: 'No open questions.' (existing), 'Show skipped', and a way back.", sp_m, sp_path, "#6 empty", state="empty")

    rn_b = "Dialog PersonPageScreen.kt:472-606: 'Edit name', Name field, 'Name search', 'More people', Cancel/Save."
    rn_p = ("Inline rename on the person headline: the face stays large, the headline becomes the field (Funnel 32 sp, lapis rule), "
            "'People with this name' = the existing Name search list, explicit Cancel and Save above the IME. No dialog.")
    rn_m = ["1 Save.", "2 Cancel.", "3 Name field (headline).", "4 Existing-name list row."]
    rn_path = "Origin: Person page > More > Edit name. Save = rename and return to the person at the same scroll; Cancel/Back = unchanged."
    add("04-rename", "Rename a person", "before", rename_before, QF, 1, rn_b, [], rn_path, "context")
    add("04-rename-light-keyboard", "Rename: keyboard open", "after", rename_after, L, 1, rn_p, rn_m, rn_path, "#1 #6 keyboard")
    add("04-rename-dark-keyboard", "Rename: keyboard open", "after", rename_after, D, 1, rn_p, rn_m, rn_path, "#8 dark")
    add("04-rename-light-200-keyboard", "Rename, 200% font, keyboard open", "after", rename_after, L, 2.0, rn_p + " At 200% the people list drops out (it scrolls into view once the IME is dismissed); the field, Save and Cancel stay above the IME.", rn_m, rn_path, "#6 font")
    add("04-rename-light-longname-keyboard", "Rename: long name, keyboard open", "after", rename_after, L, 1,
        "Long two-part name (24 characters) at 100%: the headline field wraps to two lines, the face stays, the list and Save/Cancel remain above the IME.", rn_m, rn_path, "#6 long name", long=True)
    add("04-rename-light-200-longname-keyboard", "Rename: long name, 200% font, keyboard open", "after", rename_after, L, 2.0,
        "Worst case: 24-character name at 200%. The field switches from the 32 sp headline style to the 22 sp input style (44 sp rendered) so the 11-character token 'Berg-Jansen' still fits; it wraps to three lines; the field, Cancel and Save all stay above the IME (the people list is dropped at this size and scrolls into view after dismissing the IME).", rn_m, rn_path, "#6 long name + font", long=True)
    add("04-rename-light-conflict", "Rename: name already used", "after", rename_after, L, 1,
        "Typing a name that already belongs to someone shows both results (PersonPageScreen.kt:518 conflict): merge or keep two people, or cancel. Never auto-merge. Buttons are stacked, one lapis action.",
        ["1 Merge with Sanne.", "2 Rename and keep both.", "3 Cancel."], rn_path, "#6 conflict", conflict=True)

    rf_b = "ModalBottomSheet ReferencePhotosSheet.kt:85-139 'Photos used for <name>', Close, per-photo remove, 'Add photos', 'Forget photos for <name>'."
    rf_p = ("Focused task page 'Photos used' inside Swap person: reference photos in a real-photo grid with per-photo remove (48 dp target), "
            "'Add photos' as the one lapis action, 'Forget photos for Mila' as a text action that opens the shared confirm ('Forget? Your saved photos stay.').")
    rf_m = ["1 Add photos (existing 3-12 limit).", "2 Forget photos: opens the shared confirm.", "3 Remove this photo (existing)."]
    rf_path = "Origin: Swap studio > More > Photos used. Back returns to the studio with the same candidate and scroll. Forget confirms (shared confirm, existing copy)."
    add("05-reference-photos", "Photos used for Mila", "before", refs_before, QF, 1, rf_b, [], rf_path, "context")
    add("05-reference-photos-light", "Photos used", "after", refs_after, L, 1, rf_p, rf_m, rf_path, "#1 #3 #8")
    add("05-reference-photos-dark", "Photos used", "after", refs_after, D, 1, rf_p, rf_m, rf_path, "#8 dark")
    add("05-reference-photos-light-200", "Photos used, 200% font", "after", refs_after, L, 2.0, rf_p, rf_m, rf_path, "#6 font")
    add("05-reference-photos-light-choose-cap", "Choose photos: 12 of 12", "after", refs_after, L, 1,
        "Choosing at the maximum: 12 held spheres, the rest dimmed, the existing sentence explains the cap, order line (#1797 anchored, 'Sort: Newest first') stays, Next stays pinned.",
        ["1 Next.", "3 Order line (SORT-UI #1797).", "4 Candidate tile."], rf_path, "#6 limit", mode="cap")
    return P


def notes(p):
    th = LIGHT
    x0, y = 1080 + 60, 120
    kind = p["kind"]
    parts = [f'<text x="{x0}" y="{y}" font-family="Funnel Sans" font-size="30" font-weight="600" fill="{th["ink2"]}">ONE-14A · #1898</text>',
             f'<text x="{x0}" y="{y+70}" font-family="Funnel Display" font-size="50" font-weight="700" fill="{th["ink"]}">{esc(p["title"])}</text>']
    label = "BEFORE · current behaviour, redrawn" if kind == "before" else f'AFTER · proposal · {p["th"]["name"]} · {int(p["fs"]*100)}% font' + (" · keyboard open" if p["kw"].get("kb") or "keyboard" in p["key"] else "")
    parts.append(f'<text x="{x0}" y="{y+120}" font-family="Funnel Sans" font-size="28" font-weight="700" fill="{MAGENTA}">{esc(label)}</text>')
    yy = y + 170

    def block(s, size, lh, fill, gap):
        nonlocal yy
        ls = wrap(s, size, 840)
        for k, ln in enumerate(ls):
            parts.append(f'<text x="{x0}" y="{yy+size+k*lh}" font-family="Funnel Sans" font-size="{size}" fill="{fill}">{esc(ln)}</text>')
        yy += len(ls) * lh + gap

    block(p["text"], 27, 38, th["ink"], 26)
    block("Path: " + p["path"], 24, 34, th["ink2"], 26)
    if kind == "after" and p["marks"]:
        parts.append(f'<text x="{x0}" y="{yy+26}" font-family="Funnel Sans" font-size="26" font-weight="600" fill="{th["ink2"]}">Marked targets (48 dp minimum)</text>')
        yy += 40
        for mk in p["marks"]:
            block(mk, 25, 34, th["ink"], 8)
    block("Preflight rubric: " + p["rubric"], 24, 34, th["ink2"], 10)
    foot = ("Redrawn from source strings; not an emulator capture. Face set: one Lorem Picsum portrait (id 1027, Unsplash licence) re-cropped to stand in for one person."
            if kind == "before" else "Design proposal, not implemented, not an emulator capture. One stock portrait (Lorem Picsum 1027) re-cropped stands in for one face group; names and counts are stand-ins; copy that is not an existing string is marked in the issue comment.")
    ls = wrap(foot, 22, 840)
    for k, ln in enumerate(ls):
        parts.append(f'<text x="{x0}" y="{2340-150+k*30}" font-family="Funnel Sans" font-size="22" fill="{th["ink2"]}">{esc(ln)}</text>')
    return "".join(parts)


def sheet(p, idx):
    c = Ctx(p["th"], p["fs"])
    kw = dict(p["kw"])
    if kw.pop("kb", False):
        p["fn"](c, kb=True, **kw)
    else:
        p["fn"](c, **kw)
    c.insets()
    cid = c.uid("phone")
    body = "".join(c.o)
    marks = c.m.svg() if p["kind"] == "after" else ""
    svg = (f'<svg xmlns="http://www.w3.org/2000/svg" width="{SHEET_W}" height="2340" viewBox="0 0 {SHEET_W} 2340">'
           f'<rect width="{SHEET_W}" height="2340" fill="#FAFAFC"/>'
           f'<clipPath id="{cid}"><rect width="{W}" height="{H}"/></clipPath>'
           f'<g transform="scale({SCALE})"><g clip-path="url(#{cid})">{body}{marks}</g></g>'
           f'<line x1="1080" y1="0" x2="1080" y2="2340" stroke="#D0D3E0" stroke-width="2"/>{notes(p)}</svg>')
    fn = f'{p["key"]}-{p["kind"]}.svg' if p["kind"] == "before" else f'{p["key"]}.svg'
    with open(os.path.join(OUT, fn), "w") as f:
        f.write(svg)


if __name__ == "__main__":
    ps = spec()
    for i, p in enumerate(ps):
        sheet(p, i)
    print("ok", len(ps))
