#!/usr/bin/env python3
"""Render the FAV-1 preflight correction frames (atlas-gallery #1324, for #1189).

    python3 tools/design/fav1_preflight_revision.py            # write frames, manifest.json
    python3 tools/design/fav1_preflight_revision.py --check    # render in memory, run every invariant,
                                                               # compare with the committed files

The independent design Review of the FAV-1 sheet (#1189 comment 7275458661) found concrete
defects in a few frames. This helper redraws only those frames, as individual 1080 x 2340 PNGs,
and leaves the original sheet, its generator ``fav1_preflight.py`` and the split evidence in
``fav1-1189-panels/`` untouched. It imports the original generator and reuses its helpers and
synthetic data; it never edits them.

Corrections:

1. A1/F2 (and A4, same grid): the virtual Favourites entry is a full-width pinned card with the
   existing heart affordance and its own accessibility name ("Favourites collection"); a physical
   folder also named Favourites stays an ordinary album card. Names and counts wrap; nothing is
   cut with an ellipsis. At 200 % the grid becomes one full-width row per album.
2. Detail counts (B2, H2, B3, B4, B5, C6, F1) say "328 photos and 14 videos" and wrap; no
   middle-dot count. E2 drops the redundant "Your photos are not changed".
3. C1 becomes four frames: selected (white filled) and unselected (white outline) heart on the
   current #3448E0 viewer slab, in light and dark app theme, each with the contrast measured
   from the rendered pixels. C2 keeps the consent dialog over the corrected heart.
4. H1/A2/E5 show the Settings gear inherited from the Collections host (#658/#1219) instead of
   More. FAV-1 does not build the header.

Everything drawn is synthetic (``Screen.photo`` gradients); nothing else is read.
"""

from __future__ import annotations

import argparse
import hashlib
import io
import json
import math
import sys
from pathlib import Path

from PIL import Image

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import fav1_preflight as G  # noqa: E402
import lapis_screens as L  # noqa: E402
from lapis_kit import (  # noqa: E402
    ANNO,
    DEVICE_H,
    DEVICE_W,
    NAV_DP,
    VIEWER_SLAB,
    FontSource,
    Fonts,
    Screen,
    find_fonts,
    px,
)

REPO = HERE.parent.parent
OUT = REPO / "docs/design/lapis/preflight/fav1-1189-revision"
ISSUE = G.ISSUE
REVIEW = ISSUE + "1189#issuecomment-7275458661"
PINNED_SHEET = "docs/design/lapis/preflight/fav1-1189.png"
PINNED_SHEET_SHA = "fbfabb49b56cb3e411cc0a1d55d905013bcea636cee21948ba57e362e5f5f3fc"
PANELS_DIR = "docs/design/lapis/preflight/fav1-1189-panels"

FAV = G.FAV
AND_COUNT = f"{G.MANY_PHOTOS} photos and {G.MANY_VIDEOS} videos"
VIRTUAL_NAME = "Favourites collection"  # TalkBack name of the virtual entry
PHYSICAL_NAME = "Favourites, album"  # TalkBack name of a physical folder named Favourites
WHITE = "#FFFFFF"
ERROR_TITLE = "Couldn't load your favourites"
DROPPED_COPY = "Your photos are not changed."
HEART_LABEL = {"on": "Remove from favourites, selected", "off": "Add to favourites, not selected"}

# Existing fictional folders, with plain "and" counts. Camera and Screenshots stay pinned first
# (AlbumCatalog.kt:285-290); the physical folder named Favourites is placed third in this synthetic
# library so it is on screen at 100 % and 200 %. Real order follows the existing album sort.
REV_CARDS = [
    ("Camera", "2.140 photos and 96 videos", 301),
    ("Screenshots", "412 photos", 302),
    (FAV, "6 photos", 304),  # physical folder literally named Favourites: an ordinary album
    ("Coastal weekend", "84 photos", 11),
    ("Dunes", "38 photos and 2 videos", 305),
    ("Family", "220 photos", 306),
    ("Bikes", "17 photos", 307),
    ("Garden", "64 photos", 308),
]

# Panels: (code, supersedes, title, caption)
PANELS = [
    ("H1r", "H1", "Collections · Favourites first · light · 100 %",
     "Favourites row unchanged; header shows the Settings gear inherited from the Collections host (#658/#1219)."),
    ("H2r", "H2", "Favourites page · dark · 200 %",
     "Count reads '328 photos and 14 videos' and wraps; title on its own line."),
    ("A1r", "A1", "Albums with pinned card (T) · light · 100 %",
     "Full-width virtual Favourites card with heart, named 'Favourites collection'; the folder named "
     "Favourites is an ordinary album card. Full names and counts, no ellipsis."),
    ("A2r", "A2", "Collections (F) · dark",
     "Final: Favourites first row; inherited Settings gear in the header."),
    ("A4r", "A4", "No favourites (T)",
     "Pinned card absent; same corrected album cards (plain 'and' counts, wrapping)."),
    ("B2r", "B2", "Many · light",
     "Header Back, Search, View, More; count '328 photos and 14 videos'."),
    ("B3r", "B3", "More menu", "Select first; count line as B2r."),
    ("B4r", "B4", "Many · light · 200 %", "Title on its own line; count wraps; icons keep 48 dp."),
    ("B5r", "B5", "View sheet", "Sort and grid size, as in any album; count line as B2r."),
    ("C1a", "C1", "Viewer heart · selected · light app theme",
     "White filled heart on the #3448E0 slab; 'Remove from favourites', selected."),
    ("C1b", "C1", "Viewer heart · not selected · light app theme",
     "White outline heart on the #3448E0 slab; 'Add to favourites', not selected."),
    ("C1c", "C1", "Viewer heart · selected · dark app theme",
     "White filled heart on the #3448E0 slab; 'Remove from favourites', selected."),
    ("C1d", "C1", "Viewer heart · not selected · dark app theme",
     "White outline heart on the #3448E0 slab; 'Add to favourites', not selected."),
    ("C2r", "C2", "Android consent",
     "Platform dialog over the corrected selected heart; nothing changes before Allow."),
    ("C6r", "C6", "Just unfavourited", "Item gone after success; offset kept; count '327 photos and 14 videos'."),
    ("E2r", "E2", "Error · dark", "One message and one 48 dp Try again; no reassurance line."),
    ("E5r", "E5", "Collections · dark · 200 %", "Row wraps; inherited Settings gear; nothing under the slab."),
    ("F1r", "F1", "TalkBack and targets",
     "Back, Search, View, More, heading with '328 photos and 14 videos', then tiles."),
    ("F2r", "F2", "Albums (T) · dark · 200 %",
     "One full-width row per album: virtual 'Favourites collection' and the folder named Favourites both read "
     "in full; rows stop above the slab."),
]
CODES = tuple(p[0] for p in PANELS)
SUPERSEDED = ("H1", "H2", "A1", "A2", "A4", "B2", "B3", "B4", "B5", "C1", "C2", "C6", "E2", "E5", "F1", "F2")
RETAINED = tuple(c for c in G.PANELS if c not in SUPERSEDED)


# ---------------------------------------------------------------------------
# Helpers
# ---------------------------------------------------------------------------
def _scr(theme="light", scale=1.0, variant="F", viewer=False) -> Screen:
    s = G._scr(theme, scale, variant, viewer)
    s.texts = []  # every corrected text: dict(key, text, lines, max_w, box, widths)
    s.gear = False
    s.heart = None
    s.error_lines = []
    return s


def _wrap_full(s: Screen, x, y, text, max_w, role, key, fill=None) -> int:
    """Word-wrap with no line limit and no ellipsis; log what was drawn so the invariants can
    prove the full text is there and every line fits its column."""
    f = s.font(role)
    lines, line = [], ""
    for w in text.split():
        trial = (line + " " + w).strip()
        if s.d.textlength(trial, font=f) <= max_w or not line:
            line = trial
        else:
            lines.append(line)
            line = w
    if line:
        lines.append(line)
    lh = s.line_h(role)
    for i, ln in enumerate(lines):
        s.d.text((x, y + i * lh), ln, font=f, fill=fill or s.t["ink"])
    widths = [s.d.textlength(ln, font=f) for ln in lines]
    y1 = y + len(lines) * lh
    s.texts.append({"key": key, "text": text, "lines": lines, "max_w": max_w, "widths": widths,
                    "box": (x, y, x + max(widths or [0]), y1)})
    return y1


def _gear(s: Screen, cx, cy, col) -> None:
    """Settings gear glyph: eight teeth, ring, hole."""
    for k in range(8):
        a = math.radians(k * 45)
        s.d.line([cx + px(6) * math.cos(a), cy + px(6) * math.sin(a), cx + px(10.5) * math.cos(a),
                  cy + px(10.5) * math.sin(a)], fill=col, width=px(3.6))
    r = px(7.5)
    s.d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=col)
    h = px(3.2)
    s.d.ellipse([cx - h, cy - h, cx + h, cy + h], fill=s.t["ground"])


# ---------------------------------------------------------------------------
# Collections with the inherited gear (variant F)
# ---------------------------------------------------------------------------
def _collections_header_gear(s: Screen) -> int:
    yt = s.top + px(12)
    f = s.font("title")
    avail = DEVICE_W - px(16) - px(60)
    lh = s.line_h("title")
    if s.d.textlength("Collections", font=f) > avail:
        size = f.size * avail / s.d.textlength("Collections", font=f)
        f = s.fonts.get("display", 700, size)
        lh = int(size * 44 / 38)
        s.note((px(8), yt - px(12)), "title fitted beside the gear")
    s.d.text((px(16), yt), "Collections", font=f, fill=s.t["brand_text"])
    cy = yt + lh // 2
    _gear(s, DEVICE_W - px(28), cy, s.t["ink"])
    G._icon_target(s, DEVICE_W - px(28), cy, "Settings")
    s.gear = True
    s.note((px(8), G._slab_top(s.theme, s.font_scale) - px(36)),
           "Settings gear inherited from the Collections host (#658/#1219); not FAV-1 scope")
    return yt + lh + px(8)


def collections_gear(theme="light", scale=1.0, focus=False) -> Screen:
    s = _scr(theme, scale, "F")
    G._variant_tag(s)
    y = _collections_header_gear(s)
    line2 = f"{AND_COUNT}, latest {G.LATEST}"
    y = G._fav_row(s, y, line2, G.FAV_STRIP, video_idx=G.FAV_VIDEO_IN_STRIP, focus=focus)
    s.texts.append({"key": "row:Favourites", "text": line2, "lines": [line2], "max_w": DEVICE_W,
                    "widths": [0], "box": (0, 0, 0, 0), "via": "lapis_screens.collection_row (max 2 lines)"})
    G._other_rows(s, y, focus=focus)
    G._chrome(s)
    return s


# ---------------------------------------------------------------------------
# Albums (variant T): pinned full-width virtual card, ordinary cards wrap
# ---------------------------------------------------------------------------
def _heart_badge(s: Screen, cx, cy) -> None:
    """The existing heart affordance, on a lapis disc with a white halo, on the cover corner."""
    r = px(15)
    s.d.ellipse([cx - r - px(2), cy - r - px(2), cx + r + px(2), cy + r + px(2)], fill=WHITE)
    s.d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=s.t["brand_fill"])
    G._heart(s, (cx, cy + px(1)), size_dp=8, col=WHITE, filled=True)


def _virtual_card(s: Screen, y: int) -> int:
    gutter = px(18)
    x0, x1 = gutter, DEVICE_W - gutter
    cover = px(96)
    pad = px(10)
    tx = x0 + pad + cover + px(14)
    tw = x1 - px(40) - tx  # room for the chevron
    name_h = len(_measure_lines(s, FAV, tw, "section")) * s.line_h("section")
    count_h = len(_measure_lines(s, AND_COUNT, tw, "secondary")) * s.line_h("secondary")
    h = max(cover, name_h + px(2) + count_h) + 2 * pad
    s.rrect([x0, y, x1, y + h], 20, fill=s.t["surface"])
    cy0 = y + (h - cover) // 2
    s.photo((x0 + pad, cy0, x0 + pad + cover, cy0 + cover), G.FAV_SEED, radius_dp=16)
    _heart_badge(s, x0 + pad + cover - px(14), cy0 + cover - px(14))
    ty = y + (h - name_h - px(2) - count_h) // 2
    ty = _wrap_full(s, tx, ty, FAV, tw, "section", "name:virtual", fill=s.t["ink"])
    _wrap_full(s, tx, ty + px(2), AND_COUNT, tw, "secondary", "count:virtual", fill=s.t["ink2"])
    cx, cyc = x1 - px(18), y + h // 2
    s.d.line([cx - px(5), cyc - px(6), cx, cyc, cx - px(5), cyc + px(6)], fill=s.t["ink2"], width=px(2),
             joint="curve")
    label = f"{VIRTUAL_NAME}, {AND_COUNT}"
    s.target([x0, y, x1, y + h], label, actual=True)
    s.focus_order((x0 + px(4), y + px(4)), label)
    s.album_cards.append((FAV, True))
    s.album_labels = [(FAV, True, label)]
    s.virtual_box = (x0, y, x1, y + h)
    return y + h


def _measure_lines(s: Screen, text, max_w, role) -> list[str]:
    f = s.font(role)
    lines, line = [], ""
    for w in text.split():
        trial = (line + " " + w).strip()
        if s.d.textlength(trial, font=f) <= max_w or not line:
            line = trial
        else:
            lines.append(line)
            line = w
    return lines + ([line] if line else [])


def _card_h(s: Screen, w, name, line2, row_mode: bool) -> int:
    if row_mode:
        cover = px(72)
        tw = DEVICE_W - 2 * px(18) - cover - px(14)
        th = (len(_measure_lines(s, name, tw, "nav")) * s.line_h("nav")
              + len(_measure_lines(s, line2, tw, "secondary")) * s.line_h("secondary"))
        return max(cover, th)
    return (w + px(6) + len(_measure_lines(s, name, w, "nav")) * s.line_h("nav")
            + len(_measure_lines(s, line2, w, "secondary")) * s.line_h("secondary"))


def _plain_card(s: Screen, x, y, w, name, line2, seed, row_mode: bool) -> int:
    if row_mode:
        cover = px(72)
        s.photo((x, y, x + cover, y + cover), seed, radius_dp=16)
        tx = x + cover + px(14)
        tw = DEVICE_W - px(18) - tx
        th = _card_h(s, w, name, line2, True)
        ty = y + (th - (len(_measure_lines(s, name, tw, "nav")) * s.line_h("nav")
                        + len(_measure_lines(s, line2, tw, "secondary")) * s.line_h("secondary"))) // 2
        ty = _wrap_full(s, tx, ty, name, tw, "nav", f"name:{name}", fill=s.t["ink"])
        _wrap_full(s, tx, ty, line2, tw, "secondary", f"count:{name}", fill=s.t["ink2"])
        bottom = y + th
        box = [x, y, DEVICE_W - px(18), bottom]
    else:
        s.photo((x, y, x + w, y + w), seed, radius_dp=20)
        ty = _wrap_full(s, x, y + w + px(6), name, w, "nav", f"name:{name}", fill=s.t["ink"])
        bottom = _wrap_full(s, x, ty, line2, w, "secondary", f"count:{name}", fill=s.t["ink2"])
        box = [x, y, x + w, bottom]
    label = f"{PHYSICAL_NAME}, {line2}" if name == FAV else f"{name}, {line2}"
    s.target(box, label, actual=False)
    s.album_cards.append((name, False))
    s.album_labels.append((name, False, label))
    if name == FAV:
        s.focus_order((box[0] + px(4), box[1] + px(4)), label)
        s.physical_box = tuple(box)
    return bottom


def albums_revised(theme="light", scale=1.0, with_fav=True) -> Screen:
    """Variant T. 100 %: full-width pinned virtual card, then the 3-column grid with wrapping text.
    200 %: one full-width row per album so names and counts never need an ellipsis."""
    s = _scr(theme, scale, "T")
    G._variant_tag(s)
    s.album_labels = []
    y = G._albums_header(s)
    row_mode = scale >= 1.5
    gutter, gap = px(18), px(12)
    cols = 1 if row_mode else 3
    w = (DEVICE_W - 2 * gutter - gap * (cols - 1)) // cols
    slab_top = G._slab_top(theme, scale)
    if with_fav:
        y = _virtual_card(s, y) + px(16)
    cards = list(REV_CARDS)
    i = 0
    while i < len(cards):
        row = cards[i:i + cols]
        rh = max(_card_h(s, w, n, l2, row_mode) for n, l2, _ in row)
        if y + rh > slab_top - px(8):
            s.note((px(8), slab_top - px(22)), f"{len(cards) - i} more album(s) by scrolling; none under the slab")
            break
        rb = 0
        for c, (n, l2, sd) in enumerate(row):
            rb = max(rb, _plain_card(s, gutter + c * (w + gap), y, w, n, l2, sd, row_mode))
        y = rb + px(16)
        i += cols
    v_note = f"TalkBack '{VIRTUAL_NAME}' (virtual, pinned)"
    p_note = f"TalkBack '{PHYSICAL_NAME}' (ordinary folder)"
    if row_mode:
        # Right-aligned just under each entry, clear of the target-size labels on the left.
        if with_fav:
            s.note((DEVICE_W - px(8), s.virtual_box[3] + px(1)), v_note)
        if getattr(s, "physical_box", None):
            s.note((DEVICE_W - px(8), s.physical_box[3] + px(1)), p_note)
        s.note((px(8), slab_top - px(36)), "200 %: one full-width row per album (adaptive), no ellipsis")
    else:
        lines = []
        if with_fav:
            lines += [f"first card: {v_note}",
                      "heart = existing favourite affordance; not draggable, no cover menu"]
        if getattr(s, "physical_box", None):
            lines.append(f"third card, folder named Favourites: {p_note}")
        for k, ln in enumerate(reversed(lines)):
            s.note((px(8), slab_top - px(40) - k * px(14)), ln)
    G._chrome(s)
    return s


# ---------------------------------------------------------------------------
# Detail page with plain "and" counts
# ---------------------------------------------------------------------------
def _detail_header(s: Screen, count_line: str | None) -> int:
    """Same header as fav1_preflight._detail_header; the count wraps with no ellipsis."""
    iy = s.top + px(28)
    G._back_arrow(s, px(28), iy)
    s.target([px(4), iy - px(24), px(52), iy + px(24)], "Back")
    s.header_icons.append("Back")
    xs = [DEVICE_W - px(28), DEVICE_W - px(80), DEVICE_W - px(132)]
    G._more_dots(s, xs[0], iy)
    G._icon_target(s, xs[0], iy, "More options")
    G._view_glyph(s, xs[1], iy)
    G._icon_target(s, xs[1], iy, "View")
    s.magnifier((xs[2], iy), px(8), s.t["ink"])
    G._icon_target(s, xs[2], iy, "Search in Favourites")
    y = iy + px(32)
    f = s.font("title")
    lh = s.line_h("title")
    avail = DEVICE_W - px(32)
    if s.d.textlength(FAV, font=f) > avail:
        size = f.size * avail / s.d.textlength(FAV, font=f)
        f = s.fonts.get("display", 700, size)
        lh = int(size * 44 / 38)
        s.note((DEVICE_W - px(8), y - px(10)), "title fitted to width")
    s.d.text((px(16), y), FAV, font=f, fill=s.t["brand_text"])
    s.title_box = (px(16), y, px(16) + int(s.d.textlength(FAV, font=f)), y + lh)
    y += lh
    if count_line:
        y = _wrap_full(s, px(16), y + px(2), count_line, DEVICE_W - px(32), "secondary", "count:detail",
                       fill=s.t["ink2"])
    return y + px(10)


def detail(theme="light", scale=1.0, count=AND_COUNT, removed=()) -> Screen:
    s = _scr(theme, scale, "F")
    G._variant_tag(s)
    y = _detail_header(s, count)
    G._grid(s, y, s.bottom, G.MANY_PHOTOS + G.MANY_VIDEOS, videos=(3, 9), removed=removed)
    G._chrome(s)
    return s


def detail_more_menu() -> Screen:
    """As fav1_preflight.detail_more_menu, over the corrected detail page."""
    s = detail()
    w = px(208)
    x1 = DEVICE_W - px(8)
    x0 = x1 - w
    y0 = s.top + px(12)
    item_h = px(48)
    y1 = y0 + px(8) * 2 + item_h
    s.d.rounded_rectangle([x0 + px(2), y0 + px(3), x1 + px(2), y1 + px(3)], radius=px(8), fill=(0, 0, 0, 40))
    s.rrect([x0, y0, x1, y1], 8, fill=s.t["surface"])
    s.targets = [t for t in s.targets if t.label not in {"More options", "View", "Search in Favourites"}]
    yy = y0 + px(8)
    s.d.text((x0 + px(16), yy + item_h // 2), "Select", font=s.font("body"), fill=s.t["ink"], anchor="lm")
    s.target([x0, yy, x1, yy + item_h], "Select")
    s.menu.append("Select")
    return s


def detail_view_sheet() -> Screen:
    """As fav1_preflight.detail_view_sheet, over the corrected detail page."""
    s = detail()
    sheet_top = DEVICE_H - px(NAV_DP) - px(300)
    s.d.rectangle([0, 0, DEVICE_W, sheet_top], fill=(0, 0, 0, 90))
    s.targets = []
    s.rrect([0, sheet_top, DEVICE_W, DEVICE_H + px(30)], 24, fill=s.t["surface"])
    s.d.rounded_rectangle([DEVICE_W / 2 - px(16), sheet_top + px(8), DEVICE_W / 2 + px(16), sheet_top + px(12)],
                          radius=px(2), fill=s.t["ink2"])
    y = sheet_top + px(24)
    s.text((px(16), y), "View", "section")
    y += s.line_h("section") + px(8)
    for label, on in (("Newest first", True), ("Oldest first", False)):
        r = px(9)
        cy = y + px(24)
        s.d.ellipse([px(24) - r, cy - r, px(24) + r, cy + r], outline=s.t["brand_fill"], width=px(2))
        if on:
            s.d.ellipse([px(24) - r // 2, cy - r // 2, px(24) + r // 2, cy + r // 2], fill=s.t["brand_fill"])
        s.d.text((px(48), cy), label, font=s.font("body"), fill=s.t["ink"], anchor="lm")
        s.target([0, y, DEVICE_W, y + px(48)], label)
        y += px(48)
    s.text((px(16), y + px(10)), "Grid size", "section")
    y += s.line_h("section") + px(18)
    for i, lab in enumerate(("3", "4", "5")):
        bx = px(16) + i * px(64)
        b = [bx, y, bx + px(56), y + px(48)]
        s.rrect(b, 24, fill=s.t["brand_fill"] if lab == "4" else s.t["ground"])
        s.d.text(((b[0] + b[2]) / 2, (b[1] + b[3]) / 2), lab, font=s.font("nav"),
                 fill=s.t["on_brand"] if lab == "4" else s.t["ink"], anchor="mm")
        s.target(b, f"{lab} columns")
    s.note((px(16), y + px(60)), "shared View sheet (ONE-2 #1210); same options as any album")
    s.gesture_bar()
    return s


def just_unfavourited() -> Screen:
    s = _scr("light", 1.0, "F")
    G._variant_tag(s)
    y = _detail_header(s, f"{G.MANY_PHOTOS - 1} photos and {G.MANY_VIDEOS} videos")
    boxes = G._grid(s, y, s.bottom, 40, videos=(3, 9), removed=(5,))
    a = boxes[6]
    s.d.rectangle(a, outline=ANNO, width=px(3))
    s.anchor = a
    L.anno_card(s, ["Outlined: the nearest surviving item takes the removed",
                    "slot; rows above do not move, no jump to the top.",
                    "Count 328 to 327 without restart."], G._slab_top("light", 1.0) - px(8))
    G._chrome(s)
    return s


def talkback_detail() -> Screen:
    s = detail("light", 1.0)
    iy = s.top + px(28)
    for xy, lab in [((px(28), iy), "Back"), ((DEVICE_W - px(132), iy), "Search in Favourites"),
                    ((DEVICE_W - px(80), iy), "View"), ((DEVICE_W - px(28), iy), "More options")]:
        s.focus_order((xy[0] - px(14), xy[1] - px(18)), lab)
    tb = s.title_box
    s.focus_order((tb[0] - px(6), tb[1] + px(6)), f"Favourites, heading, {AND_COUNT}")
    first = s.items[0][1]
    s.focus_order((first[0] + px(14), first[1] + px(14)), "Photo, 14 November 2026, favourite")
    s.note((px(16), first[3] + px(6)), "tiles read as kind, date, 'favourite'; videos add duration")
    return s


def error() -> Screen:
    """E2 without the reassurance line: one plain message and one Try again."""
    s = _scr("dark", 1.0, "F")
    G._variant_tag(s)
    y = _detail_header(s, None)
    y = _wrap_full(s, px(L.SIDE), y + px(24), ERROR_TITLE, DEVICE_W - px(2 * L.SIDE), "body", "error")
    f = s.font("nav")
    w = s.d.textlength("Try again", font=f) + px(32)
    h = max(px(48), s.line_h("nav") + px(20))
    b = [px(L.SIDE), y + px(12), px(L.SIDE) + w, y + px(12) + h]
    s.rrect(b, 24, fill=s.t["brand_fill"])
    s.d.text(((b[0] + b[2]) / 2, (b[1] + b[3]) / 2), "Try again", font=f, fill=s.t["on_brand"], anchor="mm")
    s.target(b, "Try again")
    s.error_lines = [ERROR_TITLE, "Try again"]
    G._chrome(s)
    return s


# ---------------------------------------------------------------------------
# Viewer heart: white filled (selected) and white outline (not selected)
# ---------------------------------------------------------------------------
def _lum(c) -> float:
    v = [x / 255 for x in c[:3]]
    v = [x / 12.92 if x <= 0.03928 else ((x + 0.055) / 1.055) ** 2.4 for x in v]
    return 0.2126 * v[0] + 0.7152 * v[1] + 0.0722 * v[2]


def contrast(a, b) -> float:
    hi, lo = sorted((_lum(a), _lum(b)), reverse=True)
    return (hi + 0.05) / (lo + 0.05)


def _heart_inset(s: Screen, c, ink, slab_rgb, ratio, state, theme) -> None:
    """3x enlarged pixels of the heart (annotation, magenta frame), so it can be inspected on its own."""
    cx, cy = c
    ib = (cx - px(24), cy - px(24), cx + px(24), cy + px(24))
    inset = s.img.crop(ib).resize((px(48) * 3, px(48) * 3), Image.NEAREST)
    ix, iy = px(16), s.top + px(96)
    s.img.paste(inset, (ix, iy))
    s.d.rectangle([ix - px(2), iy - px(2), ix + inset.width + px(2), iy + inset.height + px(2)], outline=ANNO,
                  width=px(2))
    s.d.rectangle([ib[0], ib[1], ib[2], ib[3]], outline=ANNO, width=px(1))
    s.note((ix, iy - px(16)), "3x enlarged pixels of the heart (annotation, not UI)")
    s.focus_order((cx - px(22), cy - px(22)), HEART_LABEL[state])
    kind = "filled" if state == "on" else "outline"
    y = iy + inset.height + px(8)
    for ln in (f"white {kind} heart {_hex(ink)} on slab {_hex(slab_rgb)}: {ratio:.2f}:1 (needs 3:1)",
               f"TalkBack: '{HEART_LABEL[state]}'",
               f"app theme {theme}: the viewer uses AtlasTokens.Viewer in both themes",
               "(black ground, #3448E0 slab, filmstrip and actions unchanged)",
               "GalleryViewer.kt change coordinated with ONE-8 #1224; no Kotlin here"):
        s.note((ix, y), ln)
        y += px(14)


def _hex(c) -> str:
    return "#" + "".join(f"{v:02X}" for v in c[:3])


def viewer_heart(theme="dark", state="on", inset=True) -> Screen:
    s = _scr(theme, 1.0, "F", viewer=True)
    G._variant_tag(s)
    L.viewer(s, seed=G.FAV_SEED * 7 + 4)
    G._back_arrow(s, px(28), s.top + px(28), col=WHITE)
    s.target([px(4), s.top + px(4), px(52), s.top + px(52)], "Back")
    sw = px(320)
    x0 = (DEVICE_W - sw) // 2
    y1 = s.bottom - px(12)
    step = sw / len(L.VIEWER_ACTIONS)
    cx, cy = int(x0 + step * 0.5), int(y1 - px(32))
    s.d.ellipse([cx - px(14), cy - px(14), cx + px(14), cy + px(14)], fill=VIEWER_SLAB)
    G._heart(s, (cx, cy), col=WHITE, filled=state == "on")
    # Measure from the rendered pixels, before any annotation is drawn.
    box = (cx - px(10), cy - px(8), cx + px(10), cy + px(9))
    crop = s.img.crop(box)
    slab_rgb = s.img.getpixel((cx + px(20), cy))
    colours = crop.getcolors(1 << 16) or []
    heart_px = [(n, c) for n, c in colours if c != slab_rgb]
    ink = max(heart_px)[1] if heart_px else slab_rgb
    ratio = contrast(ink, slab_rgb)
    centre = s.img.getpixel((cx, cy))
    s.heart = {"state": state, "selected": state == "on", "filled": state == "on", "label": HEART_LABEL[state],
               "ink_rgb": list(ink), "slab_rgb": list(slab_rgb), "contrast": round(ratio, 2),
               "centre_rgb": list(centre), "centre": (cx, cy), "theme": theme}
    if inset:
        _heart_inset(s, (cx, cy), ink, slab_rgb, ratio, state, theme)
    s.status_bar(light_icons=True)
    return s


def consent() -> Screen:
    """C2 over the corrected heart (the platform dialog is unchanged)."""
    s = viewer_heart("dark", "on", inset=False)
    s.d.rectangle([0, 0, DEVICE_W, DEVICE_H], fill=(0, 0, 0, 120))
    s.targets = []
    s.focus = []
    s.notes = [n for n in s.notes if "variant" in n[1]]
    w, h = px(312), px(196)
    x0, y0 = (DEVICE_W - w) // 2, DEVICE_H // 2 - h // 2
    s.d.rounded_rectangle([x0, y0, x0 + w, y0 + h], radius=px(24), fill="#2B2D3A")
    s.d.multiline_text((x0 + px(24), y0 + px(24)),
                       G._wrap_plain(s, "Allow Atlas to remove this item from favourites?", w - px(48)),
                       font=s.fonts.get("sans", 400, px(16)), fill="#E8E9F0", spacing=px(4))
    for label, bx in (("Deny", x0 + w - px(176)), ("Allow", x0 + w - px(88))):
        b = [bx, y0 + h - px(64), bx + px(76), y0 + h - px(16)]
        s.d.text(((b[0] + b[2]) / 2, (b[1] + b[3]) / 2), label, font=s.fonts.get("sans", 600, px(15)),
                 fill="#B9C3FF", anchor="mm")
        s.target(b, f"system {label}")
    s.note((x0, y0 - px(18)), "Android system dialog (schematic, wording is the platform's)")
    return s


# ---------------------------------------------------------------------------
# Build, invariants, output
# ---------------------------------------------------------------------------
def build(fonts: Fonts) -> dict[str, Screen]:
    G.FONTS = fonts  # the original helpers draw with the generator's module font
    make = {
        "H1r": lambda: collections_gear("light", 1.0, focus=True),
        "H2r": lambda: detail("dark", 2.0),
        "A1r": lambda: albums_revised("light", 1.0),
        "A2r": lambda: collections_gear("dark", 1.0),
        "A4r": lambda: albums_revised("light", 1.0, with_fav=False),
        "B2r": lambda: detail("light", 1.0),
        "B3r": detail_more_menu,
        "B4r": lambda: detail("light", 2.0),
        "B5r": detail_view_sheet,
        "C1a": lambda: viewer_heart("light", "on"),
        "C1b": lambda: viewer_heart("light", "off"),
        "C1c": lambda: viewer_heart("dark", "on"),
        "C1d": lambda: viewer_heart("dark", "off"),
        "C2r": consent,
        "C6r": just_unfavourited,
        "E2r": error,
        "E5r": lambda: collections_gear("dark", 2.0),
        "F1r": talkback_detail,
        "F2r": lambda: albums_revised("dark", 2.0),
    }
    screens = {code: make[code]() for code in CODES}
    for s in screens.values():
        s.checked_targets = list(s.targets)
        s.overlay_annotations()
    return screens


def validate(screens: dict[str, Screen]) -> list[str]:
    G._source_is_safe()
    problems = []
    if tuple(screens) != CODES:
        problems.append(f"panel order {tuple(screens)} != {CODES}")
    for code, s in screens.items():
        if s.img.size != (DEVICE_W, DEVICE_H):
            problems.append(f"{code}: device frame {s.img.size}")
        slab = getattr(s, "slab_box", None)
        for t in s.texts:
            if "via" in t:
                continue
            words = " ".join(t["lines"]).split()
            if words != t["text"].split():
                problems.append(f"{code}: {t['key']} text not drawn in full: {t['lines']}")
            if any("…" in ln for ln in t["lines"]):
                problems.append(f"{code}: {t['key']} has an ellipsis")
            if any(w > t["max_w"] + 0.5 for w in t["widths"]):
                problems.append(f"{code}: {t['key']} line wider than its column {t['widths']} > {t['max_w']}")
            if t["box"][2] > DEVICE_W - px(8):
                problems.append(f"{code}: {t['key']} runs off the frame")
            if slab and t["box"][3] > slab[1]:
                problems.append(f"{code}: {t['key']} reaches under the slab")
            if t["key"].startswith("count") and "·" in t["text"]:
                problems.append(f"{code}: middle-dot count {t['text']!r}")
        for name, box in s.rows:
            if slab and box[3] > slab[1]:
                problems.append(f"{code}: row {name} reaches under the slab")
        for t in s.checked_targets:
            x0, y0, x1, y1 = t.box
            if x0 < 0 or y0 < 0 or x1 > DEVICE_W or y1 > DEVICE_H:
                problems.append(f"{code}: target outside frame: {t.label} {t.box}")
            if min(x1 - x0, y1 - y0) < px(48) - 1:
                problems.append(f"{code}: target below 48 dp: {t.label}")
        if len([i for i in s.header_icons if i not in ("Back", "More options", "Settings")]) > 2:
            problems.append(f"{code}: more than two header icons")
        fav_row = any(n == FAV for n, _ in s.rows)
        virtual = any(v for _, v in s.album_cards)
        if fav_row and virtual:
            problems.append(f"{code}: both navigation variants in one frame")
        if s.variant == "T" and fav_row:
            problems.append(f"{code}: transitional frame draws a Favourites Collections row")
        if s.variant == "F" and virtual:
            problems.append(f"{code}: final frame draws the pinned Albums card")
    for code in ("A1r", "F2r"):
        s = screens[code]
        labels = getattr(s, "album_labels", [])
        if not labels or labels[0][:2] != (FAV, True) or [n for n, v, _ in labels if v] != [FAV]:
            problems.append(f"{code}: exactly one virtual Favourites entry, pinned first")
        phys = [lab for n, v, lab in labels if n == FAV and not v]
        if len(phys) != 1:
            problems.append(f"{code}: the physical folder named Favourites must be drawn as an ordinary album")
        virt = [lab for n, v, lab in labels if v]
        if virt and not virt[0].startswith(VIRTUAL_NAME + ","):
            problems.append(f"{code}: virtual entry needs its own accessibility name")
        if virt and phys and virt[0].split(",")[0] == phys[0].split(",")[0]:
            problems.append(f"{code}: virtual and physical entries share an accessibility name")
        keys = {t["key"]: t for t in s.texts}
        for k in ("name:virtual", "count:virtual", f"name:{FAV}", f"count:{FAV}"):
            if k not in keys:
                problems.append(f"{code}: {k} not drawn")
        if keys.get("count:virtual", {}).get("text") != AND_COUNT:
            problems.append(f"{code}: virtual count must read {AND_COUNT!r}")
    if any(v for _, v in screens["A4r"].album_cards):
        problems.append("A4r: no-favourites frame still shows the pinned entry")
    for code in ("H2r", "B2r", "B3r", "B4r", "B5r", "F1r"):
        counts = [t["text"] for t in screens[code].texts if t["key"] == "count:detail"]
        if counts != [AND_COUNT]:
            problems.append(f"{code}: detail count {counts} != [{AND_COUNT!r}]")
    if [t["text"] for t in screens["C6r"].texts if t["key"] == "count:detail"] != [
            f"{G.MANY_PHOTOS - 1} photos and {G.MANY_VIDEOS} videos"]:
        problems.append("C6r: count must read 327 photos and 14 videos")
    c6_keys = [k for k, _ in screens["C6r"].items]
    if 5 in c6_keys or 6 not in c6_keys:
        problems.append("C6r: must drop key 5 and keep its neighbour")
    if screens["B3r"].menu[:1] != ["Select"]:
        problems.append("B3r: Select must be first in More")
    e2 = screens["E2r"]
    if DROPPED_COPY in " ".join(t["text"] for t in e2.texts) or e2.error_lines != [ERROR_TITLE, "Try again"]:
        problems.append("E2r: must show only the failure and Try again")
    if not any(t.label == "Try again" for t in e2.checked_targets):
        problems.append("E2r: Try again target missing")
    for code in ("H1r", "A2r", "E5r"):
        s = screens[code]
        if not s.gear or "More options" in s.header_icons or "Settings" not in s.header_icons:
            problems.append(f"{code}: header must show the inherited Settings gear, not More")
        if not s.rows or s.rows[0][0] != FAV:
            problems.append(f"{code}: Favourites must be the first Collections row")
    seen = set()
    for code, theme, state in (("C1a", "light", "on"), ("C1b", "light", "off"), ("C1c", "dark", "on"),
                               ("C1d", "dark", "off")):
        h = screens[code].heart
        if not h or h["state"] != state or h["theme"] != theme:
            problems.append(f"{code}: wrong heart state")
            continue
        seen.add((theme, state))
        if h["contrast"] < 3.0:
            problems.append(f"{code}: heart contrast {h['contrast']} < 3:1")
        if tuple(h["ink_rgb"]) != (255, 255, 255):
            problems.append(f"{code}: heart is not white: {h['ink_rgb']}")
        if tuple(h["slab_rgb"]) != (0x34, 0x48, 0xE0):
            problems.append(f"{code}: slab is not #3448E0: {h['slab_rgb']}")
        filled_centre = tuple(h["centre_rgb"]) == (255, 255, 255)
        if filled_centre != (state == "on"):
            problems.append(f"{code}: filled/outline form does not match the state")
        if ("selected" in h["label"] and "not selected" not in h["label"]) != (state == "on"):
            problems.append(f"{code}: selected semantics do not match the state")
        if not any(t.label in ("Favourite",) for t in screens[code].checked_targets):
            problems.append(f"{code}: existing viewer actions missing")
        if len([t for t in screens[code].checked_targets if t.label == "filmstrip item"]) != 7:
            problems.append(f"{code}: existing filmstrip missing")
    if len(seen) != 4:
        problems.append("C1: need selected and unselected hearts in both themes")
    return problems


def png_bytes(img: Image.Image) -> bytes:
    """Same encoding as fav1_preflight.save(): 256-colour MEDIANCUT palette, no dither."""
    buf = io.BytesIO()
    img.quantize(colors=256, method=Image.Quantize.MEDIANCUT, dither=Image.Dither.NONE).save(buf, "PNG",
                                                                                            optimize=True)
    return buf.getvalue()


def outputs(screens: dict[str, Screen], src) -> tuple[dict[str, bytes], bytes]:
    files: dict[str, bytes] = {}
    entries = []
    for order, (code, sup, title, caption) in enumerate(PANELS, 1):
        s = screens[code]
        name = f"frames/{order:02d}-{code}.png"
        data = png_bytes(s.img)
        files[name] = data
        im = Image.open(io.BytesIO(data))
        e = {"code": code, "supersedes": sup, "title": title, "caption": caption, "variant": s.variant,
             "theme": s.theme, "font_scale": s.font_scale, "file": name,
             "sha256": hashlib.sha256(data).hexdigest(), "bytes": len(data), "size_px": list(im.size),
             "mode": im.mode,
             "texts_checked": [{"key": t["key"], "text": t["text"], "lines": t["lines"]}
                               for t in s.texts if "via" not in t]}
        if s.heart:
            e["heart"] = {k: v for k, v in s.heart.items() if k != "centre"}
        if getattr(s, "album_labels", None):
            e["talkback_entries"] = [lab for _, _, lab in s.album_labels]
        entries.append(e)
    retained = [{"code": c, "frame": f"{PANELS_DIR}/frames/{i:02d}-{c}.png",
                 "board_crop": f"{PANELS_DIR}/board/panel-{i:02d}-{c}.png"}
                for i, c in enumerate(G.PANELS, 1) if c in RETAINED]
    superseded = {sup: [p[0] for p in PANELS if p[1] == sup] for sup in SUPERSEDED}
    man = {
        "unit": ISSUE + "1324",
        "parent": ISSUE + "1189",
        "review": REVIEW,
        "generator": "tools/design/fav1_preflight_revision.py",
        "reuses_unchanged": ["tools/design/fav1_preflight.py", "tools/design/lapis_screens.py",
                             "tools/design/lapis_kit.py"],
        "pinned_sheet": {"file": PINNED_SHEET, "sha256": PINNED_SHEET_SHA, "unchanged": True},
        "font_sha256": {f: hashlib.sha256((src.directory / f).read_bytes()).hexdigest()
                        for f in ("funnel_display.ttf", "funnel_sans.ttf")} if src.directory else None,
        "pillow": Image.__version__,
        "device_frame_px": [DEVICE_W, DEVICE_H],
        "encoding": "256-colour MEDIANCUT palette, no dither (same as fav1_preflight.save)",
        "reproduce": "python3 tools/design/fav1_preflight_revision.py --check",
        "superseded_by": superseded,
        "retained_unchanged": retained,
        "frames": entries,
        "synthetic_only": True,
    }
    return files, (json.dumps(man, indent=2, ensure_ascii=False) + "\n").encode()


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--font-dir")
    ap.add_argument("--out", default=str(OUT))
    ap.add_argument("--check", action="store_true", help="render in memory, run invariants, compare files")
    args = ap.parse_args(argv)
    src = find_fonts(args.font_dir, REPO, False)
    screens = build(Fonts(src))
    problems = validate(screens)
    for p in problems:
        print("FAIL", p)
    if problems:
        return 1
    pinned = REPO / PINNED_SHEET
    if hashlib.sha256(pinned.read_bytes()).hexdigest() != PINNED_SHEET_SHA:
        print("FAIL pinned FAV-1 sheet changed")
        return 1
    files, man = outputs(screens, src)
    out = Path(args.out)
    if args.check:
        bad = [n for n, d in files.items() if not (out / n).is_file() or (out / n).read_bytes() != d]
        if not (out / "manifest.json").is_file() or (out / "manifest.json").read_bytes() != man:
            bad.append("manifest.json")
        for n in bad:
            print("FAIL differs or missing:", n)
        if bad:
            return 1
        print(f"OK: {len(files)} frames and manifest.json match; invariants passed; pinned sheet unchanged")
        return 0
    for name, data in files.items():
        p = out / name
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_bytes(data)
    (out / "manifest.json").write_bytes(man)
    print(f"wrote {len(files)} frames + manifest.json to {out}; largest {max(len(d) for d in files.values())} bytes")
    return 0


# Keep a fallback-font entry point for tests (no Funnel files needed).
def build_fallback() -> dict[str, Screen]:
    return build(Fonts(FontSource(None, True)))


if __name__ == "__main__":
    raise SystemExit(main())
