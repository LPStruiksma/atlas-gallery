"""Offline regression fixture, also built by the JVM test."""
import sys
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory

import places_boundaries as pb


def square(x, y, size):
    return [[x, y], [x + size, y], [x + size, y + size], [x, y + size], [x, y]]


def fixture(path):
    outer, island = square(0, 0, 4), square(1, 1, 1)
    with path.open("wb") as out:
        writer = pb.Writer(out)
        writer.add(0, "AAA", "Alpha", [outer, island])
        writer.add(0, "BBB", "Beta", [island])
        writer.add(1, "BBB", "Province", [island])
        writer.add(2, "BBB", "County", [island])
        writer.add(0, "AAA", "Alpha", [square(-4, -4, 1)])
        writer.add(0, "CCC", "Overlap", [square(3, 3, 2)])
        writer.finish()


class BoundaryTest(unittest.TestCase):
    def test_round_trip(self):
        with TemporaryDirectory() as d:
            path = Path(d) / "fixture"
            fixture(path)
            with pb.load(path) as data:
                for lat, lon, expected in [
                    (1.5, 1.5, "BBB/Province/County"), (1, 1, "ambiguous"),
                    (1.5, .99995, "ambiguous"), (1.5, 1.00005, "ambiguous"),
                    (1.5, .999, "AAA"), (3.5, 3.5, "ambiguous"),
                    (-3.5, -3.5, "AAA"), (6, 6, "unknown"),
                    (0, -.00001, "ambiguous"), (91, 1, "unknown")
                ]:
                    with self.subTest(lat=lat, lon=lon):
                        self.assertEqual(expected, pb.lookup(data, lat, lon))

    def test_block_boundary_and_conflicting_parent(self):
        # The east edge falls in the second block. The third block closes the ring.
        ring = [[x, 0] for x in range(34)] + [[x, 1] for x in reversed(range(34))] + [[0, 0]]
        with TemporaryDirectory() as d:
            path = Path(d) / "blocks"
            with path.open("wb") as out:
                writer = pb.Writer(out)
                writer.add(0, "AAA", "Alpha", [ring])
                writer.add(1, "BBB", "Conflict", [square(1, .25, .5)])
                writer.finish()
            with pb.load(path) as data:
                self.assertEqual("AAA", pb.lookup(data, .5, 2))
                self.assertEqual("ambiguous", pb.lookup(data, .5, 1.25))
                self.assertEqual("ambiguous", pb.lookup(data, .5, 33))
                self.assertEqual("unknown", pb.lookup(data, .5, 33.5))

    def test_raw_polygons_agree_without_the_index(self):
        outer, island = square(0, 0, 4), square(1, 1, 1)
        self.assertTrue(pb.around([outer, island], 3, 3))
        self.assertFalse(pb.around([outer, island], 1.5, 1.5))
        self.assertTrue(pb.around([island], 1.5, 1.5))
        self.assertFalse(pb.around([outer, island], 5, 1))
        # A third coordinate (height) in the source is ignored.
        self.assertTrue(pb.around([[[x, y, 7.0] for x, y in outer]], 3, 3))

    def test_contract(self):
        cases = {q["id"]: q["expected"] for q in pb.queries(pb.DEFAULT, False)}
        self.assertEqual(15, len(cases))
        self.assertTrue(cases["border-baarle-hertog-exclave"].startswith("BEL/"))
        self.assertEqual("unknown", cases["sea-north-sea-offshore"])
        self.assertEqual("NLD/Utrecht", cases["town-utrecht"])


if __name__ == "__main__":
    if len(sys.argv) == 3 and sys.argv[1] == "--fixture":
        fixture(Path(sys.argv[2]))
    elif len(sys.argv) == 4 and sys.argv[1] == "--parity":
        with pb.load(Path(sys.argv[2])) as data:
            for q in pb.queries(pb.DEFAULT, sys.argv[3] == "global"):
                print(q["lat"], q["lon"], pb.lookup(data, q["lat"], q["lon"]), sep="\t")
    else:
        unittest.main()
