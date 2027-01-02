"""Synthetic runner status/XML fixtures for #989."""
import tempfile
import unittest
from pathlib import Path
import xml.etree.ElementTree as ET

from ci_suite_partition import ISOLATED_1040, ISOLATED_START_MS, MEMORY_HEAVY, PREFIX, SHARD_COUNT, inventory, load_weights, measure, partition, verify


def raw(items):
    lines = []
    for cls, method in items:
        for code in (1, 0):
            lines.extend([f"INSTRUMENTATION_STATUS: class={cls}",
                          f"INSTRUMENTATION_STATUS: test={method}",
                          f"INSTRUMENTATION_STATUS: numtests={len(items)}",
                          f"INSTRUMENTATION_STATUS_CODE: {code}"])
    return "\n".join(lines + ["INSTRUMENTATION_CODE: -1"])


ITEMS = [("nl.test.A", "test[0]"), ("nl.test.A", "test[1]"),
         ("nl.test.B", "test"), ("nl.test.C", "test"), ("nl.test.D", "test"),
         ("nl.test.E", "test")]


class SuitePartitionTest(unittest.TestCase):
    def test_inventory_and_deterministic_partition(self):
        found = inventory(raw(ITEMS))
        self.assertEqual(found, set(ITEMS))
        bins = partition(found)
        self.assertEqual(bins, partition(inventory(raw(list(reversed(ITEMS))))))
        self.assertEqual(set.union(*bins), {cls for cls, _ in ITEMS})
        self.assertEqual(sum(map(len, bins)), 5)
        self.assertEqual(len(bins), SHARD_COUNT)
        self.assertTrue(all(bins))

    def test_measured_time_outweighs_method_count(self):
        many = {(f"nl.test.Many", f"m{i}") for i in range(30)}
        slow = {("nl.test.Slow", "one")}
        rest = {(f"nl.test.R{i}", "t") for i in range(SHARD_COUNT * 2)}
        # Slow is one 20-minute method; Many is 30 one-second methods.
        weights = (1000, {"nl.test.Slow": 1_200_000, "nl.test.Many": 30_000})
        bins = partition(many | slow | rest, weights)
        alone = next(b for b in bins if "nl.test.Slow" in b)
        self.assertEqual(alone, {"nl.test.Slow"})
        # Unmeasured classes fall back to method count x default; still deterministic.
        self.assertEqual(bins, partition(set(reversed(sorted(many | slow | rest))), weights))

    def test_memory_heavy_classes_spread_across_shards(self):
        heavy = sorted(MEMORY_HEAVY)
        tests = {(cls, "test") for cls in heavy} | {(f"nl.test.R{i}", "test") for i in range(40)}
        # Make the heavy classes cheap so pure time balancing would stack them.
        weights = (1000, {**{cls: 1 for cls in heavy}, **{f"nl.test.R{i}": 50000 for i in range(40)}})
        bins = partition(tests, weights)
        counts = sorted(len(b & MEMORY_HEAVY) for b in bins)
        self.assertEqual(counts, [len(heavy) // SHARD_COUNT] * SHARD_COUNT
                         if len(heavy) % SHARD_COUNT == 0 else counts)
        self.assertLessEqual(max(counts) - min(counts), 1)
        self.assertEqual(bins, partition(set(reversed(sorted(tests))), weights))

    def test_committed_weights_and_measure(self):
        per_method, classes = load_weights()
        self.assertGreater(per_method, 0)
        self.assertTrue(classes)
        with tempfile.TemporaryDirectory() as tmp:
            suite = ET.Element("testsuite")
            ET.SubElement(suite, "testcase", classname="nl.test.A", name="a", time="1.5")
            ET.SubElement(suite, "testcase", classname="nl.test.A", name="b", time="0.5")
            ET.SubElement(suite, "testcase", classname="nl.test.B", name="c", time="4")
            ET.ElementTree(suite).write(Path(tmp) / "TEST-x.xml")
            self.assertEqual(measure([Path(tmp)]),
                             {"default_method_ms": 2000,
                              "class_ms": {"nl.test.A": 2000, "nl.test.B": 4000}})
            with self.assertRaises(ValueError):
                measure([Path(tmp) / "none"])

    def test_discovery_errors(self):
        valid = raw(ITEMS)
        for malformed in ("", valid.replace("CODE: -1", "CODE: 0"),
                          valid.replace("numtests=6", "numtests=7"),
                          valid.replace("STATUS_CODE: 0", "STATUS_CODE: -2"),
                          raw(ITEMS + [ITEMS[0]]),
                          valid.replace("test=test[0]", "test=", 1)):
            with self.subTest(malformed=malformed[:80]), self.assertRaises(ValueError):
                inventory(malformed)
        with self.assertRaises(ValueError):
            partition({("nl.test.A", "one")})

    def test_ignored_status(self):
        self.assertEqual(inventory(raw(ITEMS).replace("STATUS_CODE: 0", "STATUS_CODE: -3")),
                         set(ITEMS))

    def make_shards(self, root):
        for index, classes in enumerate(partition(set(ITEMS))):
            shard = root / f"{PREFIX}{index}"
            evidence = shard / "ui-evidence"
            evidence.mkdir(parents=True)
            (evidence / "suite-discovery.txt").write_text(raw(ITEMS))
            (evidence / "suite-selector.txt").write_text(",".join(sorted(classes)) + "\n")
            results = shard / "app/build/outputs/androidTest-results"
            results.mkdir(parents=True)
            suite = ET.Element("testsuite")
            for cls, method in ITEMS:
                if cls in classes:
                    ET.SubElement(suite, "testcase", classname=cls, name=method)
            ET.ElementTree(suite).write(results / "TEST-fixture.xml")

    def test_isolated_1040_classes_run_on_last_shard_only(self):
        iso = sorted(ISOLATED_1040)
        items = ITEMS + [(cls, "heavy") for cls in iso]
        bins = partition(set(items))
        self.assertFalse(set().union(*bins) & ISOLATED_1040)
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for index, classes in enumerate(bins):
                shard = root / f"{PREFIX}{index}"
                evidence = shard / "ui-evidence"
                evidence.mkdir(parents=True)
                (evidence / "suite-discovery.txt").write_text(raw(items))
                (evidence / "suite-selector.txt").write_text(",".join(sorted(classes)) + "\n")
                results = shard / "app/build/outputs/androidTest-results"
                (results / "connected").mkdir(parents=True)
                suite = ET.Element("testsuite")
                for cls, method in ITEMS:
                    if cls in classes:
                        ET.SubElement(suite, "testcase", classname=cls, name=method)
                ET.ElementTree(suite).write(results / "connected/TEST-main.xml")
            last = root / f"{PREFIX}{SHARD_COUNT - 1}/app/build/outputs/androidTest-results"
            isolated = last / "connected-isolated-1040"
            isolated.mkdir()
            suite = ET.Element("testsuite")
            for cls in iso:
                ET.SubElement(suite, "testcase", classname=cls, name="heavy")
            ET.ElementTree(suite).write(isolated / "TEST-isolated.xml")
            verify(root)
            (isolated / "TEST-isolated.xml").unlink()
            with self.assertRaises(ValueError):
                verify(root)

    def test_last_shard_gets_less_because_it_also_runs_the_isolated_classes(self):
        # #986: until 2027-01-01 the last shard got as much as the others and then ran these on top.
        rest = {(f"nl.test.R{i}", "t") for i in range(SHARD_COUNT * 6)}
        iso = {(cls, "heavy") for cls in ISOLATED_1040}
        weights = (1000, {**{cls: 30_000 for cls, _ in rest}, **{cls: 20_000 for cls in ISOLATED_1040}})
        self.assertEqual([len(b) for b in partition(rest, weights)], [6] * SHARD_COUNT)
        counts = [len(b) for b in partition(rest | iso, weights)]
        self.assertLess(counts[-1], min(counts[:-1]))
        own = ISOLATED_START_MS + 20_000 * len(ISOLATED_1040)
        loads = [n * 30_000 for n in counts]
        loads[-1] += own
        self.assertLessEqual(max(loads) - min(loads), 30_000)

    def test_isolated_1040_matches_emulator_script(self):
        script = (Path(__file__).parent / "ci_android_upgrade_emulator.sh").read_text()
        line = next(l for l in script.splitlines() if l.startswith("isolated_1040_classes="))
        self.assertEqual(set(line.split("=", 1)[1].strip('"').split(",")), set(ISOLATED_1040))

    def test_join_success_and_fail_closed(self):
        for mutation in ("none", "missing", "duplicate", "selector", "discovery", "wrong", "failure", "empty"):
            with self.subTest(mutation=mutation), tempfile.TemporaryDirectory() as tmp:
                root = Path(tmp)
                self.make_shards(root)
                shard = root / f"{PREFIX}0"
                xml = next(shard.rglob("*.xml"))
                evidence = shard / "ui-evidence"
                if mutation == "missing":
                    xml.unlink()
                elif mutation == "selector":
                    (evidence / "suite-selector.txt").write_text("nl.test.Z")
                elif mutation == "discovery":
                    (evidence / "suite-discovery.txt").write_text(raw(ITEMS + [("nl.test.Z", "test")]))
                elif mutation in ("duplicate", "wrong", "failure", "empty"):
                    doc = ET.parse(xml)
                    suite = doc.getroot()
                    case = suite.find("testcase")
                    if mutation == "duplicate":
                        ET.SubElement(suite, "testcase", **case.attrib)
                    elif mutation == "wrong":
                        case.set("classname", "nl.test.Z")
                    elif mutation == "failure":
                        ET.SubElement(case, "failure")
                    else:
                        suite.clear()
                    doc.write(xml)
                if mutation == "none":
                    verify(root)
                else:
                    with self.assertRaises(ValueError):
                        verify(root)


if __name__ == "__main__":
    unittest.main()
