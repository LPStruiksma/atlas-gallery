#!/usr/bin/env python3
"""Offline check of the PERF-SCAN-1B library writer: names, times and EXIF."""
import importlib.util
import pathlib
import struct
import tarfile
import tempfile
import unittest

_spec = importlib.util.spec_from_file_location(
    "library", pathlib.Path(__file__).with_name("generate_perf_scan_1b_library.py"))
library = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(library)


class LibraryTest(unittest.TestCase):
    def test_every_file_has_its_own_name_and_time(self):
        with tempfile.TemporaryDirectory() as folder:
            path = f"{folder}/library.tar.gz"
            library.write_library(path, 25)
            with tarfile.open(path) as tar:
                files = [entry for entry in tar.getmembers() if entry.isfile()]
                self.assertEqual(25, len({entry.name for entry in files}))
                self.assertEqual(25, len({entry.mtime for entry in files}))
                self.assertEqual(5, sum(entry.name.endswith(".png") for entry in files))
                self.assertTrue(all(entry.uid == entry.gid == 1023 for entry in files))
                self.assertTrue(all(entry.name.startswith("ATLAS-PerfScan1B/ATLAS_PERFSCAN1B_") for entry in files))

    def test_jpeg_carries_the_capture_time_and_offset(self):
        name, data, captured = library.picture(1)
        self.assertTrue(name.endswith(".jpg"))
        self.assertEqual(library.FIRST_CAPTURE + library.SPACING_SECONDS, captured)
        self.assertEqual(b"\xff\xd8\xff\xe1", data[:4])
        size = struct.unpack(">H", data[4:6])[0]
        segment = data[6:4 + size]
        self.assertIn(b"2015:01:01 00:20:00\0+00:00\0", segment)
        self.assertEqual(b"\xff\xe0", data[4 + size:6 + size])


if __name__ == "__main__":
    unittest.main()
