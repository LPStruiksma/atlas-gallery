"""Host tests for scripts/ci_emulator_carry_plan.sh (U6b, #2166) with a fake `gh` on PATH."""
import json
import os
import shutil
import subprocess
import sys
import tempfile
import textwrap
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from test_ci_emulator_carry_forward import PKG, Repo, prior_artifacts, run, test_source  # noqa: E402

SCRIPT = Path(__file__).resolve().with_name("ci_emulator_carry_plan.sh")
REPO = "LPStruiksma/atlas-gallery"
BRANCH = "work"

FAKE_GH = textwrap.dedent("""\
    #!/usr/bin/env python3
    import json, os, sys, zipfile
    from pathlib import Path
    fake = Path(os.environ["FAKE_GH"])
    with open(fake / "calls.log", "a") as log:
        log.write(" ".join(sys.argv[1:]) + "\\n")
    args = sys.argv[1:]
    if args[0] == "api":
        endpoint = args[1]
        if "/actions/workflows/build-apk.yml/runs?" in endpoint:
            source = fake / ("list.json" if "branch=" in endpoint else "other.json")
        elif "/artifacts?" in endpoint:
            run = endpoint.split("/")[-2]
            shards = sorted((fake / "artifacts" / run).glob("*"))
            artifacts = []
            for index, shard in enumerate(shards):
                number = int(run) * 10 + index
                artifacts.append({"id": number, "name": shard.name,
                                  "created_at": "2027-01-01T23:43:20Z", "expired": False})
                with zipfile.ZipFile(fake / f"{number}.zip", "w") as archive:
                    for path in shard.rglob("*"):
                        if path.is_file():
                            archive.write(path, path.relative_to(shard))
            print(json.dumps({"total_count": len(artifacts), "artifacts": artifacts}))
            sys.exit(0)
        elif endpoint.endswith("/zip"):
            sys.stdout.buffer.write((fake / (endpoint.split("/")[-2] + ".zip")).read_bytes())
            sys.exit(0)
        else:
            source = fake / "runs" / (endpoint.rsplit("/", 1)[1] + ".json")
        if not source.exists():
            sys.stderr.write("gh: Not Found (HTTP 404)\\n")
            sys.exit(1)
        sys.stdout.write(source.read_text())
    else:
        sys.exit(f"fake gh: unexpected {args}")
""")


class CarryPlanTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        base = Path(self.tmp.name)
        self.repo = Repo(base / "repo")
        self.fake = base / "fake"
        (self.fake / "runs").mkdir(parents=True)
        (self.fake / "calls.log").write_text("")
        bin_dir = base / "bin"
        bin_dir.mkdir()
        (bin_dir / "gh").write_text(FAKE_GH)
        (bin_dir / "gh").chmod(0o755)
        self.env = {**os.environ, "PATH": f"{bin_dir}:{os.environ['PATH']}", "FAKE_GH": str(self.fake),
                    "GITHUB_REPOSITORY": REPO, "BRANCH": BRANCH, "API_LEVEL": "35",
                    "REQUESTED": "", "FULL_SUITE": "false"}
        self.runs = []
        (self.fake / "other.json").write_text(json.dumps({"workflow_runs": []}))

    def tearDown(self):
        self.tmp.cleanup()

    def add_run(self, run_id, head, artifacts=True, **overrides):
        data = {"id": run_id, "path": ".github/workflows/build-apk.yml", "head_sha": head,
                "head_branch": BRANCH, "status": "completed", "event": "pull_request",
                "repository": {"full_name": REPO}, "head_repository": {"full_name": REPO}, **overrides}
        (self.fake / "runs" / f"{run_id}.json").write_text(json.dumps(data))
        self.runs.insert(0, data)  # the API lists newest first
        (self.fake / "list.json").write_text(json.dumps({
            "workflow_runs": [r for r in self.runs if r["head_branch"] == BRANCH]}))
        (self.fake / "other.json").write_text(json.dumps({"workflow_runs": self.runs}))
        if artifacts:
            prior_artifacts(self.fake / "artifacts" / str(run_id))

    def change_a_test(self):
        self.repo.write("app/src/androidTest/java/nl/atlas/gallery/X3Test.kt",
                        test_source("X3Test", "// changed\n"))
        return self.repo.commit("test change")

    def plan(self, head, **env):
        output = Path(self.tmp.name) / "github_output"
        output.write_text("")
        result = subprocess.run(["bash", str(SCRIPT)], cwd=self.repo.root, text=True, capture_output=True,
                                env={**self.env, "HEAD_SHA": head, "GITHUB_OUTPUT": str(output), **env})
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        outputs = dict(line.split("=", 1) for line in output.read_text().splitlines())
        decision = (self.repo.root / "carry-plan/decision.txt").read_text()
        return outputs, decision

    def calls(self):
        return (self.fake / "calls.log").read_text()

    def test_picks_newest_full_run_by_itself(self):
        self.add_run(101, self.repo.prior)
        head = self.change_a_test()
        outputs, decision = self.plan(head)
        self.assertEqual(outputs, {"carry": "true", "prior_run": "101", "prior_head": self.repo.prior})
        self.assertIn("ATLAS_CARRY from run 101", decision)
        self.assertTrue((self.repo.root / "carry-plan/carry-plan.json").exists())

    def test_skips_runs_without_suite_artifacts_even_on_same_head(self):
        self.add_run(101, self.repo.prior)
        self.repo.write("docs/note.md", "x\n")
        docs = self.repo.commit("docs")
        self.add_run(102, docs, artifacts=False)  # docs-only head: no emulator shards
        head = self.change_a_test()
        self.add_run(103, head, artifacts=False)  # an earlier run of this same head
        outputs, decision = self.plan(head)
        self.assertEqual(outputs["prior_run"], "101")
        self.assertIn("actions/runs/103/artifacts?", self.calls())

    def test_same_head_retry_keeps_failed_class_in_plan(self):
        self.add_run(101, self.repo.prior, artifacts=False)
        prior_artifacts(self.fake / "artifacts/101", failing={(f"{PKG}.X1Test", "passes")})
        outputs, decision = self.plan(self.repo.prior)
        self.assertEqual(outputs.get("prior_run"), "101", decision)
        data = json.loads((self.repo.root / "carry-plan/carry-plan.json").read_text())
        self.assertEqual(data["prior_not_passed"], [f"{PKG}.X1Test#passes"])

    def test_prefers_same_branch_before_querying_other_branches(self):
        self.add_run(101, self.repo.prior)
        self.add_run(102, self.repo.prior, head_branch="other")
        outputs, _ = self.plan(self.repo.prior)
        self.assertEqual(outputs["prior_run"], "101")
        self.assertNotIn("runs?status", self.calls())

    def test_divergent_branch_fallback_after_incomplete_shard_and_fork(self):
        self.add_run(100, self.repo.prior, head_branch="older")
        run("git", "checkout", "-qb", "other", cwd=self.repo.root)
        for path in ("app/src/test/java/T.java", "test/check.mjs", "tests/check.py"):
            self.repo.write(path, "static")
        prior = self.repo.commit("host tests")
        run("git", "checkout", "-q", BRANCH, cwd=self.repo.root)
        self.add_run(101, prior, head_branch="other")
        self.add_run(102, prior, head_branch="fork", head_repository={"full_name": "fork/gallery"})
        self.runs.insert(0, self.runs[0])  # duplicate fork in the repository listing
        self.add_run(103, self.repo.prior)
        shutil.rmtree(self.fake / "artifacts/103/ATLAS-android-UI-evidence-shard-2")
        outputs, decision = self.plan(self.change_a_test())
        self.assertEqual(outputs["prior_run"], "101", decision)
        self.assertEqual(self.calls().count("actions/runs/103\n"), 1)
        self.assertEqual(self.calls().count("actions/runs/102"), 1)
        self.assertNotIn("actions/runs/102/artifacts?", self.calls())
        refusal = (self.repo.root / "carry-plan/run-103/refusal.txt").read_text()
        self.assertIn("previous shard 2 has no discovery", refusal)
        data = json.loads((self.repo.root / "carry-plan/carry-plan.json").read_text())
        self.assertEqual(data["changed_classes"], [f"{PKG}.X3Test"])

    def test_fetch_missing_commit_from_origin(self):
        origin = Path(self.tmp.name) / "origin"
        run("git", "clone", "-q", str(self.repo.root), str(origin), cwd=self.repo.root)
        run("git", "-c", "user.name=t", "-c", "user.email=t@example.invalid",
            "commit", "--allow-empty", "-qm", "same tree", cwd=origin)
        prior = run("git", "rev-parse", "HEAD", cwd=origin)
        run("git", "remote", "add", "origin", str(origin), cwd=self.repo.root)
        self.add_run(101, prior, head_branch="other")
        outputs, decision = self.plan(self.repo.prior)
        self.assertEqual(outputs.get("prior_head"), prior, decision)
        log = (self.repo.root / "carry-plan/run-101/git.log").read_text()
        self.assertIn(f"origin {prior} exited 0", log)

    def test_failed_fetch_keeps_diagnostics_and_continues(self):
        self.add_run(101, self.repo.prior, head_branch="other")
        self.add_run(102, "a" * 40)
        outputs, decision = self.plan(self.repo.prior)
        self.assertEqual(outputs.get("prior_run"), "101", decision)
        log = (self.repo.root / "carry-plan/run-102/git.log").read_text()
        self.assertIn("cat-file", log)
        self.assertIn("fetch", log)
        self.assertIn("fatal:", log)
        self.assertNotIn("actions/runs/102/artifacts?", self.calls())

    def test_comparison_failure_runs_full_suite(self):
        self.add_run(101, self.repo.prior)
        outputs, decision = self.plan("b" * 40)
        self.assertEqual(outputs, {"carry": "false"})
        self.assertIn("changed paths unavailable", decision)
        self.assertIn("fatal:", decision)
        self.assertNotIn("/artifacts", self.calls())

    def test_older_full_run_used_when_newest_was_a_carry_run(self):
        self.add_run(101, self.repo.prior)
        first = self.change_a_test()
        self.add_run(102, first)
        (self.fake / "artifacts/102/ATLAS-android-UI-evidence-shard-0/ui-evidence/carry-selector.txt").write_text(
            "main=\nisolated=\n")
        self.repo.write("app/src/androidTest/java/nl/atlas/gallery/X4Test.kt", test_source("X4Test", "// c\n"))
        head = self.repo.commit("second test change")
        outputs, _ = self.plan(head)
        self.assertEqual(outputs["prior_run"], "101")

    def test_app_change_refused_before_any_download(self):
        self.add_run(101, self.repo.prior)
        self.repo.write("app/src/main/java/nl/atlas/gallery/App.kt", f"package {PKG}\nclass App(val x: Int)\n")
        head = self.repo.commit("main change")
        outputs, decision = self.plan(head)
        self.assertEqual(outputs, {"carry": "false"})
        self.assertIn("ineligible paths: app/src/main/java/nl/atlas/gallery/App.kt", decision)
        self.assertNotIn("/artifacts", self.calls())

    def test_off_and_full_suite_label_never_call_github(self):
        self.add_run(101, self.repo.prior)
        head = self.change_a_test()
        outputs, decision = self.plan(head, REQUESTED="off")
        self.assertEqual(outputs, {"carry": "false"})
        self.assertIn("carry_from_run=off", decision)
        outputs, decision = self.plan(head, FULL_SUITE="true")
        self.assertEqual(outputs, {"carry": "false"})
        self.assertIn("emulator:full-suite", decision)
        self.assertEqual(self.calls(), "")

    def test_explicit_run_id_wins_and_is_checked(self):
        self.add_run(101, self.repo.prior)
        self.add_run(102, self.repo.prior, head_branch="other")
        head = self.change_a_test()
        outputs, decision = self.plan(head, REQUESTED="102")
        self.assertEqual(outputs["prior_run"], "102", decision)
        self.add_run(103, self.repo.prior, head_repository={"full_name": "fork/gallery"})
        outputs, decision = self.plan(head, REQUESTED="103")
        self.assertEqual(outputs, {"carry": "false"})
        self.assertIn("fork/gallery", decision)
        self.assertNotIn("actions/workflows", self.calls())
        outputs, _ = self.plan(head, REQUESTED="101")
        self.assertEqual(outputs["prior_run"], "101")

    def test_every_refusal_keeps_its_reason(self):
        self.add_run(101, self.repo.prior, artifacts=False)
        self.add_run(102, self.repo.prior, status="in_progress")
        head = self.change_a_test()
        outputs, decision = self.plan(head)
        self.assertEqual(outputs, {"carry": "false"})
        self.assertIn("run 102 is in_progress", decision)
        self.assertIn("shard artifacts of run 101 not downloadable: no valid artifacts found", decision)

    def test_api_level_mismatch_refused(self):
        self.add_run(101, self.repo.prior)
        head = self.change_a_test()
        outputs, decision = self.plan(head, API_LEVEL="34")
        self.assertEqual(outputs, {"carry": "false"})
        self.assertIn("run 101 shard 0 ran API 35, this run API 34", decision)

    def test_no_earlier_run_and_bad_input(self):
        head = self.change_a_test()
        (self.fake / "list.json").write_text(json.dumps({"workflow_runs": []}))
        outputs, decision = self.plan(head)
        self.assertEqual(outputs, {"carry": "false"})
        self.assertIn("no earlier completed run on branch work", decision)
        outputs, decision = self.plan(head, REQUESTED="12; rm -rf /")
        self.assertIn("not a run id or off", decision)


if __name__ == "__main__":
    unittest.main()
