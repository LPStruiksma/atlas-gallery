"""Invariants for the ORG-2 synthetic preflight sheet (#1568).

Uses the DejaVu fallback font, so it needs no Funnel files and no network."""

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import org2_preflight as org  # noqa: E402
from lapis_kit import FontSource, Fonts  # noqa: E402


class Org2Preflight(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.board = org.build(Fonts(FontSource(None, True)))
        cls.image = cls.board.render()
        cls.frames = dict(zip(cls.board.panel_codes, cls.board.generated_screens))

    def test_every_invariant_passes(self):
        self.assertEqual(org.validate(self.board, self.image), [])
        self.assertEqual(tuple(self.board.panel_codes), org.PANELS)

    def test_file_actions_close_every_short_sheet(self):
        for code in ("H2", "B1", "B2", "B7"):
            self.assertEqual(self.frames[code].sheet_rows[0], "New album", code)
            self.assertEqual(self.frames[code].sheet_rows[-2:], ["Move to folder", "Copy to folder"], code)

    def test_no_middle_dot_in_any_drawn_ui_text(self):
        for code, s in self.frames.items():
            for text in s.texts + s.messages:
                self.assertNotIn("·", text, code)


if __name__ == "__main__":
    unittest.main()
