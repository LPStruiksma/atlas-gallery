"""Checks for the SAVED-1 synthetic board generator (#779).

Run: python3 -m unittest discover -s tools/design/tests
Uses the DejaVu fallback font, so it needs no Funnel files and no network."""

import re
import sys
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from lapis_kit import DEVICE_H, DEVICE_W, FontSource, Fonts, px  # noqa: E402
import saved1_board as S  # noqa: E402

LIB = [
    {"id": 1, "tags": {("place", "Alps"), ("year", "2026")}},
    {"id": 2, "tags": {("place", "Tirol"), ("year", "2026")}},
    {"id": 3, "tags": {("place", "Alps"), ("year", "2025"), ("type", "Screenshots")}},
    {"id": 4, "tags": {("place", "Zeeland"), ("year", "2026")}},
]


class Semantics(unittest.TestCase):
    def ids(self, positives, excludes=frozenset()):
        return [i["id"] for i in S.match(LIB, positives, set(excludes))]

    def test_or_within_family_and_across_families(self):
        self.assertEqual(self.ids({"place": {"Alps", "Tirol"}, "year": {"2026"}}), [1, 2])

    def test_excluded_union_is_subtracted(self):
        self.assertEqual(self.ids({"place": {"Alps", "Tirol"}}, {("type", "Screenshots"), ("year", "2025")}), [1, 2])

    def test_contradiction_is_zero_matches(self):
        self.assertEqual(self.ids({"place": {"Alps"}}, {("place", "Alps")}), [])

    def test_camera_folder_alone_is_still_unsorted(self):
        photo = {"id": 9, "tags": set(), "folder": "DCIM/Camera"}
        self.assertEqual([i["id"] for i in S.unsorted([photo], {})], [9])
        self.assertEqual(S.unsorted([photo], {"Camera roll (folder view)": set()}), [photo])

    def test_unsorted_is_membership_in_no_manual_album(self):
        albums = {"Family trips": {2}, "Alps hikes": {2, 3}}
        self.assertEqual([i["id"] for i in S.unsorted(LIB, albums)], [1, 4])
        albums["Family trips"].add(1)  # adding to an album removes it from Unsorted
        self.assertEqual([i["id"] for i in S.unsorted(LIB, albums)], [4])
        self.assertEqual(len(LIB), 4)  # nothing is deleted or moved


class Board(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.board, cls.frames = S.build(Fonts(FontSource(None, True)))

    def test_every_frame_is_a_full_device_frame(self):
        self.assertEqual(self.board.frames_checked, len(self.frames))
        self.assertGreaterEqual(len(self.frames), 30)

    def test_panels_a_to_g_each_have_a_light_and_a_dark_pair(self):
        grid = [f for f in self.frames if f["scale_on_board"] == "50%"]
        for panel in "ABCDEFG":
            themes = {f["theme"] for f in grid if f["code"].startswith(panel)}
            self.assertEqual(themes, {"light", "dark"}, panel)

    def test_required_full_scale_frames(self):
        heroes = {(f["theme"], f["type_scale_percent"]) for f in self.frames if f["scale_on_board"] == "100%"}
        self.assertIn(("light", 100), heroes)
        self.assertIn(("dark", 200), heroes)

    def test_all_targets_meet_48dp(self):
        for f in self.frames:
            for t in f["targets"]:
                self.assertGreaterEqual(min(t["size_dp"]), 48, (f["code"], t["label"]))
                self.assertGreaterEqual(min(t["box_px"][2] - t["box_px"][0], t["box_px"][3] - t["box_px"][1]),
                                        px(48) - 1)

    def test_required_actions_are_present_as_targets(self):
        labels = {t["label"] for f in self.frames for t in f["targets"]}
        for needed in ("Save as album", "Retry", "Clear exclusion", "Remove saved album", "Cancel", "Undo",
                       "Exclude", "Include", "Remove", "Not: Screenshots"):
            self.assertIn(needed, labels)

    def test_generation_is_deterministic(self):
        again, _ = S.build(Fonts(FontSource(None, True)))
        self.assertEqual(self.board.render().tobytes(), again.render().tobytes())

    def gen(self):
        return S.Gen(Fonts(FontSource(None, True)))

    def test_default_detail_frames_use_day_rows_not_square_tiles(self):
        g = self.gen()
        for name in ("d1", "d2", "f1", "f2", "g1"):
            for theme in ("light", "dark"):
                with mock.patch.object(S.L, "square_grid", side_effect=AssertionError("square tiles in default")), \
                        mock.patch.object(S.L, "day_rows", wraps=S.L.day_rows) as rows:
                    getattr(g, name)(theme, 1.0)
                    self.assertTrue(rows.called, (name, theme))

    def test_square_tiles_only_in_labelled_optional_month_zoom(self):
        g = self.gen()
        with mock.patch.object(S.L, "square_grid", wraps=S.L.square_grid) as sq:
            s = g.d3("light", 1.0)
        self.assertTrue(sq.called)
        self.assertIn("Zoom: Month (optional)", {t.label for t in s.targets})
        self.assertIn("Back to day zoom", {t.label for t in s.targets})

    def test_no_dot_separated_ui_metadata(self):
        src = (Path(S.__file__)).read_text()
        for bad in ("Album · ", "Saved search · ", "In no album you manage ·", "photos · "):
            self.assertNotIn(bad, src)
        self.assertEqual(S.album_line(38), "38 photos in this album")
        self.assertEqual(S.search_line(184), "Saved search with 184 photos")
        self.assertEqual(S.unsorted_line("1,204"), "1,204 photos not in any album you manage")
        self.assertIn("camera folder", S.EMPTY_UNSORTED_NOTE)

    def test_zero_unsorted_row_detail_and_recovery_actions(self):
        self.assertEqual(S.EMPTY_UNSORTED, "All your available photos are in albums.")
        g = self.gen()
        for theme in ("light", "dark"):
            for scale in (1.0, 2.0):
                s = g.f3(theme, scale)
                labels = {t.label: t for t in s.targets}
                for needed in ("Back", "Browse Pictures"):
                    self.assertIn(needed, labels)
                    b = labels[needed].box
                    self.assertGreaterEqual(min(b[2] - b[0], b[3] - b[1]), px(48) - 1, needed)
            self.assertIn("Unsorted", {t.label for t in g.c3(theme, 1.0).targets})
        codes = {f["code"] for f in self.frames}
        for c in ("C3 light", "C3 dark", "F3 light", "F3 dark"):
            self.assertIn(c, codes)

    def test_empty_saved_search_is_distinct_from_empty_unsorted(self):
        self.assertNotEqual(S.EMPTY_SEARCH, S.EMPTY_UNSORTED)
        s = self.gen().d4("light", 1.0)
        self.assertIn("Edit query", {t.label for t in s.targets})
        codes = {f["code"] for f in self.frames}
        self.assertIn("D4 light", codes)
        self.assertIn("D4 dark", codes)

    def test_200_percent_summary_keeps_not_marker_and_fits_two_lines(self):
        self.assertIn("Not: Screenshots", S.B_SUMMARY_200)
        self.assertNotIn(" · ", S.B_SUMMARY_200)
        from lapis_kit import find_fonts
        g = S.Gen(Fonts(find_fonts(None, S.REPO, True)))  # repo Funnel files when present, else fallback
        for theme in ("light", "dark"):
            s = g.scr(theme, 2.0)
            f = s.font("secondary")
            width, lines, cur = DEVICE_W - px(32), 1, ""
            for word in S.B_SUMMARY_200.split():
                trial = (cur + " " + word).strip()
                if cur and s.d.textlength(trial, font=f) > width:
                    lines, cur = lines + 1, word
                else:
                    cur = trial
            self.assertLessEqual(lines, 2, theme)
            g.b_dup(theme, 2.0)  # builds without raising: the sheet fits above the keyboard

    def test_committed_manifest_records_correction_and_validation(self):
        import json
        man = json.loads((S.OUT_DIR / "manifest.json").read_text())
        self.assertTrue(man["correction_unit"].endswith("/issues/946"))
        self.assertEqual(man["unit"], S.UNIT)
        cmds = {v["command"] for v in man["validation"]}
        for needed in ("finalize", "check", "unittest", "repeat-render"):
            self.assertTrue(any(needed in c or needed == c for c in cmds) or needed in {v["id"] for v in man["validation"]}, needed)
        for v in man["validation"]:
            self.assertTrue(v["result"])

    def test_d1_controls_unobstructed_and_menu_in_d5(self):
        g = self.gen()
        d1 = {t.label for t in g.d1("light", 1.0).targets}
        for needed in ("Sort: Newest first", "Zoom: Day", "Overflow"):
            self.assertIn(needed, d1)
        self.assertNotIn("Remove saved album", d1)
        self.assertIn("Remove saved album", {t.label for t in g.d5("dark", 1.0).targets})

    def test_back_action_has_visible_boundary(self):
        import inspect
        self.assertIn("tonal=True", inspect.getsource(S.Gen.f3))
        self.assertIn("Back", {t.label for t in self.gen().f3("light", 1.0).targets})

    def test_frame_size_constants(self):
        self.assertEqual((DEVICE_W, DEVICE_H), (1080, 2340))


if __name__ == "__main__":
    unittest.main()
