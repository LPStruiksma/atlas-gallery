#!/usr/bin/env python3
"""Read one shard's Android JUnit reports without rewriting the original XML.

Exit 0 only for 1..5 unambiguously identified failing methods; all other
outcomes are ineligible for replay. Print Class#method selectors, one per line.

Optional: ci_android_retry_methods.py RESULTS CANDIDATE_DIR BASELINE_DIR.
A failed method whose test class is declared in an androidTest file that
differs from the baseline checkout (or is new, or cannot be located) is
ineligible: a failure in a test the PR touches is never replayed away
(R-MERGE-11). The baseline is the PR base, or main for a manual dispatch, so
main moving on only makes this stricter.
"""
import glob
import os
import re
import sys
import xml.etree.ElementTree as ET

ANDROID_TEST = os.path.join("app", "src", "androidTest")


def declaring_files(source_dir, cls):
    """androidTest files under source_dir that declare the class's simple name."""
    simple = cls.rsplit(".", 1)[-1].split("$", 1)[0]
    pattern = re.compile(r"\bclass\s+" + re.escape(simple) + r"\b")
    found = []
    for path in sorted(glob.glob(os.path.join(source_dir, ANDROID_TEST, "**", "*.*"), recursive=True)):
        if not path.endswith((".kt", ".java")):
            continue
        try:
            with open(path, encoding="utf-8") as handle:
                if pattern.search(handle.read()):
                    found.append(os.path.relpath(path, source_dir))
        except OSError:
            continue
    return found


def touched_by_change(source_dir, baseline_dir, cls):
    """Return a reason string when cls's declaring file changed (or is unknown)."""
    files = declaring_files(source_dir, cls)
    if not files:
        return f"{cls}: declaring androidTest file not found"
    for rel in files:
        base = os.path.join(baseline_dir, rel)
        if not os.path.exists(base):
            return f"{cls}: declared in new file {rel}"
        with open(os.path.join(source_dir, rel), "rb") as a, open(base, "rb") as b:
            if a.read() != b.read():
                return f"{cls}: declared in changed file {rel}"
    return None


root = sys.argv[1]
files = sorted(glob.glob(os.path.join(root, "**", "TEST-*.xml"), recursive=True))
if not files:
    print("ATLAS_RETRY ineligible: no JUnit XML found", file=sys.stderr)
    sys.exit(1)
failed = set()
total = 0
try:
    for path in files:
        suite = ET.parse(path).getroot()
        for test in suite.iter("testcase"):
            total += 1
            if not any(child.tag.rsplit("}", 1)[-1] in ("failure", "error") for child in test):
                continue
            cls, method = test.get("classname", ""), test.get("name", "")
            if not cls or not method or any(char.isspace() or char in ",#" for char in cls + method):
                raise ValueError(f"{path}: invalid failed method identity: {cls!r}#{method!r}")
            failed.add(f"{cls}#{method}")
except (ET.ParseError, OSError, ValueError) as err:
    print(f"ATLAS_RETRY ineligible: JUnit parse error: {err}", file=sys.stderr)
    sys.exit(1)
if not total or not 1 <= len(failed) <= 5:
    print(f"ATLAS_RETRY ineligible: {len(failed)} failed methods over {total} cases", file=sys.stderr)
    sys.exit(1)
if len(sys.argv) >= 4:
    source_dir, baseline_dir = sys.argv[2], sys.argv[3]
    for selector in sorted(failed):
        reason = touched_by_change(source_dir, baseline_dir, selector.split("#", 1)[0])
        if reason:
            print(f"ATLAS_RETRY ineligible: {reason}", file=sys.stderr)
            sys.exit(1)
print("\n".join(sorted(failed)))
