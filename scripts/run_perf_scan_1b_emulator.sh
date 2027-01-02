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

# #1547: the merge base with main is built with this same harness and measured on
# the same emulator, over the same rows, in A-B-B-A order. A run on main itself
# has no second build and measures one arm.
HARNESS=app/src/androidTest/java/nl/atlas/gallery/PerfScan1bMediaStoreBenchmarkTest.kt
APKS="$(mktemp -d)"
build_arm() {
  local arm="$1" root="$2"
  (cd "$root" && gradle --init-script "$PWD/scripts/ci/central-mirror.init.gradle" \
    :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --stacktrace) \
    >"$EVIDENCE/gradle-build-$arm.txt" 2>&1 || {
      cat "$EVIDENCE/gradle-build-$arm.txt"
      return 1
    }
  cp "$root/app/build/outputs/apk/debug/app-debug.apk" "$APKS/$arm.apk"
  cp "$root/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk" "$APKS/$arm-test.apk"
}
head="$(git rev-parse HEAD)"
base="$(git merge-base HEAD refs/remotes/origin/main)"
printf 'baseline_sha=%s\n' "$base" | tee -a "$EVIDENCE/identity.txt"
build_arm candidate "$PWD"
arms=(candidate)
if [[ "$base" != "$head" ]]; then
  git worktree add --detach "$RUNNER_TEMP/scan1b-baseline" "$base"
  cp "$HARNESS" "$RUNNER_TEMP/scan1b-baseline/$HARNESS"
  build_arm baseline "$RUNNER_TEMP/scan1b-baseline"
  arms=(baseline candidate candidate baseline)
fi

# The library is unpacked straight onto the media volume and scanned by
# MediaProvider; see generate_perf_scan_1b_library.py for why it is not inserted.
adb logcat -G 16M
adb root
adb wait-for-device
[[ "$(adb shell id -u | tr -d '\r')" == "0" ]] || { echo "ERROR: emulator image has no root shell"; exit 1; }
seed_started="$SECONDS"
python3 scripts/generate_perf_scan_1b_library.py "$RUNNER_TEMP/scan1b-library.tar.gz"
adb push "$RUNNER_TEMP/scan1b-library.tar.gz" /data/local/tmp/scan1b-library.tar.gz
{
  adb shell df -h /data
  adb shell df -i /data
  adb shell 'mkdir -p /data/media/0/Pictures && cd /data/media/0/Pictures &&
    tar -xzf /data/local/tmp/scan1b-library.tar.gz && rm /data/local/tmp/scan1b-library.tar.gz &&
    chown -R media_rw:media_rw /data/media/0/Pictures/ATLAS-PerfScan1B &&
    ls /data/media/0/Pictures/ATLAS-PerfScan1B | wc -l'
  printf 'unpacked_after_s=%s\n' "$((SECONDS - seed_started))"
  adb shell content call --uri content://media/ --method scan_volume --arg external_primary
  printf 'scanned_after_s=%s\n' "$((SECONDS - seed_started))"
  adb shell df -h /data
} 2>&1 | tee "$EVIDENCE/seed.txt"

install_arm() {
  adb install -r "$APKS/$1.apk" >>"$EVIDENCE/install-app.txt" 2>&1
  adb install -r "$APKS/$1-test.apk" >>"$EVIDENCE/install-test.txt" 2>&1
  adb shell pm grant "$PKG" android.permission.READ_MEDIA_IMAGES
  adb shell pm grant "$PKG" android.permission.READ_MEDIA_VIDEO
}
run_phase() {
  local name="$1" method="$2" arm="$3"
  local capture="$EVIDENCE/phase-$name-$arm.txt"
  local result=0
  adb shell am instrument -w -r -e atlasPerfScan1bPhase "$name" \
    -e atlasPerfScan1bArm "$arm" -e atlasPerfScan1bRounds "$ROUNDS" \
    -e class "$CLASS#$method" "$RUNNER" >"$capture" 2>&1 || result=$?
  cat "$capture"
  if [[ "$result" != "0" ]] || ! grep -Fq 'OK (1 test)' "$capture"; then
    echo "ERROR: phase=$name arm=$arm instrument_exit=$result, full output in $capture"
    return 1
  fi
}
ROUNDS=3
[[ "${#arms[@]}" == 1 ]] || ROUNDS=2
install_arm candidate
run_phase seeded seeded candidate
step=0
for arm in "${arms[@]}"; do
  step=$((step + 1))
  install_arm "$arm"
  run_phase measure measure "$arm-$step"
done
run_phase cleanup cleanup candidate
adb logcat -d -v threadtime -s ATLAS_SCAN:I ATLAS_SCAN1B:I >"$EVIDENCE/scan-logcat.txt"
grep -E 'event=(measure|scan_profile|cold_delta|paged_read_unsupported)' "$EVIDENCE/scan-logcat.txt"
python3 scripts/summarize_perf_scan_1b.py "$EVIDENCE/scan-logcat.txt" | tee "$EVIDENCE/summary.txt"
echo "PASS: 270000 real MediaStore rows measured, arms: ${arms[*]}"
