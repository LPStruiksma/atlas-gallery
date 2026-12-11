#!/usr/bin/env python3
"""Fail-closed helpers for carrying emulator results to a descendant head."""
from __future__ import annotations

import argparse
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ELIGIBLE_PREFIXES = ("app/src/androidTest/", "scripts/ui-evidence.d/", "docs/", "changelog.d/")


def git(*args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(["git", *args], text=True, capture_output=True)


def classify(parent: str, head: str) -> tuple[bool, list[str], str]:
    ancestor = git("merge-base", "--is-ancestor", parent, head)
    if ancestor.returncode:
        detail = ancestor.stderr.strip() or ancestor.stdout.strip() or f"exit {ancestor.returncode}"
        return False, [], f"full suite: prior head is not a proven ancestor: {detail}"
    diff = git("diff", "--name-only", "--no-renames", "-z", parent, head, "--")
    if diff.returncode:
        detail = diff.stderr.strip() or diff.stdout.strip() or f"exit {diff.returncode}"
        return False, [], f"full suite: changed paths unavailable: {detail}"
    paths = [path for path in diff.stdout.split("\0") if path]
    ineligible = [path for path in paths if not path.startswith(ELIGIBLE_PREFIXES)]
    if ineligible:
        return False, paths, f"full suite: ineligible path: {ineligible[0]}"
    return True, paths, f"carry eligible: {len(paths)} changed paths"


def failed_methods(results: Path) -> set[str]:
    selectors: set[str] = set()
    files = sorted(results.rglob("TEST-*.xml"))
    if not files:
        raise ValueError("no previous shard JUnit XML found")
    for path in files:
        try:
            root = ET.parse(path).getroot()
        except (ET.ParseError, OSError) as exc:
            raise ValueError(f"cannot read {path}: {exc}") from exc
        for case in root.iter("testcase"):
            if not any(child.tag.rsplit("}", 1)[-1] in {"failure", "error"} for child in case):
                continue
            cls, method = case.get("classname", ""), case.get("name", "")
            if not cls or not method or any(c.isspace() or c in ",#" for c in cls + method):
                raise ValueError(f"ambiguous failed method in {path}: {cls!r}#{method!r}")
            selectors.add(f"{cls}#{method}")
    return selectors


def classes_in_source(text: str, path: str) -> set[str]:
    package = re.search(r"(?m)^\s*package\s+([A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*)", text)
    if not package:
        raise ValueError(f"changed Android test has no unambiguous package: {path}")
    names = re.findall(r"(?m)^\s*(?:(?:public|internal|private|protected|abstract|open|final)\s+)*(?:class|object)\s+([A-Za-z_]\w*)", text)
    if not names:
        raise ValueError(f"changed Android test declares no class: {path}")
    return {f"{package.group(1)}.{name}" for name in names}


def changed_test_classes(parent: str, head: str) -> set[str]:
    diff = git("diff", "--name-only", "--diff-filter=ACMRT", "-z", parent, head,
               "--", "app/src/androidTest")
    if diff.returncode:
        raise ValueError(f"cannot list changed Android tests: {diff.stderr.strip() or diff.stdout.strip()}")
    classes: set[str] = set()
    for path in (p for p in diff.stdout.split("\0") if p.endswith((".kt", ".java"))):
        shown = git("show", f"{head}:{path}")
        if shown.returncode:
            raise ValueError(f"cannot read changed Android test {path}: {shown.stderr.strip()}")
        classes.update(classes_in_source(shown.stdout, path))
    return classes


def main() -> int:
    parser = argparse.ArgumentParser()
    sub = parser.add_subparsers(dest="command", required=True)
    check = sub.add_parser("classify")
    check.add_argument("parent")
    check.add_argument("head")
    select = sub.add_parser("select")
    select.add_argument("parent")
    select.add_argument("head")
    select.add_argument("results", type=Path)
    args = parser.parse_args()
    if args.command == "classify":
        eligible, paths, reason = classify(args.parent, args.head)
        print(f"carry={'true' if eligible else 'false'}")
        print(reason, file=sys.stderr)
        for path in paths:
            print(f"changed={path}", file=sys.stderr)
        return 0
    try:
        selectors = failed_methods(args.results) | changed_test_classes(args.parent, args.head)
    except ValueError as exc:
        print(f"ATLAS_CARRY ineligible: {exc}", file=sys.stderr)
        return 1
    print("\n".join(sorted(selectors)))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
