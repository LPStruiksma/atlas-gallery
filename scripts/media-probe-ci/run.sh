#!/usr/bin/env bash
set -euxo pipefail
cd "$(git rev-parse --show-toplevel)"
evidence="$PWD/media-probe-evidence"
mkdir -p "$evidence"
capture() {
  status=$?
  set +e
  adb logcat -d -v threadtime > "$evidence/logcat.txt" 2>&1
  adb shell run-as nl.atlas.mediaprobe.producer cat files/limit1a-producer-failures.log > "$evidence/limit1a-producer-failures.log" 2>&1
  adb shell run-as nl.atlas.mediaprobe.receiver cat files/limit1a-receiver-failures.log > "$evidence/limit1a-receiver-failures.log" 2>&1
  for pkg in nl.atlas.gallery nl.atlas.mediaprobe.producer nl.atlas.mediaprobe.receiver; do
    adb shell dumpsys package "$pkg" > "$evidence/$pkg.txt" 2>&1
  done
  printf '%s\n' "$status" > "$evidence/exit-status.txt"
  exit "$status"
}
trap capture EXIT
adb shell getprop > "$evidence/device-properties.txt"
actual="$(adb shell getprop ro.build.version.sdk | tr -d '\r')"
test "$actual" = "$PROBE_API"
test "$(git rev-parse HEAD)" = "$PROBE_HEAD"
# PROBE ONLY (#1717), never merged: this branch asks its own question here instead of the one below.
bash scripts/media-probe-ci/manage_media.sh "$evidence"
exit
adb install app/build/outputs/apk/debug/app-debug.apk
adb install media-probe-build/producer.apk
adb install media-probe-build/receiver.apk
adb shell cmd package list packages -U > "$evidence/package-uids.txt"
# No -g, no shell permission grants, no broad storage access; Atlas is never launched.
adb shell am instrument -w -r nl.atlas.mediaprobe.producer/.Probe 2>&1 | tee "$evidence/instrumentation.txt"
grep -Fx 'INSTRUMENTATION_RESULT: probe=MEDIA_PROBE_PASS' "$evidence/instrumentation.txt"
grep -Fx 'INSTRUMENTATION_CODE: -1' "$evidence/instrumentation.txt"
adb shell am instrument -w -r nl.atlas.mediaprobe.producer/.Limit1AProbe 2>&1 | tee "$evidence/limit1a-instrumentation.txt"
grep -Fx 'INSTRUMENTATION_RESULT: probe=LIMIT1A_PROBE_PASS' "$evidence/limit1a-instrumentation.txt"
grep -Fx 'INSTRUMENTATION_CODE: -1' "$evidence/limit1a-instrumentation.txt"
adb shell run-as nl.atlas.mediaprobe.producer cat files/limit1a-producer-failures.log > "$evidence/limit1a-producer-failures.log"
adb shell run-as nl.atlas.mediaprobe.receiver cat files/limit1a-receiver-failures.log > "$evidence/limit1a-receiver-failures.log"
grep -q 'operation=copy' "$evidence/limit1a-producer-failures.log"
grep -q 'operation=share' "$evidence/limit1a-receiver-failures.log"
grep -q 'operation=move' "$evidence/limit1a-receiver-failures.log"
grep -q 'selfcheck_late_callback status=PASS' "$evidence/limit1a-instrumentation.txt"
grep -q 'selfcheck_multi_failure status=PASS' "$evidence/limit1a-instrumentation.txt"
