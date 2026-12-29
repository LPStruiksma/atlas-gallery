#!/usr/bin/env bash
# PERF-BUCKET (#591): current Pictures timeline vs a test-only counts-first prototype, on the
# same 250,000-row synthetic MediaStore fixture. Run from the repository root:
#
#   bash scripts/run_perf_bucket_emulator.sh
#
# Opt-in and emulator-only. It refuses unless exactly one device is attached and that device
# is an emulator (ro.kernel.qemu=1). The fixture (Pictures/ATLAS-PerfA1A/IMG_PERFA1A_*) is
# seeded and removed by PerfA1CachedFirstFrameBenchmarkTest, which checks ownership and only
# touches rows it generated; cleanup runs on every exit path.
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

SEEDED=0
declare -A SAVED_SCALE=()
for key in animator_duration_scale transition_animation_scale window_animation_scale; do
  SAVED_SCALE[$key]="$(adb shell settings get global "$key" | tr -d '\r')"
done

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
  timeout 7200 adb shell am instrument -w -r -e atlasPerfA1FixtureCount "$ROWS" "${extra[@]}" \
    -e class "nl.atlas.gallery.$class#$method" "$RUNNER" > "$OUT/raw/$record.instrument.txt" 2>&1 || status=$?
  echo "PERF_BUCKET phase=$record event=end exit=$status"
  if [[ "$status" != "0" ]] || ! instrument_ok "$OUT/raw/$record.instrument.txt"; then
    cat "$OUT/raw/$record.instrument.txt"
    echo "ERROR: $record did not pass, or its test was skipped" >&2
    return 1
  fi
}

seed()   { instr "$1" PerfA1CachedFirstFrameBenchmarkTest seedCachedPicturesOutsideTimedWindow atlasPerfA1Phase seed; }
verify() {
  instr "$1" PerfBucketBenchmarkTest verifyFixtureDatesIdentitiesCacheAndGrants atlasPerfBucketPhase verify atlasPerfA1Phase none
  adb logcat -d -v threadtime -v epoch -s ATLAS_PERF_BUCKET:I | grep "event=fixture_verified" > "$OUT/raw/$1.fixture.txt" || true
  [[ -s "$OUT/raw/$1.fixture.txt" ]] || { echo "ERROR: no fixture_verified evidence for $1" >&2; return 1; }
}

finish() {
  local status="$?"
  trap - EXIT
  if [[ "$SEEDED" == "1" ]]; then
    # Unconditional, and only the generated fixture: the test refuses without its own marker.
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
  gradle :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --stacktrace
fi
adb logcat -G 16M || true
adb install -r "$NEW" >/dev/null
adb install -r "$TEST" >/dev/null
# A fling and the handle need real animations; the emulator may have them off.
for key in animator_duration_scale transition_animation_scale window_animation_scale; do
  adb shell settings put global "$key" 1
done

adb shell pm clear "$PKG" >/dev/null
adb shell pm grant "$PKG" android.permission.READ_MEDIA_IMAGES
adb shell pm grant "$PKG" android.permission.READ_MEDIA_VIDEO
SEEDED=1
{
  echo "head=$HEAD_SHA"; echo "emulator=$MODEL api=$API zone=$ZONE"; echo "fingerprint=$FINGERPRINT"
  echo "fixture_rows=$ROWS samples=$SAMPLES invocation=bash scripts/run_perf_bucket_emulator.sh"
} > "$OUT/environment.txt"

seed seed-initial
verify verify-before

# run_arm <arm> <counts mode> : SAMPLES valid cold samples, each a new process.
run_arm() {
  local arm="$1" mode="$2" method valid=0 attempts=0 label="$1-$2"
  case "$arm" in
    current) method=currentTimelineColdAndScrub ;;
    prototype) method=prototypeColdAndScrub ;;
  esac
  while (( valid < SAMPLES )); do
    attempts=$(( attempts + 1 ))
    (( attempts <= SAMPLES + MAX_RETRIES )) || { echo "PERF_BUCKET arm=$label gave_up_after=$attempts"; break; }
    seed "seed-$label-$attempts"
    adb shell am force-stop "$PKG"
    adb logcat -c || true
    sleep 2
    instr "sample-$label-$attempts" PerfBucketBenchmarkTest "$method" \
      atlasPerfBucketPhase "${arm}" atlasPerfA1Phase none atlasPerfBucketCounts "$mode"
    adb logcat -d -v threadtime -v epoch -s ATLAS_PERF_A1:I ATLAS_PERF_BUCKET:I \
      > "$OUT/raw/sample-$label-$attempts.logcat.txt" 2>&1 || true
    if python3 -I - "$OUT/raw/sample-$label-$attempts.logcat.txt" "$arm" <<'PY'
import re, sys
text = open(sys.argv[1], errors="replace").read()
arm = sys.argv[2]
cold = re.search(r"mode=cold pid=\d+ elapsed_ms=", text) is not None
first = re.search(r"event=first_photo_frame arm=prototype pid=\d+ ms=", text) is not None
unsupported = "outcome=unsupported_counts" in text
scrub = re.search(r"event=scrub arm=%s pid=\d+ outcome=ok" % arm, text) is not None
ok = unsupported or ((cold if arm == "current" else first) and scrub)
sys.exit(0 if ok else 1)
PY
    then valid=$(( valid + 1 )); echo "PERF_BUCKET arm=$label attempt=$attempts valid=$valid/$SAMPLES"
    else echo "PERF_BUCKET arm=$label attempt=$attempts outcome=invalid_or_unmeasured (kept in raw evidence, not retried silently: counted in the table)"; fi
    # An unsupported grouped query is the same answer every time: one sample says it.
    if grep -q "outcome=unsupported_counts" "$OUT/raw/sample-$label-$attempts.logcat.txt"; then break; fi
  done
  verify "verify-after-$label"
}

run_arm current none
run_arm prototype grouped
if grep -q "outcome=unsupported_counts" "$OUT"/raw/sample-prototype-grouped-*.logcat.txt; then
  echo "PERF_BUCKET grouped query unsupported by this provider; measuring the labelled projection_scan alternative"
  run_arm prototype projection_scan
fi

python3 -I - "$OUT" "$HEAD_SHA" "$MODEL" "$API" "$ROWS" <<'PY'
import glob, re, statistics, sys
out, head, model, api, rows = sys.argv[1:6]
LINE = re.compile(r"^(\d+\.\d+)\s+\d+\s+\d+\s+[VDIWEF]\s+(ATLAS_PERF_A1|ATLAS_PERF_BUCKET)\s*:\s?(.*)$")
KV = re.compile(r'(\w+)=("[^"]*"|\S+)')

def parse(path):
    events = []
    for raw in open(path, errors="replace"):
        m = LINE.match(raw.rstrip("\n"))
        if m:
            events.append((float(m.group(1)), m.group(2), m.group(3), dict((k, v.strip('"')) for k, v in KV.findall(m.group(3)))))
    return events

def pick(events, tag, startswith):
    return next(((t, kv) for t, g, msg, kv in events if g == tag and msg.startswith(startswith)), None)

def stat(values):
    if not values: return "n=0"
    v = sorted(values)
    nr = lambda p: v[min(len(v) - 1, max(0, -(-len(v) * p // 100) - 1))]
    return "n=%d p50=%.1f p90=%.1f min=%.1f max=%.1f" % (len(v), nr(50), nr(90), v[0], v[-1])

series = {}
for path in sorted(glob.glob(out + "/raw/sample-*.logcat.txt")):
    name = re.search(r"sample-(.*)-(\d+)\.logcat\.txt", path)
    label, idx = name.group(1), int(name.group(2))
    ev = parse(path)
    s = series.setdefault(label, {"first": [], "counts": [], "pub": [], "heap": [], "scrub": [], "release": [],
                                  "by": {}, "scrub_by": {}, "invalid": [], "unmeasured": [], "unsupported": [], "attempts": 0})
    s["attempts"] += 1
    for _, g, msg, kv in ev:
        if g == "ATLAS_PERF_BUCKET" and "outcome=unsupported_counts" in msg:
            diag = next((k["diagnostic"] for _, gg, m, k in ev if "status=unsupported" in m), "?")
            s["unsupported"].append(diag)
    heap = pick(ev, "ATLAS_PERF_BUCKET", "event=heap")
    arm = "prototype" if label.startswith("prototype") else "current"
    if arm == "current":
        cold = pick(ev, "ATLAS_PERF_A1", "mode=cold")
        ref = pick(ev, "ATLAS_PERF_A1", "event=refreshed")
        draw = pick(ev, "ATLAS_PERF_A1", "event=cached_draw")
        lost = pick(ev, "ATLAS_PERF_A1", "event=metrics_lost") is not None
        if cold is None:
            (s["invalid"] if draw is None and ref else s["unmeasured"]).append(idx)
        elif draw and draw[1].get("confirmed_by_ticket", "none") != "none":
            s["invalid"].append(idx)
        else:
            ms = float(cold[1]["elapsed_ms"])
            s["first"].append(ms)
            s["by"]["commit" if lost else "metrics"] = s["by"].get("commit" if lost else "metrics", 0) + (1)
            if ref: s["pub"].append(ms + (ref[0] - cold[0]) * 1000.0)
    else:
        c = pick(ev, "ATLAS_PERF_BUCKET", "event=counts")
        p = pick(ev, "ATLAS_PERF_BUCKET", "event=publication")
        f = pick(ev, "ATLAS_PERF_BUCKET", "event=first_photo_frame")
        if c and c[1].get("status") == "ok":
            s["counts"].append(float(c[1]["ms"]))
            if p: s["pub"].append(float(p[1]["ms"]))
            if f and "ms" in f[1]:
                s["first"].append(float(f[1]["ms"]))
                s["by"][f[1]["completed_by"]] = s["by"].get(f[1]["completed_by"], 0) + 1
            else:
                s["unmeasured"].append(idx)
    if heap: s["heap"].append(float(heap[1]["sampled_peak_mib"]))
    sc = pick(ev, "ATLAS_PERF_BUCKET", "event=scrub arm=%s" % arm)
    if sc and sc[1].get("outcome") == "ok":
        s["scrub"].append(float(sc[1]["grab_to_settled_ms"]))
        s["release"].append(float(sc[1]["release_to_settled_ms"]))
        s["scrub_by"][sc[1]["completed_by"]] = s["scrub_by"].get(sc[1]["completed_by"], 0) + 1
    elif sc:
        s["unmeasured"].append(idx)

lines = ["# PERF-BUCKET results", "",
         "head `%s`, emulator `%s` API %s, %s synthetic MediaStore rows, UTC months, newest first." % (head, model, api, rows),
         "Emulator numbers are relative; S24+ performance is unverified.", ""]
for label, s in sorted(series.items()):
    lines += ["## %s" % label, "",
              "| metric | unit | stats |", "|---|---|---|",
              "| process start -> first completed cached photo frame | ms | %s |" % stat(s["first"]),
              "| counts readiness (grouped counts returned) | ms | %s |" % stat(s["counts"]),
              "| process start -> fresh catalogue publication | ms | %s |" % stat(s["pub"]),
              "| sampled peak Java heap (2 ms sampler, whole sample) | MiB | %s |" % stat(s["heap"]),
              "| scrub-handle grab -> settled frame 10 years back | ms | %s |" % stat(s["scrub"]),
              "| scrub release -> settled frame | ms | %s |" % stat(s["release"]), "",
              "attempts=%d, first-frame completed_by=%s, scrub completed_by=%s, invalid attempts=%s, unmeasured=%s" % (
                  s["attempts"], s["by"], s["scrub_by"], s["invalid"], s["unmeasured"])]
    if s["unsupported"]:
        lines.append("grouped counts UNSUPPORTED, provider diagnostic: `%s`" % s["unsupported"][0])
    lines.append("")
lines += ["Fresh publication: current = the app's `event=refreshed` (full catalogue published), timed from its "
          "logcat time against the cold-frame line. Prototype = counts validated against MediaStore "
          "version+generation and published; it never loads the full catalogue, so the two are not the same work.",
          "Raw evidence: `raw/` beside this file (per-sample logcat, instrumentation output, fixture checks, cleanup)."]
open(out + "/results.md", "w").write("\n".join(lines) + "\n")
print("\n".join(lines))
PY
