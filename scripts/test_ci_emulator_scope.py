import contextlib
import io
import os
from pathlib import Path
import subprocess
import tempfile
import textwrap
import unittest
from unittest.mock import patch

from ci_emulator_scope import decide, read_at

SOURCES = {
    "app/src/main/java/nl/atlas/gallery/featuremedia/Keys.kt": "package x\nfun key() = 1\n",
    "app/src/main/java/nl/atlas/gallery/Screen.kt": "import androidx.compose.runtime.Composable\n@Composable fun S() {}\n",
}


def reader(path):
    return SOURCES.get(path)


class WorkflowScopeTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.repo = Path(temp.name)
        root = Path(__file__).resolve().parents[1]
        workflow = (root / ".github/workflows/build-apk.yml").read_text()
        self.step = workflow.split("id: scope\n", 1)[1].split("      - name:", 1)[0]
        self.script = textwrap.dedent(self.step.split("run: |\n", 1)[1])

        def git(*args):
            return subprocess.check_output(["git", *args], cwd=self.repo, text=True).strip()

        git("init", "-q")
        git("config", "user.name", "Scope test")
        git("config", "user.email", "scope@example.invalid")

        def commit(*parents):
            return git("commit-tree", git("write-tree"), "-m", "fixture",
                       *(arg for parent in parents for arg in ("-p", parent)))

        base = commit()
        self.jvm = "app/src/test/java/PeopleReviewRefusalTest.kt"
        self.android = "app/src/androidTest/java/testkit/StockPhotosRule.kt"

        def add(path):
            (self.repo / path).parent.mkdir(parents=True)
            (self.repo / path).touch()
            git("add", path)

        add(self.jvm)
        self.old = commit(base)
        self.stale = commit(base, self.old)
        add(self.android)
        self.head = commit(self.old)
        self.current = commit(base, self.head)
        self.work = self.repo / "checkout"
        git("init", "-q", str(self.work))
        git("-C", str(self.work), "remote", "add", "origin", str(self.repo))
        (self.work / "scripts").symlink_to(root / "scripts")

    def scope(self, merge, head, expected):
        output = self.work / "output"
        env = dict(os.environ, MERGE_SHA=merge, HEAD_SHA=head,
                   RUNNER_TEMP=str(self.work), GITHUB_OUTPUT=str(output), LC_ALL="C")
        result = subprocess.run(["bash", "-c", self.script], cwd=self.work, env=env,
                                capture_output=True, text=True)
        log = result.stdout + result.stderr
        self.assertEqual(result.returncode, 0, log)
        self.assertEqual(output.read_text(), f"ui={expected}\n", log)
        self.assertIn("HEAD_SHA: ${{ github.event.pull_request.head.sha }}", self.step)
        self.assertIn(merge, log)
        self.assertIn(head, log)
        return log

    def test_stale_jvm_merge_runs_without_classifying_old_paths(self):
        log = self.scope(self.stale, self.head, "true")
        self.assertIn(self.old, log)
        self.assertNotIn(self.jvm, log)

    def test_missing_second_parent_runs_with_git_diagnostic(self):
        log = self.scope(self.old, self.head, "true")
        self.assertIn("fatal:", log)
        self.assertNotIn(self.jvm, log)

    def test_matching_jvm_merge_skips(self):
        self.assertIn(self.jvm, self.scope(self.stale, self.old, "false"))

    def test_matching_android_merge_runs(self):
        self.assertIn(self.android, self.scope(self.current, self.head, "true"))


class EmulatorScopeTest(unittest.TestCase):
    def test_docs_only_skips(self):
        ui, _ = decide(["docs/testing/EMULATOR_TESTS.md", "README.md", "changelog.d/x.md"], reader)
        self.assertFalse(ui)

    def test_isolated_jvm_test_source_and_tests_skip(self):
        # Both are confined to the JVM test source set, never packaged in the APK.
        ui, _ = decide(["app/src/test/java/nl/atlas/gallery/Keys.kt",
                        "app/src/test/java/nl/atlas/gallery/KeysTest.kt"], reader)
        self.assertFalse(ui)

    def test_plain_production_source_without_isolation_proof_runs(self):
        self.assertTrue(decide(["app/src/main/java/nl/atlas/gallery/featuremedia/Keys.kt"], reader)[0])

    def test_non_compose_android_runtime_source_runs(self):
        path = "app/src/main/java/nl/atlas/gallery/PeopleBackgroundRestore.kt"
        source = "import android.content.Context\nfun dir(c: Context) = c.noBackupFilesDir"
        self.assertTrue(decide([path], lambda _: source)[0])

    def test_rename_out_of_app_keeps_old_runtime_path(self):
        old = "app/src/main/java/nl/atlas/gallery/PeopleBackgroundRestore.kt"
        new = "docs/PeopleBackgroundRestore.kt"
        self.assertTrue(decide([old, new], reader)[0])

    def test_scope_and_trigger_paths_run(self):
        root = Path(__file__).resolve().parents[1]
        build = (root / ".github/workflows/build-apk.yml").read_text()
        trigger = (root / ".github/workflows/review-emulator-trigger.yml").read_text()
        for path in ("scripts/ci_emulator_scope.py", "scripts/test_ci_emulator_scope.py",
                     "scripts/ci_suite_partition.py", "scripts/test_ci_suite_partition.py",
                     "scripts/ci_suite_weights.json",
                     "scripts/ci_emulator_main_merge.py", "scripts/test_ci_emulator_main_merge.py",
                     ".github/workflows/review-emulator-trigger.yml"):
            with self.subTest(path=path):
                self.assertTrue(decide([path], reader)[0])
                self.assertEqual(build.count(f"- '{path}'"), 2)
        # A labeled event must reach this lightweight dispatch workflow for any PR
        # diff. Only build-apk's automatic pull_request/push triggers filter paths.
        event = trigger.split("permissions:", 1)[0]
        self.assertIn("types: [labeled]", event)
        self.assertNotIn("    paths:", event)
        self.assertNotIn("    paths-ignore:", event)
        self.assertIn("github.event.label.name == 'emulator:run'", trigger)
        self.assertIn("github.event.pull_request.head.repo.full_name == github.repository", trigger)
        self.assertIn("git diff --name-only --no-renames -z", build)

    def test_failed_git_read_preserves_original_diagnostic_and_runs(self):
        path = "app/src/main/java/nl/atlas/gallery/Gone.kt"
        cmd = ["git", "show", f"candidate:{path}"]
        error = subprocess.CalledProcessError(128, cmd, output=b"", stderr=b"fatal: bad object candidate\n")
        stderr = io.StringIO()
        with patch("ci_emulator_scope.subprocess.run", side_effect=error):
            with contextlib.redirect_stderr(stderr):
                self.assertTrue(decide([path], lambda p: read_at("candidate", p))[0])
        diagnostic = stderr.getvalue()
        self.assertIn("128", diagnostic)
        self.assertIn("fatal: bad object candidate", diagnostic)
        self.assertIn(f"candidate:{path}", diagnostic)

    def test_decode_failure_preserves_diagnostic_and_runs(self):
        path = "app/src/main/java/nl/atlas/gallery/Binary.kt"
        result = subprocess.CompletedProcess(["git", "show", f"candidate:{path}"], 0,
                                             stdout=b"\xff", stderr=b"git warning")
        stderr = io.StringIO()
        with patch("ci_emulator_scope.subprocess.run", return_value=result):
            with contextlib.redirect_stderr(stderr):
                self.assertTrue(decide([path], lambda p: read_at("candidate", p))[0])
        self.assertIn("UnicodeDecodeError", stderr.getvalue())
        self.assertIn("git warning", stderr.getvalue())

    def test_compose_source_runs(self):
        ui, _ = decide(["app/src/main/java/nl/atlas/gallery/Screen.kt"], reader)
        self.assertTrue(ui)

    def test_resources_manifest_gradle_androidtest_and_assets_run(self):
        for path in ("app/src/main/res/values/strings.xml", "app/src/main/AndroidManifest.xml",
                     "app/build.gradle.kts", "gradle/libs.versions.toml",
                     "app/src/androidTest/java/nl/atlas/gallery/XTest.kt",
                     "app/src/main/assets/models/blazepose/SOURCE.md",
                     "scripts/ci_ui_evidence.sh", ".github/workflows/build-apk.yml"):
            with self.subTest(path=path):
                self.assertTrue(decide([path], reader)[0])

    def test_deleted_or_unknown_source_runs(self):
        self.assertTrue(decide(["app/src/main/java/nl/atlas/gallery/Gone.kt"], reader)[0])

    def test_no_paths_runs(self):
        self.assertTrue(decide([], reader)[0])

    def test_one_ui_path_among_jvm_paths_runs(self):
        ui, _ = decide(["app/src/test/java/A.kt", "app/src/main/res/layout/a.xml"], reader)
        self.assertTrue(ui)


if __name__ == "__main__":
    unittest.main()
