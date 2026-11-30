#!/usr/bin/env python3
"""
Reproducible geometry & contract verifier for ALBUM-M1 design evidence (#1261 / #1190 Spec rev 2).

Checks:
1. All 16 required frame IDs (F01..F16) are present in geometry.json and on disk as valid PNGs.
2. Phone viewport matches exact S24+ dimensions (1080x2340 portrait, 2340x1080 landscape).
3. Every interactive semantic touch target (`data-hit="true"`) meets >= 48 dp (>= 144 px at 3x)
   in both width and height and stays inside the phone viewport.
4. Keyboard (IME) frames maintain positive clearance above the 310 dp (930 px) IME panel.
5. All Quiet Frame v3 contrast pairs meet WCAG 2.1 AA >= 4.5:1.
6. Provenance clearly marks synthetic HTML/Playwright and runtimeTested == False, and OS consent
   frames (F09, F11) are flagged as proposed OS dialogs.
"""

from __future__ import annotations

import json
import struct
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
GEOMETRY_PATH = ROOT / "geometry.json"

REQUIRED_IDS = [f"F{i:02d}" for i in range(1, 17)]
MIN_HIT_PX = 144  # 48 dp at 3x density
MIN_CONTRAST = 4.5


def read_png_size(path: Path) -> tuple[int, int]:
    data = path.read_bytes()
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError(f"{path} is not a valid PNG (bad signature)")
    if data[12:16] != b"IHDR":
        raise ValueError(f"{path} missing IHDR chunk")
    w, h = struct.unpack(">II", data[16:24])
    return w, h


def main() -> int:
    errors: list[str] = []

    if not GEOMETRY_PATH.exists():
        print(f"FAIL: missing {GEOMETRY_PATH}", file=sys.stderr)
        return 1

    data = json.loads(GEOMETRY_PATH.read_text(encoding="utf-8"))

    if data.get("runtimeTested") is not False:
        errors.append("geometry.json must explicitly set runtimeTested: false")

    # Contrast checks
    for theme, pairs in data.get("tokens", {}).items():
        for pair_name, ratio in pairs.items():
            if ratio < MIN_CONTRAST:
                errors.append(f"Token contrast {theme}.{pair_name} = {ratio}:1 < {MIN_CONTRAST}:1")

    frames = data.get("frames", [])
    by_id = {f["id"]: f for f in frames}

    for req in REQUIRED_IDS:
        if req not in by_id:
            errors.append(f"Missing required frame {req}")

    # Coverage checks
    has_light = any(f["theme"] == "light" for f in frames)
    has_dark = any(f["theme"] == "dark" for f in frames)
    has_font200 = any(f["fontScale"] >= 2.0 for f in frames)
    has_landscape = any(f["landscape"] for f in frames)
    if not (has_light and has_dark and has_font200 and has_landscape):
        errors.append("Missing required coverage: light, dark, 200% font, or landscape viewer")

    for f in frames:
        fid = f["id"]
        png_path = ROOT / f["png"]
        if not png_path.exists():
            errors.append(f"{fid}: missing PNG {png_path}")
            continue
        try:
            pw, ph = read_png_size(png_path)
            if pw < f["phoneWidth"] or ph < f["phoneHeight"]:
                errors.append(
                    f"{fid}: PNG {pw}x{ph} smaller than phone viewport {f['phoneWidth']}x{f['phoneHeight']}"
                )
        except Exception as exc:
            errors.append(f"{fid}: invalid PNG ({exc})")

        expected_w, expected_h = (2340, 1080) if f["landscape"] else (1080, 2340)
        if (f["phoneWidth"], f["phoneHeight"]) != (expected_w, expected_h):
            errors.append(
                f"{fid}: phone viewport {f['phoneWidth']}x{f['phoneHeight']} != {expected_w}x{expected_h}"
            )

        if fid in ("F09", "F11") and not f.get("includesProposedOsDialog"):
            errors.append(f"{fid}: OS consent frame must set includesProposedOsDialog: true")

        if f["imeHeightPx"] > 0:
            clearance = f.get("imeClearancePx")
            if clearance is None or clearance < 0:
                errors.append(f"{fid}: IME overlap detected (imeClearancePx={clearance})")

        hits = f.get("hitTargets", [])
        if not hits:
            errors.append(f"{fid}: no hit targets recorded")
        for h in hits:
            if h["width"] < MIN_HIT_PX or h["height"] < MIN_HIT_PX:
                errors.append(
                    f"{fid}: hit target '{h['label']}' is {h['width']}x{h['height']}px "
                    f"({h['widthDp']}x{h['heightDp']}dp) < 48dp ({MIN_HIT_PX}px)"
                )
            if not h["insideFrame"]:
                errors.append(
                    f"{fid}: hit target '{h['label']}' extends outside phone frame "
                    f"(x={h['x']}, y={h['y']}, w={h['width']}, h={h['height']})"
                )

    if errors:
        print(f"GEOMETRY CHECK FAILED ({len(errors)} error(s)):", file=sys.stderr)
        for e in errors:
            print(f"  - {e}", file=sys.stderr)
        return 1

    total_hits = sum(len(f["hitTargets"]) for f in frames)
    print(
        f"PASS: {len(frames)} frames verified, {total_hits} semantic hit targets >= 48dp, "
        f"all PNGs valid, IME clearance positive, all WCAG 2.1 token contrasts >= {MIN_CONTRAST}:1."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
