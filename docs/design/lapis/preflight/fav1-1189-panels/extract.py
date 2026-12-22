#!/usr/bin/env python3
"""Split the pinned FAV-1 preflight sheet into individually openable files (atlas-gallery #1315, for #1189).

    python3 docs/design/lapis/preflight/fav1-1189-panels/extract.py           # write files + manifest.json
    python3 docs/design/lapis/preflight/fav1-1189-panels/extract.py --check   # rebuild in memory, compare

Why: the merged sheet ``fav1-1189.png`` (3480 x 18369, 1.8 MB) came back as an empty
body from a connector base64 fetch (#1189 comment 7273070787), so a reviewer could not
open it. This helper does not redraw or redesign anything. It

1. checks the pinned sheet's SHA-256 (from #1287, edab7a05);
2. re-runs the pinned generator ``tools/design/fav1_preflight.py`` unchanged, and refuses
   to go on unless the re-render is byte-identical to the pinned sheet;
3. writes every annotated device frame of that same render at full 1080 x 2340 (``frames/``),
   saved with the generator's own ``save()`` (256-colour palette, no dither, as the sheet);
4. losslessly crops the pinned sheet (no resample, same palette) for each panel's title,
   caption and frame as placed on the sheet (``board/panel-*.png``), and for every
   non-frame section: header, legend, tables, notes, footer (``board/section-*.png``);
5. proves each full frame is the one on the sheet: scaled exactly as ``Board`` scales it, its
   pixels must equal the unquantized re-render at the recorded rectangle (inside the 1 px
   outline the sheet strokes over the frame edge), and the remaining difference against the
   pinned sheet, which is only the sheet-wide 256-colour palette, is recorded in ``manifest.json``.

Only the generator's synthetic gradients are involved; nothing else is read.
"""

from __future__ import annotations

import argparse
import hashlib
import io
import json
import sys
from pathlib import Path

from PIL import Image, ImageChops, ImageStat

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[4]
TOOLS = REPO / "tools/design"
sys.path.insert(0, str(TOOLS))

import fav1_preflight as G  # noqa: E402
from lapis_board import BOARD_W, GUTTER, MARGIN  # noqa: E402
from lapis_kit import DEVICE_H, DEVICE_W, Fonts, find_fonts  # noqa: E402

SOURCE = REPO / "docs/design/lapis/preflight/fav1-1189.png"
SOURCE_SHA = "fbfabb49b56cb3e411cc0a1d55d905013bcea636cee21948ba57e362e5f5f3fc"
SOURCE_COMMIT = "edab7a05bc90fa43cca7624d8e03ce30ecf8477c"
SOURCE_SIZE = (3480, 18369)
RAW = "https://raw.githubusercontent.com/LPStruiksma/atlas-gallery/{sha}/docs/design/lapis/preflight/"

# Section order as built by fav1_preflight.build(): header, heroes, 6 grids, 6 tables, 2 notes, footer.
SECTION_KINDS = (["header", "heroes"] + ["grid"] * 6 + ["table"] * 6 + ["notes"] * 2 + ["footer"])
SECTION_NAMES = ["header", "heroes",
                 "grid-A-entry", "grid-B-page", "grid-C-mark", "grid-D-search", "grid-E-states", "grid-F-a11y",
                 "table-1-navigation", "table-2-state-matrix", "table-3-source-pointers",
                 "table-4-reference", "table-5-tokens", "table-6-mock-vs-runtime",
                 "notes-1-open-questions", "notes-2-obligations", "footer"]
GRID_LAYOUT = [6, 5, 6, 5, 5, 5]  # cols per grid section, as in build()


def sha(b: bytes) -> str:
    return hashlib.sha256(b).hexdigest()


def png_bytes(img: Image.Image, palette_like_sheet: bool) -> bytes:
    buf = io.BytesIO()
    if palette_like_sheet:
        # Same call as fav1_preflight.save(), so a frame is stored exactly as the sheet was.
        img.quantize(colors=256, method=Image.Quantize.MEDIANCUT, dither=Image.Dither.NONE).save(buf, "PNG",
                                                                                                optimize=True)
    else:
        img.save(buf, "PNG", optimize=True)
    return buf.getvalue()


def panel_rects(board) -> tuple[list[tuple[int, int]], dict]:
    """Recompute each section's y-range and each panel's rectangles from the board's own sections."""
    secs, y = [], 0
    for s in board.sections:
        secs.append((y, y + s.height))
        y += s.height
    if len(secs) != len(SECTION_NAMES):
        raise SystemExit(f"FAIL section count {len(secs)} != {len(SECTION_NAMES)}; generator changed")
    codes = list(board.panel_codes)
    rects = {}
    # Heroes (section 1): full-scale frames at top=150.
    hy = secs[1][0]
    for i, code in enumerate(codes[:2]):
        x = MARGIN + i * (DEVICE_W + GUTTER)
        rects[code] = {"scale": 1.0, "section": SECTION_NAMES[1],
                       "frame": [x, hy + 150, x + DEVICE_W, hy + 150 + DEVICE_H],
                       "panel": [x - 2, hy, x + DEVICE_W + 2, hy + 150 + DEVICE_H + 2]}
    legend_x = MARGIN + 2 * (DEVICE_W + GUTTER)
    legend = [legend_x, secs[1][0], BOARD_W - MARGIN, secs[1][1]]
    # Grids (sections 2-7): same arithmetic as Board.grid.
    idx = 2
    cap2 = board.f(400, 23)
    for sec_i, cols in zip(range(2, 8), GRID_LAYOUT):
        n = {2: 6, 3: 5, 4: 8, 5: 3, 6: 5, 7: 2}[sec_i]
        group = codes[idx:idx + n]
        idx += n
        fw, fh = int(DEVICE_W * 0.5), int(DEVICE_H * 0.5)
        gap = (BOARD_W - 2 * MARGIN - cols * fw) // max(1, cols - 1)
        y = secs[sec_i][0] + 90
        for r0 in range(0, len(group), cols):
            row = group[r0:r0 + cols]
            ch = max(board._measure_wrap(caption_of(c), fw, cap2, 29) for c in row)
            rh = 50 + ch + 16 + fh + 50
            for i, code in enumerate(row):
                x = MARGIN + i * (fw + gap)
                fy = y + 50 + ch + 16
                rects[code] = {"scale": 0.5, "section": SECTION_NAMES[sec_i],
                               "frame": [x, fy, x + fw, fy + fh],
                               "panel": [x - 1, y, x + fw + 1, fy + fh + 1]}
            y += rh
    if idx != len(codes):
        raise SystemExit("FAIL panel grouping does not cover every code")
    return secs, {"rects": rects, "legend": legend}


_CAPTIONS: dict[str, tuple[str, str]] = {}


def caption_of(code: str) -> str:
    return _CAPTIONS[code][1]


def capture_captions() -> None:
    """Record each Panel's title and caption as build() creates them, without editing the generator."""
    real = G.Panel

    def spy(code, title, caption, screen, annotate=True):
        _CAPTIONS[code] = (title, caption)
        return real(code, title, caption, screen, annotate)

    G.Panel = spy


def build_all(font_dir: str | None):
    capture_captions()
    src = find_fonts(font_dir, REPO, False)
    board = G.build(Fonts(src))
    sheet = board.render()
    board.rgb = sheet
    buf = io.BytesIO()
    sheet.quantize(colors=256, method=Image.Quantize.MEDIANCUT, dither=Image.Dither.NONE).save(buf, "PNG",
                                                                                              optimize=True)
    return board, buf.getvalue(), src


def outputs(board, rerender: bytes, src) -> tuple[dict[str, bytes], dict]:
    pinned = SOURCE.read_bytes()
    if sha(pinned) != SOURCE_SHA:
        raise SystemExit(f"FAIL pinned sheet SHA {sha(pinned)} != {SOURCE_SHA}")
    if sha(rerender) != SOURCE_SHA:
        raise SystemExit(f"FAIL re-render SHA {sha(rerender)} != pinned {SOURCE_SHA}; frames would not match")
    sheet = Image.open(io.BytesIO(pinned))
    sheet.load()
    if sheet.size != SOURCE_SIZE:
        raise SystemExit(f"FAIL sheet size {sheet.size}")
    sheet_rgb = sheet.convert("RGB")
    secs, geo = panel_rects(board)
    files: dict[str, bytes] = {}
    entries = []
    screens = dict(zip(board.panel_codes, board.generated_screens))
    for order, code in enumerate(board.panel_codes, 1):
        frame = screens[code].img.convert("RGB")
        if frame.size != (DEVICE_W, DEVICE_H):
            raise SystemExit(f"FAIL {code} frame {frame.size}")
        r = geo["rects"][code]
        fx0, fy0, fx1, fy1 = r["frame"]
        placed = frame if r["scale"] == 1.0 else frame.resize((fx1 - fx0, fy1 - fy0), Image.LANCZOS)
        w, h = fx1 - fx0, fy1 - fy0
        inner = (fx0 + 1, fy0 + 1, fx1 - 1, fy1 - 1)
        if ImageChops.difference(placed.crop((1, 1, w - 1, h - 1)), board.rgb.crop(inner)).getbbox():
            raise SystemExit(f"FAIL {code}: frame is not the re-render's pixels at {r['frame']}")
        diff = ImageChops.difference(placed, sheet_rgb.crop(tuple(r["frame"])))
        mean = round(sum(ImageStat.Stat(diff).mean) / 3, 3)
        peak = max(hi for _, hi in diff.getextrema())
        title, caption = _CAPTIONS[code]
        f_name = f"frames/{order:02d}-{code}.png"
        files[f_name] = png_bytes(screens[code].img, True)
        b_name = f"board/panel-{order:02d}-{code}.png"
        files[b_name] = png_bytes(sheet.crop(tuple(r["panel"])), False)
        entries.append({"code": code, "title": title, "caption": caption, "variant": screens[code].variant,
                        "section": r["section"], "sheet_scale": r["scale"],
                        "frame_file": f_name, "board_crop_file": b_name,
                        "sheet_frame_rect_xyxy": r["frame"], "sheet_panel_rect_xyxy": r["panel"],
                        "frame_vs_rerender": "identical inside the 1 px sheet outline",
                        "frame_vs_pinned_sheet": {"mean_abs_diff": mean, "max_abs_diff": peak,
                                                  "cause": "sheet-wide 256-colour palette and frame outline"}})
    sections = []
    for i, (name, kind, (y0, y1)) in enumerate(zip(SECTION_NAMES, SECTION_KINDS, secs)):
        if kind in ("heroes", "grid"):
            continue  # frames and their captions are in board/panel-*.png
        rect = [0, y0, BOARD_W, y1]
        fname = f"board/section-{i:02d}-{name}.png"
        files[fname] = png_bytes(sheet.crop(tuple(rect)), False)
        sections.append({"name": name, "file": fname, "sheet_rect_xyxy": rect})
    lg = list(geo["legend"])
    # The legend column is shorter than the hero frames: stop 30 px below its last ink.
    region = sheet_rgb.crop(tuple(lg))
    ink = ImageChops.difference(region, Image.new("RGB", region.size, region.getpixel((region.width - 1,
                                                                                         region.height - 1))))
    lg[3] = min(lg[3], lg[1] + ink.getbbox()[3] + 30)
    files["board/section-01-heroes-legend.png"] = png_bytes(sheet.crop(tuple(lg)), False)
    sections.insert(1, {"name": "heroes-legend", "file": "board/section-01-heroes-legend.png",
                        "sheet_rect_xyxy": lg})
    grid_titles = [{"name": SECTION_NAMES[i], "sheet_rect_xyxy": [0, secs[i][0], BOARD_W, secs[i][0] + 90]}
                   for i in range(2, 8)]
    meta = {"panels": entries, "sections": sections, "grid_title_rects": grid_titles, "src": src}
    return files, meta


def manifest(files: dict[str, bytes], meta: dict) -> dict:
    per_file = {}
    for name, data in sorted(files.items()):
        im = Image.open(io.BytesIO(data))
        per_file[name] = {"sha256": sha(data), "bytes": len(data), "size_px": list(im.size), "mode": im.mode}
    src = meta["src"]
    for e in meta["panels"]:
        e["frame"] = per_file[e["frame_file"]]
        e["board_crop"] = per_file[e["board_crop_file"]]
    for s in meta["sections"]:
        s.update(per_file[s["file"]])
    return {
        "unit": G.ISSUE + "1315",
        "parent": G.ISSUE + "1189",
        "source": {
            "file": "docs/design/lapis/preflight/fav1-1189.png",
            "commit": SOURCE_COMMIT,
            "sha256": SOURCE_SHA,
            "size_px": list(SOURCE_SIZE),
            "raw_url": RAW.format(sha=SOURCE_COMMIT) + "fav1-1189.png",
            "generator": "tools/design/fav1_preflight.py (unchanged)",
            "rerender_byte_identical": True,
            "font_sha256": {f: sha((src.directory / f).read_bytes()) for f in ("funnel_display.ttf",
                                                                                "funnel_sans.ttf")},
            "pillow": Image.__version__,
        },
        "how": {
            "frames": "full 1080x2340 annotated device frames from the byte-identical re-render, saved with the "
                      "generator's own save() (256-colour MEDIANCUT palette, no dither); no upscale, no redraw",
            "board": "lossless crops of the pinned sheet (same palette, no resample) at the recorded rectangles",
            "rect_convention": "[x0, y0, x1, y1] in sheet pixels, x1/y1 exclusive",
            "reproduce": "python3 docs/design/lapis/preflight/fav1-1189-panels/extract.py --check",
        },
        "panel_count": len(meta["panels"]),
        "panels": meta["panels"],
        "sections": meta["sections"],
        "grid_title_rects": meta["grid_title_rects"],
        "synthetic_only": True,
    }


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--font-dir")
    ap.add_argument("--check", action="store_true", help="rebuild in memory and compare with committed files")
    args = ap.parse_args(argv)
    board, rerender, src = build_all(args.font_dir)
    files, meta = outputs(board, rerender, src)
    man = manifest(files, meta)
    codes = [p["code"] for p in man["panels"]]
    if tuple(codes) != G.PANELS:
        print("FAIL panel codes", codes)
        return 1
    man_bytes = (json.dumps(man, indent=2, ensure_ascii=False) + "\n").encode()
    if args.check:
        bad = [n for n, d in files.items() if not (HERE / n).is_file() or (HERE / n).read_bytes() != d]
        if (HERE / "manifest.json").read_bytes() != man_bytes:
            bad.append("manifest.json")
        for n in bad:
            print("FAIL differs or missing:", n)
        if bad:
            return 1
        print(f"OK: {len(files)} files and manifest.json match; source {SOURCE_SHA[:12]} re-render identical")
        return 0
    for name, data in files.items():
        p = HERE / name
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_bytes(data)
    (HERE / "manifest.json").write_bytes(man_bytes)
    worst = max(p["frame_vs_pinned_sheet"]["mean_abs_diff"] for p in man["panels"])
    print(f"wrote {len(files)} files + manifest.json; 31 panels; worst frame-vs-sheet mean diff {worst}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
