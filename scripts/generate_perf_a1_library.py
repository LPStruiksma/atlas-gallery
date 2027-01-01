#!/usr/bin/env python3
"""Writes the photos of the PERF-A1A scale arm as one gzip tar (#603).

The seed test used to insert them through MediaStore, one by one: 81 minutes for
150,000 rows, so 250,000 did not fit in the job at all. They are unpacked on the
emulator's media volume instead and MediaProvider scans them itself, as in PERF-SCAN-1B.

The files are what the seed test wrote: six invented PNG shapes in turn, without EXIF,
dated by their modification time. The first 150,000 are nine photos per day, back from
2023; every photo after that adds to the same days (six more per day up to 250,000), so
the larger library holds the smaller one. PerfA1CachedFirstFrameBenchmarkTest checks
names, days and sizes against its own copy of these rules.
"""
import argparse
import struct
import zlib

from generate_perf_scan_1b_library import write_pictures

FOLDER = "ATLAS-PerfA1A"
PREFIX = "IMG_PERFA1A_"
SHAPES = ((96, 160), (160, 96), (96, 96), (72, 192), (192, 72), (128, 96))
FIRST = 150_000
NEWEST = 1_700_000_000
DAY = 86_400


def taken_seconds(index: int) -> int:
    day = (index - 1) // 9 if index <= FIRST else (index - 1 - FIRST) // 6
    return NEWEST - day * DAY


def png(shape: int) -> bytes:
    """One colour per shape, with a white line above and a black one below."""
    width, height = SHAPES[shape]
    number = shape + 1
    colour = bytes((number * 27, 90 + number * 13, 220 - number * 17))
    rows = b"".join(
        b"\0" + (b"\xff\xff\xff" if y < 6 else b"\0\0\0" if y >= height - 6 else colour) * width
        for y in range(height))

    def chunk(kind: bytes, body: bytes) -> bytes:
        return struct.pack(">I", len(body)) + kind + body + struct.pack(">I", zlib.crc32(kind + body))

    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)) +
            chunk(b"IDAT", zlib.compress(rows, 9)) + chunk(b"IEND", b""))


def pictures(first: int, last: int):
    shapes = [png(shape) for shape in range(len(SHAPES))]
    for index in range(first, last + 1):
        yield f"{PREFIX}{index}.png", shapes[(index - 1) % len(shapes)], taken_seconds(index)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("output")
    parser.add_argument("--first", type=int, default=1)
    parser.add_argument("--last", type=int, required=True)
    options = parser.parse_args()
    write_pictures(options.output, FOLDER, pictures(options.first, options.last))
    print(f"library={options.output} files={options.last - options.first + 1}")
