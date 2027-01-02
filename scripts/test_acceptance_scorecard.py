import datetime as dt
import json
import tempfile
import unittest
from pathlib import Path

import acceptance_scorecard as card

TODAY = dt.date(2027, 1, 3)
LOG = """2027-01-02T14:16:11Z I/ATLAS_DIAG( 2910): {"step":1,"name":"Open it","pass":true,"reason":""}
2027-01-02T14:16:11Z I/ATLAS_DIAG( 2910): {"step":2,"name":"Close it","pass":false,"reason":"AssertionError: still open\\n at X"}
2027-01-02T14:16:11Z I/ATLAS_DIAG( 2910): journey: atlas-m1 passed 1/2
{"step":1,"name":"Start","pass":true,"reason":""}
journey: atlas-daily passed 1/1
journey: atlas-daily passed 1/1
"""
SPEED = """ATLAS speed test v5 (numbers only)
App: 0.70.0
feel_grid_fling · Smoothness: fling the Pictures grid: 576 frames · 0.3 % janky (2 over the 16.7 ms deadline) · p50 5.9 ms · p90 8.5 ms · p99 15.3 ms · startup
person_page_scroll · Smoothness: scroll the first person's page: skipped (no photo grid)
scene_search_first · Scene search: first query (text model loads): median 48.1 s · 1 round
scene_search · Scene search: next queries (text model loaded): median 666 ms (min 649 ms, max 778 ms)
Heap peak during this run: 84 % of maximum (429.1 MB of 512.0 MB) after library_read
Visual done: 50
Visual total: 200
{"step":1,"name":"Trash","pass":true,"reason":""}
journey: phone-m1 passed 1/1
"""


def usage(*days):
    return json.dumps({"schema_version": 1, "days": [
        {"day": d, "actions": {}, "performance": {"A1": {"p50_ms": v}} if v is not None else {}} for d, v in days]})


class Scorecard(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.put("2027-01-01/usage-010000.json", usage(("2026-12-31", 900), ("2027-01-01", 100)))
        self.put("2027-01-02/usage-010000.json", usage(("2027-01-01", 400), ("2027-01-02", None)))
        self.put("2027-01-02/speed-test-010000.txt", SPEED)
        self.put("2027-01-02/diagnostics-010000.txt",
                 "Last crash recorded: yes\nCrash time: 2026-12-30T03:46:33.303Z\n")
        self.phone = card.Phone(self.root)

    def put(self, name, text):
        file = self.root / name
        file.parent.mkdir(exist_ok=True)
        file.write_text(text)

    def one(self, measure, api=None):
        result, = card.evaluate([{"id": "x", "goal": 1, "text": "t", "measure": measure}], api, self.phone, TODAY)[0]
        return result["status"], result["value"]

    def test_journeys_keep_the_failed_step_and_its_reason(self):
        found = card.parse_journeys(LOG)
        self.assertEqual(found["atlas-m1"], {"passed": 1, "total": 2,
                                             "failed": [(2, "Close it", "AssertionError: still open")]})
        # The line printed a second time has no steps before it and changes nothing.
        self.assertEqual(found["atlas-daily"], {"passed": 1, "total": 1, "failed": []})

    def test_only_a_whole_journey_passes(self):
        def result(passed, total, pr):
            return {"passed": passed, "total": total, "failed": [], "pr": pr, "at": "d", "url": "u"}
        verdict = lambda *r: card.journey_verdict({"j": list(r)}, "j")
        self.assertEqual(verdict(result(7, 7, 2), result(6, 7, 1))[:2], ("PASS", "7/7 (before: 6/7)"))
        self.assertEqual(verdict(result(6, 7, 1))[0], "FAIL")
        self.assertEqual(verdict(result(0, 0, 1))[0], "FAIL")
        with self.assertRaises(card.Missing):
            card.journey_verdict({}, "j")

    def test_reads_the_last_full_run_before_a_merge(self):
        def pull(n, merged):
            return {"number": n, "merged_at": merged, "merge_commit_sha": "m", "head": {"sha": f"s{n}", "ref": "b"}}

        def api(path):
            if "/pulls?" in path:
                return [pull(1, "2027-01-01"), pull(2, None), pull(3, "2027-01-03"), pull(4, "2027-01-02")]
            if "/workflows/" in path:
                return {"workflow_runs": [{"id": int(path.split("head_sha=s")[1][0])}]}
            # The newest merge had its emulator skipped.
            done = "skipped" if "/runs/3/" in path else "failure"
            return {"jobs": [{"id": 9, "name": "emulator-ui shard 0", "conclusion": done, "html_url": "u"}]}
        self.assertEqual([r["pr"] for r in card.merged_runs(api, 5)], [4, 1])

    def test_says_whether_the_head_read_equals_main(self):
        trees = {"s1": "t", "m1": "t", "s2": "other"}

        def api(path):
            if "/compare/" in path:
                return {"ahead_by": 2, "files": [{"filename": "app/src/main/A.kt"}, {"filename": "docs/b.md"}]}
            return {"tree": [{"path": "app/src/main/A.kt", "type": "blob", "sha": trees[path.split("/")[-1][:2]]},
                             {"path": "docs/b.md", "type": "blob", "sha": path}]}
        run = {"pr": 7, "sha": "s1", "merge_sha": "m1"}
        self.assertIn(", the same app files as main right after its merge; since then 2 commits on main, 1 app files",
                      card.head_note(api, run))
        self.assertIn("1 app files different from main", card.head_note(api, dict(run, sha="s2")))

    def test_a_refused_read_is_not_measured_and_keeps_its_reason(self):
        def api(path):
            raise card.Missing("gh api x: exit 1: HTTP 403 rate limit")
        self.assertEqual(self.one({"kind": "journey", "id": "atlas-m1"}, api),
                         ("NOT MEASURED", "gh api x: exit 1: HTTP 403 rate limit"))

    def test_phone_numbers(self):
        # The newest day that has the timing, from the newest upload of that day.
        self.assertEqual(self.one({"kind": "usage", "action": "A1", "field": "p50_ms", "max": 500}),
                         ("PASS", "400 ms, should be at most 500"))
        self.assertEqual(self.one({"kind": "usage", "action": "A3", "field": "p50_ms", "max": 1})[0], "NOT MEASURED")
        speed = lambda step, field, **m: self.one(dict(m, kind="speed", step=step, field=field))
        self.assertEqual(speed("feel_grid_fling", "janky_percent", below=0.3)[0], "FAIL")
        self.assertEqual(speed("feel_grid_fling", "p99_ms", max=33)[0], "PASS")
        self.assertEqual(speed("scene_search", "median_ms", max=1000), ("PASS", "666 ms, should be at most 1000"))
        self.assertEqual(speed("scene_search_first", "median_ms", max=1000)[0], "FAIL")
        self.assertEqual(speed("Heap peak during this run", "heap_percent", below=60)[0], "FAIL")
        self.assertIn("skipped: no photo grid", speed("person_page_scroll", "janky_percent", max=5)[1])
        self.assertEqual(speed("gone", "median_ms", max=5)[0], "NOT MEASURED")
        self.assertEqual(self.one({"kind": "coverage", "min": 99}), ("FAIL", "25 %, should be at least 99"))
        self.assertEqual(self.one({"kind": "phone-journey", "id": "phone-m1"}), ("PASS", "1/1"))
        self.assertEqual(self.one({"kind": "phone-journey", "id": "phone-m2"})[0], "NOT MEASURED")

    def test_crash_free_days(self):
        self.assertEqual(self.one({"kind": "crash-free", "days": 7})[0], "FAIL")
        self.assertEqual(self.one({"kind": "crash-free", "days": 4})[0], "PASS")
        # A phone that stopped sending proves nothing.
        self.assertEqual(self.one({"kind": "crash-free", "days": 0})[0], "NOT MEASURED")

    def test_without_the_uploads_the_phone_is_not_measured(self):
        self.phone = card.Phone(None)
        self.assertEqual(self.one({"kind": "coverage", "min": 99})[0], "NOT MEASURED")

    def test_old_records_expire(self):
        record = {"kind": "record", "value": 0.37, "max": 0.37, "on": "2026-12-01", "source": "s", "days": 40}
        self.assertEqual(self.one(record)[0], "PASS")
        self.assertEqual(self.one(dict(record, days=30))[0], "NOT MEASURED")

    def test_tables(self):
        text = "| A | Status |\n|---|---|\n| 1 | **present** |\n| 2 | **partial** |\n| 3 | unverified |\n\n| 4 | present |"
        self.assertEqual(card.table_rows(text, "Status", "present"), (1, 1, 3))
        self.assertEqual(card.table_rows("| T | S |\n|---|---|\n| 2 | — |\n| 2 | ? |", "T,S", "2"), (1, 1, 2))

    def test_every_criterion_in_the_list_can_be_evaluated(self):
        criteria = json.loads((card.ROOT / "docs/acceptance/criteria.json").read_text())
        self.assertEqual(len({c["id"] for c in criteria}), len(criteria))

        def api(path):
            raise card.Missing("offline")
        results, _, _ = card.evaluate(criteria, api, self.phone, TODAY)
        self.assertEqual(len(results), len(criteria))
        self.assertTrue(all(r["value"] for r in results))
        text = card.markdown(results, [], "", TODAY)
        self.assertTrue(all(c["text"] in text for c in criteria))


if __name__ == "__main__":
    unittest.main()
