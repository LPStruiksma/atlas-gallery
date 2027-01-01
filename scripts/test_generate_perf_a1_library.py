#!/usr/bin/env python3
"""Offline check of the PERF-A1A library writer: names, days, picture shapes and ownership."""
import collections
import pathlib
import struct
import sys
import tarfile
import tempfile
import unittest
import zlib

sys.path.insert(0, str(pathlib.Path(__file__).parent))
import generate_perf_a1_library as library  # noqa: E402


class LibraryTest(unittest.TestCase):
    def test_the_larger_library_adds_to_the_days_of_the_smaller_one(self):
        small = collections.Counter(library.taken_seconds(index) for index in range(1, 150_001))
        large = collections.Counter(library.taken_seconds(index) for index in range(1, 250_001))
        self.assertEqual(16_667, len(small))
        self.assertEqual(set(small), set(large))
        self.assertEqual(9, small[library.NEWEST])
        self.assertEqual(15, large[library.NEWEST])
        self.assertGreater(min(large), 0, "a time before 1970 is not kept by every file system")

    def test_the_files(self):
        with tempfile.TemporaryDirectory() as folder:
            path = f"{folder}/library.tar.gz"
            library.write_pictures(path, library.FOLDER, library.pictures(149_999, 150_002))
            with tarfile.open(path) as tar:
                files = [entry for entry in tar.getmembers() if entry.isfile()]
                self.assertEqual([f"ATLAS-PerfA1A/IMG_PERFA1A_{index}.png" for index in range(149_999, 150_003)],
                                 [entry.name for entry in files])
                self.assertEqual([library.taken_seconds(index) for index in range(149_999, 150_003)],
                                 [entry.mtime for entry in files])
                self.assertTrue(all(entry.uid == entry.gid == 1023 for entry in files))
                for index, entry in zip(range(149_999, 150_003), files):
                    data = tar.extractfile(entry).read()
                    self.assertEqual(library.SHAPES[(index - 1) % 6], struct.unpack(">II", data[16:24]))

    def test_a_picture_has_its_colour_between_two_lines(self):
        for shape, (width, height) in enumerate(library.SHAPES):
            data = library.png(shape)
            size = struct.unpack(">I", data[33:37])[0]
            self.assertEqual(b"IDAT", data[37:41])
            raw = zlib.decompress(data[41:41 + size])
            row = 1 + 3 * width
            self.assertEqual(row * height, len(raw))
            self.assertEqual(b"\xff" * 3, raw[1:4])
            self.assertEqual(bytes(((shape + 1) * 27, 90 + (shape + 1) * 13, 220 - (shape + 1) * 17)),
                             raw[6 * row + 1:6 * row + 4])
            self.assertEqual(b"\0" * 3, raw[(height - 1) * row + 1:(height - 1) * row + 4])


if __name__ == "__main__":
    unittest.main()
