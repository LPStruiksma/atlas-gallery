#!/usr/bin/env python3
"""Render the PERF-A2C synthetic design-preflight sheet (atlas-gallery #1112, goal #119).

    python3 tools/design/perf_a2c_preflight.py            # render with the bundled Funnel fonts
    python3 tools/design/perf_a2c_preflight.py --check    # render in memory, run invariants, write nothing

PERF-A2C proposes one temporary fill for a Pictures grid tile that has neither its sharp
bitmap nor its micro thumbnail during a fling: four flat colours (the photo's 2 x 2
average, from an in-memory table filled by the existing authorized micro warm work),
clipped to the existing cell. Nothing else on the grid changes.

Tile states drawn (letters are annotation only):
  A  real sharp bitmap (unchanged)
  B  real micro thumbnail or the FLOW-1 other-level fallback (unchanged)
  C  NEW: neither bitmap, colour entry present -> 2 x 2 flat quadrants in the cell bounds
  D  neither bitmap, no valid colour entry (missing, revoked, edited, error) -> the existing
     neutral cell, exactly as today

Everything drawn is synthetic: deterministic gradients from ``lapis_kit.placeholder``; the
2 x 2 colours and micro copies are computed from those gradients. No picture, MediaStore,
network or app source file is read at render time.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import sys
from pathlib import Path

from PIL import Image, ImageDraw

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import lapis_screens as L  # noqa: E402
from lapis_board import Board, Panel  # noqa: E402
from lapis_kit import (  # noqa: E402
    ANNO,
    DEVICE_H,
    DEVICE_W,
    NAV_DP,
    STATUS_DP,
    Fonts,
    Screen,
    dashed_rect,
    find_fonts,
    placeholder,
    px,
)

REPO = HERE.parent.parent
OUT = REPO / "docs/design/lapis/preflight"
FILE = "perf-a2c-1112.png"
MANIFEST = "perf-a2c-1112-manifest.json"
MAIN_SHA = "44ab85f"  # atlas-gallery main read for the source pointers
ISSUE = "https://github.com/LPStruiksma/atlas-gallery/issues/"
FONTS: Fonts | None = None

# Fixed per-index tile states for the fling frames: rows near the top already settled
# (A), then a mixed band (B/C/D), mirroring the #1099 synthetic arm where 7-14 % of
# sampled tile-frames were blank.
SHARP, MICRO, COLOUR, NEUTRAL = "A", "B", "C", "D"


def state_for(i: int, cols: int, settled_rows: int = 2) -> str:
    row = i // cols
    if row < settled_rows:
        return SHARP
    k = (i * 7 + row * 3) % 10
    if k in (0, 4):
        return COLOUR
    if k == 7:
        return NEUTRAL
    if k in (1, 5, 8):
        return MICRO
    return SHARP


def quad_colours(w: int, h: int, seed: int) -> list[tuple[int, int, int]]:
    """The 2 x 2 average of the same synthetic picture the A state shows."""
    small = placeholder(w, h, seed).resize((2, 2), Image.BOX)
    return [small.getpixel((x, y)) for y in range(2) for x in range(2)]


def draw_tile(s: Screen, box, seed: int, state: str) -> None:
    x0, y0, x1, y1 = [int(round(v)) for v in box]
    w, h = max(1, x1 - x0), max(1, y1 - y0)
    if state == SHARP:
        s.photo((x0, y0, x1, y1), seed)
    elif state == MICRO:
        micro = placeholder(w, h, seed).resize((max(2, w // 28), max(2, h // 28)), Image.BILINEAR)
        s.img.paste(micro.resize((w, h), Image.BILINEAR), (x0, y0))
    elif state == COLOUR:
        q = quad_colours(w, h, seed)
        mx, my = x0 + w // 2, y0 + h // 2
        s.d.rectangle([x0, y0, mx - 1, my - 1], fill=q[0])
        s.d.rectangle([mx, y0, x1 - 1, my - 1], fill=q[1])
        s.d.rectangle([x0, my, mx - 1, y1 - 1], fill=q[2])
        s.d.rectangle([mx, my, x1 - 1, y1 - 1], fill=q[3])
    else:
        s.d.rectangle([x0, y0, x1 - 1, y1 - 1], fill=s.t["surface"])


def tag(s: Screen, box, label: str) -> None:
    x0, y0, x1, y1 = [int(round(v)) for v in box]
    dashed_rect(s.d, (x0 + 2, y0 + 2, x1 - 3, y1 - 3), ANNO, px(1.2), px(4))
    f = s.fonts.get("sans", 800, px(13))
    r = px(11)
    cx, cy = x0 + r + px(4), y0 + r + px(4)
    s.d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=ANNO)
    s.d.text((cx, cy), label, font=f, fill="#FFFFFF", anchor="mm")


def grid(s: Screen, cols: int, *, seed: int = 3, states: dict[int, str] | None = None,
         force: str | None = None, selected: dict[int, int] | None = None,
         videos: set[int] | None = None, tags: dict[int, str] | None = None,
         fast_thumb: tuple[float, str] | None = None) -> dict[int, tuple]:
    s.status_bar()
    y = L.title(s, "Pictures")
    bottom = s.bottom
    tile = (DEVICE_W - px(L.GAP) * (cols - 1)) / cols
    boxes: dict[int, tuple] = {}
    yy = y
    s.text((px(L.SIDE), yy + px(10)), "November 2026", "date")
    yy += s.line_h("date") + px(16)
    i = 0
    while yy < bottom:
        for c in range(cols):
            x0 = c * (tile + px(L.GAP))
            box = (x0, yy, x0 + tile, yy + tile)
            st = force or (states or {}).get(i) or state_for(i, cols)
            draw_tile(s, box, seed * 97 + i, st)
            boxes[i] = box
            if videos and i in videos:
                L.video_badge(s, box, "0:14")
            if selected and i in selected:
                L.select_sphere(s, box, selected[i])
            i += 1
        yy += tile + px(L.GAP)
    if fast_thumb:
        L.fast_thumb(s, fast_thumb[0], fast_thumb[1], y + px(8), bottom - px(110))
    for idx, lab in (tags or {}).items():
        tag(s, boxes[idx], lab)
    s.slab("Pictures")
    s.gesture_bar()
    return boxes


def first_of(cols: int, want: str, after_row: int = 2) -> int:
    i = after_row * cols
    while state_for(i, cols) != want:
        i += 1
    return i


def fling(theme: str, cols: int, scale: float = 1.0) -> Screen:
    s = Screen(FONTS, theme=theme, font_scale=scale)
    tags = {1: SHARP, first_of(cols, MICRO): MICRO, first_of(cols, COLOUR): COLOUR,
            first_of(cols, NEUTRAL): NEUTRAL}
    grid(s, cols, tags=tags, fast_thumb=(0.42, "Nov 2026"))
    return s


def sequence(step: str) -> Screen:
    """One tile (index T) through loading -> colour -> micro -> sharp; every other tile fixed."""
    s = Screen(FONTS, theme="light")
    cols = 4
    t = first_of(cols, COLOUR)
    states = {t: step}
    grid(s, cols, states=states, tags={t: step})
    return s


def selection() -> Screen:
    s = Screen(FONTS, theme="light")
    cols = 4
    c1, c2 = first_of(cols, COLOUR), first_of(cols, COLOUR, after_row=4)
    grid(s, cols, selected={1: 1, c1: 2, c2: 3}, videos={c2}, tags={c1: COLOUR, c2: COLOUR})
    return s


def revoked() -> Screen:
    """Partial grant revoked mid-fling: every revoked item's colour entry is gone -> D."""
    s = Screen(FONTS, theme="dark")
    cols = 4
    states = {i: NEUTRAL for i in range(8, 200) if state_for(i, cols) == COLOUR}
    boxes = grid(s, cols, states=states)
    first = min(states)
    tag(s, boxes[first], NEUTRAL)
    return s


def empty_grant() -> Screen:
    s = Screen(FONTS, theme="light")
    s.status_bar()
    y = L.title(s, "Pictures")
    L.message(s, y + px(120), "(existing empty / denied state)", "Unchanged by PERF-A2C: no fill is drawn.")
    s.slab("Pictures")
    s.gesture_bar()
    return s


def build(fonts: Fonts) -> Board:
    global FONTS
    FONTS = fonts
    b = Board(fonts, "perf-a2c-1112")
    b.header("PERF-A2C · 2 × 2 colour fallback for blank Pictures tiles",
             f"Synthetic pre-build evidence for #1112 (goal #119) · source pointers from main {MAIN_SHA}", [
                 "Every device frame is 1080 × 2340 px (384 × 832 dp at 2.8125), existing 4- and 7-column "
                 "square Pictures grid, 2 dp gutters, 16 dp header margin, Quiet Frame slab.",
                 f"Insets are assumptions: status {STATUS_DP} dp, gesture {NAV_DP} dp.",
                 "A = real sharp, B = real micro / FLOW-1 other-level copy, C = NEW four flat quadrants "
                 "(2 × 2 average of that photo), D = today's neutral cell (no entry, revoked, error).",
                 "Synthetic gradients only. Proposal, not Android proof; no Design: PASS is claimed here.",
             ])
    b.heroes([
        Panel("H1", "Fling · 4 columns · light", "Mid-fling frame with all four tile states tagged; "
              "C fills exactly the existing cell, gutters untouched.", fling("light", 4)),
        Panel("H2", "Fling · 7 columns · dark", "Same rules at 7 columns; C quadrants stay in the 53 dp "
              "cell; dark ground unchanged.", fling("dark", 7)),
    ], [
        "Magenta is annotation, never UI. Dashed boxes mark the exact cell bounds of the tagged tile.",
        "Layer order in GridTilePreview stays: (C or D) under B under A. C only paints when A and B are "
        "both absent; it is never drawn over a real bitmap.",
        "No new copy, control, badge, animation, permission or setting. No blur, no shimmer.",
    ])
    b.grid("S · One tile, same bounds, loading to sharp (tile T)", [
        Panel("S1", "No entry yet", "Today's neutral cell (D).", sequence(NEUTRAL)),
        Panel("S2", "Colour entry", "Four quadrants appear in place (C).", sequence(COLOUR)),
        Panel("S3", "Micro arrives", "Micro paints over C (B); bounds identical.", sequence(MICRO)),
        Panel("S4", "Sharp arrives", "Sharp paints over B (A); C no longer drawn.", sequence(SHARP)),
    ], cols=4, scale=0.5)
    b.grid("E · Overlays and safety states", [
        Panel("E1", "Selection during fling", "Spheres and the video badge draw on top of C exactly "
              "as on A/B; taps unchanged.", selection()),
        Panel("E2", "Revoked mid-fling · dark", "Revoked or edited items lose their entry at once and "
              "fall back to D; no stale colour.", revoked()),
        Panel("E3", "200 % font · 4 columns", "Only the header grows; tiles and quadrants unchanged.",
              fling("light", 4, 2.0)),
        Panel("E4", "Empty / denied", "Existing empty and denied states unchanged; no fill.", empty_grant()),
    ], cols=4, scale=0.5)
    b.notes("Contract for Dev and pre-merge Review", [
        "Colour table: primitive in-memory LongArray (8 bytes per item), keyed by the same cacheKeyPrefix "
        "(media key, revision, publication epoch) GridTilePreview already uses; filled off main only from "
        "micro warm work that already runs (MicroThumbnailWarmer); never an extra disk decode, never persisted.",
        "Clear or reject on revoke, delete, edit (revision change), reorder, cache reset, cancelled warm and "
        "publication-epoch change. A miss is D, never a guess from a neighbour.",
        "Rotation and pinch level changes: C follows the cell, like A and B; FLOW-1 other-level copy (B) "
        "still wins over C.",
        "Pre-merge proof: exact-head emulator captures of S1-S4, E1, E2 at 4 and 7 columns in light and dark, "
        "plus the #1099 coverage probe split into real bitmap / colour / uncovered.",
    ])
    b.footer(f"tools/design/perf_a2c_preflight.py · main {MAIN_SHA} · unit {ISSUE}1112")
    return b


def validate(board: Board, image: Image.Image) -> list[str]:
    problems = []
    if image.width <= 0 or image.height <= 0:
        problems.append("empty board")
    # The C state must stay inside its cell: draw one tile on a probe screen and check the gutter.
    s = Screen(FONTS, theme="light")
    tile = (DEVICE_W - px(L.GAP) * 3) / 4
    draw_tile(s, (0, 0, tile, tile), 5, COLOUR)
    gx = int(round(tile)) + 1
    if s.img.getpixel((gx, 10)) != Image.new("RGB", (1, 1), s.t["ground"]).getpixel((0, 0)):
        problems.append("C state paints into the gutter")
    if len(set(quad_colours(64, 64, 5))) < 2:
        problems.append("quadrants are not distinct")
    return problems


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--font-dir")
    ap.add_argument("--allow-fallback-font", action="store_true")
    ap.add_argument("--out", default=str(OUT))
    ap.add_argument("--check", action="store_true")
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
        print(f"OK: {FILE} {image.width}x{image.height}; panels {board.panel_codes}")
        return 0
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    path = out / FILE
    image.save(path, optimize=True)
    man = {
        "file": FILE,
        "size": list(image.size),
        "sha256": hashlib.sha256(path.read_bytes()).hexdigest(),
        "device_frame_px": [DEVICE_W, DEVICE_H],
        "panels": board.panel_codes,
        "generator": "tools/design/perf_a2c_preflight.py",
        "unit": ISSUE + "1112",
        "parent": ISSUE + "119",
        "source_pointers_main": MAIN_SHA,
        "binary_status": f"rendered with {src.describe()}; Pillow {__import__('PIL').__version__}",
    }
    (out / MANIFEST).write_text(json.dumps(man, indent=2) + "\n")
    print(f"wrote {path} {image.width}x{image.height}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
