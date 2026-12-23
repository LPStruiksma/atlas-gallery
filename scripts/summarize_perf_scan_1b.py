#!/usr/bin/env python3
"""Medians per build of the PERF-SCAN-1B rounds, and whether both builds listed the same rows."""
import re
import statistics
import sys

STEPS = ("full_ms", "previous_media_ms", "resume_ms")


def rounds_by_build(log: str) -> dict[str, list[dict[str, str]]]:
    builds: dict[str, list[dict[str, str]]] = {}
    for line in log.splitlines():
        if "event=measure " not in line:
            continue
        fields = dict(re.findall(r"(\w+)=(\S+)", line))
        builds.setdefault(fields["arm"].split("-")[0], []).append(fields)
    return builds


def summarize(log: str) -> tuple[list[str], bool]:
    builds = rounds_by_build(log)
    if not builds:
        return ["No measured round in the log."], False
    lines = []
    for build, rounds in builds.items():
        for step in STEPS:
            values = [int(fields[step]) for fields in rounds]
            lines.append(f"{build} {step} median={statistics.median(values):.0f} "
                         f"min={min(values)} max={max(values)} rounds={len(values)}")
    digests = {build: sorted({fields["digest"] for fields in rounds}) for build, rounds in builds.items()}
    same = len({digest for found in digests.values() for digest in found}) == 1
    lines.append("records and order: " + ("identical in every round of every build"
                                          if same else f"DIFFERENT {digests}"))
    return lines, same


if __name__ == "__main__":
    with open(sys.argv[1], encoding="utf-8", errors="replace") as source:
        output, identical = summarize(source.read())
    print("\n".join(output))
    sys.exit(0 if identical else 1)
