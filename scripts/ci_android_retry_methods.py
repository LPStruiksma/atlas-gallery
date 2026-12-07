#!/usr/bin/env python3
"""Read one shard's Android JUnit reports without rewriting the original XML.

Exit 0 only for 1..5 unambiguously identified failing methods; all other
outcomes are ineligible for replay. Print Class#method selectors, one per line.
"""
import glob
import os
import sys
import xml.etree.ElementTree as ET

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
print("\n".join(sorted(failed)))
