import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from ci_emulator_carry_forward import classify, classes_in_source, failed_methods


def result(code=0, stdout="", stderr=""):
    return subprocess.CompletedProcess([], code, stdout, stderr)


class CarryForwardTest(unittest.TestCase):
    def test_eligible_paths_require_ancestor(self):
        with patch("ci_emulator_carry_forward.git", side_effect=[
                result(), result(stdout="app/src/androidTest/X.kt\0docs/x.md\0"),
                result(stdout="M\0app/src/androidTest/X.kt\0M\0docs/x.md\0")]):
            eligible, paths, reason = classify("old", "new")
        self.assertTrue(eligible, reason)
        self.assertEqual(paths, ["app/src/androidTest/X.kt", "docs/x.md"])

    def test_type_changed_android_test_forces_full_suite(self):
        # A Git type change can replace the prior source with a symlink.
        # It is not a trusted normal test-source modification.
        with patch("ci_emulator_carry_forward.git", side_effect=[
                result(), result(stdout="app/src/androidTest/X.kt\0"),
                result(stdout="T\0app/src/androidTest/X.kt\0")]):
            eligible, paths, reason = classify("old", "new")
        self.assertFalse(eligible)
        self.assertEqual(paths, ["app/src/androidTest/X.kt"])
        self.assertIn("type changed Android test", reason)

    def test_name_only_query_rejects_empty_nul_record(self):
        # Dropping an empty record would make an invalid Git stream appear eligible.
        with patch("ci_emulator_carry_forward.git", side_effect=[
                result(), result(stdout="docs/x.md\\0\\0"),
                result(stdout="M\\0docs/x.md\\0")]):
            eligible, paths, reason = classify("old", "new")
        self.assertFalse(eligible)
        self.assertEqual(paths, [])
        self.assertIn("malformed changed paths", reason)

    def test_identical_heads_refuse_carry_without_changed_tests(self):
        # A no-op diff has no changed class to execute. The carrying workflow
        # must not turn a zero-selector retry into a green test run.
        with patch("ci_emulator_carry_forward.git", side_effect=[
                result(), result(stdout="")]):
            eligible, paths, reason = classify("same", "same")
        self.assertFalse(eligible)
        self.assertEqual(paths, [])
        self.assertIn("no changed paths", reason)

    def test_deleted_android_test_forces_full_suite(self):
        # A removed test identity cannot be inherited from prior JUnit XML.
        with patch("ci_emulator_carry_forward.git", side_effect=[
                result(), result(stdout="app/src/androidTest/RemovedTest.kt\0"),
                result(stdout="D\0app/src/androidTest/RemovedTest.kt\0")]):
            eligible, paths, reason = classify("old", "new")
        self.assertFalse(eligible)
        self.assertEqual(paths, ["app/src/androidTest/RemovedTest.kt"])
        self.assertIn("deleted Android test", reason)

    def test_status_rename_requires_full_suite(self):
        # --no-renames is mandatory: a changed test class name cannot
        # borrow the prior test identity as if nothing was removed.
        with patch("ci_emulator_carry_forward.git", side_effect=[
                result(), result(stdout="app/src/androidTest/New.kt\0"),
                result(stdout="R100\0app/src/androidTest/New.kt\0")]):
            eligible, _, reason = classify("old", "new")
        self.assertFalse(eligible)
        self.assertIn("rename or copy", reason)

    def test_deleted_android_test_directory_forces_full_suite(self):
        # Even if the path is eligible, deleted classes cannot be replayed.
        with patch("ci_emulator_carry_forward.git", side_effect=[
                result(), result(stdout="app/src/androidTest/Old.java\0"),
                result(stdout="D\0app/src/androidTest/Old.java\0")]):
            eligible, _, reason = classify("old", "new")
        self.assertFalse(eligible)
        self.assertIn("deleted Android test", reason)

    def test_status_query_rejects_embedded_empty_path_record(self):
        # A malformed NUL stream must not be normalized into valid pairs.
        with patch("ci_emulator_carry_forward.git", side_effect=[
                result(), result(stdout="docs/x.md\\0"),
                result(stdout="M\\0\\0docs/x.md\\0")]):
            eligible, _, reason = classify("old", "new")
        self.assertFalse(eligible)
        self.assertIn("malformed changed statuses", reason)

    def test_status_query_rejects_path_mismatch(self):
        # The second git query must describe exactly the first one's paths.
        with patch("ci_emulator_carry_forward.git", side_effect=[
                result(), result(stdout="docs/x.md\\0"),
                result(stdout="M\\0docs/y.md\\0")]):
            eligible, _, reason = classify("old", "new")
        self.assertFalse(eligible)
        self.assertIn("changed status paths mismatch", reason)

    def test_status_query_rejects_duplicate_name_only_paths(self):
        # A duplicate in the first git stream must not be hidden by set
        # comparison against the second stream.
        with patch("ci_emulator_carry_forward.git", side_effect=[
                result(), result(stdout="docs/x.md\\0docs/x.md\\0"),
                result(stdout="M\\0docs/x.md\\0M\\0docs/x.md\\0")]):
            eligible, _, reason = classify("old", "new")
        self.assertFalse(eligible)
        self.assertIn("duplicate changed paths", reason)

    def test_status_query_accepts_added_test(self):
        with patch("ci_emulator_carry_forward.git", side_effect=[
                result(), result(stdout="app/src/androidTest/New.kt\0"),
                result(stdout="A\0app/src/androidTest/New.kt\0")]):
            eligible, _, reason = classify("old", "new")
        self.assertTrue(eligible, reason)

    def test_unmerged_git_status_forces_full_suite(self):
        # An unresolved index entry is not a trusted add/modify/delete diff.
        with patch("ci_emulator_carry_forward.git", side_effect=[
                result(), result(stdout="docs/x.md\\0"),
                result(stdout="U\\0docs/x.md\\0")]):
            eligible, _, reason = classify("old", "new")
        self.assertFalse(eligible)
        self.assertIn("unknown changed status", reason)

    def test_status_query_rejects_malformed_pairs(self):
        with patch("ci_emulator_carry_forward.git", side_effect=[
                result(), result(stdout="docs/x.md\0"),
                result(stdout="D\0")]):
            eligible, _, reason = classify("old", "new")
        self.assertFalse(eligible)
        self.assertIn("malformed changed statuses", reason)

    def test_unknown_diff_status_forces_full_suite(self):
        with patch("ci_emulator_carry_forward.git", side_effect=[
                result(), result(stdout="docs/x.md\0"), result(stdout="Z\0docs/x.md\0")]):
            eligible, _, reason = classify("old", "new")
        self.assertFalse(eligible)
        self.assertIn("unknown changed status", reason)

    def test_status_query_failure_reports_original_diagnostic(self):
        with patch("ci_emulator_carry_forward.git", side_effect=[
                result(), result(stdout="docs/x.md\0"),
                result(code=128, stderr="fatal: missing tree old")]):
            eligible, _, reason = classify("old", "new")
        self.assertFalse(eligible)
        self.assertIn("fatal: missing tree old", reason)

    def test_deleted_documentation_remains_eligible(self):
        # A removed document cannot invalidate a carried test identity.
        with patch("ci_emulator_carry_forward.git", side_effect=[
                result(), result(stdout="docs/removed.md\0"), result(stdout="D\0docs/removed.md\0")]):
            eligible, _, reason = classify("old", "new")
        self.assertTrue(eligible, reason)

    def test_main_change_forces_full_suite(self):
        with patch("ci_emulator_carry_forward.git", side_effect=[
                result(), result(stdout="app/src/main/X.kt\0")]):
            eligible, _, reason = classify("old", "new")
        self.assertFalse(eligible)
        self.assertIn("app/src/main/X.kt", reason)

    def test_unproven_ancestor_forces_full_suite_with_diagnostic(self):
        with patch("ci_emulator_carry_forward.git",
                   return_value=result(128, stderr="fatal: bad object old")):
            eligible, _, reason = classify("old", "new")
        self.assertFalse(eligible)
        self.assertIn("fatal: bad object old", reason)

    def test_select_rejects_tracked_test_source_with_no_declared_class(self):
        # A changed .kt file without a recognizable class must not silently
        # produce an empty selector and inherit stale coverage.
        from ci_emulator_carry_forward import select_methods
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for index in range(4):
                shard = root / f"shard-{index}"
                shard.mkdir()
                (shard / "TEST-x.xml").write_text(
                    f'<testsuite><testcase classname="n.X{index}" name="passes"/></testsuite>')
            with patch("ci_emulator_carry_forward.git", side_effect=[
                    result(), result(stdout="app/src/androidTest/Changed.kt\\0"),
                    result(stdout="M\\0app/src/androidTest/Changed.kt\\0"),
                    result(stdout="app/src/androidTest/Changed.kt\\0"),
                    result(stdout="package nl.atlas.gallery\\nfun changed() {}\\n")]):
                with self.assertRaisesRegex(ValueError, "declares no class"):
                    select_methods("old", "new", root)

    def test_select_rejects_added_android_test_with_no_class(self):
        # Added instrumentation source also must resolve a runnable class.
        # Otherwise the prior JUnit inventory could be reused unchanged.
        from ci_emulator_carry_forward import select_methods
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for index in range(4):
                shard = root / f"shard-{index}"
                shard.mkdir()
                (shard / "TEST-x.xml").write_text(
                    f'<testsuite><testcase classname="n.X{index}" name="passes"/></testsuite>')
            with patch("ci_emulator_carry_forward.git", side_effect=[
                    result(), result(stdout="app/src/androidTest/New.kt\\0"),
                    result(stdout="A\\0app/src/androidTest/New.kt\\0"),
                    result(stdout="app/src/androidTest/New.kt\\0"),
                    result(stdout="package nl.atlas.gallery\\nfun helper() {}\\n")]):
                with self.assertRaisesRegex(ValueError, "declares no class"):
                    select_methods("old", "new", root)

    def test_select_rejects_changed_source_without_package(self):
        # A changed test with a class but no package cannot produce a
        # trustworthy fully qualified selector for its methods.
        from ci_emulator_carry_forward import select_methods
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for index in range(4):
                shard = root / f"shard-{index}"
                shard.mkdir()
                (shard / "TEST-x.xml").write_text(
                    f'<testsuite><testcase classname="n.X{index}" name="passes"/></testsuite>')
            with patch("ci_emulator_carry_forward.git", side_effect=[
                    result(), result(stdout="app/src/androidTest/Changed.kt\0"),
                    result(stdout="M\0app/src/androidTest/Changed.kt\0"),
                    result(stdout="app/src/androidTest/Changed.kt\0"),
                    result(stdout="class ChangedTest {}\n")]):
                with self.assertRaisesRegex(ValueError, "no unambiguous package"):
                    select_methods("old", "new", root)

    def test_select_rejects_nonexistent_prior_head_even_with_complete_shards(self):
        # The select command must never trust an unverified ancestor merely
        # because four parseable JUnit shard trees were downloaded.
        from ci_emulator_carry_forward import select_methods
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for index in range(4):
                shard = root / f"shard-{index}"
                shard.mkdir()
                (shard / "TEST-x.xml").write_text(
                    f'<testsuite><testcase classname="n.X{index}" name="passes"/></testsuite>')
            with patch("ci_emulator_carry_forward.git", return_value=result(128, stderr="fatal: bad object old")):
                with self.assertRaisesRegex(ValueError, "fatal: bad object old"):
                    select_methods("old", "new", root)

    def test_select_rejects_ineligible_main_code_even_with_complete_shards(self):
        # Four shard trees are not authorization to carry across production changes.
        from ci_emulator_carry_forward import select_methods
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for index in range(4):
                shard = root / f"shard-{index}"
                shard.mkdir()
                (shard / "TEST-x.xml").write_text(
                    f'<testsuite><testcase classname="n.X{index}" name="passes"/></testsuite>')
            with patch("ci_emulator_carry_forward.git", side_effect=[
                    result(), result(stdout="app/src/main/Changed.kt\0")]):
                with self.assertRaisesRegex(ValueError, "ineligible path: app/src/main/Changed.kt"):
                    select_methods("old", "new", root)

    def test_previous_failed_methods_are_selected(self):
        xml = ('<testsuite><testcase classname="n.X" name="passes"/>'
               '<testcase classname="n.X" name="fails"><failure>boom</failure>'
               '</testcase><testcase classname="n.Y" name="errors"><error/></testcase></testsuite>')
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for index in range(4):
                path = root / f"shard-{index}" / "TEST-x.xml"
                path.parent.mkdir()
                if index == 0:
                    path.write_text(xml)
                else:
                    path.write_text(f'<testsuite><testcase classname="n.Z{index}" name="passes"/></testsuite>')
            self.assertEqual(failed_methods(root), {"n.X#fails", "n.Y#errors"})

    def test_changed_source_recognizes_real_java_class_declaration(self):
        # Java instrumented test declarations must produce a runnable selector.
        source = "package nl.atlas.gallery;\npublic class RealJavaTest {}\n"
        self.assertEqual(classes_in_source(source, "RealJavaTest.java"),
                         {"nl.atlas.gallery.RealJavaTest"})

    def test_changed_android_test_classes_are_fully_qualified(self):
        text = "package nl.atlas.gallery\nclass NewTest\ninternal object Fixture\n"
        self.assertEqual(classes_in_source(text, "NewTest.kt"),
                         {"nl.atlas.gallery.NewTest", "nl.atlas.gallery.Fixture"})

    def test_changed_source_does_not_count_declaration_in_string_literal(self):
        # A quoted Kotlin sample is not a runnable class. Replaying only
        # its invented name would hide real coverage changes.
        source = ('package nl.atlas.gallery\\n'
                  'val sample = """\\n'
                  'class PhantomTest {}\\n'
                  '"""\\n')
        with self.assertRaisesRegex(ValueError, "declares no class"):
            classes_in_source(source, "StringOnly.kt")

    def test_changed_source_line_comment_ends_at_newline(self):
        # The masker must recognize real line endings, not literal backslash-n.
        source = "package nl.atlas.gallery\n// example\nclass RealTest {}\n"
        self.assertEqual(classes_in_source(source, "RealTest.kt"),
                         {"nl.atlas.gallery.RealTest"})

    def test_changed_source_escaped_quote_does_not_end_string(self):
        # The escaped quote is still in the string; a class-like line after
        # it must not be interpreted as executable Kotlin source.
        source = (
            'package nl.atlas.gallery\n'
            'val sample = "escaped \\"\nclass PhantomTest {}"\n'
        )
        with self.assertRaisesRegex(ValueError, "declares no class"):
            classes_in_source(source, "Quoted.kt")

    def test_changed_source_recognizes_line_and_block_comments(self):
        # The comment skipper must distinguish real declarations from commented
        # ones; a literal backslash in the regex would miss both forms.
        source = (
            "package nl.atlas.gallery\n"
            "// class PhantomLine\n"
            "/* class PhantomBlock */\n"
            "class RealTest {}\n"
        )
        self.assertEqual(classes_in_source(source, "RealTest.kt"),
                         {"nl.atlas.gallery.RealTest"})

    def test_changed_source_comment_only_fails_closed(self):
        source = (
            "package nl.atlas.gallery\n"
            "// class PhantomLine\n"
            "/* class PhantomBlock */\n"
        )
        with self.assertRaisesRegex(ValueError, "declares no class"):
            classes_in_source(source, "CommentOnly.kt")

    def test_ambiguous_changed_source_fails_closed(self):
        with self.assertRaisesRegex(ValueError, "package"):
            classes_in_source("class NewTest", "NewTest.kt")

    def test_changed_source_rejects_class_lookalike_inside_comment(self):
        # A comment can contain a plausible class declaration. Reusing an
        # empty selector would skip real new instrumentation test coverage.
        source = "package nl.atlas.gallery\\n// class PhantomTest\\n"
        with self.assertRaisesRegex(ValueError, "declares no class"):
            classes_in_source(source, "NewTest.kt")

    def test_baseline_accepts_complete_discovery_partition(self):
        # Positive proof: four complete shards reconcile with unfiltered
        # discovery using the same actual partition algorithm as the CI job.
        from ci_emulator_carry_forward import previous_baseline
        from ci_suite_partition import SHARD_COUNT, partition
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            results, evidence = root / "results", root / "evidence"
            identities = {(f"n.X{index}", "passes") for index in range(8)}
            bins = partition(identities, weights=(1, {}))
            records = []
            for cls, method in sorted(identities):
                for code in (1, 0):
                    records.extend((
                        f"INSTRUMENTATION_STATUS: class={cls}",
                        f"INSTRUMENTATION_STATUS: test={method}",
                        f"INSTRUMENTATION_STATUS: numtests={len(identities)}",
                        f"INSTRUMENTATION_STATUS_CODE: {code}",
                    ))
            raw = "\n".join(records + ["INSTRUMENTATION_CODE: -1", ""])
            for index in range(SHARD_COUNT):
                shard = f"shard-{index}"
                out = results / shard
                proof = evidence / shard
                out.mkdir(parents=True)
                proof.mkdir(parents=True)
                (proof / "suite-discovery.txt").write_text(raw)
                (proof / "suite-selector.txt").write_text(
                    ",".join(sorted(bins[index])) + "\n"
                )
                for cls in sorted(bins[index]):
                    (out / f"TEST-{cls}.xml").write_text(
                        f'<testsuite><testcase classname="{cls}" name="passes"/>'
                        "</testsuite>"
                    )
            self.assertEqual(previous_baseline(results, evidence), identities)

    def test_previous_baseline_rejects_incomplete_discovery(self):
        from ci_emulator_carry_forward import previous_baseline
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            results, evidence = root / "results", root / "evidence"
            for index in range(4):
                directory = results / f"shard-{index}"
                directory.mkdir(parents=True)
                (directory / "TEST-x.xml").write_text(
                    f'<testsuite><testcase classname="n.X{index}" name="passes"/></testsuite>')
            with self.assertRaises(FileNotFoundError):
                previous_baseline(results, evidence)

    def test_validate_previous_roots_rejects_empty_shard(self):
        from ci_emulator_carry_forward import validate_previous_result_roots
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for index in range(4):
                directory = root / f"shard-{index}"
                directory.mkdir()
                if index != 2:
                    (directory / "TEST-x.xml").write_text(
                        f'<testsuite><testcase classname="n.X{index}" name="passes"/></testsuite>')
            with self.assertRaisesRegex(ValueError, "missing previous shard JUnit XML: shard-2"):
                validate_previous_result_roots(root)

    def test_missing_results_root_reports_explicit_reason(self):
        from ci_emulator_carry_forward import validate_previous_result_roots
        with tempfile.TemporaryDirectory() as tmp:
            with self.assertRaisesRegex(ValueError, "prior results root is missing"):
                validate_previous_result_roots(Path(tmp) / "missing")

    def test_missing_evidence_root_reports_explicit_reason(self):
        from ci_emulator_carry_forward import previous_baseline
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            results = root / "results"
            for index in range(4):
                shard = results / f"shard-{index}"
                shard.mkdir(parents=True)
                (shard / "TEST-x.xml").write_text(
                    f'<testsuite><testcase classname="n.X{index}" name="passes"/></testsuite>')
            with self.assertRaisesRegex(ValueError, "previous evidence root is missing"):
                previous_baseline(results, root / "missing-evidence")

    def test_missing_discovery_reports_shard_and_original_path(self):
        from ci_emulator_carry_forward import previous_baseline
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            results, evidence = root / "results", root / "evidence"
            evidence.mkdir()
            for index in range(4):
                shard = results / f"shard-{index}"
                shard.mkdir(parents=True)
                (shard / "TEST-x.xml").write_text(
                    f'<testsuite><testcase classname="n.X{index}" name="passes"/></testsuite>')
            with self.assertRaisesRegex(ValueError, "shard-0: previous discovery/selector unreadable"):
                previous_baseline(results, evidence)

    def test_previous_baseline_rejects_test_failure_in_prior_xml(self):
        # A previous red run cannot be silently promoted to green by the
        # baseline verifier when the partial retry overlay is unavailable.
        from ci_emulator_carry_forward import previous_baseline
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            results, evidence = root / "results", root / "evidence"
            for index in range(4):
                shard = results / f"shard-{index}"
                shard.mkdir(parents=True)
                (shard / "TEST-x.xml").write_text(
                    f'<testsuite><testcase classname="n.X{index}" name="passes">'
                    + ("<failure>original failure</failure>" if index == 0 else "")
                    + "</testcase></testsuite>")
            evidence.mkdir()
            with self.assertRaisesRegex(ValueError, "previous failure"):
                previous_baseline(results, evidence)

    def test_status_query_rejects_duplicate_status_paths(self):
        # The second Git status stream must not contain duplicate paths,
        # even when its set equals the name-only inventory.
        with patch("ci_emulator_carry_forward.git", side_effect=[
                result(), result(stdout="docs/x.md\\0"),
                result(stdout="M\\0docs/x.md\\0M\\0docs/x.md\\0")]):
            eligible, _, reason = classify("old", "new")
        self.assertFalse(eligible)
        self.assertIn("duplicate changed status paths", reason)

    def test_select_rejects_duplicate_previous_test_identity(self):
        xml = '<testsuite><testcase classname="n.X" name="same"/><testcase classname="n.X" name="same"/></testsuite>'
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "shard-0" / "TEST-x.xml"
            path.parent.mkdir()
            path.write_text(xml)
            with self.assertRaisesRegex(ValueError, "duplicate"):
                failed_methods(Path(tmp))

    def test_select_rejects_previous_missing_shard(self):
        xml = '<testsuite><testcase classname="n.X" name="passes"/></testsuite>'
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "shard-0" / "TEST-x.xml"
            path.parent.mkdir()
            path.write_text(xml)
            with self.assertRaisesRegex(ValueError, "missing"):
                failed_methods(Path(tmp))


if __name__ == "__main__":
    unittest.main()
