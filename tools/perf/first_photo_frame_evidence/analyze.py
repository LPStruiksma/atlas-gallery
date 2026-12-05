"""Off-device cross-check: decode fiducials from the raw mp4 with ffmpeg (independent of
the on-device MediaMetadataRetriever path) and walk the perfetto trace protobuf for
FrameTimeline events. usage: python3 -I analyze.py <outdir> <scenario>
"""
import json, os, subprocess, sys
import numpy as np

out, sc = sys.argv[1], sys.argv[2]
video = os.path.join(out, f"{sc}-video")
trace = os.path.join(out, f"{sc}-trace")
res = {}

# ---- video: every decoded frame with pts, no frame dropping (-vsync passthrough)
if os.path.exists(video):
    probe = subprocess.run(["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries",
                            "frame=pts_time,pict_type,key_frame", "-of", "json", video], capture_output=True, text=True)
    frames = json.loads(probe.stdout or "{}").get("frames", [])
    w, h = 540, 1170
    raw = subprocess.run(["ffmpeg", "-v", "error", "-i", video, "-fps_mode", "passthrough", "-f", "rawvideo",
                          "-pix_fmt", "gray", "-"], capture_output=True)
    n = len(raw.stdout) // (w * h)
    arr = np.frombuffer(raw.stdout[: n * w * h], dtype=np.uint8).reshape(n, h, w)
    def decode(img):
        cells = 16; cw = 526 / cells; got = []
        for i in range(cells):
            cx = 7 + int((i + .5) * cw)
            a = img[int(.425 * h) - 3:int(.425 * h) + 4, cx - 3:cx + 4].mean()
            b = img[int(.475 * h) - 3:int(.475 * h) + 4, cx - 3:cx + 4].mean()
            if abs(a - b) < 100: return None
            got.append(bool(a > b))
        nval = 0
        for i in range(12): nval = nval * 2 + got[i]
        k = int(got[12]); s = (bin(nval).count("1") + k) % 8
        if [bool((s >> (2 - j)) & 1) for j in range(3)] != got[13:]: return None
        return int(nval), "SQUARE" if k else "DAY"
    seq = []
    for i in range(n):
        d = decode(arr[i])
        seq.append(dict(i=i, pts=frames[i]["pts_time"] if i < len(frames) else None,
                        type=frames[i].get("pict_type") if i < len(frames) else None,
                        n=d[0] if d else None, kind=d[1] if d else None))
    res["video_frames"] = n
    res["ffprobe_frames"] = len(frames)
    res["ffmpeg_stderr"] = raw.stderr.decode()[-2000:]
    res["pict_types"] = sorted({f.get("pict_type") for f in frames})
    json.dump(seq, open(os.path.join(out, f"{sc}-ffmpeg-seq.json"), "w"), default=int)
    ids = [s["n"] for s in seq if s["n"] is not None]
    res["decoded"] = len(ids)
    res["distinct"] = len(set(ids))
    res["first_ids"] = ids[:10]
    res["gaps"] = [(a, b) for a, b in zip(ids, ids[1:]) if b not in (a, a + 1)]
    res["dups"] = sum(1 for a, b in zip(ids, ids[1:]) if a == b)

# ---- perfetto: raw protobuf walk for TracePacket.frame_timeline_event (field 76)
def varint(b, i):
    r = s = 0
    while True:
        c = b[i]; i += 1; r |= (c & 0x7F) << s; s += 7
        if c < 0x80: return r, i
def fields(b):
    i = 0
    while i < len(b):
        key, i = varint(b, i); f, wt = key >> 3, key & 7
        if wt == 0: v, i = varint(b, i)
        elif wt == 1: v = b[i:i + 8]; i += 8
        elif wt == 2:
            ln, i = varint(b, i); v = b[i:i + ln]; i += ln
        elif wt == 5: v = b[i:i + 4]; i += 4
        else: raise ValueError(f"wiretype {wt} at {i}")
        yield f, wt, v
if os.path.exists(trace):
    data = open(trace, "rb").read()
    counts = {}; surface = []; display = []; ts_by_cookie = {}
    names = {1: "expected_display_start", 2: "actual_display_start", 3: "expected_surface_start", 4: "actual_surface_start", 5: "frame_end"}
    try:
        for f, wt, pkt in fields(data):
            if f != 1 or wt != 2: continue
            ts = None; fte = None; other = []
            for pf, pwt, pv in fields(pkt):
                if pf == 8 and pwt == 0: ts = pv
                elif pf == 76: fte = pv
                else: other.append(pf)
            for o in set(other): counts[f"packet_field_{o}"] = counts.get(f"packet_field_{o}", 0) + 1
            if fte is None: continue
            for ef, ewt, ev in fields(fte):
                nm = names.get(ef, f"fte_{ef}"); counts[nm] = counts.get(nm, 0) + 1
                d = {"ts": ts, "kind": nm}
                if ewt == 2:
                    for sf, swt, sv in fields(ev):
                        d[str(sf)] = sv.decode(errors="replace") if swt == 2 else sv
                display.append(d) if "display" in nm else surface.append(d)
    except Exception as e:
        res["trace_walk_error"] = repr(e)
    res["trace_bytes"] = len(data)
    res["trace_counts"] = counts
    json.dump({"surface": surface, "display": display}, open(os.path.join(out, f"{sc}-frametimeline.json"), "w"), default=str)
print(json.dumps(res, indent=1, default=str))
