"""Host tests for ci_emulator_main_merge.py (U6c, #2271): real Git repositories, a fake `gh` on PATH."""
import json
import os
import subprocess
import sys
import tempfile
import textwrap
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().with_name("ci_emulator_main_merge.py")
REPO = "LPStruiksma/atlas-gallery"
MAIN_ACTIVITY = "app/src/main/java/nl/atlas/gallery/MainActivity.kt"
FAKE_GH = textwrap.dedent("""\
    #!/usr/bin/env python3
    import json, os, sys
    from pathlib import Path
    answers = json.loads((Path(os.environ["FAKE_GH"]) / "answers.json").read_text())
    endpoint = sys.argv[2]
    if "page=" in endpoint and not endpoint.endswith("page=1"):
        endpoint = endpoint.rsplit("page=", 1)[0] + "page=1"
        answer = {"check_runs": []} if "check-runs" in endpoint else []
    else:
        answer = answers.get(endpoint)
    if answer is None:
        sys.stderr.write(f"gh: Not Found (HTTP 404) {endpoint}\\n")
        sys.exit(1)
    print(json.dumps(answer))
""")
CONFIG = {"authority": {"protection": {
    "unconditionalHumanOnlyPaths": [".autodev/**", "AGENTS.md"],
    "semanticAuthoritySensitivePaths": ["app/build.gradle.kts", ".github/workflows/**"]}}}


def lines(*changed):
    body = [f"line {n}" for n in range(40)]
    for index, text in changed:
        body[index] = text
    return "\n".join(body) + "\n"


class MainMergeTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        base = Path(self.tmp.name)
        self.root = base / "repo"
        self.root.mkdir()
        self.fake = base / "fake"
        self.fake.mkdir()
        gh = base / "bin" / "gh"
        gh.parent.mkdir()
        gh.write_text(FAKE_GH)
        gh.chmod(0o755)
        self.env = {**os.environ, "PATH": f"{gh.parent}:{os.environ['PATH']}", "FAKE_GH": str(self.fake)}
        self.git("init", "-q", "-b", "main")
        self.git("config", "user.email", "t@example.invalid")
        self.git("config", "user.name", "t")
        self.commit({MAIN_ACTIVITY: lines(), ".autodev/project.json": json.dumps(CONFIG),
                     "app/build.gradle.kts": "plugins {}\n"}, "base")
        self.git("switch", "-q", "-c", "work")
        self.reviewed = self.commit({MAIN_ACTIVITY: lines((2, "mine")), "app/src/main/New.kt": "class New\n"}, "own change")
        self.answers = {}
        self.green(self.reviewed)
        self.receipt("CLEAN", self.reviewed)
        self.answer("pulls/7", {"body": "Refs #1"})

    # helpers

    def git(self, *args):
        return subprocess.run(["git", *args], cwd=self.root, check=True, text=True, capture_output=True).stdout.strip()

    def commit(self, files, message):
        for path, text in files.items():
            target = self.root / path
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(text) if isinstance(text, bytes) else target.write_text(text)
        self.git("add", "-A")
        self.git("commit", "-q", "-m", message)
        return self.git("rev-parse", "HEAD")

    def on_main(self, files, message="main moved"):
        self.git("switch", "-q", "main")
        sha = self.commit(files, message)
        self.git("switch", "-q", "work")
        return sha

    def merge_main(self):
        self.git("merge", "-q", "--no-edit", "main")
        return self.git("rev-parse", "HEAD")

    def answer(self, endpoint, value):
        self.answers[f"repos/{REPO}/{endpoint}"] = value

    def green(self, sha, **changed):
        runs = [{"id": n, "name": name, "conclusion": changed.get(name.replace("-", "_"), "success"),
                 "status": "completed", "app": {"slug": "github-actions"}, "html_url": f"https://example.invalid/{n}"}
                for n, name in enumerate(["build", "static", "emulator-upgrade", "emulator-ui shard 0", "emulator-ui"], 1)]
        runs = [run for run in runs if run["conclusion"] is not None]
        self.answer(f"commits/{sha}/check-runs?filter=latest&per_page=100&page=1", {"check_runs": runs})

    def receipt(self, verdict, sha, association="OWNER", extra=()):
        body = (f"Actor: claude/review · Session: s · Verified: head {sha} · Type: review-receipt\n\n"
                f"**Verdict:** {verdict} at head {sha}\n\nFindings: none\n")
        comments = [{"body": body, "author_association": association, "html_url": "https://example.invalid/receipt"}, *extra]
        self.answer("issues/7/comments?per_page=100&page=1", comments)

    def ask(self, head):
        (self.fake / "answers.json").write_text(json.dumps(self.answers))
        run = subprocess.run([sys.executable, str(SCRIPT), "--repo", REPO, "--pr", "7", "--head", head, "--main", "main"],
                             cwd=self.root, env=self.env, text=True, capture_output=True)
        self.assertEqual(run.returncode, 0, run.stderr)
        return run

    def assertSkips(self, head):
        run = self.ask(head)
        self.assertEqual(run.stdout, f"main_merge=true\nreviewed_head={self.reviewed}\n", run.stderr)

    def assertRuns(self, head, why):
        run = self.ask(head)
        self.assertEqual(run.stdout, "main_merge=false\n")
        self.assertIn("ATLAS_MAIN_MERGE the suite runs", run.stderr)
        self.assertIn(why, run.stderr)

    # the case it is for

    def test_clean_merge_of_main_into_a_green_reviewed_head_skips(self):
        self.on_main({MAIN_ACTIVITY: lines((30, "theirs"))})
        self.assertSkips(self.merge_main())

    def test_stacked_parent_just_merged_leaves_the_same_tree(self):
        # The parent's change is in this branch already and lands on main as a squash.
        self.on_main({MAIN_ACTIVITY: lines((2, "mine"))})
        self.assertSkips(self.merge_main())

    def test_stacked_parent_merged_and_main_moved_on_compares_with_the_parents_head(self):
        self.git("switch", "-q", "-c", "parent", "main")
        parent = self.commit({"app/src/main/Parent.kt": "class Parent\n"}, "parent")
        self.git("switch", "-q", "work")
        self.git("merge", "-q", "--no-edit", "parent")
        self.reviewed = self.commit({"app/src/main/Child.kt": "class Child\n"}, "child")
        self.green(self.reviewed)
        self.receipt("CLEAN", self.reviewed)
        squash = self.on_main({"app/src/main/Parent.kt": "class Parent\n"}, "parent (#6)")
        self.on_main({MAIN_ACTIVITY: lines((30, "theirs"))})
        head = self.merge_main()
        self.assertRuns(head, "own changes differ from the reviewed head at: app/src/main/Parent.kt")
        self.answer("pulls/7", {"body": "Refs #1\n\nStacked on: #6"})
        self.answer("pulls/6", {"merged_at": "2026-12-23T00:00:00Z", "head": {"sha": parent}})
        self.assertSkips(head)
        for sha in (squash, "a" * 40, parent[:8]):
            with self.subTest(merge_commit_sha=sha):
                self.answers[f"repos/{REPO}/pulls/6"]["merge_commit_sha"] = sha
                self.assertSkips(head)

    def merge_main_again_after_review_of_stacked_child(self):
        parent = self.reviewed
        self.commit({"app/src/main/Child.kt": "class Child\n"}, "child")
        self.on_main({"other.txt": "another PR\n"})
        self.git("switch", "-q", "main")
        self.git("merge", "-q", "--squash", parent)
        squash = self.commit({}, "parent (#6)")
        self.git("switch", "-q", "work")
        self.answer("pulls/7", {"body": "Stacked on: #6"})
        self.answer("pulls/6", {"merged_at": "2026-12-23T00:00:00Z", "head": {"sha": parent},
                                "merge_commit_sha": squash})
        self.reviewed = self.merge_main()
        self.green(self.reviewed)
        self.receipt("CLEAN", self.reviewed)
        self.on_main({"later.txt": "main moved again\n"})
        return self.merge_main()

    def test_reviewed_child_already_contains_parent_squash_skips(self):
        self.assertSkips(self.merge_main_again_after_review_of_stacked_child())

    def test_hand_edit_after_reviewed_child_contains_parent_squash_runs(self):
        self.merge_main_again_after_review_of_stacked_child()
        (self.root / "app/src/main/Child.kt").write_text("class Edited\n")
        self.git("commit", "-q", "-a", "--amend", "--no-edit")
        self.assertRuns(self.git("rev-parse", "HEAD"), "more than the clean merge")

    # one test per rule

    def test_an_ordinary_commit_runs(self):
        self.assertRuns(self.reviewed, "is not a merge of main")

    def test_a_merge_of_another_branch_runs(self):
        self.git("switch", "-q", "-c", "other", "main")
        self.commit({"app/src/main/Other.kt": "class Other\n"}, "other")
        self.git("switch", "-q", "work")
        self.git("merge", "-q", "--no-edit", "other")
        self.assertRuns(self.git("rev-parse", "HEAD"), "does not merge a commit of main")

    def test_a_conflict_resolved_by_hand_runs(self):
        self.on_main({MAIN_ACTIVITY: lines((2, "theirs"))})
        subprocess.run(["git", "merge", "-q", "main"], cwd=self.root, capture_output=True)
        self.assertRuns(self.commit({MAIN_ACTIVITY: lines((2, "both"))}, "merge"), "resolved by hand")

    def test_an_edit_hidden_in_the_merge_runs(self):
        self.on_main({MAIN_ACTIVITY: lines((30, "theirs"))})
        self.merge_main()
        (self.root / MAIN_ACTIVITY).write_text(lines((2, "mine"), (30, "theirs"), (20, "extra")))
        self.git("commit", "-q", "-a", "--amend", "--no-edit")
        self.assertRuns(self.git("rev-parse", "HEAD"), "more than the clean merge")

    def test_an_own_change_that_main_already_has_runs(self):
        self.on_main({MAIN_ACTIVITY: lines((2, "mine"), (30, "theirs"))})
        self.assertRuns(self.merge_main(), "own changes differ from the reviewed head at: " + MAIN_ACTIVITY)

    def test_a_changed_emulator_script_on_main_skips_like_changed_app_code(self):
        self.on_main({"scripts/ci_ui_evidence.sh": "one more recording to copy\n", "scripts/ci_suite_weights.json": "{}\n"})
        self.assertSkips(self.merge_main())

    def test_a_changed_workflow_or_build_on_main_runs(self):
        for path in (".github/workflows/build-apk.yml", "app/build.gradle.kts",
                     "gradle/libs.versions.toml", ".autodev/x.json", "AGENTS.md"):
            with self.subTest(path=path):
                self.git("switch", "-q", "work")
                self.git("reset", "-q", "--hard", self.reviewed)
                self.on_main({path: f"changed for {path}\n"})
                self.assertRuns(self.merge_main(), path)
                self.git("switch", "-q", "main")
                self.git("reset", "-q", "--hard", "HEAD~1")

    def test_a_red_missing_or_skipped_check_below_runs(self):
        self.on_main({MAIN_ACTIVITY: lines((30, "theirs"))})
        head = self.merge_main()
        for name, conclusion, why in (("emulator_ui", "failure", "emulator-ui on the earlier head"),
                                      ("emulator_ui", "skipped", "is skipped"),
                                      ("emulator_ui", None, "emulator-ui never ran"),
                                      ("emulator_upgrade", "cancelled", "is cancelled"),
                                      ("build", "failure", "check build")):
            with self.subTest(name=name, conclusion=conclusion):
                self.green(self.reviewed, **{name: conclusion})
                self.assertRuns(head, why)

    def test_a_rerun_that_went_red_counts_not_the_first_green(self):
        self.on_main({MAIN_ACTIVITY: lines((30, "theirs"))})
        head = self.merge_main()
        runs = self.answers[f"repos/{REPO}/commits/{self.reviewed}/check-runs?filter=latest&per_page=100&page=1"]["check_runs"]
        runs.insert(0, {**runs[-1], "id": 99, "conclusion": "failure"})
        self.assertRuns(head, "is failure")

    def test_without_a_clean_receipt_for_that_head_it_runs(self):
        self.on_main({MAIN_ACTIVITY: lines((30, "theirs"))})
        head = self.merge_main()
        self.receipt("BLOCKING", self.reviewed)
        self.assertRuns(head, "says BLOCKING")
        self.receipt("CLEAN", "a" * 40)
        self.assertRuns(head, "no Review receipt names")
        self.receipt("CLEAN", self.reviewed, association="NONE")
        self.assertRuns(head, "no Review receipt names")
        later = {"body": f"Actor: claude/review · Type: review-receipt\n**Verdict:** BLOCKING at head {self.reviewed}\n",
                 "author_association": "OWNER", "html_url": "https://example.invalid/later"}
        self.receipt("CLEAN", self.reviewed, extra=[later])
        self.assertRuns(head, "says BLOCKING: https://example.invalid/later")

    def test_an_unreadable_answer_runs_and_keeps_the_error(self):
        self.on_main({MAIN_ACTIVITY: lines((30, "theirs"))})
        head = self.merge_main()
        del self.answers[f"repos/{REPO}/issues/7/comments?per_page=100&page=1"]
        self.assertRuns(head, "HTTP 404")

    def test_an_error_in_the_check_itself_runs_and_keeps_the_trace(self):
        self.on_main({MAIN_ACTIVITY: lines((30, "theirs"))})
        head = self.merge_main()
        self.answer("issues/7/comments?per_page=100&page=1", [None])
        self.assertRuns(head, "Traceback")

    def test_a_changed_binary_or_non_utf8_file_is_compared(self):
        self.reviewed = self.commit({"app/src/main/res/raw/a.bin": b"\x00\x01\xff", "docs/latin.txt": b"caf\xe9\n"}, "binary")
        self.green(self.reviewed)
        self.receipt("CLEAN", self.reviewed)
        self.on_main({MAIN_ACTIVITY: lines((30, "theirs"))})
        self.assertSkips(self.merge_main())


if __name__ == "__main__":
    unittest.main()
