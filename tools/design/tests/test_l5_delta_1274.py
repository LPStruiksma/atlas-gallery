"""Invariants for the BRAND-L5 transitional delta sheet (#1274).

Uses the DejaVu fallback font, so it needs no Funnel files and no network."""

import ast
import json
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import l5_delta_1274 as delta  # noqa: E402
from lapis_kit import DEVICE_H, DEVICE_W, FontSource, Fonts, px  # noqa: E402

REPO = Path(__file__).resolve().parents[3]
PREFLIGHT = REPO / "docs/design/lapis/preflight"


class L5Delta(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.board = delta.build(Fonts(FontSource(None, True)))
        cls.image = cls.board.render()

    def test_every_invariant_passes(self):
        self.assertEqual(delta.validate(self.board, self.image), [])
        self.assertEqual(tuple(self.board.panel_codes), delta.PANELS)

    def test_no_settings_row_gear_or_absent_destination_is_drawn(self):
        for screen in self.board.generated_screens:
            drawn = {name for name, _ in screen.rows}
            self.assertFalse(drawn & set(delta.FORBIDDEN_ROWS), drawn)
            self.assertTrue(all(icon == "More options" for icon in screen.header_icons))
            labels = " ".join(t.label for t in screen.targets)
            self.assertNotIn("gear", labels.lower())

    def test_settings_stays_reachable_from_the_more_menu(self):
        menu = delta.menu_open()
        self.assertEqual(tuple(menu.menu), delta.MENU)
        self.assertEqual(menu.menu[-1], "Settings")

    def test_rows_stay_above_the_slab_at_200_percent(self):
        for theme in ("light", "dark"):
            s = delta.long_labels(theme, 2.0)
            self.assertTrue(s.rows)
            for name, box in s.rows:
                self.assertLessEqual(box[3], s.slab_box[1], name)

    def test_targets_are_inside_the_frame_and_at_least_48dp(self):
        for screen in self.board.generated_screens:
            self.assertEqual(screen.img.size, (DEVICE_W, DEVICE_H))
            for t in screen.targets:
                x0, y0, x1, y1 = t.box
                self.assertGreaterEqual(min(x1 - x0, y1 - y0), px(48) - 1, t.label)
                self.assertTrue(0 <= x0 and 0 <= y0 and x1 <= DEVICE_W and y1 <= DEVICE_H, t.label)

    def test_partial_grant_draws_only_the_authorized_references(self):
        # Count photos on the drawn frame only, not on the height-measuring scratch screens.
        calls = []
        original = delta.Screen.photo
        delta.Screen.photo = lambda self, *a, **k: (hasattr(self, "rows") and calls.append(1), original(self, *a, **k))[1]
        try:
            delta.partial_grant()
        finally:
            delta.Screen.photo = original
        self.assertEqual(len(calls), 1 + 2 + 3)  # Noor 1, Coastal weekend 2, Albums 3, People none

    def test_access_off_draws_no_thumbnail(self):
        calls = []
        original = delta.Screen.photo
        delta.Screen.photo = lambda self, *a, **k: (hasattr(self, "rows") and calls.append(1), original(self, *a, **k))[1]
        try:
            delta.revoked()
        finally:
            delta.Screen.photo = original
        self.assertEqual(calls, [])

    def test_every_deferred_owner_and_route_is_in_the_audit(self):
        audit = (PREFLIGHT / "L5-ROUTE-AUDIT.md").read_text(encoding="utf-8")
        for owner in delta.DEFERRED_OWNERS:
            self.assertIn(owner, audit)
        for name, *_ in delta.ROUTES:
            self.assertIn(name, audit, name)

    def test_manifest_records_the_delta_and_keeps_the_l5_sheet(self):
        man = json.loads((PREFLIGHT / "manifest.json").read_text(encoding="utf-8"))
        entry = man["boards"][delta.KEY]
        self.assertEqual(entry["file"], delta.FILE)
        self.assertEqual(entry["panels"], list(delta.PANELS))
        self.assertEqual(entry["supersedes"]["panels"], ["D3", "E1"])
        self.assertEqual(entry["retains"]["panels"], list(delta.RETAINED))
        self.assertEqual(man["boards"]["l5"]["sha256"],
                         "d983460011e32d35f6dfd4447709a345765b6427704cc43ce3aa9c23ec8e6cf4")

    def test_drawn_strings_avoid_glyphs_the_funnel_fonts_lack(self):
        # Funnel has no arrow, vertical ellipsis or >= glyphs: they render as tofu boxes.
        tree = ast.parse(Path(delta.__file__).read_text(encoding="utf-8"))
        for node in ast.walk(tree):
            if isinstance(node, ast.Constant) and isinstance(node.value, str):
                if node.value.startswith(("Render the BRAND-L5", "Invariants")):
                    continue  # module docstring
                for ch in "→⋮≥":
                    self.assertNotIn(ch, node.value, node.value[:60])


if __name__ == "__main__":
    unittest.main()
