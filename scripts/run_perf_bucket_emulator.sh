#!/usr/bin/env bash
# PERF-BUCKET (#591): current Pictures timeline vs a test-only counts-first prototype, on the
# same 250,000-row synthetic MediaStore fixture. Run from the repository root:
#
#   bash scripts/run_perf_bucket_emulator.sh
#
# Opt-in and emulator-only. It refuses unless exactly one device is attached and that device
# is an emulator (ro.kernel.qemu=1) with adb root (row-by-row MediaStore insertion of 250k
# items exceeds 2 h on hosted emulators, so the fixture is unpacked onto the media volume as
# EXIF-dated JPEGs and scanned by MediaProvider via scan_volume, as in run_perf_scan_1b_emulator.sh).
# Ownership checks and unconditional cleanup of ONLY the generated fixture run on every exit path.
#
# Optional environment:
#   ATLAS_PERF_BUCKET_SAMPLES=5          valid cold samples per arm
#   ATLAS_PERF_BUCKET_OUT=<dir>          evidence directory (default perf-bucket-evidence/<head>)
#   ATLAS_PERF_BUCKET_SKIP_BUILD=1       install the APKs already built for this exact head
#   ATLAS_PERF_BUCKET_ALLOW_DIRTY=1      run with local edits (the recorded head then lies)
#
# Every sample is a new process: force-stop, then one `am instrument` whose process start is the
# origin of every timing and of the sampled Java heap. Seeding (which rewrites the cached
# catalogue), fixture verification and cleanup run in other instrumentations, outside the samples.
set -euo pipefail

PKG=nl.atlas.gallery
RUNNER=nl.atlas.gallery.test/androidx.test.runner.AndroidJUnitRunner
NEW=app/build/outputs/apk/debug/app-debug.apk
TEST=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
ROWS=250000
SAMPLES="${ATLAS_PERF_BUCKET_SAMPLES:-5}"
MAX_RETRIES=3
FIXTURE_DIR=/data/media/0/Pictures/ATLAS-PerfA1A
FIXTURE_TAR=""
OWNED_DIR=0
SEEDED=0

[[ "$(adb devices | awk '$2 == "device" { n++ } END { print n+0 }')" == "1" ]] || {
  echo "ERROR: PERF-BUCKET needs exactly one attached device" >&2; exit 1; }
[[ "$(adb devices | awk '/^emulator-[0-9]+[[:space:]]+device$/ { n++ } END { print n+0 }')" == "1" ]] || {
  echo "ERROR: PERF-BUCKET runs on an emulator only" >&2; exit 1; }
[[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == "1" ]] || {
  echo "ERROR: PERF-BUCKET cannot run on a handset" >&2; exit 1; }
HEAD_SHA="$(git rev-parse HEAD)"
[[ "$HEAD_SHA" =~ ^[0-9a-f]{40}$ ]] || { echo "ERROR: unknown head" >&2; exit 1; }
if [[ -n "$(git status --porcelain)" && "${ATLAS_PERF_BUCKET_ALLOW_DIRTY:-0}" != "1" ]]; then
  echo "ERROR: working tree is not the exact head $HEAD_SHA (ATLAS_PERF_BUCKET_ALLOW_DIRTY=1 to override)" >&2; exit 1
fi
MODEL="$(adb shell getprop ro.product.model | tr -cd '[:alnum:]_. -')"
API="$(adb shell getprop ro.build.version.sdk | tr -d '\r')"
FINGERPRINT="$(adb shell getprop ro.build.fingerprint | tr -d '\r')"
ZONE="$(adb shell getprop persist.sys.timezone | tr -d '\r')"
OUT="${ATLAS_PERF_BUCKET_OUT:-perf-bucket-evidence/$HEAD_SHA}"
mkdir -p "$OUT/raw"

declare -A SAVED_SCALE=()
for key in animator_duration_scale transition_animation_scale window_animation_scale; do
  SAVED_SCALE[$key]="$(adb shell settings get global "$key" | tr -d '\r')"
done

# Single shared Python validation & aggregation routine so retries and final aggregation
# enforce identical sample validity rules (same-PID, confirmed_by_ticket=none, direct
# event=startup phase=refresh elapsed_ns, distinct prototype metrics, completeness gate).
run_analyzer() {
  python3 -I - "$@" <<'PY'
import glob, os, re, sys

LINE = re.compile(r"^\s*(\d+\.\d+)\s+(?:\S+\s+)?\d+\s+\d+\s+[VDIWEF]\s+(ATLAS_PERF_A1|ATLAS_PERF_BUCKET)\s*:\s?(.*)$")
KV = re.compile(r'(\w+)=("[^"]*"|\S+)')

def parse_logcat(path):
    events = []
    with open(path, errors="replace") as fh:
        for raw in fh:
            m = LINE.match(raw.rstrip("\n"))
            if not m:
                continue
            msg = m.group(3)
            kv = dict((k, v.strip('"')) for k, v in KV.findall(msg))
            events.append((float(m.group(1)), m.group(2), msg, kv))
    return events

def pick(events, tag, predicate):
    for item in events:
        if item[1] == tag and predicate(item[2], item[3]):
            return item
    return None

def collect_diagnostic_lines(events, event_name, pid):
    prefix = f"event={event_name}_line "
    found = []
    for _, g, msg, kv in events:
        if g == "ATLAS_PERF_BUCKET" and msg.startswith(prefix):
            if pid is not None and kv.get("pid") not in (None, pid):
                continue
            idx = int(kv.get("idx", len(found)))
            marker = " text="
            pos = msg.find(marker)
            text = msg[pos + len(marker):] if pos >= 0 else msg
            found.append((idx, text))
    found.sort(key=lambda pair: pair[0])
    return "\n".join(text for _, text in found)

def missing_only_scrub(result):
    return result["status"] == "unmeasured" and result["reason"].startswith("scrub_")

def evaluate_sample(path, arm, mode):
    result = evaluate_events(path, arm, mode)
    if result["status"] in ("valid", "unsupported_counts") or missing_only_scrub(result):
        try:
            with open(path.removesuffix(".logcat.txt") + ".instrument-status.txt") as fh:
                status = fh.read().strip()
        except FileNotFoundError as error:
            result.update(status="unmeasured", reason=str(error))
            return result
        if status != "0":
            result.update(status="invalid", reason=f"instrumentation_failed_{status}")
    return result

def evaluate_events(path, arm, mode):
    ev = parse_logcat(path)
    # Identify the sample PID from the instrumentation-emitted events first, falling back to
    # ATLAS_PERF_A1 mode=cold / event=cached_draw if the process died before heap.finish().
    heap_any = pick(ev, "ATLAS_PERF_BUCKET", lambda msg, kv: msg.startswith(f"event=heap arm={arm} "))
    counts_any = pick(ev, "ATLAS_PERF_BUCKET", lambda msg, kv: msg.startswith("event=counts arm=prototype "))
    cold_any = pick(ev, "ATLAS_PERF_A1", lambda msg, kv: msg.startswith("mode=cold "))
    draw_any = pick(ev, "ATLAS_PERF_A1", lambda msg, kv: msg.startswith("event=cached_draw "))
    pid = None
    for candidate in (heap_any, counts_any, cold_any, draw_any):
        if candidate is not None and "pid" in candidate[3]:
            pid = candidate[3]["pid"]
            break

    result = {
        "path": path,
        "arm": arm,
        "mode": mode,
        "pid": pid,
        "status": "unmeasured",
        "reason": "no_sample_events",
        "cached_first_ms": None,
        "uncached_first_ms": None,
        "first_completed_by": None,
        "fresh_pub_ms": None,
        "counts_ms": None,
        "skeleton_pub_ms": None,
        "heap_mib": None,
        "scrub_ms": None,
        "release_ms": None,
        "scrub_completed_by": None,
        "unsupported_summary": None,
        "unsupported_full": None,
        "thumb_errors": [],
        "window_errors": [],
    }
    if pid is None:
        return result

    same_pid = [item for item in ev if item[3].get("pid") == pid]
    heap = pick(same_pid, "ATLAS_PERF_BUCKET", lambda msg, kv: msg.startswith(f"event=heap arm={arm} "))
    if heap and "sampled_peak_mib" in heap[3]:
        try:
            result["heap_mib"] = float(heap[3]["sampled_peak_mib"])
        except ValueError:
            pass

    for _, g, msg, kv in ev:
        if g == "ATLAS_PERF_BUCKET" and msg.startswith("event=thumb_decode_error "):
            result["thumb_errors"].append(msg)
        elif g == "ATLAS_PERF_BUCKET" and msg.startswith("event=window_query_error "):
            result["window_errors"].append(msg)

    if arm == "prototype":
        unsup_outcome = pick(same_pid, "ATLAS_PERF_BUCKET",
                             lambda msg, kv: msg.startswith("event=outcome arm=prototype ")
                             and kv.get("outcome") == "unsupported_counts")
        if unsup_outcome is not None:
            unsup_counts = pick(same_pid, "ATLAS_PERF_BUCKET",
                                lambda msg, kv: msg.startswith("event=counts arm=prototype ")
                                and kv.get("status") == "unsupported")
            summary = unsup_counts[3].get("diagnostic", "unsupported_counts") if unsup_counts else "unsupported_counts"
            full_diag = collect_diagnostic_lines(ev, "counts_diagnostic", pid) or summary
            result["status"] = "unsupported_counts"
            result["reason"] = "unsupported_counts"
            result["unsupported_summary"] = summary
            result["unsupported_full"] = full_diag
            return result

    scrub = pick(same_pid, "ATLAS_PERF_BUCKET", lambda msg, kv: msg.startswith(f"event=scrub arm={arm} "))
    if scrub is not None and scrub[3].get("outcome") == "ok" and scrub[3].get("destination_ok") == "1":
        by = scrub[3].get("completed_by")
        if by in ("metrics", "commit") and "grab_to_settled_ms" in scrub[3] and "release_to_settled_ms" in scrub[3]:
            grab_ms = float(scrub[3]["grab_to_settled_ms"])
            rel_ms = float(scrub[3]["release_to_settled_ms"])
            if grab_ms > 0.0:
                result["scrub_ms"] = grab_ms
                result["release_ms"] = rel_ms
                result["scrub_completed_by"] = by

    if arm == "current":
        cold = pick(same_pid, "ATLAS_PERF_A1",
                    lambda msg, kv: msg.startswith("mode=cold ")
                    and kv.get("cached") == "1" and kv.get("draw") == "grid" and kv.get("frame") == "completed")
        draw = pick(same_pid, "ATLAS_PERF_A1", lambda msg, kv: msg.startswith("event=cached_draw "))
        refresh = pick(same_pid, "ATLAS_PERF_A1",
                       lambda msg, kv: msg.startswith("event=startup ") and kv.get("phase") == "refresh")
        lost = pick(same_pid, "ATLAS_PERF_A1",
                    lambda msg, kv: msg.startswith("event=metrics_lost ")
                    and kv.get("mode") == "cold" and kv.get("completed_by") == "commit")
        if cold is None:
            result["status"] = "invalid" if (draw is None and refresh is not None) else "unmeasured"
            result["reason"] = "missing_cold_completed_frame"
            return result
        if draw is None:
            result["status"] = "invalid"
            result["reason"] = "missing_cached_draw"
            return result
        ticket = draw[3].get("confirmed_by_ticket", "")
        if ticket != "none":
            result["status"] = "invalid"
            result["reason"] = f"scan_confirmed_ticket_{ticket or 'unknown'}"
            return result
        first_ms = float(cold[3]["elapsed_ms"])
        if first_ms <= 0.0:
            result["status"] = "invalid"
            result["reason"] = f"non_positive_cold_elapsed_ms_{first_ms}"
            return result
        result["cached_first_ms"] = first_ms
        result["first_completed_by"] = "commit" if lost is not None else "metrics"

        if refresh is None or "elapsed_ns" not in refresh[3]:
            result["status"] = "unmeasured"
            result["reason"] = "missing_startup_refresh_elapsed_ns"
            return result
        refresh_ns = int(refresh[3]["elapsed_ns"])
        if refresh_ns < 0:
            result["status"] = "invalid"
            result["reason"] = f"negative_startup_refresh_ns_{refresh_ns}"
            return result
        result["fresh_pub_ms"] = refresh_ns / 1e6

        if result["heap_mib"] is None:
            result["status"] = "unmeasured"
            result["reason"] = "missing_heap"
            return result
        if result["scrub_ms"] is None:
            if scrub is not None and scrub[3].get("outcome") == "invalid":
                result["status"] = "invalid"
                result["reason"] = "scrub_" + scrub[3].get("reason", "invalid")
            else:
                result["status"] = "unmeasured"
                result["reason"] = "scrub_" + (scrub[3].get("reason", "missing") if scrub else "missing")
            return result

        result["status"] = "valid"
        result["reason"] = "ok"
        return result

    # arm == "prototype"
    counts = pick(same_pid, "ATLAS_PERF_BUCKET",
                  lambda msg, kv: msg.startswith("event=counts arm=prototype ")
                  and kv.get("status") == "ok" and kv.get("mode") == mode)
    skeleton = pick(same_pid, "ATLAS_PERF_BUCKET",
                    lambda msg, kv: msg.startswith("event=skeleton_publication arm=prototype "))
    first_uncached = pick(same_pid, "ATLAS_PERF_BUCKET",
                          lambda msg, kv: msg.startswith("event=first_uncached_photo_frame arm=prototype "))
    if counts is None or "ms" not in counts[3]:
        result["status"] = "unmeasured"
        result["reason"] = "missing_counts_ok"
        return result
    result["counts_ms"] = float(counts[3]["ms"])
    if skeleton is None or skeleton[3].get("coherent") != "1" or "ms" not in skeleton[3]:
        result["status"] = "invalid" if (skeleton is not None and skeleton[3].get("coherent") == "0") else "unmeasured"
        result["reason"] = "incoherent_or_missing_skeleton_publication"
        return result
    result["skeleton_pub_ms"] = float(skeleton[3]["ms"])
    if first_uncached is None or "ms" not in first_uncached[3] or first_uncached[3].get("completed_by") not in ("metrics", "commit"):
        result["status"] = "unmeasured"
        result["reason"] = "missing_first_uncached_photo_frame"
        return result
    uncached_ms = float(first_uncached[3]["ms"])
    if uncached_ms <= 0.0:
        result["status"] = "invalid"
        result["reason"] = f"non_positive_uncached_first_ms_{uncached_ms}"
        return result
    result["uncached_first_ms"] = uncached_ms
    result["first_completed_by"] = first_uncached[3]["completed_by"]

    if result["heap_mib"] is None:
        result["status"] = "unmeasured"
        result["reason"] = "missing_heap"
        return result
    if result["scrub_ms"] is None:
        if scrub is not None and scrub[3].get("outcome") == "invalid":
            result["status"] = "invalid"
            result["reason"] = "scrub_" + scrub[3].get("reason", "invalid")
        else:
            result["status"] = "unmeasured"
            result["reason"] = "scrub_" + (scrub[3].get("reason", "missing") if scrub else "missing")
        return result

    result["status"] = "valid"
    result["reason"] = "ok"
    return result

def stat(values):
    if not values:
        return "n=0"
    v = sorted(values)
    nr = lambda p: v[min(len(v) - 1, max(0, -(-len(v) * p // 100) - 1))]
    return "n=%d p50=%.1f p90=%.1f min=%.1f max=%.1f" % (len(v), nr(50), nr(90), v[0], v[-1])

cmd = sys.argv[1]
if cmd == "validate":
    path, arm, mode = sys.argv[2], sys.argv[3], sys.argv[4]
    res = evaluate_sample(path, arm, mode)
    print(f"status={res['status']} reason={res['reason']} pid={res['pid']}")
    if res["status"] == "valid":
        sys.exit(0)
    if res["status"] == "unsupported_counts":
        sys.exit(2)
    sys.exit(1)

if cmd == "aggregate":
    out, head, model, api, rows, required = sys.argv[2], sys.argv[3], sys.argv[4], sys.argv[5], sys.argv[6], int(sys.argv[7])
    series = {}
    for path in sorted(glob.glob(os.path.join(out, "raw", "sample-*.logcat.txt"))):
        m = re.search(r"sample-(current|prototype)-([^-]+)-(\d+)\.logcat\.txt$", path)
        if not m:
            continue
        arm, mode, idx = m.group(1), m.group(2), int(m.group(3))
        label = f"{arm}-{mode}"
        s = series.setdefault(label, {
            "arm": arm, "mode": mode, "valid": 0, "attempts": 0,
            "cached_first": [], "uncached_first": [], "fresh_pub": [],
            "counts": [], "skeleton_pub": [], "heap": [], "scrub": [], "release": [],
            "by": {}, "scrub_by": {}, "invalid": [], "unmeasured": [],
            "unsupported": [], "thumb_errors": 0, "window_errors": 0,
        })
        res = evaluate_sample(path, arm, mode)
        s["attempts"] += 1
        s["thumb_errors"] += len(res["thumb_errors"])
        s["window_errors"] += len(res["window_errors"])
        if res["status"] == "valid":
            s["valid"] += 1
        if res["status"] == "valid" or missing_only_scrub(res):
            if res["cached_first_ms"] is not None:
                s["cached_first"].append(res["cached_first_ms"])
            if res["uncached_first_ms"] is not None:
                s["uncached_first"].append(res["uncached_first_ms"])
            if res["fresh_pub_ms"] is not None:
                s["fresh_pub"].append(res["fresh_pub_ms"])
            if res["counts_ms"] is not None:
                s["counts"].append(res["counts_ms"])
            if res["skeleton_pub_ms"] is not None:
                s["skeleton_pub"].append(res["skeleton_pub_ms"])
            if res["heap_mib"] is not None:
                s["heap"].append(res["heap_mib"])
            if res["scrub_ms"] is not None:
                s["scrub"].append(res["scrub_ms"])
                s["release"].append(res["release_ms"])
            if res["first_completed_by"]:
                s["by"][res["first_completed_by"]] = s["by"].get(res["first_completed_by"], 0) + 1
            if res["scrub_completed_by"]:
                s["scrub_by"][res["scrub_completed_by"]] = s["scrub_by"].get(res["scrub_completed_by"], 0) + 1
        if res["status"] == "unsupported_counts":
            s["unsupported"].append((idx, res["unsupported_summary"], res["unsupported_full"]))
        elif res["status"] == "invalid":
            s["invalid"].append(f"#{idx}:{res['reason']}")
        elif res["status"] == "unmeasured":
            s["unmeasured"].append(f"#{idx}:{res['reason']}")

    shortfalls = []
    cur = series.get("current-none")
    if cur is None or cur["valid"] < required:
        shortfalls.append(f"current-none: valid={cur['valid'] if cur else 0}/{required}")
    grp = series.get("prototype-grouped")
    proj = series.get("prototype-projection_scan")
    if grp is None:
        shortfalls.append(f"prototype-grouped: valid=0/{required} (not run)")
    elif grp["unsupported"]:
        if proj is None or proj["valid"] < required:
            shortfalls.append(
                f"prototype-projection_scan (fallback after grouped unsupported): valid={proj['valid'] if proj else 0}/{required}"
            )
    elif grp["valid"] < required:
        shortfalls.append(f"prototype-grouped: valid={grp['valid']}/{required}")

    lines = [
        "# PERF-BUCKET results", "",
        "head `%s`, emulator `%s` API %s, %s synthetic MediaStore rows, UTC months, newest first, required valid samples=%d."
        % (head, model, api, rows, required),
        "Each metric includes successful measurements even when only the scrub was unmeasured. Only complete samples count toward the target.",
        "Emulator numbers are relative; S24+ performance is unverified.", "",
    ]
    if shortfalls:
        lines += [
            "## INCOMPLETE COMPARISON", "",
            "Required valid sample count was NOT met:",
            *[f"- {item}" for item in shortfalls], "",
        ]

    for label, s in sorted(series.items()):
        is_current = s["arm"] == "current"
        cached_cell = stat(s["cached_first"]) if is_current else "N/A (prototype has no cached catalogue)"
        uncached_cell = "N/A (current starts from cached catalogue)" if is_current else stat(s["uncached_first"])
        fresh_pub_cell = stat(s["fresh_pub"]) if is_current else "N/A (prototype never materialises full catalogue)"
        counts_cell = "N/A (current loads full catalogue)" if is_current else stat(s["counts"])
        skeleton_cell = "N/A (current loads full catalogue)" if is_current else stat(s["skeleton_pub"])
        lines += [
            f"## {label}", "",
            "| metric | unit | stats |",
            "|---|---|---|",
            f"| process start -> first completed cached photo frame | ms | {cached_cell} |",
            f"| process start -> first completed uncached photo frame (counts + first window) | ms | {uncached_cell} |",
            f"| process start -> fresh full-catalogue publication | ms | {fresh_pub_cell} |",
            f"| process start -> counts readiness ({s['mode']}) | ms | {counts_cell} |",
            f"| process start -> coherent counts skeleton published (version+generation checked, 0 rows) | ms | {skeleton_cell} |",
            f"| sampled peak Java heap (2 ms sampler, whole sample) | MiB | {stat(s['heap'])} |",
            f"| scrub-handle grab -> settled decoded frame 10 years back | ms | {stat(s['scrub'])} |",
            f"| scrub release -> settled decoded frame | ms | {stat(s['release'])} |", "",
            "valid=%d/%d, attempts=%d, first-frame completed_by=%s, scrub completed_by=%s, invalid=%s, unmeasured=%s, thumb_errors=%d, window_errors=%d"
            % (s["valid"], required, s["attempts"], s["by"], s["scrub_by"], s["invalid"], s["unmeasured"],
               s["thumb_errors"], s["window_errors"]),
        ]
        if s["unsupported"]:
            idx, summary, full_diag = s["unsupported"][0]
            lines += [
                f"grouped counts UNSUPPORTED (attempt #{idx}): `{summary}`",
                "",
                "```text",
                full_diag,
                "```",
            ]
        lines.append("")

    lines += [
        "Metric definitions:",
        "- `first completed cached photo frame` (current only): production `ATLAS_PERF_A1 mode=cold` with `confirmed_by_ticket=none` (cache-served, not scan-confirmed).",
        "- `fresh full-catalogue publication` (current only): same-PID `ATLAS_PERF_A1 event=startup phase=refresh elapsed_ns` directly (independent of logcat clock and commit-fallback delay).",
        "- `first completed uncached photo frame` / `counts readiness` / `coherent counts skeleton published` (prototype only): distinct prototype milestones without a cached catalogue or full-catalogue scan.",
        "- `scrub-handle grab -> settled decoded frame`: actual drawn frame with decoded destination tiles (`TileImageProbe` in current, `drawWithContent` in prototype) matched by exact `VSYNC_TIMESTAMP` or same-draw `commit` fallback.",
        "Raw evidence: `raw/` beside this file (per-sample logcat, instrumentation output, fixture checks, cleanup).",
    ]
    out_md = os.path.join(out, "results.md")
    with open(out_md, "w") as fh:
        fh.write("\n".join(lines) + "\n")
    print("\n".join(lines))
    sys.exit(1 if shortfalls else 0)

raise SystemExit(f"Unknown analyzer command: {cmd}")
PY
}

generate_250k_fixture_tar() {
  local dest="$1"
  python3 -I - "$dest" "$ROWS" <<'PY'
import base64, io, struct, sys, tarfile, time

dest, count = sys.argv[1], int(sys.argv[2])
FOLDER = "ATLAS-PerfA1A"
PREFIX = "IMG_PERFA1A_"
MEDIA_RW = 1023
NEWEST_SEC = 1_700_000_000
SPAN_DAYS = 4_380

# Exact six fixture dimensions from PerfA1CachedFirstFrameBenchmarkTest.fixtureShapes:
# 96x160, 160x96, 96x96, 72x192, 192x72, 128x96.
SHAPES = [base64.b64decode(b) for b in (
    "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",
)]

def exif_segment(stamp: str) -> bytes:
    date = stamp.encode("ascii") + b"\0"
    offset = b"+00:00\0"
    exif_ifd = 8 + 2 + 12 + 4
    values = exif_ifd + 2 + 2 * 12 + 4
    tiff = struct.pack("<2sHI", b"II", 42, 8)
    tiff += struct.pack("<HHHIII", 1, 0x8769, 4, 1, exif_ifd, 0)
    tiff += struct.pack("<H", 2)
    tiff += struct.pack("<HHII", 0x9003, 2, len(date), values)
    tiff += struct.pack("<HHII", 0x9011, 2, len(offset), values + len(date))
    tiff += struct.pack("<I", 0) + date + offset
    body = b"Exif\0\0" + tiff
    return b"\xff\xe1" + struct.pack(">H", len(body) + 2) + body

exif_cache = {}
with tarfile.open(dest, "w:gz", format=tarfile.USTAR_FORMAT, compresslevel=1) as tar:
    folder = tarfile.TarInfo(FOLDER)
    folder.type, folder.mode, folder.uid, folder.gid = tarfile.DIRTYPE, 0o775, MEDIA_RW, MEDIA_RW
    tar.addfile(folder)
    for index in range(1, count + 1):
        taken_sec = NEWEST_SEC - ((index - 1) * SPAN_DAYS // count) * 86_400
        seg = exif_cache.get(taken_sec)
        if seg is None:
            seg = exif_segment(time.strftime("%Y:%m:%d %H:%M:%S", time.gmtime(taken_sec)))
            exif_cache[taken_sec] = seg
        base = SHAPES[(index - 1) % len(SHAPES)]
        data = base[:2] + seg + base[2:]
        entry = tarfile.TarInfo(f"{FOLDER}/{PREFIX}{index}.jpg")
        entry.size, entry.mtime, entry.mode = len(data), taken_sec, 0o664
        entry.uid = entry.gid = MEDIA_RW
        tar.addfile(entry, io.BytesIO(data))
print(f"PERF_BUCKET generated_tar={dest} files={count} distinct_days={len(exif_cache)}")
PY
}

instrument_ok() {
  grep -Fq 'OK (1 test)' "$1" &&
    [[ "$(tr -d '\r' <"$1" | grep -Fxc 'INSTRUMENTATION_STATUS_CODE: 0' || true)" == "1" ]]
}

# instr <record name> <test class> <method> <arg> <value> ... ; the record keeps the raw output.
instr() {
  local record="$1" class="$2" method="$3"; shift 3
  local -a extra=()
  while (( $# >= 2 )); do extra+=(-e "$1" "$2"); shift 2; done
  local status=0
  echo "PERF_BUCKET phase=$record event=begin"
  timeout 7200 adb shell am instrument -w -r -e atlasPerfA1FixtureCount "$ROWS" \
    -e atlasPerfA1FixtureLayout bucket "${extra[@]}" \
    -e class "nl.atlas.gallery.$class#$method" "$RUNNER" > "$OUT/raw/$record.instrument.txt" 2>&1 || status=$?
  echo "PERF_BUCKET phase=$record event=end exit=$status"
  if [[ "$status" != "0" ]] || ! instrument_ok "$OUT/raw/$record.instrument.txt"; then
    cat "$OUT/raw/$record.instrument.txt"
    echo "ERROR: $record did not pass, or its test was skipped" >&2
    return 1
  fi
}

seed_preseeded() {
  instr "$1" PerfA1CachedFirstFrameBenchmarkTest seedCachedPicturesOutsideTimedWindow \
    atlasPerfA1Phase seed atlasPerfA1Preseeded 1
}
seed_cache() {
  instr "$1" PerfA1CachedFirstFrameBenchmarkTest seedCachedPicturesOutsideTimedWindow \
    atlasPerfA1Phase seed
}
verify() {
  adb logcat -c || true
  instr "$1" PerfBucketBenchmarkTest verifyFixtureDatesIdentitiesCacheAndGrants \
    atlasPerfBucketPhase verify atlasPerfA1Phase none
  adb logcat -d -v threadtime -v epoch -s ATLAS_PERF_BUCKET:I | grep "event=fixture_verified" > "$OUT/raw/$1.fixture.txt" || true
  [[ -s "$OUT/raw/$1.fixture.txt" ]] || { echo "ERROR: no fixture_verified evidence for $1" >&2; return 1; }
}

finish() {
  local status="$?"
  trap - EXIT
  if [[ -n "$FIXTURE_TAR" && -f "$FIXTURE_TAR" ]]; then
    rm -f "$FIXTURE_TAR" || true
  fi
  if [[ "$OWNED_DIR" == "1" ]]; then
    # Remove ONLY files matching our synthetic prefix inside our owned folder, then rmdir
    # (which refuses if any foreign file exists), and rescan MediaProvider cleanly.
    # Android toybox `find -exec ... +` hits E2BIG ("Argument list too long") on 250k files
    # (run 52630859800 left 247,801 files on disk); use `find -delete` (in-process unlink,
    # zero execve/ARG_MAX) with a bounded `xargs -n 200` fallback if `-delete` is unavailable.
    adb shell "if [ -d '$FIXTURE_DIR' ]; then (find '$FIXTURE_DIR' -maxdepth 1 -type f -name 'IMG_PERFA1A_*' -delete || find '$FIXTURE_DIR' -maxdepth 1 -type f -name 'IMG_PERFA1A_*' -print0 | xargs -0 -r -n 200 rm -f) && rmdir '$FIXTURE_DIR'; fi" \
      > "$OUT/raw/cleanup.host-fs.txt" 2>&1 || status=1
    adb shell content call --uri content://media/ --method scan_volume --arg external_primary \
      >> "$OUT/raw/cleanup.host-fs.txt" 2>&1 || status=1
  fi
  if [[ "$SEEDED" == "1" ]] && adb shell "[ -f '/data/user/0/$PKG/no_backup/atlas-perf-a1-enabled' ]"; then
    # Unconditional when the ownership marker was created: verifies zero owned rows remain.
    instr cleanup PerfA1CachedFirstFrameBenchmarkTest cleanupOnlyPerfA1Fixture atlasPerfA1Phase cleanup \
      || status=1
    adb logcat -d -v threadtime -v epoch -s ATLAS_PERF_A1_FIXTURE:I > "$OUT/raw/cleanup.fixture-logcat.txt" 2>&1 || true
  fi
  adb shell pm clear "$PKG" >/dev/null || status=1
  for key in "${!SAVED_SCALE[@]}"; do
    if [[ "${SAVED_SCALE[$key]}" == "null" || -z "${SAVED_SCALE[$key]}" ]]; then
      adb shell settings delete global "$key" >/dev/null || true
    else
      adb shell settings put global "$key" "${SAVED_SCALE[$key]}" >/dev/null || true
    fi
  done
  [[ "$status" == "0" ]] && echo "PASS: PERF-BUCKET comparison done, fixture removed" \
    || echo "FAIL: PERF-BUCKET exited $status (cleanup attempted)" >&2
  exit "$status"
}
trap finish EXIT

if [[ "${ATLAS_PERF_BUCKET_SKIP_BUILD:-0}" != "1" ]]; then
  GRADLE_ARGS=(:app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --stacktrace)
  if [[ -f "$PWD/scripts/ci/central-mirror.init.gradle" ]]; then
    GRADLE_ARGS=(--init-script "$PWD/scripts/ci/central-mirror.init.gradle" "${GRADLE_ARGS[@]}")
  fi
  gradle "${GRADLE_ARGS[@]}"
fi
adb logcat -G 16M || true
adb root >/dev/null
adb wait-for-device
[[ "$(adb shell id -u | tr -d '\r')" == "0" ]] || {
  echo "ERROR: PERF-BUCKET 250k fixture unpack requires an emulator image with adb root (row-by-row MediaStore insert of 250k rows exceeds 2 h)" >&2
  exit 1
}

adb install -r "$NEW" >/dev/null
adb install -r "$TEST" >/dev/null
# A fling and the handle need real animations; the emulator may have them off.
for key in animator_duration_scale transition_animation_scale window_animation_scale; do
  adb shell settings put global "$key" 1
done

adb shell pm clear "$PKG" >/dev/null
adb shell pm grant "$PKG" android.permission.READ_MEDIA_IMAGES
adb shell pm grant "$PKG" android.permission.READ_MEDIA_VIDEO
{
  echo "head=$HEAD_SHA"; echo "emulator=$MODEL api=$API zone=$ZONE"; echo "fingerprint=$FINGERPRINT"
  echo "fixture_rows=$ROWS samples=$SAMPLES invocation=bash scripts/run_perf_bucket_emulator.sh"
} > "$OUT/environment.txt"

# Refuse preexisting files in the fixture folder before unpacking.
if adb shell "[ -e '$FIXTURE_DIR' ]"; then
  echo "ERROR: $FIXTURE_DIR already exists on emulator; refusing to overwrite or claim preexisting files" >&2
  exit 1
fi

FIXTURE_TAR="$(mktemp "${TMPDIR:-/tmp}/perf-bucket-250k-XXXXXX.tar.gz")"
seed_started="$SECONDS"
generate_250k_fixture_tar "$FIXTURE_TAR" > "$OUT/raw/seed-generate.txt" 2>&1
adb push "$FIXTURE_TAR" /data/local/tmp/perf-bucket-250k.tar.gz >> "$OUT/raw/seed-generate.txt" 2>&1
rm -f "$FIXTURE_TAR"
FIXTURE_TAR=""
OWNED_DIR=1
{
  adb shell df -h /data
  adb shell df -i /data
  adb shell "mkdir -p /data/media/0/Pictures && cd /data/media/0/Pictures &&
    tar -xzf /data/local/tmp/perf-bucket-250k.tar.gz && rm -f /data/local/tmp/perf-bucket-250k.tar.gz &&
    chown -R media_rw:media_rw '$FIXTURE_DIR' &&
    ls '$FIXTURE_DIR' | wc -l"
  printf 'unpacked_after_s=%s\n' "$((SECONDS - seed_started))"
  adb shell content call --uri content://media/ --method scan_volume --arg external_primary
  printf 'scanned_after_s=%s\n' "$((SECONDS - seed_started))"
  adb shell df -h /data
} > "$OUT/raw/seed-unpack.txt" 2>&1
cat "$OUT/raw/seed-unpack.txt"

SEEDED=1
seed_preseeded seed-initial
verify verify-before

GROUPED_UNSUPPORTED=0
# run_arm <arm> <counts mode> : SAMPLES valid cold samples, each a new process.
run_arm() {
  local arm="$1" mode="$2" method valid=0 attempts=0 label="$1-$2" rc=0 verdict=""
  case "$arm" in
    current) method=currentTimelineColdAndScrub ;;
    prototype) method=prototypeColdAndScrub ;;
  esac
  while (( valid < SAMPLES )); do
    attempts=$(( attempts + 1 ))
    (( attempts <= SAMPLES + MAX_RETRIES )) || { echo "PERF_BUCKET arm=$label gave_up_after=$((attempts - 1)) valid=$valid/$SAMPLES"; break; }
    seed_cache "seed-$label-$attempts"
    adb shell am force-stop "$PKG"
    adb shell cmd statusbar collapse
    adb logcat -c || true
    sleep 2
    rc=0
    instr "sample-$label-$attempts" PerfBucketBenchmarkTest "$method" \
      atlasPerfBucketPhase "${arm}" atlasPerfA1Phase none atlasPerfBucketCounts "$mode" || rc=$?
    printf '%s\n' "$rc" > "$OUT/raw/sample-$label-$attempts.instrument-status.txt"
    adb logcat -d -v threadtime -v epoch -s ATLAS_PERF_A1:I ATLAS_PERF_BUCKET:I \
      > "$OUT/raw/sample-$label-$attempts.logcat.txt" 2>&1 || true
    rc=0
    verdict="$(run_analyzer validate "$OUT/raw/sample-$label-$attempts.logcat.txt" "$arm" "$mode")" || rc=$?
    if [[ "$rc" == "0" ]]; then
      valid=$(( valid + 1 ))
      echo "PERF_BUCKET arm=$label attempt=$attempts valid=$valid/$SAMPLES ($verdict)"
    elif [[ "$rc" == "2" ]]; then
      echo "PERF_BUCKET arm=$label attempt=$attempts outcome=unsupported_counts ($verdict)"
      if [[ "$arm" == "prototype" && "$mode" == "grouped" ]]; then
        GROUPED_UNSUPPORTED=1
      fi
      break
    else
      echo "PERF_BUCKET arm=$label attempt=$attempts outcome=invalid_or_unmeasured ($verdict; kept in raw evidence and counted in table)"
    fi
  done
  verify "verify-after-$label"
}

run_arm current none
run_arm prototype grouped
if [[ "$GROUPED_UNSUPPORTED" == "1" ]]; then
  echo "PERF_BUCKET grouped query unsupported by this provider; measuring the labelled projection_scan alternative"
  run_arm prototype projection_scan
fi

run_analyzer aggregate "$OUT" "$HEAD_SHA" "$MODEL" "$API" "$ROWS" "$SAMPLES"
