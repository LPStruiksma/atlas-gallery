#!/usr/bin/env python3
"""Carry emulator suite results from a previous run to a test-only descendant (U6, #991).

Three steps, one per workflow job (docs/testing/EMULATOR_TESTS.md, "Carry-forward"):

  plan PRIOR_HEAD HEAD PRIOR_ROOT OUT_DIR
      emulator-carry job. Decides whether HEAD may reuse the results of the
      previous four-shard run in PRIOR_ROOT (its downloaded shard artifacts).
      Always exits 0 with `carry=true|false` and `reason=...` lines for
      $GITHUB_OUTPUT; carry=false means the full suite runs. On carry it
      writes OUT_DIR/carry-plan.json.
  rerun DISCOVERY PLAN_DIR
      Suite shard, after the unfiltered discovery of HEAD. Prints two lines,
      `main=<classes>` and `isolated=<classes>`: every discovered class whose
      source changed, plus every class with a discovered test that did not
      pass in the previous run (failed, errored, or never reported).
  verify PRIOR_ROOT SHARD_DIR PLAN_DIR
      emulator-ui aggregate. Proves that every discovered test of HEAD either
      ran in this run and passed, or passed in the previous run and its class
      was not rerun, with no identity missing, duplicated or invented.

Carrying is allowed only when Git proves the previous head is an ancestor and
every changed path is under one of ELIGIBLE_PREFIXES. Android test sources may
change only as .kt/.java files; a modified file may declare at top level only
test classes the previous run discovered (or file-private helpers), so a
change to a shared helper that other classes use always runs the full suite.
"""
from __future__ import annotations

import argparse
from collections import Counter
import json
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from ci_suite_partition import (  # noqa: E402
    ISOLATED_1040, PREFIX, SHARD_COUNT, identity, inventory, partition)

ELIGIBLE_PREFIXES = ("app/src/androidTest/", "scripts/ui-evidence.d/", "docs/", "changelog.d/")
ANDROID_TEST = "app/src/androidTest/"
RESULTS = Path("app/build/outputs/androidTest-results")
PLAN = "carry-plan.json"
# One shard reruns everything the plan names. Past this many classes the four
# full shards finish sooner than one carry shard, so the full suite runs.
MAX_RERUN_CLASSES = 25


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
    if diff.stdout and (not diff.stdout.endswith("\0") or any(not item for item in diff.stdout[:-1].split("\0"))):
        return False, [], f"full suite: malformed changed paths: {diff.stdout!r}"
    paths = diff.stdout[:-1].split("\0") if diff.stdout else []
    if not paths:
        return False, paths, "full suite: no changed paths to rerun"
    if len(paths) != len(set(paths)):
        return False, paths, f"full suite: duplicate changed paths: {paths!r}"
    ineligible = [path for path in paths if not path.startswith(ELIGIBLE_PREFIXES)]
    if ineligible:
        return False, paths, f"full suite: ineligible paths: {', '.join(ineligible)}"
    status = git("diff", "--name-status", "--no-renames", "-z", parent, head, "--")
    if status.returncode:
        detail = status.stderr.strip() or status.stdout.strip() or f"exit {status.returncode}"
        return False, paths, f"full suite: changed statuses unavailable: {detail}"
    if not status.stdout.endswith("\0"):
        return False, paths, f"full suite: malformed changed statuses: {status.stdout!r}"
    entries = status.stdout[:-1].split("\0")
    if len(entries) % 2 or any(not item for item in entries):
        return False, paths, f"full suite: malformed changed statuses: {status.stdout!r}"
    status_paths = entries[1::2]
    if len(status_paths) != len(set(status_paths)) or set(status_paths) != set(paths):
        return False, paths, (f"full suite: changed status paths mismatch: "
                              f"name-only={paths!r}, name-status={status_paths!r}")
    for code, path in zip(entries[::2], status_paths):
        if code not in {"A", "M", "D", "T"}:
            return False, paths, f"full suite: unknown changed status {code!r} for {path}"
        if code == "T" and path.startswith(ANDROID_TEST):
            return False, paths, f"full suite: type changed Android test: {path}"
        # A deleted file may have held helpers that unchanged classes used.
        if code == "D" and path.startswith(ANDROID_TEST):
            return False, paths, f"full suite: deleted Android test: {path}"
    return True, paths, f"carry eligible: {len(paths)} changed paths"


def mask_source(text: str, path: str) -> str:
    """Blank comments and string literals, keeping line structure."""
    masked: list[str] = []
    pos = 0
    state = "code"
    while pos < len(text):
        ch = text[pos]
        if state == "code":
            if text.startswith("//", pos):
                masked.append("  ")
                pos, state = pos + 2, "line-comment"
            elif text.startswith("/*", pos):
                masked.append("  ")
                pos, state = pos + 2, "block-comment"
            elif text.startswith('"""', pos):
                masked.append("   ")
                pos, state = pos + 3, "triple-string"
            elif ch in {'"', "'"}:
                masked.append(" ")
                pos, state = pos + 1, ("double-string" if ch == '"' else "single-string")
            else:
                masked.append(ch)
                pos += 1
        elif state == "line-comment":
            masked.append("\n" if ch == "\n" else " ")
            state = "code" if ch == "\n" else state
            pos += 1
        elif state == "block-comment":
            if text.startswith("*/", pos):
                masked.append("  ")
                pos, state = pos + 2, "code"
            else:
                masked.append("\n" if ch == "\n" else " ")
                pos += 1
        elif state == "triple-string":
            if text.startswith('"""', pos):
                masked.append("   ")
                pos, state = pos + 3, "code"
            else:
                masked.append("\n" if ch == "\n" else " ")
                pos += 1
        else:
            quote = '"' if state == "double-string" else "'"
            if ch == "\\":
                masked.append("  " if pos + 1 < len(text) else " ")
                pos += 2
            elif ch == quote:
                masked.append(" ")
                pos, state = pos + 1, "code"
            else:
                masked.append("\n" if ch == "\n" else " ")
                pos += 1
    if state not in {"code", "line-comment"}:
        raise ValueError(f"changed Android test has unterminated {state}: {path}")
    return "".join(masked)


PACKAGE = re.compile(r"package\s+([A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*)\s*;?")
ANNOTATION = re.compile(r"@[\w.:]+(?:\([^()]*\))?\s*")
MODIFIERS = {"public", "internal", "private", "protected", "abstract", "open", "final",
             "data", "sealed", "inline", "value", "annotation", "enum", "static", "const",
             "lateinit", "suspend", "inner", "fun", "expect", "actual", "strictfp",
             "tailrec", "operator", "infix", "override", "external", "reified"}
DECLARATION = re.compile(r"((?:[a-z]+\s+)*)(class|object|interface|fun|val|var|typealias|record)\b\s*"
                         r"(?:<[^>]*>\s*)?(?:[\w.<>?, ]+\.)?([A-Za-z_]\w*)?")


def top_level(text: str, path: str) -> tuple[str, list[tuple[str, str, bool]]]:
    """Package and top-level (kind, name, private) declarations of one source.

    Only column-0 lines are top level in the repository's formatting; any
    column-0 code this does not understand fails closed (full suite).
    """
    code = mask_source(text, path)
    package = None
    declarations: list[tuple[str, str, bool]] = []
    depth = 0
    for number, line in enumerate(code.splitlines(), 1):
        stripped = line.strip()
        if depth == 0 and stripped and not line[0].isspace():
            rest = stripped
            while True:
                found = ANNOTATION.match(rest)
                if not found or not found.group(0):
                    break
                rest = rest[found.end():]
            if not rest or rest[0] in "})]":
                pass
            elif rest.startswith("package "):
                found = PACKAGE.fullmatch(rest)
                if not found or package is not None:
                    raise ValueError(f"changed Android test has no unambiguous package: {path}:{number}")
                package = found.group(1)
            elif rest.startswith("import "):
                pass
            else:
                found = DECLARATION.match(rest)
                words = found.group(1).split() if found else []
                if not found or not found.group(3) or any(w not in MODIFIERS for w in words):
                    raise ValueError(f"changed Android test has unrecognized top-level code at {path}:{number}: {stripped!r}")
                declarations.append((found.group(2), found.group(3), "private" in words))
        depth += line.count("{") + line.count("(") - line.count("}") - line.count(")")
        if depth < 0:
            raise ValueError(f"changed Android test has unbalanced brackets at {path}:{number}")
    if package is None:
        raise ValueError(f"changed Android test has no unambiguous package: {path}")
    if not declarations:
        raise ValueError(f"changed Android test declares nothing: {path}")
    return package, declarations


def changed_test_classes(parent: str, head: str, known_classes: set[str]) -> set[str]:
    """Top-level classes of every added or modified Android test source.

    A modified file whose non-private top-level declarations are not all test
    classes of the previous run may be used by unchanged classes: refuse.
    """
    status = git("diff", "--name-status", "--no-renames", "-z", parent, head, "--", ANDROID_TEST)
    if status.returncode:
        raise ValueError(f"cannot list changed Android tests: {status.stderr.strip() or status.stdout.strip()}")
    entries = status.stdout[:-1].split("\0") if status.stdout else []
    classes: set[str] = set()
    for code, path in zip(entries[::2], entries[1::2]):
        if not path.endswith((".kt", ".java")):
            raise ValueError(f"non-source Android test change needs the full suite: {path}")
        shown = git("show", f"{head}:{path}")
        if shown.returncode:
            raise ValueError(f"cannot read changed Android test {path}: {shown.stderr.strip()}")
        package, declarations = top_level(shown.stdout, path)
        for kind, name, private in declarations:
            fqn = f"{package}.{name}"
            if kind in {"class", "object", "record"}:
                classes.add(fqn)
            if code == "M" and not private and fqn not in known_classes:
                raise ValueError(
                    f"modified Android test {path} declares shared {kind} {fqn}, "
                    "which unchanged test classes may use: full suite")
    return classes


def shard_dir(root: Path, index: int) -> Path:
    return root / f"{PREFIX}{index}"


def xml_results(results: Path) -> dict[tuple[str, str], bool]:
    """Identity -> passed (skipped counts as passed, as in a full run)."""
    seen: Counter[tuple[str, str]] = Counter()
    passed: dict[tuple[str, str], bool] = {}
    for path in sorted(results.rglob("*.xml")):
        try:
            doc = ET.parse(path).getroot()
        except ET.ParseError as error:
            raise ValueError(f"cannot read {path}: {error}") from error
        if doc.tag not in {"testsuite", "testsuites"}:
            raise ValueError(f"unexpected JUnit root in {path}: {doc.tag!r}")
        for case in doc.iter("testcase"):
            item = identity(case.get("classname", ""), case.get("name", ""))
            seen[item] += 1
            if seen[item] > 1:
                raise ValueError(f"duplicate test identity {item[0]}#{item[1]} in {path}")
            passed[item] = case.find("failure") is None and case.find("error") is None
    return passed


def prior_run(root: Path) -> tuple[set[tuple[str, str]], dict[tuple[str, str], bool]]:
    """Discovery and per-identity results of a previous full four-shard run."""
    discovered = None
    results: dict[tuple[str, str], bool] = {}
    for index in range(SHARD_COUNT):
        shard = shard_dir(root, index)
        evidence = shard / "ui-evidence"
        try:
            observed = inventory((evidence / "suite-discovery.txt").read_text())
            selector = (evidence / "suite-selector.txt").read_text().strip()
        except OSError as error:
            raise ValueError(f"previous shard {index} has no discovery or selector: {error}") from error
        if (evidence / "carry-selector.txt").exists():
            raise ValueError(f"previous run was itself a carry run (shard {index}); carry only from a full run")
        if discovered is None:
            discovered = observed
        elif observed != discovered:
            raise ValueError(f"previous shard {index} discovery differs from shard 0")
        if selector != ",".join(sorted(partition(discovered)[index])):
            raise ValueError(f"previous shard {index} selector is not the full-suite partition")
        shard_results = xml_results(shard / RESULTS)
        overlap = results.keys() & shard_results.keys()
        if overlap:
            raise ValueError(f"previous shards overlap: {sorted(overlap)[:5]}")
        results.update(shard_results)
    assert discovered is not None
    unexpected = results.keys() - discovered
    if unexpected:
        raise ValueError(f"previous XML has undiscovered identities: {sorted(unexpected)[:5]}")
    return discovered, results


def plan(prior_head: str, head: str, prior_root: Path, out: Path) -> tuple[bool, str]:
    eligible, paths, reason = classify(prior_head, head)
    if not eligible:
        return False, reason
    try:
        discovered, results = prior_run(prior_root)
        changed = changed_test_classes(prior_head, head, {cls for cls, _ in discovered})
    except (ValueError, OSError) as error:
        return False, f"full suite: {error}"
    passed = sorted(f"{c}#{m}" for (c, m), ok in results.items() if ok)
    not_passed = sorted(f"{c}#{m}" for c, m in discovered if not results.get((c, m), False))
    rerun_classes = changed | {item.split("#", 1)[0] for item in not_passed}
    if len(rerun_classes) > MAX_RERUN_CLASSES:
        return False, (f"full suite: {len(rerun_classes)} classes would rerun on one shard "
                       f"(limit {MAX_RERUN_CLASSES}; the four full shards are faster): "
                       f"{len(not_passed)} previous tests did not pass, {len(changed)} classes changed")
    out.mkdir(parents=True, exist_ok=True)
    (out / PLAN).write_text(json.dumps({
        "prior_head": prior_head, "head": head, "changed_paths": paths,
        "changed_classes": sorted(changed), "passed": passed,
        "prior_not_passed": not_passed, "prior_identities": len(discovered),
    }, indent=1) + "\n")
    return True, (f"carry: {len(passed)} of {len(discovered)} previous tests passed, "
                  f"{len(not_passed)} did not and rerun, {len(changed)} changed classes rerun")


def load_plan(plan_dir: Path) -> dict:
    return json.loads((plan_dir / PLAN).read_text())


def rerun(discovered: set[tuple[str, str]], data: dict) -> tuple[list[str], list[str]]:
    passed = {tuple(item.split("#", 1)) for item in data["passed"]}
    changed = set(data["changed_classes"])
    classes = {cls for cls, method in discovered if cls in changed or (cls, method) not in passed}
    return sorted(classes - ISOLATED_1040), sorted(classes & ISOLATED_1040)


def verify(prior_root: Path, shard: Path, plan_dir: Path) -> str:
    data = load_plan(plan_dir)
    _, prior = prior_run(prior_root)
    evidence = shard / "ui-evidence"
    discovered = inventory((evidence / "suite-discovery.txt").read_text())
    main, isolated = rerun(discovered, data)
    recorded = (evidence / "carry-selector.txt").read_text().splitlines()
    if recorded != [f"main={','.join(main)}", f"isolated={','.join(isolated)}"]:
        raise ValueError(f"carry selector differs from the plan: {recorded!r}")
    rerun_classes = set(main) | set(isolated)
    current = xml_results(shard / RESULTS)
    failing = sorted(f"{c}#{m}" for (c, m), ok in current.items() if not ok)
    if failing:
        raise ValueError(f"rerun tests failed: {failing}")
    expected = {item for item in discovered if item[0] in rerun_classes}
    if set(current) != expected:
        raise ValueError(f"rerun missing {sorted(expected - set(current))[:10]}, "
                         f"unexpected {sorted(set(current) - expected)[:10]}")
    carried = discovered - expected
    stale = sorted(f"{c}#{m}" for c, m in carried if not prior.get((c, m), False))
    if stale:
        raise ValueError(f"carried tests did not pass in the previous run: {stale[:10]}")
    return (f"{len(carried)} tests carried, {len(current)} rerun in {len(rerun_classes)} classes "
            f"({len(discovered)} discovered)\nrerun classes: {','.join(sorted(rerun_classes)) or '(none)'}")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="command", required=True)
    p = sub.add_parser("classify")
    p.add_argument("parent")
    p.add_argument("head")
    p = sub.add_parser("plan")
    p.add_argument("prior_head")
    p.add_argument("head")
    p.add_argument("prior_root", type=Path)
    p.add_argument("out", type=Path)
    p = sub.add_parser("rerun")
    p.add_argument("discovery", type=Path)
    p.add_argument("plan_dir", type=Path)
    p = sub.add_parser("verify")
    p.add_argument("prior_root", type=Path)
    p.add_argument("shard", type=Path)
    p.add_argument("plan_dir", type=Path)
    args = parser.parse_args()
    if args.command == "classify":
        eligible, paths, reason = classify(args.parent, args.head)
        print(f"carry={'true' if eligible else 'false'}")
        print(reason, file=sys.stderr)
        for path in paths:
            print(f"changed={path}", file=sys.stderr)
        return 0
    if args.command == "plan":
        eligible, reason = plan(args.prior_head, args.head, args.prior_root, args.out)
        print(f"carry={'true' if eligible else 'false'}")
        print(f"reason={reason}")
        return 0
    try:
        if args.command == "rerun":
            main_classes, isolated = rerun(inventory(args.discovery.read_text()), load_plan(args.plan_dir))
            print(f"main={','.join(main_classes)}")
            print(f"isolated={','.join(isolated)}")
        else:
            print(f"PASS: {verify(args.prior_root, args.shard, args.plan_dir)}")
    except (ValueError, OSError, KeyError, json.JSONDecodeError) as error:
        print(f"::error::Carry-forward {args.command}: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
