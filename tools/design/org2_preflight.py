#!/usr/bin/env python3
"""Render the ORG-2 synthetic design-preflight sheet (atlas-gallery #1568, goal #1564).

    python3 tools/design/org2_preflight.py              # render with the bundled Funnel fonts
    python3 tools/design/org2_preflight.py --check      # render in memory and run every invariant

ORG-2 puts albums that never copy a file on screen: an Albums home with two
sections (Albums, then Folders), one Add to album sheet from the selection bar
and the viewer, an album page with Remove, Rename and Delete (Undo, no dialog),
an honest line for members that are not on the phone, and "In albums" in Details.
It reuses the approved One Atlas / Quiet Frame parts drawn by the FAV-1 sheet
(``fav1_preflight``): header, album card, square grid, selection top, message line.

Everything drawn is synthetic: deterministic gradients from ``Screen.photo``.
No picture, MediaStore, network or app source file is read at render time.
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

import fav1_preflight as F  # noqa: E402
import lapis_screens as L  # noqa: E402
from lapis_board import BOARD_W, Board, Panel  # noqa: E402
from lapis_kit import (  # noqa: E402
    DEVICE_H,
    DEVICE_W,
    IME_DP,
    NAV_DP,
    STATUS_DP,
    VIEWER_SLAB,
    Fonts,
    Screen,
    find_fonts,
    px,
)

REPO = HERE.parent.parent
OUT = REPO / "docs/design/lapis/preflight"
FILE = "org2-1568.png"
MANIFEST = "org2-1568-manifest.json"
KEY = "org2_1568"
MAIN_SHA = "ad20afc"  # atlas-gallery main read for the source pointers
ISSUE = "https://github.com/LPStruiksma/atlas-gallery/issues/"
PANELS = ("H1", "H2",
          "A1", "A2", "A3", "A4", "A5",
          "B1", "B2", "B3", "B4", "B5", "B6", "B7",
          "C1", "C2", "C3", "C4", "C5", "C6", "C7", "C8",
          "D1", "D2", "D3", "D4", "D5", "D6")

# The only words this unit adds (brief "Copy"); everything drawn must come from here or main.
VOCAB = ("Albums", "Folders", "New album", "Add to album", "Remove from album", "Rename album", "Delete album",
         "Move to folder", "Copy to folder", "In albums")
SHEET_FOLDER_ROWS = (("Move to folder", "Moves the file"), ("Copy to folder", "Makes a second file"))

# Fictional albums (lists, no files of their own) and folders (real files on the phone).
ALBUMS = [
    ("Honeymoon", "84 photos and 2 videos", 11),
    ("Best of 2026", "1.204 photos and 31 videos", 12),
    ("ChatGPT uploads", "57 photos", 13),
]
FOLDERS = [
    ("Camera", "2.140 photos and 96 videos", 301),
    ("Screenshots", "412 photos", 302),
    ("WhatsApp Images", "3.906 photos", 303),
    ("Download", "220 photos", 304),
    ("Dunes", "38 photos and 2 videos", 305),
    ("Family", "220 photos", 306),
]
LONG_ALBUMS = [
    ("Summer holiday in the north of Portugal with everyone", "312 photos and 14 videos", 21),
    ("Receipts", "48 photos", 22),
    ("Garden before and after the big renovation", "96 photos", 23),
    ("Bikes", "17 photos", 24),
    ("Noor first year, every month", "640 photos and 52 videos", 25),
    ("Ideas", "9 photos", 26),
]
FIFTY = [f"Album {i:02d}" for i in range(1, 51)]
FONTS = F.FONTS


# ---------------------------------------------------------------------------
# Helpers
# ---------------------------------------------------------------------------
def _scr(theme="light", scale=1.0, viewer=False) -> Screen:
    s = F._scr(theme, scale, "F", viewer)
    s.sections = []  # section titles drawn on the Albums home
    s.sheet_rows = []  # rows of the Add to album sheet, in order
    s.sheet_albums = []
    s.texts = []  # every UI string this sheet adds, for the vocabulary check
    s.cut_cards = []  # card texts that would be cut at large text (must stay empty)
    return s


def _say(s: Screen, text: str) -> str:
    s.texts.append(text)
    return text


def _section_title(s: Screen, y: int, text: str) -> int:
    s.text((px(18), y), _say(s, text), "section")
    s.sections.append(text)
    return y + s.line_h("section") + px(10)


def _album_card(s: Screen, x, y, w, name, line2, seed) -> int:
    """Approved card (square cover, 20 dp radius); the count in words may take two lines."""
    s.photo((x, y, x + w, y + w), seed, radius_dp=20)
    ty = y + w + px(6)
    f = s.font("nav")
    large = s.font_scale >= 1.5
    if large:
        # Large text: two columns, name may take two lines, count three; nothing is cut.
        ty = s.wrap(x, ty, name, w, "nav", fill=s.t["ink"], max_lines=2)
        ty = s.wrap(x, ty, line2, w, "secondary", fill=s.t["ink2"], max_lines=3)
        s.cut_cards.extend(t for t, role, lines in ((name, "nav", 2), (line2, "secondary", 3))
                           if not _fits(s, t, role, w, lines))
    else:
        s.d.text((x, ty), L._fit(s, name, f, w), font=f, fill=s.t["ink"])
        ty += s.line_h("nav")
        ty = s.wrap(x, ty, line2, w, "secondary", fill=s.t["ink2"], max_lines=2)
    s.target([x, y, x + w, ty], f"{name}, {line2}", actual=False)
    s.album_cards.append((name, False))
    return ty


def _fits(s: Screen, text: str, role: str, w: int, max_lines: int) -> bool:
    """True when greedy word wrap at ``w`` needs no more than ``max_lines`` lines."""
    f = s.font(role)
    lines, line = 1, ""
    for word in text.split():
        t = (line + " " + word).strip()
        if s.d.textlength(t, font=f) <= w or not line:
            if s.d.textlength(word, font=f) > w:
                return False
            line = t
        else:
            lines += 1
            line = word
    return lines <= max_lines


def _cards(s: Screen, y: int, cards, y_end: int, new_first=False) -> tuple[int, int]:
    """Album cards in the approved style (3 columns, 12 dp gaps). Returns (bottom, cards not drawn)."""
    cols, gutter, gap = (2 if s.font_scale >= 1.5 else 3), px(18), px(12)
    w = (DEVICE_W - 2 * gutter - gap * (cols - 1)) // cols
    items = ([("New album", "", None)] if new_first else []) + list(cards)
    i = 0
    while i < len(items):
        row = items[i:i + cols]
        probe = [_album_card(_scr(s.theme, s.font_scale), 0, y, w, n, l2 or " ", sd or 1) for n, l2, sd in row]
        if max(probe) > y_end:
            return y, len(items) - i
        rb = 0
        for c, (n, l2, sd) in enumerate(row):
            x = gutter + c * (w + gap)
            if sd is None:  # New album card: outlined square with a plus, name below
                s.rrect([x, y, x + w, y + w], 20, outline=s.t["brand_fill"], width=px(2))
                cx, cy = x + w // 2, y + w // 2
                s.d.line([cx - px(12), cy, cx + px(12), cy], fill=s.t["brand_fill"], width=px(3))
                s.d.line([cx, cy - px(12), cx, cy + px(12)], fill=s.t["brand_fill"], width=px(3))
                ty = y + w + px(6)
                s.d.text((x, ty), _say(s, "New album"), font=s.font("nav"), fill=s.t["brand_text"])
                ty += s.line_h("nav")
                s.target([x, y, x + w, ty], "New album")
                rb = max(rb, ty)
            else:
                rb = max(rb, _album_card(s, x, y, w, n, l2, sd))
        y = rb + px(16)
        i += cols
    return y, 0


def _albums_home(theme="light", scale=1.0, albums=ALBUMS, folders=FOLDERS, count_note=None) -> Screen:
    s = _scr(theme, scale)
    y = F._albums_header(s)
    slab_top = F._slab_top(theme, scale)
    y = _section_title(s, y, "Albums")
    y, left = _cards(s, y, albums, slab_top - px(8), new_first=not albums)
    if left:
        s.note((px(8), slab_top - px(22)), f"{left} more album(s) by scrolling")
        F._chrome(s)
        return s
    if count_note:
        s.note((px(18), y - px(12)), count_note)
    if y + s.line_h("section") + px(60) < slab_top:
        y = _section_title(s, y + px(4), "Folders")
        y, left = _cards(s, y, folders, slab_top - px(8))
        if left:
            s.note((px(8), slab_top - px(22)), f"{left} more folder(s) by scrolling; unchanged from today")
    else:
        s.note((px(8), slab_top - px(22)), "Folders section follows by scrolling")
    F._chrome(s)
    return s


def _menu(s: Screen, items, anchor_right=True, y0=None, width_dp=232, dark_surface=None) -> list[str]:
    """Popup menu below the header More (actions only, ONE-3)."""
    w = px(width_dp)
    x1 = DEVICE_W - px(8)
    x0 = x1 - w
    y0 = y0 if y0 is not None else s.top + px(12)
    heights = []
    for label, sub in items:
        h = px(48) if not sub else max(px(56), s.line_h("body") + s.line_h("secondary") + px(16))
        heights.append(h)
    y1 = y0 + px(8) * 2 + sum(heights)
    s.d.rounded_rectangle([x0 + px(2), y0 + px(3), x1 + px(2), y1 + px(3)], radius=px(8), fill=(0, 0, 0, 40))
    s.rrect([x0, y0, x1, y1], 8, fill=dark_surface or s.t["surface"])
    ink = "#E8E9F0" if dark_surface else s.t["ink"]
    ink2 = "#B4B7C8" if dark_surface else s.t["ink2"]
    s.targets = [t for t in s.targets if t.label not in {"More options", "View", "Sort", "Search albums",
                                                        "Search in album"}]
    yy = y0 + px(8)
    drawn = []
    for (label, sub), h in zip(items, heights):
        if sub:
            s.d.text((x0 + px(16), yy + px(8)), _say(s, label), font=s.font("body"), fill=ink)
            s.d.text((x0 + px(16), yy + px(8) + s.line_h("body")), _say(s, sub), font=s.font("secondary"), fill=ink2)
        else:
            s.d.text((x0 + px(16), yy + h // 2), _say(s, label), font=s.font("body"), fill=ink, anchor="lm")
        s.target([x0, yy, x1, yy + h], label)
        drawn.append(label)
        yy += h
    s.menu = drawn
    return drawn


def _album_header(s: Screen, name: str, count_line: str | None) -> int:
    """Album page header: Back, Search, View, More; title on its own line (fits at 200 %)."""
    iy = s.top + px(28)
    F._back_arrow(s, px(28), iy)
    s.target([px(4), iy - px(24), px(52), iy + px(24)], "Back")
    s.header_icons.append("Back")
    xs = [DEVICE_W - px(28), DEVICE_W - px(80), DEVICE_W - px(132)]
    F._more_dots(s, xs[0], iy)
    F._icon_target(s, xs[0], iy, "More options")
    F._view_glyph(s, xs[1], iy)
    F._icon_target(s, xs[1], iy, "View")
    s.magnifier((xs[2], iy), px(8), s.t["ink"])
    F._icon_target(s, xs[2], iy, "Search in album")
    y = iy + px(32)
    y = s.wrap(px(16), y, name, DEVICE_W - px(32), "title", fill=s.t["brand_text"], max_lines=2)
    s.title_box = (px(16), iy + px(32), DEVICE_W - px(16), y)
    if count_line:
        y = s.wrap(px(16), y + px(2), count_line, DEVICE_W - px(32), "secondary", fill=s.t["ink2"])
    return y + px(10)


def _gap_line(s: Screen, y: int, text: str) -> int:
    """One quiet sentence after the last tile: no banner, no icon."""
    return s.wrap(px(16), y + px(14), _say(s, text), DEVICE_W - px(32), "secondary", fill=s.t["ink2"])


def album_page(theme="light", scale=1.0, name="Honeymoon", count="84 photos and 2 videos", n=86, gap=None,
               videos=(3, 9), selected=None, empty=False) -> Screen:
    s = _scr(theme, scale)
    y = _album_header(s, name, count if not empty else None)
    slab_top = F._slab_top(theme, scale)
    if empty:
        y = L.message(s, y + px(40), _say(s, "No photos yet"),
                      _say(s, "Select photos anywhere and choose Add to album."))
        F._chrome(s)
        return s
    limit = slab_top - px(8)
    if gap:
        # Show the end of the album: the last rows, then the line.
        boxes = F._grid(s, y, limit - px(56), n if n < 24 else 20, videos=videos, header=None, seed=11,
                        selected=selected)
        last = max(b[3] for b in boxes.values())
        _gap_line(s, last, gap)
        s.note((DEVICE_W - px(8), y - px(4)), "scrolled to the end of the album")
    else:
        F._grid(s, y, limit, n, videos=videos, header="November 2026", seed=11, selected=selected)
    F._chrome(s)
    return s


def _scrim(s: Screen, sheet_top: int) -> None:
    s.d.rectangle([0, 0, DEVICE_W, sheet_top], fill=(0, 0, 0, 90))
    s.targets = []
    s.header_icons = []


def _sheet_row(s: Screen, y: int, label: str, sub: str | None, seed: int | None, brand=False) -> int:
    h = max(px(56), (s.line_h("body") + (s.line_h("secondary") if sub else 0)) + px(16))
    x = px(16)
    if seed is not None:
        s.photo((x, y + (h - px(40)) // 2, x + px(40), y + (h + px(40)) // 2), seed, radius_dp=8)
        x += px(56)
    elif brand:
        cy = y + h // 2
        s.d.line([x + px(8), cy, x + px(32), cy], fill=s.t["brand_fill"], width=px(3))
        s.d.line([x + px(20), cy - px(12), x + px(20), cy + px(12)], fill=s.t["brand_fill"], width=px(3))
        x += px(56)
    else:
        x += px(56)
    col = s.t["brand_text"] if brand else s.t["ink"]
    if sub:
        s.d.text((x, y + px(8)), L._fit(s, label, s.font("body"), DEVICE_W - x - px(16)), font=s.font("body"),
                 fill=col)
        s.d.text((x, y + px(8) + s.line_h("body")), L._fit(s, sub, s.font("secondary"), DEVICE_W - x - px(16)),
                 font=s.font("secondary"), fill=s.t["ink2"])
    else:
        s.d.text((x, y + h // 2), L._fit(s, label, s.font("body"), DEVICE_W - x - px(16)), font=s.font("body"),
                 fill=col, anchor="lm")
    s.target([0, y, DEVICE_W, y + h], label)
    s.sheet_rows.append(label)
    return y + h


def _field(s: Screen, y: int, placeholder: str, value: str = "", focused=False, error=None, button=None) -> int:
    h = max(px(56), s.line_h("body") + px(28))
    x0, x1 = px(16), DEVICE_W - px(16) - (px(104) if button else 0)
    s.rrect([x0, y, x1, y + h], 12, outline=s.t["brand_fill"] if focused else s.t["ink2"],
            width=px(2) if focused else px(1))
    s.d.text((x0 + px(16), y + h // 2), value or placeholder, font=s.font("body"),
             fill=s.t["ink"] if value else s.t["ink2"], anchor="lm")
    if focused:
        cx = x0 + px(16) + s.d.textlength(value, font=s.font("body")) + px(2)
        s.d.line([cx, y + px(16), cx, y + h - px(16)], fill=s.t["brand_fill"], width=px(2))
    s.target([x0, y, x1, y + h], placeholder)
    if button:
        label, enabled = button
        b = [x1 + px(8), y + (h - px(48)) // 2, DEVICE_W - px(16), y + (h + px(48)) // 2]
        s.rrect(b, 24, fill=s.t["brand_fill"] if enabled else s.t["surface"])
        s.d.text(((b[0] + b[2]) / 2, (b[1] + b[3]) / 2), _say(s, label), font=s.font("nav"),
                 fill=s.t["on_brand"] if enabled else s.t["ink2"], anchor="mm")
        s.target(b, label + ("" if enabled else ", dimmed"))
    y += h
    if error:
        y = s.wrap(px(32), y + px(4), _say(s, error), DEVICE_W - px(48), "secondary", fill=s.t["ink"])
    return y + px(8)


def add_sheet(theme="light", scale=1.0, albums=ALBUMS, find=False, editing=None, error=None, keyboard=False,
              base=None) -> Screen:
    """One sheet: New album first, albums (recent first; Find when more than eight), divider, folder rows."""
    s = base or _selection_screen(theme, scale, 3)
    keyboard_top = DEVICE_H - px(IME_DP) - px(NAV_DP) if keyboard else None
    floor = keyboard_top if keyboard else s.bottom
    sheet_top = s.top + px(120) if (len(albums) > 8 or keyboard) else max(s.top + px(120), floor - px(
        24 + 40 + 56 * (len(albums) + 3) + 24 + 30) - int(px(56) * (s.font_scale - 1) * (len(albums) + 3)))
    _scrim(s, sheet_top)
    s.rrect([0, sheet_top, DEVICE_W, DEVICE_H + px(30)], 24, fill=s.t["surface"])
    s.d.rounded_rectangle([DEVICE_W / 2 - px(16), sheet_top + px(8), DEVICE_W / 2 + px(16), sheet_top + px(12)],
                          radius=px(2), fill=s.t["ink2"])
    y = sheet_top + px(24)
    s.text((px(16), y), _say(s, "Add to album"), "section")
    y += s.line_h("section") + px(12)
    limit = (keyboard_top or s.bottom) - px(8)
    if editing is not None:
        enabled = bool(editing.strip()) and error is None
        s.sheet_rows.append("New album")  # the row became its name field
        y = _field(s, y, "New album", editing, focused=True, error=error, button=("Create", enabled))
    else:
        y = _sheet_row(s, y, _say(s, "New album"), None, None, brand=True)
    if find and editing is None:
        y = _field(s, y + px(4), "Find an album")
    shown = 0
    for name, line2, seed in albums:
        h = max(px(56), s.line_h("body") + s.line_h("secondary") + px(16))
        reserve = 0 if (keyboard or len(albums) > 8) else 2 * max(px(56), s.line_h("body") + s.line_h(
            "secondary") + px(16)) + px(17)
        if y + h > limit - reserve:
            break
        y = _sheet_row(s, y, name, line2, seed)
        s.sheet_albums.append(name)
        shown += 1
    if shown < len(albums):
        s.note((DEVICE_W - px(8), sheet_top + px(28)), f"{len(albums) - shown} more album(s) by scrolling the sheet")
    if not keyboard and len(albums) <= 8:
        s.d.line([px(16), y + px(8), DEVICE_W - px(16), y + px(8)], fill=s.t["ink2"], width=1)
        y += px(17)
        for label, sub in SHEET_FOLDER_ROWS:
            y = _sheet_row(s, y, _say(s, label), _say(s, sub), None)
    elif not keyboard:
        s.note((px(16), limit - px(18)), "Move to folder and Copy to folder close the list, after the albums")
    if keyboard:
        _keyboard(s, keyboard_top)
    s.gesture_bar()
    return s


def _keyboard(s: Screen, top: int) -> None:
    s.d.rectangle([0, top, DEVICE_W, DEVICE_H - px(NAV_DP)], fill="#D6D8E2" if s.theme == "light" else "#26283A")
    rows = ("qwertyuiop", "asdfghjkl", "zxcvbnm")
    kh = px(52)
    for r, keys in enumerate(rows):
        kw = (DEVICE_W - px(12)) / 10
        x = px(6) + (10 - len(keys)) * kw / 2
        y = top + px(12) + r * (kh + px(10))
        for k in keys:
            s.rrect([x + px(3), y, x + kw - px(3), y + kh], 6, fill="#FFFFFF" if s.theme == "light" else "#45475A")
            s.d.text((x + kw / 2, y + kh / 2), k, font=s.font("body", scale_with_user=False),
                     fill="#0E1030" if s.theme == "light" else "#E8E9F0", anchor="mm")
            x += kw
    s.note((px(16), top - px(16)), f"system keyboard (schematic, {IME_DP} dp); sheet field stays above it")


def _selection_screen(theme="light", scale=1.0, n=3, message=None, action=None, place="Pictures",
                      title=None, bar=("Share", "Add to album", "Favourite", "Delete", "More")) -> Screen:
    s = _scr(theme, scale)
    y = F._selection_top(s, n)
    if title:
        y = s.wrap(px(16), y, title, DEVICE_W - px(32), "section", fill=s.t["brand_text"]) + px(4)
    sel = {1: 1, 2: 2, 6: 3} if n == 3 else {}
    F._grid(s, y, s.bottom, 40, videos=(3, 9), selected=sel, seed=5, header="Today" if place == "Pictures" else None)
    bar_top = _bar(s, bar)
    if message:
        F._snackbar(s, _say(s, message), bar_top, action)
    s.status_bar()
    s.gesture_bar()
    return s


def _bar(s: Screen, acts) -> int:
    """Selection pill: Add to album takes the second place (proposal; ONE-9 #1226 owns the final bar)."""
    sw, sh = px(368), px(64)
    y1 = s.bottom - px(12)
    x0 = (DEVICE_W - sw) // 2
    s.rrect([x0, y1 - sh, x0 + sw, y1], 24, fill=s.t["brand_fill"])
    step = sw / len(acts)
    f = s.fonts.get("sans", 600, px(10.5) * min(s.font_scale, 1.3))
    for i, a in enumerate(acts):
        cx = x0 + step * (i + 0.5)
        cy = y1 - sh / 2 - px(8)
        if a in ("Add to album", "Remove from album"):
            s.rrect([cx - px(9), cy - px(9), cx + px(9), cy + px(9)], 4, outline="#FFFFFF", width=px(2))
            s.d.line([cx - px(5), cy, cx + px(5), cy], fill="#FFFFFF", width=px(2))
            if a == "Add to album":
                s.d.line([cx, cy - px(5), cx, cy + px(5)], fill="#FFFFFF", width=px(2))
        else:
            L.glyph(s, a, (cx, cy))
        label = {"Add to album": "Add to album", "Remove from album": "Remove"}.get(a, a)
        s.d.text((cx, y1 - px(10)), label, font=f, fill="#FFFFFF", anchor="mb")
        s.target([cx - step / 2 + px(1), y1 - sh, cx + step / 2 - px(1), y1], a)
    s.bar = list(acts)
    return y1 - sh


# ---------------------------------------------------------------------------
# Frames
# ---------------------------------------------------------------------------
def albums_more() -> Screen:
    s = _albums_home()
    _menu(s, [("New album", None), ("Select", None)])
    return s


def many_albums(theme="light", scale=1.0) -> Screen:
    return _albums_home(theme, scale, albums=LONG_ALBUMS, count_note=None)


def album_more() -> Screen:
    s = album_page()
    _menu(s, [("Select", None), ("Rename album", None), ("Delete album", "Photos stay on your phone")])
    return s


def remove_in_album() -> Screen:
    s = _selection_screen(n=3, place="Album", title="Honeymoon",
                          bar=("Share", "Remove from album", "Favourite", "Delete", "More"))
    s.note((px(16), s.top + px(64)), "inside an album, Remove from album takes the Add to album place")
    return s


def removed_in_album() -> Screen:
    s = _after_action("Removed 3 from Honeymoon", "Undo", title="Honeymoon")
    s.note((px(16), s.top + px(110)), "the 3 left this album only (86 to 83); files untouched")
    return s


def deleted_album() -> Screen:
    s = _albums_home(albums=ALBUMS[1:])
    bar_top = F._slab_top("light", 1.0)
    F._snackbar(s, _say(s, "Deleted Honeymoon"), bar_top, "Undo")
    return s


def _after_action(message, action, title=None) -> Screen:
    """Selection has ended; the page is back with the one message line above the slab."""
    s = _scr()
    if title:
        y = _album_header(s, title, "81 photos and 2 videos")
        F._grid(s, y, F._slab_top("light", 1.0) - px(8), 81, videos=(3,), header="November 2026", seed=11)
    else:
        y = L.title(s, "Pictures") if hasattr(L, "title") else s.top
        F._grid(s, y, F._slab_top("light", 1.0) - px(8), 60, videos=(3, 9), header="Today", seed=5)
    F._chrome(s)
    F._snackbar(s, _say(s, message), F._slab_top("light", 1.0), action)
    return s


def added(message="Added 3 to Honeymoon", action="Undo") -> Screen:
    return _after_action(message, action)


def viewer_more() -> Screen:
    s = _scr("dark", 1.0, viewer=True)
    L.viewer(s, seed=11 * 7 + 4)
    F._back_arrow(s, px(28), s.top + px(28), col="#FFFFFF")
    s.target([px(4), s.top + px(4), px(52), s.top + px(52)], "Back")
    y1 = s.bottom - px(12)
    _menu(s, [("Add to album", None), ("Move to folder", None), ("Copy to folder", None), ("Details", None)],
          y0=y1 - px(64) - px(8) - px(16) - px(48) * 4 - px(8), dark_surface="#22243A")
    s.note((px(16), y1 - px(64) - px(260)), "viewer More (ONE-8 #1224 owns the rest of the list)")
    s.status_bar(light_icons=True)
    return s


def details_sheet() -> Screen:
    s = _scr("dark", 1.0, viewer=True)
    L.viewer(s, seed=11 * 7 + 4)
    sheet_top = DEVICE_H // 2 + px(40)
    s.d.rectangle([0, 0, DEVICE_W, sheet_top], fill=(0, 0, 0, 60))
    s.targets = []
    s.rrect([0, sheet_top, DEVICE_W, DEVICE_H + px(30)], 24, fill="#14152A")
    y = sheet_top + px(24)
    rows = [("14 November 2026, 16:42", "IMG_20261114_164210.jpg"), ("Camera", "DCIM/Camera, 3,4 MB"),
            ("In albums", None)]
    for title, sub in rows:
        f = s.fonts.get("sans", 600, px(15))
        s.d.text((px(16), y), _say(s, title) if title == "In albums" else title, font=f, fill="#E8E9F0")
        y += px(22)
        if sub:
            s.d.text((px(16), y), sub, font=s.fonts.get("sans", 400, px(14)), fill="#B4B7C8")
            y += px(28)
    x = px(16)
    for name in ("Honeymoon", "Best of 2026"):
        f = s.fonts.get("sans", 600, px(15))
        w = s.d.textlength(name, font=f)
        s.d.text((x, y + px(12)), name, font=f, fill="#8C9BFF", anchor="lm")
        s.target([x - px(4), y - px(12), x + w + px(4), y + px(36)], f"Open album {name}")
        x += w + px(24)
    s.note((px(16), y + px(48)), "names are links to the album; row absent when in none")
    s.gesture_bar(light=True)
    return s


def limited_access() -> Screen:
    s = album_page(name="Best of 2026", count="38 of your selected photos", n=38,
                   gap="1.197 are not in the photos you let Atlas see")
    return s


# ---------------------------------------------------------------------------
# Tables
# ---------------------------------------------------------------------------
NAV_ROWS = [
    ["Add photos to an album from a grid", "3", "Long-press > select > Add to album (D1) > album (B2). Message "
     "'Added 3 to Honeymoon' with Undo (D2). No file is copied or moved."],
    ["Add from the viewer", "3", "More > Add to album (D4) > album."],
    ["Make a new album while adding", "+2", "New album (B1, B2) > type a name > Create (B4); the selection is added "
     "to it."],
    ["Make an empty album", "2", "Albums home: More > New album (A5), or the New album card when there are none (A1)."],
    ["Open an album", "2", "Collections > Albums home > album card (H1) > page (C1)."],
    ["Remove from album", "long-press + 1", "Inside the album: select > Remove (C8) > message with Undo (C3). Files stay."],
    ["Rename or delete an album", "2", "Album More (C2). Delete shows 'Photos stay on your phone' and a message with "
     "Undo (C7). No dialog."],
    ["Move or copy files", "3", "Same sheet, after a divider: Move to folder, Copy to folder (B2) open today's folder "
     "picker unchanged."],
    ["See which albums hold a photo", "+1", "Viewer Details: In albums (D5); names open the album."],
]

STATE_ROWS = [
    ["No albums yet", "A1, B1", "Albums section starts with a New album card; the sheet still offers New album."],
    ["One album / many / long names", "A2, A3", "Names cut at the card width (one line), counts in words."],
    ["Dark, 200 %", "H2, A4, B7", "Albums home drops to two columns; names take up to two lines and counts up to "
     "three, never cut. Sheet rows grow. Nothing under the slab."],
    ["Add sheet: 0, 3, 50 albums", "B1, B2, B3", "Find an album appears above the list when there are more than 8."],
    ["Keyboard on New album", "B4", "Field and Create stay above the keyboard."],
    ["Name clash / blank", "B5, B6", "Create is dimmed; a clash says which album exists. Blank says nothing."],
    ["Album page, empty, 100k", "C1, C4, C6", "Normal grid; empty message; count in words with thousands dots."],
    ["Not on this phone", "C5", "One quiet sentence at the end of the album; no banner."],
    ["Limited photo access", "D6", "Only allowed photos shown; one sentence says how many are outside."],
    ["Already in the album", "D3", "'Already in Honeymoon', no Undo (nothing changed)."],
    ["Landscape sheet", "not drawn", "Open: the board checker draws portrait frames only. Proven by emulator renders "
     "in the build PR."],
]

SOURCE_ROWS = [
    ["Albums home", "Folder cards, 3 columns, Search, Sort, More", "featurealbums/AtlasAlbumsScreen.kt"],
    ["Copy to album today", "MediaStore copy into a folder", "featureorganization/MediaStoreAlbumTransfer.kt"],
    ["Album store and live membership", "CollectionLedger, CollectionsRuntime.snapshot", "featurecollections/** "
     "(#1571, #1575)"],
    ["Message line", "Shared message host above the slab (ONE-2 PR #1450, open)", "ONE_ATLAS.md Messages"],
    ["Selection bar", "Share, Favourite, Delete, More today; ONE-9 #1226 owns the final order", "SamsungSelectionChrome.kt"],
]

NAME_ROWS = [
    ["Albums and Folders (chosen, provisional)", "Plain; matches Google Photos 'Albums' and Android 'folders'. "
     "Risk: Samsung calls folders 'albums', so a Samsung user may expect files.", "Keep for the build."],
    ["Albums and On phone", "Says where files live; 'On phone' reads as a place, not a thing.", "Weaker: SD card."],
    ["Collections and Folders", "Avoids the Samsung clash, but Collections is already the tab name.", "No."],
    ["Atlas albums and Folders", "Branded, but long on cards and in menus.", "No."],
]


# ---------------------------------------------------------------------------
# Board
# ---------------------------------------------------------------------------
def build(fonts: Fonts) -> Board:
    global FONTS
    FONTS = fonts
    F.FONTS = fonts
    b = Board(fonts, "org2-1568")
    b.header("ORG-2 · Albums that never copy a file",
             f"Synthetic pre-build proposal for #1568 (goal #1564) · source pointers from main {MAIN_SHA}", [
                 "Every device frame is 1080 × 2340 px (384 × 832 dp at 2.8125). Light/dark and 100 %/200 % as labelled.",
                 f"Insets are assumptions: status {STATUS_DP} dp, gesture {NAV_DP} dp, keyboard {IME_DP} dp (CI IME).",
                 "Albums are lists: adding never copies or moves a file, removing never deletes one. Folders are "
                 "the files, unchanged from today.",
                 "Synthetic gradients only. Proposal, not Android proof; no Design: PASS is claimed here.",
             ])
    heroes = [
        Panel("H1", "Albums home · light · 100 %", "Two sections: Albums first, then Folders exactly as today. "
              "Counts in words.", _albums_home()),
        Panel("H2", "Add to album · dark · 200 %", "One sheet: New album, albums (recent first), then the two file "
              "actions with what they do.", add_sheet("dark", 2.0)),
    ]
    b.heroes(heroes, [
        "Magenta is annotation, never UI. Dashed boxes are effective touch targets with their size in dp.",
        "No new component kinds: album card, square grid, sheet rows, message line and selection pill are the "
        "approved ones.",
        "No confirmation dialog anywhere: every album change has Undo, and no album action touches a file.",
    ])
    home = [
        Panel("A1", "No albums yet", "New album card starts the Albums section.", _albums_home(albums=[])),
        Panel("A2", "One album", "Section with one card, Folders below.", _albums_home(albums=ALBUMS[:1])),
        Panel("A3", "Many, long names", "Names cut to one line; more by scrolling.", many_albums()),
        Panel("A4", "Dark · 200 %", "Two columns; names and counts wrap, never cut.", _albums_home("dark", 2.0)),
        Panel("A5", "Albums More", "New album is an action in More (ONE-3: actions only).", albums_more()),
    ]
    sheet = [
        Panel("B1", "Sheet, no albums", "New album first, then the file actions.", add_sheet(albums=[])),
        Panel("B2", "Sheet, three albums", "Tap an album: added, sheet closes.", add_sheet()),
        Panel("B3", "Sheet, fifty albums", "Find an album above the list.",
              add_sheet(albums=[(n, f"{(i * 7) % 90 + 3} photos", 40 + i) for i, n in enumerate(FIFTY)], find=True)),
        Panel("B4", "New album, keyboard", "Field and Create stay above the keyboard.",
              add_sheet(editing="Weekend in Ghent", keyboard=True)),
        Panel("B5", "Name clash", "Create dimmed; says which album exists.",
              add_sheet(editing="Honeymoon", error="You already have an album called Honeymoon", keyboard=True)),
        Panel("B6", "Blank name", "Create dimmed; no error text.", add_sheet(editing="", keyboard=True)),
        Panel("B7", "Sheet · light · 200 %", "Rows grow; folder rows stay last.", add_sheet("light", 2.0)),
    ]
    page = [
        Panel("C1", "Album page", "Normal grid, Search, View, More.", album_page()),
        Panel("C2", "Album More", "Rename and Delete; Delete says photos stay.", album_more()),
        Panel("C3", "Removed with Undo", "Selection Remove: only the album changes.", removed_in_album()),
        Panel("C4", "Empty album", "Plain message, no illustration.", album_page(empty=True, count=None)),
        Panel("C5", "Not on this phone", "One quiet line at the end.",
              album_page(n=14, gap="3 photos are not on this phone", count="14 photos")),
        Panel("C6", "100k album · dark", "Count with thousands dots; same grid.",
              album_page("dark", 1.0, name="Everything 2020-2026", count="98.412 photos and 1.604 videos", n=200)),
        Panel("C7", "Album deleted", "Message with Undo; no dialog; no file touched.", deleted_album()),
        Panel("C8", "Select inside an album", "Remove from album replaces Add to album.", remove_in_album()),
    ]
    flows = [
        Panel("D1", "Selection bar", "Add to album second (proposal for ONE-9).", _selection_screen()),
        Panel("D2", "Added", "Selection ends; message with Undo above the slab.", added()),
        Panel("D3", "Already there", "Nothing changed: no Undo.", added("Already in Honeymoon", None)),
        Panel("D4", "Viewer More", "Add to album first; file actions after.", viewer_more()),
        Panel("D5", "Details · In albums", "Album names as links.", details_sheet()),
        Panel("D6", "Limited access", "Only allowed photos; one line for the rest.", limited_access()),
    ]
    b.grid("A · Albums home", home, cols=5, scale=0.5)
    b.grid("B · Add to album sheet", sheet, cols=7, scale=0.42)
    b.grid("C · Inside an album", page, cols=8, scale=0.38)
    b.grid("D · Selection, viewer, details, access", flows, cols=6, scale=0.5)
    b.generated_screens = [p.screen for p in heroes + home + sheet + page + flows]
    b.table("Navigation and taps", ["Goal", "Taps", "Path (panel)"], NAV_ROWS, [0.24, 0.1, 0.66])
    b.table("State matrix", ["State", "Panels", "Rule shown"], STATE_ROWS, [0.24, 0.14, 0.62])
    b.table(f"Source pointers on main {MAIN_SHA}", ["What", "Behaviour", "Source"], SOURCE_ROWS, [0.2, 0.44, 0.36])
    b.table("Names (Lukas asked for ideas; screen text only, easy to change)", ["Pair", "Reading", "Verdict"],
            NAME_ROWS, [0.28, 0.52, 0.2])
    b.notes("Open questions for the independent design Review", [
        "Selection bar (D1): Add to album takes the second place in a five-action pill. ONE-9 #1226 owns the bar; "
        "Review decides whether five fits, or Add to album moves into More until ONE-9.",
        "Message line (D2, C3, C7): drawn as the ONE-2 shared host (PR #1450 open). Until it merges the build may use "
        "the existing message path; never a success claim without the change.",
        "Landscape Add sheet: not drawn here (portrait frame checker). The build PR must render it.",
        "'Not on this phone' (C5) is display only: choosing a candidate for 'need a choice' is out of scope.",
    ])
    b.footer(f"Generated by tools/design/org2_preflight.py · synthetic only · source pointers from main {MAIN_SHA} · "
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
    codes = dict(zip(board.panel_codes, board.generated_screens))
    for code, screen in codes.items():
        if screen.img.size != (DEVICE_W, DEVICE_H):
            problems.append(f"{code}: device frame {screen.img.size}")
        for t in screen.targets:
            x0, y0, x1, y1 = t.box
            if x0 < 0 or y0 < 0 or x1 > DEVICE_W or y1 > DEVICE_H:
                problems.append(f"{code}: target outside frame: {t.label}")
            if min(x1 - x0, y1 - y0) < px(48) - 1:
                problems.append(f"{code}: target below 48 dp: {t.label}")
        for text in screen.texts + screen.messages:
            if "·" in text:
                problems.append(f"{code}: middle dot in UI text: {text}")
        if screen.font_scale >= 1.5 and screen.cut_cards:
            problems.append(f"{code}: card text cut at large font: {screen.cut_cards}")
        if screen.claims_success:
            problems.append(f"{code}: success claimed")
        if len([i for i in screen.header_icons if i not in ("Back", "More options")]) > 2:
            problems.append(f"{code}: more than two header icons before More")
        if screen.sheet_rows:
            if screen.sheet_rows[0] != "New album" and screen.sheet_rows[0] != "Find an album":
                problems.append(f"{code}: sheet must start with New album")
            tail = [r for r in screen.sheet_rows if r in ("Move to folder", "Copy to folder")]
            if tail and screen.sheet_rows[-2:] != ["Move to folder", "Copy to folder"]:
                problems.append(f"{code}: file actions must close the sheet, in order")
    for code in ("H1", "A1", "A2"):
        if codes[code].sections[:2] != ["Albums", "Folders"]:
            problems.append(f"{code}: sections must be Albums then Folders, got {codes[code].sections}")
    if codes["A4"].sections[:1] != ["Albums"]:
        problems.append("A4: the Albums section must come first")
    if codes["D2"].messages != ["Added 3 to Honeymoon"] or codes["D3"].messages != ["Already in Honeymoon"]:
        problems.append("add messages wrong")
    if codes["C3"].messages != ["Removed 3 from Honeymoon"] or codes["C7"].messages != ["Deleted Honeymoon"]:
        problems.append("remove/delete messages wrong")
    if "Remove from album" not in getattr(codes["C8"], "bar", []):
        problems.append("C8 selection bar lacks Remove from album")
    if "Add to album" not in getattr(codes["D1"], "bar", []):
        problems.append("D1 selection bar lacks Add to album")
    if codes["D4"].menu[:1] != ["Add to album"]:
        problems.append("D4 viewer More must start with Add to album")
    if codes["C2"].menu != ["Select", "Rename album", "Delete album"]:
        problems.append(f"C2 album More wrong: {codes['C2'].menu}")
    if "Photos stay on your phone" not in codes["C2"].texts:
        problems.append("C2 Delete album must say photos stay")
    for code in ("B5", "B6"):
        if not any(t.label == "Create, dimmed" for t in codes[code].targets):
            problems.append(f"{code}: Create must be dimmed")
    if any(t.label == "Create, dimmed" for t in codes["B4"].targets):
        problems.append("B4: Create must be enabled for a valid new name")
    if not any(t.label == "Find an album" for t in codes["B3"].targets):
        problems.append("B3: fifty albums need Find an album")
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
    path = out / FILE
    save(image, path)
    manifest = {"boards": {KEY: {
        "file": FILE,
        "size": list(image.size),
        "sha256": hashlib.sha256(path.read_bytes()).hexdigest(),
        "device_frames": board.frames_checked,
        "device_frame_px": [1080, 2340],
        "panels": board.panel_codes,
        "generator": "tools/design/org2_preflight.py",
        "unit": ISSUE + "1568",
        "goal": ISSUE + "1564",
        "source_pointers_main": MAIN_SHA,
        "binary_status": f"rendered with {src.describe()}; Pillow {__import__('PIL').__version__}",
        "synthetic_only": True,
    }}}
    (out / MANIFEST).write_text(json.dumps(manifest, indent=2) + "\n")
    print(f"wrote {path} {image.size} frames={board.frames_checked}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
