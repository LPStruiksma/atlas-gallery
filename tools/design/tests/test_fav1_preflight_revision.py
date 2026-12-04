"""Invariants for the FAV-1 preflight correction frames (#1324, for #1189).

Uses the DejaVu fallback font, so it needs no Funnel files and no network."""

import hashlib
import sys
import unittest
from pathlib import Path

HERE = Path(__file__).resolve()
sys.path.insert(0, str(HERE.parents[1]))

import fav1_preflight as fav  # noqa: E402
import fav1_preflight_revision as rev  # noqa: E402
from lapis_kit import DEVICE_H, DEVICE_W  # noqa: E402

REPO = HERE.parents[3]


class Fav1PreflightRevision(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.cards_before = list(fav.ALBUM_CARDS)
        cls.screens = rev.build_fallback()

    def test_every_invariant_passes(self):
        self.assertEqual(rev.validate(self.screens), [])

    def test_frames_are_full_device_size(self):
        for code, s in self.screens.items():
            self.assertEqual(s.img.size, (DEVICE_W, DEVICE_H), code)

    def test_every_superseded_frame_has_a_replacement_and_the_rest_are_retained(self):
        replaced = {p[1] for p in rev.PANELS}
        self.assertEqual(replaced, set(rev.SUPERSEDED))
        self.assertEqual(set(rev.RETAINED) | set(rev.SUPERSEDED), set(fav.PANELS))
        self.assertFalse(set(rev.RETAINED) & set(rev.SUPERSEDED))

    def test_same_name_entries_are_distinct_and_complete(self):
        for code in ("A1r", "F2r"):
            labels = self.screens[code].album_labels
            virtual = [lab for _, v, lab in labels if v]
            physical = [lab for n, v, lab in labels if n == fav.FAV and not v]
            self.assertEqual(len(virtual), 1, code)
            self.assertEqual(len(physical), 1, code)
            self.assertTrue(virtual[0].startswith("Favourites collection, "), code)
            self.assertTrue(physical[0].startswith("Favourites, album, "), code)
            texts = {t["key"]: t for t in self.screens[code].texts}
            self.assertEqual(" ".join(texts["count:virtual"]["lines"]), rev.AND_COUNT, code)
            self.assertEqual(texts["name:virtual"]["lines"], [fav.FAV], code)

    def test_no_ellipsis_or_middle_dot_in_corrected_text(self):
        for code, s in self.screens.items():
            for t in s.texts:
                self.assertNotIn("…", " ".join(t["lines"]), (code, t["key"]))
                if t["key"].startswith("count"):
                    self.assertNotIn("·", t["text"], (code, t["key"]))

    def test_viewer_heart_states_and_contrast(self):
        want = {"C1a": ("light", True), "C1b": ("light", False), "C1c": ("dark", True), "C1d": ("dark", False)}
        for code, (theme, selected) in want.items():
            h = self.screens[code].heart
            self.assertEqual((h["theme"], h["selected"], h["filled"]), (theme, selected, selected), code)
            self.assertGreaterEqual(h["contrast"], 3.0, code)
            self.assertEqual(tuple(h["ink_rgb"]), (255, 255, 255), code)
        self.assertGreater(rev.contrast((255, 255, 255), (0x34, 0x48, 0xE0)), 6.6)
        self.assertLess(rev.contrast((0x8C, 0x9B, 0xFF), (0x34, 0x48, 0xE0)), 3.0)  # the old tint, for the record

    def test_error_frame_drops_reassurance_keeps_retry(self):
        s = self.screens["E2r"]
        self.assertEqual(s.error_lines, [rev.ERROR_TITLE, "Try again"])
        self.assertNotIn(rev.DROPPED_COPY, " ".join(t["text"] for t in s.texts))

    def test_validate_catches_a_truncated_count(self):
        s = self.screens["B2r"]
        saved = [dict(t) for t in s.texts]
        try:
            s.texts[0]["lines"] = ["328 photos and 14 vid…"]
            self.assertTrue(any("count:detail" in p for p in rev.validate(self.screens)))
        finally:
            s.texts[:] = saved

    def test_original_generator_and_pinned_sheet_untouched(self):
        self.assertEqual(fav.ALBUM_CARDS, self.cards_before)
        sheet = REPO / rev.PINNED_SHEET
        self.assertEqual(hashlib.sha256(sheet.read_bytes()).hexdigest(), rev.PINNED_SHEET_SHA)


if __name__ == "__main__":
    unittest.main()
