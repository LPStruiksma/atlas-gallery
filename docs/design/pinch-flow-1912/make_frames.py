"""PINCH-FLOW-1 (#1912) design frames: two-layer crossfade over all six Atlas stops.

Synthetic library (stock photos, Unsplash licence via picsum), S24+ 1080x2340, 3 px/dp.
Each sheet: one stop pair, four phones at pinch progress 0, 0.4, 0.6, 1.0 with the
anchor photo ringed and the finger centre marked, plus a notes strip.
"""
import glob, math, os, sys, datetime as dt
from PIL import Image, ImageDraw, ImageFont

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "out"); os.makedirs(OUT, exist_ok=True)
DP = 3; W, H = 1080, 2340
TOP, BOTTOM = 96 * DP, 84 * DP       # page header and bottom bar heights
GAP = 2 * DP; DAYGAP = 2 * DP; PAD = 2 * DP
BG = (0, 0, 0); FG = (236, 236, 240); LAPIS = (52, 86, 214); SURF = (22, 26, 44)
FONT = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
FB = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
def font(px, bold=False): return ImageFont.truetype(FB if bold else FONT, px)

photos = [Image.open(p).convert("RGB") for p in sorted(glob.glob(os.path.join(HERE, "photos", "*.jpg")))]
N = 2400
start = dt.date(2026, 8, 20)
media = []  # (photo index, aspect, date)
d, i = start, 0
while i < N:
    n = 2 + (hash((d.toordinal(), 7)) % 9)
    for _ in range(n):
        if i >= N: break
        p = i % len(photos); media.append((p, photos[p].width / photos[p].height, d)); i += 1
    d -= dt.timedelta(days=1 + hash(d.toordinal()) % 4)

def justified(items, width, target):
    rows, row, x = [], [], 0.0
    for idx in items:
        row.append(idx); ar = media[idx][1]
        tot = sum(media[j][1] for j in row)
        h = (width - GAP * (len(row) - 1)) / tot
        if h <= target:
            rows.append((list(row), h)); row = []
    if row: rows.append((row, min(target, (width - GAP * (len(row) - 1)) / sum(media[j][1] for j in row))))
    return rows

def groups(kind):
    key = {"day": lambda m: m[2], "month": lambda m: (m[2].year, m[2].month), "year": lambda m: m[2].year}[kind]
    out, cur, k0 = [], [], None
    for idx, m in enumerate(media):
        k = key(m)
        if cur and k != k0: out.append((k0, cur)); cur = []
        cur.append(idx); k0 = k
    out.append((k0, cur)); return out

def label(kind, k):
    if kind == "day": return k.strftime("%A %-d %B")
    if kind == "month": return dt.date(k[0], k[1], 1).strftime("%B %Y")
    return str(k)

LEVELS = ["1-up", "~3 rows", "~4 rows", "7", "12 month", "28 year"]
_cache = {}
def layout(level):
    """rects[i] = (x, y, w, h, keepShape) in content px; headers = [(y, h, text)]."""
    if level in _cache: return _cache[level]
    rects, heads, y = {}, [], 0.0
    width = W - 2 * PAD
    if level <= 2:
        hh = (44 if level else 52) * DP
        for k, items in groups("day"):
            heads.append((y, hh, label("day", k))); y += hh
            if level == 0:
                for idx in items:
                    ar = media[idx][1]; h = min(width / ar, 520 * DP); w = h * ar
                    rects[idx] = (PAD + (width - w) / 2, y, w, h, True); y += h + 8 * DP
            else:
                for row, h in justified(items, width, (118 if level == 1 else 86) * DP):
                    x = PAD
                    for idx in row:
                        w = media[idx][1] * h; rects[idx] = (x, y, w, h, True); x += w + GAP
                    y += h + DAYGAP
            y += 6 * DP
    else:
        cols, kind, hh = {3: (7, "day", 40), 4: (12, "month", 40), 5: (28, "year", 48)}[level][0], \
            {3: "day", 4: "month", 5: "year"}[level], {3: 40, 4: 40, 5: 48}[level] * DP
        side = (width - GAP * (cols - 1)) / cols
        if level == 5: side = (width - 1 * DP * (cols - 1)) / cols
        g = GAP if level < 5 else 1 * DP
        for k, items in groups(kind):
            heads.append((y, hh, label(kind, k))); y += hh
            for n, idx in enumerate(items):
                r, c = divmod(n, cols)
                rects[idx] = (PAD + c * (side + g), y + r * (side + g), side, side, False)
            y += math.ceil(len(items) / cols) * (side + g) + 8 * DP
    _cache[level] = (rects, heads); return rects, heads

def draw_layer(level, anchor, focus, anchor_rect_now, alpha, canvas, head_alpha=None):
    """Draw [level] posed so its anchor rect lands on anchor_rect_now (FLOW-1 poseOnto)."""
    rects, heads = layout(level)
    ax, ay, aw, ah, _ = rects[anchor]
    s = anchor_rect_now[2] / aw
    ox = anchor_rect_now[0] - ax * s; oy = anchor_rect_now[1] - ay * s
    layer = Image.new("RGBA", (W, H), (0, 0, 0, 0)); dr = ImageDraw.Draw(layer)
    f = font(int(15 * DP * min(1.0, max(0.6, s))), True)
    for (hy, hh, text) in heads:
        y = oy + hy * s
        if TOP - 60 < y < H - BOTTOM: dr.text((ox + 10 * DP * s, y + hh * s * 0.3), text, fill=FG + (int(255 * (1 if head_alpha is None else head_alpha / max(alpha, 1e-3))),), font=f)
    for idx, (x, y, w, h, keep) in rects.items():
        X, Y, Wd, Hd = ox + x * s, oy + y * s, w * s, h * s
        if Y > H - BOTTOM or Y + Hd < TOP or X > W or X + Wd < 0 or Wd < 2: continue
        img = photos[media[idx][0]]
        if keep: tile = img.resize((max(1, int(Wd)), max(1, int(Hd))))
        else:
            sq = min(img.width, img.height)
            tile = img.crop(((img.width - sq) // 2, (img.height - sq) // 2, (img.width + sq) // 2, (img.height + sq) // 2)).resize((max(1, int(Wd)), max(1, int(Hd))))
        layer.paste(tile, (int(X), int(Y)))
    a = layer.split()[3].point(lambda v: int(v * alpha))
    layer.putalpha(a); canvas.alpha_composite(layer)

def ease(t): return 0.5 - 0.5 * math.cos(math.pi * t)

def rest_rect(level, anchor, focus, frac=(0.5, 0.5)):
    # at rest columns are fixed: x is the level's own; y keeps the photo under the fingers
    x, y, w, h, _ = layout(level)[0][anchor]
    return (x, focus[1] - frac[1] * h, w, h)

def phone(lo, hi, t, anchor, focus, caption):
    c = Image.new("RGBA", (W, H), BG + (255,))
    r0, r1 = rest_rect(lo, anchor, focus), rest_rect(hi, anchor, focus)
    # anchor size moves geometrically between the two rest sizes, centred on the fingers
    k = r0[2] * (r1[2] / r0[2]) ** t; kh = r0[3] * (r1[3] / r0[3]) ** t
    cx = (r0[0] + r0[2] / 2) * (1 - t) + (r1[0] + r1[2] / 2) * t
    now = (cx - 0.5 * k, focus[1] - 0.5 * kh, k, kh)
    e = ease(t)
    order = [(lo, 1 - e), (hi, e)] if e >= 0.5 else [(hi, e), (lo, 1 - e)]
    for lv, a in order:
        # leaving layer's headers fade over the first half of the step (calmer than double headers)
        ha = min(a, max(0.0, 1 - 2 * e)) if lv == lo else min(a, max(0.0, 2 * e - 1))
        if a > 0.01: draw_layer(lv, anchor, focus, now, a, c, head_alpha=ha)
    dr = ImageDraw.Draw(c)
    dr.rounded_rectangle([now[0] - 6, now[1] - 6, now[0] + now[2] + 6, now[1] + now[3] + 6], 10, outline=LAPIS + (255,), width=6)
    for dx in (-1, 1):  # fingers stay where they are; only the ring travels
        fx = focus[0] + dx * 110
        dr.ellipse([fx - 30, focus[1] - 30, fx + 30, focus[1] + 30], outline=(255, 255, 255, 200), width=5)
    dr.rectangle([0, 0, W, TOP], fill=BG + (255,))
    dr.text((14 * DP, 40 * DP), "Pictures", fill=FG + (255,), font=font(26 * DP, True))
    dr.rectangle([0, H - BOTTOM, W, H], fill=BG + (255,))
    dr.rounded_rectangle([60 * DP, H - BOTTOM + 14 * DP, 300 * DP, H - 18 * DP], 26 * DP, fill=SURF + (255,))
    dr.text((105 * DP, H - BOTTOM + 28 * DP), "Pictures      Collections", fill=FG + (255,), font=font(14 * DP))
    return c.convert("RGB"), caption

def sheet(lo, hi, anchor, name, note, ts=(0, 0.4, 0.6, 1.0)):
    x, y, w, h, _ = layout(lo)[0][anchor]
    focus = (x + w / 2, TOP + (H - TOP - BOTTOM) * 0.45)  # pinch starts on the anchor photo
    phones = [phone(lo, hi, t, anchor, focus, f"{LEVELS[lo]} → {LEVELS[hi]}  ·  {int(t*100)} %") for t in ts]
    sc = 0.36; pw, ph = int(W * sc), int(H * sc); m = 30
    sh = Image.new("RGB", (m + len(phones) * (pw + m), ph + 260), (245, 245, 247)); dr = ImageDraw.Draw(sh)
    dr.text((m, 14), f"PINCH-FLOW-1 #1912 · {LEVELS[lo]} ↔ {LEVELS[hi]}", fill=(10, 10, 20), font=font(34, True))
    for n, (p, cap) in enumerate(phones):
        x = m + n * (pw + m); sh.paste(p.resize((pw, ph)), (x, 66))
        dr.text((x, 66 + ph + 10), cap, fill=(30, 30, 40), font=font(22, True))
    y = 66 + ph + 50
    note = [p for l in note for p in ([l[:l.index('. Leaving')+1], l[l.index('. Leaving')+2:]] if '. Leaving' in l else [l])]
    for line in note: dr.text((m, y), line, fill=(40, 40, 50), font=font(20)); y += 28
    sh.save(os.path.join(OUT, name + ".png"))

ANCHOR = 1100
common = "Ring = the pinched photo (same photo in both layers). Circles = fingers, held still. Vertical: photo stays in the fingers' row; horizontal: it glides to its column. Leaving layer fades out, entering fades in (sine), both posed on the anchor."
sheet(0, 1, ANCHOR, "a-1up-to-3", [common, "Real shapes on both sides: no crop. Day headers ride with their layer; page header and bottom bar stay still."])
sheet(1, 2, ANCHOR, "b-3-to-4", [common, "Day rows re-justify: same day, more photos per row. No re-plan cut, no black border."])
sheet(2, 3, ANCHOR, "c-4-to-7", [common, "Real-shape rows → 7 squares: leaving keeps shapes, entering is square-cropped. No per-tile shape morph in this unit."])
sheet(3, 4, ANCHOR, "d-7-to-12", [common, "Day headers → month headers. This is where today's route cuts through 'Arranging original proportions…' (removed)."])
sheet(4, 5, ANCHOR, "e-12-to-28", [common, "Month → year (already crossfades on main, FLOW-1). Tiles must show photos (PINCH-FLOW-2 #1913)."])
# edge-column anchor at 12 month (pre-merge proof case asked by preflight)
_r = layout(4)[0]; EDGE = next(i for i in range(900, N) if _r[i][0] < PAD + 1)
sheet(4, 5, EDGE, "g-12-to-28-edge", [common, "Anchor starts in the left edge column at 12: it glides to its column at 28, never off screen, no jump."])
sheet(1, 2, ANCHOR, "f-revert-15", [common, "Release at 15 %: below the 0.2 rule, settles back to ~3 rows in ≤350 ms on the same photo."], ts=(0, 0.15, 0.08, 0))
print("ok", sorted(os.listdir(OUT)))
