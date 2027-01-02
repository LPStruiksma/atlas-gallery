"""Host tests for the U6 (#991) emulator carry-forward helper, on real Git repositories."""
import json
import subprocess
import sys
import tempfile
import unittest
import unittest.mock
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import ci_emulator_carry_forward as carry  # noqa: E402
from ci_suite_partition import PREFIX, SHARD_COUNT, partition  # noqa: E402

PKG = "nl.atlas.gallery"
ISOLATED = "nl.atlas.gallery.featureaiedit.provider.local.LocalEraseInstrumentedTest"


def run(*args, cwd):
    return subprocess.run(args, cwd=cwd, check=True, text=True, capture_output=True).stdout.strip()


def test_source(name, extra=""):
    return (f"package {PKG}\n\nimport org.junit.Test\n\n@RunWith(AndroidJUnit4::class)\n"
            f"class {name} {{\n    @Test\n    fun passes() {{\n        val s = \"class Phantom\"\n    }}\n}}\n{extra}")


def discovery(items):
    lines = []
    for cls, method in sorted(items):
        for code in (1, 0):
            lines += [f"INSTRUMENTATION_STATUS: class={cls}", f"INSTRUMENTATION_STATUS: test={method}",
                      f"INSTRUMENTATION_STATUS: numtests={len(items)}", f"INSTRUMENTATION_STATUS_CODE: {code}"]
    return "\n".join(lines + ["INSTRUMENTATION_CODE: -1", ""])


def junit(path, items, failing=()):
    path.parent.mkdir(parents=True, exist_ok=True)
    cases = "".join(
        f'<testcase classname="{c}" name="{m}">' + ("<failure>boom</failure>" if (c, m) in failing else "")
        + "</testcase>" for c, m in sorted(items))
    path.write_text(f"<testsuite>{cases}</testsuite>")


class Repo:
    """A Git repository with eight androidTest classes and one main source."""

    def __init__(self, root):
        self.root = root
        root.mkdir(parents=True)
        run("git", "init", "-q", "-b", "work", cwd=root)
        run("git", "config", "user.email", "t@example.invalid", cwd=root)
        run("git", "config", "user.name", "t", cwd=root)
        for index in range(8):
            self.write(f"app/src/androidTest/java/nl/atlas/gallery/X{index}Test.kt", test_source(f"X{index}Test"))
        self.write("app/src/androidTest/java/nl/atlas/gallery/Fixtures.kt",
                   f"package {PKG}\n\nobject Fixtures {{\n    val size = 3\n}}\n")
        self.write("app/src/main/java/nl/atlas/gallery/App.kt", f"package {PKG}\nclass App\n")
        self.prior = self.commit("base")

    def write(self, rel, text):
        path = self.root / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text)

    def commit(self, message):
        run("git", "add", "-A", cwd=self.root)
        run("git", "commit", "-q", "-m", message, cwd=self.root)
        return run("git", "rev-parse", "HEAD", cwd=self.root)


TESTS = {(f"{PKG}.X{i}Test", "passes") for i in range(8)} | {(ISOLATED, "erases")}


def prior_artifacts(root, failing=(), missing=()):
    """The full-suite shard artifacts as the emulator-ui job downloads them."""
    bins = partition(TESTS)
    raw = discovery(TESTS)
    for index in range(SHARD_COUNT):
        shard = root / f"{PREFIX}{index}"
        (shard / "ui-evidence").mkdir(parents=True)
        (shard / "ui-evidence/suite-discovery.txt").write_text(raw)
        (shard / "ui-evidence/suite-selector.txt").write_text(",".join(sorted(bins[index])) + "\n")
        classes = set(bins[index]) | ({ISOLATED} if index == SHARD_COUNT - 1 else set())
        items = {i for i in TESTS if i[0] in classes and i not in missing}
        junit(shard / carry.RESULTS / "connected/TEST-shard.xml", items, failing)
    return root


class CarryTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        base = Path(self.tmp.name)
        self.repo = Repo(base / "repo")
        self.prior = prior_artifacts(base / "prior")
        self.out = base / "plan"
        self.cwd = Path.cwd()
        import os
        os.chdir(self.repo.root)

    def tearDown(self):
        import os
        os.chdir(self.cwd)
        self.tmp.cleanup()

    def plan(self, prior=None):
        return carry.plan(self.repo.prior, run("git", "rev-parse", "HEAD", cwd=self.repo.root),
                          prior or self.prior, self.out)

    def test_main_code_change_runs_full_suite(self):
        self.repo.write("app/src/main/java/nl/atlas/gallery/App.kt", f"package {PKG}\nclass App(val x: Int)\n")
        self.repo.commit("main change")
        eligible, reason = self.plan()
        self.assertFalse(eligible)
        self.assertIn("ineligible paths: app/src/main/java/nl/atlas/gallery/App.kt", reason)

    def test_unrelated_history_only_compares_trees(self):
        run("git", "checkout", "-q", "--orphan", "other", cwd=self.repo.root)
        self.repo.write("docs/x.md", "x\n")
        self.repo.commit("unrelated")
        eligible, reason = self.plan()
        self.assertTrue(eligible, reason)

    def test_same_head_reruns_failures_errors_and_missing(self):
        failed, errored, missing = sorted(TESTS)[1:4]
        prior = prior_artifacts(Path(self.tmp.name) / "red", [failed, errored], [missing])
        for xml in prior.rglob("*.xml"):
            case = f'classname="{errored[0]}" name="{errored[1]}">'
            xml.write_text(xml.read_text().replace(case + "<failure>boom</failure>", case + "<error/>"))
        eligible, reason = self.plan(prior)
        self.assertTrue(eligible, reason)
        data = carry.load_plan(self.out)
        self.assertEqual(data["changed_paths"], [])
        main, isolated = carry.rerun(TESTS, data)
        ran = {failed, errored, missing}
        self.assertEqual(main, sorted(c for c, _ in ran))
        summary = carry.verify(prior, self.shard(TESTS, main, isolated, ran), self.out)
        self.assertIn("6 tests carried, 3 rerun in 3 classes (9 discovered)", summary)

    def test_empty_paths_still_require_valid_matching_status(self):
        for status in ("M\0docs/a\0", "M\0docs/a"):
            with self.subTest(status=status), unittest.mock.patch.object(carry, "git", side_effect=[
                    subprocess.CompletedProcess([], 0, "", ""),
                    subprocess.CompletedProcess([], 0, status, "")]):
                self.assertFalse(carry.classify("a", "b")[0])

    def test_build_and_ci_changes_refused(self):
        for path in ("app/build.gradle.kts", "scripts/ci.sh", ".github/workflows/build-apk.yml"):
            self.repo.write(path, "change")
        self.repo.commit("CI")
        eligible, reason = self.plan()
        self.assertFalse(eligible)
        for path in ("app/build.gradle.kts", "scripts/ci.sh", ".github/workflows/build-apk.yml"):
            self.assertIn(path, reason)

    def test_deleted_test_runs_full_suite(self):
        (self.repo.root / "app/src/androidTest/java/nl/atlas/gallery/X7Test.kt").unlink()
        self.repo.commit("delete")
        eligible, reason = self.plan()
        self.assertFalse(eligible)
        self.assertIn("deleted Android test", reason)

    def test_shared_helper_change_runs_full_suite(self):
        # Unchanged classes may use Fixtures; rerunning only its file would hide that.
        self.repo.write("app/src/androidTest/java/nl/atlas/gallery/Fixtures.kt",
                        f"package {PKG}\n\nobject Fixtures {{\n    val size = 4\n}}\n")
        self.repo.commit("helper")
        eligible, reason = self.plan()
        self.assertFalse(eligible)
        self.assertIn("declares shared object nl.atlas.gallery.Fixtures", reason)

    def test_non_source_android_test_change_runs_full_suite(self):
        self.repo.write("app/src/androidTest/assets/fixture.json", "{}\n")
        self.repo.commit("asset")
        eligible, reason = self.plan()
        self.assertFalse(eligible)
        self.assertIn("non-source Android test change", reason)

    def test_prior_carry_run_is_not_a_baseline(self):
        (self.prior / f"{PREFIX}0/ui-evidence/carry-selector.txt").write_text("main=\nisolated=\n")
        self.repo.write("docs/x.md", "x\n")
        self.repo.commit("docs")
        eligible, reason = self.plan()
        self.assertFalse(eligible)
        self.assertIn("itself a carry run", reason)

    def test_missing_prior_shard_runs_full_suite(self):
        import shutil
        shutil.rmtree(self.prior / f"{PREFIX}2")
        self.repo.write("docs/x.md", "x\n")
        self.repo.commit("docs")
        eligible, reason = self.plan()
        self.assertFalse(eligible)
        self.assertIn("previous shard 2 has no discovery", reason)

    def carry_end_to_end(self, failing=(), missing=()):
        prior = prior_artifacts(Path(self.tmp.name) / "prior-red", failing, missing)
        self.repo.write("app/src/androidTest/java/nl/atlas/gallery/X5Test.kt",
                        test_source("X5Test", "\nprivate fun local() = 1\n"))
        self.repo.write("app/src/androidTest/java/nl/atlas/gallery/NewTest.kt", test_source("NewTest"))
        self.repo.write("scripts/ui-evidence.d/new.txt", "new\n")
        self.repo.commit("tests only")
        eligible, reason = self.plan(prior)
        self.assertTrue(eligible, reason)
        current = TESTS | {(f"{PKG}.NewTest", "passes")}
        main, isolated = carry.rerun(current, carry.load_plan(self.out))
        return prior, current, main, isolated

    def shard(self, current, main, isolated, ran, failing=()):
        shard = Path(self.tmp.name) / "current"
        (shard / "ui-evidence").mkdir(parents=True)
        (shard / "ui-evidence/suite-discovery.txt").write_text(discovery(current))
        (shard / "ui-evidence/carry-selector.txt").write_text(f"main={','.join(main)}\nisolated={','.join(isolated)}\n")
        junit(shard / carry.RESULTS / "connected/TEST-carry.xml", ran, failing)
        return shard

    def test_test_only_change_reruns_changed_new_and_failed_classes(self):
        failing = {(f"{PKG}.X3Test", "passes"), (ISOLATED, "erases")}
        prior, current, main, isolated = self.carry_end_to_end(failing=failing)
        self.assertEqual(main, [f"{PKG}.NewTest", f"{PKG}.X3Test", f"{PKG}.X5Test"])
        self.assertEqual(isolated, [ISOLATED])
        ran = {i for i in current if i[0] in set(main) | set(isolated)}
        summary = carry.verify(prior, self.shard(current, main, isolated, ran), self.out)
        self.assertIn("6 tests carried, 4 rerun in 4 classes (10 discovered)", summary)

    def test_mostly_red_prior_run_runs_full_suite(self):
        prior = prior_artifacts(Path(self.tmp.name) / "prior-red", failing=TESTS)
        self.repo.write("docs/x.md", "x\n")
        self.repo.commit("docs")
        with unittest.mock.patch.object(carry, "MAX_RERUN_CLASSES", 3):
            eligible, reason = self.plan(prior)
        self.assertFalse(eligible)
        self.assertIn("9 classes would rerun on one shard (limit 3", reason)

    def test_never_reported_prior_test_is_rerun(self):
        prior, current, main, _ = self.carry_end_to_end(missing={(f"{PKG}.X1Test", "passes")})
        self.assertIn(f"{PKG}.X1Test", main)

    def test_verify_refuses_missing_rerun_identity(self):
        prior, current, main, isolated = self.carry_end_to_end()
        ran = {i for i in current if i[0] in set(main)} - {(f"{PKG}.NewTest", "passes")}
        with self.assertRaisesRegex(ValueError, "rerun missing"):
            carry.verify(prior, self.shard(current, main, isolated, ran), self.out)

    def test_verify_refuses_failed_rerun(self):
        prior, current, main, isolated = self.carry_end_to_end()
        ran = {i for i in current if i[0] in set(main)}
        with self.assertRaisesRegex(ValueError, "rerun tests failed"):
            carry.verify(prior, self.shard(current, main, isolated, ran, failing={(f"{PKG}.X5Test", "passes")}), self.out)

    def test_verify_refuses_selector_that_differs_from_plan(self):
        prior, current, main, isolated = self.carry_end_to_end()
        ran = {i for i in current if i[0] in set(main[:1])}
        with self.assertRaisesRegex(ValueError, "carry selector differs"):
            carry.verify(prior, self.shard(current, main[:1], isolated, ran), self.out)

    def test_plan_records_prior_head_and_changed_classes(self):
        self.carry_end_to_end()
        data = json.loads((self.out / carry.PLAN).read_text())
        self.assertEqual(data["prior_head"], self.repo.prior)
        self.assertEqual(data["changed_classes"], [f"{PKG}.NewTest", f"{PKG}.X5Test"])


class SourceTest(unittest.TestCase):
    def test_annotations_private_helpers_and_strings(self):
        package, decls = carry.top_level(test_source("ATest", "\nprivate fun helper() = 2\n"), "A.kt")
        self.assertEqual(package, PKG)
        self.assertEqual(decls, [("class", "ATest", False), ("fun", "helper", True)])

    def test_java_class(self):
        self.assertEqual(carry.top_level("package a.b;\nimport x.Y;\npublic final class JTest {\n}\n", "J.java"),
                         ("a.b", [("class", "JTest", False)]))

    def test_every_android_test_source_in_the_repository_parses(self):
        # A source the parser cannot read would force the full suite for every change to it.
        root = Path(__file__).resolve().parent.parent / "app/src/androidTest"
        sources = sorted(root.rglob("*.kt")) + sorted(root.rglob("*.java"))
        self.assertTrue(sources)
        for path in sources:
            with self.subTest(path=str(path)):
                carry.top_level(path.read_text(), str(path))

    def test_unrecognized_top_level_code_fails_closed(self):
        with self.assertRaisesRegex(ValueError, "unrecognized top-level code"):
            carry.top_level("package a\nwhat ever\n", "W.kt")

    def test_missing_package_fails_closed(self):
        with self.assertRaisesRegex(ValueError, "no unambiguous package"):
            carry.top_level("class A\n", "A.kt")

    def test_unterminated_string_fails_closed(self):
        with self.assertRaisesRegex(ValueError, "unterminated"):
            carry.top_level('package a\nval s = """\n', "S.kt")


if __name__ == "__main__":
    unittest.main()
