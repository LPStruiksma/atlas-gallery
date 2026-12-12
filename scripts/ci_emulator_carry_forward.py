#!/usr/bin/env python3
"""Fail-closed helpers for carrying emulator results to a descendant head."""
from __future__ import annotations

import argparse
from collections import Counter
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
    # A Git -z name-only stream must contain nonempty NUL-terminated paths.
    # Do not silently normalize malformed records into a credible eligible diff.
    if diff.stdout and (not diff.stdout.endswith("\0") or any(not item for item in diff.stdout[:-1].split("\0"))):
        return False, [], f"full suite: malformed changed paths: {diff.stdout!r}"
    paths = diff.stdout[:-1].split("\0") if diff.stdout else []
    if not paths:
        return False, paths, "full suite: no changed paths to rerun"
    if len(paths) != len(set(paths)):
        return False, paths, f"full suite: duplicate changed paths: {paths!r}"
    ineligible = [path for path in paths if not path.startswith(ELIGIBLE_PREFIXES)]
    if ineligible:
        return False, paths, f"full suite: ineligible path: {ineligible[0]}"
    # Deletions of instrumentation tests invalidate the prior discovery
    # inventory. The current head cannot execute a removed class, so stale
    # JUnit identities must never be treated as carried coverage.
    status = git("diff", "--name-status", "--no-renames", "-z", parent, head, "--")
    if status.returncode:
        detail = status.stderr.strip() or status.stdout.strip() or f"exit {status.returncode}"
        return False, paths, f"full suite: changed statuses unavailable: {detail}"
    # Do not silently drop empty NUL records: that would make malformed
    # status output appear to be a valid sequence of code/path pairs.
    if not status.stdout.endswith("\0"):
        return False, paths, f"full suite: malformed changed statuses: {status.stdout!r}"
    entries = status.stdout[:-1].split("\0")
    if len(entries) % 2 or any(not item for item in entries):
        return False, paths, f"full suite: malformed changed statuses: {status.stdout!r}"
    status_paths = entries[1::2]
    if len(status_paths) != len(set(status_paths)):
        return False, paths, f"full suite: duplicate changed status paths: {status_paths!r}"
    if len(status_paths) != len(paths) or set(status_paths) != set(paths):
        return False, paths, (
            f"full suite: changed status paths mismatch: "
            f"name-only={paths!r}, name-status={status_paths!r}"
        )
    for code, path in zip(entries[::2], status_paths):
        if code not in {"A", "M", "D", "T"}:
            return False, paths, f"full suite: unknown changed status {code!r} for {path}"
        if code.startswith(("R", "C")):
            return False, paths, f"full suite: rename or copy in changed statuses: {code} {path}"
        if code == "T" and path.startswith("app/src/androidTest/"):
            return False, paths, f"full suite: type changed Android test: {path}"
        if code.startswith("D") and path.startswith("app/src/androidTest/"):
            return False, paths, f"full suite: deleted Android test: {path}"
    return True, paths, f"carry eligible: {len(paths)} changed paths"


def failed_methods(results: Path) -> set[str]:
    """Select all previous failures, refusing incomplete/duplicate shard XML.

    This selector is only a prerequisite for a trusted carry: the workflow must
    separately verify the complete discovery and test-identity union.
    """
    validate_previous_result_roots(results)
    selectors: set[str] = set()
    for path in sorted(results.rglob("TEST-*.xml")):
        root = ET.parse(path).getroot()
        for case in root.iter("testcase"):
            if any(child.tag.rsplit("}", 1)[-1] in {"failure", "error"} for child in case):
                selectors.add(f'{case.attrib["classname"]}#{case.attrib["name"]}')
    return selectors


def validate_previous_result_roots(results: Path) -> dict[str, set[tuple[str, str]]]:
    """Fail closed on incomplete or duplicate identities across four previous shards.

    These are the previous raw results, *not* proof of complete discovery; the
    caller must also compare against the unfiltered discovery inventory.
    """
    if not results.is_dir():
        raise ValueError(f"prior results root is missing or not a directory: {results}")
    actual_shards = {p.name for p in results.iterdir() if p.is_dir()}
    expected_shards = {f"shard-{index}" for index in range(4)}
    if actual_shards != expected_shards:
        raise ValueError(f"missing or unexpected prior shards: expected {sorted(expected_shards)}, found {sorted(actual_shards)}")
    identities: Counter[tuple[str, str]] = Counter()
    by_shard: dict[str, set[tuple[str, str]]] = {}
    for shard in sorted(expected_shards):
        files = sorted((results / shard).rglob("TEST-*.xml"))
        if not files:
            raise ValueError(f"missing previous shard JUnit XML: {shard}")
        items: set[tuple[str, str]] = set()
        for path in files:
            try:
                root = ET.parse(path).getroot()
            except (ET.ParseError, OSError) as exc:
                raise ValueError(f"cannot read {path}: {exc}") from exc
            if root.tag not in {"testsuite", "testsuites"}:
                raise ValueError(f"unexpected previous shard JUnit root in {path}: {root.tag!r}")
            for case in root.iter("testcase"):
                cls, method = case.get("classname", ""), case.get("name", "")
                if not cls or not method or any(c.isspace() or c in ",#" for c in cls + method):
                    raise ValueError(f"ambiguous test method in {path}: {cls!r}#{method!r}")
                item = (cls, method)
                identities[item] += 1
                if identities[item] != 1:
                    raise ValueError(f"duplicate previous shard test identity: {cls}#{method} in {path}")
                items.add(item)
        if not items:
            raise ValueError(f"empty previous shard JUnit XML: {shard}")
        by_shard[shard] = items
    return by_shard


def previous_baseline(results: Path, evidence: Path) -> set[tuple[str, str]]:
    """Prove that the previous four shards are complete against full discovery.

    Each prior shard must retain the exact same unfiltered discovery and the
    original full-suite partition selector; results must cover its identities.
    This is not a substitute for workflow run/head/artifact provenance checks.
    """
    from ci_suite_partition import SHARD_COUNT, ISOLATED_1040, inventory, partition

    if not evidence.is_dir():
        raise ValueError(f"previous evidence root is missing or not a directory: {evidence}")
    roots = validate_previous_result_roots(results)
    # Until a verified failed-method replay and XML overlay exists, carrying a
    # red previous run must refuse rather than reuse its failing identities.
    for path in sorted(results.rglob("TEST-*.xml")):
        try:
            root = ET.parse(path).getroot()
        except (ET.ParseError, OSError) as exc:
            raise ValueError(f"cannot read {path}: {exc}") from exc
        for case in root.iter("testcase"):
            if any(child.tag.rsplit("}", 1)[-1] in {"failure", "error"} for child in case):
                raise ValueError(
                    f"previous failure cannot be carried without verified replay: "
                    f"{case.get('classname', '')}#{case.get('name', '')} in {path}"
                )
    discovered: set[tuple[str, str]] | None = None
    for index in range(SHARD_COUNT):
        shard = f"shard-{index}"
        discovered_path = evidence / shard / "suite-discovery.txt"
        selector_path = evidence / shard / "suite-selector.txt"
        try:
            observed = inventory(discovered_path.read_text())
            selector = selector_path.read_text().strip()
        except (OSError, ValueError) as exc:
            raise ValueError(f"{shard}: previous discovery/selector unreadable or invalid: {exc}") from exc
        if discovered is None:
            discovered = observed
        elif observed != discovered:
            raise ValueError(f"{shard}: previous discovery identity mismatch")
        expected_classes = partition(discovered)[index]
        if selector != ",".join(sorted(expected_classes)):
            raise ValueError(f"{shard}: previous selector mismatch: {selector!r}")
        if index == SHARD_COUNT - 1:
            expected_classes = expected_classes | {cls for cls, _ in discovered if cls in ISOLATED_1040}
        expected = {item for item in discovered if item[0] in expected_classes}
        if roots[shard] != expected:
            raise ValueError(f"{shard}: previous missing {sorted(expected - roots[shard])}, unexpected {sorted(roots[shard] - expected)}")
    if discovered is None or set().union(*roots.values()) != discovered:
        raise ValueError("previous full discovery does not equal shard XML union")
    return discovered


def classes_in_source(text: str, path: str) -> set[str]:
    # Only ordinary top-level declarations are safe selectors. Comments and
    # quoted sample code can contain plausible but non-executable classes.
    # Refuse ambiguous unterminated blocks instead of creating fake coverage.
    masked = []
    pos = 0
    state = "code"
    while pos < len(text):
        if state == "code":
            if text.startswith("//", pos):
                masked.extend("  ")
                pos += 2
                state = "line-comment"
                continue
            if text.startswith("/*", pos):
                masked.extend("  ")
                pos += 2
                state = "block-comment"
                continue
            if text.startswith('"""', pos):
                masked.extend("   ")
                pos += 3
                state = "triple-string"
                continue
            if text[pos] in {'"', "'"}:
                quote = text[pos]
                masked.append(" ")
                pos += 1
                state = "double-string" if quote == '"' else "single-string"
                continue
            masked.append(text[pos])
            pos += 1
        elif state == "line-comment":
            if text[pos] == "\\n":
                masked.append("\\n")
                state = "code"
            else:
                masked.append(" ")
            pos += 1
        elif state == "block-comment":
            if text.startswith("*/", pos):
                masked.extend("  ")
                pos += 2
                state = "code"
            else:
                masked.append("\\n" if text[pos] == "\\n" else " ")
                pos += 1
        elif state == "triple-string":
            if text.startswith('"""', pos):
                masked.extend("   ")
                pos += 3
                state = "code"
            else:
                masked.append("\\n" if text[pos] == "\\n" else " ")
                pos += 1
        else:
            quote = '"' if state == "double-string" else "'"
            if text[pos] == "\\\\":
                masked.extend("  " if pos + 1 < len(text) else " ")
                pos += 2 if pos + 1 < len(text) else 1
            elif text[pos] == quote:
                masked.append(" ")
                pos += 1
                state = "code"
            else:
                masked.append("\\n" if text[pos] == "\\n" else " ")
                pos += 1
    if state not in {"code", "line-comment"}:
        raise ValueError(f"changed Android test has unterminated {state}: {path}")
    code = "".join(masked)
    packages = re.findall(r"(?m)^\\s*package\\s+([A-Za-z_]\\w*(?:\\.[A-Za-z_]\\w*)*)\\s*$", code)
    if len(packages) != 1:
        raise ValueError(f"changed Android test has no unambiguous package: {path}")
    names = re.findall(r"(?m)^\\s*(?:(?:public|internal|private|protected|abstract|open|final)\\s+)*(?:class|object)\\s+([A-Za-z_]\\w*)", code)
    if not names:
        raise ValueError(f"changed Android test declares no class: {path}")
    return {f"{packages[0]}.{name}" for name in names}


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



def select_methods(parent: str, head: str, results: Path) -> set[str]:
    """Refuse carry selectors until changed paths and ancestry are verified.

    Run/artifact identity and full discovery are separate workflow obligations;
    this helper never authorizes skipping the full suite by itself.
    """
    eligible, _, reason = classify(parent, head)
    if not eligible:
        raise ValueError(reason)
    return failed_methods(results) | changed_test_classes(parent, head)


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
        selectors = select_methods(args.parent, args.head, args.results)
    except ValueError as exc:
        print(f"ATLAS_CARRY ineligible: {exc}", file=sys.stderr)
        return 1
    print("\n".join(sorted(selectors)))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
