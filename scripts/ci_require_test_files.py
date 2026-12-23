#!/usr/bin/env python3
"""#2288: name the missing test file when a branch is older than main's newest build test.

`build` checks out the pull request head, but the steps it runs come from the workflow of the
test merge with main. When main adds a test script, an older branch does not have the file, and
`unittest discover` ends with `NO TESTS RAN` and exit code 5, which reads like a broken test.

This reads the running workflow, so a new test script needs no edit here. It says which file is
missing and what to do. It checks nothing else: a file that is there is left to its own step.

With --rev (the commit the workflow came from) a file that is missing there too is reported as a
wrong name in the workflow, since merging main would not help.
"""
from __future__ import annotations

import argparse
import re
import subprocess
import sys
from pathlib import Path

DISCOVER = re.compile(r"-m\s+unittest\s+discover\b(.*)")
OPTION = re.compile(r"""(-s|-p)\s+(?:'([^']*)'|"([^"]*)"|(\S+))""")
SCRIPT = re.compile(r"\bpython3\s+([\w./-]+\.py)\b")
GLOB = set("*?[")


def job_lines(workflow: str, job: str) -> list[str]:
    """The lines of one job, without comment lines."""
    lines, inside = [], False
    for line in workflow.splitlines():
        if re.match(r"  \S", line) and not line.lstrip().startswith("#"):
            inside = line.rstrip() == f"  {job}:"
        elif re.match(r"\S", line) and not line.startswith("#"):
            inside = False
        if inside and not line.lstrip().startswith("#"):
            lines.append(line)
    return lines


def named_files(workflow: str, job: str) -> list[str]:
    """Paths the job hands to Python, in order. A path may hold a glob in its last part."""
    found: list[str] = []
    for line in job_lines(workflow, job):
        path = None
        discover = DISCOVER.search(line)
        if discover:
            options = {m[1]: next(v for v in m.groups()[1:] if v is not None)
                       for m in OPTION.finditer(discover[1])}
            path = f"{options.get('-s', '.')}/{options.get('-p', 'test*.py')}"
        elif script := SCRIPT.search(line):
            path = script[1]
        if path and path not in found:
            found.append(path)
    return found


def missing_files(paths: list[str], root: Path) -> list[str]:
    missing = []
    for path in paths:
        folder, _, name = path.rpartition("/")
        if GLOB & set(name):
            there = any((root / folder).glob(name))
        else:
            there = (root / path).is_file()
        if not there:
            missing.append(path)
    return missing


def in_revision(path: str, rev: str, root: Path) -> bool | None:
    """Whether [path] exists in commit [rev]; None when Git cannot tell."""
    folder, _, name = path.rpartition("/")
    listed = subprocess.run(["git", "-C", str(root), "ls-tree", "--name-only", rev, folder + "/"],
                            capture_output=True, text=True)
    if listed.returncode != 0:
        print(listed.stderr, file=sys.stderr, end="")
        return None
    names = [Path(line).name for line in listed.stdout.splitlines()]
    return any(Path(n).match(name) for n in names) if GLOB & set(name) else name in names


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--workflow", type=Path, required=True, help="the workflow file that is running")
    parser.add_argument("--job", default="build")
    parser.add_argument("--root", type=Path, default=Path("."), help="the checkout the job tests")
    parser.add_argument("--main", default="", help="commit of main, for the message")
    parser.add_argument("--rev", default="", help="commit the workflow came from")
    args = parser.parse_args(argv)

    paths = named_files(args.workflow.read_text(encoding="utf-8"), args.job)
    missing = missing_files(paths, args.root)
    for path in missing:
        if args.rev and in_revision(path, args.rev, args.root) is False:
            print(f"::error::{path} is named in job {args.job} of the workflow, but neither this branch "
                  f"nor its merge with main has it. Correct the name, or put the file back.")
        else:
            at = f" {args.main}" if args.main else ""
            print(f"::error::{path} is missing from this branch: it predates main{at}. "
                  "Merge main into the branch and push again.")
    print(f"{len(paths) - len(missing)} of {len(paths)} Python files of job {args.job} are here.")
    return 1 if missing else 0


if __name__ == "__main__":
    sys.exit(main())
