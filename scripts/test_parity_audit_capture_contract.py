"""Host-export parity matrix regression, replacing the stale private #623 manifest.

The old instrumented contract wrote unexported Activity-private evidence.
This checks the explicit TSV, source-provenance rules and CI hook instead;
the actual 1080x2340 images still require exact-head emulator CI.
"""
import pathlib
import unittest

import verify_parity_matrix as matrix

ROOT = pathlib.Path(__file__).resolve().parents[1]
LEGACY = (
    "pictures-default", "pictures-pinch-compact", "pictures-pinch-large",
    "pictures-original-ratio", "pictures-header-away", "albums-overview",
    "albums-detail", "people-overview", "people-named", "people-hidden",
    "viewer-photo", "viewer-details-people", "viewer-filmstrip",
    "search-person", "selection-more", "photo-dna", "declutter", "settings",
)


class ParityCaptureContractTest(unittest.TestCase):
    def test_legacy_18_surfaces_and_both_themes_stay_accounted_for(self):
        self.assertEqual(LEGACY, matrix.SURFACES[:18])
        self.assertEqual(("search-overview", "dialog-photo-details"), matrix.SURFACES[18:])
        rows = matrix.read_contract()
        self.assertEqual(2 * len(matrix.SURFACES), len(rows))
        self.assertEqual(
            {(surface, theme) for surface in matrix.SURFACES for theme in matrix.THEMES},
            {(r["surface"], r["theme"]) for r in rows},
        )
        for row in rows:
            if row["source_png"]:
                self.assertEqual("yes", row["required"])
                self.assertFalse(row["reason"])
            else:
                self.assertEqual("no", row["required"])
                self.assertTrue(row["reason"])

    def test_all_required_capture_rows_have_real_instrumented_producers(self):
        rows = matrix.read_contract()
        self.assertEqual(40, sum(bool(r["source_png"]) for r in rows))
        self.assertEqual(0, sum(not r["source_png"] for r in rows))
        remaining = ROOT / "app/src/androidTest/java/nl/atlas/gallery/ParityRemainingSurfaceJourneyTest.kt"
        remaining_source = remaining.read_text(encoding="utf-8")
        for name in (
            "parity-24-pinch-large-$mode.png",
            "parity-24-original-ratio-$mode.png",
        ):
            self.assertIn('saveUiEvidence("' + name + '")', remaining_source)
        # BRAND-L8 (#661): the LARGE pinch stop is real-shape day rows.
        self.assertIn('"Large rows, real shape"', remaining_source)
        self.assertIn('"atlas-ratio-gallery"', remaining_source)
        source = (ROOT / "app/src/androidTest/java/nl/atlas/gallery/"
                  "SystemThemeJourneyTest.kt").read_text(encoding="utf-8")
        for name in (
            "parity-24-albums-detail-$mode.png",
            "parity-24-people-hidden-$mode.png",
            "parity-24-viewer-filmstrip-$mode.png",
        ):
            self.assertIn('saveUiEvidence("' + name + '")', source)
        self.assertIn('waitFor(hasTestTag("atlas-filmstrip"))', source)
        additional = (ROOT / "app/src/androidTest/java/nl/atlas/gallery/"
                      "ParityAdditionalThemeJourneyTest.kt").read_text(encoding="utf-8")
        for name in (
            "parity-24-header-away-$mode.png",
            "parity-24-pinch-compact-$mode.png",
        ):
            self.assertIn('saveUiEvidence("' + name + '")', additional)
        # BRAND-L8-F2 (#1439): Pictures starts in MEDIUM real-shape day rows,
        # and one pinch stop from there lands on the 7-column square grid.
        self.assertIn('"Medium rows, real shape"', additional)
        self.assertIn('"7 columns"', additional)
        self.assertNotIn('"5 columns"', additional)
        self.assertIn('"atlas-header-subtitle"', additional)
        for surface, path, token in (
            ("people-named", "PersonPageJourneyTest.kt", "parity-24-people-named-light.png"),
            ("viewer-details-people", "PhotoPeopleDetailsTest.kt", "parity-24-viewer-details-people-light.png"),
            ("search-person", "PersonNameSearchEvidenceTest.kt", "parity-24-search-person-light.png"),
        ):
            producer = (ROOT / "app/src/androidTest/java/nl/atlas/gallery" / path).read_text()
            # PhotoPeopleDetailsTest captures through its evidence() helper, which
            # settles three frames and then calls saveUiEvidence(filename).
            if 'evidence("' + token + '")' in producer:
                self.assertIn("saveUiEvidence(filename)", producer)
            else:
                self.assertIn('saveUiEvidence("' + token + '")', producer)

    def test_matrix_is_verified_and_uploaded_through_existing_ci_artifact(self):
        shell = (ROOT / "scripts/ci_ui_evidence.sh").read_text(encoding="utf-8")
        self.assertIn('python3 "$script_dir/verify_parity_matrix.py" ui-evidence', shell)
        verifier = (ROOT / "scripts/verify_parity_matrix.py").read_text(encoding="utf-8")
        for marker in ("sha256", "NOT_CAPTURED", "CAPTURED",
                       '"git", "rev-parse", "HEAD"', 'dest / "manifest.tsv"',
                       'png_digest(source)'):
            self.assertIn(marker, verifier)


if __name__ == "__main__":
    unittest.main()
