"""Deterministic, real SQLite/OpenCV tests for the disposable crop/edit study."""
from __future__ import annotations

import json
from pathlib import Path
import unittest
from unittest.mock import patch
from types import SimpleNamespace

import numpy as np

from tools.photo_lineage import crop_edit_funnel as funnel
from tools.photo_lineage.bounded_posting_query import PostingBudgetExceeded
from tools.photo_lineage.benchmark import textured


class CropEditFunnelTests(unittest.TestCase):
    def test_predeclared_crops_include_small_offcenter_and_compound(self):
        image = textured(111, size=288)
        nw = funnel.edit(image, funnel.CONDITIONS[8])
        se = funnel.edit(image, funnel.CONDITIONS[10])
        self.assertEqual(nw.shape, (129, 129))
        self.assertEqual(se.shape, (129, 129))
        self.assertAlmostEqual(nw.size / image.size, 0.20, delta=0.005)
        for fraction, corner_index in ((0.75, 0), (0.42, 4), (0.20, 8)):
            cropped = funnel.edit(image, funnel.CONDITIONS[corner_index])
            self.assertAlmostEqual(cropped.size / image.size, fraction, delta=0.005)
        self.assertFalse(np.array_equal(nw, se))
        self.assertIn("crop_20_northwest_compound",
                      [condition[0] for condition in funnel.CONDITIONS])
        self.assertEqual(len(funnel.CONDITIONS), 16)

    def test_real_disposable_sqlite_and_opencv_expanded_matrix(self):
        report = funnel.run(scenes=2, families=2, distractors=4, size=288,
                            algorithm="orb")
        self.assertEqual(report["status"], "complete")
        self.assertTrue(report["temporary_files_removed"])
        self.assertTrue(report["temporary_generated_sources_unchanged"])
        self.assertTrue(report["index_bytes"] > 0)
        self.assertEqual(len(report["cases"]), 72)
        self.assertEqual(sum(row["truth"] == "derived" for row in report["cases"]), 64)
        self.assertEqual(sum(row["truth"] == "separate_simulated_frame"
                             for row in report["cases"]), 4)
        self.assertEqual(sum(row["truth"] == "unrelated_scene"
                             for row in report["cases"]), 4)
        self.assertIn("condition", report["summary"])
        self.assertFalse(report["source_exposure_equivalence_proven"])
        self.assertFalse(report["owner_media_accessed_or_modified"])
        print("DNA_L1_ACTUAL_SQLITE_OPENCV_MATRIX=" + json.dumps(
            {"parameters": report["parameters"], "summary": report["summary"],
             "stage_latency_ms": report["stage_latency_ms"],
             "index_bytes": report["index_bytes"],
             "environment": report["environment"],
             "failures": report["failure_records"]}, sort_keys=True))

    def test_retrieval_miss_is_not_verifier_abstention(self):
        with patch.object(funnel, "shortlist", return_value=[]):
            report = funnel.run(scenes=1, families=1, distractors=0, size=256)
        row = report["summary"]["truth_class"]["derived"]
        self.assertEqual(row["completed"], 16)
        self.assertEqual(row["retrieval_miss"], 16)
        self.assertEqual(row.get("verifier_abstention", 0), 0)

    def test_unknown_verifier_is_reported_without_claiming_retrieval(self):
        def forced_source_hit(_query, db, **_kwargs):
            return [SimpleNamespace(
                path=str(Path(db).parent / "sources" /
                         "synthetic_family_0_scene_0.png"))]

        with patch.object(funnel, "shortlist", side_effect=forced_source_hit), \
             patch.object(funnel, "compare_arrays",
                          return_value=SimpleNamespace(
                              verdict="unknown", reason="Synthetic forced abstention")):
            report = funnel.run(scenes=1, families=1, distractors=0, size=256)
        row = report["summary"]["truth_class"]["derived"]
        self.assertEqual(row["completed"], 16)
        self.assertEqual(row["verifier_abstention"], 16)
        self.assertEqual(row["verifier_unknown"], 16)
        self.assertTrue(report["temporary_generated_sources_unchanged"])

    def test_posting_budget_is_incomplete_not_a_negative(self):
        with patch.object(funnel, "shortlist", side_effect=PostingBudgetExceeded(
                "posting_visits", "Synthetic exact budget exhausted; query incomplete")):
            report = funnel.run(scenes=1, families=1, distractors=0, size=256)
        row = report["summary"]["truth_class"]["derived"]
        self.assertEqual(row["status_budget"], 16)
        self.assertEqual(row.get("retrieval_miss", 0), 0)
        self.assertTrue(all("Synthetic exact budget exhausted" in r["message"]
                            for r in report["failure_records"]))

    def test_malformed_shortlist_is_invalid_with_original_reason(self):
        with patch.object(funnel, "shortlist", return_value=["malformed"]):
            report = funnel.run(scenes=1, families=1, distractors=0, size=256)
        row = report["summary"]["truth_class"]["derived"]
        self.assertEqual(row["status_invalid"], 16)
        self.assertEqual(row.get("retrieval_miss", 0), 0)
        self.assertTrue(all("Malformed shortlist" in r["message"]
                            for r in report["failure_records"]))
        self.assertTrue(all(r["traceback"] for r in report["failure_records"]))

    def test_incomplete_index_keeps_original_diagnostic(self):
        with patch.object(funnel, "index_folder",
                          side_effect=ValueError(
                              "Synthetic SQLite import aborted: source file changed")):
            report = funnel.run(scenes=1, families=1, distractors=0, size=256)
        self.assertEqual(report["status"], "incomplete")
        self.assertEqual(report["cases"], [])
        self.assertEqual(report["index_bytes"], 0)
        self.assertIn("Synthetic SQLite import aborted: source file changed",
                      report["index_diagnostic"]["errors"][0]["message"])
        self.assertTrue(report["index_diagnostic"]["errors"][0]["traceback"])

    def test_missing_public_samples_are_explicit_not_substituted(self):
        with patch.object(funnel, "_bundled_root",
                          side_effect=ValueError("Pinned scikit-image assets absent")):
            report = funnel.run(scenes=1, families=1, distractors=0,
                                size=256, public=True)
        self.assertTrue(report["public_cohort"]["requested"])
        self.assertFalse(report["public_cohort"]["available"])
        self.assertIn("Pinned scikit-image assets absent",
                      report["public_cohort"]["unavailable_diagnostic"]["message"])
        self.assertEqual(
            len([x for x in report["cases"] if x["cohort"] == "pinned_public"]), 0)


if __name__ == "__main__":
    unittest.main()
