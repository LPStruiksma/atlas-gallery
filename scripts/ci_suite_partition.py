#!/usr/bin/env python3
"""Discover the unfiltered AndroidJUnitRunner inventory and verify class shards."""
import argparse
from collections import Counter, defaultdict
import json
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET

CLASS = re.compile(r"[A-Za-z_$][A-Za-z0-9_$]*(?:\.[A-Za-z_$][A-Za-z0-9_$]*)+")
# The workflow and the emulator script read this line; keep it a plain number.
SHARD_COUNT = 5
PREFIX = "ATLAS-android-UI-evidence-shard-"
WEIGHTS = Path(__file__).with_name("ci_suite_weights.json")
# Classes that grow the shared instrumentation process by hundreds of MB.
# Each shard runs its classes in one app process, and on PR run 48357597172
# (head 762ede6, both attempts) the shard that drew five of these was killed
# by lowmemorykiller at its last class (1.04 GB RSS + 1.58 GB swap, #1760),
# while the same suite split two-and-three passed. They are spread one per
# shard before the time-balanced fill.
# #1040: these run once, after the main suite, in a fresh app process on the
# last shard (fresh_process_1040 in ci_android_upgrade_emulator.sh, which must
# name the same set). They are left out of every selector and verified as part
# of the last shard (XML under androidTest-results/connected-isolated-1040).
ISOLATED_1040 = frozenset({
    "nl.atlas.gallery.featureaiedit.provider.local.LocalEraseInstrumentedTest",
    "nl.atlas.gallery.benchmark.ExecutionProviderBenchmarkTest",
    "nl.atlas.gallery.benchmark.VisualSearchModelBenchmarkTest",
})
# Installing and starting that second run, on top of its tests' own time: the whole pass took
# 145 s for 86 s of tests on run 53099688578 (#986).
ISOLATED_START_MS = 60_000
MEMORY_HEAVY = frozenset({
    "nl.atlas.gallery.FaceIndexStoreScaleAndroidTest",
    "nl.atlas.gallery.FaceSearchCorpusAndroidTest",
    "nl.atlas.gallery.GalleryInventoryHeapStressTest",
    "nl.atlas.gallery.PeopleLibraryScaleAndroidTest",
    "nl.atlas.gallery.PeopleProjectionHeapAndroidTest",
    "nl.atlas.gallery.PhotoDnaMediaStoreCrashScaleTest",
    "nl.atlas.gallery.PhotoDnaScaleAndroidTest",
    "nl.atlas.gallery.benchmark.FaceScanThroughputBenchmarkTest",
})


def require(condition, message):
    if not condition:
        raise ValueError(message)


def identity(classname, method):
    require(bool(CLASS.fullmatch(classname)) and bool(method.strip()),
            f"Invalid test identity: {classname!r} / {method!r}")
    return classname, method


def inventory(raw):
    """Use terminal status bundles, not text summaries or source-file guesses.

    Log-only runner sends a start (1) and success (0), or an ignored (-3)
    status. Keep complete method names, including parameter suffixes.
    """
    fields = {}
    starts = set()
    tests = set()
    counts = set()
    final = []
    for line in raw.splitlines():
        if line.startswith("INSTRUMENTATION_STATUS: "):
            key, sep, value = line.removeprefix("INSTRUMENTATION_STATUS: ").partition("=")
            if sep and key in {"class", "test", "numtests"}:
                require(key not in fields, f"Repeated status field {key}")
                fields[key] = value
        elif line.startswith("INSTRUMENTATION_STATUS_CODE: "):
            code = int(line.removeprefix("INSTRUMENTATION_STATUS_CODE: "))
            require(code in {1, 0, -3, -4}, f"Discovery returned status {code}")
            require("class" in fields and "test" in fields, "Discovery status missing identity")
            item = identity(fields["class"], fields["test"])
            if "numtests" in fields:
                counts.add(int(fields["numtests"]))
            if code == 1:
                require(item not in starts and item not in tests, f"Duplicate discovery start: {item}")
                starts.add(item)
            else:
                require(item not in tests, f"Duplicate discovery identity: {item}")
                tests.add(item)
            fields.clear()
        elif line.startswith("INSTRUMENTATION_CODE: "):
            final.append(int(line.removeprefix("INSTRUMENTATION_CODE: ")))
        elif line.startswith(("INSTRUMENTATION_FAILED:", "INSTRUMENTATION_ABORTED:", "INSTRUMENTATION_RESULT: shortMsg=")):
            raise ValueError(f"Discovery failed: {line}")
    require(final == [-1] and not fields, "Discovery incomplete or unsuccessful")
    require(bool(tests) and counts == {len(tests)},
            f"Discovery count disagreement: declared {counts}, found {len(tests)}")
    require(starts <= tests, "Discovery start without terminal identity")
    return tests


def load_weights(path=WEIGHTS):
    """Measured milliseconds per class from full-suite XML; see `weights` below."""
    data = json.loads(path.read_text())
    per_method = data["default_method_ms"]
    classes = data["class_ms"]
    require(isinstance(per_method, int) and per_method > 0, "Bad default_method_ms")
    require(isinstance(classes, dict) and all(
        CLASS.fullmatch(c) and isinstance(ms, int) and ms >= 0 for c, ms in classes.items()),
        "Bad class_ms")
    return per_method, classes


def partition(tests, weights=None):
    classes = defaultdict(set)
    for cls, method in tests:
        classes[cls].add(method)
    isolated = classes.keys() & ISOLATED_1040
    require(len(classes) - len(isolated) >= SHARD_COUNT, "Too few runnable classes")
    per_method, measured = weights if weights is not None else load_weights()

    def cost(cls):
        # Measured class time when known; a class without a measurement (new or
        # renamed) costs its method count times the suite's mean method time.
        known = measured.get(cls)
        return known if known is not None else len(classes[cls]) * per_method

    bins = [set() for _ in range(SHARD_COUNT)]
    loads = [0] * SHARD_COUNT
    heavy = [0] * SHARD_COUNT
    # The last shard also runs the isolated classes, so it starts with their time.
    if isolated:
        loads[-1] = ISOLATED_START_MS + sum(cost(cls) for cls in isolated)
        for cls in isolated:
            del classes[cls]
    # Memory-heavy classes first, each onto the shard holding the fewest of
    # them, then the least-loaded one.
    for cls in sorted(classes.keys() & MEMORY_HEAVY, key=lambda c: (-cost(c), c)):
        index = min(range(SHARD_COUNT), key=lambda i: (heavy[i], loads[i], i))
        bins[index].add(cls)
        loads[index] += cost(cls)
        heavy[index] += 1
    # Then greedy longest class first onto the least-loaded shard; class name
    # and shard index break ties. Integer milliseconds keep it reproducible. A shard without any
    # class comes first: its selector may not be empty.
    for cls in sorted(classes.keys() - MEMORY_HEAVY, key=lambda c: (-cost(c), c)):
        index = min(range(SHARD_COUNT), key=lambda i: (bool(bins[i]), loads[i], i))
        bins[index].add(cls)
        loads[index] += cost(cls)
    require(all(bins) and set.union(*bins) == set(classes) and
            sum(map(len, bins)) == len(classes), "Invalid class partition")
    return bins


def measure(roots):
    """Per-class milliseconds from complete suite XML (every shard of one run)."""
    class_ms = Counter()
    methods = 0
    for root in roots:
        for path in sorted(Path(root).rglob("*.xml")):
            doc = ET.parse(path).getroot()
            for test in doc.iter("testcase"):
                cls, _ = identity(test.attrib.get("classname", ""), test.attrib.get("name", ""))
                class_ms[cls] += round(float(test.attrib.get("time") or 0) * 1000)
                methods += 1
    require(methods > 0, "No testcase XML to measure")
    return {"default_method_ms": max(1, round(sum(class_ms.values()) / methods)),
            "class_ms": dict(sorted(class_ms.items()))}


def xml_identities(root):
    paths = sorted(root.rglob("*.xml"))
    require(bool(paths), f"No suite XML in {root}")
    actual = Counter()
    for path in paths:
        doc = ET.parse(path).getroot()
        require(doc.tag in {"testsuite", "testsuites"}, f"Unexpected XML root in {path}")
        for test in doc.iter("testcase"):
            item = identity(test.attrib.get("classname", ""), test.attrib.get("name", ""))
            require(test.find("failure") is None and test.find("error") is None,
                    f"Failing test XML: {item}")
            actual[item] += 1
    require(bool(actual), f"Empty test XML in {root}")
    require(all(n == 1 for n in actual.values()), "Duplicate XML test identities")
    return set(actual)


def verify(root):
    original = None
    union = set()
    seen_classes = set()
    for index in range(SHARD_COUNT):
        shard = root / f"{PREFIX}{index}"
        evidence = shard / "ui-evidence"
        discovered = inventory((evidence / "suite-discovery.txt").read_text())
        if original is None:
            original = discovered
        require(discovered == original, f"Shard {index} unfiltered discovery differs")
        classes = partition(original)[index]
        selector = (evidence / "suite-selector.txt").read_text().strip()
        require(selector == ",".join(sorted(classes)), f"Shard {index} selector differs")
        if index == SHARD_COUNT - 1:
            # The fresh-process #1040 pass runs on the last shard only.
            classes = classes | {cls for cls, _ in original if cls in ISOLATED_1040}
        expected = {item for item in original if item[0] in classes}
        actual = xml_identities(shard / "app/build/outputs/androidTest-results")
        require(actual == expected, f"Shard {index}: missing {sorted(expected - actual)}, unexpected {sorted(actual - expected)}")
        require(not union & actual and not seen_classes & classes, f"Shard {index} overlap")
        union.update(actual)
        seen_classes.update(classes)
        print(f"Shard {index}: {len(classes)} classes, {len(actual)} identities")
    require(union == original and seen_classes == {cls for cls, _ in original},
            "Incomplete unfiltered suite union")
    print(f"PASS: {len(seen_classes)} disjoint classes, {len(union)} unique test identities")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)
    select = sub.add_parser("select")
    select.add_argument("raw", type=Path)
    select.add_argument("index", type=int, choices=range(SHARD_COUNT))
    check = sub.add_parser("verify")
    check.add_argument("root", type=Path)
    refresh = sub.add_parser("weights", help="print class weights JSON from suite XML dirs")
    refresh.add_argument("roots", type=Path, nargs="+")
    args = parser.parse_args()
    try:
        if args.command == "select":
            print(",".join(sorted(partition(inventory(args.raw.read_text()))[args.index])))
        elif args.command == "weights":
            print(json.dumps(measure(args.roots), indent=1, sort_keys=True))
        else:
            verify(args.root)
    except (ValueError, KeyError, OSError, ET.ParseError, json.JSONDecodeError) as error:
        print(f"::error::Suite partition: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
