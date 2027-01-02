"""Offline regression fixture, also built by the JVM test."""
import json
import sys
import time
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


MUNICIPAL_CASES = [
    (1.5, .999, "NLD/ADM2/n/West"),
    (1.5, .99995, "ambiguous"),
    (1.5, 1, "ambiguous"),
    (1.5, 1.00005, "ambiguous"),
    (1.5, 1.001, "BEL/ADM4/b/Île | Eiland"),
    (1, 1, "ambiguous"),
    (2.5, 2.5, "unknown"),
    (3.5, 3.5, "ambiguous"),
    (3.25, 3.25, "ambiguous"),
    (-3.5, -3.5, "NLD/ADM2/n/West"),
    (4.001, 2, "unknown"),
    (None, 1, "unknown"),
    (1, None, "unknown"),
]


def municipal_fixture(path):
    def feature(code, level, key, name, polygons):
        return {"properties": {"shapeGroup": code, "shapeType": level,
                               "shapeID": key, "shapeName": name},
                "geometry": {"type": "MultiPolygon", "coordinates": polygons}}

    island = square(1, 1, 1)
    nl = [feature("NLD", "ADM2", "n", "West",
                  [[square(0, 0, 4), island, square(2, 2, 1)], [square(-4, -4, 1)]]),
          feature("NLD", "ADM2", "other", "West", [[square(3, 3, .4)]])]
    other = nl[1]["geometry"]
    other.update(type="Polygon", coordinates=other["coordinates"][0])
    be = [feature("BEL", "ADM4", "b", "Île | Eiland", [[island], [square(3.4, 3.4, .2)]])]
    with TemporaryDirectory() as d:
        pins = {}
        for code, level, features in [("NLD", "ADM2", nl), ("BEL", "ADM4", be)]:
            source = Path(d) / f"geoBoundaries-{code}-{level}.geojson"
            source.write_text(json.dumps({"features": features}))
            pins[code] = (level, pb._sha256(source))
        areas = list(pb.municipalities(Path(d), pins))
        pb.build_municipal(path, areas)
        return areas


class BoundaryTest(unittest.TestCase):
    def test_municipal(self):
        with TemporaryDirectory() as d:
            path = Path(d) / "municipal"
            areas = municipal_fixture(path)
            with pb.load(path) as data:
                for lat, lon, expected in MUNICIPAL_CASES:
                    with self.subTest(lat=lat, lon=lon):
                        self.assertEqual(expected, pb.lookup(data, lat, lon))
                        self.assertEqual(expected, pb.raw_municipal(areas, lat, lon))

    def test_pin_mismatch(self):
        with TemporaryDirectory() as d:
            source = Path(d) / "geoBoundaries-NLD-ADM2.geojson"
            source.write_text("{}")
            with self.assertRaisesRegex(ValueError, pb._sha256(source)):
                list(pb.municipalities(Path(d)))

    def test_municipal_expectations(self):
        cases = pb.queries(pb.DEFAULT, False, municipal=True)
        self.assertEqual(15, len(cases))
        expected = {q["id"]: q["expected"] for q in cases}
        self.assertEqual("BEL/ADM4/Riemst", expected["border-kanne-be"])
        self.assertTrue(pb.matches("BEL/ADM4/Riemst", "BEL/ADM4/id/Riemst"))
        self.assertFalse(pb.matches("BEL/ADM4/Riemst", "BEL/ADM4/id/Kanne"))
        self.assertFalse(pb.matches("BEL/ADM4/Riemst", "BEL/ADM2/id/Riemst"))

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
    elif len(sys.argv) == 3 and sys.argv[1] == "--synthetic-bench":
        path = Path(sys.argv[2])
        start = time.perf_counter_ns()
        municipal_fixture(path)
        print("synthetic municipal build ns", time.perf_counter_ns() - start)
        with pb.load(path) as data:
            cases = [dict(lat=lat, lon=lon) for lat, lon, _ in MUNICIPAL_CASES]
            pb.benchmark(data, cases, 20000)
    elif len(sys.argv) == 3 and sys.argv[1] == "--municipal":
        municipal_fixture(Path(sys.argv[2]))
        for lat, lon, expected in MUNICIPAL_CASES:
            print(lat, lon, expected, sep="\t")
    elif len(sys.argv) == 4 and sys.argv[1] == "--parity":
        with pb.load(Path(sys.argv[2])) as data:
            municipal = sys.argv[3] == pb.MUNICIPAL
            if data[:4] != (b"PLS2" if municipal else b"PLS1"):
                raise ValueError((sys.argv[3], data[:4]))
            for q in pb.queries(pb.DEFAULT, sys.argv[3] == "global", municipal):
                actual = pb.lookup(data, q["lat"], q["lon"])
                print(q["lat"], q["lon"], actual, q["id"], q["expected"], sep="\t")
    else:
        unittest.main()
