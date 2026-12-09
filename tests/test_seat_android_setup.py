"""Offline tests for scripts/dev/seat-android-setup.sh (atlas-gallery#1246).

curl, unzip and sdkmanager are stubbed on PATH; nothing is downloaded.
Run: python3 -m unittest discover -s tests -p 'test_seat_android_setup.py' -v
"""

from __future__ import annotations

import os
import stat
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCRIPT = ROOT / "scripts" / "dev" / "seat-android-setup.sh"

SDKMANAGER_STUB = """#!/usr/bin/env bash
if [ "$1" = "--licenses" ]; then
  echo "license output line"
  [ "${STUB_LICENSE_FAIL:-0}" = "1" ] && { echo "LICENSE-BOOM" >&2; exit 7; }
  exit 0
fi
echo "installing $*"
[ "${STUB_PACKAGE_FAIL:-0}" = "1" ] && { echo "PACKAGE-BOOM" >&2; exit 8; }
exit 0
"""


def _write_exec(path: Path, body: str) -> None:
    path.write_text(body)
    path.chmod(path.stat().st_mode | stat.S_IXUSR)


class SeatAndroidSetupTest(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.tmp = Path(self._tmp.name)
        self.bin = self.tmp / "bin"
        self.bin.mkdir()
        self.home = self.tmp / "home"
        self.home.mkdir()
        self.sdk = self.tmp / "sdk"
        stub_src = self.tmp / "sdkmanager.stub"
        _write_exec(stub_src, SDKMANAGER_STUB)
        _write_exec(
            self.bin / "curl",
            '#!/usr/bin/env bash\n[ "${STUB_CURL_FAIL:-0}" = "1" ] && exit 22\n'
            'while [ $# -gt 0 ]; do [ "$1" = "-o" ] && { : > "$2"; }; shift; done\n',
        )
        _write_exec(
            self.bin / "unzip",
            "#!/usr/bin/env bash\n"
            'while [ $# -gt 0 ]; do [ "$1" = "-d" ] && dest="$2"; shift; done\n'
            'mkdir -p "$dest/cmdline-tools/bin"\n'
            f'cp "{stub_src}" "$dest/cmdline-tools/bin/sdkmanager"\n',
        )

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def env(self, **extra: str) -> dict[str, str]:
        env = {
            "PATH": f"{self.bin}:{os.environ['PATH']}",
            "HOME": str(self.home),
            "ANDROID_HOME": str(self.sdk),
        }
        env.update(extra)
        return env

    def run_script(self, **extra: str) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            ["bash", str(SCRIPT)], env=self.env(**extra), capture_output=True, text=True
        )

    def test_success_prints_only_the_export_line(self) -> None:
        result = self.run_script()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout.strip(), f"export ANDROID_HOME={self.sdk}")
        init = self.home / ".gradle" / "init.d" / "atlas-seat-central-mirror.gradle"
        self.assertIn("maven-central.storage-download.googleapis.com", init.read_text())

    def test_download_failure_is_reported_and_exports_nothing(self) -> None:
        result = self.run_script(STUB_CURL_FAIL="1")
        self.assertEqual(result.returncode, 1)
        self.assertEqual(result.stdout, "")
        self.assertIn("download of commandlinetools", result.stderr)

    def test_license_failure_keeps_full_output(self) -> None:
        result = self.run_script(STUB_LICENSE_FAIL="1")
        self.assertEqual(result.returncode, 1)
        self.assertIn("license output line", result.stderr)
        self.assertIn("LICENSE-BOOM", result.stderr)
        self.assertEqual(result.stdout, "")

    def test_package_failure_keeps_full_output(self) -> None:
        result = self.run_script(STUB_PACKAGE_FAIL="1")
        self.assertEqual(result.returncode, 1)
        self.assertIn("PACKAGE-BOOM", result.stderr)

    def test_existing_different_init_file_is_preserved(self) -> None:
        init_dir = self.home / ".gradle" / "init.d"
        init_dir.mkdir(parents=True)
        mine = init_dir / "atlas-seat-central-mirror.gradle"
        mine.write_text("// my own settings\n")
        result = self.run_script()
        self.assertEqual(result.returncode, 3)
        self.assertEqual(mine.read_text(), "// my own settings\n")
        self.assertIn("kept existing", result.stderr)
        self.assertEqual(result.stdout, "")

    def test_unrelated_init_files_are_untouched_and_rerun_is_idempotent(self) -> None:
        init_dir = self.home / ".gradle" / "init.d"
        init_dir.mkdir(parents=True)
        other = init_dir / "central-mirror.gradle"
        other.write_text("// unrelated\n")
        self.assertEqual(self.run_script().returncode, 0)
        self.assertEqual(self.run_script().returncode, 0)
        self.assertEqual(other.read_text(), "// unrelated\n")

    def test_custom_gradle_user_home_is_used(self) -> None:
        custom = self.tmp / "gradle-home"
        result = self.run_script(GRADLE_USER_HOME=str(custom))
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertTrue((custom / "init.d" / "atlas-seat-central-mirror.gradle").exists())
        self.assertFalse((self.home / ".gradle").exists())

    def test_opt_out_writes_no_init_file(self) -> None:
        result = self.run_script(ATLAS_SEAT_NO_MIRROR="1")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertFalse((self.home / ".gradle").exists())

    def documented_caller(self, **extra: str) -> subprocess.CompletedProcess[str]:
        # The exact invocation from docs/testing/SEAT_LOCAL_BUILD.md, with a sentinel as "gradle".
        _write_exec(self.bin / "gradle", '#!/usr/bin/env bash\necho "GRADLE-RAN ANDROID_HOME=$ANDROID_HOME"\n')
        caller = (
            f'seat_env="$(bash "{SCRIPT}")" && eval "$seat_env" && '
            "gradle :app:testDebugUnitTest :app:assembleDebug --no-daemon"
        )
        return subprocess.run(
            ["bash", "-c", caller], env=self.env(**extra), capture_output=True, text=True
        )

    def test_documented_caller_runs_gradle_after_success(self) -> None:
        result = self.documented_caller()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout.strip(), f"GRADLE-RAN ANDROID_HOME={self.sdk}")

    def test_documented_caller_stops_before_gradle_on_each_failure(self) -> None:
        init_dir = self.home / "conflict-gradle" / "init.d"
        init_dir.mkdir(parents=True)
        (init_dir / "atlas-seat-central-mirror.gradle").write_text("// mine\n")
        cases = {
            "download": {"STUB_CURL_FAIL": "1"},
            "licenses": {"STUB_LICENSE_FAIL": "1"},
            "packages": {"STUB_PACKAGE_FAIL": "1"},
            "init conflict": {"GRADLE_USER_HOME": str(self.home / "conflict-gradle")},
        }
        for name, extra in cases.items():
            with self.subTest(name):
                result = self.documented_caller(**extra)
                self.assertNotEqual(result.returncode, 0)
                self.assertNotIn("GRADLE-RAN", result.stdout)

    def test_docs_show_the_guarded_invocation(self) -> None:
        doc = (ROOT / "docs" / "testing" / "SEAT_LOCAL_BUILD.md").read_text()
        self.assertIn('seat_env="$(bash scripts/dev/seat-android-setup.sh)" && eval "$seat_env" &&', doc)
        self.assertNotIn('\neval "$(bash scripts/dev/seat-android-setup.sh)"', doc)

    def test_sourcing_is_refused_and_leaves_shell_options_alone(self) -> None:
        probe = f'before="$-"; source "{SCRIPT}"; rc=$?; echo "rc=$rc same=$([ "$before" = "$-" ] && echo yes || echo no) alive=yes"'
        result = subprocess.run(
            ["bash", "-c", probe], env=self.env(), capture_output=True, text=True
        )
        self.assertEqual(result.stdout.strip(), "rc=2 same=yes alive=yes")
        self.assertFalse(self.sdk.exists())


if __name__ == "__main__":
    unittest.main()
