"""Exercise the artifact CLI against paged GitHub responses and real ZIPs."""
import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from zipfile import ZipFile

SCRIPT = Path(__file__).with_name("ci_latest_artifacts.py")
SHARD = "ATLAS-android-UI-evidence-shard-"


def artifact(number, shard, time="23:06:28", expired=False):
    return {"id": number, "name": SHARD + str(shard),
            "created_at": f"2027-01-01T{time}Z", "expired": expired}


class LatestArtifactsTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.out = self.root / "out"
        gh = self.root / "gh"
        gh.write_text("""#!/bin/bash
set -eu
echo "$@" >> calls
case "$2" in
  repos/test/gallery/actions/runs/53208247930/artifacts?*) cat "page-${2##*=}" ;;
  repos/test/gallery/actions/artifacts/*/zip) id=${2%/zip}; cat "${id##*/}.zip" ;;
  *) echo "unexpected request $*" >&2; exit 1 ;;
esac
""")
        gh.chmod(0o755)

    def download(self, *pages):
        for index, page in enumerate(pages, 1):
            (self.root / f"page-{index}").write_text(json.dumps({
                "total_count": sum(map(len, pages)), "artifacts": page}))
        return subprocess.run([sys.executable, SCRIPT.resolve(), "53208247930", SHARD + "[0-9]", self.out],
                              cwd=self.root, capture_output=True, text=True,
                              env={**os.environ, "GITHUB_REPOSITORY": "test/gallery",
                                   "PATH": f"{self.root}:{os.environ['PATH']}"})

    def archive(self, number):
        with ZipFile(self.root / f"{number}.zip", "w") as archive:
            archive.writestr("ui-evidence/result.txt", str(number))

    def test_newer_lower_id_on_later_page_wins(self):
        self.archive(18431284776)
        first = [artifact(18431765113, 1)] + [artifact(i, f"other-{i}") for i in range(99)]
        result = self.download(first, [artifact(18431284776, 1, "23:43:20")])
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("id=18431765113 created_at=2027-01-01T23:06:28Z skipped", result.stdout)
        self.assertIn("id=18431284776 created_at=2027-01-01T23:43:20Z taken", result.stdout)
        self.assertEqual((self.out / (SHARD + "1") / "ui-evidence/result.txt").read_text(), "18431284776")

    def test_distinct_names_all_downloaded(self):
        for i in range(5):
            self.archive(i)
        result = self.download([artifact(i, i) for i in range(5)])
        self.assertEqual(result.returncode, 0, result.stderr)
        for i in range(5):
            self.assertEqual((self.out / (SHARD + str(i)) / "ui-evidence/result.txt").read_text(), str(i))

    def test_equal_time_uses_higher_id(self):
        self.archive(10)
        result = self.download([artifact(10, 0), artifact(9, 0)])
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("id=10 created_at=2027-01-01T23:06:28Z taken", result.stdout)

    def test_expired_winner_never_falls_back(self):
        result = self.download([artifact(2, 1), artifact(1, 1, "23:43:20", expired=True)])
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("expired", result.stderr)
        self.assertNotIn("/zip", (self.root / "calls").read_text())

    def test_api_error_preserves_body_and_stderr(self):
        (self.root / "gh").write_text("#!/bin/bash\necho 'artifact gone'\necho 'gh: HTTP 410' >&2\nexit 1\n")
        result = self.download()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("artifact gone", result.stderr)
        self.assertIn("gh: HTTP 410", result.stderr)

    def test_invalid_archive_preserves_error(self):
        (self.root / "1.zip").write_bytes(b"broken")
        result = self.download([artifact(1, 1)])
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("File is not a zip file", result.stderr)
