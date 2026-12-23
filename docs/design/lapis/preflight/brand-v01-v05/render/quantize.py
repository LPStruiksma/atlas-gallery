#!/usr/bin/env python3
"""BRAND-VE1 follow-up (#1488): shrink rendered panel PNGs to an adaptive
256-colour palette (same approach as the merged sheet-v0N.png files).
Usage: python3 -I quantize.py FILE.png [...]  (png.mjs calls it when Pillow exists)."""
import sys
from PIL import Image

for p in sys.argv[1:]:
    im = Image.open(p).convert("RGB")
    im.quantize(colors=256, method=Image.Quantize.MEDIANCUT, dither=Image.Dither.NONE).save(p, optimize=True)
