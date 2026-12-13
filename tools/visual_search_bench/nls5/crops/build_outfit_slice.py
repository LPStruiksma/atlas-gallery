#!/usr/bin/env python3
"""NLS-5A: build the outfit/clothing slice from Open Images V7 human annotations.

Thin wrapper over ../../build_relational.py (same pos / hard-negative / neg
judging rules, same CC BY 2.0 filter) with this slice's queries and only the
validation and test splits (no 5.6 GB train annotations needed). Writes
data/outfit_manifest.csv and data/outfit_judgments.csv: IDs and labels only.

  build_outfit_slice.py --oi-dir ~/.cache/atlas-vs/data [--stats]
"""
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(os.path.dirname(HERE)))
import build_relational as br  # noqa: E402

br.SPLITS = {k: v for k, v in br.SPLITS.items() if k in ("validation", "test")}

if __name__ == "__main__":
    args = sys.argv[1:]
    out = args[args.index("--out-dir") + 1] if "--out-dir" in args else os.path.join(HERE, "data")
    for flag, val in (("--queries", os.path.join(HERE, "outfit_queries.json")), ("--out-dir", out),
                      ("--max-pos", "30"), ("--max-hn", "40"), ("--distractors", "1500")):
        if flag not in args:
            args += [flag, val]
    sys.argv = [sys.argv[0]] + args
    br.main()
    if "--stats" not in args:
        for n in ("manifest", "judgments"):
            os.replace(os.path.join(out, f"nls0_{n}.csv"), os.path.join(out, f"outfit_{n}.csv"))
