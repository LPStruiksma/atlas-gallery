#!/usr/bin/env python3
"""
Reproducible geometry and contract verifier for ALBUM-M1 design evidence (#1261 / #1190 Spec rev 2).

Checks:
1. Every required frame ID is in geometry.json and on disk as a valid PNG, and png/ holds no stale PNG.
2. Phone viewport matches S24+ (1080x2340 portrait, 2340x1080 landscape).
3. Every interactive target (`data-hit="true"`) is >= 48 dp (>= 144 px at 3x) and inside the phone
   (a target scrolled partly out of its menu is checked for size only).
4. Focus order: every active target (not behind an open modal) has a focus number; numbers run 1..N
   with no gap or repeat; targets behind an open menu, sheet or dialog have none.
5. One state per phone: at most one open modal and at most one snackbar; when a modal is open,
   every target outside it is excluded from focus.
6. Keyboard frames keep positive clearance and label the 310 dp IME inset as assumed and runtime untested.
7. 200% frames carry the assumed AOSP nonlinear font mapping with measured: false.
8. Quiet Frame v3 contrast pairs meet WCAG 2.1 AA >= 4.5:1.
9. Provenance is synthetic with runtimeTested false; OS consent frames are flagged as proposed OS dialogs.
"""

from __future__ import annotations

import json
import struct
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
GEOMETRY_PATH = ROOT / "geometry.json"

REQUIRED_IDS = [
    "F01", "F01B", "F02", "F02B", "F03", "F04", "F05", "F05B", "F05C", "F05D", "F06",
    "F07", "F07B", "F07C", "F07D", "F07E", "F08", "F09",
    "F10", "F10B", "F10C", "F10D", "F11", "F11B", "F11C", "F11D", "F11E", "F11F",
    "F12", "F12B", "F13", "F13B", "F13C", "F13D", "F13E", "F13F", "F13G",
    "F14", "F14B", "F14C", "F14D", "F14E", "F15", "F16", "F16B", "F16C",
]
OS_DIALOG_IDS = {"F09", "F11"}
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


def check_frame(f: dict, errors: list[str]) -> None:
    fid = f["id"]
    png_path = ROOT / f["png"]
    if not png_path.exists():
        errors.append(f"{fid}: missing PNG {png_path}")
    else:
        try:
            pw, ph = read_png_size(png_path)
            if pw < f["phoneWidth"] or ph < f["phoneHeight"]:
                errors.append(f"{fid}: PNG {pw}x{ph} smaller than phone {f['phoneWidth']}x{f['phoneHeight']}")
        except Exception as exc:
            errors.append(f"{fid}: invalid PNG ({exc})")

    expected = (2340, 1080) if f["landscape"] else (1080, 2340)
    if (f["phoneWidth"], f["phoneHeight"]) != expected:
        errors.append(f"{fid}: phone viewport {f['phoneWidth']}x{f['phoneHeight']} != {expected[0]}x{expected[1]}")

    if (fid in OS_DIALOG_IDS) != bool(f.get("includesProposedOsDialog")):
        errors.append(f"{fid}: includesProposedOsDialog must be true exactly for {sorted(OS_DIALOG_IDS)}")

    if f["imeHeightPx"] > 0:
        clearance = f.get("imeClearancePx")
        if clearance is None or clearance < 0:
            errors.append(f"{fid}: IME overlap (imeClearancePx={clearance})")
        label = (f.get("imeLabel") or "").lower()
        if f.get("imeInsetSource") != "assumed-synthetic" or "assumed" not in label or "untested" not in label:
            errors.append(f"{fid}: IME inset must be labelled assumed and runtime untested (label={f.get('imeLabel')!r})")
        if "measured" in label:
            errors.append(f"{fid}: IME label claims a measurement: {f.get('imeLabel')!r}")

    if f.get("modalCount", 0) > 1:
        errors.append(f"{fid}: {f['modalCount']} modals open in one phone; one state per frame")
    if f.get("snackbarCount", 0) > 1:
        errors.append(f"{fid}: {f['snackbarCount']} snackbars in one phone; one feedback per frame")

    hits = f.get("hitTargets", [])
    if not hits:
        errors.append(f"{fid}: no hit targets recorded")
    active = [h for h in hits if not h["inert"]]
    for h in hits:
        if h["width"] < MIN_HIT_PX or h["height"] < MIN_HIT_PX:
            errors.append(
                f"{fid}: target '{h['label']}' is {h['width']}x{h['height']}px "
                f"({h['widthDp']}x{h['heightDp']}dp) < 48dp"
            )
        if not h["insideFrame"] and not h.get("clipped"):
            errors.append(f"{fid}: target '{h['label']}' extends outside the phone")
        if h["inert"] and h["focus"] is not None:
            errors.append(f"{fid}: '{h['label']}' is behind an open modal but has focus {h['focus']}")
        if not h["inert"] and h["focus"] is None:
            errors.append(f"{fid}: active target '{h['label']}' has no focus number")
    if f.get("modalCount", 0) == 1:
        for h in hits:
            if not h.get("inModal") and not h["inert"]:
                errors.append(f"{fid}: '{h['label']}' is behind the open modal but still in focus order")
    numbers = sorted(h["focus"] for h in active if h["focus"] is not None)
    if numbers != list(range(1, len(numbers) + 1)):
        errors.append(f"{fid}: focus numbers {numbers} are not 1..{len(numbers)} without gaps or repeats")


def main() -> int:
    errors: list[str] = []
    if not GEOMETRY_PATH.exists():
        print(f"FAIL: missing {GEOMETRY_PATH}", file=sys.stderr)
        return 1
    data = json.loads(GEOMETRY_PATH.read_text(encoding="utf-8"))

    if data.get("runtimeTested") is not False:
        errors.append("geometry.json must set runtimeTested: false")
    if data.get("imeInsetSource") != "assumed-synthetic":
        errors.append("geometry.json must set imeInsetSource: assumed-synthetic")
    mapping = data.get("fontScaleMapping") or {}
    if mapping.get("measured") is not False or "AOSP" not in mapping.get("source", "") or not mapping.get("toDp"):
        errors.append("fontScaleMapping must name the AOSP table, list toDp, and set measured: false")

    for theme, pairs in data.get("tokens", {}).items():
        for pair_name, ratio in pairs.items():
            if ratio < MIN_CONTRAST:
                errors.append(f"Token contrast {theme}.{pair_name} = {ratio}:1 < {MIN_CONTRAST}:1")

    frames = data.get("frames", [])
    by_id = {f["id"]: f for f in frames}
    for req in REQUIRED_IDS:
        if req not in by_id:
            errors.append(f"Missing required frame {req}")
    extra = set(by_id) - set(REQUIRED_IDS)
    if extra:
        errors.append(f"Frames not in REQUIRED_IDS: {sorted(extra)}")

    on_disk = {p.name for p in (ROOT / "png").glob("*.png")}
    listed = {Path(f["png"]).name for f in frames}
    if on_disk - listed:
        errors.append(f"Stale PNGs not in geometry.json: {sorted(on_disk - listed)}")

    if not (
        any(f["theme"] == "light" for f in frames)
        and any(f["theme"] == "dark" for f in frames)
        and any(f["fontScale"] >= 2.0 for f in frames)
        and any(f["landscape"] for f in frames)
    ):
        errors.append("Missing coverage: light, dark, 200% font or landscape viewer")

    for f in frames:
        check_frame(f, errors)

    if errors:
        print(f"GEOMETRY CHECK FAILED ({len(errors)} error(s)):", file=sys.stderr)
        for e in errors:
            print(f"  - {e}", file=sys.stderr)
        return 1

    total_hits = sum(len(f["hitTargets"]) for f in frames)
    focus = sum(1 for f in frames for h in f["hitTargets"] if h["focus"] is not None)
    print(
        f"PASS: {len(frames)} frames, {total_hits} targets >= 48dp, {focus} in focus order "
        f"(1..N per frame, background excluded under modals), one modal and one snackbar at most per frame, "
        f"IME inset labelled assumed, 200% mapping recorded, contrasts >= {MIN_CONTRAST}:1."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
