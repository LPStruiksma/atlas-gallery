#!/usr/bin/env python3
"""Render the BRAND-L5 transitional delta sheet (atlas-gallery #1274, for #658).

    python3 tools/design/l5_delta_1274.py                 # render with the bundled Funnel fonts
    python3 tools/design/l5_delta_1274.py --check         # render in memory and run every invariant

The sheet supersedes only panels D3 and E1 and the destination-parity table of
``brand-l5-collections.png`` (manifest key ``l5``), which stays byte-identical.
It draws the *transitional* Collections landing that L5 may ship before ONE-5
(#1219): working destinations only, no Settings row, no header gear, Settings
kept in the existing More menu menu, and every absent destination recorded with its
owner instead of drawn.

Everything drawn is synthetic: deterministic gradients from ``Screen.photo``.
No picture, MediaStore, network or app source file is read at render time; the
route inventory below was read from ``main`` by hand and is cited by path.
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
    DEVICE_H,
    DEVICE_W,
    NAV_DP,
    STATUS_DP,
    FontSource,
    Fonts,
    Screen,
    find_fonts,
    px,
)

REPO = HERE.parent.parent
OUT = REPO / "docs/design/lapis/preflight"
FILE = "brand-l5-delta-1274.png"
KEY = "l5_delta_1274"
MAIN_SHA = "c3ba7dc"  # atlas-gallery main read for the route inventory
ISSUE = "https://github.com/LPStruiksma/atlas-gallery/issues/"
PANELS = ("T1", "T3", "T2", "T4", "T5", "T6", "T7", "T8", "T9", "T10", "T5b")

# The L5 sheet panels this delta keeps as they are (blob in git, sha256 in manifest key "l5").
RETAINED = ("A1", "A2", "B1", "B2", "C1", "C2", "C3", "C4", "C5", "D1", "D2", "E2", "E3")
# Panels whose evidence this delta replaces or qualifies.
SUPERSEDED = {
    "D3": "drew Videos, Recent, Categories and Shared albums rows as working; none has a Collections "
          "destination on main (T4, route table)",
    "E1": "drew a populated Trash, a locked Hidden and a Settings row; replaced by T3 (Settings in the More menu) "
          "and T4 (end of list with deferred owners)",
    "C6": "named place/trip row: main has no place or trip detail screen; kept only as a design "
          "reference, not as an L5 working path (deferred to #579 / #659 / #1219)",
    "C7": "same as C6",
    "parity table": "listed Favourites, Places, Shared albums, Trash, Hidden / Secure folder and Settings "
                    "as rows; replaced by the route table on this sheet",
}

# Words that must never appear as a drawn Collections row on this sheet.
FORBIDDEN_ROWS = ("Settings", "Trash", "Favourites", "Places", "Shared albums", "Hidden", "Secure folder",
                  "Videos", "Recent", "Categories", "Screenshots", "Dunes trip")

# Transitional L5 rows: only destinations that exist on main today.
DIRECT = [
    # name, line 2, strip ratios, seed, kind
    ("Noor", "Person, 1.204 photos, latest 14 November 2026", L.STRIP_RATIOS[1], 21, "person"),
    ("Coastal weekend", "Album, 84 photos, latest 12 November 2026", L.STRIP_RATIOS[0], 11, "album"),
]
CATEGORIES = [
    ("Albums", "24 albums, latest 12 November 2026", L.STRIP_RATIOS[0], 61),
    ("People and pets", "500 people, latest 14 November 2026", L.STRIP_RATIOS[3], 41),
    ("Stories", "3 stories, latest November recap", L.STRIP_RATIOS[1], 81),
]

# Existing ⋮ items on the screen L5 replaces (Albums section header): AtlasAlbumsScreen.kt:342-347,
# then "Settings" appended by AtlasGalleryHeader (AtlasGalleryDesign.kt:622-624).
MENU = ("Stories", "Photo DNA", "Hide albums", "Settings")

# Route inventory read from main @ MAIN_SHA. status: working | absent.
ROUTES = [
    ("Collections entry", "working",
     "Slab Collections opens the Albums section (tab 1) with chips Albums · People · Stories",
     "MainActivity.kt:3877-3912; AtlasGalleryDesign.kt:404-449", "Becomes the L5 landing (T1)", "#658"),
    ("Named person", "working",
     "People section > person grid tile > person page (personFilter)",
     "MainActivity.kt:4923-4927, 3239", "Direct row when recent (T1); Back > Collections", "#658"),
    ("Named album", "working",
     "Albums section > album card > album grid (album, tab 0, albumReturnToAlbums)",
     "MainActivity.kt:4640-4646, 3178-3188, 3241-3245", "Direct row when recent (T1); Back > Collections", "#658"),
    ("Albums", "working", "Collections chip Albums (default section)",
     "MainActivity.kt:4613-4667; AtlasAlbumsScreen.kt:309-347", "Category row (T1, T4)", "#658"),
    ("People and pets", "working", "Collections chip People (screen titled People)",
     "MainActivity.kt:3797-3800, 4879-4965", "Category row (T1, T4); title wording per ONE-1 #1208", "#658"),
    ("Stories", "working", "Collections chip Stories; Albums More menu: Stories",
     "MainActivity.kt:3801, 4565-4589, 4636; AtlasAlbumsScreen.kt:342-343", "Category row (T4) and More menu (T3)", "#658"),
    ("Settings", "working",
     "More menu > Settings in Pictures, Albums and People headers; Search More menu: > Settings",
     "AtlasGalleryDesign.kt:622-624; MainActivity.kt:4039, 4655, 4951; LocalSearchControls.kt:178",
     "Kept in the landing More menu (T3). No row, no gear", "Gear and menu removal: #1219 / ONE-3 #1212"),
    ("Clean up: Photo DNA", "working", "Albums More menu: Photo DNA",
     "MainActivity.kt:4590-4612, 4637; AtlasAlbumsScreen.kt:344-345", "Kept in the More menu (T3); no row in L5",
     "Clean up row: ONE-7 #1222 / #1219"),
    ("Clean up: Declutter", "working", "Pictures More menu: Declutter, only inside an album folder",
     "MainActivity.kt:4040-4055", "Unchanged (not in Collections)", "ONE-7 #1222"),
    ("Clean up: Library insights", "working", "Settings > Library > Library insights > row opens a scoped grid",
     "AtlasSettingsScreen.kt:306-307; MainActivity.kt:3190-3208, 4161", "Unchanged, via Settings", "ONE-4 #1213"),
    ("Hidden albums", "working", "Albums More menu: Hide albums (HideAlbumsScreen)",
     "MainActivity.kt:4553-4565, 4638; AtlasAlbumsScreen.kt:346-347", "Kept in the More menu (T3); no Hidden row",
     "Hidden row: HIDE-1 #585 / #1219"),
    ("Hidden people", "working", "People More menu: Hidden",
     "MainActivity.kt:4881-4883, 4849-4858", "Unchanged inside People and pets", "HIDE-1 #585 / ONE-6 #1221"),
    ("Videos", "working, no landing",
     "Search tab type filter Videos; Settings > Library insights > Videos. Albums media filter has no visible "
     "chooser on main",
     "LocalSearchControls.kt:416; LibraryInsights.kt:85; MainActivity.kt:4647-4648", "No row (absent landing)",
     "COLLECT-1 #576"),
    ("Screenshots / categories", "working, no landing",
     "Settings > Library insights > Screenshots; a Screenshots folder appears as an album",
     "LibraryInsights.kt:23, 103-110", "No row (absent landing)", "COLLECT-1 #576"),
    ("Recently added", "absent", "No screen; Albums sort Recent is an order, not a destination",
     "AtlasAlbumsScreen.kt:292", "No row", "COLLECT-1 #576"),
    ("Trash", "absent", "No screen. Delete goes to Android's own Trash consent dialog only",
     "MainActivity.kt:2990-3030", "No row, no count", "TRASH-1 #1188; integration #1219"),
    ("Favourites", "absent", "No view. Favourite is a batch action; Stories has a Favorite moments story",
     "MainActivity.kt:3034-3066; StoryPlanner.kt:159", "No row", "FAV-1 #1189; integration #1219"),
    ("Places / trips", "absent", "No place or trip detail screen; no manual stories wired",
     "(no route; StoryPlanner.kt:79 manualStories default empty)", "No row; C6/C7 not a working path",
     "PLACES-0 #579, BRAND-L6 #659; band #1219"),
    ("Shared albums", "absent", "No screen", "(no route)", "No row",
     "No unit found: Quiet Frame home; flagged to Strategy in the #1274 PR"),
    ("Secure folder", "absent", "No screen (ACTION_REVIEW_SECURE is lock-screen viewing, not a folder)",
     "MainActivity.kt:694", "No row", "HIDE-1 #585 / #1219"),
]

DEFERRED_OWNERS = ("#1188", "#1189", "#576", "#585", "#1219")

FONTS = Fonts(FontSource(None, True))


# ---------------------------------------------------------------------------
# Drawing helpers
# ---------------------------------------------------------------------------
def _scr(theme="light", scale=1.0) -> Screen:
    s = Screen(FONTS, theme=theme, font_scale=scale)
    s.rows = []  # (name, box) of every drawn Collections row, for the invariants
    s.menu = []  # ⋮ menu labels when open
    s.header_icons = []  # labels of header icons (⋮ only; never a gear)
    return s


def _header(s: Screen, title="Collections") -> int:
    """Title plus the existing More menu overflow (48 dp). No gear: that arrives with #1219."""
    # Title fitted to the width left of the 48 dp More target, so they never overlap.
    yt = s.top + px(12)
    f = s.font("title")
    avail = DEVICE_W - px(16) - px(60)
    lh = s.line_h("title")
    if s.d.textlength(title, font=f) > avail:
        size = f.size * avail / s.d.textlength(title, font=f)
        f = s.fonts.get("display", 700, size)
        lh = int(size * 44 / 38)
        s.note((px(8), yt - px(12)), "title fitted beside More")
    s.d.text((px(16), yt), title, font=f, fill=s.t["brand_text"])
    s.title_box = (px(16), yt, px(16) + int(s.d.textlength(title, font=f)), yt + lh)
    y = yt + lh + px(8)
    cy = yt + lh // 2
    cx = DEVICE_W - px(28)
    for dy in (-7, 0, 7):
        r = px(2.4)
        s.d.ellipse([cx - r, cy + px(dy) - r, cx + r, cy + px(dy) + r], fill=s.t["ink"])
    s.target([cx - px(24), cy - px(24), cx + px(24), cy + px(24)], "More options")
    s.header_icons.append("More options")
    return y


def _row_height(theme, scale, name, line2, ratios, empty_text=None) -> int:
    scratch = Screen(FONTS, theme=theme, font_scale=scale)
    return L.collection_row(scratch, 0, name, line2, ratios, 0, empty_text=empty_text)


def _slab_top(theme, scale) -> int:
    scratch = Screen(FONTS, theme=theme, font_scale=scale)
    return scratch.slab("Collections")[1]


def _rows(s: Screen, y: int, rows, focus=False, limit_note=True) -> int:
    """Draw complete rows only; stop before a row would reach the slab (no partial strip under it)."""
    slab_top = _slab_top(s.theme, s.font_scale)
    hidden = 0
    for name, line2, ratios, seed, *rest in rows:
        empty = rest[0] if rest and isinstance(rest[0], str) and rest[0] not in ("person", "album") else None
        h = _row_height(s.theme, s.font_scale, name, line2, ratios, empty)
        if y + h - px(20) > slab_top - px(8):
            hidden += 1
            continue
        top = y
        y = L.collection_row(s, y, name, line2, ratios, seed, empty_text=empty,
                             focus_label=f"{name}, {line2}" if focus else None)
        s.rows.append((name, (0, top - px(6), DEVICE_W, y - px(14))))
    if hidden and limit_note:
        s.note((px(8), slab_top - px(22)), f"{hidden} more row(s) by scrolling; none drawn under the slab")
    return y


def _chrome(s: Screen) -> None:
    s.slab("Collections")
    s.status_bar()
    s.gesture_bar()


def landing(theme="light", scale=1.0, focus=False) -> Screen:
    s = _scr(theme, scale)
    y = _header(s)
    _rows(s, y, DIRECT + CATEGORIES, focus=focus)
    _chrome(s)
    return s


def menu_open() -> Screen:
    s = landing()
    # Existing Material dropdown under ⋮; 48 dp rows. Same items the Albums header shows today.
    w = px(208)
    x1 = DEVICE_W - px(8)
    x0 = x1 - w
    y0 = s.top + px(12)
    item_h = px(48)
    y1 = y0 + px(8) * 2 + item_h * len(MENU)
    s.d.rounded_rectangle([x0 + px(2), y0 + px(3), x1 + px(2), y1 + px(3)], radius=px(8), fill=(0, 0, 0, 40))
    s.rrect([x0, y0, x1, y1], 8, fill=s.t["surface"])
    yy = y0 + px(8)
    for label in MENU:
        s.d.text((x0 + px(16), yy + item_h // 2), label, font=s.font("body"), fill=s.t["ink"], anchor="lm")
        s.target([x0, yy, x1, yy + item_h], label)
        s.menu.append(label)
        yy += item_h
    # While the menu is open the rows underneath take no taps (a tap outside closes the menu).
    rows = {name for name, _ in s.rows}
    s.targets = [t for t in s.targets if t.label not in rows]
    note_y = s.slab_box[1] - px(64)
    s.note((px(16), note_y), "existing Albums More menu items; Settings appended by AtlasGalleryHeader")
    s.note((px(16), note_y + px(14)), "Settings stays here until the #1219 gear; no Settings row")
    return s


def scroll_end(theme="light", scale=1.0) -> Screen:
    """Collections scrolled to its end: the title has scrolled away; the last rows are categories."""
    s = _scr(theme, scale)
    y = s.top + px(12)
    s.note((px(8), s.top + px(1)), "scrolled: named rows are above")
    y = _rows(s, y, CATEGORIES[1:] if scale >= 1.75 else CATEGORIES)
    slab_top = _slab_top(theme, scale)
    end_y = y - px(10)
    s.d.line([px(16), end_y, DEVICE_W - px(16), end_y], fill=s.t["surface"], width=px(1))
    s.note((px(16), end_y + px(4)), "end of list: no Settings row, no utility rows")
    lines = ["Not drawn: no Collections destination on main yet",
             "Trash (no count) - #1188  ·  Favourites - #1189",
             "Videos, Screenshots, Recently added - #576",
             "Hidden row, Secure folder - #585 (Hide albums",
             "  and People Hidden stay in their More menus)",
             "Places / trips - #579, #659  ·  Shared albums - no unit",
             "Settings gear and final bands - #1219"]
    if scale >= 1.75:
        lines = ["Not drawn (no destination on main):",
                 "Trash #1188 · Favourites #1189",
                 "Videos, Screenshots #576 · Hidden #585",
                 "Places #579/#659 · gear, bands #1219"]
    card_bottom = slab_top - px(10)
    lh = px(15)
    card_top = card_bottom - lh * len(lines) - px(12)
    s.deferred_card = card_top > end_y + px(22)
    if s.deferred_card:
        L.anno_card(s, lines, card_bottom)
    _chrome(s)
    return s


def long_labels(theme="light", scale=2.0) -> Screen:
    s = _scr(theme, scale)
    y = _header(s)
    rows = [
        ("Annemarie van den Berg-Hoogendijk", "Person, 2.318 photos and 96 videos, latest 14 November 2026",
         L.STRIP_RATIOS[2], 31, "person"),
        ("Summer holiday with the whole family at the coast", "Album, 1.912 photos and 140 videos, "
         "latest 30 August 2026", L.STRIP_RATIOS[1], 45, "album"),
    ] + CATEGORIES
    _rows(s, y, rows)
    _chrome(s)
    return s


def partial_grant() -> Screen:
    """Android 14 'selected photos' access: strips draw only references inside the grant."""
    s = _scr("light")
    y = _header(s)
    y = s.wrap(px(16), y - px(4), "Atlas can see only the photos you selected.", DEVICE_W - px(32),
               "secondary", fill=s.t["ink2"]) + px(12)
    rows = [
        ("Noor", "Person, 1 of your selected photos", (1.33,), 21, "person"),
        ("Coastal weekend", "Album, 2 of your selected photos", (0.75, 1.5), 11, "album"),
        ("Albums", "3 albums with selected photos", (1.0, 0.66, 1.5), 61),
        ("People and pets", "No people in the selected photos", None, 0,
         "Faces are grouped only in photos Atlas can see."),
    ]
    y = _rows(s, y, rows)
    s.note((px(16), y - px(8)), "strip = authorized references only; no filler tiles, no placeholders")
    _chrome(s)
    return s


def revoked() -> Screen:
    """Access withdrawn: no thumbnail of any kind; rows keep their names and the existing screens."""
    s = _scr("dark")
    y = _header(s)
    rows = [
        ("Albums", "Photo access is off", None, 0, "No photos to show. Your albums are unchanged."),
        ("People and pets", "Photo access is off", None, 0, "No photos to show."),
        ("Stories", "Photo access is off", None, 0, "No photos to show."),
    ]
    y = _rows(s, y, rows)
    s.note((px(16), y - px(8)), "named rows drop out; no stale or cached thumbnail")
    _chrome(s)
    return s


def back_restore() -> Screen:
    s = scroll_end("light", 1.0)
    for name, box in s.rows:
        if name == "Stories":
            L.finger(s, (px(220), box[1] + px(26)), None, "tap: Stories")
    stories = [box for name, box in s.rows if name == "Stories"][0]
    s.note((px(16), stories[3] + px(30)), "Back from Stories returns to this offset, Stories row in view")
    return s


def semantics() -> Screen:
    s = landing("light", 1.0, focus=True)
    s.focus_order((DEVICE_W - px(28), s.top + px(34)), "More options")
    s.note((px(16), s.rows[-1][1][3] + px(18)), "TalkBack: one node per row: name, kind, count, latest date")
    return s


# ---------------------------------------------------------------------------
# Board
# ---------------------------------------------------------------------------
def build(fonts: Fonts) -> Board:
    global FONTS
    FONTS = fonts
    b = Board(fonts, "brand-l5-delta-1274")
    b.header("BRAND-L5 delta · transitional Collections, working destinations only",
             f"Supersedes D3, E1 (and qualifies C6/C7) of brand-l5-collections.png for #658 · route inventory from "
             f"main {MAIN_SHA}", [
                 "Every device frame is 1080 × 2340 px (384 × 832 dp at 2.8125). Light/dark and 100 %/200 % as labelled.",
                 f"Insets are assumptions to measure on the S24+: status {STATUS_DP} dp, gesture {NAV_DP} dp.",
                 "Synthetic gradients only. Pre-build proposal, not Android proof: runtime captures stay #658 build "
                 "evidence.",
                 "Settings: no row and no gear. The existing More menu keeps Settings until ONE-5 #1219 adds the header gear.",
             ])
    heroes = [
        Panel("T1", "Transitional landing · light · 100 %", "Named recent rows (person, album) open their "
              "existing pages in two taps; Albums, People and pets, Stories are category rows. More menu only, no gear.",
              landing(focus=True)),
        Panel("T3", "More menu keeps today's entries", "Stories, Photo DNA, Hide albums and Settings: the items the "
              "Albums header offers on main. Nothing loses its only entry.", menu_open()),
    ]
    b.heroes(heroes, [
        "Magenta is annotation, never UI. Dashed boxes are effective touch targets with their size in dp.",
        "Numbered dots give the TalkBack order.",
        "Only destinations that exist on main are drawn as rows. Absent ones are listed in the route table "
        "with their owner, never drawn as rows, counts or locked states.",
        "Retained from brand-l5-collections.png unchanged: A1, A2, B1, B2, C1-C5, D1, D2, E2, E3 "
        "(sha256 in manifest key l5).",
    ])
    frames = [
        Panel("T2", "Landing · dark · 100 %", "Same rows on the OLED-black ground.", landing("dark")),
        Panel("T4", "End of list · light", "Scroll end replaces D3/E1: categories only; deferred "
              "destinations named with owners in the annotation card.", scroll_end()),
        Panel("T5", "Long labels · light · 200 %", "Names wrap to two lines then ellipsis; only complete "
              "rows above the slab.", long_labels("light")),
        Panel("T6", "Long labels · dark · 200 %", "Dark 200 %: same rule; the slab never covers a strip.",
              long_labels("dark")),
        Panel("T7", "Partial grant", "Selected-photos access: strips show only authorized references, "
              "genuinely short; a row with none shows text, no filler.", partial_grant()),
        Panel("T8", "Access off · dark", "No thumbnails at all; named rows drop out; category rows keep "
              "their existing screens and access messages.", revoked()),
        Panel("T9", "Back restoration", "Open Stories from the scrolled list; Back returns to the same "
              "offset with the Stories row in view.", back_restore()),
        Panel("T10", "TalkBack and targets", "Each row is one at least 48 dp node read as name, kind, count and "
              "latest date; More is read as More options.", semantics()),
        Panel("T5b", "End of list · dark · 200 %", "Scrolled further at 200 %: People and pets, Stories, then "
              "the end; shortened deferred card; nothing under the slab.", scroll_end("dark", 2.0)),
    ]
    b.grid("Transitional states", frames, cols=5, scale=0.5)
    b.generated_screens = [p.screen for p in heroes + frames]
    b.table("Route inventory on main " + MAIN_SHA + " (working vs absent)",
            ["Destination", "Status", "Entry path today", "Source", "L5 transitional", "Owner / proof"],
            [list(r) for r in ROUTES], [0.12, 0.08, 0.24, 0.21, 0.17, 0.18],
            "Line numbers are on main " + MAIN_SHA + ". Each L5 build PR re-reads them; a moved line is not a "
            "missing route. 'Absent' means no screen on main, so L5 draws no row for it.")
    b.table("Tap counts after this delta", ["Goal", "Taps", "Path and evidence"], [
        ["Named person, recent (Noor)", "2", "Collections > Noor row > existing person page (T1; C1-C3 retained)."],
        ["Named album, recent (Coastal weekend)", "2", "Collections > album row > existing album grid "
         "(T1; C4-C5 retained)."],
        ["Named trip or place", "none on main", "No place or trip detail exists; C6/C7 are a design reference "
         "only. Owners #579, #659; band #1219."],
        ["Off-screen person (Lotte of 500)", "3 + typing", "Unchanged: D2 retained; scoped result is a proposal, "
         "build proof under #658."],
        ["Settings", "2", "Collections > More menu > Settings (T3), as from the Albums section today."],
        ["Photo DNA, Hide albums, Stories via More menu", "3", "Collections > More menu > item (T3). Stories also has its row."],
    ], [0.26, 0.12, 0.62])
    b.table("Panel mapping to brand-l5-collections.png", ["Old panel", "Status", "Why / replacement"],
            [[k, "superseded" if k in ("D3", "E1", "parity table") else "qualified", v]
             for k, v in SUPERSEDED.items()]
            + [[", ".join(RETAINED), "retained", "Unaffected by the revised brief; prior inspection stands "
                "(#658 comment 7071150879)."]],
            [0.2, 0.12, 0.68])
    b.notes("Proof obligations that stay with the build (#658) or the owning unit", [
        "Hosted Android captures on the exact head: T1-T10 states with real synthetic MediaStore fixtures, "
        "light/dark, 100 %/200 %, S24+ 1080 × 2340 with measured insets.",
        "Grant revocation while Collections is open: no stale or hidden thumbnail, named rows drop out, every tap "
        "re-checks the live grant (as Stories and Photo DNA do today).",
        "Back restoration and TalkBack row names asserted in instrumented tests.",
        "Trash with items, Favourites, utility rows, Hidden row, Places and the Settings gear are proven by "
        "#1188, #1189, #576, #585, #579/#659 and #1219 in their own PRs, not by L5.",
    ])
    b.footer(f"Generated by tools/design/l5_delta_1274.py · synthetic only · route inventory from main {MAIN_SHA} · "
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
                continue  # this checker's own AST traversal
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
    for screen in board.generated_screens:
        if screen.img.size != (DEVICE_W, DEVICE_H):
            problems.append(f"device frame {screen.img.size}")
        slab_top = screen.slab_box[1]
        for name, box in screen.rows:
            if name in FORBIDDEN_ROWS:
                problems.append(f"forbidden row drawn: {name}")
            if box[3] > slab_top:
                problems.append(f"row {name} reaches under the slab ({box[3]} > {slab_top})")
        if getattr(screen, "deferred_card", True) is False:
            problems.append("end-of-list frame has no room for the deferred-destination card")
        title = getattr(screen, "title_box", None)
        more = [t.box for t in screen.targets if t.label == "More options"]
        if title and more and title[2] > more[0][0]:
            problems.append("title runs under the More target")
        for icon in screen.header_icons:
            if icon != "More options":
                problems.append(f"unexpected header icon {icon}")
        for t in screen.targets:
            x0, y0, x1, y1 = t.box
            if x0 < 0 or y0 < 0 or x1 > DEVICE_W or y1 > DEVICE_H:
                problems.append(f"target outside frame: {t.label} {t.box}")
            if min(x1 - x0, y1 - y0) < px(48) - 1:
                problems.append(f"target below 48 dp: {t.label}")
    owners = " ".join(r[5] for r in ROUTES)
    for o in DEFERRED_OWNERS:
        if o not in owners:
            problems.append(f"deferred owner {o} missing from the route table")
    working = {r[0] for r in ROUTES if r[1] == "working"}
    for name, *_ in CATEGORIES:
        if name not in working:
            problems.append(f"category row {name} has no working route")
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
    manifest = out / "manifest.json"
    man = json.loads(manifest.read_text()) if manifest.is_file() else {"boards": {}}
    man["boards"][KEY] = {
        "file": FILE,
        "size": list(image.size),
        "sha256": hashlib.sha256(path.read_bytes()).hexdigest(),
        "device_frames": board.frames_checked,
        "device_frame_px": [1080, 2340],
        "panels": board.panel_codes,
        "generator": "tools/design/l5_delta_1274.py",
        "unit": ISSUE + "1274",
        "supersedes": {"board": "l5", "panels": ["D3", "E1"], "qualifies": ["C6", "C7"],
                       "tables": ["Destination parity"]},
        "retains": {"board": "l5", "panels": list(RETAINED)},
        "route_inventory_main": MAIN_SHA,
        "binary_status": f"rendered with {src.describe()}; Pillow {__import__('PIL').__version__}",
        "synthetic_only": True,
    }
    manifest.write_text(json.dumps(man, indent=2) + "\n")
    print(f"wrote {path} {image.size} frames={board.frames_checked}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
