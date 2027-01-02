import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch
from run import Recorder, probe, report


class ProbeContract(unittest.TestCase):
    @patch("run.emulator_processes", return_value=[])
    @patch("run.subprocess.run")
    def test_trace_uses_saved_config_on_stdin(self, execute, _processes):
        execute.return_value.returncode = 0
        with tempfile.TemporaryDirectory() as root:
            out = Path(root)
            sdk = out / "sdk"
            adb = str(sdk / "platform-tools/adb")
            rec = Recorder(out)
            probe(rec, sdk)
            calls = {row["name"]: call for row, call in zip(rec.records, execute.call_args_list)}
            self.assertNotIn("trace-config-push", calls)
            trace = calls["trace-probe"]
            remote = "/data/misc/perfetto-traces/atlas-host-frame-probe.pftrace"
            self.assertEqual([adb, "shell", "perfetto", "--txt", "-c", "-", "-o", remote],
                             trace.args[0])
            config = (out / "probe-trace.pbtxt").read_bytes()
            self.assertEqual(config, trace.kwargs["input"])
            self.assertIn(b"android.surfaceflinger.frametimeline", config)
            self.assertEqual(config.count(b"{"), config.count(b"}"))
            self.assertEqual([adb, "pull", remote, str(out / "probe.pftrace")],
                             calls["trace-pull"].args[0])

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
