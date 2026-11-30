#!/usr/bin/env python3
"""Render the FAV-1 synthetic design-preflight sheet (atlas-gallery #1283, for #1189).

    python3 tools/design/fav1_preflight.py              # render with the bundled Funnel fonts
    python3 tools/design/fav1_preflight.py --check      # render in memory and run every invariant

FAV-1 adds one virtual "Favourites" collection: a page of every accessible photo and
video whose Android favourite flag is set, plus an explicit Favourites search filter.
This sheet is the pre-build proposal for the revised #1189 brief. It draws two
navigation variants and never mixes them in one frame:

* variant T (transitional, BRAND-L5 #658 absent): a pinned Favourites card first in the
  existing Albums grid; Collections has no Favourites row.
* variant F (final, L5 / ONE-5 present): Favourites is the first Collections row with an
  authorized real-shape recent strip; the Albums grid has no Favourites card.

Everything drawn is synthetic: deterministic gradients from ``Screen.photo``. No picture,
MediaStore, network or app source file is read at render time; the source pointers in the
tables were read from ``main`` by hand and are cited by path and line.
"""

from __future__ import annotations

import argparse
import ast
import hashlib
import json
import sys
from pathlib import Path

from PIL import Image

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import lapis_screens as L  # noqa: E402
from lapis_board import BOARD_W, Board, Panel  # noqa: E402
from lapis_kit import (  # noqa: E402
    ANNO,
    DEVICE_H,
    DEVICE_W,
    IME_DP,
    NAV_DP,
    STATUS_DP,
    VIEWER_SLAB,
    FontSource,
    Fonts,
    Screen,
    find_fonts,
    px,
)

REPO = HERE.parent.parent
OUT = REPO / "docs/design/lapis/preflight"
FILE = "fav1-1189.png"
MANIFEST = "fav1-1189-manifest.json"
KEY = "fav1_1189"
MAIN_SHA = "c9adb60"  # atlas-gallery main read for the source pointers
ISSUE = "https://github.com/LPStruiksma/atlas-gallery/issues/"
PANELS = ("H1", "H2",
          "A1", "A2", "A3", "A4", "A5", "A6",
          "B1", "B2", "B3", "B4", "B5",
          "C1", "C2", "C3", "C4", "C5", "C6", "C7", "C8",
          "D1", "D2", "D3",
          "E1", "E2", "E3", "E4", "E5",
          "F1", "F2")

FAV = "Favourites"
FONTS = Fonts(FontSource(None, True))

# Synthetic library facts used on every frame (fictional, consistent across panels).
MANY_PHOTOS, MANY_VIDEOS = 328, 14
LATEST = "14 November 2026"
# Favourites recent strip: four latest favourites at their real shapes (one is a video).
FAV_STRIP = (1.33, 0.75, 1.78, 1.0)
FAV_SEED = 140
FAV_VIDEO_IN_STRIP = 2  # index in FAV_STRIP that is a video (gets a duration badge)

# Rows after Favourites on the final Collections landing (same as the L5 delta T1).
OTHER_ROWS = [
    ("Noor", "Person, 1.204 photos, latest 14 November 2026", L.STRIP_RATIOS[1], 21),
    ("Coastal weekend", "Album, 84 photos, latest 12 November 2026", L.STRIP_RATIOS[0], 11),
    ("Albums", "24 albums, latest 12 November 2026", L.STRIP_RATIOS[0], 61),
    ("People and pets", "500 people, latest 14 November 2026", L.STRIP_RATIOS[3], 41),
    ("Stories", "3 stories, latest November recap", L.STRIP_RATIOS[1], 81),
]

# Existing Albums cards for the transitional grid (fictional folders). "Favourites" here is a
# real folder literally named Favourites: it must stay a normal album, distinct from the virtual one.
ALBUM_CARDS = [
    ("Camera", "2.140 photos · 96 videos", 301),
    ("Screenshots", "412 photos", 302),
    ("Coastal weekend", "84 photos", 11),
    ("Favourites", "6 photos", 304),  # a physical folder named Favourites (not the virtual collection)
    ("Dunes", "38 photos · 2 videos", 305),
    ("Family", "220 photos", 306),
    ("Bikes", "17 photos", 307),
    ("Garden", "64 photos", 308),
]


# ---------------------------------------------------------------------------
# Screen helpers
# ---------------------------------------------------------------------------
def _scr(theme="light", scale=1.0, variant="F", viewer=False) -> Screen:
    s = Screen(FONTS, theme=theme, font_scale=scale, viewer=viewer)
    s.variant = variant  # "T" transitional, "F" final
    s.rows = []  # Collections rows drawn (name, box)
    s.album_cards = []  # Albums grid cards drawn (name, virtual?)
    s.header_icons = []
    s.menu = []
    s.items = []  # media tiles drawn on a detail page: (key, box)
    s.messages = []  # snackbar texts
    s.claims_success = False
    return s


def _variant_tag(s: Screen) -> None:
    tag = "variant T" if s.variant == "T" else "variant F"
    s.note((DEVICE_W - px(8), s.bottom + px(2)), tag)


def _chrome(s: Screen, active="Collections") -> None:
    s.slab(active)
    s.status_bar()
    s.gesture_bar()


def _slab_top(theme, scale) -> int:
    return Screen(FONTS, theme=theme, font_scale=scale).slab("Collections")[1]


def _more_dots(s: Screen, cx, cy, col=None) -> None:
    for dy in (-7, 0, 7):
        r = px(2.4)
        s.d.ellipse([cx - r, cy + px(dy) - r, cx + r, cy + px(dy) + r], fill=col or s.t["ink"])


def _back_arrow(s: Screen, cx, cy, col=None) -> None:
    col = col or s.t["ink"]
    s.d.line([cx - px(8), cy, cx + px(8), cy], fill=col, width=px(2.2))
    s.d.line([cx - px(8), cy, cx - px(2), cy - px(6)], fill=col, width=px(2.2))
    s.d.line([cx - px(8), cy, cx - px(2), cy + px(6)], fill=col, width=px(2.2))


def _view_glyph(s: Screen, cx, cy, col=None) -> None:
    """View sheet icon: three stacked bars of decreasing length (sort / density)."""
    col = col or s.t["ink"]
    for i, w in enumerate((9, 6.5, 4)):
        y = cy + px(-6 + i * 6)
        s.d.line([cx - px(9), y, cx - px(9) + px(2 * w), y], fill=col, width=px(2))


def _heart(s: Screen, c, size_dp=9, col="#FFFFFF", filled=False) -> None:
    cx, cy = c
    k = size_dp / 9
    pts = [(cx, cy + px(8 * k)), (cx - px(9 * k), cy - px(1 * k)), (cx - px(5 * k), cy - px(7 * k)),
           (cx, cy - px(3 * k)), (cx + px(5 * k), cy - px(7 * k)), (cx + px(9 * k), cy - px(1 * k))]
    if filled:
        s.d.polygon(pts, fill=col)
    else:
        s.d.polygon(pts, outline=col, width=px(2))


def _icon_target(s: Screen, cx, cy, label) -> None:
    s.target([cx - px(24), cy - px(24), cx + px(24), cy + px(24)], label)
    s.header_icons.append(label)


# ---------------------------------------------------------------------------
# Collections (variant F) and Albums (variant T)
# ---------------------------------------------------------------------------
def _collections_header(s: Screen) -> int:
    """Collections title, then More (today) - the ONE-5 gear replaces More's Settings later."""
    yt = s.top + px(12)
    f = s.font("title")
    avail = DEVICE_W - px(16) - px(60)
    lh = s.line_h("title")
    if s.d.textlength("Collections", font=f) > avail:
        size = f.size * avail / s.d.textlength("Collections", font=f)
        f = s.fonts.get("display", 700, size)
        lh = int(size * 44 / 38)
        s.note((px(8), yt - px(12)), "title fitted beside More")
    s.d.text((px(16), yt), "Collections", font=f, fill=s.t["brand_text"])
    cy = yt + lh // 2
    _more_dots(s, DEVICE_W - px(28), cy)
    _icon_target(s, DEVICE_W - px(28), cy, "More options")
    return yt + lh + px(8)


def _row_h(theme, scale, name, line2, ratios, empty=None) -> int:
    scratch = Screen(FONTS, theme=theme, font_scale=scale)
    return L.collection_row(scratch, 0, name, line2, ratios, 0, empty_text=empty)


def _fav_row(s: Screen, y: int, line2: str, ratios, seed=FAV_SEED, empty=None, video_idx=None,
             focus=False, video_only=False) -> int:
    top = y
    bottom = L.collection_row(s, y, FAV, line2, ratios, seed, empty_text=empty,
                              focus_label=f"{FAV}, {line2}" if focus else None)
    if ratios and video_idx is not None:
        # Duration badge on the strip item that is a video (same badge as the grids).
        x = px(L.SIDE)
        y2 = bottom - px(20) - px(72)
        h = px(72)
        gap = px(4)
        fit_h = (DEVICE_W - px(2 * L.SIDE) - gap * (len(ratios) - 1)) / sum(ratios)
        h = int(max(px(56), min(h, fit_h)))
        for k, ar in enumerate(ratios):
            w = int(h * ar)
            if k in (video_idx if isinstance(video_idx, tuple) else (video_idx,)):
                L.video_badge(s, (x, y2, x + w, y2 + h), "0:14" if not video_only else "1:02")
            x += w + gap
    s.rows.append((FAV, (0, top - px(6), DEVICE_W, bottom - px(14))))
    return bottom


def _other_rows(s: Screen, y: int, rows=OTHER_ROWS, focus=False) -> int:
    slab_top = _slab_top(s.theme, s.font_scale)
    hidden = 0
    for name, line2, ratios, seed in rows:
        h = _row_h(s.theme, s.font_scale, name, line2, ratios)
        if y + h - px(20) > slab_top - px(8):
            hidden += 1
            continue
        top = y
        y = L.collection_row(s, y, name, line2, ratios, seed, focus_label=f"{name}, {line2}" if focus else None)
        s.rows.append((name, (0, top - px(6), DEVICE_W, y - px(14))))
    if hidden:
        s.note((px(8), slab_top - px(22)), f"{hidden} more row(s) by scrolling; none drawn under the slab")
    return y


def collections(theme="light", scale=1.0, fav="many", focus=False) -> Screen:
    """Variant F landing. ``fav``: many | none | video | partial | hidden-change."""
    s = _scr(theme, scale, "F")
    _variant_tag(s)
    y = _collections_header(s)
    if fav == "many":
        y = _fav_row(s, y, f"{MANY_PHOTOS} photos and {MANY_VIDEOS} videos, latest {LATEST}", FAV_STRIP,
                     video_idx=FAV_VIDEO_IN_STRIP, focus=focus)
    elif fav == "video":
        y = _fav_row(s, y, "2 videos, latest 3 November 2026", (1.78, 1.33), seed=150, video_idx=(0, 1),
                     video_only=True, focus=focus)
    elif fav == "video-fallback":
        y = _fav_row(s, y, "2 videos, latest 3 November 2026", None,
                     empty="2 videos. Preview not available yet.")
    elif fav == "partial":
        y = _fav_row(s, y, "2 of your selected photos, latest 9 November 2026", (0.75, 1.33), seed=160)
    elif fav == "hidden-change":
        y = _fav_row(s, y, f"{MANY_PHOTOS - 6} photos and {MANY_VIDEOS} videos, latest 12 November 2026",
                     (1.0, 1.5, 0.75, 1.33), seed=170, video_idx=None)
    # fav == "none": no Favourites row at all.
    _other_rows(s, y, focus=focus)
    _chrome(s)
    return s


def _albums_header(s: Screen) -> int:
    """Albums header on main (AtlasAlbumsScreen.kt:330-353): title, search, sort, More."""
    yt = s.top + px(12)
    f = s.font("title")
    lh = s.line_h("title")
    avail = DEVICE_W - px(16) - px(164)
    if s.d.textlength("Albums", font=f) > avail:
        size = f.size * avail / s.d.textlength("Albums", font=f)
        f = s.fonts.get("display", 700, size)
        lh = int(size * 44 / 38)
        s.note((px(8), yt - px(12)), "title fitted beside the icons")
    s.d.text((px(16), yt), "Albums", font=f, fill=s.t["brand_text"])
    s.title_box = (px(16), yt, px(16) + int(s.d.textlength("Albums", font=f)), yt + lh)
    cy = yt + lh // 2
    xs = [DEVICE_W - px(28), DEVICE_W - px(80), DEVICE_W - px(132)]
    _more_dots(s, xs[0], cy)
    _icon_target(s, xs[0], cy, "More options")
    _view_glyph(s, xs[1], cy)
    _icon_target(s, xs[1], cy, "Sort")
    s.magnifier((xs[2], cy), px(8), s.t["ink"])
    _icon_target(s, xs[2], cy, "Search albums")
    return yt + lh + px(12)


def _album_card(s: Screen, x, y, w, name, line2, seed, virtual=False, video=False) -> int:
    s.photo((x, y, x + w, y + w), seed, radius_dp=20)
    if video:
        L.video_badge(s, (x, y, x + w, y + w), "1:02")
    ty = y + w + px(6)
    for text, role, fill in ((name, "nav", s.t["ink"]), (line2, "secondary", s.t["ink2"])):
        f = s.font(role)
        s.d.text((x, ty), L._fit(s, text, f, w), font=f, fill=fill)
        ty += s.line_h(role)
    s.target([x, y, x + w, ty], f"{name}, {line2}", actual=False)
    s.album_cards.append((name, virtual))
    return ty


def albums_transitional(theme="light", scale=1.0, with_fav=True) -> Screen:
    """Variant T: existing Albums grid (3 columns, 96 dp minimum, 12 dp gaps) with a pinned
    virtual Favourites card first when there are favourites."""
    s = _scr(theme, scale, "T")
    _variant_tag(s)
    y = _albums_header(s)
    cols = 3
    gutter = px(18)
    gap = px(12)
    w = (DEVICE_W - 2 * gutter - gap * (cols - 1)) // cols
    cards = list(ALBUM_CARDS)
    if with_fav:
        cards = [(FAV, f"{MANY_PHOTOS} photos · {MANY_VIDEOS} videos", FAV_SEED)] + cards
    slab_top = _slab_top(theme, scale)
    i = 0
    while i < len(cards):
        row = cards[i:i + cols]
        # measure the row height first so no card is cut by the slab
        bottoms = [_album_card(_scr(theme, scale), 0, y, w, n, l2, sd) for n, l2, sd in row]
        if max(bottoms) > slab_top - px(8):
            s.note((px(8), slab_top - px(22)), f"{len(cards) - i} more album(s) by scrolling")
            break
        rb = 0
        for c, (n, l2, sd) in enumerate(row):
            virtual = with_fav and i + c == 0
            rb = max(rb, _album_card(s, gutter + c * (w + gap), y, w, n, l2, sd, virtual=virtual))
        y = rb + px(16)
        i += cols
    if with_fav:
        s.note((px(8), slab_top - px(40)), "first card: pinned virtual Favourites; not draggable, no cover menu")
    _chrome(s)
    return s


# ---------------------------------------------------------------------------
# Favourites detail page (same page in both variants)
# ---------------------------------------------------------------------------
def _detail_header(s: Screen, count_line: str | None) -> int:
    """Page header per ONE_ATLAS: Back arrow, at most two icons (Search, View), then More.
    The title sits on its own line under the icon row so it never collides at 200 %."""
    iy = s.top + px(28)
    _back_arrow(s, px(28), iy)
    s.target([px(4), iy - px(24), px(52), iy + px(24)], "Back")
    s.header_icons.append("Back")
    xs = [DEVICE_W - px(28), DEVICE_W - px(80), DEVICE_W - px(132)]
    _more_dots(s, xs[0], iy)
    _icon_target(s, xs[0], iy, "More options")
    _view_glyph(s, xs[1], iy)
    _icon_target(s, xs[1], iy, "View")
    s.magnifier((xs[2], iy), px(8), s.t["ink"])
    _icon_target(s, xs[2], iy, "Search in Favourites")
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
        y = s.wrap(px(16), y + px(2), count_line, DEVICE_W - px(32), "secondary", fill=s.t["ink2"])
    return y + px(10)


def _grid(s: Screen, y: int, y_end: int, n: int, cols=4, seed=FAV_SEED, videos=(), removed=(), selected=None,
          header="November 2026", start_key=0) -> dict[int, tuple]:
    """Square album grid (2 dp gaps). Keys are stable item identities; ``removed`` keys are skipped,
    so later items move up exactly like a list diff (anchor kept by key)."""
    tile = (DEVICE_W - px(L.GAP) * (cols - 1)) / cols
    keys = [k for k in range(start_key, start_key + n + len(removed)) if k not in removed][:n]
    boxes = {}
    yy = y
    if header:
        s.text((px(L.SIDE), yy + px(10)), header, "date")
        yy += s.line_h("date") + px(16)
    for idx, k in enumerate(keys):
        c = idx % cols
        if c == 0 and idx:
            yy += tile + px(L.GAP)
        if yy + tile > y_end:
            break
        x0 = c * (tile + px(L.GAP))
        box = (x0, yy, x0 + tile, yy + tile)
        s.photo(box, seed * 7 + k)
        if k in videos:
            L.video_badge(s, box, "0:14")
        if selected and k in selected:
            L.select_sphere(s, box, selected[k])
        boxes[k] = box
        s.items.append((k, box))
    return boxes


def detail(theme="light", scale=1.0, n=MANY_PHOTOS + MANY_VIDEOS, variant="F", count=None, videos=(3, 9),
           removed=(), anchor=None) -> Screen:
    s = _scr(theme, scale, variant)
    _variant_tag(s)
    count = count or f"{MANY_PHOTOS} photos · {MANY_VIDEOS} videos"
    y = _detail_header(s, count)
    _grid(s, y, s.bottom, n, videos=videos, removed=removed)
    _chrome(s)
    return s


def detail_one() -> Screen:
    s = _scr("light", 1.0, "F")
    _variant_tag(s)
    y = _detail_header(s, "1 photo")
    _grid(s, y, DEVICE_H, 1, videos=())
    s.note((px(16), y + px(130)), "one item: normal grid, no filler tiles")
    _chrome(s)
    return s


def detail_more_menu() -> Screen:
    s = detail()
    w = px(208)
    x1 = DEVICE_W - px(8)
    x0 = x1 - w
    y0 = s.top + px(12)
    items = ("Select",)
    item_h = px(48)
    y1 = y0 + px(8) * 2 + item_h * len(items)
    s.d.rounded_rectangle([x0 + px(2), y0 + px(3), x1 + px(2), y1 + px(3)], radius=px(8), fill=(0, 0, 0, 40))
    s.rrect([x0, y0, x1, y1], 8, fill=s.t["surface"])
    yy = y0 + px(8)
    s.targets = [t for t in s.targets if t.label not in {"More options", "View", "Search in Favourites"}]
    for label in items:
        s.d.text((x0 + px(16), yy + item_h // 2), label, font=s.font("body"), fill=s.t["ink"], anchor="lm")
        s.target([x0, yy, x1, yy + item_h], label)
        s.menu.append(label)
        yy += item_h
    return s


def detail_view_sheet() -> Screen:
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


# ---------------------------------------------------------------------------
# Viewer, consent, selection
# ---------------------------------------------------------------------------
def viewer_fav(state="on") -> Screen:
    s = _scr("dark", 1.0, "F", viewer=True)
    _variant_tag(s)
    L.viewer(s, seed=FAV_SEED * 7 + 4)
    # Back arrow and position (existing viewer top chrome).
    _back_arrow(s, px(28), s.top + px(28), col="#FFFFFF")
    s.target([px(4), s.top + px(4), px(52), s.top + px(52)], "Back")
    # Replace the outline heart with the real state: filled = favourite (selected).
    sw = px(320)
    x0 = (DEVICE_W - sw) // 2
    y1 = s.bottom - px(12)
    step = sw / len(L.VIEWER_ACTIONS)
    cx, cy = x0 + step * 0.5, y1 - px(32)
    s.d.ellipse([cx - px(14), cy - px(14), cx + px(14), cy + px(14)], fill=VIEWER_SLAB)
    _heart(s, (cx, cy), col="#8C9BFF" if state == "on" else "#FFFFFF", filled=state == "on")
    label = "Remove from favourites, selected" if state == "on" else "Add to favourites"
    s.note((px(16), y1 - px(64) - px(150)), f"heart: '{label}' (GalleryViewer.kt:1103-1105)")
    if state == "on":
        s.note((px(16), y1 - px(64) - px(136)), "open question: #8C9BFF on #3448E0 is 2.6:1 (< 3:1 non-text)")
    s.status_bar(light_icons=True)
    return s


def consent(kind="viewer") -> Screen:
    """Android's own MediaStore favourite consent (schematic): Atlas draws none of it."""
    s = viewer_fav("on") if kind == "viewer" else selection(3)
    s.d.rectangle([0, 0, DEVICE_W, DEVICE_H], fill=(0, 0, 0, 120))
    s.targets = []
    w, h = px(312), px(196)
    x0, y0 = (DEVICE_W - w) // 2, DEVICE_H // 2 - h // 2
    s.d.rounded_rectangle([x0, y0, x0 + w, y0 + h], radius=px(24), fill="#2B2D3A")
    text = ("Allow Atlas to remove this item from favourites?" if kind == "viewer"
            else "Allow Atlas to remove 3 items from favourites?")
    s.d.multiline_text((x0 + px(24), y0 + px(24)), _wrap_plain(s, text, w - px(48)),
                       font=s.fonts.get("sans", 400, px(16)), fill="#E8E9F0", spacing=px(4))
    for label, bx in (("Deny", x0 + w - px(176)), ("Allow", x0 + w - px(88))):
        b = [bx, y0 + h - px(64), bx + px(76), y0 + h - px(16)]
        s.d.text(((b[0] + b[2]) / 2, (b[1] + b[3]) / 2), label, font=s.fonts.get("sans", 600, px(15)),
                 fill="#B9C3FF", anchor="mm")
        s.target(b, f"system {label}")
    s.note((x0, y0 - px(18)), "Android system dialog (schematic, wording is the platform's)")
    return s


def _wrap_plain(s: Screen, text, max_w) -> str:
    f = s.fonts.get("sans", 400, px(16))
    words, line, out = text.split(), "", []
    for w in words:
        t = (line + " " + w).strip()
        if s.d.textlength(t, font=f) <= max_w or not line:
            line = t
        else:
            out.append(line)
            line = w
    out.append(line)
    return "\n".join(out)


def _selection_top(s: Screen, n: int) -> int:
    iy = s.top + px(28)
    cx = px(28)
    s.d.line([cx - px(7), iy - px(7), cx + px(7), iy + px(7)], fill=s.t["ink"], width=px(2.2))
    s.d.line([cx - px(7), iy + px(7), cx + px(7), iy - px(7)], fill=s.t["ink"], width=px(2.2))
    s.target([px(4), iy - px(24), px(52), iy + px(24)], "Close selection")
    s.d.text((px(60), iy), f"{n} selected", font=s.font("section"), fill=s.t["ink"], anchor="lm")
    return iy + px(32)


def _selection_bar(s: Screen) -> tuple[int, int, int, int]:
    """Existing selection pill (Samsung order), lapis slab colours; Favourite shows the
    'remove' state because every selected item already is a favourite (MainActivity.kt:3056-3057)."""
    acts = ("Share", "Unfavourite", "Delete", "More")
    sw, sh = px(352), px(64)
    y1 = s.bottom - px(12)
    x0 = (DEVICE_W - sw) // 2
    s.rrect([x0, y1 - sh, x0 + sw, y1], 24, fill=s.t["brand_fill"])
    step = sw / len(acts)
    f = s.fonts.get("sans", 600, px(11) * min(s.font_scale, 1.3))
    for i, a in enumerate(acts):
        cx = x0 + step * (i + 0.5)
        cy = y1 - sh / 2 - px(8)
        if a == "Unfavourite":
            _heart(s, (cx, cy), size_dp=8, col="#FFFFFF", filled=True)
        else:
            L.glyph(s, a, (cx, cy))
        s.d.text((cx, y1 - px(12)), a, font=f, fill="#FFFFFF", anchor="mb")
        s.target([cx - step / 2 + px(2), y1 - sh, cx + step / 2 - px(2), y1], a)
    return (x0, y1 - sh, x0 + sw, y1)


def selection(n=3, message=None) -> Screen:
    s = _scr("light", 1.0, "F")
    _variant_tag(s)
    y = _selection_top(s, n)
    y = s.wrap(px(16), y, FAV, DEVICE_W - px(32), "section", fill=s.t["brand_text"]) + px(4)
    bar_top = s.bottom - px(12) - px(64)
    sel = {1: 1, 2: 2, 6: 3} if n == 3 else {}
    _grid(s, y, s.bottom, 40, videos=(3, 9), selected=sel)
    _selection_bar(s)
    if message:
        _snackbar(s, message, bar_top)
    s.status_bar()
    s.gesture_bar()
    return s


def _snackbar(s: Screen, text: str, above_y: int, action: str | None = None) -> None:
    """One message host above the slab (ONE_ATLAS Messages). Today main shows a Toast here."""
    f = s.font("body")
    h = max(px(48), s.line_h("body") + px(24))
    y1 = above_y - px(8)
    y0 = y1 - h
    x0, x1 = px(12), DEVICE_W - px(12)
    s.rrect([x0, y0, x1, y1], 12, fill="#22243A" if s.theme == "light" else "#E6E8F2")
    col = "#F2F3F8" if s.theme == "light" else "#0E1030"
    s.d.text((x0 + px(16), (y0 + y1) / 2), text, font=f, fill=col, anchor="lm")
    if action:
        aw = s.d.textlength(action, font=s.font("nav")) + px(24)
        b = [x1 - aw - px(4), y0, x1 - px(4), y1]
        s.d.text(((b[0] + b[2]) / 2, (b[1] + b[3]) / 2), action, font=s.font("nav"),
                 fill="#8C9BFF" if s.theme == "light" else "#2639C9", anchor="mm")
        s.target(b, action)
    s.messages.append(text)
    s.note((x0, y0 - px(14)), "message host above the slab (ONE-2); main shows a Toast today")


def cancelled() -> Screen:
    s = selection(3)
    top = s.bottom - px(12) - px(64)
    L.anno_card(s, ["After Deny or Back on the system dialog:", "same 3 still selected, nothing changes,",
                    "no message"], top - px(8))
    return s


def failed() -> Screen:
    s = selection(3, message="Couldn't change favourites")
    return s


def just_unfavourited() -> Screen:
    """Unfavourited key 5 from the viewer, Back to the page: key 5 is gone, later keys move up one
    slot; the anchor (key 6, the nearest surviving item) takes its slot and the offset is kept."""
    s = _scr("light", 1.0, "F")
    _variant_tag(s)
    y = _detail_header(s, f"{MANY_PHOTOS - 1} photos · {MANY_VIDEOS} videos")
    boxes = _grid(s, y, s.bottom, 40, videos=(3, 9), removed=(5,))
    a = boxes[6]
    s.d.rectangle(a, outline=ANNO, width=px(3))
    s.anchor = a
    L.anno_card(s, ["Outlined: the nearest surviving item takes the removed",
                    "slot; rows above do not move, no jump to the top.",
                    "Count 328 to 327 without restart."], _slab_top("light", 1.0) - px(8))
    s.claims_success = False  # no success toast; the item leaving is the confirmation
    _chrome(s)
    return s


def last_removed() -> Screen:
    s = _scr("light", 1.0, "F")
    _variant_tag(s)
    y = _detail_header(s, None)
    y = L.message(s, y + px(40), "No favourites", "Tap the heart on a photo or video to add it here.")
    s.note((px(16), y + px(10)), "page stays open after the last removal; Back leaves it")
    _chrome(s)
    return s


def back_after_last() -> Screen:
    s = collections("light", 1.0, fav="none")
    s.note((px(16), s.slab_box[1] - px(40)), "returned from the empty page: row removed; offset kept")
    return s


# ---------------------------------------------------------------------------
# Search
# ---------------------------------------------------------------------------
def _search_page(s: Screen, query: str, chips, keyboard: bool, results: int, empty_text=None):
    """Search destination: results above, filter chips, query bar, keyboard (L7 conventions)."""
    bottom = s.keyboard(hint_keys=["beach", "beaches", "beachy"]) if keyboard else s.slab(None, search=True)[1]
    s.ime = keyboard
    bar_h = max(px(52), s.line_h("body") + px(24))
    chip_h = max(px(48), s.line_h("nav") + px(14))
    side = px(8)
    y1 = bottom - px(8)
    y0 = y1 - bar_h
    s.rrect([side, y0, DEVICE_W - side, y1], 24, fill=s.t["ground"], outline=s.t["brand_fill"], width=px(2))
    s.magnifier((side + px(26), (y0 + y1) / 2), px(8), s.t["ink2"])
    s.d.text((side + px(48), (y0 + y1) / 2), query, font=s.font("body"), fill=s.t["ink"], anchor="lm")
    if keyboard:
        qx = side + px(48) + s.d.textlength(query, font=s.font("body"))
        s.d.line([qx + px(2), y0 + px(14), qx + px(2), y1 - px(14)], fill=s.t["brand_fill"], width=px(2))
    cx = DEVICE_W - side - px(28)
    cy = (y0 + y1) / 2
    s.d.line([cx - px(6), cy - px(6), cx + px(6), cy + px(6)], fill=s.t["ink2"], width=px(2))
    s.d.line([cx - px(6), cy + px(6), cx + px(6), cy - px(6)], fill=s.t["ink2"], width=px(2))
    s.target([cx - px(24), cy - px(24), cx + px(24), cy + px(24)], "Clear query")
    s.target([side, y0, cx - px(26), y1], "Search field")
    # filter chips row (selected chips filled with a check mark word)
    f = s.font("nav")
    rows, cur, w = [], [], 0
    for label, on in chips:
        cw = s.d.textlength(label, font=f) + px(28) + (px(18) if on else 0)
        if cur and w + cw > DEVICE_W - px(32):
            rows.append(cur)
            cur, w = [], 0
        cur.append((label, on, cw))
        w += cw + px(8)
    rows.append(cur)
    y = y0 - px(8) - len(rows) * (chip_h + px(6)) + px(6)
    placed = []
    for r in rows:
        x = px(16)
        for label, on, cw in r:
            placed.append((label, on, cw, x, y))
            x += cw + px(8)
        y += chip_h + px(6)
    for label, on, cw, x, yt in placed:
        b = [x, yt, x + cw, yt + chip_h]
        s.rrect(b, 24, fill=s.t["brand_fill"] if on else s.t["surface"])
        tx = b[0] + px(14)
        if on:
            s.d.line([tx, (b[1] + b[3]) / 2, tx + px(4), (b[1] + b[3]) / 2 + px(4), tx + px(11),
                      (b[1] + b[3]) / 2 - px(5)], fill=s.t["on_brand"], width=px(2))
            tx += px(18)
        s.d.text((tx, (b[1] + b[3]) / 2), label, font=f, fill=s.t["on_brand"] if on else s.t["ink"], anchor="lm")
        s.target(b, label + (", selected" if on else ""))
    chips_top = placed[0][4] - px(8)
    s.chips = [c for c, on in chips if on]
    top = L.title(s, "Search") if not keyboard or s.font_scale < 1.5 else s.top + px(8)
    if empty_text:
        L.message(s, top + px(12), empty_text[0], empty_text[1], empty_text[2] if len(empty_text) > 2 else None)
    elif results:
        # Result kinds follow the selected kind chip: Photos -> no video, Videos -> only videos, neither -> mixed.
        selected = {c for c, on in chips if on}
        if "Photos" in selected:
            kinds = ()
        elif "Videos" in selected:
            kinds = tuple(range(results))
        else:
            kinds = (1,)
        _grid(s, top, chips_top, results, cols=4, seed=FAV_SEED + 31, videos=kinds, header=f"{results} results")
        s.result_videos = [k for k, _ in s.items if k in kinds]
    s.status_bar()
    s.gesture_bar()


def search_combined(keyboard=True) -> Screen:
    s = _scr("light", 1.0, "F")
    _variant_tag(s)
    _search_page(s, "beach", [(FAV, True), ("Videos", False), ("Photos", True), ("Date", False),
                               ("Clear filters", False)], keyboard, results=7)
    s.note((DEVICE_W - px(8), s.top + px(60)), "Favourites AND Photos AND 'beach' (explicit chips)")
    return s


def search_no_match() -> Screen:
    s = _scr("dark", 1.0, "F")
    _variant_tag(s)
    _search_page(s, "lighthouse", [(FAV, True), ("Videos", True), ("Date", False), ("Clear filters", False)],
                 False, results=0,
                 empty_text=("No matches", "No favourite videos match 'lighthouse'.", "Clear filters"))
    s.note((px(16), s.top + px(260)), "Clear filters keeps 'lighthouse' (clearFiltersKeepingQuery)")
    return s


# ---------------------------------------------------------------------------
# Loading, error, partial grant, hidden change
# ---------------------------------------------------------------------------
def loading() -> Screen:
    s = _scr("light", 1.0, "F")
    _variant_tag(s)
    y = _detail_header(s, None)
    L.loading_arc(s, y + px(8), 0.4, "Finding your favourites")
    s.note((px(16), y + px(80)), "held sphere + plain text; no count until known; no stale grid")
    _chrome(s)
    return s


def error() -> Screen:
    s = _scr("dark", 1.0, "F")
    _variant_tag(s)
    y = _detail_header(s, None)
    L.message(s, y + px(24), "Couldn't load your favourites", "Your photos are not changed.", "Try again")
    _chrome(s)
    return s


def partial_grant() -> Screen:
    s = collections("light", 1.0, fav="partial")
    s.note((px(16), s.slab_box[1] - px(40)), "Favourites strip = authorized favourites only; genuine 2-item strip")
    return s


def hidden_change() -> Screen:
    s = collections("dark", 1.0, fav="hidden-change")
    s.note((px(16), s.slab_box[1] - px(40)), "album hidden: its 6 favourites leave count and strip; no stale cover")
    return s


# ---------------------------------------------------------------------------
# Accessibility
# ---------------------------------------------------------------------------
def talkback_detail() -> Screen:
    s = detail("light", 1.0)
    order = [((px(28), s.top + px(28)), "Back"), ((DEVICE_W - px(132), s.top + px(28)), "Search in Favourites"),
             ((DEVICE_W - px(80), s.top + px(28)), "View"), ((DEVICE_W - px(28), s.top + px(28)), "More options")]
    for xy, lab in order:
        s.focus_order((xy[0] - px(14), xy[1] - px(18)), lab)
    tb = s.title_box
    s.focus_order((tb[0] - px(6), tb[1] + px(6)), "Favourites, heading, 328 photos, 14 videos")
    first = s.items[0][1]
    s.focus_order((first[0] + px(14), first[1] + px(14)), "Photo, 14 November 2026, favourite")
    s.note((px(16), first[3] + px(6)), "tiles read as kind, date, 'favourite'; videos add duration")
    return s


# ---------------------------------------------------------------------------
# Tables
# ---------------------------------------------------------------------------
NAV_ROWS = [
    ["Open Favourites (final, F)", "2", "Slab Collections > Favourites row > page (H1, A2). Row is the first "
     "Collections row, above named and category rows."],
    ["Open Favourites (transitional, T)", "2", "Slab Collections (opens Albums today, MainActivity.kt:3877-3912) "
     "> pinned Favourites card > page (A1). Collections has no Favourites row in T."],
    ["Open an item", "+1", "Page tile > existing viewer (C1). Back returns to the page at the same offset."],
    ["Unfavourite in the viewer", "+2", "Heart (C1) > Android consent Allow (C2). Back to the page: item gone, "
     "anchor kept (C6)."],
    ["Unfavourite a set", "long-press + 2", "Long-press a tile (Select also first in More, B3) > Unfavourite (C3) > "
     "Allow. Deny or Back: unchanged, still selected (C4)."],
    ["Filter search to favourites", "slab sphere + 1", "Search > Favourites chip (D1). Combines with Photos/Videos, "
     "Date, people and text by AND; Clear filters keeps the query (D3)."],
    ["Search inside Favourites", "+1", "Page header Search (B2) scopes to this page, as in any album (L7)."],
    ["Leave the empty page", "Back", "Last item removed: page shows No favourites (C7); Back > Collections without "
     "the row (C8)."],
]

STATE_ROWS = [
    ["No favourites", "A3 (F), A4 (T)", "Entry absent in both variants; nothing added elsewhere."],
    ["One photo", "B1", "Normal page, single tile, count '1 photo'."],
    ["Video only", "A5, A6", "Strip shows the video frames with duration; if no frame is decodable the row says so in "
     "text (no fake thumbnail)."],
    ["Many", "H1, H2, B2, A1, A2", "Strip 4 latest at real shape; page grid with month headers."],
    ["Detail chrome", "B2-B5", "Back, Search, View, More (Select first); View sheet = sort + grid size."],
    ["Viewer toggle", "C1, C2", "Filled heart = favourite; Android consent; nothing changes before Allow."],
    ["Selection toggle", "C3", "All selected are favourites, so the action reads Unfavourite."],
    ["Cancellation", "C4", "Deny/Back: same selection, no message, no change."],
    ["Failure", "C5", "One message above the slab; state unchanged; no success claim."],
    ["Just unfavourited", "C6", "Item leaves after success; nearest surviving item takes its slot, offset kept; "
     "count -1."],
    ["Last item removed", "C7, C8", "Empty page with Back; row gone on return."],
    ["Search combined / keyboard", "D1, D2", "Favourites chip AND other chips AND text; IME open (D1) and closed (D2)."],
    ["Search no matches", "D3", "Plain message + Clear filters (keeps query)."],
    ["Loading / error / retry", "E1, E2", "Held sphere + text; error with one 48 dp Try again."],
    ["Partial grant", "E3", "Only authorized favourites counted and shown."],
    ["Hidden-album change", "E4", "Favourites in a hidden album leave count and strip immediately."],
    ["Dark / 200 %", "H2, A2, B4, E5, F2", "Title on its own line; rows never under the slab."],
    ["TalkBack / 48 dp / insets", "F1, all", "Dashed boxes are effective targets; numbered dots are focus order."],
]

SOURCE_ROWS = [
    ["Favourite flag read", "MediaStore IS_FAVORITE into each record (isFavorite, favoriteKnown)",
     "featuremedia/MicroWarmMediaSource.kt:130,152,178-179; ArchiveLogic.kt:64-66"],
    ["Viewer heart", "createFavoriteRequest, override on RESULT_OK only, Toast on exception; selected semantics; "
     "labels Add to / Remove from favourites", "GalleryViewer.kt:314-323, 1077-1106"],
    ["Selection favourite", "createFavoriteRequest for the set; value = !all favourite; refresh on OK; "
     "'Couldn't change favourites' on exception; API 30+ only", "MainActivity.kt:2786-2797, 3034-3070, 3846-3850"],
    ["Album card layout", "square cover, radius 20 dp, title + 'n photos · n videos', one TalkBack node",
     "featurealbums/AtlasAlbumsScreen.kt:72-82, 92-150; AtlasTokens.kt:152-153"],
    ["Albums grid", "Adaptive 96 dp, 12 dp gaps, header Search, Sort, More", "AtlasAlbumsScreen.kt:304-353, 505-520"],
    ["Pinned albums", "Camera, Screenshots, Black and white pinned by title; never move",
     "featurealbums/AlbumCatalog.kt:285-290"],
    ["Search facets", "LocalSearchFacets (kind, albums, people, date); clearFiltersKeepingQuery; no favourite facet "
     "yet", "featuresearch/LocalFacetedSearch.kt:31-67"],
    ["Hidden albums", "HiddenAlbums.filterPhotos off-main projection shared by Photos", "featurealbums/HiddenAlbums.kt:11; "
     "MainActivity.kt:845-898"],
    ["Favourite moments story", "Stories already use the flag", "featurestories/StoryPlanner.kt:159"],
    ["Rows and slab", "collection_row, slab, square grid, viewer, message, loading arc (reused, not edited)",
     "tools/design/lapis_screens.py, lapis_kit.py"],
]

REFERENCE_ROWS = [
    ["Samsung parity spec, viewer row (docs/product/SAMSUNG_PARITY_SPEC.md:38, read 2026-11-30)",
     "Favourite uses MediaStore.createFavoriteRequest (Android consent).",
     "Unchanged: the same consent from viewer and selection; no private favourite list."],
    ["Parity matrix Q/X4 (docs/product/PARITY_ROUND3_FEATURES.md:75)",
     "Favourites row listed as missing in Collections.", "This unit's proposal: first Collections row (F) / pinned "
     "Albums card (T)."],
    ["Quiet Frame 5 and 7 (docs/design/QUIET_FRAME.md:23-25)",
     "Collections rows show a strip of latest photos at real shapes, name, count, latest date.",
     "Favourites row uses the same row; no cover tile, no circle."],
    ["One Atlas page rules (docs/design/ONE_ATLAS.md:62-66)",
     "Back arrow, at most two icons, then More; Select first in More; one snackbar above the slab.",
     "Detail page: Search + View + More; failure message above the slab (runtime still uses Toast today)."],
    ["Atlas album pages today", "Album grid page, viewer, long-press selection.",
     "Favourites reuses them; only the data source (virtual route) differs. Exact positions are an Atlas "
     "proposal, not claimed Samsung positioning."],
]

TOKEN_ROWS = [
    ["Page ground / surface", "ground #FFFFFF / #000000; surface #F2F3F8 / #14152A", "Quiet Frame v3"],
    ["Title 'Favourites' / 'Collections'", "Funnel Display 700, 38/44 sp, brand_text", "ROLES title"],
    ["Row name / count line", "Funnel Sans 600 18/24 sp; 400 14/20 sp ink2", "ROLES section / secondary"],
    ["Album card name / summary", "Funnel Sans 600 14/20; 400 14/20 ink2", "ROLES nav / secondary"],
    ["Slab, chips selected, Try again", "brand_fill #2639C9 / #3448E0, on_brand", "Quiet Frame v3"],
    ["Viewer slab / favourite heart", "#3448E0 slab; filled heart AtlasTokens Viewer.Favourite (= Dark.BrandText "
     "#8C9BFF)", "AtlasTokens.kt:77"],
    ["Message host", "inverse surface, one line, above slab", "ONE-2 #1210 (shared part)"],
    ["Strip / cover radius", "8 dp strip items; 20 dp album covers", "lapis_screens.strip; AtlasTokens Radii.Cover"],
]

MOCK_VS_RUNTIME = [
    ["Pixel geometry and spacing", "Mockup (this sheet)", "Hosted emulator renders on the exact #1189 head"],
    ["Insets 29/16 dp, IME 324 dp", "Assumed (FIND-5 / CI IME)", "Measured on emulator/S24+ in #1189"],
    ["Consent dialog", "Schematic; wording and look belong to Android", "Real system dialog in the journey test"],
    ["Snackbar message host", "Proposed per ONE_ATLAS; main uses Toast", "ONE-2 #1210 host or existing Toast until "
     "then; never a success claim"],
    ["Counts, strip contents, hidden/grant refresh", "Illustrative numbers", "JVM tests on the authorized projection "
     "(#1189 Proof)"],
    ["Video-frame strip", "Drawn as gradients with a duration badge", "Real decoded frames or the text fallback"],
]


# ---------------------------------------------------------------------------
# Board
# ---------------------------------------------------------------------------
def build(fonts: Fonts) -> Board:
    global FONTS
    FONTS = fonts
    b = Board(fonts, "fav1-1189")
    b.header("FAV-1 · Favourites collection, page and search filter",
             f"Synthetic pre-build evidence for #1189 (unit #1283) · source pointers from main {MAIN_SHA}", [
                 "Every device frame is 1080 × 2340 px (384 × 832 dp at 2.8125). Light/dark and 100 %/200 % as labelled.",
                 f"Insets are assumptions: status {STATUS_DP} dp, gesture {NAV_DP} dp, keyboard {IME_DP} dp (CI IME).",
                 "Variant T = transitional (L5 #658 absent): pinned card in Albums. Variant F = final: first "
                 "Collections row. No frame shows both.",
                 "Synthetic gradients only. Proposal, not Android proof; no Design: PASS is claimed here.",
             ])
    heroes = [
        Panel("H1", "Collections · Favourites first · light · 100 %",
              "Variant F. Favourites row: name, count, latest date, four latest favourites at real shape (one "
              "video with duration). Two taps from the slab.", collections("light", 1.0, focus=True)),
        Panel("H2", "Favourites page · dark · 200 %",
              "Normal album page: Back, Search, View, More; title on its own line so it fits at 200 %; square grid "
              "with month header; slab unchanged.", detail("dark", 2.0)),
    ]
    b.heroes(heroes, [
        "Magenta is annotation, never UI. Dashed boxes are effective touch targets with their size in dp.",
        "Numbered dots give the TalkBack order.",
        "The top-right magenta tag on each frame names its navigation variant (T or F).",
        "Favourites is virtual: it is the set of accessible items whose Android favourite flag is set. A real "
        "folder literally named Favourites stays a normal album (A1, fourth card in the second row).",
        "Nothing here adds a confirmation, explanation banner or new tab.",
    ])
    entry = [
        Panel("A1", "Albums with pinned card (T)", "Transitional: virtual Favourites card first, existing card "
              "layout; the folder named Favourites is a separate normal album.", albums_transitional()),
        Panel("A2", "Collections (F) · dark", "Final: Favourites first row; other rows as L5.",
              collections("dark", 1.0)),
        Panel("A3", "No favourites (F)", "Row absent; nothing else moves in.", collections("light", 1.0, "none")),
        Panel("A4", "No favourites (T)", "Pinned card absent; Albums unchanged.",
              albums_transitional(with_fav=False)),
        Panel("A5", "Video only (F)", "Two video frames at real shape with durations.",
              collections("light", 1.0, "video")),
        Panel("A6", "Video only, no frame (F)", "Text fallback in the strip slot; no fake thumbnail.",
              collections("light", 1.0, "video-fallback")),
    ]
    detail_p = [
        Panel("B1", "One photo", "Single tile, count '1 photo'.", detail_one()),
        Panel("B2", "Many · light", "Header Back, Search, View, More; 4-column grid.", detail("light", 1.0)),
        Panel("B3", "More menu", "Select first; nothing else that is a place or Settings.", detail_more_menu()),
        Panel("B4", "Many · light · 200 %", "Title on its own line; icons keep 48 dp.", detail("light", 2.0)),
        Panel("B5", "View sheet", "Sort and grid size, as in any album.", detail_view_sheet()),
    ]
    toggles = [
        Panel("C1", "Viewer heart", "Filled heart = favourite, read as selected.", viewer_fav("on")),
        Panel("C2", "Android consent", "Platform dialog; nothing changes before Allow.", consent("viewer")),
        Panel("C3", "Selection", "All 3 are favourites, so the action is Unfavourite.", selection(3)),
        Panel("C4", "Cancelled", "Deny/Back: unchanged, still selected, no message.", cancelled()),
        Panel("C5", "Failure", "One message above the bar; state unchanged; no success claim.", failed()),
        Panel("C6", "Just unfavourited", "Item gone after success; offset kept; count 327.", just_unfavourited()),
        Panel("C7", "Last item removed", "Page stays with No favourites and Back.", last_removed()),
        Panel("C8", "Back from empty page", "Collections without the row, same offset.", back_after_last()),
    ]
    search = [
        Panel("D1", "Search · keyboard", "Favourites chip AND Photos AND 'beach'; IME open.", search_combined(True)),
        Panel("D2", "Search · results", "IME closed; 7 matches; slab back.", search_combined(False)),
        Panel("D3", "No matches · dark", "Clear filters keeps the query.", search_no_match()),
    ]
    states = [
        Panel("E1", "Loading", "Held sphere and plain text.", loading()),
        Panel("E2", "Error · dark", "One 48 dp Try again.", error()),
        Panel("E3", "Partial grant", "Only selected-photos favourites.", partial_grant()),
        Panel("E4", "Hidden album change · dark", "Count and strip drop hidden items.", hidden_change()),
        Panel("E5", "Collections · dark · 200 %", "Row wraps; nothing under the slab.", collections("dark", 2.0)),
    ]
    a11y = [
        Panel("F1", "TalkBack and targets", "Back, Search, View, More, heading with counts, then tiles.",
              talkback_detail()),
        Panel("F2", "Albums (T) · dark · 200 %", "Pinned card wraps its two lines; rows stop above the slab.",
              albums_transitional("dark", 2.0)),
    ]
    b.grid("A · Entry: transitional and final variants", entry, cols=6, scale=0.5)
    b.grid("B · Favourites page", detail_p, cols=5, scale=0.5)
    b.grid("C · Mark and unmark", toggles, cols=6, scale=0.5)
    b.grid("D · Search filter", search, cols=5, scale=0.5)
    b.grid("E · Loading, error, access changes", states, cols=5, scale=0.5)
    b.grid("F · Accessibility and 200 %", a11y, cols=5, scale=0.5)
    b.generated_screens = [p.screen for p in heroes + entry + detail_p + toggles + search + states + a11y]
    b.table("Navigation and taps", ["Goal", "Taps", "Path (panel)"], NAV_ROWS, [0.22, 0.1, 0.68])
    b.table("State matrix", ["State", "Panels", "Rule shown"], STATE_ROWS, [0.2, 0.16, 0.64])
    b.table(f"Source pointers on main {MAIN_SHA}", ["What", "Behaviour on main", "Source"], SOURCE_ROWS,
            [0.16, 0.48, 0.36], "Line numbers are on main " + MAIN_SHA + "; the #1189 build re-reads them.")
    b.table("Observed reference → Atlas proposal".replace("→", "to"),
            ["Source (read 2026-11-30)", "Observed convention", "Atlas adaptation"], REFERENCE_ROWS,
            [0.3, 0.32, 0.38], "No Samsung screenshots or private archive material were used.")
    b.table("Token and type mapping", ["Element", "Token / type", "Defined in"], TOKEN_ROWS, [0.26, 0.48, 0.26])
    b.table("Mockup versus runtime", ["Item", "This sheet", "Proven later by"], MOCK_VS_RUNTIME, [0.26, 0.34, 0.4])
    b.notes("Open questions for the independent design Review", [
        "Viewer heart contrast (C1): main tints the filled heart AtlasTokens Viewer.Favourite = #8C9BFF on the "
        "#3448E0 action slab, 2.6:1, below the 3:1 non-text minimum. The filled shape and TalkBack 'selected' carry the "
        "state, but Review should decide whether #1189 switches the filled heart to white (6.7:1) or leaves it to "
        "ONE-8 #1224.",
        "Failure message (C5): ONE_ATLAS asks for one snackbar above the slab; main still uses a Toast. #1189 may keep "
        "the Toast until ONE-2 #1210 ships the shared host; either way no success message is shown.",
        "Selection label (C3): this sheet names the action 'Unfavourite' when every selected item is a favourite; "
        "ONE-1 #1208 owns final wording.",
    ])
    b.notes("Obligations that stay with #1189", [
        "Independent brief-bound design preflight PASS on this sheet before any implementation.",
        "Typed virtual route distinct from any physical volume/path, including a folder named Favourites (JVM test).",
        "Authorized visible Pictures projection only: counts, strip and page refresh on grant change, hidden-album "
        "change and external favourite changes; no fallback to unrestricted records.",
        "Hosted exact-head Android renders (light/dark, 200 %, keyboard) and the emulator journey in the #1189 Proof.",
    ])
    b.footer(f"Generated by tools/design/fav1_preflight.py · synthetic only · source pointers from main {MAIN_SHA} · "
             "not a device capture")
    return b


# ---------------------------------------------------------------------------
# Invariants
# ---------------------------------------------------------------------------
def _source_is_safe() -> None:
    tree = ast.parse(Path(__file__).read_text(encoding="utf-8"))
    forbidden = {"glob", "rglob", "iterdir", "walk", "scandir", "urlopen"}
    for node in ast.walk(tree):
        if isinstance(node, ast.Call):
            if isinstance(node.func, ast.Attribute) and getattr(node.func.value, "id", "") == "ast":
                continue
            name = getattr(node.func, "attr", getattr(node.func, "id", ""))
            if name in forbidden:
                raise AssertionError(f"synthetic-source safety: forbidden reader {name}()")


def validate(board: Board, image: Image.Image) -> list[str]:
    _source_is_safe()
    problems = []
    if image.width != BOARD_W or image.height <= DEVICE_H:
        problems.append(f"invalid sheet bounds {image.size}")
    if tuple(board.panel_codes) != PANELS:
        problems.append(f"panel order {tuple(board.panel_codes)} != {PANELS}")
    for code, screen in zip(board.panel_codes, board.generated_screens):
        if screen.img.size != (DEVICE_W, DEVICE_H):
            problems.append(f"{code}: device frame {screen.img.size}")
        fav_row = any(n == FAV for n, _ in screen.rows)
        virtual_card = any(v for _, v in screen.album_cards)
        if fav_row and virtual_card:
            problems.append(f"{code}: both navigation variants in one frame")
        if screen.variant == "T" and fav_row:
            problems.append(f"{code}: transitional frame draws a Favourites Collections row")
        if screen.variant == "F" and virtual_card:
            problems.append(f"{code}: final frame draws the pinned Albums card")
        if screen.rows and screen.rows[0][0] != FAV and fav_row:
            problems.append(f"{code}: Favourites is not the first Collections row")
        slab = getattr(screen, "slab_box", None)
        if slab:
            for name, box in screen.rows:
                if box[3] > slab[1]:
                    problems.append(f"{code}: row {name} reaches under the slab")
            anchor = getattr(screen, "anchor", None)
            if anchor and anchor[3] > slab[1]:
                problems.append(f"{code}: scroll anchor hidden under the slab")
        title = getattr(screen, "title_box", None)
        if title and title[2] > DEVICE_W - px(16):
            problems.append(f"{code}: title runs off the frame")
        icons = [t.box for t in screen.targets if t.label in ("Search albums", "Sort", "More options")]
        if title and icons and screen.album_cards and title[2] > min(b[0] for b in icons):
            problems.append(f"{code}: Albums title runs under the header icons")
        if screen.claims_success:
            problems.append(f"{code}: a success message is drawn")
        for t in screen.targets:
            x0, y0, x1, y1 = t.box
            if x0 < 0 or y0 < 0 or x1 > DEVICE_W or y1 > DEVICE_H:
                problems.append(f"{code}: target outside frame: {t.label} {t.box}")
            if min(x1 - x0, y1 - y0) < px(48) - 1:
                problems.append(f"{code}: target below 48 dp: {t.label}")
        if len([i for i in screen.header_icons if i not in ("Back", "More options")]) > 2:
            problems.append(f"{code}: more than two header icons before More")
    codes = dict(zip(board.panel_codes, board.generated_screens))
    if any(n == FAV for n, _ in codes["A3"].rows) or any(v for _, v in codes["A4"].album_cards):
        problems.append("no-favourites frames still show an entry")
    if codes["C5"].messages != ["Couldn't change favourites"]:
        problems.append("failure frame must show exactly the failure message")
    if codes["C4"].messages:
        problems.append("cancelled frame must show no message")
    c6_keys = [k for k, _ in codes["C6"].items]
    if 5 in c6_keys or 6 not in c6_keys:
        problems.append("just-unfavourited frame must drop key 5 and keep its neighbour")
    if codes["B3"].menu[:1] != ["Select"]:
        problems.append("Select must be first in the page More menu")
    for code in ("D1", "D2"):
        chips = getattr(codes[code], "chips", [])
        if FAV not in chips:
            problems.append(f"{code}: search frame lacks the explicit Favourites filter")
        if "Photos" in chips and getattr(codes[code], "result_videos", None) != []:
            problems.append(f"{code}: Photos filter selected but a video result is drawn")
        if not codes[code].items:
            problems.append(f"{code}: no results drawn")
    if [n for n, v in codes["A1"].album_cards if v] != [FAV] or codes["A1"].album_cards[0] != (FAV, True):
        problems.append("A1 must pin exactly one virtual Favourites card first")
    if (FAV, False) not in codes["A1"].album_cards:
        problems.append("A1 must also show the physical folder named Favourites as a normal album")
    return problems


def save(image: Image.Image, path: Path) -> None:
    image.quantize(colors=256, method=Image.Quantize.MEDIANCUT, dither=Image.Dither.NONE).save(path, optimize=True)


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--font-dir")
    ap.add_argument("--allow-fallback-font", action="store_true")
    ap.add_argument("--out", default=str(OUT))
    ap.add_argument("--check", action="store_true", help="render in memory and run every invariant")
    args = ap.parse_args(argv)
    src = find_fonts(args.font_dir, REPO, args.allow_fallback_font or args.check)
    board = build(Fonts(src))
    image = board.render()
    problems = validate(board, image)
    if problems:
        for p in problems:
            print("FAIL", p)
        return 1
    if args.check:
        print(f"OK: {FILE} {image.width}x{image.height}; {board.frames_checked} frames; invariants passed")
        return 0
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    if src.fallback:
        from PIL import ImageDraw
        ImageDraw.Draw(image).text((40, 8), "FALLBACK FONT · LAYOUT SMOKE RUN · NOT FOR REVIEW",
                                   font=board.fonts.get("sans", 700, 40), fill="#E0007A")
    path = out / FILE
    save(image, path)
    # Dedicated manifest (#1283 Touches): the shared preflight manifest.json is left untouched.
    manifest = out / MANIFEST
    man = {"boards": {}}
    man["boards"][KEY] = {
        "file": FILE,
        "size": list(image.size),
        "sha256": hashlib.sha256(path.read_bytes()).hexdigest(),
        "device_frames": board.frames_checked,
        "device_frame_px": [1080, 2340],
        "panels": board.panel_codes,
        "generator": "tools/design/fav1_preflight.py",
        "unit": ISSUE + "1283",
        "parent": ISSUE + "1189",
        "source_pointers_main": MAIN_SHA,
        "binary_status": f"rendered with {src.describe()}; Pillow {__import__('PIL').__version__}",
        "font_sha256": {f: hashlib.sha256((src.directory / f).read_bytes()).hexdigest()
                        for f in ("funnel_display.ttf", "funnel_sans.ttf")} if src.directory else None,
        "synthetic_only": True,
    }
    manifest.write_text(json.dumps(man, indent=2) + "\n")
    print(f"wrote {path} {image.size} frames={board.frames_checked}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
