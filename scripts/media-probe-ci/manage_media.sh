#!/usr/bin/env bash
# PROBE ONLY (#1717), never merged: which media actions still ask once Atlas may manage media?
# Runs MediaManagementProbeTest on this job's emulator; run.sh's exit trap keeps the full logcat.
set -euo pipefail
evidence="$1"
adb logcat -G 16M || true
adb install app/build/outputs/apk/debug/app-debug.apk
adb install app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c || true
adb shell am instrument -w -r -e probeSha "$PROBE_HEAD" -e class nl.atlas.gallery.MediaManagementProbeTest \
  nl.atlas.gallery.test/androidx.test.runner.AndroidJUnitRunner 2>&1 | tee "$evidence/manage-media-instrumentation.txt"
adb logcat -d -v threadtime -s ATLAS_MANAGE_MEDIA_PROBE:I > "$evidence/manage-media-record.txt"
echo "=== MANAGE_MEDIA (#1717), API $PROBE_API: one line per action, full record in manage-media-record.txt"
grep -E 'phase=(outcome|failed or unobserved|cleanup failure) \[1/' "$evidence/manage-media-record.txt" |
  sed -E 's/^.* mode=/mode=/' | tee "$evidence/manage-media-table.txt"
# A skipped test ends in OK as well: only six outcomes without and six with the permission answer the question.
grep -Eq '^OK \(1 test\)' "$evidence/manage-media-instrumentation.txt"
test "$(grep -c '^mode=control .*phase=outcome' "$evidence/manage-media-table.txt")" = 6
test "$(grep -c '^mode=allow .*phase=outcome' "$evidence/manage-media-table.txt")" = 6
