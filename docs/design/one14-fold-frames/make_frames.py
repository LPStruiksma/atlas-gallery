#!/usr/bin/env python3
"""ONE-14 (#1800) fold comparison frames: five before/after pairs = ten sheets.

Same pipeline as WORLD-START #1777 (docs/design/world-start-1777): the phone is
drawn in dp (360 x 780) inside scale(3) -> 1080 x 2340 px, notes column to the right,
magenta marks = annotation only, hatched bands = system insets.
BEFORE frames are redrawn from the current source strings and shapes named in
FOLD_INVENTORY.md; they are NOT emulator captures. AFTER frames are proposals.
Photos: licence-clean Lorem Picsum / Unsplash stock in ./photos (ids in README).

Run: python3 make_frames.py OUTDIR   then   node render.js OUTDIR FONTDIR
"""
import html, os, sys

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = sys.argv[1] if len(sys.argv) > 1 else os.path.join(HERE, "frames")
os.makedirs(OUT, exist_ok=True)
PHOTO_HREF = os.path.relpath(os.path.join(HERE, "photos"), OUT)

W, H, SCALE = 360, 780, 3
STATUS, NAV = 36, 24
SHEET_W = 1080 + 60 + 880
MAGENTA = "#E0218A"

# Editorial (direction C) tokens, light, from docs/design/EDITORIAL.md
PAPER, RULE, INK, INK2 = "#FBFBF8", "#E3E4EC", "#0E1030", "#5A5F7A"
BRAND, MIST = "#2639C9", "#F2F3F8"
# Quiet Frame (current app) ground for BEFORE underlays
QF_GROUND = "#FFFFFF"
M3_SURFACE = "#F3F4FA"      # Material 3 dialog / sheet container as the app draws it


def esc(s):
    return html.escape(s, quote=True)


def text(x, y, s, size, fill=INK, weight=400, family="Funnel Sans", anchor="start"):
    return (f'<text x="{x:.2f}" y="{y:.2f}" font-family="{family}, sans-serif" font-size="{size:.2f}" '
            f'font-weight="{weight}" fill="{fill}" text-anchor="{anchor}">{esc(s)}</text>')


def tw(s, size, family="Funnel Sans", weight=400):
    k = 0.52 if family == "Funnel Sans" else 0.52
    return len(s) * size * (k + (0.06 if (weight >= 600 and family != "Funnel Sans") else 0.03 if weight >= 600 else 0))


def wrap(s, size, maxw, family="Funnel Sans", weight=400):
    lines, cur = [], ""
    for w_ in s.split(" "):
        t = (cur + " " + w_).strip()
        if tw(t, size, family, weight) <= maxw or not cur:
            cur = t
        else:
            lines.append(cur)
            cur = w_
    return lines + ([cur] if cur else [])


def para(x, y, s, size, maxw, line, fill=INK, weight=400, family="Funnel Sans"):
    """Left-aligned wrapped paragraph; returns (svg, height)."""
    ls = wrap(s, size, maxw, family, weight)
    return "".join(text(x, y + line * (k + 0.78), ln, size, fill, weight, family) for k, ln in enumerate(ls)), line * len(ls)


_n = [0]


def uid(p):
    _n[0] += 1
    return f"{p}{_n[0]}"


def photo(pid, x, y, w, h, r=0, dx="xMidYMid"):
    img = (f'<image href="{PHOTO_HREF}/picsum-{pid}.jpg" x="{x:.2f}" y="{y:.2f}" width="{w:.2f}" '
           f'height="{h:.2f}" preserveAspectRatio="{dx} slice"/>')
    cid = uid("c")
    return (f'<clipPath id="{cid}"><rect x="{x:.2f}" y="{y:.2f}" width="{w:.2f}" height="{h:.2f}" rx="{r}"/></clipPath>'
            f'<g clip-path="url(#{cid})">{img}</g>')


def rect(x, y, w, h, fill, r=0, stroke=None, sw=1, extra=""):
    st = f' stroke="{stroke}" stroke-width="{sw}"' if stroke else ""
    return f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{r}" fill="{fill}"{st} {extra}/>'


def hline(x1, x2, y, fill=RULE):
    return f'<rect x="{x1}" y="{y}" width="{x2-x1}" height="1" fill="{fill}"/>'


def back_arrow(x, y, color=INK):
    return (f'<path d="M{x+14} {y-8} L{x+2} {y} L{x+14} {y+8} M{x+2} {y} L{x+22} {y}" fill="none" '
            f'stroke="{color}" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>')


def chevron(x, y, color=INK2):
    return f'<path d="M{x} {y-5} L{x+5} {y} L{x} {y+5}" fill="none" stroke="{color}" stroke-width="1.6" stroke-linecap="round"/>'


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
            o.append(text(x, y + 3.6, str(n), 10, "#FFFFFF", 700, anchor="middle"))
        return "".join(o)


def statusbar(ink):
    x = W - 22
    return (text(22, 24, "9:41", 14, ink, 600)
            + f'<rect x="{x-22}" y="13" width="20" height="10" rx="2.5" fill="none" stroke="{ink}" stroke-width="1.2"/>'
            + f'<rect x="{x-20}" y="15" width="13" height="6" rx="1.2" fill="{ink}"/>'
            + f'<path d="M{x-44} 23 L{x-30} 23 L{x-30} 11 Z" fill="{ink}"/>')


def insets():
    pid = uid("h")
    return (f'<defs><pattern id="{pid}" width="6" height="6" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">'
            f'<rect width="2" height="6" fill="{MAGENTA}" opacity="0.35"/></pattern></defs>'
            f'<rect x="0" y="0" width="{W}" height="{STATUS}" fill="url(#{pid})"/>'
            f'<rect x="0" y="{H-NAV}" width="{W}" height="{NAV}" fill="url(#{pid})"/>')


def pill_button(x, y, w, h, label, fill=BRAND, ink="#FFFFFF", r=None, weight=600, size=15):
    return rect(x, y, w, h, fill, h / 2 if r is None else r) + text(x + w / 2, y + h / 2 + size * 0.35, label, size, ink, weight, anchor="middle")


def scrim():
    return f'<rect x="0" y="0" width="{W}" height="{H}" fill="#000000" opacity="0.32"/>'


def headline(y, title, size=52, line=54, sub=None):
    """Editorial headline block; returns (svg, y_after_rule)."""
    out = text(20, y + size * 0.82, title, size, INK, 700, "Funnel Display")
    if sub:
        out += text(20 + tw(title, size, "Funnel Display", 700) + 12, y + size * 0.82, sub, 22, INK2, 500, "Funnel Display")
    return out, y + line + 8


# ================================================================ 01 people: See all faces
FACES = [("1027", "xMidYMid"), ("64", "xMidYMid"), ("823", "xMidYMid")]


def f1_before(m):
    o = [rect(0, 0, W, H, QF_GROUND), statusbar(INK), back_arrow(16, 56)]
    o.append(text(20, 112, "Unknown group", 38, BRAND, 700, "Funnel Display"))
    o.append(photo("1027", 20, 128, 320, 240, 8))
    o.append(text(20, 392, "3 photos · not named yet", 14, INK2))
    o.append(text(20, 436, "See all faces", 15, BRAND, 600))
    o.append(pill_button(20, 460, 320, 48, "Add to a person"))
    o.append(scrim())
    dx, dy, dw, dh = 28, 170, 304, 420
    o.append(rect(dx, dy, dw, dh, M3_SURFACE, 28))
    o.append(text(dx + 24, dy + 46, "All faces in this group", 22, INK))
    for k, (pid, al) in enumerate(FACES):
        cx, cy = dx + 24 + (k % 2) * 128, dy + 70 + (k // 2) * 148
        o.append(photo(pid, cx, cy, 120, 120, 8))
        o.append(text(cx, cy + 138, f"Face {k+1} of 3", 13, INK2))
    o.append(text(dx + dw - 24, dy + dh - 24, "Done", 15, BRAND, 600, anchor="end"))
    m.target(dx + dw - 76, dy + dh - 48, 64, 48, 1)
    return "".join(o)


def f1_after(m):
    o = [rect(0, 0, W, H, PAPER), statusbar(INK), back_arrow(16, 56)]
    h, y = headline(92, "Faces", 52, 54, "3 in this group")
    o.append(h)
    o.append(hline(20, 340, y))
    for k, (pid, al) in enumerate(FACES):
        cx, cy = 20 + (k % 2) * 170, y + 20 + (k // 2) * 196
        o.append(photo(pid, cx, cy, 150, 150, 4))
        o.append(text(cx, cy + 170, f"Face {k+1} of 3", 13, INK2))
    o.append(pill_button(20, H - NAV - 16 - 56, 320, 56, "Add to a person"))
    m.target(0, 40, 56, 48, 1)
    m.target(20, H - NAV - 72, 320, 56, 2)
    return "".join(o)


# ================================================================ 02 visual search index
def f2_before(m):
    o = [rect(0, 0, W, H, QF_GROUND), statusbar(INK), back_arrow(16, 56)]
    o.append(text(20, 112, "Settings", 38, BRAND, 700, "Funnel Display"))
    rows = [("People names", ""), ("People numbers", ""), ("Visual search index", "8,412 of 21,930 photos done"),
            ("Copy diagnostics", ""), ("Crash report", "")]
    y = 140
    for t_, sub in rows:
        o.append(text(20, y + 28, t_, 16, INK, 500))
        if sub:
            o.append(text(20, y + 46, sub, 13, INK2))
        o.append(chevron(334, y + 30))
        o.append(hline(20, 340, y + 60, "#E6E8F0"))
        y += 64
    o.append(scrim())
    dx, dy, dw, dh = 24, 250, 312, 262
    o.append(rect(dx, dy, dw, dh, M3_SURFACE, 28))
    o.append(text(dx + 24, dy + 44, "Visual search index", 16, INK, 600))
    o.append(rect(dx + dw - 76, dy + 24, 52, 32, BRAND, 16) + f'<circle cx="{dx+dw-40}" cy="{dy+40}" r="12" fill="#FFFFFF"/>')
    p, hh = para(dx + 24, dy + 62, "Runs on this device, with face discovery, while charging. Nothing leaves your phone.", 14, dw - 48, 20, INK2)
    o.append(p)
    py = dy + 62 + hh + 10
    o.append(rect(dx + 24, py, dw - 48, 4, "#DADDEA", 2) + rect(dx + 24, py, (dw - 48) * 0.38, 4, BRAND, 2))
    cs, _ = para(dx + 24, py + 10, "8,412 of 21,930 photos done · 12 unreadable, skipped", 13, dw - 48, 18, INK2)
    o.append(cs)
    o.append(text(dx + 24, dy + dh - 28, "Delete visual index", 15, BRAND, 600))
    m.target(dx + 16, dy + dh - 56, 190, 48, 1)
    return "".join(o)


def f2_after(m):
    o = [rect(0, 0, W, H, PAPER), statusbar(INK), back_arrow(16, 56)]
    h, y = headline(92, "Help and diagnostics", 32, 36)
    o.append(h)
    o.append(hline(20, 340, y))
    y += 22
    o.append(text(20, y + 14, "Visual search index", 18, INK, 600, "Funnel Display"))
    o.append(rect(288, y - 4, 52, 32, BRAND, 16) + f'<circle cx="324" cy="{y+12}" r="12" fill="#FFFFFF"/>')
    m.target(284, y - 8, 60, 40, 1)
    p, hh = para(20, y + 28, "Runs on this device, with face discovery, while charging. Nothing leaves your phone.", 14, 262, 20, INK2)
    o.append(p)
    py = y + 28 + hh + 10
    o.append(rect(20, py, 320, 4, RULE, 2) + rect(20, py, 320 * 0.38, 4, BRAND, 2))
    o.append(text(20, py + 26, "8,412 of 21,930 photos done · 12 unreadable, skipped", 13, INK2))
    o.append(text(20, py + 64, "Delete visual index", 15, INK, 600))
    m.target(12, py + 40, 200, 48, 2)
    y = py + 100
    o.append(hline(20, 340, y))
    for t_ in ("People numbers", "Photo details", "Copy diagnostics", "Speed test", "Crash report"):
        o.append(text(20, y + 32, t_, 16, INK, 500))
        o.append(chevron(334, y + 28))
        y += 52
        o.append(hline(20, 340, y))
    return "".join(o)


# ================================================================ 03 AI Edit prompts
PROMPTS = ["Make the sky a deeper blue", "Warmer light, like late afternoon", "Remove the stray backpack strap"]
SUGG = ["Remove object", "Clean background", "Fix lighting", "Change sky", "Restore photo"]


def f3_before(m):
    o = [rect(0, 0, W, H, QF_GROUND), statusbar(INK), back_arrow(16, 56)]
    o.append(text(60, 62, "AI Edit", 20, INK, 600))
    o.append(photo("177", 0, 84, 360, 420, 0))
    o.append(rect(16, 524, 328, 52, MIST, 26) + text(36, 556, "Describe the change", 15, INK2))
    cx = 16
    for s in SUGG[:2]:
        w_ = tw(s, 13) + 28
        o.append(rect(cx, 592, w_, 36, MIST, 18, "#DADDEA", 1) + text(cx + 14, 615, s, 13, INK))
        cx += w_ + 8
    o.append(text(cx + 8, 615, "More", 13, BRAND, 600))
    o.append(scrim())
    dx, dy, dw = 28, 190, 304
    rows = 3
    dh = 24 + 36 + rows * 52 + 20 + 48 + 12
    o.append(rect(dx, dy, dw, dh, M3_SURFACE, 28))
    o.append(text(dx + 24, dy + 46, "Recent prompts", 22, INK))
    for k, pr in enumerate(PROMPTS):
        o.append(text(dx + 24, dy + 92 + k * 52, pr, 15, INK))
        o.append(hline(dx + 24, dx + dw - 24, dy + 104 + k * 52, "#DADDEA"))
    by = dy + dh - 36
    o.append(text(dx + 24, by, "Clear history", 15, BRAND, 600))
    o.append(text(dx + dw - 24, by, "Close", 15, BRAND, 600, anchor="end"))
    m.target(dx + 12, by - 30, 120, 48, 1)
    return "".join(o)


def f3_after(m):
    o = [rect(0, 0, W, H, PAPER), statusbar(INK), back_arrow(16, 56)]
    o.append(text(340, 62, "Clear history", 14, BRAND, 600, anchor="end"))
    m.target(228, 40, 120, 48, 1)
    h, y = headline(92, "Prompts", 52, 54, "3 recent")
    o.append(h)
    o.append(hline(20, 340, y))
    y += 24
    o.append(text(20, y + 10, "Suggestions", 18, INK, 600, "Funnel Display"))
    y += 28
    cx, cy = 20, y
    for s in SUGG:
        w_ = tw(s, 13) + 28
        if cx + w_ > 340:
            cx, cy = 20, cy + 44
        o.append(rect(cx, cy, w_, 36, "none", 18, RULE, 1.2) + text(cx + 14, cy + 23, s, 13, INK))
        cx += w_ + 8
    y = cy + 36 + 28
    o.append(hline(20, 340, y))
    y += 24
    o.append(text(20, y + 10, "Recent", 18, INK, 600, "Funnel Display"))
    y += 20
    for pr in PROMPTS:
        o.append(text(20, y + 36, pr, 16, INK, 500))
        o.append(chevron(334, y + 32))
        y += 56
        o.append(hline(20, 340, y))
    return "".join(o)


# ================================================================ 04 keep-or-delete resume
def f4_before(m):
    o = [rect(0, 0, W, H, QF_GROUND), statusbar(INK), back_arrow(16, 56)]
    o.append(text(60, 62, "Keep or delete", 20, INK, 600))
    o.append(photo("235", 16, 90, 328, 440, 8))
    o.append(pill_button(16, 560, 156, 52, "Delete", MIST, INK, weight=600))
    o.append(pill_button(188, 560, 156, 52, "Keep"))
    o.append(scrim())
    dx, dy, dw, dh = 32, 210, 296, 340
    o.append(rect(dx, dy, dw, dh, M3_SURFACE, 28))
    o.append(text(dx + 24, dy + 46, "Resume review?", 22, INK))
    p, hh = para(dx + 24, dy + 62, "Reviewed 212 of 640. Resume with the first photo you have not kept yet.", 14, dw - 48, 20, INK2)
    o.append(p)
    by = dy + 62 + hh + 20
    o.append(pill_button(dx + 24, by, dw - 48, 48, "Resume"))
    o.append(rect(dx + 24, by + 58, dw - 48, 48, "none", 24, "#C6CAE0", 1.2) + text(dx + dw / 2, by + 58 + 29, "Start again", 15, BRAND, 600, anchor="middle"))
    o.append(text(dx + dw / 2, by + 116 + 29, "Not now", 15, BRAND, 600, anchor="middle"))
    return "".join(o)


def f4_after(m):
    o = [rect(0, 0, W, H, PAPER), statusbar(INK), back_arrow(16, 56)]
    o.append(text(20, 128, "Keep or", 52, INK, 700, "Funnel Display"))
    o.append(text(20, 180, "delete", 52, INK, 700, "Funnel Display"))
    o.append(text(20 + tw("delete", 52, "Funnel Display", 700) + 12, 180, "640", 22, INK2, 500, "Funnel Display"))
    o.append(hline(20, 340, 198))
    o.append(photo("235", 20, 216, 320, 228, 4))
    o.append(rect(20, 464, 320, 3, RULE, 1.5) + rect(20, 464, 320 * 212 / 640, 3, BRAND, 1.5))
    o.append(text(20, 494, "212 of 640 reviewed", 14, INK2, 500))
    o.append(pill_button(20, 520, 320, 56, "Resume"))
    m.target(20, 520, 320, 56, 1)
    o.append(text(180, 621, "Start again", 15, INK, 600, anchor="middle"))
    m.target(100, 592, 160, 48, 2)
    o.append(text(180, 669, "Not now", 15, INK2, 600, anchor="middle"))
    m.target(100, 640, 160, 48, 3)
    return "".join(o)


# ================================================================ 05 people sort
PEOPLE = [("Nora", "2,140", "1027", ("164", "49", "287")), ("Iris", "880", "64", ("10", "244", "116")),
          ("Sam", "610", "1005", ("235", "28", "308")), ("Mila", "420", "823", ("177", "287", "49"))]


def f5_before(m):
    o = [rect(0, 0, W, H, QF_GROUND), statusbar(INK)]
    o.append(text(20, 100, "People", 38, BRAND, 700, "Funnel Display"))
    for k, (n, c, pid, _) in enumerate(PEOPLE):
        cx, cy = 16 + (k % 2) * 168, 126 + (k // 2) * 196
        o.append(photo(pid, cx, cy, 160, 160, 12))
        o.append(text(cx + 4, cy + 180, n, 15, INK, 600))
    o.append(scrim())
    sy = 280
    o.append(rect(0, sy, W, H - sy, M3_SURFACE, 28))
    o.append(rect(W / 2 - 16, sy + 10, 32, 4, "#B8BCD0", 2))
    o.append(text(24, sy + 52, "Sort people", 22, INK))
    labels = ["Media count, most first", "Media count, fewest first", "Name, A–Z", "Name, Z–A",
              "Most recent, newest first", "Most recent, oldest first", "First appearance, newest first"]
    for k, lb in enumerate(labels):
        y = sy + 72 + k * 48
        sel = k == 0
        o.append(f'<circle cx="36" cy="{y+24}" r="9" fill="none" stroke="{BRAND if sel else "#8A8FA8"}" stroke-width="2"/>')
        if sel:
            o.append(f'<circle cx="36" cy="{y+24}" r="4.5" fill="{BRAND}"/>')
        o.append(text(60, y + 29, lb, 15, INK))
    return "".join(o)


def f5_after(m):
    o = [rect(0, 0, W, H, PAPER), statusbar(INK)]
    h, y = headline(52, "People", 52, 54, "42")
    o.append(h)
    ly = y + 6
    o.append(text(20, ly + 22, "Media count", 14, INK, 600))
    kw = tw("Media count", 14, weight=600)
    o.append(f'<path d="M{20+kw+6} {ly+16} l4 4 l4 -4" fill="none" stroke="{INK}" stroke-width="1.6" stroke-linecap="round"/>')
    o.append(text(20 + kw + 22, ly + 22, "· Most first ↓", 14, INK2, 500))
    m.target(12, ly, kw + 20, 48, 1)
    m.target(20 + kw + 18, ly, 120, 48, 2)
    ry = ly + 52
    o.append(hline(20, 340, ry))
    for k, (n, c, pid, strip) in enumerate(PEOPLE):
        y0 = ry + 16 + k * 132
        o.append(text(20, y0 + 20, n, 18, INK, 600, "Funnel Display"))
        o.append(text(340, y0 + 20, f"{c} photos", 13, INK2, anchor="end"))
        for j, sp in enumerate(strip):
            o.append(photo(sp, 20 + j * 108, y0 + 32, 104, 70, 4))
        o.append(hline(20, 340, y0 + 118))
    # anchored dropdown (open state), paper card, current key marked by weight and a lapis dot
    dx, dy, dw = 16, ly + 40, 188
    keys = ["Media count", "Name", "Most recent", "First appearance", "Random"]
    o.append(f'<rect x="{dx}" y="{dy+2}" width="{dw}" height="{len(keys)*48+16}" rx="8" fill="#000" opacity="0.10"/>')
    o.append(rect(dx, dy, dw, len(keys) * 48 + 16, "#FFFFFF", 8, RULE, 1))
    for k, key in enumerate(keys):
        yy = dy + 8 + k * 48
        if k == 0:
            o.append(f'<circle cx="{dx+16}" cy="{yy+24}" r="3.5" fill="{BRAND}"/>')
        o.append(text(dx + 30, yy + 29, key, 15, INK, 600 if k == 0 else 400))
    m.target(dx, dy + 8, dw, 48, 3)
    return "".join(o)


# ================================================================ sheets
FRAMES = [
    ("01-people-all-faces", "People: See all faces",
     f1_before, f1_after,
     "AlertDialog, UnknownFacesReviewScreen.kt:384 (inventory row 'Unknown group → See all faces'). Browsing members is content, not a question.",
     "Task page 'Faces' with a back arrow, editorial headline, rule and a real-shape grid. The group's 'Add to a person' action stays pinned (brief ONE-14A).",
     ["1 Back arrow restores the group page exactly.", "2 'Add to a person' keeps its place and preview comparison."]),
    ("02-visual-search-index", "Settings: Visual search index",
     f2_before, f2_after,
     "Dialog, MainActivity.kt:4990 (the panel is a card dialog; the inventory table row calls it full-screen, corrected in this PR).",
     "A section of Settings → Help and diagnostics: same switch, progress, counts and Delete (brief ONE-4 / fold D). No control dropped.",
     ["1 Switch keeps the 48 dp target.", "2 Delete visual index keeps its action; Android has no system consent for it, so ONE-2 confirm applies."]),
    ("03-ai-edit-prompts", "AI Edit: Recent prompts",
     f3_before, f3_after,
     "AlertDialog, AiEditScreen.kt:612 (Recent prompts; History :569 and Suggestions :593 are sibling dialogs).",
     "One secondary page: Suggestions and Recent together, Clear history in the top row (brief ONE-14B). Clear still opens the shared confirm.",
     ["1 Clear history is unchanged and still confirms.", "Suggestion text is the real AiEditSuggestions list; recent prompts are invented stand-ins."]),
    ("04-keep-or-delete-resume", "Keep or delete: Resume",
     f4_before, f4_after,
     "Dialog, DeclutterScreen.kt:121 (resume/start again/not now over the review).",
     "The choices become the review landing: count, progress, next photo, one primary Resume (brief ONE-14C). All three routes stay.",
     ["1 Resume = first photo not yet kept.", "2 Start again still confirms (:211).", "3 Not now leaves."]),
    ("05-people-sort", "People: sort",
     f5_before, f5_after,
     "ModalBottomSheet, PeopleHomeScreen.kt:297 (PeopleSortSheet, radio list of 10 key/direction pairs).",
     "Order line under the headline with an anchored dropdown (SORT-UI #1797). Key part opens the menu, direction part flips it. Dropdown shown open.",
     ["1 Key: Media count, Name, Most recent, First appearance, Random.", "2 Direction flips Most first / Fewest first.", "3 Dropdown rows are 48 dp."]),
]


def notes(num, title, kind, source, summary, marks):
    x0, y = 1080 + 60, 120
    o = [text(x0, y, f"ONE-14 · fold {num}", 30, INK2, 600),
         text(x0, y + 70, title, 54, INK, 700, "Funnel Display"),
         text(x0, y + 120, ("BEFORE · current behaviour, redrawn" if kind == "before" else "AFTER · proposal, Atlas Editorial"), 30, MAGENTA, 700)]
    y += 190
    for label, body in (("Source" if kind == "before" else "Proposal", source if kind == "before" else summary),):
        s, hh = para(x0, y, body, 28, 840, 40, INK)
        o.append(s)
        y += hh + 40
    if kind == "after":
        o.append(text(x0, y, "Marked targets (48 dp minimum)", 30, INK2, 600))
        y += 20
    for mk in (marks if kind == "after" else []):
        s, hh = para(x0, y, mk, 26, 840, 36, INK)
        o.append(s)
        y += hh + 14
    foot = ("Redrawn from source strings; not an emulator capture. Photos: Lorem Picsum (Unsplash licence)."
            if kind == "before" else "Design proposal, not implemented. Photos: Lorem Picsum (Unsplash licence); names and counts are stand-ins.")
    s, _ = para(x0, 2340 - 190, foot, 24, 840, 34, INK2)
    o.append(s)
    return "".join(o)


def sheet(key, title, before, after, src, summ, marks, kind):
    m = Marks()
    body = (before if kind == "before" else after)(m)
    cid = uid("phone")
    svg = (f'<svg xmlns="http://www.w3.org/2000/svg" width="{SHEET_W}" height="2340" viewBox="0 0 {SHEET_W} 2340">'
           f'<rect width="{SHEET_W}" height="2340" fill="#FAFAFC"/>'
           f'<clipPath id="{cid}"><rect width="{W}" height="{H}"/></clipPath>'
           f'<g transform="scale({SCALE})"><g clip-path="url(#{cid})">{body}{insets()}{m.svg() if kind == "after" else ""}</g></g>'
           f'<line x1="1080" y1="0" x2="1080" y2="2340" stroke="#D0D3E0" stroke-width="2"/>'
           f'{notes(key[:2], title, kind, src, summ, marks)}</svg>')
    fn = f"{key}-{kind}.svg"
    with open(os.path.join(OUT, fn), "w") as f:
        f.write(svg)


if __name__ == "__main__":
    for fr in FRAMES:
        for kind in ("before", "after"):
            sheet(*fr, kind)
    print("ok", len(FRAMES) * 2)
