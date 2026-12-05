"""Calibration 3 ledger join for #1471.

usage: python3 -I ledger.py <outdir>      (outdir from parse.py; uses ledger-*-trace, ledger-*-records)

Chain (verified 121/121 on run 47472476521): BufferData.frame_number of a layer's buffer
transaction -> TransactionState.vsync_id -> FrameTimeline actual surface frame token
-> present_type + display_frame_token. Content comes from the in-process PixelCopy
readback record of the same frame number (cross-checked by time bracket).

Proto field numbers used (perfetto protos, android 15 SF):
TracePacket: 8 timestamp, 76 frame_timeline_event, 93 surfaceflinger_layers_snapshot,
  94 surfaceflinger_transactions.
TransactionTraceEntry: 1 elapsed_realtime_nanos, 2 vsync_id, 3 transactions, 4 added_layers.
TransactionState: 3 vsync_id, 7 layer_changes. LayerState: 1 layer_id, 22 buffer_data.
BufferData: 4 frame_number. LayerCreationArgs: 1 layer_id, 2 name, 4 parent_id.
FrameTimelineEvent: 2 actual_display_frame_start (2 token, 4 present_type),
  4 actual_surface_frame_start (2 token, 3 display_frame_token, 5 layer_name, 6 present_type),
  5 frame_end (1 cookie). LayersSnapshotProto: 1 elapsed ns, 3 layers, 8 vsync_id;
  LayerProto: 1 id, 2 name, 37 curr_frame.
"""
import copy, json, os, sys
from collections import Counter

PRESENT = {0: "UNSPECIFIED", 1: "ON_TIME", 2: "LATE", 3: "EARLY", 4: "DROPPED", 5: "UNKNOWN"}
PKG = "nl.atlas.gallery"


def varint(b, i):
    r = s = 0
    while True:
        c = b[i]; i += 1; r |= (c & 0x7F) << s; s += 7
        if c < 0x80:
            return r, i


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


def sub(b):
    d = {}
    for f, wt, v in fields(b):
        d.setdefault(f, []).append(v)
    return d


def parse_trace(data):
    names, parents, bufs, surf, disp, snaps = {}, {}, [], {}, {}, []
    for f, wt, pkt in fields(data):
        p = sub(pkt)
        if 94 in p:
            e = sub(p[94][0])
            elapsed = e.get(1, [None])[0]
            for la in e.get(4, []):
                a = sub(la)
                lid = a.get(1, [None])[0]
                names[lid] = a.get(2, [b""])[0].decode(errors="replace")
                parents[lid] = a.get(4, [None])[0]
            for ts in e.get(3, []):
                t = sub(ts)
                tv = t.get(3, [None])[0]
                for lc in t.get(7, []):
                    l = sub(lc)
                    if 22 in l:
                        bd = sub(l[22][0])
                        bufs.append(dict(layer=l.get(1, [None])[0], frame_number=bd.get(4, [None])[0], txn_vsync=tv, elapsed_ns=elapsed))
        if 76 in p:
            ev = sub(p[76][0])
            if 4 in ev:
                s = sub(ev[4][0])
                tok = s.get(2, [None])[0]
                surf.setdefault(tok, []).append(dict(display=s.get(3, [None])[0], layer=s.get(5, [b""])[0].decode(errors="replace"),
                                                     present=PRESENT.get(s.get(6, [0])[0], "?"), ts=p.get(8, [None])[0]))
            if 2 in ev:
                s = sub(ev[2][0])
                disp[s.get(2, [None])[0]] = dict(present=PRESENT.get(s.get(4, [0])[0], "?"), ts=p.get(8, [None])[0])
        if 93 in p:
            s = sub(p[93][0])
            layers = {}
            for lw in s.get(3, []):
                for lp in sub(lw).get(1, []):
                    l = sub(lp)
                    layers[l.get(1, [None])[0]] = dict(name=l.get(2, [b""])[0].decode(errors="replace"), curr_frame=l.get(37, [0])[0])
            el = s.get(1, [None])[0]
            el = int.from_bytes(el, "little", signed=True) if isinstance(el, bytes) else el  # sfixed64
            snaps.append(dict(vsync=s.get(8, [None])[0], elapsed_ns=el, layers=layers))
    return names, parents, bufs, surf, disp, snaps


def load_records(path):
    recs = []
    for line in open(path).read().splitlines():
        c = line.split("\t")
        num = lambda x: None if x in ("null", "") else int(x)
        recs.append(dict(layer=c[0], n=int(c[1]), kind=c[2], frame_number=num(c[3]), app_vsync=num(c[4]), t_inv=int(c[5]),
                         t_commit=int(c[6]), t_readback=int(c[7]), pixelcopy=int(c[8]), decoded_n=num(c[9]),
                         decoded_kind=None if c[10] == "null" else c[10], sha=c[11], fn_error=c[12] if len(c) > 12 else ""))
    return recs


def build_ledger(trace_parts, recs):
    """Every buffer of an app layer queued inside this scenario's window, with its present
    evidence: FrameTimeline (not DROPPED) and/or a layers snapshot latching that frame number.
    SF's transaction trace flushes its in-memory history at trace start, so earlier
    scenarios' layers appear too: the window [first record - 3 s, last readback + 1 s] keeps
    only this scenario."""
    names, parents, bufs, surf, disp, snaps = trace_parts
    t0 = min(r["t_inv"] for r in recs) - 3_000_000_000
    t1 = max(r["t_readback"] for r in recs) + 1_000_000_000
    app_layers = {lid for lid, n in names.items() if PKG in n}
    latched = {}
    for sn in snaps:
        for lid, l in sn["layers"].items():
            if lid in app_layers and l["curr_frame"]:
                latched.setdefault((lid, l["curr_frame"]), (sn["elapsed_ns"], sn["vsync"]))
    entries = []
    for b in bufs:
        if b["layer"] not in app_layers or not b["elapsed_ns"] or not (t0 <= b["elapsed_ns"] <= t1):
            continue
        sfs = surf.get(b["txn_vsync"], [])
        sf = next((s for s in sfs if s["layer"].endswith(f"#{b['layer']}")), None)
        dd = disp.get(sf["display"]) if sf else None
        lt = latched.get((b["layer"], b["frame_number"]))
        entries.append(dict(layer=b["layer"], name=names.get(b["layer"]), frame_number=b["frame_number"], txn_vsync=b["txn_vsync"],
                            elapsed_ns=b["elapsed_ns"], present=sf["present"] if sf else None, display=sf["display"] if sf else None,
                            display_ts=dd["ts"] if dd else None, latched_ns=lt[0] if lt else None, latched_vsync=lt[1] if lt else None))
    role = {}
    for lid in app_layers:
        nm = names[lid]
        if f"{PKG}.test" in nm:
            role[lid] = "harness"
        elif nm.startswith(f"{PKG}/androidx.activity.ComponentActivity"):
            role[lid] = "main"  # the window's buffer (BLAST) layer is created with the bare pkg/Activity name
        elif "SurfaceView" in nm:
            role[lid] = "overlay"
        elif "Splash Screen" in nm:
            role[lid] = "starting-window"
        else:
            role[lid] = "other"
    return dict(names={k: names[k] for k in app_layers}, role=role, entries=entries, snapshots=len(snaps))


def join(ledger, recs):
    """Bind each presented buffer to a content record by (role, frame_number); cross-check time bracket."""
    out, problems = [], []
    by_key = {}
    for r in recs:
        by_key.setdefault((r["layer"], r["frame_number"]), []).append(r)
    for e in ledger["entries"]:
        rl = ledger["role"].get(e["layer"])
        cands = by_key.get((rl, e["frame_number"]), [])
        rec = cands[0] if len(cands) == 1 else None
        method = "frame_number"
        if rec is None and rl in ("main", "overlay"):
            # time bracket fallback only when frame numbers are absent from records
            br = [r for r in recs if r["layer"] == rl and r["frame_number"] is None and e["elapsed_ns"] and r["t_inv"] <= e["elapsed_ns"] <= r["t_readback"]]
            if len(br) == 1:
                rec, method = br[0], "time_bracket"
        if rec is not None and e["elapsed_ns"] and not (rec["t_inv"] <= e["elapsed_ns"] <= rec["t_readback"]):
            problems.append(f"join-mismatch layer={rl} fn={e['frame_number']} buffer t={e['elapsed_ns']} outside record n={rec['n']} [{rec['t_inv']},{rec['t_readback']}]")
        out.append(dict(e, role=rl, n=rec["n"] if rec else None, kind=(rec["decoded_kind"] or rec["kind"]) if rec else None,
                        readback_ok=(rec is not None and (rec["kind"] == "CLEAR" or (rec["decoded_n"] == rec["n"] and rec["decoded_kind"] == rec["kind"]))),
                        method=method if rec else None))
    return out, problems


def check(joined, problems, recs, claimed_first=1):
    reasons = list(problems)
    def shown_at(j):
        ft = j["display_ts"] if j["present"] not in (None, "DROPPED") else None
        return min(x for x in (ft, j["latched_ns"]) if x is not None) if (ft or j["latched_ns"]) else None
    joined = [j for j in joined if j["role"] != "harness"]  # androidx.test EmptyActivity, other task: listed in the report
    shown = sorted([j for j in joined if shown_at(j) is not None], key=lambda j: (shown_at(j), j["frame_number"]))
    for j in joined:
        if shown_at(j) is None and j["role"] in ("main", "overlay"):
            reasons.append(f"unledgered-buffer layer={j['role']} fn={j['frame_number']} (no FrameTimeline present and never latched)")
        if j["present"] == "DROPPED" and j["latched_ns"] is not None:
            reasons.append(f"evidence-conflict layer={j['role']} fn={j['frame_number']} FrameTimeline DROPPED but latched")
    first_main_idx = next((i for i, j in enumerate(shown) if j["role"] == "main" and j["n"] is not None), None)
    for i, j in enumerate(shown):
        if j["n"] is None:
            if j["role"] == "starting-window" and (first_main_idx is None or i < first_main_idx):
                continue  # system starting window before first content: reported, not content
            if j["role"] == "main" and (first_main_idx is None or i < first_main_idx):
                continue  # pre-content buffer of the main window (n=0 black frame)
            reasons.append(f"unaccounted-buffer layer={j['role']} name={j['name']} fn={j['frame_number']} display={j['display']}")
        elif not j["readback_ok"]:
            reasons.append(f"readback-mismatch layer={j['role']} fn={j['frame_number']} n={j['n']}")
    main_shown = [j for j in shown if j["role"] == "main" and j["n"] is not None]
    ids = [j["n"] for j in main_shown]
    if not ids:
        reasons.append("no-main-content-presented")
        return reasons
    if ids[0] != claimed_first:
        reasons.append(f"wrong-first-frame presented={ids[0]} claimed={claimed_first}")
    for a, b in zip(ids, ids[1:]):
        if b != a + 1:
            reasons.append(f"{'missing-frame' if b > a + 1 else 'intervening-frame'} {a} -> {b}")
    queued = sorted(r["n"] for r in recs if r["layer"] == "main")
    for n in queued:
        if n not in ids and n >= claimed_first:
            reasons.append(f"missing-frame {n} queued but not presented")
    first_day = next((i for i, j in enumerate(main_shown) if j["kind"] == "DAY"), None)
    for i, j in enumerate(main_shown):
        if j["kind"] == "SQUARE" and (first_day is None or i < first_day):
            reasons.append(f"square-before-day main n={j['n']} fn={j['frame_number']} display={j['display']}")
            break
    for j in shown:
        if j["role"] == "overlay" and j["kind"] == "SQUARE":
            reasons.append(f"second-layer-square overlay n={j['n']} fn={j['frame_number']} display={j['display']}")
    return reasons


def main(out):
    report = {}
    data = {}
    for sc in ("ledger-day", "ledger-squarefirst", "ledger-secondlayer"):
        tp, rp = os.path.join(out, f"{sc}-trace"), os.path.join(out, f"{sc}-records")
        if not (os.path.exists(tp) and os.path.exists(rp)):
            report[sc] = dict(error=f"missing {tp if not os.path.exists(tp) else rp}")
            continue
        parts = parse_trace(open(tp, "rb").read())
        recs = load_records(rp)
        led = build_ledger(parts, recs)
        joined, problems = join(led, recs)
        data[sc] = (parts, recs, led, joined, problems)
        json.dump(dict(names=led["names"], role=led["role"], joined=joined), open(os.path.join(out, f"{sc}-ledger.json"), "w"), indent=0, default=str)
        report[sc] = dict(app_layers={str(k): f"{led['role'][k]}: {v}" for k, v in led["names"].items()},
                          buffers=len(joined), present=dict(Counter(j["present"] for j in joined)),
                          latched=sum(1 for j in joined if j["latched_ns"] is not None),
                          per_role=dict(Counter(j["role"] for j in joined)),
                          presented_main=[(j["frame_number"], j["n"], j["kind"], j["present"], j["latched_vsync"]) for j in joined if j["role"] == "main"],
                          presented_overlay=[(j["frame_number"], j["n"], j["kind"], j["present"], j["latched_vsync"]) for j in joined if j["role"] == "overlay"],
                          join_methods=dict(Counter(j["method"] for j in joined)),
                          fn_in_records=sum(1 for r in recs if r["frame_number"] is not None), records=len(recs),
                          fn_errors=sorted({r["fn_error"][:300] for r in recs if r["fn_error"]}),
                          app_vsync_eq_txn_vsync=sum(1 for j in joined for r in recs if r["layer"] == "main" and r["n"] == j["n"] and j["role"] == "main" and r["app_vsync"] == j["txn_vsync"]),
                          layer_snapshots=led["snapshots"],
                          reasons=check(joined, problems, recs))
    controls = {}
    def expect(name, reasons, prefix):
        ok = any(r.startswith(prefix) for r in reasons)
        controls[name] = dict(rejected=ok, expect=prefix, reasons=reasons[:8])
    if "ledger-day" in data:
        parts, recs, led, joined, problems = data["ledger-day"]
        controls["day_positive"] = dict(passed=not report["ledger-day"]["reasons"], reasons=report["ledger-day"]["reasons"][:8])
        expect("wrong_first_frame", check(joined, problems, recs, claimed_first=2), "wrong-first-frame")
        mains = [j for j in joined if j["role"] == "main" and j["n"]]
        drop = mains[len(mains) // 2]
        expect("missing_frame", check([j for j in joined if j is not drop], problems, recs), "missing-frame")
        extra = copy.deepcopy(drop); extra["frame_number"] = 9999; extra["n"] = None
        expect("intervening_frame", check(joined + [extra], problems, recs), "unaccounted-buffer")
        # join-shift: every record's frame number +1 -> join must disagree with the time brackets
        shifted = [dict(r, frame_number=(r["frame_number"] + 1) if r["frame_number"] is not None else None) for r in recs]
        sj, sp = join(led, shifted)
        expect("join_shift", check(sj, sp, shifted), "join-mismatch" if any(r["frame_number"] is not None for r in recs) else "unaccounted-buffer")
        # join-drop: remove one content record -> its buffer is unaccounted
        dropped = [r for r in recs if not (r["layer"] == "main" and r["n"] == drop["n"])]
        dj, dp = join(led, dropped)
        expect("join_drop", check(dj, dp, dropped), "unaccounted-buffer")
    if "ledger-squarefirst" in data:
        parts, recs, led, joined, problems = data["ledger-squarefirst"]
        expect("square_before_day_real", report["ledger-squarefirst"]["reasons"], "square-before-day")
    if "ledger-secondlayer" in data:
        parts, recs, led, joined, problems = data["ledger-secondlayer"]
        expect("second_layer_real", report["ledger-secondlayer"]["reasons"], "second-layer-square")
    report["controls"] = controls
    json.dump(report, open(os.path.join(out, "ledger-report.json"), "w"), indent=1, default=str)
    print(json.dumps(report, indent=1, default=str))


if __name__ == "__main__":
    main(sys.argv[1])
