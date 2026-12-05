"""Order-based join: the i-th FrameTimeline actual surface frame of the synthetic
activity layer is the i-th buffer the app queued (BLAST keeps queue order). Robust
against stale app-side vsyncIds. usage: python3 -I join_order.py <outdir> <scenario>"""
import json, os, sys
from collections import Counter
out, sc = sys.argv[1], sys.argv[2]
P = {0: "UNSPECIFIED", 1: "ON_TIME", 2: "LATE", 3: "EARLY", 4: "DROPPED", 5: "UNKNOWN"}
ft = json.load(open(os.path.join(out, f"{sc}-frametimeline.json")))
ours = [s for s in ft["surface"] if s["kind"] == "actual_surface_start" and "ComponentActivity" in str(s.get("5", ""))]
ours.sort(key=lambda s: int(s["ts"]))
drawn = [l.split() for l in open(os.path.join(out, f"{sc}-drawn")).read().splitlines()]
seq = json.load(open(os.path.join(out, f"{sc}-ffmpeg-seq.json")))
cap = [s["n"] for s in seq if s["n"] is not None]
capset, last = set(cap), max(cap)
disp = Counter(int(s.get("3", -1)) for s in ours)
appv = [int(d[2].split("=")[1]) for d in drawn]
tok = [int(s.get("2", -1)) for s in ours]
# align: offset k so that ours[k + i] is drawn frame i (try 0..len-diff)
best = max(range(0, max(1, len(ours) - len(drawn) + 1)), key=lambda k: sum(1 for i, v in enumerate(appv) if k + i < len(tok) and tok[k + i] == v))
rows, cls = [], Counter()
for i, d in enumerate(drawn):
    n = int(d[0]); s = ours[best + i] if best + i < len(ours) else None
    pt = P.get(int(s.get("6", 0))) if s else None
    shared = disp[int(s.get("3", -1))] if s else None
    if n > last: c = "after-capture-end"
    elif s is None: c = "no-surface-frame"
    elif n in capset: c = "captured"
    elif pt == "DROPPED": c = "gap:sf-dropped"
    elif shared and shared > 1: c = "gap:shares-display-frame"
    else: c = "gap:presented-not-captured"
    cls[c] += 1
    rows.append(dict(n=n, app_vsync=int(d[2].split("=")[1]), sf_token=int(s.get("2", -1)) if s else None, present=pt, display_token=int(s.get("3", -1)) if s else None, display_shared_by=shared, captured=n in capset, cls=c))
json.dump(rows, open(os.path.join(out, f"{sc}-join-order.json"), "w"), indent=0)
print(sc, "our_surface_frames", len(ours), "drawn", len(drawn), "offset", best,
      "token==app_vsync", sum(1 for r in rows if r["sf_token"] == r["app_vsync"]),
      "display_frames_shared>1", sum(1 for v in disp.values() if v > 1), "classes", dict(cls),
      "present", dict(Counter(r["present"] for r in rows)))
