#!/usr/bin/env python3
"""Render the thirteen People design frames without silently fetching imagery.

Usage: python render_frames.py --output /tmp/people-preflight
Dependencies: pip install cairosvg Pillow
The generated PNGs are review aids, not Android device evidence.
"""

import argparse
import base64
import hashlib
import json
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET

FRAMES = (
    "01-grid.svg", "02-constellation.svg", "03-one-selected.svg",
    "04-pair-sheet.svg", "05-pair-results.svg", "06-three-people.svg",
    "07-no-reviewed.svg", "08-light-constellation.svg",
    "09-dark-constellation.svg", "10-font-200-percent.svg",
    "11-more-than-twelve.svg", "12-indexing.svg", "13-unavailable.svg",
)
SVG = "{http://www.w3.org/2000/svg}"
XLINK = "{http://www.w3.org/1999/xlink}href"
DATA_IMAGE = re.compile(r"^data:image/(?:jpeg|png|webp);base64,([A-Za-z0-9+/=]+)$")


def inspect_svg(path):
    root = ET.parse(path).getroot()
    if root.tag != SVG + "svg" or root.get("viewBox") != "0 0 1080 2340":
        raise ValueError(f"{path.name}: expected SVG viewBox 0 0 1080 2340")
    if root.get("width") != "1080" or root.get("height") != "2340":
        raise ValueError(f"{path.name}: expected 1080x2340 viewport")
    image_hashes = []
    for element in root.iter(SVG + "image"):
        href = element.get("href") or element.get(XLINK) or ""
        match = DATA_IMAGE.fullmatch(href)
        if not match:
            raise ValueError(f"{path.name}: non-embedded image source {href!r}; offline proof requires data:image/…;base64")
        try:
            data = base64.b64decode(match.group(1), validate=True)
        except (ValueError, base64.binascii.Error) as exc:
            raise ValueError(f"{path.name}: invalid embedded image: {exc}") from exc
        if not data:
            raise ValueError(f"{path.name}: embedded image has zero bytes")
        image_hashes.append(hashlib.sha256(data).hexdigest())
    return sorted(set(image_hashes))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, default=Path(__file__).resolve().parent)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()

    try:
        import cairosvg
        from PIL import Image, ImageDraw
    except ImportError as exc:
        parser.error(f"render dependencies unavailable: {exc}; install cairosvg Pillow")

    source = args.source.resolve()
    output = args.output.resolve()
    records = []
    # Preflight the complete set before writing anything, so missing images cannot
    # turn into plausible-looking but incomplete contact sheets.
    try:
        for name in FRAMES:
            path = source / name
            if not path.is_file():
                raise ValueError(f"missing design frame: {path}")
            images = inspect_svg(path)
            if name not in {"07-no-reviewed.svg", "12-indexing.svg", "13-unavailable.svg"} and not images:
                raise ValueError(f"{name}: expected an embedded portrait or pair-photo sample")
            records.append({"frame": name, "svg_sha256": hashlib.sha256(path.read_bytes()).hexdigest(),
                            "embedded_image_sha256": images})
    except (OSError, ET.ParseError, ValueError) as exc:
        parser.exit(2, f"preflight cannot render: {exc}\n")

    output.mkdir(parents=True, exist_ok=True)
    thumbs = []
    for record in records:
        name = record["frame"]
        png = output / name.replace(".svg", ".png")
        try:
            cairosvg.svg2png(url=str(source / name), write_to=str(png),
                             output_width=1080, output_height=2340)
            with Image.open(png) as picture:
                picture.load()
                if picture.size != (1080, 2340):
                    raise ValueError(f"wrong rendered size {picture.size}")
                thumb = picture.convert("RGB").resize((270, 585))
            record["png_sha256"] = hashlib.sha256(png.read_bytes()).hexdigest()
            thumbs.append(thumb)
        except Exception as exc:
            parser.exit(2, f"render failed for {name}: {type(exc).__name__}: {exc}\n")

    columns, tile_w, tile_h = 4, 288, 625
    rows = (len(thumbs) + columns - 1) // columns
    sheet = Image.new("RGB", (columns * tile_w, rows * tile_h), "#ffffff")
    draw = ImageDraw.Draw(sheet)
    for index, (record, thumb) in enumerate(zip(records, thumbs)):
        x, y = (index % columns) * tile_w + 9, (index // columns) * tile_h + 9
        sheet.paste(thumb, (x, y))
        draw.text((x, y + 590), record["frame"], fill="#111111")
    sheet.save(output / "contact-sheet.png")
    report = {"source": str(source), "frames": records,
              "limits": ["No verified rights or identity provenance is inferred from embedded bytes.",
                         "Manual crop, contrast, 200%-font overflow and focus review still required.",
                         "These are SVG renders, not Android screenshots or TalkBack evidence."]}
    (output / "render-report.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(f"Rendered {len(records)} offline SVG frames and contact-sheet.png into {output}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
