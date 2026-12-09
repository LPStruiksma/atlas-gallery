"""Synthetic fixtures exercise the *real* temporary SQLite/OpenCV pipeline."""
from __future__ import annotations

from hashlib import sha256
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import numpy as np
from PIL import Image

from tools.photo_lineage.benchmark import textured
from tools.photo_lineage import physical_shutter_funnel as funnel
from tools.photo_lineage.bounded_posting_query import PostingBudgetExceeded


class PhysicalShutterTests(unittest.TestCase):
    def manifest(self, root, *, same_exposure=False, multi_scene=False):
        root = Path(root)
        source = root / "licensed"
        source.mkdir()
        images = [textured(seed, size=288) for seed in
                  ([13, 19, 23, 137, 149] if multi_scene else [13, 19, 137])]
        paths = []
        for idx, pixels in enumerate(images):
            p = source / f"capture_{idx}.png"
            Image.fromarray(pixels).save(p)
            paths.append(p)
        records = []
        for i, p in enumerate(paths):
            records.append({
                "id": f"frame_{i}", "scene_id": "scene_A" if i < (3 if multi_scene else 2) else "scene_B",
                "exposure_id": "exposure_0" if same_exposure and i == 1 else f"exposure_{i}",
                "source_page": f"https://commons.wikimedia.org/wiki/File:verified_{i}.jpg",
                "license": "CC BY 4.0", "license_url": "https://creativecommons.org/licenses/by/4.0/",
                "attribution": "Synthetic test fixture (no actual CC claim)",
                "rights_verified": True, "exposure_verified": True,
                "capture_evidence": f"synthetic test capture record {i}",
                "sha256": sha256(p.read_bytes()).hexdigest(),
                "path": str(p.relative_to(root))
            })
        return {"schema": "atlas-physical-shutter-v1", "cohort": "synthetic_test_only",
                "split": {"scene_A": "evaluation", "scene_B": "development"},
                "records": records}, paths

    def test_rights_and_shutter_identity_fail_before_pixels(self):
        with TemporaryDirectory() as d:
            manifest, paths = self.manifest(d)
            for mutation in (
                lambda m: m["records"][0].update(rights_verified=False),
                lambda m: m["records"][0].update(exposure_verified=False),
                lambda m: m["records"][0].update(capture_evidence=""),
                lambda m: m["records"][0].update(sha256="0" * 64),
                lambda m: m["records"][0].update(source_page=""),
                lambda m: m["split"].update(scene_A="development", scene_B="development"),
            ):
                candidate = json.loads(json.dumps(manifest))
                mutation(candidate)
                with self.assertRaises(ValueError):
                    funnel.validate(candidate, Path(d), require_physical=False)
            self.assertTrue(all(path.is_file() for path in paths))

    def test_unavailable_never_substitutes_synthetic_evidence(self):
        result = funnel.run(Path("/missing/atlas-physical-manifest.json"))
        self.assertEqual(result["status"], "unavailable")
        self.assertEqual(result["cases"], [])
        self.assertFalse(result["physical_cohort_executed"])
        self.assertIn("FileNotFoundError", result["failure_records"][0]["exception_type"])

    def test_actual_sqlite_opencv_pipeline_and_truth_classes(self):
        with TemporaryDirectory() as d:
            manifest, paths = self.manifest(d)
            mpath = Path(d) / "manifest.json"
            mpath.write_text(json.dumps(manifest))
            before = [sha256(p.read_bytes()).hexdigest() for p in paths]
            report = funnel.run(mpath, require_physical=False)
            self.assertEqual(report["status"], "complete")
            self.assertTrue(report["temporary_files_removed"])
            self.assertEqual(report["index_diagnostic"]["total_cached"], 3)
            self.assertGreater(report["index_bytes"], 0)
            self.assertEqual(len([c for c in report["cases"] if c["truth"] == "derived"]), 48)
            self.assertEqual(len([c for c in report["cases"]
                                  if c["truth"] == "independent_same_scene"]), 3)
            self.assertEqual(len([c for c in report["cases"]
                                  if c["truth"] == "unrelated_scene"]), 1)
            negative = [c for c in report["cases"] if c["truth"] != "derived"]
            for case in negative:
                self.assertEqual(case["query_exposure"],
                                 next(r["exposure_id"] for r in manifest["records"]
                                      if r["id"] == case["query_source"]))
                for offer in case["offers"]:
                    self.assertNotEqual(offer["indexed_source"], case["query_source"])
                    self.assertNotEqual(offer["indexed_exposure"], case["query_exposure"])
                    self.assertEqual(offer["same_scene"],
                                     case["truth"] == "independent_same_scene")
            unrelated = [c for c in negative if c["truth"] == "unrelated_scene"]
            self.assertEqual(unrelated[0]["review_offers"], 0)
            self.assertEqual(unrelated[0]["retrieved_candidates"], 0)
            self.assertFalse(report["physical_cohort_executed"])
            self.assertEqual([sha256(p.read_bytes()).hexdigest() for p in paths], before)
            print("DNA_L2_ACTUAL_SQLITE_OPENCV_MATRIX=" + json.dumps(
                {"summary": report["summary"], "status": report["status"],
                 "index_bytes": report["index_bytes"], "environment": report["environment"],
                 "stage_latency_ms": report["stage_latency_ms"]}, sort_keys=True))

    def test_retrieval_miss_not_abstention(self):
        with TemporaryDirectory() as d:
            manifest, _ = self.manifest(d)
            path = Path(d) / "manifest.json"
            path.write_text(json.dumps(manifest))
            with patch.object(funnel, "shortlist", return_value=[]):
                report = funnel.run(path, require_physical=False)
            derived = report["summary"]["truth_class"]["derived"]
            self.assertEqual(derived["retrieval_miss"], derived["completed"])
            self.assertEqual(derived.get("verifier_abstention", 0), 0)

    def test_budget_is_not_empty_negative_result(self):
        with TemporaryDirectory() as d:
            manifest, _ = self.manifest(d)
            path = Path(d) / "manifest.json"
            path.write_text(json.dumps(manifest))
            with patch.object(funnel, "shortlist", side_effect=PostingBudgetExceeded(
                    "posting_visits", "Synthetic physical test budget exceeded")):
                report = funnel.run(path, require_physical=False)
            self.assertEqual(report["status"], "incomplete")
            self.assertTrue(all(c["status"] == "budget" for c in report["cases"]))
            self.assertIn("Synthetic physical test budget exceeded",
                          report["failure_records"][0]["message"])


    def test_multi_frame_scenes_not_recounted_or_cross_classified(self):
        with TemporaryDirectory() as d:
            manifest, _ = self.manifest(d, multi_scene=True)
            path = Path(d) / "manifest.json"
            path.write_text(json.dumps(manifest))
            report = funnel.run(path, require_physical=False)
            self.assertEqual(report["status"], "complete")
            negative = [c for c in report["cases"] if c["truth"] != "derived"]
            independent = [c for c in negative if c["truth"] == "independent_same_scene"]
            unrelated = [c for c in negative if c["truth"] == "unrelated_scene"]
            self.assertEqual(len(independent), 5)
            self.assertEqual(len(unrelated), 1)
            self.assertEqual(len({c["query_source"] for c in independent}), 5)
            for case in negative:
                self.assertEqual(case["query_exposure"],
                                 next(r["exposure_id"] for r in manifest["records"]
                                      if r["id"] == case["query_source"]))
                for offer in case["offers"]:
                    self.assertNotEqual(offer["indexed_source"], case["query_source"])
                    self.assertNotEqual(offer["indexed_exposure"], case["query_exposure"])
                    self.assertEqual(offer["same_scene"],
                                     case["truth"] == "independent_same_scene")
            self.assertEqual(unrelated[0]["review_offers"], 0)
            self.assertEqual(unrelated[0]["retrieved_candidates"], 0)

    def test_synthetic_cohort_never_admitted_as_physical(self):
        with TemporaryDirectory() as d:
            manifest, _ = self.manifest(d)
            with self.assertRaisesRegex(ValueError, "Synthetic test fixtures"):
                funnel.validate(manifest, Path(d), require_physical=True)

    def test_unproven_same_exposure_rejected(self):
        with TemporaryDirectory() as d:
            manifest, _ = self.manifest(d, same_exposure=True)
            with self.assertRaisesRegex(ValueError, "exposure"):
                funnel.validate(manifest, Path(d), require_physical=False)


if __name__ == "__main__":
    unittest.main()
