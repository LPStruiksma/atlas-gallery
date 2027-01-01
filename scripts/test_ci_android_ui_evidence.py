"""Host-only contract tests for scripts/ci_ui_evidence.sh (#588, #586, #596).

Runs the real production script with a fake adb placed first on PATH. It covers
directory discovery on the device (LF and CRLF listings, unsafe names,
duplicates, empty or missing directory, a failed listing that still printed
names, a failed copy) and the declared-set check in "verify". It is not
emulator, instrumentation or KVM acceptance.
Run: python3 -m unittest scripts/test_ci_android_ui_evidence.py -v
"""
from __future__ import annotations

import os
from pathlib import Path
import subprocess
import tempfile
import unittest


SCRIPT = Path(__file__).with_name("ci_ui_evidence.sh").resolve()
DECLARED = Path(__file__).with_name("ui-evidence.d")
PNG = bytes.fromhex("89504e470d0a1a0a") + b"x" * 1100
PREFIX = "IMG_20010101_000000_"

FAKE_ADB = r"""#!/usr/bin/env python3
import os, sys
from pathlib import Path
a = sys.argv[1:]
remote = Path(os.environ["FAKE_REMOTE"])
if a[:3] == ["shell", "test", "-d"]:
    sys.exit(0 if os.environ["FAKE_DIR_EXISTS"] == "1" else 1)
if a[:3] == ["shell", "ls", "-1"]:
    sys.stdout.buffer.write(Path(os.environ["FAKE_LISTING"]).read_bytes())
    sys.exit(int(os.environ["FAKE_LIST_STATUS"]))
if a[:2] == ["exec-out", "cat"]:
    name = a[-1].rsplit("/", 1)[-1]
    p = remote / name
    if not p.is_file():
        sys.exit(2)
    sys.stdout.buffer.write(p.read_bytes())
    with open(os.environ["FAKE_COPIES"], "a") as f:
        f.write(name + "\n")
    sys.exit(int(os.environ["FAKE_READ_STATUS"]))
sys.exit(4)
"""


def remote_names(*names: str) -> dict[str, bytes]:
    return {PREFIX + n + ".png": PNG for n in names}


class PerfA1AdbTest(unittest.TestCase):
    script = SCRIPT.with_name("ci_android_upgrade_emulator.sh").read_text()
    pull = "30 adb pull remote sample.pftrace.part"
    wait = "60 adb wait-for-device"
    remove = "10 adb shell rm -f remote"

    def run_shell(self, body, status="ok\n", **codes):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "sample.pid").write_text("123\n")
            (root / "sample.status").write_text(status)
            fake = root / "adb"
            fake.write_text(r"""#!/bin/bash
case "$1" in
  pull)
    rc=$FIRST
    if [[ -f attempted ]]; then rc=$RETRY; fi
    touch attempted
    if (( rc )); then
      echo partial > "$3"
      echo "[  0%] $2"
      echo "adb: device offline ($rc)" >&2
      exit "$rc"
    fi
    echo complete > "$3" ;;
  wait-for-device) echo "waiting for device" >&2; exit "$WAIT" ;;
  shell)
    if [[ "$2" == pm ]]; then echo "$*" >> calls; exit "$CLEAR"; fi
    if [[ "$2" == rm ]]; then exit "$REMOVE"; fi ;;
  *) exit 99 ;;
esac
""")
            fake.chmod(0o755)
            env = dict(FIRST=0, RETRY=0, WAIT=0, CLEAR=0, REMOVE=0, CLEANUP=0)
            env.update(codes)
            proc = subprocess.run(["bash", "-c", r"""
set -euo pipefail
timeout() {
  if [[ "$1" == 15 ]]; then echo stop >> calls; else echo "$*" >> calls; fi
  shift
  "$@"
}
a1_phase() { echo "$*" >> calls; return "$CLEANUP"; }
trace_prefix=sample trace_remote=remote pkg=atlas seeded=1 scale=0
""" + body], cwd=root, text=True, capture_output=True, timeout=5,
                env={**os.environ, "PATH": f"{root}:{os.environ['PATH']}",
                     **{k: str(v) for k, v in env.items()}})
            files = {p.name: p.read_text() for p in root.glob("sample.*")}
            return proc, (root / "calls").read_text().splitlines(), files

    def test_trace_pull(self):
        stop = self.script[self.script.index("  trace_stop() {"):self.script.index("  trace_report() {")]
        for first, wait, retry, remove, prior, error in [
            (0, 0, 0, 0, "", ""),
            (7, 0, 0, 0, "", ""),
            (7, 0, 0, 4, "", "rm exit=4\n"),
            (7, 124, 0, 0, "", "pull wait-for-device exit=124\n"),
            (7, 0, 9, 0, "", "pull retry exit=9\n"),
            (7, 0, 0, 0, "prelaunch uptime exit=3\n", ""),
        ]:
            with self.subTest(first=first, wait=wait, retry=retry, remove=remove, prior=prior):
                proc, calls, files = self.run_shell(
                    stop + "trace_stop >> sample.log 2>&1", "ok\n" + prior,
                    FIRST=first, WAIT=wait, RETRY=retry, REMOVE=remove)
                self.assertEqual(proc.returncode, 0, proc.stderr)
                expected = ["stop", self.pull]
                log = files["sample.log"]
                if first:
                    expected.append(self.wait)
                    self.assertIn("[  0%] remote\nadb: device offline (7)\npull exit=7", log)
                    self.assertIn(f"waiting for device\npull wait-for-device exit={wait}", log)
                    if not wait:
                        expected.append(self.pull)
                        self.assertIn(f"pull retry exit={retry}", log)
                    if retry:
                        self.assertIn("adb: device offline (9)", log)
                self.assertEqual(calls, expected + [self.remove])
                self.assertEqual(files["sample.status"], "ok\n" + prior + error)
                self.assertEqual(files.get("sample.pftrace"), None if wait or retry else "complete\n")

    def test_finish(self):
        finish = self.script[self.script.index("  a1_cleanup() {"):self.script.index("  trap a1_finish EXIT")]
        for benchmark, wait, cleanup, clear, expected in [
            (0, 0, 0, 0, 0), (0, 124, 0, 0, 1), (0, 0, 1, 0, 1),
            (0, 0, 0, 1, 1), (42, 0, 0, 0, 42), (42, 124, 1, 1, 42),
        ]:
            with self.subTest(benchmark=benchmark, wait=wait, cleanup=cleanup, clear=clear):
                proc, calls, _ = self.run_shell(
                    finish + f'trace_prefix=""\ntrap a1_finish EXIT\nexit {benchmark}',
                    WAIT=wait, CLEANUP=cleanup, CLEAR=clear)
                self.assertEqual(calls, [self.wait, "cleanup cleanupOnlyPerfA1Fixture", "shell pm clear atlas"])
                self.assertEqual(proc.returncode, expected, proc.stderr)
                self.assertEqual("PASS: PERF-A1A" in proc.stdout, expected == 0)
                if wait:
                    self.assertIn("cleanup wait-for-device exit=124", proc.stderr)


class EvidenceCollectionTest(unittest.TestCase):
    def run_script(self, mode: str, *, files: dict[str, bytes] | None = None,
                   listing: bytes | None = None, list_status: int = 0,
                   dir_exists: bool = True, read_status: int = 0,
                   local: dict[str, bytes] | None = None,
                   declared: dict[str, str] | None = None,
                   extra_env: dict[str, str] | None = None):
        files = files or {}
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            remote = root / "remote"
            remote.mkdir()
            for name, data in files.items():
                (remote / name).write_bytes(data)
            if listing is None:
                listing = "".join(n + "\n" for n in sorted(files)).encode()
            (root / "listing.bin").write_bytes(listing)
            fake = root / "bin" / "adb"
            fake.parent.mkdir()
            fake.write_text(FAKE_ADB, encoding="utf-8")
            fake.chmod(0o755)
            work = root / "work"
            (work / "ui-evidence").mkdir(parents=True)
            for name, data in (local or {}).items():
                (work / "ui-evidence" / name).write_bytes(data)
            env = dict(os.environ)
            env.update(PATH=f"{fake.parent}:{env.get('PATH', '')}",
                       FAKE_REMOTE=str(remote), FAKE_LISTING=str(root / "listing.bin"),
                       FAKE_LIST_STATUS=str(list_status),
                       FAKE_DIR_EXISTS="1" if dir_exists else "0",
                       FAKE_READ_STATUS=str(read_status),
                       FAKE_COPIES=str(root / "copies.log"))
            if declared is not None:
                ddir = root / "declared"
                ddir.mkdir()
                for fname, text in declared.items():
                    (ddir / fname).write_text(text, encoding="utf-8")
                env["ATLAS_UI_EVIDENCE_DECLARED_DIR"] = str(ddir)
            # The verifier's parity step is for real, complete emulator
            # evidence. This host-only fake-adb fixture must explicitly opt
            # into the generic declared-set checker even when using the real
            # declaration directory, so arbitrary byte stubs cannot be
            # reported as full parity captures.
            if declared is None:
                env["ATLAS_UI_EVIDENCE_DECLARED_DIR"] = str(DECLARED)
            env.update(extra_env or {})
            proc = subprocess.run(["bash", str(SCRIPT), mode], cwd=work, env=env,
                                  text=True, capture_output=True, timeout=30)
            copies_log = root / "copies.log"
            copies = copies_log.read_text().splitlines() if copies_log.exists() else []
            outputs = sorted(p.name for p in (work / "ui-evidence").glob("*.png"))
            return proc, copies, outputs

    # --- discovery (pull / pull-some) ---

    def test_lf_listing_pulls_every_safe_name(self):
        files = remote_names("viewer-after-swipe", "selection_556-header")
        proc, copies, outputs = self.run_script("pull", files=files)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(copies, sorted(files))
        self.assertEqual(outputs, ["selection_556-header.png", "viewer-after-swipe.png"])
        self.assertIn("Pulled 2 UI-evidence screenshots", proc.stdout)

    def test_crlf_listing(self):
        files = remote_names("viewer-after-swipe")
        listing = (PREFIX + "viewer-after-swipe.png\r\n").encode()
        proc, copies, outputs = self.run_script("pull", files=files, listing=listing)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(outputs, ["viewer-after-swipe.png"])

    def test_unsafe_and_unrelated_names_are_not_copied(self):
        good = PREFIX + "good_one-2.png"
        listing = "\n".join([
            good, "../" + good, PREFIX + "bad name.png", PREFIX + "bad.png;touch-evil",
            "unrelated.png", PREFIX + "bad.PNG", PREFIX + "name.png/../other.png",
            PREFIX + ".png", PREFIX + "-leading-dash.png", PREFIX + "$(touch x).png",
        ]).encode() + b"\n"
        proc, copies, outputs = self.run_script("pull", files={good: PNG}, listing=listing)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(copies, [good])
        self.assertEqual(outputs, ["good_one-2.png"])
        self.assertIn("Ignoring non-evidence file", proc.stderr)

    def test_duplicate_listing_entries_copied_once(self):
        name = PREFIX + "same-name.png"
        listing = (name + "\n" + name + "\r\n").encode()
        proc, copies, _ = self.run_script("pull", files={name: PNG}, listing=listing)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(copies, [name])

    def test_empty_listing_fails_pull_but_not_pull_some(self):
        proc, copies, _ = self.run_script("pull", listing=b"")
        self.assertNotEqual(proc.returncode, 0)
        self.assertIn("No ATLAS UI screenshot evidence", proc.stdout)
        self.assertEqual(copies, [])
        proc, copies, _ = self.run_script("pull-some", listing=b"")
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("Pulled 0 UI-evidence screenshots", proc.stdout)

    def test_missing_directory_is_zero_shots(self):
        proc, copies, _ = self.run_script("pull-some", dir_exists=False)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(copies, [])
        proc, _, _ = self.run_script("pull", dir_exists=False)
        self.assertNotEqual(proc.returncode, 0)

    def test_failed_listing_with_valid_stdout_fails(self):
        files = remote_names("viewer-after-swipe")
        for mode in ("pull", "pull-some"):
            proc, copies, _ = self.run_script(mode, files=files, list_status=1)
            self.assertNotEqual(proc.returncode, 0, mode)
            self.assertIn("Could not list", proc.stderr)
            self.assertEqual(copies, [])

    def test_listed_but_missing_file_fails(self):
        listing = (PREFIX + "gone.png\n").encode()
        proc, _, _ = self.run_script("pull-some", listing=listing)
        self.assertNotEqual(proc.returncode, 0)

    def test_failed_adb_read_fails(self):
        proc, copies, _ = self.run_script(
            "pull-some", files=remote_names("viewer-after-swipe"), read_status=3)
        self.assertNotEqual(proc.returncode, 0)
        self.assertEqual(copies, [PREFIX + "viewer-after-swipe.png"])

    # --- verify against the declared set ---

    def test_verify_passes_on_exact_declared_set(self):
        proc, _, _ = self.run_script(
            "verify", local={"a.png": PNG, "b-2.png": PNG},
            declared={"one.txt": "# feature one\na\n", "two.txt": "b-2  # trailing comment\n\n"})
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn("PASS: 2 real PNG screenshots", proc.stdout)
        self.assertIn("::group::UI evidence base64 a.png", proc.stdout)
        self.assertIn("::group::UI evidence base64 b-2.png", proc.stdout)

    def test_verify_rejects_missing_declared_shot(self):
        proc, _, _ = self.run_script("verify", local={"a.png": PNG},
                                     declared={"x.txt": "a\nb\n"})
        self.assertNotEqual(proc.returncode, 0)
        self.assertIn("Missing UI-evidence PNGs: ['b']", proc.stderr)

    def test_verify_rejects_undeclared_shot(self):
        proc, _, _ = self.run_script("verify", local={"a.png": PNG, "new.png": PNG},
                                     declared={"x.txt": "a\n"})
        self.assertNotEqual(proc.returncode, 0)
        self.assertIn("Undeclared UI-evidence PNGs", proc.stderr)
        self.assertIn("'new'", proc.stderr)

    def test_verify_rejects_name_declared_twice(self):
        proc, _, _ = self.run_script("verify", local={"a.png": PNG},
                                     declared={"x.txt": "a\n", "y.txt": "a\n"})
        self.assertNotEqual(proc.returncode, 0)
        self.assertIn("declared in both", proc.stderr)

    def test_verify_rejects_bad_declared_name(self):
        proc, _, _ = self.run_script("verify", local={"a.png": PNG},
                                     declared={"x.txt": "a\nbad name\n"})
        self.assertNotEqual(proc.returncode, 0)
        self.assertIn("Bad UI-evidence name", proc.stderr)

    def test_verify_rejects_empty_declaration(self):
        proc, _, _ = self.run_script("verify", declared={"x.txt": "# nothing\n"})
        self.assertNotEqual(proc.returncode, 0)
        self.assertIn("No UI-evidence names declared", proc.stderr)

    def test_verify_rejects_invalid_png(self):
        for data in (b"not a png" * 200, PNG[:100]):
            proc, _, _ = self.run_script("verify", local={"a.png": data},
                                         declared={"x.txt": "a\n"})
            self.assertNotEqual(proc.returncode, 0)
            self.assertIn("Invalid image", proc.stderr)

    def test_verify_rejects_empty_evidence_with_real_declarations(self):
        proc, _, _ = self.run_script("verify")
        self.assertNotEqual(proc.returncode, 0)
        self.assertIn("Missing UI-evidence PNGs", proc.stderr)

    def test_real_declarations_are_valid_and_unique(self):
        local = {}
        for f in sorted(DECLARED.glob("*.txt")):
            for raw in f.read_text(encoding="utf-8").splitlines():
                n = raw.split("#", 1)[0].strip()
                if n:
                    local[n + ".png"] = PNG
        self.assertGreater(len(local), 0)
        proc, _, _ = self.run_script("verify", local=local)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertIn(f"PASS: {len(local)} real PNG screenshots", proc.stdout)

    def test_verify_fails_closed_with_python_optimizations(self):
        # #637: PYTHONOPTIMIZE strips assert statements; verify must still fail.
        optimized = {"PYTHONOPTIMIZE": "1"}
        cases = {
            "empty pull dir": dict(),
            "missing shot": dict(local={"a.png": PNG}, declared={"x.txt": "a\nb\n"}),
            "undeclared shot": dict(local={"a.png": PNG, "new.png": PNG},
                                    declared={"x.txt": "a\n"}),
            "declared twice": dict(local={"a.png": PNG},
                                   declared={"x.txt": "a\n", "y.txt": "a\n"}),
            "bad name": dict(local={"a.png": PNG}, declared={"x.txt": "a\nbad name\n"}),
            "no declarations": dict(declared={"x.txt": "# nothing\n"}),
            "invalid png": dict(local={"a.png": PNG[:100]}, declared={"x.txt": "a\n"}),
        }
        for label, kwargs in cases.items():
            with self.subTest(label):
                proc, _, _ = self.run_script("verify", extra_env=optimized, **kwargs)
                self.assertEqual(proc.returncode, 1, proc.stdout + proc.stderr)
                self.assertNotIn("PASS:", proc.stdout)

    # --- #1075: pull on exit never changes the job's status ---

    def test_pull_on_exit_pulls_what_exists(self):
        files = remote_names("a-shot", "b-shot")
        proc, copies, outputs = self.run_script("pull-on-exit", files=files)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        self.assertEqual(outputs, ["a-shot.png", "b-shot.png"])

    def test_pull_on_exit_swallows_failures(self):
        for label, expected_status, kwargs in (
            ("failed listing", 1, dict(files=remote_names("a"), list_status=1)),
            ("failed copy", 3, dict(files=remote_names("a"), read_status=3)),
            ("no directory", None, dict(dir_exists=False)),
        ):
            with self.subTest(label):
                proc, _, _ = self.run_script("pull-on-exit", **kwargs)
                self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
                if expected_status is not None:  # nothing to pull is not a failure
                    self.assertIn(f"failed with status {expected_status}", proc.stdout + proc.stderr)

    def test_emulator_script_pulls_evidence_on_any_exit(self):
        script = Path(__file__).with_name("ci_android_upgrade_emulator.sh").read_text()
        trap = script.index("trap pull_evidence_on_exit EXIT")
        suite = script.index("gradle :app:connectedDebugAndroidTest")
        normal = script.index("evidence_pulled=1")
        self.assertLess(trap, suite)
        self.assertLess(suite, normal)
        trap_body = script[trap - 900:trap]
        self.assertIn('exit "$status"', trap_body)
        self.assertIn('pull_exit=$?', trap_body)

    def test_unknown_mode_fails_closed(self):
        proc, copies, _ = self.run_script("not-a-mode")
        self.assertNotEqual(proc.returncode, 0)
        self.assertIn("usage:", proc.stderr)
        self.assertEqual(copies, [])

    def test_merge_uses_newer_screenshot_and_keeps_old_only_file(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            old, new, work = root / "old", root / "new", root / "work"
            for directory in (old, new, work):
                directory.mkdir()
            (old / "same.png").write_bytes(b"old")
            (old / "old-only.png").write_bytes(b"kept")
            (new / "same.png").write_bytes(b"new")
            proc = subprocess.run(["bash", str(SCRIPT), "merge", str(old), str(new)],
                                  cwd=work, text=True, capture_output=True)
            self.assertEqual(0, proc.returncode, proc.stderr)
            self.assertEqual(b"new", (work / "ui-evidence/same.png").read_bytes())
            self.assertEqual(b"kept", (work / "ui-evidence/old-only.png").read_bytes())

    def test_merge_declared_only_skips_undeclared_carried_shot(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            old, decl, work = root / "old", root / "decl", root / "work"
            for directory in (old, decl, work):
                directory.mkdir()
            (decl / "a.txt").write_text("kept-shot  # comment\n")
            (old / "kept-shot.png").write_bytes(b"kept")
            (old / "diag-only.png").write_bytes(b"diag")
            proc = subprocess.run(["bash", str(SCRIPT), "merge", "--declared-only", str(old)],
                                  cwd=work, text=True, capture_output=True,
                                  env={**os.environ, "ATLAS_UI_EVIDENCE_DECLARED_DIR": str(decl)})
            self.assertEqual(0, proc.returncode, proc.stderr)
            self.assertEqual(b"kept", (work / "ui-evidence/kept-shot.png").read_bytes())
            self.assertFalse((work / "ui-evidence/diag-only.png").exists())
            self.assertIn("Not carried (undeclared)", proc.stdout)


if __name__ == "__main__":
    unittest.main()
