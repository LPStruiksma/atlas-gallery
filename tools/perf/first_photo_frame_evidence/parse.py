"""Reassemble F1471 BLOB chunks from a GitHub job log, verify, analyse.

usage: python3 -I parse.py <joblog.txt> <outdir>
"""
import base64, gzip, hashlib, json, os, re, subprocess, sys

import numpy as np

log_path, out = sys.argv[1], sys.argv[2]
os.makedirs(out, exist_ok=True)
text = open(log_path, encoding="utf-8", errors="replace").read()
begin = re.compile(r"F1471 BLOB (\S+) begin raw=(\d+) sha256=(\w+) enc=(\S+) payload=(\d+) b64=(\d+) chunks=(\d+)")
chunk = re.compile(r"F1471 BLOB (\S+) (\d+)/(\d+) (\S+)")
blobs, parts = {}, {}
for line in text.splitlines():
    m = begin.search(line)
    if m:
        blobs[m.group(1)] = dict(raw=int(m.group(2)), sha=m.group(3), enc=m.group(4), b64=int(m.group(6)), chunks=int(m.group(7)))
        continue
    m = chunk.search(line)
    if m:
        parts.setdefault(m.group(1), {})[int(m.group(2))] = m.group(4)
report = {}
for name, meta in blobs.items():
    got = parts.get(name, {})
    missing = [i for i in range(1, meta["chunks"] + 1) if i not in got]
    r = dict(meta, received=len(got), missing=missing[:20], missing_count=len(missing))
    if not missing and meta["chunks"] > 0 or meta["raw"] == 0:
        b64 = "".join(got[i] for i in range(1, meta["chunks"] + 1))
        r["b64_len_ok"] = len(b64) == meta["b64"]
        try:
            payload = base64.b64decode(b64)
            data = gzip.decompress(payload) if meta["enc"].startswith("gzip") else payload
            r["sha_ok"] = hashlib.sha256(data).hexdigest() == meta["sha"] and len(data) == meta["raw"]
            safe = re.sub(r"[^A-Za-z0-9_.\-\[\]]", "_", name)
            open(os.path.join(out, safe), "wb").write(data)
            r["file"] = safe
        except Exception as e:  # keep the raw reason
            r["decode_error"] = repr(e)
    report[name] = r
json.dump(report, open(os.path.join(out, "blob-report.json"), "w"), indent=1)
for k, v in report.items():
    print(k, "raw", v["raw"], "chunks", v["received"], "/", v["chunks"], "sha_ok", v.get("sha_ok"), v.get("decode_error", ""))
