"""#2288: a branch older than main's newest build test gets a message it can act on."""
import contextlib
import io
import subprocess
import tempfile
import unittest
from pathlib import Path

import ci_require_test_files as subject

REPO = Path(__file__).resolve().parents[1]
WORKFLOW = """\
name: Build
jobs:
  other:
    steps:
      - run: python3 -m unittest discover -s scripts -p 'test_of_another_job.py'
  build:
    # python3 -m unittest discover -s scripts -p 'test_in_a_comment.py'
    steps:
      - run: python3 -m unittest discover -s scripts -p 'test_old.py'
      - name: Several
        run: |
          python3 -m unittest discover -s scripts -p "test_new.py" -v
          # python3 -m unittest discover -s scripts -p 'test_switched_off.py' -v
          python3 -m unittest discover -s tools/luts -p 'test_*.py' -v
          python3 scripts/verify.py
          echo "python3 is here"
  # after build
  later:
    steps:
      - run: python3 -m unittest discover -s scripts -p 'test_later.py'
"""


class RequireTestFilesTest(unittest.TestCase):
    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.addCleanup(self.folder.cleanup)
        self.root = Path(self.folder.name) / "checkout"
        for path in ("scripts/test_old.py", "scripts/test_new.py", "tools/luts/test_a.py", "scripts/verify.py"):
            self.write(path)
        self.workflow = Path(self.folder.name) / "build.yml"
        self.workflow.write_text(WORKFLOW, encoding="utf-8")

    def write(self, path):
        (self.root / path).parent.mkdir(parents=True, exist_ok=True)
        (self.root / path).write_text("", encoding="utf-8")

    def check(self, *extra):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            code = subject.main(["--workflow", str(self.workflow), "--root", str(self.root), *extra])
        return code, out.getvalue()

    def git(self, *args):
        return subprocess.run(
            ["git", "-C", str(self.root), "-c", "user.name=t", "-c", "user.email=t@example.invalid", *args],
            check=True, capture_output=True, text=True).stdout.strip()

    def test_all_files_present(self):
        code, out = self.check()
        self.assertEqual((0, "4 of 4 Python files of job build are here.\n"), (code, out))

    def test_a_missing_file_is_named_with_the_cure(self):
        (self.root / "scripts/test_new.py").unlink()
        code, out = self.check("--main", "4806206")
        self.assertEqual(1, code)
        self.assertIn("::error::scripts/test_new.py is missing from this branch: it predates main 4806206. "
                      "Merge main into the branch and push again.", out)
        self.assertEqual(1, out.count("::error::"))

    def test_comments_other_jobs_and_globs_give_no_false_alarm(self):
        self.assertEqual(
            ["scripts/test_old.py", "scripts/test_new.py", "tools/luts/test_*.py", "scripts/verify.py"],
            subject.named_files(WORKFLOW, "build"))

    def test_a_glob_without_a_match_is_missing(self):
        (self.root / "tools/luts/test_a.py").unlink()
        code, out = self.check()
        self.assertEqual(1, code)
        self.assertIn("tools/luts/test_*.py is missing", out)

    def test_a_name_that_main_does_not_have_either_is_a_fault_in_the_workflow(self):
        self.git("init", "-q")
        self.git("add", "-A")
        self.git("commit", "-qm", "merge with main")
        rev = self.git("rev-parse", "HEAD")
        (self.root / "scripts/test_new.py").unlink()
        self.assertIn("it predates main", self.check("--rev", rev)[1])
        self.git("commit", "-qam", "main without the file")
        code, out = self.check("--rev", self.git("rev-parse", "HEAD"))
        self.assertEqual(1, code)
        self.assertIn("neither this branch nor its merge with main has it", out)
        self.assertNotIn("Merge main into", out)

    def test_a_revision_git_does_not_know_still_gives_the_cure(self):
        self.git("init", "-q")
        (self.root / "scripts/test_new.py").unlink()
        with contextlib.redirect_stderr(io.StringIO()):
            code, out = self.check("--rev", "0" * 40)
        self.assertEqual(1, code)
        self.assertIn("Merge main into the branch", out)

    def test_the_real_workflow(self):
        workflow = REPO / ".github/workflows/build-apk.yml"
        paths = subject.named_files(workflow.read_text(encoding="utf-8"), "build")
        self.assertIn("scripts/test_ci_emulator_main_merge.py", paths)
        self.assertIn(".github/tests/test_preview_signing_boundary.py", paths)
        self.assertEqual([], subject.missing_files(paths, REPO))


if __name__ == "__main__":
    unittest.main()
