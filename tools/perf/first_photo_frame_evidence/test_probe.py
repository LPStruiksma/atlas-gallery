import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch
from run import Recorder, report


class ProbeContract(unittest.TestCase):
    def test_failed_command_retains_full_stdout_stderr_and_exit(self):
        with tempfile.TemporaryDirectory() as root:
            rec = Recorder(root)
            row = rec.command("negative", [sys.executable, "-c",
                "import sys; print('raw output'); print('specific reason', file=sys.stderr); sys.exit(7)"])
            self.assertEqual(7, row["exit_code"])
            self.assertEqual("raw output\n", (Path(root) / row["stdout"]).read_text())
            self.assertEqual("specific reason\n", (Path(root) / row["stderr"]).read_text())
            self.assertEqual([row], json.loads((Path(root) / "commands.json").read_text()))

    def test_missing_executable_keeps_exception(self):
        with tempfile.TemporaryDirectory() as root:
            rec = Recorder(root)
            row = rec.command("missing", [str(Path(root) / "no-such-binary")])
            self.assertIsNone(row["exit_code"])
            self.assertIn("FileNotFoundError", row["exception"])
            self.assertIn("no-such-binary", (Path(root) / row["stderr"]).read_text())

    def test_probe_and_unimplemented_capture_cannot_claim_no_flash(self):
        for mode in ("probe", "capture"):
            value = report(mode, "a" * 40)
            self.assertEqual("INCOMPLETE", value["verdict"])
            self.assertTrue(value["reason_codes"])
            self.assertEqual([], value["display_frames"])
        self.assertEqual(["CAPTURE_ADAPTER_NOT_IMPLEMENTED"], report("capture", "a" * 40)["reason_codes"])


if __name__ == "__main__":
    unittest.main()
