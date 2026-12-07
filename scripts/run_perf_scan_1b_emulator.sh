#!/usr/bin/env bash
# #1557: explicit standalone benchmark, never invoked by routine PR CI.
# This script only runs on a disposable GitHub-hosted emulator.
set -euo pipefail

EVIDENCE="${ATLAS_SCAN1B_EVIDENCE_DIR:-$PWD/ui-evidence/perf-scan-1b}"
mkdir -p "$EVIDENCE"
PKG=nl.atlas.gallery
RUNNER=nl.atlas.gallery.test/androidx.test.runner.AndroidJUnitRunner
CLASS=nl.atlas.gallery.PerfScan1bMediaStoreBenchmarkTest

{
  printf 'candidate_sha=%s\n' "$(git rev-parse HEAD)"
  printf 'run=%s/%s/actions/runs/%s\n' "${GITHUB_SERVER_URL:-}" "${GITHUB_REPOSITORY:-}" "${GITHUB_RUN_ID:-}"
  printf 'attempt=%s\n' "${GITHUB_RUN_ATTEMPT:-}"
} | tee "$EVIDENCE/identity.txt"

[[ "${GITHUB_ACTIONS:-}" == "true" ]] || { echo "Refusing non-GitHub execution"; exit 1; }
[[ "$(adb devices | awk '$2 == "device" { n++ } END { print n+0 }')" == "1" ]] ||
  { echo "Refusing ambiguous device set"; exit 1; }
[[ "$(adb devices | awk '/^emulator-[0-9]+[[:space:]]+device$/ { n++ } END { print n+0 }')" == "1" ]] ||
  { echo "Refusing handset"; exit 1; }
{
  printf 'build_fingerprint=%s\n' "$(adb shell getprop ro.build.fingerprint | tr -d '\r')"
  printf 'api=%s\n' "$(adb shell getprop ro.build.version.sdk | tr -d '\r')"
} | tee -a "$EVIDENCE/identity.txt"
[[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == "1" ]] ||
  { echo "Refusing non-emulator"; exit 1; }
[[ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" == "35" ]] ||
  { echo "API 35 required"; exit 1; }

finish() {
  local original="$?"
  trap - EXIT
  adb logcat -d -v threadtime -s ATLAS_SCAN:I ATLAS_SCAN1B:I >"$EVIDENCE/scan-logcat.txt" 2>&1 || true
  adb logcat -d -b crash -v threadtime >"$EVIDENCE/crash-logcat.txt" 2>&1 || true
  adb shell dumpsys media.metrics >"$EVIDENCE/media-metrics.txt" 2>&1 || true
  printf 'benchmark_exit=%s\n' "$original" | tee -a "$EVIDENCE/identity.txt"
  # The hosted emulator dies with the CI job. Never delete an arbitrary volume.
  exit "$original"
}
trap finish EXIT

# Detached, isolated APKs: no app launch or owner media is involved.
gradle --init-script "$PWD/scripts/ci/central-mirror.init.gradle" \
  :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --stacktrace \
  >"$EVIDENCE/gradle-build.txt" 2>&1 || {
    cat "$EVIDENCE/gradle-build.txt"
    exit 1
  }
adb install -r app/build/outputs/apk/debug/app-debug.apk \
  >"$EVIDENCE/install-app.txt" 2>&1
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk \
  >"$EVIDENCE/install-test.txt" 2>&1
adb shell pm grant "$PKG" android.permission.READ_MEDIA_IMAGES
adb shell pm grant "$PKG" android.permission.READ_MEDIA_VIDEO

# PROBE ONLY (#1546, never merged): this branch reuses the standalone
# benchmark dispatch to run the phone-scale People witness on the PR head.
adb logcat -c || true
capture="$EVIDENCE/people-scale.txt"
result=0
adb shell am instrument -w -r -e atlasPeopleScale true \
  -e class nl.atlas.gallery.PeopleLibraryScaleAndroidTest "$RUNNER" >"$capture" 2>&1 || result=$?
cat "$capture"
adb logcat -d -v threadtime -s ATLAS_SCALE:I ATLAS_FACE:I >"$EVIDENCE/people-scale-logcat.txt" 2>&1 || true
grep -h "ATLAS_SCALE" "$EVIDENCE/people-scale-logcat.txt" || true
if [[ "$result" != "0" ]] || ! grep -Fq 'OK (1 test)' "$capture"; then
  echo "ERROR: people-scale instrument_exit=$result, full output in $capture"
  exit 1
fi
echo 'PASS: people-scale witness'
