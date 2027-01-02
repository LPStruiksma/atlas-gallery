#!/usr/bin/env python3
"""Writes the PERF-SCAN-1B synthetic library as one gzip tar (#1557, #1547).

Inserting 270,000 rows one by one through MediaStore takes about 34 ms each on a
hosted emulator (150,000 rows took 85 minutes in perf-a1-scale run 48453636427),
longer than the benchmark job may run. The files are unpacked on the emulator's
media volume instead and MediaProvider scans them itself, as after a copy over USB.

Every file is a valid 1x1 picture with an invented name. Four in five are JPEGs
with an EXIF capture time, the rest PNGs without one, so both ways of dating a
photo are exercised.
"""
import argparse
import base64
import io
import struct
import tarfile
import time

FOLDER = "ATLAS-PerfScan1B"
PREFIX = "ATLAS_PERFSCAN1B_"
PNG = base64.b64decode(
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVQIHWP4z8DwHwAFgAI/ScL/nwAAAABJRU5ErkJggg==")
JPEG = base64.b64decode(
    "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDABsSFBcUERsXFhceHBsgKEIrKCUlKFE6PTBCYFVlZF9VXVtqeJmBanGQc1tdhbWG"
    "kJ6jq62rZ4C8ybqmx5moq6T/2wBDARweHigjKE4rK06kbl1upKSkpKSkpKSkpKSkpKSkpKSkpKSkpKSkpKSkpKSkpKSkpKSk"
    "pKSkpKSkpKSkpKSkpKT/wAARCAABAAEDASIAAhEBAxEB/8QAFQABAQAAAAAAAAAAAAAAAAAAAAT/xAAUEAEAAAAAAAAAAAAA"
    "AAAAAAAA/8QAFAEBAAAAAAAAAAAAAAAAAAAABP/EABQRAQAAAAAAAAAAAAAAAAAAAAD/2gAMAwEAAhEDEQA/AIgDBn//2Q==")
MEDIA_RW = 1023
FIRST_CAPTURE = 1_420_070_400  # 2015-01-01 UTC
SPACING_SECONDS = 1_200


def exif_segment(stamp: str) -> bytes:
    """APP1 with DateTimeOriginal and a UTC offset; nothing else."""
    date = stamp.encode("ascii") + b"\0"
    offset = b"+00:00\0"
    if len(date) != 20:
        raise ValueError(f"EXIF time must be 19 characters: {stamp!r}")
    exif_ifd = 8 + 2 + 12 + 4
    values = exif_ifd + 2 + 2 * 12 + 4
    tiff = struct.pack("<2sHI", b"II", 42, 8)
    tiff += struct.pack("<HHHIII", 1, 0x8769, 4, 1, exif_ifd, 0)
    tiff += struct.pack("<H", 2)
    tiff += struct.pack("<HHII", 0x9003, 2, len(date), values)
    tiff += struct.pack("<HHII", 0x9011, 2, len(offset), values + len(date))
    tiff += struct.pack("<I", 0) + date + offset
    body = b"Exif\0\0" + tiff
    return b"\xff\xe1" + struct.pack(">H", len(body) + 2) + body


def picture(index: int) -> tuple[str, bytes, int]:
    captured = FIRST_CAPTURE + index * SPACING_SECONDS
    if index % 5 == 4:
        return f"{PREFIX}{index:06d}.png", PNG, captured
    stamp = time.strftime("%Y:%m:%d %H:%M:%S", time.gmtime(captured))
    return f"{PREFIX}{index:06d}.jpg", JPEG[:2] + exif_segment(stamp) + JPEG[2:], captured


def write_pictures(path: str, folder_name: str, pictures) -> None:
    """[pictures] gives (file name, bytes, modification time in seconds) per file."""
    with tarfile.open(path, "w:gz", format=tarfile.USTAR_FORMAT, compresslevel=1) as tar:
        folder = tarfile.TarInfo(folder_name)
        folder.type, folder.mode, folder.uid, folder.gid = tarfile.DIRTYPE, 0o775, MEDIA_RW, MEDIA_RW
        tar.addfile(folder)
        for name, data, modified in pictures:
            entry = tarfile.TarInfo(f"{folder_name}/{name}")
            entry.size, entry.mtime, entry.mode = len(data), modified, 0o664
            entry.uid = entry.gid = MEDIA_RW
            tar.addfile(entry, io.BytesIO(data))


def write_library(path: str, count: int) -> None:
    write_pictures(path, FOLDER, (picture(index) for index in range(count)))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("output")
    parser.add_argument("--count", type=int, default=270_000)
    options = parser.parse_args()
    write_library(options.output, options.count)
    print(f"library={options.output} files={options.count}")
