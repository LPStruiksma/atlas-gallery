#!/usr/bin/env python3
"""Download the newest attempt of each matching GitHub Actions artifact."""
import argparse
import json
import os
import shutil
import subprocess
import sys
import tempfile
from fnmatch import fnmatchcase
from pathlib import Path
from zipfile import ZipFile


def api(endpoint, output):
    result = subprocess.run(["gh", "api", f"repos/{os.environ['GITHUB_REPOSITORY']}/actions/{endpoint}"],
                            stdout=output)
    output.seek(0)
    if result.returncode:
        # gh writes the API error body to stdout and the status to stderr.
        shutil.copyfileobj(output, sys.stderr.buffer)
        sys.exit(result.returncode)


def artifacts(run_id):
    page = 1
    while True:
        with tempfile.TemporaryFile() as response:
            api(f"runs/{run_id}/artifacts?per_page=100&page={page}", response)
            data = json.load(response)
        yield from data["artifacts"]
        if page * 100 >= data["total_count"]:
            return
        page += 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run_id", type=int)
    parser.add_argument("pattern")
    parser.add_argument("out", type=Path)
    args = parser.parse_args()
    matches = [a for a in artifacts(args.run_id) if fnmatchcase(a["name"], args.pattern)]
    if not matches:
        sys.exit(f"no valid artifacts found for {args.pattern} in run {args.run_id}")

    # GitHub reports UTC timestamps in the same ISO format across attempts.
    latest = {a["name"]: a for a in sorted(matches, key=lambda a: (a["created_at"], a["id"]))}
    for a in matches:
        choice = "taken" if latest[a["name"]] is a else "skipped"
        print(f"{a['name']} id={a['id']} created_at={a['created_at']} {choice}", flush=True)

    for name, a in latest.items():
        if a["expired"]:
            sys.exit(f"artifact expired: {a}")
        if name in ("", ".", "..") or Path(name).name != name:
            sys.exit(f"invalid artifact directory: {name!r}")
        with tempfile.TemporaryFile() as archive:
            api(f"artifacts/{a['id']}/zip", archive)
            with ZipFile(archive) as evidence:
                evidence.extractall(args.out / name)


if __name__ == "__main__":
    main()
