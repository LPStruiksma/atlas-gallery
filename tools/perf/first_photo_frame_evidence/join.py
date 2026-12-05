"""Join drawn frames (vsyncId) to SurfaceFlinger FrameTimeline and to the ffmpeg-decoded
capture, and classify every drawn frame missing from the capture.

usage: python3 -I join.py <outdir> <scenario>   (after parse.py and analyze.py)

Field mapping (perfetto protos/perfetto/trace/android/frame_timeline_event.proto):
ActualSurfaceFrameStart: 1 cookie, 2 token, 3 display_frame_token, 4 pid, 5 layer_name,
6 present_type, 7 on_time_finish, 8 gpu_composition, 9 jank_type, 10 prediction_type,
11 is_buffer. PresentType: 1 ON_TIME, 2 LATE, 3 EARLY, 4 DROPPED, 5 UNKNOWN.
The surface frame token is the app's Choreographer vsyncId.
"""
import json, os, sys
from collections import Counter

out, sc = sys.argv[1], sys.argv[2]
PRESENT = {0: "UNSPECIFIED", 1: "ON_TIME", 2: "LATE", 3: "EARLY", 4: "DROPPED", 5: "UNKNOWN"}
drawn = []
for line in open(os.path.join(out, f"{sc}-drawn")).read().splitlines():
    p = line.split()
    drawn.append(dict(n=int(p[0]), kind=p[1], vsync=int(p[2].split("=")[1]) if p[2] != "vsyncId=null" else None))
ft = json.load(open(os.path.join(out, f"{sc}-frametimeline.json")))
actual = [s for s in ft["surface"] if s["kind"] == "actual_surface_start"]
by_token = {}
for s in actual:
    by_token.setdefault(int(s.get("2", -1)), []).append(s)
seq = json.load(open(os.path.join(out, f"{sc}-ffmpeg-seq.json")))
captured = {s["n"] for s in seq if s["n"] is not None}
last = max(captured) if captured else 0
rows, cls = [], Counter()
for d in drawn:
    evs = [e for e in by_token.get(d["vsync"], []) if "ComponentActivity" in str(e.get("5", ""))]
    pt = sorted({PRESENT.get(int(e.get("6", 0)), str(e.get("6"))) for e in evs})
    disp = sorted({int(e.get("3", -1)) for e in evs})
    inc = d["n"] in captured
    if d["n"] > last:
        c = "after-capture-end"
    elif not evs:
        c = "no-frametimeline-event"
    elif inc:
        c = "captured"
    elif pt == ["DROPPED"]:
        c = "gap:sf-dropped"
    else:
        c = "gap:presented-but-not-captured"
    cls[c] += 1
    rows.append(dict(n=d["n"], kind=d["kind"], vsyncId=d["vsync"], present=pt, display_tokens=disp, layers=sorted({str(e.get("5")) for e in evs}), captured=inc, cls=c))
json.dump(rows, open(os.path.join(out, f"{sc}-join.json"), "w"), indent=0)
print(json.dumps(dict(scenario=sc, actual_surface_events=len(actual), tokens=len(by_token), classes=cls,
                      present_types_all=Counter(PRESENT.get(int(s.get("6", 0)), "?") for s in actual),
                      layer_names=Counter(str(s.get("5")) for s in actual).most_common(6)), indent=1, default=str))
