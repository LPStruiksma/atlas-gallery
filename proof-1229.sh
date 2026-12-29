#!/usr/bin/env bash
# Throwaway: both opt-in thumbnail benchmarks at the exact candidate head.
set -uo pipefail
O="$RUNNER_TEMP/bench"
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
R=$(adb shell pm list instrumentation | tr -d '\r' | sed -n 's/^instrumentation:\([^ ]*\).*atlas.*/\1/p' | head -1)
echo "runner=$R"
adb logcat -G 16M || true
bad=0
one() {
  adb logcat -c || true
  timeout 30m adb shell am instrument -w -r -e "$2" true -e class "$3" "$R" > "$O/$1.instr.txt" 2>&1
  adb logcat -d > "$O/$1.logcat.txt" 2>&1
  tail -40 "$O/$1.instr.txt"
  grep -E "ATLAS_M_BENCH|ATLAS_SCALE" "$O/$1.logcat.txt" | cut -c1-6000
  grep -Fq 'OK (1 test)' "$O/$1.instr.txt" || { echo "::error::$1 did not pass"; bad=1; }
}
one media atlas_media_benchmark_opt_in nl.atlas.gallery.MediaThumbnailBenchmarkTest
one fling atlas_thumbnail_fling_opt_in nl.atlas.gallery.featuregrid.GridThumbnailFlingBenchmarkTest
exit $bad
