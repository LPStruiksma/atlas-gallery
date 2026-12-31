#!/usr/bin/env python3
"""Writes 1,500 invented 1600x1200 pictures as one tar for perf_release_ab.py."""
import io
import random
import sys
import tarfile
import time

from PIL import Image, ImageDraw

COUNT, SCENES, FIRST = 1_500, 24, 1_760_000_000

random.seed(1232)
scenes = []
for _ in range(SCENES):
    image = Image.new("RGB", (1600, 1200), tuple(random.randrange(60, 220) for _ in range(3)))
    draw = ImageDraw.Draw(image)
    for _ in range(160):
        x, y, r = random.randrange(1600), random.randrange(1200), random.randrange(10, 180)
        draw.ellipse((x - r, y - r, x + r, y + r), fill=tuple(random.randrange(256) for _ in range(3)))
    scenes.append(image)
with tarfile.open(sys.argv[1], "w") as tar:
    for i in range(COUNT):
        taken = FIRST - i * 5_400
        exif = Image.Exif()
        exif.get_ifd(0x8769)[0x9003] = time.strftime("%Y:%m:%d %H:%M:%S", time.gmtime(taken))
        data = io.BytesIO()
        scenes[i % SCENES].save(data, "JPEG", quality=85, exif=exif)
        entry = tarfile.TarInfo(f"ATLAS-ReleaseAB/ATLAS_AB_{i:04d}.jpg")
        entry.size, entry.mtime, entry.uid, entry.gid, entry.mode = data.tell(), taken, 1023, 1023, 0o664
        data.seek(0)
        tar.addfile(entry, data)
