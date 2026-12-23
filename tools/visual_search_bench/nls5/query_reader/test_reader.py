import json
import os
import unittest

import reader

HERE = os.path.dirname(os.path.abspath(__file__))
BENCH = os.path.dirname(os.path.dirname(HERE))


def good(**kw):
    d = {"scene": "an empty beach", "count_kind": "exact", "count_value": 0, "negated": "people",
         "negation_span": "without people", "clothing": [], "place": "beach", "action": None}
    d.update(kw)
    return d


class Validate(unittest.TestCase):
    def test_accepts_valid(self):
        r, notes = reader.validate("A beach without people", json.dumps(good()))
        self.assertEqual(notes, [])
        self.assertEqual((r["count_kind"], r["count_value"], r["negated"]), ("exact", 0, "people"))

    def test_invalid_json_falls_back_whole(self):
        r, notes = reader.validate("A beach", "{not json")
        self.assertIsNone(r)
        self.assertTrue(notes[0].startswith("invalid_json"))

    def test_empty_scene_falls_back(self):
        self.assertIsNone(reader.validate("x", good(scene="  "))[0])

    def test_negation_span_must_be_in_request(self):
        r, notes = reader.validate("A beach with people", good(negation_span="zonder mensen"))
        self.assertIsNone(r["negated"])
        self.assertTrue(any(n.startswith("negation_span_not_in_request") for n in notes))

    def test_negation_needs_a_cue(self):
        r, notes = reader.validate("A beach with people", good(negation_span="with people", negated="people"))
        self.assertIsNone(r["negated"])
        self.assertIn("negation_without_cue", notes)

    def test_dutch_cue(self):
        r, _ = reader.validate("Een strand zonder mensen", good(negation_span="zonder mensen"))
        self.assertEqual(r["negated"], "people")

    def test_scene_naming_negated_thing_falls_back(self):
        r, notes = reader.validate("A beach without people", good(scene="a beach with people"))
        self.assertIsNone(r)
        self.assertIn("scene_names_negated", notes)

    def test_clothing_outside_vocabulary_dropped(self):
        r, notes = reader.validate("A woman in a poncho", good(negated=None, negation_span=None, clothing=["poncho"]))
        self.assertEqual(r["clothing"], [])
        self.assertIn("clothing_outside_vocabulary", notes)

    def test_count_out_of_range_dropped_to_none(self):
        r, notes = reader.validate("x", good(negated=None, negation_span=None, count_kind="exact", count_value=9))
        self.assertEqual(r["count_kind"], "none")
        self.assertTrue(notes)

    def test_negation_preserved_not_inverted(self):
        # the validator never flips or removes a valid negation
        r, _ = reader.validate("A woman with sunglasses but no hat",
                               good(scene="a woman wearing sunglasses", negated="hat", negation_span="no hat",
                                    count_kind="exact", count_value=1, clothing=["sunglasses"]))
        self.assertEqual(r["negated"], "hat")


class Data(unittest.TestCase):
    def test_sets_disjoint_from_benchmark_queries(self):
        d = json.load(open(os.path.join(HERE, "data", "facets.json"), encoding="utf-8"))
        mine = {_n(p[l]) for k in ("shots", "dev", "fidelity") for p in d[k] for l in ("en", "nl")}
        theirs = set()
        for f in (os.path.join(BENCH, "data", "nls0_queries.json"),
                  os.path.join(BENCH, "nls5", "crops", "outfit_queries.json")):
            for q in json.load(open(f, encoding="utf-8"))["queries"]:
                theirs |= {_n(q["en"]), _n(q["nl"])}
        self.assertFalse(mine & theirs)

    def test_gold_clothing_in_vocabulary(self):
        d = json.load(open(os.path.join(HERE, "data", "facets.json"), encoding="utf-8"))
        for k in ("shots", "dev", "fidelity"):
            for p in d[k]:
                self.assertTrue(set(p["gold"]["clothing"]) <= set(reader.CLOTHING), p["id"])

    def test_fidelity_scoring(self):
        g = {"count": ["exact", 1], "negated": "hat", "clothing": ["dress"], "place": None, "action": None}
        r, _ = reader.validate("A woman in a dress, no hat", good(scene="a woman in a dress", negated="hat",
                             negation_span="no hat", count_kind="exact", count_value=1, clothing=["dress"]))
        f = reader.fidelity(r, g)
        self.assertTrue(f["count"] and f["negation_phrase"] and f["clothing_exact"])
        self.assertEqual(reader.fidelity(None, g), {"valid": False})


def _n(s):
    return s.casefold().strip().rstrip(".")


if __name__ == "__main__":
    unittest.main()
