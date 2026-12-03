import contextlib, gzip, io, json, random, tempfile, unittest, zipfile
from pathlib import Path
import places_geonames as pg

# Synthetic miniature of the GeoNames dump format; no network, no real data file.
def row(gid, name, lat, lon, fclass="P", pop=0):
    f = [str(gid), name, name, "", str(lat), str(lon), fclass, "PPL", "NL", "", "07", "", "", "", str(pop), "", "", "Europe/Amsterdam", "2020-01-01"]
    return "\t".join(f) + "\n"

def alt(aid, gid, lang, name, preferred="", historic=""):
    return "\t".join([str(aid), str(gid), lang, name, preferred, "", "", historic, "", ""]) + "\n"

PLACES = [row(1, "Alpha", 52.00, 5.00), row(2, "Beta", 52.00, 5.05), row(3, "Farm", 52.01, 5.00, "S"), row(4, "Gamma", 53.00, 6.00)]
ALTS = [alt(1, 2, "en", "Beta EN"), alt(2, 2, "nl", "Beta NL", "1"), alt(3, 2, "nl", "Oud", "", "1"), alt(4, 1, "de", "Alfa")]

class T(unittest.TestCase):
    def test_parse_keeps_only_populated_places(self):
        self.assertEqual([p[1] for p in pg.parse_places(PLACES)], ["Alpha", "Beta", "Gamma"])

    def test_alternates_prefer_preferred_and_skip_historic_and_other_languages(self):
        a = pg.parse_alternates(ALTS, {1, 2})
        self.assertEqual(a, {2: {"en": "Beta EN", "nl": "Beta NL"}})

    def index(self):
        return pg.PlaceIndex([(1, "Alpha", 52.0, 5.0, 0, "", ""), (2, "Beta", 52.0, 5.05, 0, "Beta EN", "Beta NL"),
                              (4, "Gamma", 53.0, 6.0, 0, "", "")])

    def test_nearest_and_cutoff(self):
        i = self.index()
        self.assertEqual(i.nearest(52.001, 5.04)[1][3], "Beta")
        self.assertIsNone(i.nearest(52.5, 3.0))          # far offshore/abroad: no Dutch place
        self.assertEqual(i.nearest(52.0, 5.0)[0], 0.0)

    def test_nearest_crosses_grid_cells(self):
        i = self.index()
        self.assertEqual(i.nearest(52.0, 5.099)[1][3], "Beta")  # query and match in different cells

    def test_tie_breaks_to_lower_geonameid(self):
        i = pg.PlaceIndex([(9, "Nine", 52.0, 5.0, 0, "", ""), (3, "Three", 52.0, 5.0, 0, "", "")])
        self.assertEqual(i.nearest(52.0, 5.0)[1][3], "Three")

    def test_high_latitude_counterexample(self):
        i = pg.PlaceIndex([(1, "Farther", 65.020, 20.199, 0, "", ""),
                           (2, "Closer", 65.001, 20.201, 0, "", "")])
        self.assertEqual(i.nearest(65.001, 20.099)[1][2], 2)

    def test_nearest_matches_brute_force_at_poles_and_dateline(self):
        rng = random.Random(579)
        for lat, lon in [(65.001, 20.099), (89.99, 179.99), (-89.99, -179.99),
                         (0.0, 179.99), (52.0, 5.0), (90.0, 0.0)]:
            rows = [(j, str(j), max(-90, min(90, lat + rng.uniform(-0.3, 0.3))),
                     (lon + rng.uniform(-4, 4) + 180) % 360 - 180, 0, "", "")
                    for j in range(100)]
            rows.extend([(101, "Across", lat, -179.999 if lon > 0 else 179.999, 0, "", ""),
                         (102, "Tie", *rows[0][2:4], 0, "", "")])
            i = pg.PlaceIndex(rows)
            for radius in (0.0, 0.5, 15.0, 100.0, 20020.0):
                for qlat, qlon in [(lat, lon), (rows[0][2], rows[0][3])]:
                    candidates = [(pg.haversine_km(qlat, qlon, row[2], row[3]), row[0])
                                  for row in rows]
                    expected = min((pair for pair in candidates if pair[0] <= radius), default=None)
                    hit = i.nearest(qlat, qlon, radius)
                    self.assertEqual(None if hit is None else (hit[0], hit[1][2]), expected)

    def test_bench_checks_each_language_not_primary_or_swapped_names(self):
        with tempfile.TemporaryDirectory() as d:
            d = Path(d)
            index = d / "i.tsv.gz"
            queries = d / "queries.json"
            queries.write_text(json.dumps({"cases": [{"id": "labels", "kind": "label",
                "lat": 52.0, "lon": 5.0, "expect_any": ["Primary", "English", "Dutch"],
                "expect_labels": {"en": ["English"], "nl": ["Dutch"]}}]}))
            for en, nl, expected in [("English", "Dutch", 0), ("", "", 1),
                                     ("English", "", 1), ("", "Dutch", 1),
                                     ("Dutch", "English", 1), ("English", "Wrong", 1)]:
                with self.subTest(en=en, nl=nl):
                    with gzip.open(index, "wt", encoding="utf-8") as fh:
                        fh.write(f"1\tPrimary\t52.0\t5.0\t0\t{en}\t{nl}\n")
                    output = io.StringIO()
                    with contextlib.redirect_stdout(output):
                        rc = pg.main(["bench", "--index", str(index), "--queries",
                                      str(queries), "--samples", "2"])
                    report = json.loads(output.getvalue())
                    self.assertEqual(rc, expected)
                    self.assertEqual(report["accuracy_by_kind"]["label"], "1/1" if expected == 0 else "0/1")
                    self.assertEqual(report["cases"][0]["expected_labels"], {"en": ["English"], "nl": ["Dutch"]})
                    self.assertEqual(report["cases"][0]["got"]["en"], en)
                    self.assertEqual(report["cases"][0]["got"]["nl"], nl)

    def test_prepare_and_bench_roundtrip_offline(self):
        with tempfile.TemporaryDirectory() as d:
            d = Path(d)
            for fn, data in (("NL.zip", "".join(PLACES)), ("alt-NL.zip", "".join(ALTS))):
                with zipfile.ZipFile(d / fn, "w") as z:
                    z.writestr("NL.txt", data)
            out = d / "i.tsv.gz"
            pg.main(["prepare", "--source", str(d), "--output", str(out)])
            m = json.loads(Path(str(out) + ".manifest.json").read_text())
            self.assertEqual((m["rows"], m["rows_with_en"], m["rows_with_nl"]), (3, 1, 1))
            self.assertGreater(m["filtered_bytes"], 0)
            self.assertEqual(pg.PlaceIndex.load(out).nearest(52.0, 5.05)[1][5], "Beta EN")
            queries = d / "queries.json"
            queries.write_text(json.dumps({"cases": [{"id": "beta", "kind": "label",
                "lat": 52.0, "lon": 5.05, "expect_any": ["Beta"],
                "expect_labels": {"en": ["Beta EN"], "nl": ["Beta NL"]}}]}))
            with contextlib.redirect_stdout(io.StringIO()) as output:
                self.assertEqual(pg.main(["bench", "--index", str(out), "--queries",
                                         str(queries), "--samples", "2"]), 0)
            self.assertEqual(json.loads(output.getvalue())["accuracy_by_kind"]["label"], "1/1")

if __name__ == "__main__":
    unittest.main()
