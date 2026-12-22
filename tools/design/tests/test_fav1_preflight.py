"""Invariants for the FAV-1 synthetic preflight sheet (#1283, for #1189).

Uses the DejaVu fallback font, so it needs no Funnel files and no network."""

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import fav1_preflight as fav  # noqa: E402
from lapis_kit import DEVICE_H, DEVICE_W, FontSource, Fonts, px  # noqa: E402


class Fav1Preflight(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.board = fav.build(Fonts(FontSource(None, True)))
        cls.image = cls.board.render()
        cls.frames = dict(zip(cls.board.panel_codes, cls.board.generated_screens))

    def test_every_invariant_passes(self):
        self.assertEqual(fav.validate(self.board, self.image), [])
        self.assertEqual(tuple(self.board.panel_codes), fav.PANELS)

    def test_variants_never_mix(self):
        for code, s in self.frames.items():
            row = any(n == fav.FAV for n, _ in s.rows)
            card = any(v for _, v in s.album_cards)
            self.assertFalse(row and card, code)
            if s.variant == "T":
                self.assertFalse(row, code)
            else:
                self.assertFalse(card, code)

    def test_favourites_is_first_collections_row_when_present(self):
        for code, s in self.frames.items():
            if any(n == fav.FAV for n, _ in s.rows):
                self.assertEqual(s.rows[0][0], fav.FAV, code)

    def test_physical_folder_named_favourites_stays_a_normal_album(self):
        cards = self.frames["A1"].album_cards
        self.assertEqual(cards[0], (fav.FAV, True))
        self.assertIn((fav.FAV, False), cards)

    def test_no_favourites_hides_the_entry_in_both_variants(self):
        self.assertFalse(any(n == fav.FAV for n, _ in self.frames["A3"].rows))
        self.assertFalse(any(v for _, v in self.frames["A4"].album_cards))
        self.assertFalse(any(n == fav.FAV for n, _ in self.frames["C8"].rows))

    def test_cancel_is_silent_and_failure_claims_no_success(self):
        self.assertEqual(self.frames["C4"].messages, [])
        self.assertEqual(self.frames["C5"].messages, ["Couldn't change favourites"])
        for s in self.board.generated_screens:
            self.assertFalse(s.claims_success)

    def test_unfavourite_drops_only_that_item(self):
        keys = [k for k, _ in self.frames["C6"].items]
        self.assertNotIn(5, keys)
        self.assertEqual(keys[:6], [0, 1, 2, 3, 4, 6])

    def test_search_filter_is_explicit(self):
        self.assertIn(fav.FAV, self.frames["D1"].chips)
        self.assertTrue(self.frames["D1"].ime)
        self.assertFalse(self.frames["D2"].ime)

    def test_search_results_match_the_selected_kind(self):
        # Favourites AND Photos AND text: no result may carry a video badge (review of PR #1287).
        for code in ("D1", "D2"):
            s = self.frames[code]
            self.assertEqual(set(s.chips), {fav.FAV, "Photos"}, code)
            self.assertTrue(s.items, code)
            self.assertEqual(s.result_videos, [], code)

    def test_targets_inside_frame_and_at_least_48dp(self):
        for code, s in self.frames.items():
            self.assertEqual(s.img.size, (DEVICE_W, DEVICE_H))
            for t in s.targets:
                x0, y0, x1, y1 = t.box
                self.assertGreaterEqual(min(x1 - x0, y1 - y0), px(48) - 1, f"{code} {t.label}")
                self.assertTrue(0 <= x0 and 0 <= y0 and x1 <= DEVICE_W and y1 <= DEVICE_H, f"{code} {t.label}")

    def test_rows_stay_above_the_slab_at_200_percent(self):
        for code in ("H1", "E5"):
            s = self.frames[code]
            for name, box in s.rows:
                self.assertLessEqual(box[3], s.slab_box[1], f"{code} {name}")


if __name__ == "__main__":
    unittest.main()
