"""#1074 diagnostic isolation: the order swap and passive logging must be inert unless ATLAS_DIAG=1."""
import re, unittest
from pathlib import Path

S = Path(__file__).with_name("ci_android_upgrade_emulator.sh").read_text()


class DiagIsolation(unittest.TestCase):
    def test_diag_helpers_are_noops_by_default(self):
        self.assertRegex(S, r'diag_mark\(\) \{ :; \}')
        self.assertRegex(S, r'diag_snapshot\(\) \{ :; \}')

    def test_diag_requires_dedicated_hosted_lane(self):
        self.assertIn('ATLAS_PHASES:-all}" == "upgrade" && "${GITHUB_ACTIONS:-}" == "true"', S)

    def test_default_order_is_417_then_u2(self):
        tail = S.split('if [[ "$DIAG" == "1" ]]; then\n    # Order-swap', 1)[1]
        normal = tail.split("\n  fi\n", 1)[1]
        self.assertRegex(normal, r"strictmode_baseline_417\n\s+lapis_cold_start_splash_986")

    def test_diag_output_is_marked_not_acceptance(self):
        self.assertIn("NOT ACCEPTANCE EVIDENCE", S)
        # the diagnostic exit happens before the UI evidence gate
        self.assertLess(S.index("DIAG RESULT"), S.index("ci_ui_evidence.sh verify"))

    def test_no_heavy_snapshot_before_home_or_inside_idle_budget(self):
        body = S.split("await_launcher_idle_925() {", 1)[1].split("\n  }\n", 1)[0]
        self.assertNotIn('diag_snapshot "pre-home', body)
        # snapshots only after an ANR or timeout
        for m in re.finditer(r'diag_snapshot "([a-z-]+)', body):
            self.assertIn(m.group(1), ("anr-", "idle-timeout-"))

    def test_ui_gate_and_anr_exit_untouched(self):
        self.assertIn('echo "::error::U2 splash found a system ANR: $focus"; return 1', S)


if __name__ == "__main__":
    unittest.main()
