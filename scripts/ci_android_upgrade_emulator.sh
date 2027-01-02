#!/usr/bin/env bash
# Executed as a single command by android-emulator-runner.
# Its 'script:' option invokes each newline separately through /bin/sh;
# multi-line conditionals and Bash strict mode MUST live in this file.
set -euo pipefail

BASE=upgrade-baseline/app/build/outputs/apk/debug/app-debug.apk
NEW=app/build/outputs/apk/debug/app-debug.apk
TEST=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
RUNNER=nl.atlas.gallery.test/androidx.test.runner.AndroidJUnitRunner
LISTENER=nl.atlas.gallery.testkit.AtlasRunListener

# #377: emulator shards resolve dependencies the build job never caches (the
# connected-test configurations), so they hit Maven Central on every run. Gradle
# already retries 429/5xx, but by default only 3 attempts within ~3 s, which a
# rate-limit window outlasts (run 44262648504 shard 0: HTTP 429 on
# kotlin-stdlib-common 1.8.20 before any test ran). Allow 6 attempts with
# 5 s doubling back-off (at most ~2.5 min of waiting) for every Gradle call here.
# Only dependency downloads are retried; test execution is never repeated.
# Retries alone did not hold: on 2026-11-18 shard 0 of run 44280986519 still
# failed every Central POM with 429 within a minute. So every Gradle call here
# also resolves Maven Central through Google's mirror (scripts/ci/central-mirror.init.gradle).
CENTRAL_MIRROR_INIT="$PWD/scripts/ci/central-mirror.init.gradle"
[[ -f "$CENTRAL_MIRROR_INIT" ]] || { echo "::error::Missing $CENTRAL_MIRROR_INIT"; exit 1; }
gradle() {
  command gradle \
    --init-script "$CENTRAL_MIRROR_INIT" \
    -Dorg.gradle.internal.network.retry.max.attempts=6 \
    -Dorg.gradle.internal.network.retry.initial.backOff=5000 \
    "$@"
}

# #2585: am instrument can exit zero on a crash. Require one complete run of
# the requested method. Only the PAUSED close timeout may earn a second try.
upgrade_verdict() {
  python3 - "$@" <<'PY'
from pathlib import Path
import re
import sys

capture, target = sys.argv[1:]
out = Path(capture).read_text(errors="replace").rstrip()
cls, method = target.split("#")
lines = out.splitlines()

def fields(prefix):
    return [line[len(prefix):] for line in lines if line.startswith(prefix)]

def verdict():
    codes = fields("INSTRUMENTATION_STATUS_CODE: ")
    if (fields("INSTRUMENTATION_STATUS: class=") != [cls, cls] or
            fields("INSTRUMENTATION_STATUS: test=") != [method, method] or
            fields("INSTRUMENTATION_RESULT: ") != ["stream="] or
            fields("INSTRUMENTATION_CODE: ") != ["-1"] or
            not out.endswith("\nINSTRUMENTATION_CODE: -1") or
            re.search(r"INSTRUMENTATION_(FAILED|ABORTED)|shortMsg=|Process crashed|FATAL EXCEPTION|"
                      r"Suppressed:|MultipleFailuresError", out)):
        return "fail"
    stacks = fields("INSTRUMENTATION_STATUS: stack=")
    if codes == ["1", "0"] and lines.count("OK (1 test)") == 1:
        return "fail" if stacks or re.search(r"FAILURES!!!|Tests run:|\w+(Error|Exception)\b", out) else "pass"

    # AndroidJUnitRunner repeats the same assertion in stack, stream and summary.
    paused = ('java.lang.AssertionError: Activity never becomes requested state "[DESTROYED]" '
              '(last lifecycle transition = "PAUSED")')
    wrapper = "java.lang.AssertionError: S24 display / ActivityScenario teardown diagnostics:"
    if (codes != ["1", "-2"] or lines.count("FAILURES!!!") != 1 or
            [line.split() for line in fields("Tests run: ")] != [["1,", "Failures:", "1"]] or "OK (" in out or
            stacks not in ([paused], [wrapper]) or
            (stacks == [wrapper] and "Original failure: " + paused not in lines) or
            "at androidx.test.core.app.ActivityScenario.close(" not in out):
        return "fail"
    other = out.replace(paused, "").replace(wrapper, "")
    if re.search(r"\w+(?:Error|Exception)\b|Caused by: *\S|Original failure: *\S", other):
        return "fail"
    return "paused"

print(verdict())
PY
}

run_upgrade_method() {
  local label="$1" target="$2" font="$3" attempt capture diag verdict status
  shift 3
  mkdir -p ui-evidence || return 1
  for attempt in first replay; do
    capture="ui-evidence/$label-$attempt.txt"
    if [[ -n "$font" ]]; then
      adb shell settings put system font_scale "$font" || return 1
      adb shell am force-stop nl.atlas.gallery || return 1
    fi
    status=0
    adb shell am instrument -w -r -e listener "$LISTENER" "$@" -e class "$target" "$RUNNER" \
      > "$capture" 2>&1 || status=$?
    cat "$capture" || return 1
    verdict=fail
    if (( status == 0 )); then
      verdict="$(upgrade_verdict "$capture" "$target")" || return 1
    fi
    if [[ "$verdict" == pass ]]; then
      echo "$label $target $attempt pass" | tee -a "ui-evidence/$label-verdict.txt" || return 1
      return 0
    fi
    echo "$label $target $attempt fail ($verdict, adb exit=$status)" | tee -a "ui-evidence/$label-verdict.txt" || return 1
    diag="ui-evidence/$label-$attempt-device.txt"
    diag_full_1110 "$diag" logcat adb logcat -d -b main -b system -b events -b crash
    diag_full_1110 "$diag" activities adb shell dumpsys activity activities
    diag_full_1110 "$diag" windows adb shell dumpsys window windows
    echo "Full instrumentation and device diagnostics: $capture $diag"
    [[ "$attempt" == first && "$verdict" == paused ]] || return 1
    case "$target" in
      nl.atlas.gallery.PerformanceProcessRelaunchTest#seedBeforeForceStop)
        # The seed commits its process marker before close. Only this disposable
        # fixture (inside the #31 emulator guard) can be reset before replay.
        adb shell pm clear nl.atlas.gallery || return 1
        grant_perf_media || return 1 ;;
      nl.atlas.gallery.SystemLightThemeJourneyTest#brandL2PairedEvidence|\
      nl.atlas.gallery.SystemDarkThemeJourneyTest#brandL2PairedEvidence) ;;
      *) return 1 ;;
    esac
    echo "::warning::$label $target paused on close. Replaying once."
  done
}

# BRAND-L2 #655: test the real installed old/new APKs with identical
# instrumentation and synthetic fixtures. Captures are genuine S24+ renders.
capture_brand_l2() {
  local revision="$1" mode="$2" scale="$3" status=0 class_name before_scale font_scale
  [[ "$revision" == "before" || "$revision" == "after" ]] || return 2
  [[ "$mode" == "light" || "$mode" == "dark" ]] || return 2
  [[ "$scale" == "100" || "$scale" == "200" ]] || return 2
  before_scale="$(adb shell settings get system font_scale | tr -d '\r')"
  font_scale=1.0
  [[ "$scale" == "200" ]] && font_scale=2.0
  class_name="nl.atlas.gallery.SystemLightThemeJourneyTest"
  [[ "$mode" == "dark" ]] && class_name="nl.atlas.gallery.SystemDarkThemeJourneyTest"
  run_upgrade_method "brand-l2-$revision-$mode-$scale" "$class_name#brandL2PairedEvidence" "$font_scale" \
    -e atlasBrandRevision "$revision" -e atlasBrandScale "$scale" || status=$?
  if [[ "$before_scale" =~ ^[0-9]+([.][0-9]+)?$ ]]; then
    adb shell settings put system font_scale "$before_scale"
  else
    adb shell settings delete system font_scale
  fi
  adb shell am force-stop nl.atlas.gallery || true
  if (( status != 0 )); then
    echo "::error::BRAND-L2 $revision $mode $scale controlled capture failed"
    timeout 30 adb logcat -d -b crash -t 300 || true
    return 1
  fi
  echo "PASS: BRAND-L2 $revision $mode $scale S24+ real synthetic capture"
}

# #143: the same synthetic test APK runs on the installed baseline and the
# candidate at 1080x2340. Save a render for each system theme; the baseline
# intentionally does not assert candidate-only grid geometry.
capture_albums_grid() {
  local revision="$1" mode="$2" original capture night
  [[ "$revision" == "before" || "$revision" == "after" ]] || return 2
  [[ "$mode" == "light" || "$mode" == "dark" ]] || return 2
  original="$(adb shell cmd uimode night | tr -d '\r' | sed -n 's/^Night mode: //p')"
  night=no
  [[ "$mode" == "dark" ]] && night=yes
  adb shell cmd uimode night "$night" >/dev/null
  capture="/tmp/atlas-albums-$revision-$mode.txt"
  adb shell am instrument -w -r -e atlasAlbumsRevision "$revision" \
    -e atlasAlbumsTheme "$mode" \
    -e class "nl.atlas.gallery.AlbumsGridEvidenceTest#threeColumnsAndPinnedAlbumsScreenshot" \
    "$RUNNER" > "$capture" 2>&1 || true
  cat "$capture"
  if [[ "$original" == "yes" || "$original" == "no" || "$original" == "auto" ]]; then
    adb shell cmd uimode night "$original" >/dev/null
  fi
  if ! grep -Fq 'OK (1 test)' "$capture"; then
    echo "::error::#143 Albums $revision $mode render failed"
    timeout 30 adb logcat -d -b crash -t 300 || true
    return 1
  fi
  echo "PASS: #143 $revision $mode screenshot via real installed APK"
}


# #989: the normal dispatch separates standalone proofs from the suite.
# Default all preserves legacy callers, including the signer recovery lane.
# #591: synthetic signer-mismatch recovery is one indivisible, stateful
# upgrade/restore sequence; only the independent UI suite may be sharded.
SHARD_INDEX="${ATLAS_SHARD_INDEX:-0}"
SHARD_COUNT="${ATLAS_SHARD_COUNT:-1}"
RECOVERY_ONLY="${ATLAS_RECOVERY_ONLY:-0}"
PHASES="${ATLAS_PHASES:-all}"
[[ "$SHARD_COUNT" =~ ^[1-9]$ && "$SHARD_INDEX" =~ ^[0-9]$ && "$SHARD_INDEX" -lt "$SHARD_COUNT" ]] || {
  echo "::error::Bad shard ${SHARD_INDEX}/${SHARD_COUNT}"; exit 1;
}
case "$PHASES" in
  all|suite|upgrade) ;;
  *) echo "::error::Bad ATLAS_PHASES: $PHASES"; exit 1 ;;
esac
if [[ "$PHASES" == "upgrade" && "$SHARD_COUNT" != "1" ]]; then
  echo "::error::Upgrade proofs must run unsharded"; exit 1
fi
if [[ "$PHASES" != "all" && ( "${ATLAS_SYNTHETIC_MISMATCH:-0}" == "1" || "$RECOVERY_ONLY" == "1" ) ]]; then
  echo "::error::Signer recovery requires the legacy all phase"; exit 1
fi
run_upgrade=0
run_suite=0
run_paired=0
if [[ "$PHASES" == "upgrade" || ( "$PHASES" == "all" && "$SHARD_INDEX" == "0" ) ]]; then run_upgrade=1; fi
if [[ "$PHASES" != "upgrade" ]]; then run_suite=1; fi
if [[ "$PHASES" == "upgrade" || ( "$PHASES" == "all" && ( "$SHARD_INDEX" == "1" || "$SHARD_COUNT" == "1" ) ) ]]; then run_paired=1; fi
echo "Emulator phase $PHASES, shard $((SHARD_INDEX + 1)) of $SHARD_COUNT"
# Diagnostic-only branches run their opt-in tests on suite shards, not here.
if [[ "$PHASES" == "upgrade" && ( -f scripts/ci-opt-in/thumbnail-fling || -f scripts/ci-opt-in/stress-classes ) ]]; then
  echo "NOTICE: opt-in diagnostic head; standalone proofs skipped on purpose"
  exit 0
fi

# #2740: whether Android recorded a crash of Atlas, the app or its tests. Another app of the emulator can
# crash on a busy machine, its launcher for one; only the line with the process says whose crash it was.
# Prints everything in the crash buffer, so that a crash of something else can be read too.
atlas_crashed() {
  local recorded
  recorded="$(timeout 30 adb logcat -d -b crash || true)"
  echo "::group::Android's crash buffer"
  printf '%s\n' "$recorded"
  echo "::endgroup::"
  grep -E 'Process:? nl[.]atlas[.]gallery' <<<"$recorded"
}

# #1110: a "Launcher3 isn't responding" dialog can already be on screen when
# this script starts (first seen 2.6 s into the first test of run 46181709309,
# before any ATLAS code ran). Pressing Wait kept the launcher's stuck input
# event alive: the dialog came back about every 6 s, 108 times in that shard,
# and took focus from the keyboard, the share sheet and real injected touches.
# So: (1) tell Android not to show error dialogs here. It then ends a process
# that stops answering instead of asking, and the launcher restarts clean.
# (2) Print what Android recorded about the launcher so the cause is in every
# job log. (3) If a dialog is already up, restart the launcher once.
# Diagnostics never fail the shard; an ATLAS ANR or crash still fails its test.
# The job log gets a marked excerpt; the full, uncut output of every command
# (stderr and exit status included) goes to ui-evidence/, which the workflow
# uploads for every shard, pass or fail.
diag_full_1110() {
  # diag_full_1110 <file> <label> <command...>: append the whole output.
  local file="$1" label="$2" status=0
  shift 2
  mkdir -p "$(dirname "$file")"
  {
    echo "===== $label: $*"
    timeout 60 "$@" 2>&1 || status=$?
    echo "===== exit=$status"
  } >>"$file" || true
  return 0
}
launcher_anr_report_1110() {
  local phase="${1// /-}" full events
  full="ui-evidence/diag-1110-launcher-shard${SHARD_INDEX}-${phase}.txt"
  mkdir -p ui-evidence
  : >"$full" || true
  # logcat -c clears main/system/crash only; the events buffer keeps am_anr.
  diag_full_1110 "$full" "events buffer" adb logcat -b events -d -v threadtime
  diag_full_1110 "$full" "last ANR" adb shell dumpsys activity lastanr
  diag_full_1110 "$full" "launcher exit-info" adb shell dumpsys activity exit-info com.android.launcher3
  diag_full_1110 "$full" "ATLAS exit-info" adb shell dumpsys activity exit-info nl.atlas.gallery
  diag_full_1110 "$full" "windows" adb shell dumpsys window windows
  diag_full_1110 "$full" "hide_error_dialogs" adb shell settings get global hide_error_dialogs
  echo "::group::#1110 launcher ANR record ($1): EXCERPT, full record in artifact file $full"
  grep -E '^===== ' "$full" || true
  events="$(grep -E 'am_anr|am_crash.*com[.]android[.]launcher3|am_kill.*com[.]android[.]launcher3|am_proc_died.*com[.]android[.]launcher3' "$full" || true)"
  if [[ -n "$events" ]]; then
    echo "excerpt: last 20 of $(wc -l <<<"$events") launcher ANR, kill or death events"
    tail -20 <<<"$events"
  elif grep -q '^===== exit=0$' <(sed -n '1,/^===== exit=/p' "$full"); then
    echo "events buffer read; it holds no launcher ANR, kill or death event"
  else
    echo "::warning::#1110 the events buffer could not be read; this is not 'no events' (see $full)"
  fi
  echo "excerpt: first 40 lines of 'dumpsys activity lastanr'"
  sed -n '/^===== last ANR/,/^===== exit=/p' "$full" | head -42 || true
  echo "::endgroup::"
}
# anr_dialog_state_1110 <label>: reads the window list once, keeps the whole
# output with stderr and exit status in the shard's #1110 record, and sets
# ANR_DIALOG to present, absent, or unread:<why>. A read that failed or came
# back empty is never taken for "no dialog".
ANR_DIALOG=""
ANR_DIALOG_LINES=""
anr_dialog_state_1110() {
  local out status=0
  local full="ui-evidence/diag-1110-launcher-shard${SHARD_INDEX}-window-reads.txt"
  out="$(timeout 30 adb shell dumpsys window windows 2>&1)" || status=$?
  out="$(tr -d '\r' <<<"$out")"
  mkdir -p "$(dirname "$full")"
  {
    echo "===== $1: adb shell dumpsys window windows"
    printf '%s\n' "$out"
    echo "===== exit=$status"
  } >>"$full" || true
  ANR_DIALOG_LINES=""
  if [[ "$status" -ne 0 ]]; then
    ANR_DIALOG="unread:exit_$status"
  elif ! grep -q 'Window #' <<<"$out"; then
    ANR_DIALOG="unread:no_window_list"
  elif grep -Eqi "Application Not Responding|isn't responding" <<<"$out"; then
    ANR_DIALOG="present"
    ANR_DIALOG_LINES="$(grep -Ei "Application Not Responding|isn't responding" <<<"$out" | head -4 || true)"
  else
    ANR_DIALOG="absent"
  fi
}
launcher_anr_guard_1110() {
  local scale scale_status=0 waited=0
  local reads="ui-evidence/diag-1110-launcher-shard${SHARD_INDEX}-window-reads.txt"
  adb shell settings put global hide_error_dialogs 1 || true
  # Android re-reads that setting only when the configuration changes. Nudge
  # the font scale and put back exactly what was read; when it cannot be read,
  # nothing is guessed and nothing is written (the display change before the
  # connected suite is a configuration change too).
  scale="$(adb shell settings get system font_scale 2>&1)" || scale_status=$?
  scale="$(tr -d '\r' <<<"$scale")"
  if [[ "$scale_status" -eq 0 && "$scale" =~ ^[0-9]+([.][0-9]+)?$ ]]; then
    adb shell settings put system font_scale 1.01 || true
    sleep 1
    adb shell settings put system font_scale "$scale" || true
  elif [[ "$scale_status" -eq 0 && "$scale" == null ]]; then
    adb shell settings put system font_scale 1.01 || true
    sleep 1
    adb shell settings delete system font_scale || true
  else
    echo "::warning::#1110 font_scale could not be read (exit $scale_status): $scale; the font scale is left untouched"
  fi
  launcher_anr_report_1110 "before the suite"
  anr_dialog_state_1110 "before the suite"
  case "$ANR_DIALOG" in
    absent)
      echo "#1110 no system 'not responding' dialog on screen before the suite"
      ;;
    present)
      echo "::warning::#1110 a system 'not responding' dialog was on screen before any ATLAS test; restarting the launcher once"
      echo "$ANR_DIALOG_LINES"
      adb shell am force-stop com.android.launcher3 || true
      adb shell input keyevent KEYCODE_HOME || true
      while (( waited < 30 )); do
        anr_dialog_state_1110 "after the launcher restart, ${waited}s"
        [[ "$ANR_DIALOG" == present ]] || break
        sleep 1; waited=$((waited + 1))
      done
      case "$ANR_DIALOG" in
        absent) echo "#1110 dialog gone ${waited}s after the launcher restart" ;;
        present) echo "::warning::#1110 the dialog is still on screen after a launcher restart" ;;
        *) echo "::warning::#1110 the window list could not be read after the launcher restart ($ANR_DIALOG); whether the dialog is gone is unknown. Full output: $reads" ;;
      esac
      ;;
    *)
      echo "::warning::#1110 the window list could not be read before the suite ($ANR_DIALOG); whether a 'not responding' dialog is on screen is unknown. Full output: $reads"
      ;;
  esac
}

# Standalone scale arm: no baseline APK upgrade or connected suite consumes its budget.
# .github/workflows/perf-a1-scale.yml starts it, with its own timeout and artifact upload.
if [[ "${ATLAS_PERF_A1_SCALE:-0}" == "1" ]]; then
  [[ "${GITHUB_ACTIONS:-}" == "true" &&
     "$(adb devices | awk '$2 == "device" { n++ } END { print n+0 }')" == "1" &&
     "$(adb devices | awk '/^emulator-[0-9]+[[:space:]]+device$/ { n++ } END { print n+0 }')" == "1" &&
     "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == "1" ]] || {
    echo "::error::PERF-A1A scale-only entry requires one isolated hosted emulator"; exit 1;
  }
  [[ "${ATLAS_SYNTHETIC_MISMATCH:-0}" != "1" && "$RECOVERY_ONLY" != "1" ]] || {
    echo "::error::PERF-A1A scale-only entry cannot combine with recovery modes"; exit 1;
  }
  launcher_anr_guard_1110
  mkdir -p ui-evidence
  adb logcat -G 16M || true
  adb logcat -c
  # #603: a debug build runs interpreted, so its numbers say nothing about a phone. This arm measures the release
  # code (signed with the runner's debug key), compiled ahead with the profile that ships in the release. That
  # profile lies in the release source set only; without the copy this build would carry no line about Atlas.
  mkdir -p app/src/nonMinifiedRelease/baselineProfiles
  cp app/src/release/generated/baselineProfiles/baseline-prof.txt app/src/nonMinifiedRelease/baselineProfiles/
  # One after the other: both compile all of the app's Kotlin, and side by side they ran the compiler out of
  # memory ("GC overhead limit exceeded", run 53054231351).
  gradle :app:assembleNonMinifiedRelease --no-daemon --stacktrace
  gradle :app:assembleDebugAndroidTest --no-daemon --stacktrace
  adb install -r app/build/outputs/apk/nonMinifiedRelease/app-nonMinifiedRelease.apk
  adb install -r "$TEST"
  # The arm itself stands below the suite, which runs it too; read its functions from there.
  source <(sed -n '/^perf_a1_read_fatal_events/,/^)$/p' "${BASH_SOURCE[0]}")
  # After the long build the emulator can refuse this once ("unable to connect for root: closed", run 53058654171).
  for attempt in 1 2 3 4 5; do
    if adb root; then break; fi
    echo "adb root refused, attempt $attempt of 5"
    sleep 5
    adb wait-for-device
  done
  adb wait-for-device
  [[ "$(adb shell id -u | tr -d '\r')" == "0" ]] || { echo "::error::PERF-A1A the emulator image has no root shell"; exit 1; }
  perf_a1_place_library 1 150000
  # A failure at one size does not cost the numbers of the other. (Not `|| status=1`: that would switch off
  # `set -e` inside the arm.)
  scale_status=0
  set +e
  run_perf_a1_cached_frame 150000
  (( $? == 0 )) || scale_status=1
  set -e
  perf_a1_place_library 150001 250000
  set +e
  run_perf_a1_cached_frame 250000
  (( $? == 0 )) || scale_status=1
  exit "$scale_status"
fi

launcher_anr_guard_1110
# #2467: lets the test kit call android.os.HwBinder.configureRpcThreadpool (testkit/CodecAnswerThreads.kt).
adb shell settings put global hidden_api_blacklist_exemptions 'Landroid/os/HwBinder\;' || true
if [[ "$SHARD_COUNT" -gt 1 && "${ATLAS_SYNTHETIC_MISMATCH:-0}" == "1" ]]; then
  echo "::error::The signer-mismatch lane must run unsharded"; exit 1
fi

# Two independently built APKs on the SAME runner use its debug signing key.
# Passing this is NOT evidence that the key matches a Galaxy S24+ installation.
if [[ "$run_upgrade" == "1" ]]; then
gradle -p upgrade-baseline :app:assembleDebug --no-daemon --stacktrace
gradle :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --stacktrace

# PRIV-4 #1239: once per run, on the fresh emulator before anything of ATLAS is
# installed, check whether a D2D transfer carries baseline/candidate app data.
# The probe restores the backup transport/settings and uninstalls ATLAS again,
# so the People upgrade proof below starts from the same clean state.
if [[ "${ATLAS_SYNTHETIC_MISMATCH:-0}" != "1" ]]; then
  bash scripts/ci_d2d_transfer_probe.sh "$BASE" "$NEW"
fi

adb install -r "$BASE"
adb install -r "$TEST"

run_phase() {
  local phase="$1"
  local method="$2"
  local capture="/tmp/atlas-upgrade-${phase}.txt"
  # Instrumentation can report process crash yet return shell status zero.
  adb logcat -c || true
  local extra=()
  if [[ "$phase" == "restore" ]]; then
    # CSV came from validated synthetic SQLite; never log its Base64 contents.
    extra=(-e atlasRecoveryCsvB64 "$(base64 -w0 "$RECOVERY_CSV")")
  fi
  adb shell am instrument -w -r -e atlasUpgradePhase "$phase" \
    "${extra[@]}" -e class "nl.atlas.gallery.PeopleUpgradeTest#$method" "$RUNNER" \
    > "$capture" 2>&1 || true
  cat "$capture"
  if ! grep -Fq 'OK (1 test)' "$capture"; then
    echo "::error::ATLAS synthetic ${phase} instrumentation did not pass"
    echo "::group::Android emulator crash diagnostics (synthetic test only)"
    timeout 30 adb logcat -d -b crash -t 500 || true
    timeout 30 adb logcat -d -t 1000 |
      grep -E 'FATAL EXCEPTION|AndroidRuntime|PeopleUpgradeTest|TestRunner|am_crash|Process .*crashed|Instrumentation' |
      tail -160 || true
    echo "::endgroup::"
    return 1
  fi
}

# Capture the old real grid *before* upgrading the app package. These shots
# are retained outside app data, so later pm clear/install and shard joins
# cannot erase the comparison fixtures.
if [[ "${ATLAS_SYNTHETIC_MISMATCH:-0}" != "1" ]]; then
  capture_albums_grid "before" "light"
  capture_albums_grid "before" "dark"
  for mode in light dark; do
    for scale in 100 200; do capture_brand_l2 before "$mode" "$scale"; done
  done
fi
run_phase seed seedBeforeUpgrade
adb install -r "$NEW"
run_phase verify verifyAfterUpgrade
echo "PASS: real emulator adb install -r preserved synthetic app-private People SQLite"
else
echo "This phase does not build or seed the baseline APK"
fi  # run_upgrade

# Preserve whatever screenshots exist if any subsequent emulator phase fails.
evidence_pulled=0
codec_watch_pid=""
machine_watch_pid=""
pull_evidence_on_exit() {
  local status=$?
  local pull_exit=0
  trap - EXIT
  if [[ -n "${machine_watch_pid:-}" ]]; then
    # #2684: a dead emulator's crash is read in the background; let that end first. The recorder looks
    # every 10 s, so a phone that is gone can still be missing from the record.
    local record="ui-evidence/machine-shard$SHARD_INDEX.txt"
    if [[ "$(timeout 10 adb get-state 2>/dev/null)" != device ]]; then sleep 12; fi
    for _ in $(seq 66); do
      if ! grep -q "emulator's process .* ended" "$record" || grep -q 'end of the crash record' "$record"; then break; fi
      sleep 5
    done
    kill "$machine_watch_pid" || true
  fi
  if [[ -n "${codec_watch_pid:-}" ]]; then
    kill "$codec_watch_pid" || true
    wait "$codec_watch_pid" || echo "Codec watcher exit=$?"
  fi
  if [[ "$evidence_pulled" != "1" ]]; then
    echo "::group::UI evidence pull on exit (status $status)"
    bash scripts/ci_ui_evidence.sh pull-on-exit || pull_exit=$?
    if [[ "$pull_exit" != "0" ]]; then
      echo "::warning::ci_ui_evidence.sh pull-on-exit exited with status ${pull_exit}; the job's own exit status ($status) is unchanged"
    fi
    echo "::endgroup::"
  fi
  exit "$status"
}
trap pull_evidence_on_exit EXIT

# Expensive negative-signer scenario is opt-in. Routine Android PRs keep the
# proven same-signature People preservation + fast viewer regressions. The
# signer-mismatch recovery workflow invokes this with opt-in enabled.
if [[ "${ATLAS_SYNTHETIC_MISMATCH:-0}" == "1" ]]; then
# The *second* path proves recovery if the installed APK's signer is NOT
# compatible. All backup and destructive actions are restricted to the
# throwaway emulator fixture, never a connected physical Galaxy.
# Refuse to run if adb targets a non-emulator or multiple devices.
[[ "$(adb devices | awk '/^emulator-[0-9]+[[:space:]]+device$/ { n++ } END { print n+0 }')" == "1" ]] || {
  echo "::error::Expected exactly one isolated Android emulator"; exit 1;
}
[[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == "1" ]] || {
  echo "::error::Not an emulator; synthetic signer-mismatch migration forbidden"; exit 1;
}
[[ "${GITHUB_ACTIONS:-}" == "true" ]] || {
  echo "::error::Synthetic destructive fixture requires isolated GitHub CI"; exit 1;
}

# Android's VACUUM INTO produces a consistent, standalone SQLite backup,
# including the committed WAL state. Extract *only fictional fixture data*.
run_phase snapshot snapshotBeforeSyntheticSignerMismatch
# The CSV contains fictional names/paths in CI, but the same exporter also
# serves owner-controlled real recovery. Exercise its strict 0700 directory
# contract instead of weakening permissions under a potentially public
# runner temp root. Disposable fixture only; never phone files.
recovery_dir="$(mktemp -d "$RUNNER_TEMP/atlas-recovery-XXXXXXXX")"
chmod 700 "$recovery_dir"
private_fixture="$recovery_dir/atlas-emulator-fixture.sqlite3"
RECOVERY_CSV="$recovery_dir/atlas-emulator-recovery.csv"
adb exec-out run-as nl.atlas.gallery cat files/atlas-ci-people-snapshot.sqlite3 > "$private_fixture"
python3 scripts/validate_native_people_backup.py "$private_fixture" --min-rows 1
python3 scripts/export_native_people_recovery.py "$private_fixture" "$RECOVERY_CSV" --min-rows 1

# Generate an independent, TEMPORARY synthetic signing key (never used to
# sign releases or touch the owner's phone). Delete it with the runner VM.
umask 077
fake_store="$RUNNER_TEMP/atlas-emulator-only-signer-b.jks"
fake_password="$(openssl rand -hex 18)"
keytool -genkeypair -noprompt -keystore "$fake_store" \
  -storepass "$fake_password" -keypass "$fake_password" \
  -alias atlas-emulator-test -keyalg RSA -keysize 2048 -validity 1 \
  -dname "CN=ATLAS CI synthetic signer mismatch,OU=Isolated emulator,O=Fake fixture" \
  >/dev/null 2>&1
apksigner="$ANDROID_HOME/build-tools/36.0.0/apksigner"
old_cert="$("$apksigner" verify --print-certs "$NEW" |
  sed -n 's/^Signer #1 certificate SHA-256 digest: //p')"
[[ -n "$old_cert" ]] || { echo "::error::Candidate A has no verified signer"; exit 1; }

# Keep the synthetic signer B active for *all* subsequent Gradle steps,
# including connectedDebugAndroidTest (which reinstalls APKs). Previously
# this block scoped key B to one Gradle invocation; the final UI test step
# silently reverted to the runner's key A and hit UPDATE_INCOMPATIBLE even
# after the successful test-only People recovery.
export ATLAS_STABLE_SIGNING_PATH="$fake_store"
export ATLAS_STABLE_SIGNING_STORE_PASSWORD="$fake_password"
export ATLAS_STABLE_SIGNING_KEY_ALIAS="atlas-emulator-test"
export ATLAS_STABLE_SIGNING_KEY_PASSWORD="$fake_password"
gradle :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --rerun-tasks --stacktrace
unset fake_password
new_cert="$("$apksigner" verify --print-certs "$NEW" |
  sed -n 's/^Signer #1 certificate SHA-256 digest: //p')"
[[ -n "$new_cert" && "$old_cert" != "$new_cert" ]] || {
  echo "::error::Synthetic test APKs unexpectedly have equal or unreadable certificates"; exit 1;
}

# Demonstrate actual Android enforcement: incompatible in-place APK MUST FAIL.
install_result="$RUNNER_TEMP/atlas-emulator-signing-rejection.txt"
if adb install -r "$NEW" > "$install_result" 2>&1; then
  echo "::error::Android unexpectedly accepted a mismatched synthetic signature"; exit 1
fi
grep -Eqi 'INSTALL_FAILED_UPDATE_INCOMPATIBLE|signatures do not match' "$install_result" || {
  echo "::error::Synthetic upgrade failed for a reason OTHER THAN signing mismatch"; exit 1
}
echo "PASS: Android rejected the synthetic incompatible APK signing certificate"

# This is an EXPLICIT DESTRUCTIVE RESET OF FICTIONAL EMULATOR DATA ONLY,
# permitted solely after prior emulator validation AND checked recovery.
[[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == "1" ]] || exit 1
adb uninstall nl.atlas.gallery
adb uninstall nl.atlas.gallery.test || true
adb install -r "$NEW"
adb install -r "$TEST"
run_phase restore restoreAfterSyntheticSignerMismatch
run_phase verify verifyAfterUpgrade
echo "PASS: incompatible-signer emulator fixture restored every synthetic People assignment"
echo "NOTICE: test does not preserve SAF permissions or other phone settings; owner migration remains blocked"

fi  # ATLAS_SYNTHETIC_MISMATCH

# The upgrade phase carries the stateful proof. After its final verify (also
# after restore in the signer-mismatch lane), discard only the fictional
# upgrade row before any People UI evidence is captured. Other shards never
# seed the upgrade database.
if [[ "$run_upgrade" == "1" ]]; then
  [[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == "1" ]] || {
    echo "::error::People upgrade fixture cleanup requires an isolated emulator"; exit 1
  }
  run_phase cleanup cleanupAfterUpgradeForPeopleEvidence
  # The old connected suite uninstalled the packages before standalone proofs.
  # Recreate that clean app state on the dedicated hosted emulator only.
  if [[ "$PHASES" == "upgrade" ]]; then
    [[ "${GITHUB_ACTIONS:-}" == "true" ]] || { echo "::error::Standalone proofs require hosted emulator"; exit 1; }
    [[ "$(adb devices | awk '$2 == "device" {n++} END {print n+0}')" == "1" ]] || { echo "::error::Expected one emulator"; exit 1; }
    adb uninstall nl.atlas.gallery.test
    adb uninstall nl.atlas.gallery
    # #2420: everything else here runs the debug app; people get the release app.
    gradle :app:assembleRelease --no-daemon --stacktrace
    bash scripts/ci_release_app_opens.sh app/build/outputs/apk/release/app-release-unsigned.apk
  fi
fi

# In the dedicated mismatch job the stateful recovery proof ends here.
# Independent instrumentation and UI screenshots run on separate emulator
# shards and are joined by the workflow aggregate, never silently skipped.
if [[ "$RECOVERY_ONLY" == "1" ]]; then
  [[ "${ATLAS_SYNTHETIC_MISMATCH:-0}" == "1" && "$SHARD_COUNT" == "1" ]] || {
    echo "::error::Recovery-only requires one synthetic mismatch emulator"; exit 1;
  }
  echo "PASS: dedicated synthetic signer-mismatch recovery sequence completed"
  exit 0
fi

# #555 opt-in macro benchmark (grey tiles on fast scroll). A head that commits
# scripts/ci-opt-in/thumbnail-fling runs ONLY this benchmark (every shard, so
# each shard is an independent repeat), and the marker is removed again
# before review so the final head runs the full suite below. The
# signer-mismatch job keeps its own full suite.
if [[ -f scripts/ci-opt-in/thumbnail-fling && "${ATLAS_SYNTHETIC_MISMATCH:-0}" != "1" ]]; then
  if [[ "$run_upgrade" != "1" ]]; then
    gradle :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --stacktrace
  fi
  adb install -r "$NEW"
  adb install -r "$TEST"
  fling_capture=/tmp/atlas-thumbnail-fling.txt
  adb logcat -G 16M || true
  adb logcat -c || true
  adb shell am instrument -w -r -e atlas_thumbnail_fling_opt_in true \
    -e class nl.atlas.gallery.featuregrid.GridThumbnailFlingBenchmarkTest "$RUNNER" \
    > "$fling_capture" 2>&1 || true
  cat "$fling_capture"
  echo "::group::ATLAS_SCALE thumbnail fling benchmark (#555)"
  timeout 30 adb logcat -d -s ATLAS_SCALE:V || true
  echo "::endgroup::"
  echo "::group::ATLAS_SHOT mid-fling screenshots, synthetic fixtures (#555)"
  timeout 60 adb logcat -d -s ATLAS_SHOT:V || true
  echo "::endgroup::"
  if ! grep -Fq 'OK (1 test)' "$fling_capture"; then
    echo "::error::#555 thumbnail fling benchmark did not pass"
    timeout 30 adb logcat -d -b crash -t 300 || true
    exit 1
  fi
  echo "NOTICE: opt-in benchmark head; full emulator suite skipped on purpose"
  exit 0
fi

# Opt-in stress run (docs/testing/EMULATOR_TESTS.md, "Stress a test"). A
# head that commits scripts/ci-opt-in/stress-classes runs ONLY the tests it
# lists, each as its own instrumentation run, on every shard: each shard is
# an independent emulator, so one dispatch gives 3 x count samples in minutes
# instead of one sample per full suite. One "<count> <Class or Class#method>"
# per line. Remove the file before review: the static guard fails while the file exists.
if [[ -f scripts/ci-opt-in/stress-classes && "${ATLAS_SYNTHETIC_MISMATCH:-0}" != "1" ]]; then
  if [[ "$run_upgrade" != "1" ]]; then
    gradle :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --stacktrace
  fi
  adb install -r "$NEW"
  adb install -r "$TEST"
  adb logcat -G 16M || true
  stress_fail=0
  stress_out=/tmp/atlas-stress.txt
  while read -r stress_count stress_target || [[ -n "${stress_count:-}${stress_target:-}" ]]; do
    [[ -z "${stress_count:-}" || "$stress_count" == \#* ]] && continue
    if [[ ! "$stress_count" =~ ^[0-9]{1,2}$ ||
          ! "${stress_target:-}" =~ ^[A-Za-z0-9_.]+(#[A-Za-z0-9_]+)?$ ]]; then
      echo "::error::Bad scripts/ci-opt-in/stress-classes line: $stress_count ${stress_target:-}"
      exit 1
    fi
    for ((stress_run = 1; stress_run <= stress_count; stress_run++)); do
      adb logcat -c || true
      # </dev/null: adb shell would otherwise read the rest of the list.
      # #440: the listener self-test needs its opt-in flag.
      stress_extra=(-e listener "$LISTENER")
      if [[ "$stress_target" == nl.atlas.gallery.testkit.AtlasRunListenerSelfTest* ]]; then
        stress_extra+=(-e atlas_listener_selftest true)
      fi
      adb shell am instrument -w -r "${stress_extra[@]}" -e class "$stress_target" "$RUNNER" \
        > "$stress_out" 2>&1 < /dev/null || true
      if grep -Eq '^OK \([0-9]+ tests?\)' "$stress_out"; then
        echo "STRESS $stress_target run $stress_run/$stress_count: PASS"
      else
        echo "STRESS $stress_target run $stress_run/$stress_count: FAIL"
        stress_fail=1
        grep -E 'INSTRUMENTATION_STATUS: (test|stack)=|^Error in |^Tests run|^FAILURES|AssertionError|Exception' \
          "$stress_out" | cut -c1-600 | head -60 || true
      fi
      echo "::group::STRESS $stress_target run $stress_run logcat"
      timeout 30 adb logcat -d -v time -s ATLAS_TESTKIT:V ATLAS_PERF602:V ATLAS_PINCH:V ATLAS_GROUP_IME:V ATLAS_EDIT2:V \
        ATLAS_TOUCH1:V ATLAS_WINDOWS:V AtlasSystemWindows:V AtlasUiWait:E ImeTracker:I ATLAS_HANG:V || true
      echo "::endgroup::"
    done
  done < scripts/ci-opt-in/stress-classes
  echo "NOTICE: opt-in stress head; full emulator suite skipped on purpose"
  exit "$stress_fail"
fi

# #440: normal suite shards check the emulator keyboard and record baseline drift
# without changing U4 discovery, isolated tests, or the screenshot evidence.
keyboard_health_440() {
  local health_out="ui-evidence/keyboard-health-shard${SHARD_INDEX}.txt"
  local health_log="ui-evidence/keyboard-health-log-shard${SHARD_INDEX}.txt"
  local status=0
  mkdir -p ui-evidence
  adb install -r "$NEW"
  adb install -r "$TEST"
  adb shell am instrument -w -r -e atlas_keyboard_health true -e listener "$LISTENER" \
    -e class nl.atlas.gallery.testkit.KeyboardHealthTest "$RUNNER" > "$health_out" 2>&1 < /dev/null || status=$?
  timeout 30 adb logcat -d -v brief -s ATLAS_KEYBOARD_HEALTH:V ATLAS_DIAG:V > "$health_log" 2>&1 || true
  if [[ "$status" == "0" ]] && grep -Fq 'OK (1 test)' "$health_out" && grep -Fq 'PASS keyboard opened' "$health_log"; then
    echo "PASS: keyboard health check: $(grep -F 'PASS keyboard opened' "$health_log" | head -1)"
  else
    cat "$health_out"
    cat "$health_log"
    echo "::error::IME unavailable on this emulator; status=$status; full device report in $health_log and instrumentation in $health_out"
    return 1
  fi
}

# Preserve normal viewer/filmstrip checks and their real PNG screenshots.
# If the mismatch lane replaced the fixture with signer B, Gradle must
# retain the same environment or it will attempt to install signer A again.
# D2-5p scale lines (FaceIndexStoreScaleAndroidTest) go to logcat; keep a
# buffer large enough for the whole suite and print them even on failure.
connected_status=0
# #1040: heavy native tests run in their own app process, after the main suite.
# The whole shard shares one instrumentation process, which already holds about
# 2 GB (RSS + swap) when LocalEraseInstrumentedTest starts; lmkd then killed it
# 21-26 s into the 50 MP erase await (4 of 6 shard-1 first attempts on 12-09,
# #1040 comment 7557434644). Both shards' main runs exclude these classes; the
# last shard (or an unsharded run) runs all of them once, unsharded, in a fresh
# process, so each test still runs exactly once per workflow run. (A shard filter
# here could leave a shard with zero tests.) Tests, fixtures, assertions and
# timeouts are unchanged. Under the U4 class partition (#989) these classes are
# left out of every shard's selector and belong to the last shard, which runs this
# fresh-process pass; ci_suite_partition.py ISOLATED_1040 must name the same set.
isolated_1040_classes="nl.atlas.gallery.featureaiedit.provider.local.LocalEraseInstrumentedTest,nl.atlas.gallery.benchmark.ExecutionProviderBenchmarkTest,nl.atlas.gallery.benchmark.VisualSearchModelBenchmarkTest"
isolated_1040_status=0
# #1460: set here so the upgrade-only phase (no suite, no probe) still reads 0 at exit.
probe_status=0
if [[ "$run_suite" == "1" ]]; then
adb logcat -G 16M || true
adb logcat -c || true
shard_args=()
if [[ "$PHASES" == "suite" ]]; then
  partition_count="$(sed -n 's/^SHARD_COUNT = //p' scripts/ci_suite_partition.py)"
  [[ "$SHARD_COUNT" == "$partition_count" && "${GITHUB_ACTIONS:-}" == "true" ]] || {
    echo "::error::Class partition requires the ${partition_count:-?} hosted suite shards, not $SHARD_COUNT"; exit 1;
  }
  [[ "$(adb devices | awk '$2 == "device" {n++} END {print n+0}')" == "1" &&
     "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == "1" ]] || {
    echo "::error::Class discovery requires exactly one isolated emulator"; exit 1;
  }
  mkdir -p ui-evidence
  bash scripts/ci_machine_watch.sh "ui-evidence/machine-shard$SHARD_INDEX.txt" &
  machine_watch_pid=$!
  gradle :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --stacktrace
  adb install -r "$NEW"
  adb install -r "$TEST"
  # Each shard independently discovers the unfiltered runner inventory, including
  # parameterized methods. No test body executes during the log-only pass.
  # #1460: @MediaLocationProbeOnly classes run only in the isolated permission
  # probe and every shard run excludes them (notAnnotation below), so discovery
  # leaves them out too; else verify expects them in a shard's XML.
  timeout 120 adb shell am instrument -w -r -e log true -e notAnnotation nl.atlas.gallery.MediaLocationProbeOnly "$RUNNER" > ui-evidence/suite-discovery.txt
  if [[ -n "${ATLAS_CARRY_PLAN:-}" ]]; then
    # U6 (#991): a carry run executes on one shard only the classes whose source
    # changed or that did not pass in the previous run; the emulator-ui aggregate
    # proves every other discovered test passed there (ci_emulator_carry_forward.py).
    [[ "$SHARD_INDEX" == "0" ]] || { echo "::error::Carry runs on shard 0 only"; exit 1; }
    python3 scripts/ci_emulator_carry_forward.py rerun ui-evidence/suite-discovery.txt "$ATLAS_CARRY_PLAN" > ui-evidence/carry-selector.txt
    cat ui-evidence/carry-selector.txt
    selector="$(sed -n 's/^main=//p' ui-evidence/carry-selector.txt)"
    carry_isolated_1040="$(sed -n 's/^isolated=//p' ui-evidence/carry-selector.txt)"
    echo "ATLAS_CARRY rerun main=${selector:-(none)} isolated=${carry_isolated_1040:-(none)}"
    if [[ -z "$selector" ]]; then
      # An empty class filter would run every test. Skip only the next connected
      # Gradle call, the main suite below, once; every other Gradle call runs.
      gradle() {
        if [[ "${1:-}" == ":app:connectedDebugAndroidTest" ]]; then
          unset -f gradle
          echo "ATLAS_CARRY no main-suite class to rerun; Gradle not started"
          return 0
        fi
        command gradle "$@"
      }
    fi
  else
    selector="$(python3 scripts/ci_suite_partition.py select ui-evidence/suite-discovery.txt "$SHARD_INDEX")"
    [[ -n "$selector" ]] || { echo "::error::Empty class selector"; exit 1; }
    printf '%s\n' "$selector" > ui-evidence/suite-selector.txt
  fi
  # Remove only the two disposable hosted-emulator packages so Gradle starts
  # the selected suite with the same fresh app state as before discovery.
  adb uninstall nl.atlas.gallery.test
  adb uninstall nl.atlas.gallery
  shard_args=(-Pandroid.testInstrumentationRunnerArguments.class="$selector")
elif [[ "$SHARD_COUNT" -gt 1 ]]; then
  shard_args=(-Pandroid.testInstrumentationRunnerArguments.numShards="$SHARD_COUNT"
    -Pandroid.testInstrumentationRunnerArguments.shardIndex="$SHARD_INDEX")
fi
# #968 / #1110: one display for the whole connected suite. S24DisplayRule used
# to switch to 1080x2340 at 450 dpi and back around each of 275 tests. The
# emulator's launcher rebuilds the navigation bar 0.4 to 3.4 s after every
# such change: a test that measured in between saw its content area move by
# 3.2 dp (run 46357275671), and each rebuild destroys a render context, which
# took the launcher down five times in one shard (run 46479977805,
# ReferenceQueueDaemon timed out on HardwareRenderer$DestroyContextRunnable).
# Set here, the rule finds the display it wants and changes nothing. Gradle
# needs over a minute to install and start, so the bar is settled before the
# first test. The steps after the suite keep the emulator's own display.
s24_display_968() {
  local out status=0 state
  if [[ "$1" == set ]]; then
    out="$( { adb shell wm size 1080x2340 && adb shell wm density 450; } 2>&1)" || status=$?
  else
    out="$( { adb shell wm size reset && adb shell wm density reset; } 2>&1)" || status=$?
  fi
  state="$( { adb shell wm size; adb shell wm density; } 2>&1 | tr -d '\r' | tr '\n' ' ' )" || true
  echo "#968 display ($1): exit=$status ${out:+output: $out }state: $state"
  if [[ "$1" == set ]] && ! { [[ "$state" == *"Override size: 1080x2340"* ]] && [[ "$state" == *"Override density: 450"* ]]; }; then
    echo "::warning::#968 the suite display is not 1080x2340 at 450 dpi; S24DisplayRule will change it around each test again"
  fi
  return 0
}
# #1635: DisplayManager can report the profile cutout while WindowManager still
# holds an empty one (run 48227386441: `dumpsys display` cutoutSpec={M 507,64 ...},
# `dumpsys window displays` mDisplayCutout insets Rect(0, 0 - 0, 0) after the
# override; apps saw displayCutout=null until a landscape test's `wm size`
# change at 04:44). WindowManager rereads the cutout on a display change, so
# while it is empty, cycle the size override and read again. Raw reads kept; a
# cutout that never arrives warns and writes the full dumps, it never stops.
wm_cutout_1635() {
  local attempt status=0 read_status=0 out insets windows=""
  for attempt in $(seq 1 "${ATLAS_WM_CUTOUT_ATTEMPTS:-10}"); do
    read_status=0
    windows="$(timeout 30 adb shell dumpsys window displays 2>&1 | tr -d '\r')" || read_status=$?
    insets="$(grep -oE 'mDisplayCutout=DisplayCutout\{insets=Rect\([^)]*\)' <<< "$windows" | head -1 || true)"
    if [[ -n "$insets" && "$insets" != *"Rect(0, 0 - 0, 0)"* ]]; then
      echo "#1635 window cutout present (read $attempt): $insets"
      return 0
    fi
    echo "#1635 window cutout empty (read $attempt, dumpsys window displays exit=$read_status): ${insets:-<no mDisplayCutout line>}; cycling the size override"
    status=0
    out="$( { adb shell wm size reset && adb shell wm size 1080x2340; } 2>&1)" || status=$?
    echo "#1635 wm size reset + 1080x2340: exit=$status${out:+ output: $out}"
    sleep "${ATLAS_WM_CUTOUT_SETTLE_S:-3}"
  done
  local raw="ui-evidence/diag-1635-window-shard${SHARD_INDEX}.txt"
  mkdir -p ui-evidence || true
  { echo "===== dumpsys window displays exit=$read_status ====="; echo "$windows"
    echo "===== dumpsys display ====="; timeout 30 adb shell dumpsys display 2>&1 || echo "exit=$?"
    echo "===== cmd overlay list ====="; timeout 30 adb shell cmd overlay list 2>&1 || echo "exit=$?"; } > "$raw" || true
  echo "::warning::#1635 WindowManager still has no display cutout after ${ATLAS_WM_CUTOUT_ATTEMPTS:-10} size cycles; cutout-dependent tests (Design6QuietStates, ViewerLightSystemBars) may fail. Full dumps: $raw"
  return 0
}
# #1354: observe the exact JUnit order on shard 1 (or an unsharded run).
# Stream the dedicated tag before the suite, not a late ring-buffer excerpt.
# No diagnostic read changes a test verdict or resets the display.
display_boundary_pid=""
display_boundary_file="ui-evidence/diag-1354-display-shard${SHARD_INDEX}.txt"
display_boundary_1354_start() {
  if [[ "$SHARD_INDEX" == "1" || "$SHARD_COUNT" == "1" ]]; then
    mkdir -p ui-evidence
    shard_args[${#shard_args[@]}-1]=-Pandroid.testInstrumentationRunnerArguments.listener="$LISTENER,nl.atlas.gallery.ShardDisplayBoundaryListener"
    adb logcat -v threadtime -s ATLAS_DISPLAY_BOUNDARY:V '*:S' > "$display_boundary_file" 2>&1 &
    display_boundary_pid=$!
  fi
}
display_boundary_1354_stop() {
  if [[ -n "$display_boundary_pid" ]]; then
    local stop_status=0 stream_status=0
    if kill -0 "$display_boundary_pid" 2>/dev/null; then
      kill "$display_boundary_pid" 2>> "$display_boundary_file" || stop_status=$?
    fi
    wait "$display_boundary_pid" || stream_status=$?
    printf '\n===== host stop exit=%s; adb logcat exit=%s (143 is host-requested SIGTERM) =====\n' \
      "$stop_status" "$stream_status" >> "$display_boundary_file"
    echo "#1354 boundary stream: $display_boundary_file (adb logcat exit=$stream_status)"
    display_boundary_pid=""
  fi
}
# #1354: bracket the unchanged host override, retaining each raw read and status.
display_startup_1354() {
  if [[ "$SHARD_INDEX" != "1" && "$SHARD_COUNT" != "1" ]]; then return 0; fi
  local phase="$1" file="ui-evidence/diag-1354-startup-shard${SHARD_INDEX}.txt"
  local command status
  local -a args
  mkdir -p ui-evidence || { echo "::warning::#1354 cannot create startup evidence directory"; return 0; }
  {
    printf '\n===== phase=%s host_start=%s =====\n' "$phase" "$(date -u +%Y-%m-%dT%H:%M:%S.%NZ)"
    for command in 'cat /proc/uptime' 'wm size' 'wm density' 'cmd overlay list' 'dumpsys display' 'dumpsys window displays' 'settings get system user_rotation' 'settings get system accelerometer_rotation' 'cat /proc/uptime'; do
      read -r -a args <<< "$command"
      status=0
      printf '===== adb shell %s host_start=%s =====\n' "$command" "$(date -u +%Y-%m-%dT%H:%M:%S.%NZ)"
      timeout 60 adb shell "${args[@]}" 2>&1 || status=$?
      printf '\nexit=%s\nhost_end=%s\n' "$status" "$(date -u +%Y-%m-%dT%H:%M:%S.%NZ)"
    done
    printf '===== phase=%s host_end=%s =====\n' "$phase" "$(date -u +%Y-%m-%dT%H:%M:%S.%NZ)"
  } >>"$file" || echo "::warning::#1354 startup evidence write failed: $file"
  return 0
}
# #1460 checkpoint: record actual install grants and explicitly request the
# location permission on one shard, without mixing it into ordinary tests.
media_location_probe_1460() {
  local mode p phase status=0 result=0
  local pkg=nl.atlas.gallery
  local location=android.permission.ACCESS_MEDIA_LOCATION
  local images=android.permission.READ_MEDIA_IMAGES
  local video=android.permission.READ_MEDIA_VIDEO
  local selected=android.permission.READ_MEDIA_VISUAL_USER_SELECTED
  local dir="ui-evidence/diag-1460-shard${SHARD_INDEX}"
  mkdir -p "$dir"
  # A fresh/reinstalled candidate must be observed before any explicit grant.
  # Shard 0 built the APKs during upgrade; other shards skip that build.
  if [[ "$SHARD_INDEX" != "0" ]]; then
    gradle :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --stacktrace || return 1
  fi
  adb install -r "$NEW" 2>&1 | tee "$dir/install-app.txt" || return 1
  adb install -r "$TEST" 2>&1 | tee "$dir/install-test.txt" || return 1
  diag_full_1110 "$dir/grants.txt" post-install adb shell dumpsys package nl.atlas.gallery
  adb shell pm revoke "$pkg" "$location" >>"$dir/grants.txt" 2>&1 || return 1
  diag_full_1110 "$dir/grants.txt" initial-denied adb shell dumpsys package nl.atlas.gallery
  if [[ "$SHARD_INDEX" != 0 ]]; then return 0; fi
  for mode in full partial denied picker; do
    # Revocations happen between instrumentation processes, never inside one.
    for p in "$location" "$images" "$video" "$selected"; do
      adb shell pm revoke "$pkg" "$p" >>"$dir/grants.txt" 2>&1 || return 1
      adb shell pm clear-permission-flags "$pkg" "$p" user-set user-fixed >>"$dir/grants.txt" 2>&1 || return 1
    done
    case "$mode" in
      full)
        adb shell pm grant "$pkg" "$images" >>"$dir/grants.txt" 2>&1 || return 1
        adb shell pm grant "$pkg" "$video" >>"$dir/grants.txt" 2>&1 || return 1 ;;
      partial)
        adb shell pm grant "$pkg" "$selected" >>"$dir/grants.txt" 2>&1 || return 1 ;;
    esac
    diag_full_1110 "$dir/grants.txt" "$mode-before" adb shell dumpsys package nl.atlas.gallery
    status=0
    adb shell am instrument -w -r -e atlasMediaLocationMode "$mode" \
      -e class nl.atlas.gallery.MediaLocationPermissionProbeTest "$RUNNER" >"$dir/$mode-instrumentation.txt" 2>&1 || status=$?
    echo "instrumentation exit=$status" >>"$dir/$mode-instrumentation.txt"
    cat "$dir/$mode-instrumentation.txt"
    diag_full_1110 "$dir/grants.txt" "$mode-after" adb shell dumpsys package nl.atlas.gallery
    diag_full_1110 "$dir/$mode-logcat.txt" "$mode log" adb logcat -d -v threadtime -s ATLAS_LOCATION1460:I
    cat "$dir/$mode-logcat.txt"
    for phase in before after dialog picker-choice picker-grid picker-result settings-app settings-permissions settings-photo-detail; do
      p="/data/local/tmp/atlas-ui-evidence/diag-1460-$mode-$phase.png"
      if adb shell test -f "$p"; then
        adb pull "$p" "$dir/$mode-$phase.png" || result=1
        adb shell rm "$p" || result=1
      elif [[ "$phase" == before || "$phase" == after || ( "$mode" == picker && "$phase" == picker-* ) || ( ( "$mode" == denied || "$mode" == picker ) && "$phase" == settings-* ) ]]; then
        echo "::error::#1460 missing $mode $phase screenshot"
        result=1
      fi
    done
    for phase in dialog picker-choice picker-grid picker-result settings-app settings-permissions settings-photo-detail; do
      p="/data/local/tmp/atlas-ui-evidence/diag-1460-$mode-$phase.txt"
      if adb shell test -f "$p"; then
        adb pull "$p" "$dir/$mode-$phase.txt" || result=1
        adb shell rm "$p" || result=1
      elif [[ ( "$mode" == picker && "$phase" == picker-* ) || ( ( "$mode" == denied || "$mode" == picker ) && "$phase" == settings-* ) ]]; then
        echo "::error::#1460 missing $mode $phase hierarchy"
        result=1
      fi
    done
    if [[ "$status" != 0 ]] || ! grep -Fq 'OK (1 test)' "$dir/$mode-instrumentation.txt" ||
      grep -Eq 'FAILURES!!!|INSTRUMENTATION_FAILED|INSTRUMENTATION_ABORTED|shortMsg=' "$dir/$mode-instrumentation.txt"; then
      echo "::error::#1460 $mode permission observation failed; raw output in $dir"
      result=1
    fi
    # Full mode's explicit runtime request is the only grant source for
    # this separate process. A denied or missing grant must fail its test.
    if [[ "$mode" == "full" ]]; then
      status=0
      adb shell am instrument -w -r -e class nl.atlas.gallery.GrantedAlbumCopyMetadataTest,nl.atlas.gallery.GrantedSameSpotExifReaderTest "$RUNNER" >"$dir/granted-copy-instrumentation.txt" 2>&1 || status=$?
      echo "instrumentation exit=$status" >>"$dir/granted-copy-instrumentation.txt"
      cat "$dir/granted-copy-instrumentation.txt"
      diag_full_1110 "$dir/granted-copy-logcat.txt" "granted copy log" adb logcat -d -v threadtime -s ATLAS_PERF10:I
      cat "$dir/granted-copy-logcat.txt"
      diag_full_1110 "$dir/grants.txt" granted-copy-after adb shell dumpsys package nl.atlas.gallery
      # #1774: the same isolated grant also proves the SAME-SPOT EXIF reader.
      if [[ "$status" != 0 ]] || ! grep -Fq 'OK (2 tests)' "$dir/granted-copy-instrumentation.txt" ||
        ! grep -Fq 'INSTRUMENTATION_STATUS: class=nl.atlas.gallery.GrantedAlbumCopyMetadataTest' "$dir/granted-copy-instrumentation.txt" ||
        ! grep -Fq 'INSTRUMENTATION_STATUS: class=nl.atlas.gallery.GrantedSameSpotExifReaderTest' "$dir/granted-copy-instrumentation.txt" ||
        grep -Eq 'FAILURES!!!|INSTRUMENTATION_FAILED|INSTRUMENTATION_ABORTED|shortMsg=' "$dir/granted-copy-instrumentation.txt"; then
        echo "::error::#1460 isolated granted copy proof failed; raw output in $dir"
        result=1
      fi
    fi
    adb shell pm revoke "$pkg" "$location" >>"$dir/grants.txt" 2>&1 || return 1
  done
  # Leave the ordinary suite in a denied location state; Android tests assert
  # it again after Gradle's own reinstall rather than relying on this snapshot.
  for p in "$location" "$images" "$video" "$selected"; do
    adb shell pm revoke "$pkg" "$p" >>"$dir/grants.txt" 2>&1 || return 1
    adb shell pm clear-permission-flags "$pkg" "$p" user-set user-fixed >>"$dir/grants.txt" 2>&1 || return 1
  done
  diag_full_1110 "$dir/grants.txt" final-denied adb shell dumpsys package nl.atlas.gallery
  return "$result"
}
media_location_probe_1460 || probe_status=$?
# On an early error, try to revoke again before any ordinary instrumentation.
adb shell pm revoke nl.atlas.gallery android.permission.ACCESS_MEDIA_LOCATION || exit 1
if [[ "$probe_status" != 0 ]]; then
  echo "::error::#1460 isolated permission probe failed (exit=$probe_status); ordinary suite still runs after location revoke"
fi
shard_args+=(-Pandroid.testInstrumentationRunnerArguments.notAnnotation=nl.atlas.gallery.MediaLocationProbeOnly)
# #1635 entries 12-15 (Design6QuietStates x2, ViewerLightSystemBars x2): the AVD
# is a pixel_6, but the emulator turns on its device-profile overlays
# (com.android.internal/systemui.emulation.pixel_6) some time after boot. In 26
# of 127 shard-1 jobs (12-07..12-09) the suite started at 24-29 s uptime with
# both overlays still `[ ]`: displayCutout=null from the first test, a shorter
# status bar, the People header and Photos date moved into the blank check's
# excluded top band ("is blank ... #F0F0F0"), and the viewer saw a zero
# landscape cutout. Same SHA passed in the next run (87a7066b: 47975077627 red,
# 47975202308 green, overlays `[x]`). Turn the profile on here, before the
# display override, and wait until the display reports its cutout. Raw output
# of every read is kept; a cutout that never arrives is a warning, not a stop.
emulator_profile_1635() {
  local profile="${ATLAS_EMULATOR_PROFILE:-pixel_6}" pkg list status out display
  local deadline=$((SECONDS + ${ATLAS_PROFILE_WAIT_S:-60}))
  for pkg in "com.android.internal.emulation.$profile" "com.android.systemui.emulation.$profile"; do
    status=0
    list="$(timeout 30 adb shell cmd overlay list 2>&1 | tr -d '\r')" || status=$?
    if grep -qxF "[x] $pkg" <<< "$list"; then
      echo "#1635 profile overlay $pkg already enabled"
      continue
    fi
    echo "#1635 profile overlay $pkg not enabled (overlay list exit=$status): $(grep -F "$pkg" <<< "$list" || echo "<no line; full list follows>"; grep -qF "$pkg" <<< "$list" || echo "$list")"
    status=0
    out="$(timeout 30 adb shell cmd overlay enable --user 0 "$pkg" 2>&1)" || status=$?
    echo "#1635 cmd overlay enable --user 0 $pkg: exit=$status${out:+ output: $out}"
  done
  while :; do
    status=0
    display="$(timeout 30 adb shell dumpsys display 2>&1 | tr -d '\r')" || status=$?
    if grep -q 'cutoutSpec={M ' <<< "$display"; then
      echo "#1635 display cutout present after ${SECONDS}s script time: $(grep -o 'cutout DisplayCutout{insets=Rect([^)]*)' <<< "$display" | head -1)"
      return 0
    fi
    if (( SECONDS >= deadline )); then
      local raw="ui-evidence/diag-1635-profile-shard${SHARD_INDEX}.txt"
      mkdir -p ui-evidence || true
      { echo "===== dumpsys display exit=$status ====="; echo "$display"
        echo "===== cmd overlay list ====="; timeout 30 adb shell cmd overlay list 2>&1 || echo "exit=$?"; } > "$raw" || true
      echo "::warning::#1635 no display cutout after the profile wait (dumpsys display exit=$status); cutout-dependent tests (Design6QuietStates, ViewerLightSystemBars) may fail. Full dumpsys display and overlay list: $raw"
      return 0
    fi
    sleep 2
  done
}
# Run only after U4 unfiltered discovery, before any normal selected tests.
keyboard_health_440 || exit 1
# Register baseline on every shard, retaining the #1354 observer on shard 1.
shard_args+=(-Pandroid.testInstrumentationRunnerArguments.listener="$LISTENER")
if [[ "$PHASES" == "suite" ]]; then
  python3 scripts/ci_codec_watch.py "ui-evidence/codec-shard$SHARD_INDEX.txt" &
  codec_watch_pid=$!
fi
emulator_profile_1635
display_boundary_1354_start
display_startup_1354 before-set
s24_display_968 set
wm_cutout_1635
display_startup_1354 after-set
gradle :app:connectedDebugAndroidTest "${shard_args[@]}" \
  -Pandroid.testInstrumentationRunnerArguments.notClass="$isolated_1040_classes" \
  --no-daemon --stacktrace || connected_status=$?
launcher_anr_report_1110 "after the suite"
display_boundary_1354_stop
s24_display_968 reset
if [[ "$PHASES" == "suite" ]]; then
  if kill -0 "$codec_watch_pid" 2>/dev/null; then kill "$codec_watch_pid" || true; fi
  codec_status=0
  wait "$codec_watch_pid" || codec_status=$?
  codec_watch_pid=""
  # Only confirmed starvation skips isolated tests and diagnostic retries.
  if [[ "$codec_status" == 42 ]]; then
    if [[ "$connected_status" != 0 ]]; then exit "$connected_status"; fi
    exit 42
  fi
  if [[ "$codec_status" != 0 ]]; then echo "::warning::Codec watcher exited $codec_status"; fi
fi
fresh_process_1040() {
  # Runs on the emulator's own display (these tests have no UI or display rule).
  # A second connectedDebugAndroidTest replaces the first run's results, so park
  # them, run the isolated set, file its results under connected-isolated-1040/
  # (same artifact paths), and put the main results back. Its failure fails the
  # shard like any other test (exit status checked at the end of this script).
  local results=app/build/outputs/androidTest-results reports=app/build/reports/androidTests
  local park=/tmp/atlas-1040-main moved=0 status=0
  if [[ -n "${ATLAS_CARRY_PLAN:-}" ]]; then
    # U6 carry run: only the isolated classes the carry plan reruns, on shard 0.
    local isolated_1040_classes="$carry_isolated_1040"
    [[ -n "$isolated_1040_classes" ]] || { echo "#1040 carry run: no isolated class to rerun"; return 0; }
  elif [[ "$SHARD_INDEX" != "$((SHARD_COUNT - 1))" ]]; then
    echo "#1040 isolated heavy native tests run on shard $((SHARD_COUNT - 1)), not here"
    return 0
  fi
  rm -rf "$park" && mkdir -p "$park"
  [[ -d "$results/connected" ]] && mv "$results/connected" "$park/results" && moved=1
  [[ -d "$reports/connected" ]] && mv "$reports/connected" "$park/reports"
  echo "::group::#1040 isolated heavy native tests (fresh app process, shard $SHARD_INDEX)"
  gradle :app:connectedDebugAndroidTest \
    -Pandroid.testInstrumentationRunnerArguments.class="$isolated_1040_classes" \
    --no-daemon --stacktrace || status=$?
  echo "#1040 isolated run exit=$status"
  echo "::endgroup::"
  rm -rf "$results/connected-isolated-1040" "$reports/connected-isolated-1040"
  [[ -d "$results/connected" ]] && mv "$results/connected" "$results/connected-isolated-1040"
  [[ -d "$reports/connected" ]] && mv "$reports/connected" "$reports/connected-isolated-1040"
  if [[ "$moved" == 1 ]]; then mv "$park/results" "$results/connected"; fi
  [[ -d "$park/reports" ]] && mkdir -p "$reports" && mv "$park/reports" "$reports/connected"
  echo "#1040 isolated results: $results/connected-isolated-1040 (ATLAS_MEM v1 lines in its per-test logcat)"
  return "$status"
}
fresh_process_1040 || isolated_1040_status=$?
echo "::group::ATLAS_BASELINE drift and ATLAS_DIAG failure state (#440)"
timeout 30 adb logcat -d -v brief -s ATLAS_BASELINE:V ATLAS_DIAG:V || echo "ATLAS_BASELINE logcat unavailable (device gone or timed out)"
echo "::endgroup::"
echo "::group::ATLAS_PERF10 synthetic MediaStore observer acceptance"
# Synthetic-only metrics/flag categories from GalleryMediaStoreObserverJourneyTest.
# Keep the bounded query even on a failed test so review can read the p50.
timeout 30 adb logcat -d -s ATLAS_PERF10:I || echo "ATLAS_PERF10 logcat unavailable (device gone or timed out)"
echo "::endgroup::"
echo "::group::ATLAS_PERF_VIEW5 viewer body recompositions during a 30-step pinch (#1220)"
# ViewerDoubleTapZoomMotionTest: synthetic legacy-vs-candidate counts; printed even on failure.
timeout 30 adb logcat -d -s ATLAS_PERF_VIEW5:I || echo "ATLAS_PERF_VIEW5 logcat unavailable (device gone or timed out)"
echo "::endgroup::"
echo "::group::ATLAS_PERF602 cold-start checkpoint vs full rescan, 2,000 synthetic images (#602)"
# ColdStartCheckpointBenchmarkTest: synthetic-only timings; printed even on failure.
timeout 30 adb logcat -d -s ATLAS_PERF602:I || echo "ATLAS_PERF602 logcat unavailable (device gone or timed out)"
echo "::endgroup::"
echo "::group::ATLAS_EDIT2 editor renderer agreement and EMULATOR timings (#632)"
# EditorRendererGpuTest/EditorRendererBudgetTest: diff maxima and BUDGETS.md records
# on synthetic images only; printed even when the suite failed.
timeout 30 adb logcat -d -s ATLAS_EDIT2:I || echo "ATLAS_EDIT2 logcat unavailable (device gone or timed out)"
echo "::endgroup::"
echo "::group::ATLAS_RESUME620 recents-resume People/visual retention timeline"
# #620: aggregate counts, epoch changes and gap counts only (no IDs or names),
# from PeopleVisualResumeRetentionTest; printed even when the suite failed.
timeout 30 adb logcat -d -s ATLAS_RESUME620:I || echo "ATLAS_RESUME620 logcat unavailable (device gone or timed out)"
echo "::endgroup::"
echo "::group::ATLAS_SCALE synthetic SQLite measurements"
# Bounded (run 43076916972): if the device died with the tests, plain `adb logcat` blocks on
# "- waiting for device -" until the job cap and turns a red shard into a cancel.
timeout 30 adb logcat -d -s ATLAS_SCALE:I || echo "ATLAS_SCALE logcat unavailable (device gone or timed out)"
echo "::endgroup::"
fi  # run_suite
# #417 PERF-7a: debug StrictMode baseline on shard 1 (or an unsharded run).
# Report-only: a violation never fails the shard, and a missing report is a
# warning that Review checks. It runs before the suite's own exit status is
# applied, so an unrelated red test still leaves the baseline in the log.
# The debug provider stays a no-op until this step creates its marker file, so
# the suite above ran without StrictMode.
strictmode_baseline_417() {
  local pkg=nl.atlas.gallery
  # connectedDebugAndroidTest uninstalls its APKs when it returns.
  adb install -r "$NEW" >/dev/null || { echo "::warning::#417 reinstall failed"; return 0; }
  adb install -r "$TEST" >/dev/null || { echo "::warning::#417 test APK reinstall failed"; return 0; }
  local marker=files/atlas-strictmode-baseline
  adb shell pm grant "$pkg" android.permission.READ_MEDIA_IMAGES || true
  adb shell pm grant "$pkg" android.permission.READ_MEDIA_VIDEO || true
  # A fresh install has no files/ directory until the app first runs.
  if ! adb shell run-as "$pkg" sh -c "'mkdir -p files && touch $marker'"; then
    echo "::warning::#417 could not create the debug StrictMode marker"; return 0
  fi
  echo "::group::#417 cold start, am start -W, debug StrictMode on"
  adb logcat -c || true
  local totals=() i out total
  for i in 0 1 2 3 4 5; do
    adb shell am force-stop "$pkg"
    out="$(adb shell am start -W -n "$pkg/.MainActivity" | tr -d '\r' || true)"
    total="$(sed -n 's/^TotalTime: *//p' <<< "$out")"
    echo "launch $i $(grep -E '^(LaunchState|TotalTime):' <<< "$out" | tr '\n' ' ')"
    # Launch 0 is the first after this shard's reinstall; 1-5 are the sample.
    [[ "$i" != "0" && "$total" =~ ^[0-9]+$ ]] && totals+=("$total")
    sleep 4
  done
  if (( ${#totals[@]} > 0 )); then
    printf '%s\n' "${totals[@]}" | sort -n | awk '{v[NR]=$1} END {
      p50=v[int((NR-1)*0.5+0.5)+1]; p95=v[int((NR-1)*0.95+0.5)+1];
      printf "STRICT cold-start n=%d p50_ms=%d p95_ms=%d (am start -W TotalTime, launches 1-%d)\n", NR, p50, p95, NR }'
  else
    echo "STRICT cold-start unavailable: no TotalTime from am start -W"
  fi
  echo "STRICT cold-start violations: $(timeout 30 adb logcat -d -v brief -s StrictMode:D |
    grep -c 'StrictMode policy violation' || true) logged over 6 launches"
  timeout 30 adb logcat -d -v brief -s StrictMode:D | head -n 900 || true
  echo "::endgroup::"
  adb shell am force-stop "$pkg"
  adb logcat -c || true
  local capture=/tmp/atlas-strictmode-417.txt
  adb shell am instrument -w -r -e atlas_strictmode_baseline true \
    -e class nl.atlas.gallery.StrictModeBaselineTest "$RUNNER" > "$capture" 2>&1 || true
  tail -n 40 "$capture"
  echo "::group::#417 first-open flows (ATLAS_STRICT, synthetic MediaStore PNGs)"
  timeout 30 adb logcat -d -v brief -s ATLAS_STRICT:I || echo "ATLAS_STRICT logcat unavailable"
  echo "::endgroup::"
  if ! grep -Fq 'OK (1 test)' "$capture"; then
    echo "::warning::#417 StrictMode baseline test did not pass; no first-open table this run"
    timeout 30 adb logcat -d -b crash -t 300 || true
  fi
  adb shell run-as "$pkg" rm -f "$marker" || true
  adb shell am force-stop "$pkg"
}

# BRAND-L3 / U2 #986: the platform starting window exists outside the app process, so its
# cold-start proof must also run outside instrumentation. In-process force-stop terminates the
# target package that hosts the instrumentation. Keep this independent from test quarantine.
lapis_cold_start_splash_986() {
  local pkg=nl.atlas.gallery remote=/data/local/tmp/atlas-ui-evidence
  local original density theme night launch frame start_out start_pid selected note
  local diag_file diag_pid frames capture_pid launched
  local launch_failed=0 splash_failed=0

  adb install -r "$NEW" >/dev/null
  adb shell mkdir -p "$remote"
  original="$(adb shell cmd uimode night | tr -d '\r' | sed -n 's/^Night mode: //p')"
  density="$(adb shell wm density | tr -d '\r' | sed -n 's/.*Physical density: *//p' | tail -1)"
  [[ "$density" =~ ^[0-9]+$ ]] || { echo "::error::U2 splash could not read display density"; return 1; }

  # The instrumentation before this phase leaves its own empty activity open in the test APK's
  # process, sometimes still under its white starting window (#2086).
  adb shell am force-stop "$pkg.test"

  # Preserve #925's lifecycle boundary: start no task until Launcher owns a stable focus, no
  # system ANR window is present and no starting window of an earlier launch is left (#2086: it
  # covered the next splash). This keeps Quickstep transitions out of consecutive launches.
  await_launcher_idle_925() {
    local previous= focus= windows= left= stable=0 deadline=$((SECONDS + 15))
    adb shell input keyevent KEYCODE_HOME
    while (( SECONDS < deadline )); do
      # `dumpsys window windows` carries no focus lines on API 35; plain `dumpsys window` does
      # (same source as SystemWindows.kt). It opens with the windows at the moment of the last
      # ANR, which Android keeps for two hours: those are not on the screen now.
      windows="$(adb shell dumpsys window | tr -d '\r' | sed 's/^[[:space:]]*//' |
        awk '/^WINDOW MANAGER LAST ANR/ { old = 1 } /^WINDOW MANAGER POLICY STATE/ { old = 0 } !old' || true)"
      focus="$(grep -E '^(mCurrentFocus|mFocusedApp)=' <<<"$windows" | sort -u | head -2 || true)"
      left="$(grep -oE 'Splash Screen [^ }]+' <<<"$windows" | sort -u | head -3 || true)"
      if grep -Eqi "isn't responding|Application Not Responding|Application Error" <<<"$focus"; then
        echo "::error::U2 splash found a system ANR: $focus"; return 1
      fi
      if grep -Eq 'com[.]android[.](launcher3|quickstep)' <<<"$focus" &&
         [[ "$focus" == "$previous" && -z "$left" ]]; then
        stable=$((stable + 1))
        (( stable >= 2 )) && return 0
      else
        stable=0
      fi
      previous="$focus"
      sleep 0.5
    done
    echo "::error::U2 splash Launcher did not become idle: $focus${left:+; still shown: $left}"
    return 1
  }

  # Same evidence as the former Kotlin assertion: >=70% Lapis away from the centre, a white
  # centre mark, and at least 40 sampled near-white pixels in the 48dp navigation band.
  is_static_lapis_splash() {
    python3 - "$1" "$density" <<'PY'
import struct, sys, zlib
path, density = sys.argv[1], int(sys.argv[2]) / 160
raw = open(path, "rb").read()
if not raw.startswith(b"\x89PNG\r\n\x1a\n"):
    raise SystemExit(2)
pos, header, data = 8, None, bytearray()
while pos < len(raw):
    size = struct.unpack(">I", raw[pos:pos + 4])[0]
    kind, body = raw[pos + 4:pos + 8], raw[pos + 8:pos + 8 + size]
    pos += 12 + size
    if kind == b"IHDR": header = body
    elif kind == b"IDAT": data.extend(body)
    elif kind == b"IEND": break
w, h, depth, colour, _, _, interlace = struct.unpack(">IIBBBBB", header)
if depth != 8 or colour not in (2, 6) or interlace:
    raise SystemExit(2)
channels = 3 if colour == 2 else 4
packed, stride = zlib.decompress(data), w * channels
rows, offset, prior = [], 0, bytearray(stride)
for _ in range(h):
    mode, scan = packed[offset], bytearray(packed[offset + 1:offset + 1 + stride])
    offset += stride + 1
    for i in range(stride):
        left = scan[i - channels] if i >= channels else 0
        up = prior[i]
        ul = prior[i - channels] if i >= channels else 0
        if mode == 1: scan[i] = (scan[i] + left) & 255
        elif mode == 2: scan[i] = (scan[i] + up) & 255
        elif mode == 3: scan[i] = (scan[i] + ((left + up) >> 1)) & 255
        elif mode == 4:
            p = left + up - ul; pa, pb, pc = abs(p-left), abs(p-up), abs(p-ul)
            scan[i] = (scan[i] + (left if pa <= pb and pa <= pc else up if pb <= pc else ul)) & 255
        elif mode != 0: raise SystemExit(2)
    rows.append(scan); prior = scan
def rgb(x, y):
    i = x * channels
    return tuple(rows[y][i:i + 3])
def near(a, b): return all(abs(x-y) <= 12 for x, y in zip(a, b))
margin, lapis, samples = h // 8, 0, 0
for y in range(margin, h - margin, 60):
    for x in range(0, w, 60):
        samples += 1; lapis += near(rgb(x, y), (38, 57, 201))
cx, cy, radius, white = w // 2, h // 2, w // 6, 0
for y in range(cy - radius, cy + radius, 6):
    for x in range(cx - radius, cx + radius, 6):
        white += near(rgb(x, y), (255, 255, 255))
# #997: Numbers only, never a verdict on Atlas. On the API 35 emulator the navigation
# buttons are drawn by the launcher (window Taskbar of com.android.launcher3, type
# NAVIGATION_BAR) in its own colours, whatever the app's theme asks for.
from collections import Counter
band = int(48 * density)
colours = Counter(rgb(x, y) for y in range(h - band, h, 2) for x in range(0, w, 2))
glyphs = sum(count for colour, count in colours.items() if min(colour) >= 190)
nav_lapis = sum(count for colour, count in colours.items() if near(colour, (38, 57, 201)))
nav_dark = sum(count for colour, count in colours.items() if max(colour) < 110)
nav_mid = sum(colours.values()) - glyphs - nav_lapis - nav_dark
top = ",".join("#%02X%02X%02X:%d" % (*colour, count) for colour, count in colours.most_common(6))
print(f"lapis={lapis}/{samples} white={white} nav_dark={nav_dark} "
      f"nav_lapis={nav_lapis} nav_mid={nav_mid} nav_light={glyphs} "
      f"nav_top6={top} nav_glyphs={glyphs}")
# Blocking: the splash is present (Lapis field + white mark).
raise SystemExit(0 if lapis * 10 >= samples * 7 and white > 20 else 1)
PY
  }

  echo "::group::U2 static Lapis cold-start splash (external emulator shell)"
  for theme in light dark; do
    night=no; [[ "$theme" == dark ]] && night=yes
    adb shell cmd uimode night "$night" >/dev/null
    await_launcher_idle_925 || splash_failed=1
    for launch in 1 2 3; do
      adb shell am force-stop "$pkg"
      start_out="/tmp/atlas-lapis-$theme-$launch-start.txt"
      # Capture before and all through the launch, while the platform owns the window. On a busy
      # emulator the first screencap can take longer than the whole cold start (#2086), so the
      # app starts only once the first one is in.
      frames="/tmp/atlas-lapis-$theme-$launch"
      rm -rf "$frames"; mkdir -p "$frames"
      (
        for frame in $(seq 1 18); do
          adb exec-out screencap -p > "$frames/$frame.part" || true
          mv "$frames/$frame.part" "$frames/$frame.png"
          echo "$frame $(date +%s%3N)" >> "$frames/times"
        done
      ) &
      capture_pid=$!
      while [[ ! -e "$frames/1.png" ]] && kill -0 "$capture_pid" 2>/dev/null; do sleep 0.05; done
      launched="$(date +%s%3N)"
      adb shell am start -W -n "$pkg/.MainActivity" >"$start_out" 2>&1 &
      start_pid=$!
      # Capture window flags during the actual launch, not after Activity takeover.
      # Keep the entire raw output, command failures and API/navigation-mode data
      # in the shard artifact. The asynchronous probe must not replace screenshot
      # capture or turn its observational failures into an app test verdict.
      diag_file="ui-evidence/diag-997-splash-$theme-$launch.txt"
      mkdir -p ui-evidence
      printf 'U2 #997 theme=%s launch=%s/3 density=%s\n' "$theme" "$launch" "$density" > "$diag_file"
      (
        diag_full_1110 "$diag_file" "window state during cold start" adb shell dumpsys window
        diag_full_1110 "$diag_file" "navigation_mode" adb shell settings get secure navigation_mode
        diag_full_1110 "$diag_file" "navigation overlay list" adb shell cmd overlay list
        diag_full_1110 "$diag_file" "system night mode" adb shell cmd uimode night
        diag_full_1110 "$diag_file" "Android API" adb shell getprop ro.build.version.sdk
      ) &
      diag_pid=$!
      wait "$capture_pid" || true
      launch_failed=0
      wait "$start_pid" || launch_failed=1
      wait "$diag_pid" || true
      if [[ "$launch_failed" == 0 ]] && ! grep -Fq 'Status: ok' "$start_out"; then launch_failed=1; fi
      {
        echo "===== am start -W (exit_failed=$launch_failed) ====="
        cat "$start_out"
        echo "===== selected frame will be recorded below ====="
      } >> "$diag_file"
      selected=
      note=
      frame_notes=

      if [[ "$launch_failed" == 0 ]]; then
        for frame in $(seq 1 18); do
          frame="$frames/$frame.png"
          if note="$(is_static_lapis_splash "$frame")"; then selected="$frame"; break; fi
          frame_notes+=" ${frame##*/}:[${note:-unreadable}]"
        done
      fi
      {
        printf 'selected_frame=%s metrics=%s\n' "${selected:-none}" "${note:-none}"
        printf 'rejected_frames=%s\n' "${frame_notes:-none}"
        printf 'captured_ms_after_launch=%s\n' \
          "$(awk -v t="$launched" '{printf "%s%s:%d", s, $1, $2 - t; s=" "}' "$frames/times")"
      } >> "$diag_file"
      echo "U2 #997 raw window/navigation diagnostic: $diag_file"
      if [[ -n "$selected" ]]; then
        echo "PASS: U2 splash $theme launch $launch/3 ($note)"
        adb push "$selected" "$remote/IMG_20010101_000000_lapis656-splash-$theme.png" >/dev/null
      else
        echo "FAIL: U2 splash $theme launch $launch/3 (no qualifying frame; am-start status=$launch_failed)"
        echo "U2 splash $theme launch $launch frames (capture order):$frame_notes"
        cat "$start_out"
        splash_failed=1
      fi
      adb shell am force-stop "$pkg"
      await_launcher_idle_925 || splash_failed=1
    done
  done
  if [[ "$original" == yes || "$original" == no || "$original" == auto ]]; then
    adb shell cmd uimode night "$original" >/dev/null
  fi
  echo "::endgroup::"
  return "$splash_failed"
}

if [[ "${ATLAS_SYNTHETIC_MISMATCH:-0}" != "1" &&
  "$run_paired" == "1" ]]; then
  strictmode_baseline_417
  lapis_cold_start_splash_986
fi
# U3 (#988): retry only individual connected-suite failures once. The initial
# Gradle status and JUnit XML are retained unmodified; no other phase retries.
# Missing/ambiguous XML or more than five failures keeps the original red shard.
retry_summary="ui-evidence/retry-summary.txt"
mkdir -p ui-evidence
printf 'ATLAS_RETRY initial-status %s\n' "$connected_status" > "$retry_summary"
# Suite shards check out only the base androidTest sources as retry-baseline
# (#989); the legacy all-phase job keeps using its upgrade-baseline checkout.
retry_baseline=upgrade-baseline
[[ -d retry-baseline ]] && retry_baseline=retry-baseline
if [[ "$connected_status" != "0" ]]; then
  # Initial Gradle failure always remains red; replay is only diagnostic.
  retry_selectors="$(python3 scripts/ci_android_retry_methods.py \
    app/build/outputs/androidTest-results/connected . "$retry_baseline")" || retry_selectors=""
  if [[ -z "$retry_selectors" ]]; then
    echo "ATLAS_RETRY ineligible: no complete 1..5 failed-method selection" | tee -a "$retry_summary"
  else
    mapfile -t retry_methods <<< "$retry_selectors"
    for retry_method in "${retry_methods[@]}"; do
      printf 'ATLAS_RETRY first-failure method=%s\n' "$retry_method" | tee -a "$retry_summary"
      echo "::warning::ATLAS_RETRY first failure $retry_method; one retry follows"
    done
    retry_capture="$RUNNER_TEMP/atlas-connected-retry-shard-${SHARD_INDEX}.txt"
    # The replay needs the display the suite had. On the emulator's own 1080x2400 every
    # test that photographs without S24DisplayRule failed again, on the size of the picture.
    # Set before the installs, so the navigation bar is back before the test starts.
    s24_display_968 set
    wm_cutout_1635
    retry_install=0
    # connectedDebugAndroidTest uninstalled both APKs, so this is a fresh
    # install: -g grants the runtime permissions the first run had (AGP
    # installs with -g), or a photo test replays with no grant (#2153).
    adb install -r -g "$NEW" || retry_install=$?
    if [[ "$retry_install" == "0" ]]; then
      adb install -r -g "$TEST" || retry_install=$?
    fi
    : > "$retry_capture"
    if [[ "$retry_install" == "0" ]]; then
      retry_csv="$(IFS=,; echo "${retry_methods[*]}")"
      retry_exit=0
      # The suite's listener, so the watch for standing tests (#2223) runs here too.
      timeout 900 adb shell am instrument -w -r -e listener "$LISTENER" -e class "$retry_csv" "$RUNNER" \
        > "$retry_capture" 2>&1 || retry_exit=$?
      cat "$retry_capture"
      echo "ATLAS_RETRY replay exit $retry_exit" | tee -a "$retry_summary"
    else
      echo "ATLAS_RETRY reinstall failed (exit $retry_install)" | tee -a "$retry_summary"
    fi
    s24_display_968 reset
    # One verdict per method: a test that passed its second try is not red because another
    # test in the same command failed again.
    while read -r retry_method retry_verdict retry_why; do
      printf 'ATLAS_RETRY first-failure method=%s replay=%s%s\n' "$retry_method" "$retry_verdict" \
        "${retry_why:+ ($retry_why)}" | tee -a "$retry_summary"
    done < <(python3 scripts/ci_android_replay_verdicts.py "$retry_capture" "${retry_methods[@]}")
  fi
fi
# Defer the connected-test failure until the PRIV-3 lifecycle evidence has run.
# The suite failure remains blocking; it must not suppress the independent
# saved-task and avatar lifecycle acceptance below.
# The first Gradle result is retained; shard 0 exits after the PRIV-3 lifecycle evidence below, other shards exit now.
if [[ "$connected_status" != "0" && ( "$SHARD_INDEX" != "0" || "$run_upgrade" != "1" ) ]]; then exit "$connected_status"; fi
if [[ "$isolated_1040_status" != "0" ]]; then echo "::error::#1040 isolated heavy native tests failed (exit $isolated_1040_status); results in app/build/outputs/androidTest-results/connected-isolated-1040"; exit "$isolated_1040_status"; fi
if [[ "$probe_status" != "0" ]]; then exit "$probe_status"; fi
# #1051: positive evidence that the platform frame reporter stalled, from the
# app's own four diagnostic snapshots for one PID. Everything else (no
# snapshots, metrics still arriving, an evicted or dropped frame, an invalid
# completion, a dead or replaced process, a crash or ANR record) is not this
# and stays a hard failure.
#   perf_a1_reporter_stall <capture> <pid> <live pid> <crash/ANR events for pid> <events read: ok|status>
# perf_a1_read_fatal_events <pid> <package> <record file> reads Android's events
# buffer once, appends the whole output with stderr and exit status to the
# record, and sets PERF_A1_EVENTS_READ (ok, or why not) and
# PERF_A1_FATAL_EVENTS (am_anr/am_crash lines for that PID).
perf_a1_read_fatal_events() {
  local pid="$1" pkg="$2" file="$3" out status=0
  out="$(timeout 30 adb logcat -b events -d -v threadtime 2>&1)" || status=$?
  {
    echo "===== events buffer (full): adb logcat -b events -d -v threadtime"
    printf '%s\n' "$out"
    echo "===== exit=$status"
  } >>"$file" || true
  PERF_A1_FATAL_EVENTS=""
  if (( status != 0 )); then
    PERF_A1_EVENTS_READ="exit_$status"
  elif [[ -z "$out" ]]; then
    PERF_A1_EVENTS_READ="empty_output"
  else
    PERF_A1_EVENTS_READ="ok"
    PERF_A1_FATAL_EVENTS="$(grep -E "am_(anr|crash)[^[]*\\[[0-9]+,$pid,$pkg," <<<"$out" || true)"
  fi
}
perf_a1_reporter_stall() {
  local capture="$1" pid="$2" live_pid="$3" fatal_events="$4" events_read="${5:-unread}"
  [[ "$pid" =~ ^[0-9]+$ && "$live_pid" == "$pid" ]] || { echo "reason=process_dead_or_replaced"; return 1; }
  # A failed or empty events read proves nothing about crashes: no exception.
  [[ "$events_read" == "ok" ]] || { echo "reason=crash_anr_read_failed status=$events_read"; return 1; }
  [[ -z "$fatal_events" ]] || { echo "reason=crash_or_anr_recorded"; return 1; }
  grep -Eq "^event=cached_draw pid=$pid( |$)" <<<"$capture" || { echo "reason=no_cached_draw"; return 1; }
  ! grep -Fxq "event=vsync_match pid=$pid" <<<"$capture" || { echo "reason=frame_was_matched"; return 1; }
  local diags n first_metric="" first_choreo="" last_choreo="" line
  diags="$(grep "^event=frame_diag pid=$pid mode=cold " <<<"$capture" || true)"
  n="$(grep -c . <<<"$diags" || true)"
  [[ "$n" == "4" ]] || { echo "reason=diagnostics_missing snapshots=$n"; return 1; }
  while IFS= read -r line; do
    [[ "$line" =~ \ eligible_draws=1\ cached_draws=1\ choreo_cb=([0-9]+)\ metric_cb=([0-9]+)\ ledger=1\ max_ledger=1\ evicted=0\ exact=0\ metric_dropped=0\ delta_seen=[01]\ nearest_delta_ns=-?[0-9]+\ invalid_completion=0$ ]] || {
      echo "reason=not_the_stall_signature"; return 1;
    }
    if [[ -z "$first_metric" ]]; then
      first_metric="${BASH_REMATCH[2]}"; first_choreo="${BASH_REMATCH[1]}"
    fi
    [[ "${BASH_REMATCH[2]}" == "$first_metric" ]] || { echo "reason=frame_metrics_still_arriving"; return 1; }
    last_choreo="${BASH_REMATCH[1]}"
  done <<<"$diags"
  (( last_choreo > first_choreo )) || { echo "reason=ui_thread_not_drawing"; return 1; }
  echo "reason=frame_reporter_stalled metric_cb=$first_metric choreo_cb=$first_choreo..$last_choreo"
}
# #1439: whether the first Pictures page of a cold start was drawn from the cache alone
# ("cache"), or only once the scan had confirmed the cache unchanged ("scan_ticket_<n>").
# The app logs one cached_draw per start; the first is the cold one.
perf_a1_first_draw() {
  local capture="$1" pid="$2" line
  line="$(grep -E "^event=cached_draw pid=$pid( |$)" <<<"$capture" | head -1 || true)"
  if [[ "$line" =~ \ confirmed_by_ticket=none$ ]]; then echo cache
  elif [[ "$line" =~ \ confirmed_by_ticket=([0-9]+)$ ]]; then echo "scan_ticket_${BASH_REMATCH[1]}"
  else echo "unknown(${line:-no cached_draw line})"; fi
}
# "OK (1 test)" is also what a test prints that never ran (assumeTrue: status -4, @Ignore: -3).
# Only status 0, which the raw output has once per finished test, says that it ran.
perf_a1_test_ran() {
  local capture="$1"
  grep -Fq 'OK (1 test)' "$capture" &&
    [[ "$(tr -d '\r' <"$capture" | grep -Fxc 'INSTRUMENTATION_STATUS_CODE: 0' || true)" == "1" ]]
}
# Append the raw poll even if the separate threadtime dump failed. Only the six-image
# arm is analysed. Unknown attribution never changes the A1 sample or retry decision.
perf_a1_phases() {
  python3 - "$@" 3<&0 <<'PY' | tee -a "$1"
import os, sys
_, record, pid, outcome, ms = sys.argv
raw = os.fdopen(3).read()
with open(record, 'a') as output:
    output.write(raw + '\n')
prefix = f"startup pid={pid} outcome={outcome}"
if outcome != 'metrics':
    print(prefix, "unknown reason=" + outcome)
    sys.exit()

# Process origin is millisecond-resolution. Pre-entry includes framework, VM and
# app work. Registration can include composition and IO can overlap both.
t = {'origin': 0}
milestones = {}
catalogues = {}
draws = {}
completed = None
first_witness = None
decoded = []
origin = None
try:
    for line in raw.splitlines():
        if line.startswith('event=cached_draw '):
            witness = dict(pair.split('=') for pair in line.split())
            if witness['pid'] != pid or first_witness is not None:
                raise ValueError(f"unexpected cached draw: {line}")
            first_witness = witness['confirmed_by_ticket']
        if not line.startswith('event=startup '):
            continue
        fields = dict(pair.split('=') for pair in line.split())
        name = fields['phase']
        if fields['pid'] != pid:
            raise ValueError(f"unexpected pid: {line}")
        start = int(fields['origin_ms'])
        if origin is not None and start != origin:
            raise ValueError(f"origin changed from {origin}: {line}")
        origin = start
        ns, vsync = int(fields['elapsed_ns']), int(fields['vsync_ns'])
        if 'ticket' in fields:
            ticket, catalogue = int(fields['ticket']), int(fields['catalogue'])
            if name not in ('scan', 'scanned'):
                if not 0 <= catalogue <= ticket or catalogues.setdefault(ticket, catalogue) != catalogue:
                    raise ValueError(f"inconsistent catalogue: {line}")
            if name == 'draw':
                if vsync <= 0 or vsync in draws:
                    raise ValueError(f"invalid or duplicate vsync: {line}")
                draws[vsync] = (ns, ticket)
                continue
            row = milestones.setdefault(ticket, {})
        else:
            row = t
            if name == 'complete':
                completed = vsync
        if name == 'decoded':
            decoded.append(fields)
        if name in row:
            raise ValueError(f"duplicate phase: {line}")
        row[name] = ns

    def unique(name):
        found = [ticket for ticket, row in milestones.items() if name in row]
        if len(found) != 1:
            raise ValueError(f"{name} tickets={found}")
        return found[0]

    cache = unique('published')
    t['published'] = milestones[cache]['published']
    if catalogues[cache] != cache:
        raise ValueError(f"cache ticket={cache} catalogue={catalogues[cache]}")
    if 'complete' not in t or completed not in draws:
        raise ValueError(f"complete vsync={completed} eligible={draws}")
    t['draw'], first = min(draws.values())
    t['accepted'], accepted = draws[completed]

    def source(ticket):
        if catalogues[ticket] != cache or (ticket != cache and 'fresh' not in milestones.get(ticket, {})):
            raise ValueError(f"draw ticket={ticket} catalogue={catalogues[ticket]} cache={cache}")
        return 'original' if ticket == cache else 'confirmed'

    first_source, accepted_source = source(first), source(accepted)
    expected = 'none' if first == cache else str(first)
    if first_witness != expected:
        raise ValueError(f"cached_draw confirmed_by_ticket={first_witness} expected={expected}")
    # The LaunchedEffect is a separate witness, possibly after completion.
    fresh = unique('refresh')
    scan = milestones[fresh]
    t['refresh'] = scan['refresh']
    stages = 'observed visible pictures witness applied decoded'.split()
    for ticket, row in milestones.items():
        if 'fresh' in row and (ticket <= cache or row['fresh'] < t['published']):
            raise ValueError(f"inconsistent fresh ticket={ticket}: {row}")
        if ticket in (fresh, first, accepted) and ticket != cache:
            if not t['published'] <= row['scan'] <= row['scanned'] <= row['fresh']:
                raise ValueError(f"unordered scan ticket={ticket}: {row}")
        # A superseded publication can have just a prefix. Never splice a
        # missing earlier milestone onto a later ticket to manufacture a span.
        previous = 'published' if ticket == cache else 'fresh'
        for key in stages:
            if key in row and (previous not in row or row[previous] > row[key]):
                raise ValueError(f"missing {previous} or {key} before {previous} ticket={ticket}: {row}")
            previous = key
    if fresh == cache or scan['visible'] > t['refresh']:
        raise ValueError(f"fresh ticket={fresh} phases={scan} refresh={t['refresh']}")
    for ticket, end in ((first, t['draw']), (accepted, t['accepted'])):
        if milestones[ticket]['decoded'] > end:
            raise ValueError(f"decoded after draw ticket={ticket}: {milestones[ticket]}")
    # Follow the same catalogue across confirmation. A superseded cache
    # observation is absent, never a zero-duration cache wait. These are
    # earliest boundaries, not CPU times or a single recomposition.
    for key in stages:
        t[key] = min(row[key] for ticket, row in milestones.items()
                     if catalogues.get(ticket) == cache and key in row)

    def span(a, b):
        if t[a] > t[b]:
            raise ValueError(f"{a}={t[a]} after {b}={t[b]}")
        return t[b] - t[a]

    for chain in (
        'origin app thumbnails grant granted installed exit activity content registered draw',
        'content compose vm enqueue check checked published draw accepted complete',
        'compose commit draw',
        'app io read check',
        'published refresh',
    ):
        keys = chain.split()
        for a, b in zip(keys, keys[1:]):
            span(a, b)
    # #603: the kept library may be read before the screen asks for it, and be there before
    # its first pass is done. These two are below zero then.
    queue, commit_to_publish = t['io'] - t['enqueue'], t['published'] - t['commit']
    boundaries = ['published', *stages, 'draw']
    splits = [f"{a}_to_{b}_ns={span(a,b)}" for a, b in zip(boundaries, boundaries[1:])]
    overlap = max(0, min(scan['scanned'], t['applied']) - max(scan['scan'], t['witness']))
    cache_ui = 'observed' if 'observed' in milestones[cache] else 'unobserved_superseded'
    if abs(t['complete'] - round(float(ms) * 1_000_000)) > 500:
        raise ValueError(f"complete={t['complete']} inconsistent with elapsed_ms={ms}")
    print(prefix, "matched", f"pre_entry_ns={t['app']}", f"application_ns={span('app','exit')}",
          f"thumbnail_setup_ns={span('thumbnails','installed')}", f"grant_ns={span('grant','granted')}",
          f"to_activity_ns={span('exit','activity')}", f"activity_to_content_ns={span('activity','content')}",
          f"registration_ns={span('content','registered')}", f"content_to_compose_ns={span('content','compose')}",
          f"compose_ns={span('compose','commit')}", f"vm_to_enqueue_ns={span('vm','enqueue')}",
          f"queue_ns={queue}", f"io_ns={span('io','read')}",
          f"resume_ns={span('read','check')}", f"live_grant_ns={span('check','checked')}",
          f"publish_ns={span('checked','published')}", f"commit_to_publish_ns={commit_to_publish}",
          f"publish_to_draw_ns={span('published','draw')}", f"renderer_ns={span('accepted','complete')}",
          f"draw_to_accepted_ns={span('draw','accepted')}", *splits,
          f"first_ticket={first} accepted_ticket={accepted}",
          f"first_source={first_source} source={accepted_source} cache_ui={cache_ui}",
          f"scan_ticket={fresh} scan_ns={scan['scanned']-scan['scan']} scan_overlap_ns={overlap}",
          f"published_to_fresh_ns={scan['fresh']-t['published']} fresh_to_observed_ns={scan['observed']-scan['fresh']}",
          f"scan_return_ns={scan['fresh']-scan['scanned']} fresh_to_visible_ns={scan['visible']-scan['fresh']}",
          f"refresh_elapsed_ns={t['refresh']}")

    # Keep the first content callback independent of both eligible vsyncs.
    prefix = f"tile_trace pid={pid}"
    winners = [fields for fields in decoded if int(fields['elapsed_ns']) == t['decoded']]
    if len(winners) != 1:
        raise ValueError(f"ambiguous decoded callbacks {winners}")
    winner = winners[0]
    token, layer, generation, end_ticket = (int(winner[k]) for k in ('tile','layer','generation','ticket'))
    if layer not in (1, 2, 3):
        raise ValueError(f"unknown layer: {winner}")
    label = {1:'fallback', 2:'micro', 3:'sharp'}[layer]
    if token <= 0 or generation < 0:
        raise ValueError(f"missing tile or retained image from another request {winner}")
    source(end_ticket)
    events = {}
    start_ticket = None
    compositions = []
    for line in raw.splitlines():
        if not line.startswith('event=tile '):
            continue
        f = dict(pair.split('=') for pair in line.split())
        if f['pid'] != pid or int(f['origin_ms']) != origin:
            raise ValueError(f"tile pid or origin mismatch: {line}")
        if f['stage'] == 'compose':
            compositions.append(f)
        if int(f['tile']) != token:
            continue
        ticket = int(f['ticket'])
        if start_ticket is None:
            start_ticket = ticket
        if ticket != start_ticket or ticket > end_ticket or int(f['catalogue']) != cache:
            raise ValueError(f"inconsistent tile ticket or catalogue: {line}")
        source(ticket)
        stage, ns = f['stage'], int(f['elapsed_ns'])
        chan, gen = int(f['layer']), int(f['generation'])
        if not milestones[ticket]['witness'] <= ns <= t['decoded']:
            raise ValueError(f"outside witness to decoded: {line}")
        if stage == 'dispose':
            raise ValueError(f"disposed winning tile: {line}")
        if stage in ('compose','apply'):
            if chan or gen or (stage == 'compose' and stage in events):
                raise ValueError(f"inconsistent tile event: {line}")
        elif chan != layer:
            continue
        elif stage in ('loading','success'):
            if gen > generation and layer == 3:
                raise ValueError(f"superseded generation={generation}: {line}")
            if gen != generation:
                continue
        elif stage not in ('available','miss','request') or gen:
            raise ValueError(f"invalid tile observation: {line}")
        if stage in events and stage not in ('apply','request'):
            raise ValueError(f"duplicate {stage}: {line}")
        events.setdefault(stage, ns)
    if 'compose' not in events:
        raise ValueError(f"missing compose tile={token}")
    if layer == 3 and generation == 0 and 'loading' in events:
        raise ValueError(f"invalid loading generation: {events}")
    begin, end = t['applied'], t['decoded']
    if any(ns < events['compose'] for ns in events.values()):
        raise ValueError(f"tile event before compose: {events}")
    if events.get('loading', 0) > events.get('success', end):
        raise ValueError(f"success before loading: {events}")
    if (layer == 1 and generation) or (layer != 3 and not generation and 'success' in events):
        raise ValueError(f"inconsistent synchronous layer: {winner}")
    sync = layer != 3 and generation == 0
    mode = 'unknown'
    if sync and 'available' in events:
        mode = 'synchronous'
    elif not sync and 'loading' in events and 'success' in events:
        mode = 'asynchronous'
    if generation > 1:
        events.pop('request', None)  # initial sharp composition cannot time a later attempt
    if events.get('request', 0) > min(events.get('loading', end), events.get('success', end)):
        raise ValueError(f"request after loading or success: {events}")
    # Partition only at observed boundaries. Clip earlier work; never add a
    # nested load span to the gaps or infer success from the draw.
    points = [('applied', begin)]
    for key in ('compose','request','loading','apply','available','success'):
        if key in events:
            if key == 'available' and not sync:
                continue  # sharp cache hit or older micro, not the winning success
            if events[key] >= begin:
                points.append((key, events[key]))
    points.sort(key=lambda pair: pair[1])
    points.append(('decoded', end))
    gaps = [f"{a}_to_{b}_ns={y-x}" for (a,x),(b,y) in zip(points, points[1:])]
    load_overlap = 'unknown'
    load_elapsed = 'unknown'
    if 'loading' in events and 'success' in events:
        load_elapsed = events['success'] - events['loading']
        if 'apply' in events:
            load_overlap = max(0, min(events['success'], events['apply']) - max(events['loading'], begin))
    print(prefix, "matched", f"tile={token} layer={label} generation={generation} mode={mode}",
          f"start_ticket={start_ticket} decoded_ticket={end_ticket} catalogue={cache}",
          f"pre_applied_ns={max(0,begin-events['compose'])} load_overlap_ns={load_overlap} load_elapsed_ns={load_elapsed}",
          *(f"{key}_ns={events.get(key,'unknown')}" for key in 'compose apply miss available request loading success'.split()),
          *gaps)

    # Follow the very first composition of this remembered request backwards.
    # Neither a newer plan nor a later MediaPreview can re-parent that tile.
    prefix = f"path_trace pid={pid}"
    compose = events['compose']
    competitors = []
    for f in compositions:
        ticket, ns = int(f['ticket']), int(f['elapsed_ns'])
        if int(f['catalogue']) != cache:
            continue
        source(ticket)
        if not milestones[ticket]['witness'] <= ns <= end or int(f['tile']) <= 0:
            raise ValueError(f"inconsistent composition: {f}")
        if int(f['tile']) == token:
            media = int(f['media'])
        else:
            competitors.append((ns, int(f['tile'])))
    nodes = {}
    cancelled = {}
    for line in raw.splitlines():
        if not line.startswith('event=path '):
            continue
        f = dict(pair.split('=') for pair in line.split())
        if f['pid'] != pid or int(f['origin_ms']) != origin:
            raise ValueError(f"path pid or origin mismatch: {line}")
        node = int(f['node'])
        if node <= 0 or node in nodes:
            raise ValueError(f"invalid or duplicate node: {line}")
        nodes[node] = f
        if f['stage'] == 'cancelled':
            cancelled[int(f['parent'])] = int(f['elapsed_ns'])

    chain = {}
    child_ns, child_ticket = compose, start_ticket
    node = media
    while node:
        if node not in nodes:
            raise ValueError(f"missing node={node} for tile={token} chain={chain}")
        f = nodes[node]
        stage = f['stage']
        ticket, ns = int(f['ticket']), int(f['elapsed_ns'])
        source(ticket)
        if int(f['catalogue']) != cache or ticket > child_ticket or (
                ticket != child_ticket and stage not in ('published','cell','usable')):
            raise ValueError(f"path ticket or catalogue mismatch: {f} child_ticket={child_ticket}")
        # Constraints can precede cached-order confirmation on this ticket.
        published = milestones[ticket]['published' if ticket == cache else 'fresh']
        if stage in chain or not published <= ns <= child_ns:
            raise ValueError(f"duplicate or unordered path: {f} child_ns={child_ns}")
        chain[stage] = f
        child_ns, child_ticket = ns, ticket
        node = int(f['parent'])
    order = list(reversed(chain))
    if not order or order[0] not in ('day','square','plain'):
        raise ValueError(f"missing surface media={media} chain={chain}")
    surface = order[0]
    plan = coverage = 'unknown'
    attempt = 'unknown'
    if surface == 'day':
        if order[-4:] != ['usable','row','cell','media']:
            raise ValueError(f"missing usable row cell or media: {order}")
        plan = order[1] if order[1] == 'retained' else next(
            (key for key in ('prefix','complete','reused') if key in chain), 'unknown')
        expected = ['day','retained']
        if plan != 'retained':
            expected = ['day','constraints','inputs','effect',plan]
            if plan != 'reused':
                expected += ['dispatch','worker','finished','returned']
            expected.append('published')
        if order[:-4] != expected or plan == 'unknown':
            raise ValueError(f"inconsistent plan chain={order} expected={expected}")
        attempt = chain[plan]['node']
        for key in order[order.index(plan):-1]:
            if chain[key]['plan'] != attempt:
                raise ValueError(f"inconsistent plan={attempt} at {chain[key]}")
        owner = chain.get('published', chain.get('retained'))
        count, total = int(owner['count']), int(owner['total'])
        if not 0 < count <= total or int(chain['usable']['count']) != count or any(
                int(value['total']) != total for value in chain.values()) or (
                plan == 'complete' and count != total):
            raise ValueError(f"inconsistent plan coverage: {chain}")
        coverage = 'all' if count == total else 'partial'
        if 'effect' in chain:
            effect = int(chain['effect']['node'])
            if effect in cancelled and cancelled[effect] < int(owner['elapsed_ns']):
                raise ValueError(f"publication after cancellation effect={effect} ns={cancelled[effect]}: {owner}")
    elif order != [surface, 'media']:
        raise ValueError(f"inconsistent surface: {order}")

    # Observations around the planning effect, correlated only through the INPUTS node that
    # effect captured. Elapsed gaps between successive observed boundaries only. They never
    # prove CPU time, blocking, dispatch latency or causality, and coroutine dispatch itself
    # is not observed: launching_to_effect and settled_to_effect contain it with anything else.
    entry = {}
    def entry_unknown(reason):
        return {'entry_status': 'unknown', 'entry_reason': reason}
    if surface == 'day' and 'effect' in chain and 'inputs' in chain:
        inputs_f, effect_f = chain['inputs'], chain['effect']
        owner_node = int(inputs_f['node'])
        stages = 'declared subcomposed launching settled abandoned forgotten relearn frame'.split()
        kids = {stage: [] for stage in stages}
        for f in nodes.values():
            if f['stage'] in kids and int(f['parent']) == owner_node:
                kids[f['stage']].append(f)
        inputs_ns, effect_ns = int(inputs_f['elapsed_ns']), int(effect_f['elapsed_ns'])
        everything = [f for stage in stages for f in kids[stage]]
        bad = next((f for f in everything if f['ticket'] != inputs_f['ticket'] or
                    f['catalogue'] != inputs_f['catalogue']), None)
        dup = next((s_ for s_ in 'declared subcomposed launching settled relearn forgotten'.split()
                    if len(kids[s_]) > 1), None)
        edges = {s_: int(kids[s_][0]['elapsed_ns']) for s_ in stages[:4] if kids[s_]}
        if bad:
            entry = entry_unknown('inconsistent_correlation')
        elif dup:
            entry = entry_unknown('duplicate_' + dup)
        elif kids['abandoned'] and ('launching' in edges or 'settled' in edges):
            entry = entry_unknown('abandoned_and_applied')
        elif kids['abandoned']:
            entry = entry_unknown('abandoned_before_effect_entry')
        else:
            points = [('inputs', inputs_ns)] + [(k, edges[k]) for k in stages[:4] if k in edges] + [('effect', effect_ns)]
            if any(b < a for (_, a), (_, b) in zip(points, points[1:])):
                entry = entry_unknown('unordered_' + '_'.join(k for k, _ in points))
                entry['entry_points'] = ','.join(f"{k}:{v}" for k, v in points)
            else:
                entry = {'entry_status': 'matched', 'entry_reason': 'none',
                         'entry_inputs_to_effect_ns': effect_ns - inputs_ns}
                for (a, x), (b, y) in zip(points, points[1:]):
                    entry[f"entry_gap_{a}_to_{b}_ns"] = y - x
                entry['entry_gaps_sum_ns'] = sum(y - x for (_, x), (_, y) in zip(points, points[1:]))
                entry['entry_unobserved'] = ','.join(k for k in stages[:4] if k not in edges) or 'none'
                entry['entry_applied'] = 'observed' if 'settled' in edges or 'launching' in edges else 'unknown'
                entry['entry_settled'] = 'observed' if 'settled' in edges else 'unknown'
                relearn = [int(f['elapsed_ns']) for f in kids['relearn']]
                if relearn and relearn[0] <= effect_ns:
                    entry['entry_context_inputs_to_relearn_ns'] = relearn[0] - inputs_ns
                    entry['entry_context_relearn_to_effect_ns'] = effect_ns - relearn[0]
                elif relearn:
                    entry['entry_relearn'] = 'after_effect'
                frames = [f for f in kids['frame'] if inputs_ns <= int(f['elapsed_ns']) <= effect_ns]
                entry['entry_frames_before_effect'] = len(frames)
                entry['entry_frames_after_effect'] = len(kids['frame']) - len(frames)
                if frames:
                    entry['entry_context_inputs_to_first_frame_ns'] = int(frames[0]['elapsed_ns']) - inputs_ns
                    entry['entry_context_last_frame_to_effect_ns'] = effect_ns - int(frames[-1]['elapsed_ns'])
                if kids['forgotten']:
                    entry['entry_forgotten_ns'] = int(kids['forgotten'][0]['elapsed_ns'])
                # Points before the APPLIED milestone, or the part of the window outside the measured one.
                entry['entry_before_applied'] = ','.join(k for k, v in points if v < begin) or 'none'
                entry['entry_window_before_applied_ns'] = max(0, min(begin, effect_ns) - inputs_ns)
    elif surface == 'day':
        entry = entry_unknown('no_winning_effect')
    entry_fields = [f"{k}={v}" for k, v in entry.items()]

    times = {key: int(chain[key]['elapsed_ns']) for key in order}
    times['compose'] = compose
    def duration(a, b):
        return times[b] - times[a] if a in times and b in times else 'unknown'

    # Only successive observed boundaries inside APPLIED..COMPOSE partition it.
    # The first clipped gap may already be part-way through a worker or wait.
    points = [('applied', begin)] + [(k,v) for k,v in times.items() if v >= begin]
    gaps = [f"gap_{a}_to_{b}_ns={y-x}" for (a,x),(b,y) in zip(points, points[1:])]
    worker_overlap = 'unknown'
    if 'worker' in times and 'finished' in times:
        worker_overlap = max(0, min(times['finished'], compose) - max(times['worker'], begin))
    competitor_ns, competitor = min(competitors, default=('unknown','unknown'))
    print(prefix, "matched", f"origin_ms={origin} surface={surface} plan={plan} coverage={coverage}",
          f"attempt={attempt} row={chain.get('row',{}).get('node','unknown')} cell={chain.get('cell',{}).get('node','unknown')} tile={token}",
          f"ticket={start_ticket} catalogue={cache} competitor={competitor} competitor_ns={competitor_ns}",
          f"first_tile={competitor if competitors and competitor_ns < compose else token}",
          f"first_to_winner_ns={max(0,compose-competitor_ns) if competitors else 'unknown'}",
          f"dispatch_wait_ns={duration('dispatch','worker')} worker_elapsed_ns={duration('worker','finished')}",
          f"worker_overlap_ns={worker_overlap}",
          f"resume_wait_ns={duration('finished','returned')} compose_to_decoded_ns={end-compose}",
          f"applied_to_compose_ns={max(0,compose-begin)} before_applied_ns={max(0,begin-compose)}",
          f"scan_overlap_ns={max(0,min(scan['scanned'],compose)-max(scan['scan'],begin))}",
          *(f"at_{key}_ns={times.get(key,'unknown')}" for key in
            'constraints inputs effect dispatch worker finished returned published usable row cell media compose'.split()),
          *entry_fields, *gaps,
          f"inputs_node={chain.get('inputs',{}).get('node','unknown')}",
          f"effect_node={chain.get('effect',{}).get('node','unknown')}",
          f"inputs_ticket={chain.get('inputs',{}).get('ticket','unknown')}")
except (KeyError, ValueError) as error:
    print(prefix, "unknown reason=", repr(error))
PY
}

# Only successive critical-path boundaries participate in ranking. Nested setup,
# registration, concurrent IO and refresh remain separate per-process evidence.
perf_a1_phase_summary() {
  python3 - "$@" <<'PY'
from pathlib import Path
import sys
samples = {}
tiles = {}
paths = {}
for path in sys.argv[1:]:
    matched_pid = None
    for line in Path(path).read_text().splitlines():
        if line.startswith("startup pid=") and " outcome=metrics matched " in line:
            fields = dict(pair.split('=') for pair in line.split() if '=' in pair)
            matched_pid = fields['pid']
            samples[matched_pid] = fields
        if line.startswith("tile_trace pid=") and " matched " in line:
            tile = dict(pair.split('=') for pair in line.split() if '=' in pair)
            if tile['pid'] == matched_pid:
                tiles[matched_pid] = tile
            else:
                print(f"tile pid mismatch in {path}: {line} expected={matched_pid}")
        if line.startswith("path_trace pid=") and " matched " in line:
            route = dict(pair.split('=') for pair in line.split() if '=' in pair)
            if route['pid'] == matched_pid and route['tile'] == tiles.get(matched_pid, {}).get('tile'):
                paths[matched_pid] = route
            else:
                print(f"path mismatch in {path}: {line} expected={matched_pid}")
if len(samples) != 5:
    print(f"startup ranking unknown: {len(samples)}/5 distinct matched processes", *sys.argv[1:])
    sys.exit()

print("startup n=5 synthetic emulator, pre_entry includes framework, VM and app, origin resolution 1 ms")
print("startup first catalogue milestones across tickets, elapsed gaps only. Scan overlap is with witness to applied.")
for group, names in (
    ('interval', 'pre_entry application to_activity activity_to_content content_to_compose '
                 'compose commit_to_publish publish_to_draw renderer'),
    ('subdivision', 'published_to_observed observed_to_visible visible_to_pictures pictures_to_witness '
                    'witness_to_applied applied_to_decoded decoded_to_draw'),
    ('context', 'scan scan_overlap scan_return published_to_fresh fresh_to_observed fresh_to_visible draw_to_accepted'),
):
    durations = {name: sorted(int(s[name + '_ns']) for s in samples.values()) for name in names.split()}
    for name, values in sorted(durations.items(), key=lambda item: item[1][2], reverse=True):
        print(f"startup {group}={name} median_ns={values[2]} min_ns={values[0]} max_ns={values[-1]}")
if samples.keys() != tiles.keys():
    print("tile ranking unknown: unmatched processes", samples.keys() ^ tiles.keys(), *sys.argv[1:])
    sys.exit()
print("tile elapsed gaps clipped to APPLIED. Load overlap is with APPLIED to tile apply.",
      "Loading does not measure decoder start. Gaps include unobserved work or waits, CPU blocking unknown.")
for pid, tile in tiles.items():
    print(f"tile pid={pid} layer={tile['layer']} mode={tile['mode']}")
gaps = {key for tile in tiles.values() for key in tile if '_to_' in key}
for group, keys in [('tile_gap', gaps), ('tile_context', ['pre_applied_ns','load_elapsed_ns','load_overlap_ns'])]:
    supported = {}
    for key in sorted(keys):
        values = sorted(int(tile[key]) for tile in tiles.values() if tile.get(key, 'unknown') != 'unknown')
        if len(values) == 5:
            supported[key] = values
        else:
            print(f"{group}={key[:-3]} unknown observations={len(values)}/5")
    for key, values in sorted(supported.items(), key=lambda item: item[1][2], reverse=True):
        print(f"{group}={key[:-3]} median_ns={values[2]} min_ns={values[0]} max_ns={values[-1]}")

if samples.keys() != paths.keys():
    print("path ranking unknown: unmatched processes", samples.keys() ^ paths.keys(), *sys.argv[1:])
    sys.exit()
print("Path gaps include unexplained elapsed time. Context spans may overlap gaps or precede APPLIED.",
      "Scan and worker overlap are with APPLIED to winning COMPOSE. CPU time and main-thread blocking unknown.")
for pid, route in paths.items():
    print(f"path pid={pid} surface={route['surface']} plan={route['plan']} coverage={route['coverage']}")
keys = {key for route in paths.values() for key in route if key.startswith('gap_')}
for group, names in [('path_gap', keys), ('path_context', [
        'dispatch_wait_ns','worker_elapsed_ns','worker_overlap_ns','resume_wait_ns','scan_overlap_ns',
        'applied_to_compose_ns','before_applied_ns','compose_to_decoded_ns','first_to_winner_ns'])]:
    supported = {}
    for key in sorted(names):
        values = sorted(int(r[key]) for r in paths.values() if r.get(key,'unknown') != 'unknown')
        name = key.removeprefix('gap_')[:-3]
        if len(values) == 5:
            supported[name] = values
        else:
            print(f"{group}={name} unknown observations={len(values)}/5")
    for name, values in sorted(supported.items(), key=lambda item: item[1][2], reverse=True):
        print(f"{group}={name} median_ns={values[2]} min_ns={values[0]} max_ns={values[-1]}")

# Planning effect entry. Each process reconciles against its own INPUTS to EFFECT interval. Successive
# gaps partition only observed boundaries, context spans overlap them and are never added. Coroutine
# dispatch is not observed: gaps ending at EFFECT include it with any other main-thread work or wait.
print("entry gaps are elapsed time between successive observed boundaries. CPU time, blocking,",
      "dispatch latency and causality unknown. Context spans overlap gaps.")
for pid, route in paths.items():
    print(f"entry pid={pid} status={route.get('entry_status','unknown')} reason={route.get('entry_reason','unknown')}",
          *(f"{k}={route[k]}" for k in ('entry_inputs_to_effect_ns','entry_gaps_sum_ns','entry_unobserved',
              'entry_applied','entry_settled','entry_frames_before_effect','entry_frames_after_effect',
              'entry_before_applied','entry_window_before_applied_ns','entry_forgotten_ns','entry_relearn',
              'entry_points') if k in route))
entry_keys = {key for route in paths.values() for key in route
              if key.startswith('entry_gap_') or key.startswith('entry_context_')}
for group, prefix in (('entry_gap', 'entry_gap_'), ('entry_context', 'entry_context_')):
    supported = {}
    for key in sorted(k for k in entry_keys if k.startswith(prefix)) + (
            ['entry_inputs_to_effect_ns'] if group == 'entry_gap' else []):
        values = sorted(int(r[key]) for r in paths.values() if r.get(key, 'unknown') != 'unknown')
        name = key.removeprefix('entry_gap_').removeprefix('entry_context_').removeprefix('entry_')[:-3]
        if len(values) == 5:
            supported[name] = values
        else:
            print(f"{group}={name} unknown observations={len(values)}/5")
    for name, values in sorted(supported.items(), key=lambda item: item[1][2], reverse=True):
        print(f"{group}={name} median_ns={values[2]} min_ns={values[0]} max_ns={values[-1]}")

PY
}

# #603: photos <first>..<last> of the scale library, unpacked on the emulator's media volume and scanned by its
# own MediaProvider, as in PERF-SCAN-1B. Inserting them one by one took 81 minutes for 150,000 (run 52448386495).
perf_a1_place_library() {
  local first="$1" last="$2" started="$SECONDS" library record found
  library="${RUNNER_TEMP:-/tmp}/perf-a1-library.tar.gz"
  record="ui-evidence/perf-a1-library-$last.txt"
  python3 scripts/generate_perf_a1_library.py "$library" --first "$first" --last "$last"
  adb push "$library" /data/local/tmp/perf-a1-library.tar.gz
  {
    adb shell df -h /data
    adb shell df -i /data
    adb shell 'mkdir -p /data/media/0/Pictures && cd /data/media/0/Pictures &&
      tar -xzf /data/local/tmp/perf-a1-library.tar.gz && rm /data/local/tmp/perf-a1-library.tar.gz &&
      chown -R media_rw:media_rw /data/media/0/Pictures/ATLAS-PerfA1A'
    printf 'unpacked_after_s=%s\n' "$((SECONDS - started))"
    adb shell content call --uri content://media/ --method scan_volume --arg external_primary
    printf 'scanned_after_s=%s\n' "$((SECONDS - started))"
    adb shell df -h /data
  } 2>&1 | tee "$record"
  found="$(adb shell 'ls /data/media/0/Pictures/ATLAS-PerfA1A | wc -l' | tr -d '\r ')"
  [[ "$found" == "$last" ]] || { echo "::error::PERF-A1A placed $found of $last photos"; return 1; }
}
# #603: compile Atlas as the phone does after an update, with the profile inside its own APK, and keep Android's
# whole record of it. An APK installed by adb brings no profile of its own: Atlas's own receiver hands it to Android
# first, or the compiler finds nothing to compile and leaves status=verify.
# Sets PERF_A1_COMPILED to the state Android reports; only speed-profile decides anything.
perf_a1_compile_ahead() {
  local pkg="$1" record="ui-evidence/perf-a1-$2-dexopt.txt" apk began status=0
  apk="$(adb shell pm path "$pkg" | head -1 | tr -d '\r')"
  apk="${apk#package:}"
  {
    echo "===== before: dumpsys package dexopt"
    adb shell dumpsys package dexopt
    echo "===== the profile in the APK, handed to Android"
    adb shell am broadcast --include-stopped-packages -a androidx.profileinstaller.action.INSTALL_PROFILE \
      "$pkg/androidx.profileinstaller.ProfileInstallReceiver" || echo "broadcast exit=$?"
    echo "===== cmd package compile -m speed-profile -f $pkg"
    began="$(date +%s%N)"
    adb shell cmd package compile -m speed-profile -f "$pkg" || status=$?
    echo "exit=$status took_ms=$(( ($(date +%s%N) - began) / 1000000 ))"
    echo "===== files beside $apk"
    adb shell ls -lR "${apk%/*}" || echo "ls exit=$?"
    echo "===== after: dumpsys package dexopt"
    adb shell dumpsys package dexopt
  } > "$record" 2>&1
  PERF_A1_COMPILED="$(awk -v head="[$pkg]" '
    /^===== after/ { after=1 }
    after && $1 == head { on=1; next }
    on && /^  \[/ { exit }
    on && match($0, /\[status=[^]]*\]/) { print substr($0, RSTART + 8, RLENGTH - 9); exit }' "$record")"
  PERF_A1_COMPILED="${PERF_A1_COMPILED:-not_reported}"
  sed -n '/^===== the profile/,/^===== after/p' "$record"
  echo "ATLAS_PERF_A1 compiled=$PERF_A1_COMPILED fixture_rows=$2 record=$record"
  [[ "$PERF_A1_COMPILED" == "speed-profile" ]] ||
    echo "::warning::PERF-A1A Android reports compiled=$PERF_A1_COMPILED: these numbers are diagnostic, not the decision"
}
# #603: the steps over the whole saved library in one cold start, from the app's own event=stage lines on stdin.
# A step can run again after the scan, so the first one with every photo counts. A step without a line says so.
perf_a1_stages() {
  awk -v pid="pid=$1" -v rows="rows=$2" '
    $1 == "event=stage" && $3 == pid && $4 == rows {
      name = substr($2, 7)
      if (name in took) next
      took[name] = substr($5, 12); cpu[name] = substr($6, 8)
    }
    END {
      count = split("decode sort first_rows all_rows", names, " ")
      for (i = 1; i <= count; i++) {
        name = names[i]
        printf "%s%s_ms=%s %s_cpu_ms=%s", (i > 1 ? " " : ""), name, (name in took ? took[name] : "none"), name, (name in cpu ? cpu[name] : "none")
      }
      printf " decode_sort_ms=%s\n", ("decode" in took && "sort" in took ? sprintf("%.3f", took["decode"] + took["sort"]) : "none")
    }'
}
# The middle value of every column of the lines perf_a1_stages printed, one line per start, on stdin.
perf_a1_stage_medians() {
  awk '
    { for (i = 1; i <= NF; i++) { split($i, pair, "="); names[i] = pair[1]; if (pair[2] != "none") v[i, ++n[i]] = pair[2] + 0 }; columns = NF }
    END {
      for (i = 1; i <= columns; i++) {
        for (a = 2; a <= n[i]; a++) { x = v[i, a]; for (b = a - 1; b > 0 && v[i, b] > x; b--) v[i, b + 1] = v[i, b]; v[i, b + 1] = x }
        printf "%sp50_%s=%s(n=%d)", (i > 1 ? " " : ""), names[i], (n[i] ? sprintf("%.3f", v[i, int((n[i] * 50 + 99) / 100)]) : "none"), n[i]
      }
      printf "\n"
    }'
}

# PERF-A1A #546: six-row arm after the connected suite; scale arm on a dedicated hosted invocation.
# The shell owns process-cold boundaries (the test runner cannot kill itself).
# Every destructive action is scoped to one GitHub-hosted emulator.
run_perf_a1_cached_frame() (
  set -euo pipefail
  local pkg=nl.atlas.gallery fixture_count="${1:-6}" scale=1
  case "$fixture_count" in
    6) scale=0 ;;
    150000|250000) ;;
    *) echo "::error::Unsupported PERF-A1A fixture count: $fixture_count"; exit 1 ;;
  esac
  [[ "${GITHUB_ACTIONS:-}" == "true" ]] || {
    echo "::error::PERF-A1A requires a hosted emulator"; exit 1;
  }
  [[ "$(adb devices | awk '/^emulator-[0-9]+[[:space:]]+device$/ { n++ } END { print n+0 }')" == "1" ]] || {
    echo "::error::PERF-A1A requires exactly one emulator"; exit 1;
  }
  [[ "$(adb devices | awk '$2 == "device" { n++ } END { print n+0 }')" == "1" ]] || {
    echo "::error::PERF-A1A refuses any second connected device"; exit 1;
  }
  [[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == "1" ]] || {
    echo "::error::PERF-A1A cannot run on a handset"; exit 1;
  }
  local head model api
  head="$(git rev-parse HEAD)"
  [[ "$head" =~ ^[0-9a-f]{40}$ ]] || { echo "::error::Unknown app/test head"; exit 1; }
  model="$(adb shell getprop ro.product.model | tr -cd '[:alnum:]_.-')"
  api="$(adb shell getprop ro.build.version.sdk | tr -d '\r')"
  [[ -n "$model" && "$api" =~ ^[0-9]+$ ]] || {
    echo "::error::Cannot identify hosted emulator model/API"; exit 1;
  }

  # Only the disposable six-image upgrade emulator. Keep diagnostics flat for
  # the existing ui-evidence/* shard upload, including failed launches.
  local trace_prefix="" trace_remote trace_python=python3 trace_tool=scripts/summarize_perf_a1_startup_trace.py
  local -a trace_samples=()
  trace_setup() {
    local env_dir
    timeout 15 adb shell perfetto --version || echo "perfetto version exit=$?"
    timeout 15 adb shell perfetto --query || echo "perfetto query exit=$?"
    timeout 15 adb shell atrace --list_categories || echo "atrace exit=$?"
    [[ -f "$trace_tool" ]] || { echo "Missing analyzer $trace_tool"; return 1; }
    env_dir="$(mktemp -d)" || return
    python3 -m venv "$env_dir" &&
      timeout 90 "$env_dir/bin/python" -m pip install --disable-pip-version-check perfetto==0.60.0 &&
      trace_python="$env_dir/bin/python" &&
      timeout 60 "$trace_python" -c 'from perfetto.trace_processor import TraceProcessor
with TraceProcessor() as tp:
    print(list(tp.query("SELECT sqlite_version() AS sqlite_version")))'
  }
  trace_start() {
    trace_prefix="ui-evidence/pictures-startup-trace-$(( ${#pids[@]} + 1 ))"
    trace_remote="/data/misc/perfetto-traces/atlas-$BASHPID-${#pids[@]}.pftrace"
    echo "incomplete" > "$trace_prefix.status"
    echo "head=$head model=$model api=$api remote=$trace_remote start_host_ns=$(date +%s%N)" > "$trace_prefix.log"
    # Duration bounds an orphan even if adb disconnects. Stream periodically
    # so a missing frame and the long reporter-stall poll cannot wrap startup.
    cat > "$trace_prefix.config" <<CONFIG
duration_ms: 30000
write_into_file: true
file_write_period_ms: 500
buffers { size_kb: 32768 }
data_sources { config { name: "linux.process_stats" process_stats_config { scan_all_processes_on_start: true } } }
data_sources { config { name: "linux.ftrace" ftrace_config {
  ftrace_events: "sched/sched_switch"
  ftrace_events: "sched/sched_waking"
  ftrace_events: "sched/sched_wakeup_new"
  ftrace_events: "sched/sched_process_exit"
  ftrace_events: "task/task_newtask"
  ftrace_events: "task/task_rename"
  ftrace_events: "ftrace/print"
  atrace_categories: "am"
  atrace_categories: "wm"
  atrace_categories: "view"
  atrace_categories: "gfx"
  atrace_categories: "dalvik"
  atrace_categories: "binder_driver"
  atrace_categories: "res"
  atrace_apps: "$pkg"
} } }
CONFIG
    local rc=0
    timeout 40 adb shell perfetto --background-wait --txt -c - -o "$trace_remote" \
      < "$trace_prefix.config" > "$trace_prefix.pid" 2>> "$trace_prefix.log" || rc=$?
    echo "ready_host_ns=$(date +%s%N) start exit=$rc" >> "$trace_prefix.log"
    if (( rc == 0 )) && [[ "$(tr -d '\r' < "$trace_prefix.pid")" =~ ^[1-9][0-9]*$ ]]; then
      echo ok > "$trace_prefix.status"
      timeout 10 adb shell cat /proc/uptime > "$trace_prefix.uptime" 2>> "$trace_prefix.log" ||
        echo "prelaunch uptime exit=$?" >> "$trace_prefix.status"
    else
      echo "start exit=$rc pid=$(cat "$trace_prefix.pid")" > "$trace_prefix.status"
    fi
  }
  trace_stop() {
    local tracer rc=0
    echo "stop_begin_host_ns=$(date +%s%N)"
    tracer="$(tr -d '\r' < "$trace_prefix.pid")"
    if [[ "$tracer" =~ ^[1-9][0-9]*$ ]]; then
      # Signal only our instance. Wait for the final buffer flush before pull.
      timeout 15 adb shell "
        if [ -e /proc/$tracer ]; then
          tr '\\0' ' ' < /proc/$tracer/cmdline | grep -F '$trace_remote' || exit 2
          kill -INT $tracer || exit 3
          while [ -e /proc/$tracer ]; do sleep 0.1; done
        fi" || rc=$?
      if (( rc )); then echo "stop exit=$rc" >> "$trace_prefix.status"; fi
    fi
    if [[ ! "$tracer" =~ ^[1-9][0-9]*$ || "$rc" != 0 ]]; then
      # No verified PID to signal. Let the bounded session finalize before pull.
      timeout 35 adb shell "
        for candidate in \$(pidof perfetto); do
          while tr '\\0' ' ' < /proc/\$candidate/cmdline | grep -Fq '$trace_remote'; do
            sleep 0.2
            [ -e /proc/\$candidate ] || break
          done
        done" || echo "wait exit=$?" >> "$trace_prefix.status"
    fi
    # Publish only a complete pull. A recovered disconnect belongs in the log
    # only, since the analyzer requires an exact ok and earlier errors stand.
    local attempt wait_rc
    for attempt in pull "pull retry"; do
      rc=0
      timeout 30 adb pull "$trace_remote" "$trace_prefix.pftrace.part" || rc=$?
      echo "$attempt exit=$rc"
      if (( rc == 0 )); then
        mv "$trace_prefix.pftrace.part" "$trace_prefix.pftrace" || echo "publish exit=$?" >> "$trace_prefix.status"
        break
      fi
      rm -f "$trace_prefix.pftrace.part" || echo "discard partial exit=$?" >> "$trace_prefix.status"
      if [[ "$attempt" == "pull retry" ]]; then
        echo "$attempt exit=$rc" >> "$trace_prefix.status"
        break
      fi
      wait_rc=0
      timeout 60 adb wait-for-device || wait_rc=$?
      echo "pull wait-for-device exit=$wait_rc"
      if (( wait_rc )); then
        echo "pull wait-for-device exit=$wait_rc" >> "$trace_prefix.status"
        break
      fi
    done
    timeout 10 adb shell rm -f "$trace_remote" || echo "rm exit=$?" >> "$trace_prefix.status"
    echo "stop_host_ns=$(date +%s%N)"
    cat "$trace_prefix.status"
  }
  trace_report() {
    local rc=0
    echo "phase=$1 outcome=$2" >> "$trace_prefix.log"
    trace_stop >> "$trace_prefix.log" 2>&1
    timeout 60 "$trace_python" "$trace_tool" "$trace_prefix" "$1" 2>> "$trace_prefix.log" | tee "$trace_prefix.analysis" || rc=$?
    if (( rc )); then
      echo "main thread unknown analysis exit=$rc see $trace_prefix.log" | tee -a "$trace_prefix.log"
    fi
    echo "analysis_end_host_ns=$(date +%s%N)" >> "$trace_prefix.log"
    trace_prefix=""
  }

  record_launch_failure() {
    if [[ "$fixture_count" == "6" ]]; then
      local file="ui-evidence/pictures-startup-phase-$(( ${#pids[@]} + 1 ))-launch.txt"
      echo "head=$head outcome=$1 pidof=$pid" > "$file"
      timeout 30 adb logcat -d -v threadtime -s ATLAS_PERF_A1:I >> "$file" 2>&1 || echo "logcat exit=$?" >> "$file"
    fi
  }
  record_cold_attempt() {
    if [[ "$fixture_count" == "6" ]]; then
      echo "attempt=${#pids[@]} head=$head emulator=$model api=$api fixture_rows=$fixture_count" >> "$phase_record"
      if [[ "$1" == retry_reporter_stall || "$1" == failed_no_completion ]]; then
        echo "$stall_reason unmeasured_so_far=$unreported_frames max=$max_unreported_frames" >> "$phase_record"
      fi
      perf_a1_phases "$phase_record" "$pid" "$1" "${2:-0}" <<<"$capture"
      if [[ "$1" == metrics || "$1" == commit ]]; then trace_samples+=("$trace_prefix"); fi
      trace_report "$phase_record" "$1"
    fi
  }
  local seeded=0 phase_seq=0
  mkdir -p ui-evidence
  a1_phase() {
    local phase="$1" method="$2" test_class="${4:-PerfA1CachedFirstFrameBenchmarkTest}"
    local capture="/tmp/atlas-perf-a1-${fixture_count}-${phase}.txt" instrument_status=0 phase_record
    phase_seq=$((phase_seq + 1))
    phase_record="ui-evidence/perf-a1-${fixture_count}-${phase_seq}-${phase}.txt"
    echo "ATLAS_PERF_A1 phase=$phase fixture_rows=$fixture_count event=begin"
    adb shell am instrument -w -r -e atlasPerfA1Phase "$phase" \
      -e atlasPicturesStartupCase "${3:-none}" \
      -e atlasPerfA1FixtureCount "$fixture_count" \
      -e class "nl.atlas.gallery.$test_class#$method" \
      "$RUNNER" > "$capture" 2>&1 || instrument_status=$?
    cp "$capture" "$phase_record"
    if [[ "$scale" == "1" ]]; then
      timeout 30 adb logcat -d -v threadtime -s ATLAS_PERF_A1_FIXTURE:I > "${phase_record%.txt}-fixture-logcat.txt" 2>&1 || echo "logcat exit=$?" >> "${phase_record%.txt}-fixture-logcat.txt"
      cat "${phase_record%.txt}-fixture-logcat.txt"
    fi
    echo "ATLAS_PERF_A1 phase=$phase fixture_rows=$fixture_count event=end exit=$instrument_status record=$phase_record"
    if [[ "$instrument_status" != "0" ]] || ! perf_a1_test_ran "$capture"; then
      cat "$capture"
      echo "::error::PERF-A1A $phase instrumentation did not pass, or its test was skipped"
      timeout 30 adb logcat -d -b crash -t 200 || true
      # A process that Android killed leaves nothing in the crash log; this says who ended it and why.
      timeout 30 adb shell dumpsys activity exit-info "$pkg" 2>&1 | tee "${phase_record%.txt}-exit-info.txt" || true
      return 1
    fi
  }
  a1_cleanup() {
    local wait_rc=0
    timeout 60 adb wait-for-device || wait_rc=$?
    if (( wait_rc )); then echo "PERF-A1A cleanup wait-for-device exit=$wait_rc" >&2; fi
    a1_phase cleanup cleanupOnlyPerfA1Fixture || return 1
    return "$wait_rc"
  }
  a1_finish() {
    local status="$?" cleanup_status=0
    trap - EXIT
    if [[ -n "$trace_prefix" ]]; then
      timeout 15 adb logcat -d -v threadtime -s ATLAS_PERF_A1:I > "$trace_prefix.incomplete" 2>&1 || echo "logcat exit=$?" >> "$trace_prefix.incomplete"
      echo "incomplete attempt exit=$status" >> "$trace_prefix.status"
      trace_report "$trace_prefix.incomplete" incomplete
    fi
    # The scale library is not Atlas's to delete, and the next size builds on it; the emulator ends with the job.
    if [[ "$seeded" == "1" && "$scale" == "0" ]]; then
      a1_cleanup || cleanup_status=1
    fi
    # The fixture marker/cache and grant are disposable; never leave them for
    # the following #31 / #43 test lanes, even on a failing benchmark.
    adb shell pm clear "$pkg" >/dev/null || cleanup_status=1
    if (( status == 0 )); then status=$cleanup_status; fi
    if [[ "$status" == "0" ]]; then
      echo "PASS: PERF-A1A completed-frame witness, synthetic cached Pictures, five distinct cold PIDs, five same-PID warm returns, refresh and cleanup"
    fi
    exit "$status"
  }
  trap a1_finish EXIT
  if [[ "$fixture_count" == "6" ]]; then
    trap 'exit 130' INT
    trap 'exit 143' TERM
    trace_setup > ui-evidence/pictures-startup-trace-tools.log 2>&1 ||
      echo "trace setup exit=$?" | tee -a ui-evidence/pictures-startup-trace-tools.log
  fi

  adb shell pm clear "$pkg" >/dev/null
  adb shell pm grant "$pkg" android.permission.READ_MEDIA_IMAGES
  adb shell pm grant "$pkg" android.permission.READ_MEDIA_VIDEO
  PERF_A1_COMPILED=debug_build
  if [[ "$scale" == "1" ]]; then perf_a1_compile_ahead "$pkg" "$fixture_count"; fi
  seeded=1
  echo "ATLAS_PERF_A1 fixture_rows=$fixture_count zoom_stop=MEDIUM head=$head compiled=$PERF_A1_COMPILED"
  a1_phase seed seedCachedPicturesOutsideTimedWindow

  local -a times=() warm_times=() pids=() phase_samples=() stages=()
  local i attempt pid capture line ms logged_pid ready refreshed
  # A cold launch whose first Photos draw was already the *fresh* publication
  # (the cache was never drawn) measures nothing: it is an invalid attempt, not
  # a slow sample. Allow at most two such attempts per run, each a new process,
  # each printed; they never reach the latency aggregate. A cached draw whose
  # completed frame cannot be matched stays a hard failure.
  # #1439: a scan of 150,000 rows takes seconds, so there a first draw that came only once the scan
  # had confirmed the cache means that the page waited for the scan: the same invalid attempt.
  # The six-row scan is over in half a second, before any page can be drawn (all three starts of
  # run 48248695158), so that arm cannot tell the two apart: it prints and counts them (after_scan).
  # There PicturesTopJvmTest holds the scan and proves that the cached page does not wait for it.
  local invalid_attempts=0 max_invalid_attempts=2 cold_first after_scan=0
  # #1051: the emulator sometimes reports no FrameMetrics at or after the one
  # frame that drew the cached grid (19 of 23 red PERF-A1A steps, 22-29 Nov:
  # eligible_draws=1, metric_cb frozen, nearest metric 12-16 frames earlier).
  # That launch has no measurable completion time, which is not evidence of a
  # slow or missing cached grid. Only when perf_a1_reporter_stall proves that
  # exact state (same live PID, no crash or ANR, four snapshots with the draw
  # still outstanding and metric_cb frozen while frames keep coming) is it
  # counted as unmeasured: new process, printed, never in the aggregate, at
  # most two per run. Anything else fails as before. A third still fails the step,
  # because then the witness itself is suspect. Five exact-match samples stay
  # required.
  local unreported_frames=0 max_unreported_frames=2 reseed=0
  local cold_by_commit=0 warm_by_commit=0
  while (( ${#times[@]} < 5 )); do
    i=$(( ${#times[@]} + 1 ))
    if (( i > 1 )) || [[ "$reseed" == "1" ]]; then
      reseed=0
      # The previous verify was in another runner process; rewrite the same
      # synthetic cache before this sample's timer starts.
      a1_phase seed seedCachedPicturesOutsideTimedWindow
    fi
    adb shell am force-stop "$pkg"
    adb logcat -c || true
    if [[ "$fixture_count" == "6" ]]; then trace_start; fi
    adb shell am start -W -n "$pkg/.MainActivity" >/dev/null
    pid="$(adb shell pidof "$pkg" | tr -d '\r')" || {
      record_launch_failure "pidof_exit=$?"
      echo "::error::Missing cold app PID"; exit 1
    }
    [[ "$pid" =~ ^[0-9]+$ ]] || {
      record_launch_failure missing_pid
      echo "::error::Missing cold app PID"; exit 1
    }
    for prior in "${pids[@]}"; do
      [[ "$pid" != "$prior" ]] || {
        record_launch_failure reused_pid
        echo "::error::Reused PID across independent cold samples"; exit 1;
      }
    done
    pids+=("$pid")
    line=""
    refreshed=0
    for attempt in $(seq 1 180); do
      capture="$(timeout 30 adb logcat -d -v raw -s ATLAS_PERF_A1:I || true)"
      line="$(printf '%s\n' "$capture" | grep "^mode=cold pid=$pid " | tail -1 || true)"
      if printf '%s\n' "$capture" | grep -Fxq "event=refreshed pid=$pid grant=1"; then
        refreshed=1
      fi
      if [[ -n "$line" && "$refreshed" == "1" ]]; then break; fi
      sleep 0.5
    done
    # Retain timed phase ordering for every attempt, including ones that fail
    # or are retried. Raw timestamped records are separate from the metric.
    local phase_record="ui-evidence/pictures-startup-phase-${#pids[@]}-pid${pid}.txt" phase_status=0
    timeout 30 adb logcat -d -v threadtime -s ATLAS_PICTURES_PLAN:I ATLAS_PERF_A1:I ATLAS_SCAN:I > "$phase_record" 2>&1 || phase_status=$?
    echo "logcat exit=$phase_status" >> "$phase_record"
    [[ "$refreshed" == "1" ]] || {
      record_cold_attempt failed_missing_refresh
      echo "::error::PERF-A1A fresh background publication did not follow cold render"; exit 1;
    }
    if [[ "$line" =~ ^mode=cold[[:space:]]pid=([0-9]+)[[:space:]]elapsed_ms=([0-9]+[.][0-9]+)[[:space:]]cached=1[[:space:]]draw=grid[[:space:]]frame=completed$ ]]; then
      logged_pid="${BASH_REMATCH[1]}"
      ms="${BASH_REMATCH[2]}"
    else
      # A missing completed cached frame is an unsuccessful measured sample,
      # never a fast latency. These debug-only app events distinguish an
      # absent cached draw from an unmatched completed frame.
      local draw_seen=0 match_seen=0
      if printf '%s\n' "$capture" | grep -Eq "^event=cached_draw pid=$pid( |$)"; then
        draw_seen=1
      fi
      if printf '%s\n' "$capture" | grep -Fxq "event=vsync_match pid=$pid"; then
        match_seen=1
      fi
      echo "ATLAS_PERF_A1 sample mode=cold index=$i pid=$pid outcome=no_completed_cached_frame cached_draw=$draw_seen vsync_match=$match_seen refreshed=$refreshed emulator=$model api=$api head=$head"
      # Full record of this attempt before the next logcat clear: every
      # witness line, the live PID, and Android's crash/ANR events for it.
      local attempt_file="ui-evidence/diag-1051-perf-a1-attempt-${#pids[@]}-pid${pid}.txt"
      local live_pid fatal_events stall_reason
      local pid_status=0
      live_pid="$(adb shell pidof "$pkg" 2>&1 | tr -d '\r')" || pid_status=$?
      mkdir -p ui-evidence
      {
        echo "===== PERF-A1A attempt ${#pids[@]} sample_index=$i pid=$pid head=$head"
        echo "===== pidof $pkg: output='$live_pid' exit=$pid_status"
        echo "===== full ATLAS_PERF_A1 capture"
        printf '%s\n' "$capture"
      } >"$attempt_file" || true
      perf_a1_read_fatal_events "$pid" "$pkg" "$attempt_file"
      fatal_events="$PERF_A1_FATAL_EVENTS"
      diag_full_1110 "$attempt_file" "main log, this process" adb logcat -d -v threadtime --pid="$pid"
      diag_full_1110 "$attempt_file" "ATLAS exit-info" adb shell dumpsys activity exit-info "$pkg"
      # EXCERPT: the four diagnostic snapshots; full record in $attempt_file.
      echo "ATLAS_PERF_A1 attempt_record file=$attempt_file (full capture; the lines below are an excerpt)"
      printf '%s\n' "$capture" | grep "^event=frame_diag pid=$pid " | tail -4 || true
      if [[ "$draw_seen" == "0" && "$refreshed" == "1" ]] &&
         (( invalid_attempts < max_invalid_attempts )); then
        record_cold_attempt retry_fresh_before_draw
        invalid_attempts=$(( invalid_attempts + 1 ))
        echo "ATLAS_PERF_A1 invalid_attempt index=$i pid=$pid reason=fresh_publication_before_cached_draw count=$invalid_attempts max=$max_invalid_attempts retry=new_process"
        continue
      fi
      if stall_reason="$(perf_a1_reporter_stall "$capture" "$pid" "$live_pid" "$fatal_events" "$PERF_A1_EVENTS_READ")" &&
         (( unreported_frames < max_unreported_frames )); then
        record_cold_attempt retry_reporter_stall
        unreported_frames=$(( unreported_frames + 1 ))
        reseed=1
        echo "ATLAS_PERF_A1 unmeasured_attempt index=$i pid=$pid $stall_reason count=$unreported_frames max=$max_unreported_frames retry=new_process"
        continue
      fi
      record_cold_attempt failed_no_completion
      echo "ATLAS_PERF_A1 not_retried index=$i pid=$pid $stall_reason unmeasured_so_far=$unreported_frames max=$max_unreported_frames"
      echo "::error::PERF-A1A has no attributable completed cached grid frame"; exit 1;
    fi
    local measured_pid
    measured_pid="$(adb shell pidof "$pkg" | tr -d '\r')" || measured_pid="pidof_exit=$? output=$measured_pid"
    [[ "$logged_pid" == "$pid" && "$measured_pid" == "$pid" ]] || {
      echo "expected_pid=$pid logged_pid=$logged_pid live_pid=$measured_pid" >> "$phase_record"
      record_cold_attempt failed_pid
      echo "::error::PERF-A1A cached draw belonged to a different process"; exit 1;
    }
    cold_first="$(perf_a1_first_draw "$capture" "$pid")"
    if [[ "$cold_first" != "cache" ]]; then
      if [[ "$scale" == "1" ]]; then
        printf '%s\n' "$capture"
        (( invalid_attempts < max_invalid_attempts )) || {
          echo "::error::PERF-A1A the first Pictures page waited for the scan: pid=$pid ms=$ms first_draw=$cold_first"; exit 1;
        }
        invalid_attempts=$(( invalid_attempts + 1 ))
        # The app saved a cache with a checkpoint, which makes the next scan short: seed again.
        reseed=1
        echo "ATLAS_PERF_A1 invalid_attempt index=$i pid=$pid ms=$ms reason=first_draw_waited_for_scan first_draw=$cold_first count=$invalid_attempts max=$max_invalid_attempts retry=new_process"
        continue
      fi
      after_scan=$(( after_scan + 1 ))
    fi
    if [[ "$scale" == "1" ]]; then
      local scale_capture scale_first_draw size="$(( fixture_count / 1000 ))k"
      scale_capture="$(timeout 30 adb logcat -d -v raw -s ATLAS_PICTURES_STARTUP:I)"
      printf '%s\n' "$scale_capture" > "ui-evidence/pictures-startup-${size}-medium-${i}.txt"
      scale_first_draw="$(printf '%s\n' "$scale_capture" | grep "^pid=$pid " | head -1 || true)"
      if [[ "$scale_first_draw" != "pid=$pid surface=day stop=MEDIUM" ]]; then
        cat "ui-evidence/pictures-startup-${size}-medium-${i}.txt"
        echo "::error::$size first decoded photo surface: $scale_first_draw"; exit 1
      fi
      adb exec-out screencap -p > "ui-evidence/pictures-startup-${size}-medium-${i}-post-witness.png"
      # Keep actual decoded draws, not plan-ready events. Match the epoch and
      # anchor to distinguish a real prefix handoff from a fresh publication.
      local plan_record="ui-evidence/pictures-startup-${size}-plan-${i}.txt" plan_status=0
      timeout 30 adb logcat -d -v raw -s ATLAS_PICTURES_PLAN:I > "$plan_record" 2>&1 || plan_status=$?
      cat "$plan_record"
      awk -v pid="$pid" -v rows="$fixture_count" -v status="$plan_status" '
        $1 == "pid=" pid && $5 == "total=" rows {
          key=$3 SUBSEP $6 SUBSEP $7
          if ($2 == "stage=prefix" && $4 != "media=" rows && $6 != "anchor=-1") prefix[key]=1
          if ($2 == "stage=full" && $4 == "media=" rows && prefix[key]) matched=1
        }
        END { printf "ATLAS_PICTURES_PLAN pid=%s prefix_full_same_epoch_anchor=%s logcat_exit=%s\\n", pid, (matched ? "yes" : "not_observed"), status }
      ' "$plan_record"
      stages+=("$(perf_a1_stages "$pid" "$fixture_count" <<<"$capture")")
      echo "ATLAS_PERF_A1 sample stages index=$i pid=$pid ${stages[-1]} compiled=$PERF_A1_COMPILED fixture_rows=$fixture_count"
    fi
    times+=("$ms")
    # #1742: which signal proved this frame. "commit" is an upper bound (it holds the trip
    # to the main thread); the app falls back to it only when FrameMetrics stayed silent.
    local proved_by=metrics
    if grep -q "^event=metrics_lost pid=$pid mode=cold " <<<"$capture"; then
      proved_by=commit; cold_by_commit=$(( cold_by_commit + 1 ))
    fi
    record_cold_attempt "$proved_by" "$ms"
    phase_samples+=("$phase_record")
    echo "ATLAS_PERF_A1 sample mode=cold index=$i pid=$pid ms=$ms n=1 frame=completed cached=1 first_draw=$cold_first completed_by=$proved_by emulator=$model api=$api head=$head fixture_rows=$fixture_count zoom_stop=MEDIUM"

    # #1045: a real stopped Activity must return in the same process.
    adb shell input keyevent KEYCODE_HOME
    local stopped=0 warm="" warm_ms
    for attempt in $(seq 1 60); do
      capture="$(timeout 30 adb logcat -d -v raw -s ATLAS_PERF_A1:I || true)"
      if printf '%s\n' "$capture" | grep -Fxq "event=stopped pid=$pid"; then
        stopped=1; break
      fi
      sleep 0.5
    done
    [[ "$stopped" == "1" ]] || {
      printf '%s\n' "$capture"
      echo "::error::Warm return did not observe Activity stop"; exit 1;
    }
    adb shell am start -W -n "$pkg/.MainActivity" >/dev/null
    [[ "$(adb shell pidof "$pkg" | tr -d '\r')" == "$pid" ]] || {
      echo "::error::Warm return unexpectedly relaunched the process"; exit 1;
    }
    for attempt in $(seq 1 120); do
      capture="$(timeout 30 adb logcat -d -v raw -s ATLAS_PERF_A1:I || true)"
      warm="$(printf '%s\n' "$capture" | grep "^mode=warm pid=$pid " | tail -1 || true)"
      [[ -n "$warm" ]] && break
      sleep 0.5
    done
    if [[ "$warm" =~ ^mode=warm[[:space:]]pid=([0-9]+)[[:space:]]elapsed_ms=([0-9]+[.][0-9]+)[[:space:]]cached=[01][[:space:]]draw=grid[[:space:]]frame=completed$ ]]; then
      warm_ms="${BASH_REMATCH[2]}"
    else
      echo "::error::Warm return has no completed grid frame"
      printf '%s\n' "$capture"
      exit 1
    fi
    [[ "$(adb shell pidof "$pkg" | tr -d '\r')" == "$pid" ]] || {
      echo "::error::Warm frame process disappeared"; exit 1;
    }
    warm_times+=("$warm_ms")
    echo "ATLAS_PERF_A1 sample mode=warm index=$i pid=$pid ms=$warm_ms n=1 frame=completed emulator=$model api=$api head=$head fixture_rows=$fixture_count"
    if grep -q "^event=metrics_lost pid=$pid mode=warm " <<<"$capture"; then
      warm_by_commit=$(( warm_by_commit + 1 ))
    fi
    a1_phase verify verifyFreshPicturesAndCacheAfterColdFrame
  done
  [[ "${#times[@]}" == "5" && "${#warm_times[@]}" == "5" && "${#pids[@]}" == "$(( 5 + invalid_attempts + unreported_frames ))" ]] || {
    echo "::error::PERF-A1A fewer than five independent process-cold samples"; exit 1;
  }
  printf '%s\n' "${times[@]}" | sort -n | awk \
    -v model="$model" -v api="$api" -v head="$head" -v inv="$invalid_attempts" -v unrep="$unreported_frames" -v commit="$cold_by_commit" -v after="$after_scan" -v rows="$fixture_count" '{
      v[NR]=$1
    } END {
      p50=v[int((NR*50+99)/100)]
      p90=v[int((NR*90+99)/100)]
      p95=v[int((NR*95+99)/100)]
      printf "ATLAS_PERF_A1 aggregate mode=cold n=%d p50_ms=%.3f p90_ms=%.3f p95_ms=%.3f frame=completed emulator=%s api=%s head=%s invalid_attempts=%d unmeasured_attempts=%d completed_by_commit=%d after_scan=%d fixture_rows=%d zoom_stop=MEDIUM\n", NR, p50, p90, p95, model, api, head, inv, unrep, commit, after, rows
    }'
  printf '%s\n' "${warm_times[@]}" | sort -n | awk \
    -v model="$model" -v api="$api" -v head="$head" -v commit="$warm_by_commit" -v rows="$fixture_count" '{
      v[NR]=$1
    } END {
      printf "ATLAS_PERF_A1 aggregate mode=warm n=%d p50_ms=%.3f p90_ms=%.3f p95_ms=%.3f frame=completed emulator=%s api=%s head=%s completed_by_commit=%d fixture_rows=%d\n", NR, v[int((NR*50+99)/100)], v[int((NR*90+99)/100)], v[int((NR*95+99)/100)], model, api, head, commit, rows
    }'

  if [[ "$fixture_count" == "6" ]]; then
    perf_a1_phase_summary "${phase_samples[@]}"
    python3 "$trace_tool" --summary "${trace_samples[@]}" 2>&1 | tee ui-evidence/pictures-startup-trace-summary.txt ||
      echo "main thread summary unknown exit=$?"
  fi

  # The six-row arm owns the migration/choice matrix, not 28 extra scale launches.
  # The scale journey is separate from all timed samples and their aggregate.
  if [[ "$scale" == "1" ]]; then
    echo "ATLAS_PERF_A1 aggregate stages $(printf '%s\n' "${stages[@]}" | perf_a1_stage_medians) compiled=$PERF_A1_COMPILED emulator=$model api=$api head=$head fixture_rows=$fixture_count"
    a1_phase scale-index exerciseFullIndexAfterColdSamples none PicturesScaleIndexJourneyTest
    exit 0
  fi

  # Separate from timed samples: seed each persisted state, then cold-launch
  # twice. The second launch proves migration is not repeated. The first
  # decoded-photo witness reports the actual mounted surface and runtime stop.
  local case expected surface restart matrix_capture first_draw
  # FrameMetrics timestamps describe app completion, not SurfaceFlinger
  # presentation or the frame returned by adb screencap. Preserve both records
  # without implying that sampled pixels are aligned to the app's exact vsync.
  a1_matrix_frame_record() {
    local stem="$1" observed_pid="$2" frame_log status=0
    frame_log="$stem-frame-metrics.txt"
    timeout 30 adb logcat -d -v monotonic -s ATLAS_PICTURES_FRAME:I > "$frame_log" 2>&1 || status=$?
    printf 'pid=%s logcat_exit=%s pixel_alignment=unproven capture=screencap_without_presented_frame_id\n' "$observed_pid" "$status" >> "$frame_log"
    cat "$frame_log"
  }

  for case in legacy-missing legacy-3 legacy-4 legacy-7 legacy-12 legacy-28 legacy-invalid \
      ORIGINAL LARGE MEDIUM SMALL MONTH YEAR invalid-versioned; do
    case "$case" in
      legacy-3) expected=LARGE ;;
      ORIGINAL|LARGE|MEDIUM|SMALL|MONTH|YEAR) expected="$case" ;;
      *) expected=MEDIUM ;;
    esac
    case "$expected" in
      ORIGINAL|LARGE|MEDIUM) surface=day ;;
      *) surface=square ;;
    esac
    a1_phase matrix-seed seedPicturesStartupCase "$case"
    for restart in 1 2; do
      adb shell am force-stop "$pkg"
      adb logcat -c
      adb shell am start -W -n "$pkg/.MainActivity" >/dev/null
      pid="$(adb shell pidof "$pkg" | tr -d '\r')"
      [[ "$pid" =~ ^[0-9]+$ ]]
      first_draw=""
      for attempt in $(seq 1 60); do
        matrix_capture="$(timeout 30 adb logcat -d -v raw -s ATLAS_PICTURES_STARTUP:I)"
        first_draw="$(printf '%s\n' "$matrix_capture" | grep "^pid=$pid " | head -1 || true)"
        [[ -z "$first_draw" ]] || break
        sleep 1
      done
      printf '%s\n' "$matrix_capture" > "ui-evidence/pictures-startup-${case}-${restart}.txt"
      if [[ "$first_draw" != "pid=$pid surface=$surface stop=$expected" ]]; then
        cat "ui-evidence/pictures-startup-${case}-${restart}.txt"
        echo "::error::Pictures startup case=$case restart=$restart expected surface=$surface stop=$expected actual=$first_draw"
        exit 1
      fi
      echo "ATLAS_PICTURES_STARTUP case=$case restart=$restart head=$head $first_draw"
      # Post-witness state capture; not synchronized first-frame pixels.
      adb exec-out screencap -p > "ui-evidence/pictures-startup-${case}-${restart}.png"
      a1_matrix_frame_record "ui-evidence/pictures-startup-${case}-${restart}" "$pid"
      adb shell am force-stop "$pkg"
      a1_phase matrix-verify verifyPicturesStartupCase "$case"
    done
  done

  # Same process-boundary verifier for accessibility and touch.
  a1_verify_choice() {
    local choice_phase="$1" initial="$2" expected="$3" surface choice_pid
    case "$expected" in
      ORIGINAL|LARGE|MEDIUM) surface=day ;;
      *) surface=square ;;
    esac
    a1_phase matrix-seed seedPicturesStartupCase "$initial"
    if [[ "$choice_phase" == "ui-choice" ]]; then
      a1_phase ui-choice chooseStopThroughGallery "$expected" PicturesStartupChoiceJourneyTest
    else
      a1_phase "$choice_phase" chooseStopThroughGallery "$expected" PicturesStartupChoiceJourneyTest
    fi
    local choice_file="pictures-startup-choice-${expected}"
    if [[ "$choice_phase" == "touch-choice" ]]; then
      choice_file="pictures-startup-touch-${expected}"
    fi
    adb shell am force-stop "$pkg"
    adb logcat -c
    adb shell am start -W -n "$pkg/.MainActivity" >/dev/null
    choice_pid="$(adb shell pidof "$pkg" | tr -d '\r')"
    [[ "$choice_pid" =~ ^[0-9]+$ ]]
    first_draw=""
    for attempt in $(seq 1 60); do
      matrix_capture="$(timeout 30 adb logcat -d -v raw -s ATLAS_PICTURES_STARTUP:I)"
      first_draw="$(printf '%s\n' "$matrix_capture" | grep "^pid=$choice_pid " | head -1 || true)"
      [[ -z "$first_draw" ]] || break
      sleep 1
    done
    printf '%s\n' "$matrix_capture" > "ui-evidence/${choice_file}.txt"
    if [[ "$first_draw" != "pid=$choice_pid surface=$surface stop=$expected" ]]; then
      cat "ui-evidence/${choice_file}.txt"
      echo "::error::Pictures UI choice=$expected expected surface=$surface actual=$first_draw"
      exit 1
    fi
    # This screenshot follows the first decoded draw; it is not a synchronized
    # first-frame pixel capture or a latency measurement.
    if [[ "$choice_phase" == "ui-choice" ]]; then
      adb exec-out screencap -p > "ui-evidence/pictures-startup-choice-${expected}.png"
    else
      adb exec-out screencap -p > "ui-evidence/${choice_file}.png"
    fi
    a1_matrix_frame_record "ui-evidence/${choice_file}" "$choice_pid"
    adb shell am force-stop "$pkg"
    a1_phase matrix-verify verifyPicturesStartupCase "$expected"
    echo "ATLAS_PICTURES_STARTUP choice=$expected input=$choice_phase head=$head $first_draw"
  }

  # Each target is reached from a different saved stop.
  local initial
  for expected in ORIGINAL LARGE MEDIUM SMALL MONTH YEAR; do
    case "$expected" in
      ORIGINAL) initial=LARGE ;;
      LARGE|SMALL) initial=MEDIUM ;;
      MEDIUM|MONTH) initial=SMALL ;;
      YEAR) initial=MONTH ;;
    esac
    a1_verify_choice ui-choice "$initial" "$expected"
  done
  a1_verify_choice touch-choice MEDIUM LARGE
  a1_verify_choice touch-choice MEDIUM SMALL

  # Explicit S24+ display and both system themes/font scales, outside all timed
  # samples. Retain the actual launch sequence plus a post-witness screenshot;
  # adb captures are not synchronized to the exact first presented vsync.
  a1_capture_startup_variants() (
    set -euo pipefail
    local old_size old_density old_font old_night
    old_size="$(adb shell wm size | tr -d '\r' | sed -n 's/^Override size: //p')"
    old_density="$(adb shell wm density | tr -d '\r' | sed -n 's/^Override density: //p')"
    old_font="$(adb shell settings get system font_scale | tr -d '\r')"
    old_night="$(adb shell cmd uimode night | tr -d '\r' | sed -n 's/^Night mode: //p')"
    case "$old_night" in yes|no|auto|custom) ;; *) echo "::error::Unknown original night mode: $old_night"; return 1 ;; esac
    restore_startup_display() {
      local status="$?"
      trap - EXIT
      adb shell am force-stop "$pkg" || status=1
      if [[ -n "$old_size" ]]; then adb shell wm size "$old_size" || status=1
      else adb shell wm size reset || status=1; fi
      if [[ -n "$old_density" ]]; then adb shell wm density "$old_density" || status=1
      else adb shell wm density reset || status=1; fi
      if [[ "$old_font" == null ]]; then adb shell settings delete system font_scale || status=1
      else adb shell settings put system font_scale "$old_font" || status=1; fi
      adb shell cmd uimode night "$old_night" || status=1
      exit "$status"
    }
    trap restore_startup_display EXIT
    adb shell wm size 1080x2340
    adb shell wm density 450
    if [[ "${1:-variants}" == "failure" ]]; then
      adb shell cmd uimode night no
      adb shell settings put system font_scale 1.0
      adb logcat -c
      local failure_status=0 state
      a1_phase quiet-failure loadingFailureAndRetry none PicturesStartupQuietStateJourneyTest || failure_status=$?
      timeout 30 adb logcat -d -v monotonic -s ATLAS_PICTURES_FAILURE:I ATLAS_SCAN:I ATLAS_PICTURES_FRAME:I ATLAS_PICTURES_STARTUP:I > ui-evidence/pictures-startup-failure-logcat.txt 2>&1 || echo "logcat exit=$?" >> ui-evidence/pictures-startup-failure-logcat.txt
      cat ui-evidence/pictures-startup-failure-logcat.txt
      for state in loading error retry; do
        adb exec-out run-as "$pkg" cat "files/pictures-startup-quiet-$state.png" > "ui-evidence/pictures-startup-quiet-$state.png" || failure_status=1
        test -s "ui-evidence/pictures-startup-quiet-$state.png" || failure_status=1
      done
      return "$failure_status"
    fi
    if [[ "${1:-variants}" == "quiet" ]]; then
      # Actual denied/empty Pictures on the same S24+ viewport, after the
      # owned fixture is gone. Never delete unrelated provider media to fake empty.
      adb shell cmd uimode night no
      adb shell settings put system font_scale 1.0
      adb shell pm clear "$pkg" >/dev/null
      adb shell pm revoke "$pkg" android.permission.READ_MEDIA_IMAGES
      adb shell pm revoke "$pkg" android.permission.READ_MEDIA_VIDEO
      if (( api >= 34 )); then
        adb shell pm revoke "$pkg" android.permission.READ_MEDIA_VISUAL_USER_SELECTED
      fi
      adb logcat -c
      a1_phase quiet-denied permissionDenied none PicturesStartupQuietStateJourneyTest
      local state=denied
      adb exec-out run-as "$pkg" cat files/pictures-startup-quiet-$state.png > "ui-evidence/pictures-startup-quiet-$state.png"
      test -s "ui-evidence/pictures-startup-quiet-$state.png"
      adb shell pm clear "$pkg" >/dev/null
      adb shell pm grant "$pkg" android.permission.READ_MEDIA_IMAGES
      adb shell pm grant "$pkg" android.permission.READ_MEDIA_VIDEO
      adb logcat -c
      a1_phase quiet-empty emptyPictures none PicturesStartupQuietStateJourneyTest
      state=empty
      adb exec-out run-as "$pkg" cat files/pictures-startup-quiet-$state.png > "ui-evidence/pictures-startup-quiet-$state.png"
      test -s "ui-evidence/pictures-startup-quiet-$state.png"
      return 0
    fi
    local theme font night variant_pid variant_draw variant_log variant_start stem frame
    for theme in light dark; do
      night=no; [[ "$theme" == dark ]] && night=yes
      adb shell cmd uimode night "$night"
      for font in 1.0 2.0; do
        # UI-evidence names allow no dots: font 1.0 -> font100, 2.0 -> font200.
        stem="ui-evidence/pictures-startup-s24-$theme-font${font/./}0"
        adb shell settings put system font_scale "$font"
        a1_phase matrix-seed seedPicturesStartupCase legacy-missing
        { adb shell wm size; adb shell wm density; adb shell cmd uimode night;
          adb shell settings get system font_scale; } > "$stem-display.txt"
        cat "$stem-display.txt"
        adb shell am force-stop "$pkg"
        adb logcat -c
        # Start a pre-launch sample and retain device monotonic time bounds.
        # screencap is not a compositor presentation trace; gaps are possible.
        adb shell cat /proc/uptime > "$stem-frame-00-before.txt"
        adb exec-out screencap -p > "$stem-frame-00.png"
        adb shell cat /proc/uptime > "$stem-frame-00-after.txt"
        adb shell am start -W -n "$pkg/.MainActivity" > "$stem-launch.txt" 2>&1 &
        variant_start=$!
        # Sample the launch concurrently, retaining every sampled PNG in order.
        # These may miss frames; do not use these files for latency acceptance.
        local frame_status=0 start_status=0
        for frame in 01 02 03 04 05 06 07 08; do
          adb shell cat /proc/uptime > "$stem-frame-$frame-before.txt"
          adb exec-out screencap -p > "$stem-frame-$frame.png" 2>> "$stem-launch-capture.txt" || frame_status=$?
          adb shell cat /proc/uptime > "$stem-frame-$frame-after.txt"
        done
        wait "$variant_start" || start_status=$?
        echo "launch_exit=$start_status capture_exit=$frame_status" >> "$stem-launch-capture.txt"
        cat "$stem-launch.txt" "$stem-launch-capture.txt"
        [[ "$start_status" == 0 && "$frame_status" == 0 ]]
        variant_pid="$(adb shell pidof "$pkg" | tr -d '\r')"
        [[ "$variant_pid" =~ ^[0-9]+$ ]]
        variant_draw=""
        for attempt in $(seq 1 60); do
          variant_log="$(timeout 30 adb logcat -d -v raw -s ATLAS_PICTURES_STARTUP:I)"
          variant_draw="$(printf '%s\n' "$variant_log" | grep "^pid=$variant_pid " | head -1 || true)"
          [[ -z "$variant_draw" ]] || break
          sleep 1
        done
        printf '%s\n' "$variant_log" > "$stem-witness.txt"
        if [[ "$variant_draw" != "pid=$variant_pid surface=day stop=MEDIUM" ]]; then
          cat "$stem-witness.txt"
          echo "::error::Pictures S24 startup theme=$theme font=$font actual=$variant_draw"
          exit 1
        fi
        adb exec-out screencap -p > "$stem-post-witness.png"
        a1_matrix_frame_record "$stem" "$variant_pid"
        adb shell am force-stop "$pkg"
        a1_phase matrix-verify verifyPicturesStartupCase legacy-missing
        echo "ATLAS_PICTURES_STARTUP theme=$theme font=$font head=$head $variant_draw"
      done
    done
  )
  a1_capture_startup_variants
  a1_capture_startup_variants failure
  # Clean only our invented MediaStore rows before the actual empty/denied
  # captures. Set the outer trap's ownership flag only after cleanup succeeds.
  a1_cleanup
  seeded=0
  a1_capture_startup_variants quiet
)

if [[ "$run_upgrade" == "1" && "${ATLAS_SYNTHETIC_MISMATCH:-0}" != "1" ]]; then
  # The connected test task already uninstalled both APKs.
  adb install -r "$NEW"
  adb install -r "$TEST"
  run_perf_a1_cached_frame
  # #1195: SystemUI overlay must not change in the shared connected suite.
  # The isolated test verifies its original navigation mode is restored.
  gesture1195_out=/tmp/atlas-declutter-gesture1195.txt
  adb shell am instrument -w -r -e class nl.atlas.gallery.DeclutterGesture1195Test "$RUNNER" \
    > "$gesture1195_out" 2>&1 || true
  cat "$gesture1195_out"
  if ! grep -Fq 'OK (1 test)' "$gesture1195_out"; then
    echo "::error::#1195 isolated edge Back journey failed"; exit 1
  fi
fi

# #31: the two real-process People/visual/grid/Albums phases cannot run in
# one instrumentation invocation: force-stop must kill the target process
# between them. The test seeds only invented images and its own app-private
# database, while MainActivity and the Android permission publication are real.
# Run on a separate emulator from the suite to avoid polluting its MediaStore
# fixture counts; the PNGs still remain for the final evidence pull.
if [[ "$run_upgrade" == "1" ]]; then
  [[ "${GITHUB_ACTIONS:-}" == "true" &&
    "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == "1" ]] || {
    echo "::error::#31 real-process fixture requires isolated GitHub emulator"; exit 1
  }
  # The connected-test task cleans up its installed APKs before returning.
  # Reinstall both targets before the separately launched process phases.
  adb install -r "$NEW"
  adb install -r "$TEST"
  adb shell pm grant nl.atlas.gallery android.permission.READ_MEDIA_IMAGES
  adb shell pm grant nl.atlas.gallery android.permission.READ_MEDIA_VIDEO
  run_relaunch_phase() {
    local phase="$1" method="$2"
    local capture="/tmp/atlas-relaunch31-$phase.txt"
    adb shell am instrument -w -r -e atlasForceStopPhase "$phase" \
      -e class "nl.atlas.gallery.PeopleForceStopRelaunchTest#$method" "$RUNNER" \
      > "$capture" 2>&1 || true
    cat "$capture"
    if ! grep -Fq 'OK (1 test)' "$capture"; then
      echo "::error::#31 $phase real-process instrumentation failed"
      timeout 30 adb logcat -d -b crash -t 500 || true
      return 1
    fi
  }
  adb logcat -c || true
  run_relaunch_phase seed seedBeforeForceStop
  adb shell am force-stop nl.atlas.gallery
  run_relaunch_phase verify verifyAfterForceStop
  readiness="$(timeout 30 adb logcat -d -v raw -s ATLAS_READINESS1045:I | tr -d '\r' |
    grep -E '^people_ms=[0-9]+ settings_ms=[0-9]+$' | tail -1 || true)"
  [[ -n "$readiness" ]] || { echo "::error::Missing People/Settings readable-state timing"; exit 1; }
  echo "ATLAS_READINESS1045 $readiness (synthetic emulator, one readable-state observation each)"
  if atlas_crashed; then
    echo "::error::#31 visual index relaunch emitted a process crash"; exit 1
  fi
  run_relaunch_phase cleanup cleanupAfterForceStop
  # Reset only the disposable app data of this verified emulator. Public
  # synthetic screenshot PNGs stay available for the evidence pull.
  adb shell pm clear nl.atlas.gallery
  echo "PASS: #31 separate-process People, visual, Settings, Photos and Albums relaunch"

  # #1021: lifecycle pause must durably commit pending frame samples before
  # force-stop; the verify phase runs in a newly launched target process.
  run_perf_persistence_phase() {
    local phase="$1" method="$2"
    run_upgrade_method "perf-persistence-$phase" "nl.atlas.gallery.PerformanceProcessRelaunchTest#$method" "" \
      -e atlasPerfPersistencePhase "$phase" || {
      echo "::error::#1021 $phase performance process persistence failed"
      return 1
    }
  }
  grant_perf_media() {
    adb shell pm grant nl.atlas.gallery android.permission.READ_MEDIA_IMAGES || return 1
    adb shell pm grant nl.atlas.gallery android.permission.READ_MEDIA_VIDEO
  }
  grant_perf_media
  run_perf_persistence_phase seed seedBeforeForceStop
  adb shell am force-stop nl.atlas.gallery
  run_perf_persistence_phase verify verifyAfterForceStop
  adb shell pm clear nl.atlas.gallery
  echo "PASS: #1021 real pause and separate-process performance restoration"

  # #1788 ORG-LIVE: living albums (category rule, saved search with a removal
  # and a pin, folder rule) survive a real process restart. Seed writes the
  # albums over invented PNGs and sees them in MainActivity; verify runs in a
  # new target process and opens every album. Cleanup runs even when verify
  # fails, then the phase failure fails the shard.
  run_living_relaunch_phase() {
    local phase="$1" method="$2"
    local capture="/tmp/atlas-living-relaunch-$phase.txt"
    adb shell am instrument -w -r -e atlasLivingRelaunchPhase "$phase" \
      -e class "nl.atlas.gallery.featurecollections.LivingAlbumsProcessRelaunchTest#$method" "$RUNNER" \
      > "$capture" 2>&1 || true
    cat "$capture"
    if ! grep -Fq 'OK (1 test)' "$capture"; then
      echo "::error::#1788 $phase living-album process restart failed"
      timeout 30 adb logcat -d -b crash -t 500 || true
      timeout 30 adb logcat -d -v time -s ATLAS_ORGLIVE_RELAUNCH:I || true
      return 1
    fi
  }
  adb shell pm grant nl.atlas.gallery android.permission.READ_MEDIA_IMAGES
  adb shell pm grant nl.atlas.gallery android.permission.READ_MEDIA_VIDEO
  living_status=0
  run_living_relaunch_phase seed seedBeforeForceStop || living_status=1
  if [[ "$living_status" == 0 ]]; then
    adb shell am force-stop nl.atlas.gallery
    run_living_relaunch_phase verify verifyAfterForceStop || living_status=1
  fi
  run_living_relaunch_phase cleanup cleanupAfterForceStop || true
  adb shell pm clear nl.atlas.gallery
  [[ "$living_status" == 0 ]] || exit 1
  echo "PASS: #1788 living albums survive a separate-process restart"

  # #620: a true Android photo-grant loss. Revoking a runtime permission kills
  # the app process, so seed and verify are separate instrumentation runs with
  # a real `pm revoke` between them. Invented PNGs and app-private data only.
  # Re-grant and cleanup run even when verify fails, so nothing after this
  # block inherits a revoked grant; then the phase failure fails the shard.
  adb shell pm grant nl.atlas.gallery android.permission.READ_MEDIA_IMAGES
  adb shell pm grant nl.atlas.gallery android.permission.READ_MEDIA_VIDEO
  run_grant_loss_phase() {
    local phase="$1" method="$2"
    local capture="/tmp/atlas-grantloss620-$phase.txt"
    adb shell am instrument -w -r -e atlasGrantLossPhase "$phase" \
      -e class "nl.atlas.gallery.PeopleVisualResumeRetentionTest#$method" "$RUNNER" \
      > "$capture" 2>&1 || true
    cat "$capture"
    if ! grep -Fq 'OK (1 test)' "$capture"; then
      echo "::error::#620 grant-loss $phase instrumentation failed"
      timeout 30 adb logcat -d -b crash -t 500 || true
      return 1
    fi
  }
  adb logcat -c || true
  grant_loss_status=0
  run_grant_loss_phase seed grantLossSeed || grant_loss_status=1
  if [[ "$grant_loss_status" == "0" ]]; then
    # Each revoke kills the app process, as on a phone.
    adb shell pm revoke nl.atlas.gallery android.permission.READ_MEDIA_IMAGES
    adb shell pm revoke nl.atlas.gallery android.permission.READ_MEDIA_VIDEO
    run_grant_loss_phase verify grantLossVerify || grant_loss_status=1
  fi
  adb shell pm grant nl.atlas.gallery android.permission.READ_MEDIA_IMAGES
  adb shell pm grant nl.atlas.gallery android.permission.READ_MEDIA_VIDEO
  run_grant_loss_phase cleanup grantLossCleanup || grant_loss_status=1
  echo "::group::ATLAS_RESUME620 grant-loss phases"
  timeout 30 adb logcat -d -s ATLAS_RESUME620:I || echo "ATLAS_RESUME620 logcat unavailable (device gone or timed out)"
  echo "::endgroup::"
  adb shell pm clear nl.atlas.gallery
  if [[ "$grant_loss_status" != "0" ]]; then
    echo "::error::#620 true grant-loss phases failed"; exit 1
  fi
  echo "PASS: #620 a real photo-grant revoke hides prior People, visual and gallery data"

  # PRIV-3 (#1238): saved-task process death for the private-work sweep (AI Edit and Swap person).
  # shellcheck source=scripts/ci/private_work_lifecycle.sh
  source "$(dirname "${BASH_SOURCE[0]}")/ci/private_work_lifecycle.sh"
  private_work_status=0
  private_work_lifecycle || private_work_status=$?
  if [[ "$connected_status" != "0" || "$private_work_status" != "0" ]]; then
    echo "::error::Emulator acceptance failed (connectedDebugAndroidTest=$connected_status, PRIV-3=$private_work_status)"
    if [[ "$connected_status" != "0" ]]; then exit "$connected_status"; fi
    exit "$private_work_status"
  fi

  # ORG-FIX-a2 (#2619), isolated upgrade emulator only.
  # shellcheck source=scripts/ci/collections_access_lifecycle.sh
  source "$(dirname "${BASH_SOURCE[0]}")/ci/collections_access_lifecycle.sh"
  collections_access_lifecycle || exit "$?"

  # #43: real process death mid-scan. The seed opts in through the app's own
  # host while unplugged (chain enqueued, nothing scanned). Charging lets
  # WorkManager start the app process for the worker; it is killed with
  # SIGKILL (like LMK/OOM; not force-stop, which cancels jobs) mid-run, and
  # WorkManager must start it again and carry on, with no Activity at all.
  adb shell pm grant nl.atlas.gallery android.permission.READ_MEDIA_IMAGES
  adb shell pm grant nl.atlas.gallery android.permission.READ_MEDIA_VIDEO
  run_kill_phase() {
    local phase="$1" method="$2"
    local capture="/tmp/atlas-kill43-$phase.txt"
    adb shell am instrument -w -r -e atlasKillPhase "$phase" \
      -e class "nl.atlas.gallery.PeopleScanProcessKillTest#$method" "$RUNNER" \
      > "$capture" 2>&1 || true
    cat "$capture"
    if ! grep -Fq 'OK (1 test)' "$capture"; then
      echo "::error::#43 $phase real-process instrumentation failed"
      timeout 30 adb logcat -d -b crash -t 500 || true
      return 1
    fi
  }
  app_pid() { adb shell pidof nl.atlas.gallery 2>/dev/null | tr -d '\r' || true; }
  face_log() { timeout 30 adb logcat -d -v brief -s ATLAS_FACE:I || true; }
  restore_pids() {
    face_log | grep 'background_restore armed=true' |
      sed -E 's/^[^(]*\( *([0-9]+)\).*/\1/' | sort -u
  }
  force_jobs() {
    # Android 35 reports WorkManager jobs as:
    # JOB androidx.work.systemjobscheduler:u0a150/4: ... @androidx.work.systemjobscheduler@nl.atlas.gallery/...
    # Jobs registered in that namespace cannot be run via the default (null)
    # namespace: cmd jobscheduler run -f nl.atlas.gallery 4 is a no-op.
    local job namespace id result
    while IFS= read -r job; do
      namespace="${job#JOB }"
      namespace="${namespace%%:*}"
      id="${job#*/}"
      id="${id%%:*}"
      if [[ "$namespace" == androidx.work.systemjobscheduler ]]; then
        result="$(adb shell cmd jobscheduler run -f --namespace "$namespace" nl.atlas.gallery "$id" 2>&1)" || {
          echo "::warning::#43 could not run WorkManager job $namespace/$id: $result" >&2
          continue
        }
      else
        result="$(adb shell cmd jobscheduler run -f nl.atlas.gallery "$id" 2>&1)" || {
          echo "::warning::#43 could not run WorkManager job $id: $result" >&2
          continue
        }
      fi
    done < <(adb shell dumpsys jobscheduler | tr -d '\r' |
      grep -E '^ *JOB (androidx[.]work[.]systemjobscheduler:|#)[^[:space:]]*/[0-9]+: [0-9a-f]+ @?[^[:space:]]*nl[.]atlas[.]gallery/' |
      sed -E 's/^ *//')
  }
  kill_app() {
    local pid; pid="$(app_pid)"
    [[ -z "$pid" ]] && return 0
    adb shell run-as nl.atlas.gallery kill -9 "$pid" || true
    for _ in $(seq 1 20); do [[ -z "$(app_pid)" ]] && return 0; sleep 0.5; done
    echo "::error::#43 could not kill pid $pid"; return 1
  }
  wait_restore_in_new_pid() {
    local known="$1"
    for _ in $(seq 1 24); do
      force_jobs
      for _ in $(seq 1 5); do
        local p; for p in $(restore_pids); do
          if ! grep -qx "$p" <<<"$known"; then echo "$p"; return 0; fi
        done
        sleep 1
      done
    done
    return 1
  }
  # #343: WorkManager logs which worker each JobScheduler job is for. The
  # scan worker, not the 6 h re-arm (PeopleScanRearmWorker), is what #43 needs.
  # Capture first: grep -q exiting early would SIGPIPE adb, and pipefail
  # would then report a found line as missing.
  scan_scheduled() {
    local out
    out="$(timeout 30 adb logcat -d -v brief -s WM-SystemJobScheduler:D || true)"
    grep -q 'featureface[.]work[.]PeopleScanWorker)' <<<"$out"
  }
  # #343 follow-up: the WorkManager job id of the scheduled scan worker.
  scan_job_id() {
    local out
    out="$(timeout 30 adb logcat -d -v brief -s WM-SystemJobScheduler:D || true)"
    sed -nE 's/.*featureface[.]work[.]PeopleScanWorker\), Job ID ([0-9]+).*/\1/p' <<<"$out" | tail -1
  }
  scan_job_pending() {
    local id="$1" out
    [[ -n "$id" ]] || return 1
    out="$(adb shell dumpsys jobscheduler | tr -d '\r' || true)"
    grep -qE "^ *JOB androidx[.]work[.]systemjobscheduler:u0a[0-9]+/$id: .*nl[.]atlas[.]gallery/" <<<"$out"
  }
  # #372: JobScheduler keeps listing a job after WorkManager's GreedyScheduler
  # ran the same work in-process, so a pending entry does not prove the scan is
  # unfinished. WorkManager's own result line for that work ID does. Match the
  # ID, not the class: a first PeopleScanWorker run can finish (photos=0) and
  # chain a new one, which is the job #43 kills. Read it while frozen, when no
  # new line can appear. Capture first (SIGPIPE).
  scan_work_id() {
    local out
    out="$(timeout 30 adb logcat -d -v brief -s WM-SystemJobScheduler:D || true)"
    sed -nE 's/.*Scheduling work ID ([0-9a-f-]+) \(nl[.]atlas[.]gallery[.]featureface[.]work[.]PeopleScanWorker\), Job ID ([0-9]+).*/\1 \2/p' <<<"$out" | tail -1
  }
  scan_work_finished() {
    local id="$1" out
    [[ -n "$id" ]] || return 1
    out="$(timeout 30 adb logcat -d -v brief -s WM-WorkerWrapper:I || true)"
    grep -qE "Worker result [A-Z]+ for Work \[ id=$id," <<<"$out"
  }
  # What the first process did before the kill. The log is cleared after
  # the kill, so a later failure prints this capture as well.
  prekill_log=/tmp/atlas-kill43-prekill.txt
  : > "$prekill_log"
  kill43_diagnostics() {
    if [[ -s "$prekill_log" ]]; then
      echo "--- #43 before the kill (ATLAS_FACE and WorkManager) ---"
      cat "$prekill_log"
      echo "--- #43 after the kill ---"
    fi
    face_log | tail -50
    adb shell dumpsys battery | head -12 || true
    adb shell dumpsys jobscheduler | tr -d '\r' | grep -A6 'nl[.]atlas[.]gallery/' | head -60 || true
    # #343: leave out force_jobs' own retry churn, which otherwise fills the
    # tail and hides how the launch enqueued (or rescheduled) its work.
    timeout 30 adb logcat -d -v brief | grep -iE 'ATLAS_FACE|WM-' |
      grep -vE 'before schedule|is ENQUEUED; not doing|executed on JobScheduler|executed; reschedule|onStartJob|processing WorkGenerationalId|Cancelling work ID' |
      tail -80 || true
  }
  adb shell dumpsys battery unplug
  # #372 root cause (run 44291919363 prekill dump: "status: 2" while unplugged):
  # `unplug` clears ac/usb but leaves the emulator's status at CHARGING, and
  # WorkManager's in-process BatteryChargingTracker reads that status. So the
  # charging-constrained scan ran in-process (GreedyScheduler) while
  # "unplugged", finished and chained, racing the kill. Report DISCHARGING so
  # the scan stays a pending JobScheduler job until the replug below.
  adb shell dumpsys battery set status 3
  adb logcat -c || true
  run_kill_phase seed seedBeforeKill
  adb logcat -c || true
  # A finished instrumentation force-stops its target package, which cancels
  # its jobs (and --no-restart cannot start one). So the user's next open
  # arms the scan, as on a phone: launch ATLAS once (still unplugged), wait
  # for its gallery publication to enqueue the chain, go Home, and SIGKILL
  # that process. From here on no Activity may start.
  adb shell am start -W -n nl.atlas.gallery/.MainActivity >/dev/null
  for _ in $(seq 1 60); do
    face_log | grep -q 'publication_done' && break
    sleep 1
  done
  face_log | grep 'publication_done' || {
    kill43_diagnostics; echo "::error::#43 the app never published its catalogue"; exit 1; }
  # #343: publication_done is logged just before the host arms the scan, and
  # WorkManager enqueues on its own background executor, which a loaded
  # emulator can hold for seconds. A fixed 2 s wait sometimes killed the app
  # before the scan job existed (only the 6 h re-arm was left), so wait for
  # the scan worker's job itself. Never kill without it: that fails here.
  for _ in $(seq 1 60); do
    scan_scheduled && break
    sleep 0.5
  done
  scan_scheduled || {
    kill43_diagnostics; echo "::error::#43 the app published but never scheduled the scan worker"; exit 1; }
  sleep 1 # let WorkManager finish persisting the enqueue
  adb shell input keyevent KEYCODE_HOME
  # Fail here, not after the kill, if the scan job is already gone (ran,
  # was cancelled or replaced) while the app was still alive and unplugged.
  scan_job="$(scan_job_id)"
  timeout 30 adb logcat -d -v brief | grep -iE 'ATLAS_FACE|WM-' |
    grep -vE 'before schedule|is ENQUEUED; not doing|executed on JobScheduler|executed; reschedule|onStartJob|processing WorkGenerationalId' |
    tail -80 > "$prekill_log" || true
  scan_job_pending "$scan_job" || {
    kill43_diagnostics
    echo "::error::#43 the scan worker's job ${scan_job:-?} was no longer pending before the kill"; exit 1; }
  # #372: JobScheduler may still show a pending job after GreedyScheduler
  # has already completed it. Freeze the process before the final pending
  # check so the worker cannot finish between that check and SIGKILL.
  prekill_pid="$(app_pid)"
  [[ -n "$prekill_pid" ]] || {
    kill43_diagnostics; echo "::error::#43 no live app process to freeze"; exit 1; }
  adb shell run-as nl.atlas.gallery kill -STOP "$prekill_pid" || {
    kill43_diagnostics; echo "::error::#43 could not freeze pid $prekill_pid"; exit 1; }
  [[ "$(app_pid)" == "$prekill_pid" ]] || {
    kill43_diagnostics; echo "::error::#43 app process changed during freeze"; exit 1; }
  # #372 (runs 44280551540, 44284361706): while the gallery is still pending
  # each PeopleScanWorker run ends at once (photos=0) and chains the next one
  # under a new work ID and Job ID, so the job seen above can finish before
  # the freeze. Re-read the newest scan job now that nothing can change: that
  # is the work #43 kills. It must still be pending in JobScheduler, and
  # WorkManager must not have logged a result for its work ID.
  scan_job="$(scan_job_id)"
  scan_work="$(scan_work_id)"
  [[ "${scan_work##* }" == "$scan_job" ]] || {
    adb shell run-as nl.atlas.gallery kill -CONT "$prekill_pid" || true
    kill43_diagnostics; echo "::error::#43 no WorkManager work ID for frozen scan job ${scan_job:-?}"; exit 1; }
  scan_work="${scan_work%% *}"
  # An already finished scan is a precondition miss, not a restore failure.
  # Both signals are read frozen; only this branch resumes the process.
  if ! scan_job_pending "$scan_job" || scan_work_finished "$scan_work"; then
    adb shell run-as nl.atlas.gallery kill -CONT "$prekill_pid" || true
    kill43_diagnostics
    echo "::error::#43 scan work $scan_work (job $scan_job) finished before the process was frozen; re-seed required"
    exit 1
  fi
  echo "#43: scan worker job $scan_job frozen in pid $prekill_pid; SIGKILL unplugged app"
  adb shell run-as nl.atlas.gallery kill -9 "$prekill_pid"
  for _ in $(seq 1 20); do
    [[ -z "$(app_pid)" ]] && break
    sleep 0.5
  done
  [[ -z "$(app_pid)" ]] || {
    kill43_diagnostics; echo "::error::#43 frozen app process survived SIGKILL"; exit 1; }
  adb logcat -c || true
  adb shell dumpsys battery set ac 1
  adb shell dumpsys battery set status 2
  first="$(wait_restore_in_new_pid "")" || {
    kill43_diagnostics; echo "::error::#43 WorkManager never restored the scan"; exit 1; }
  # Mid-run: the worker has finished at least one batch, not its run.
  for _ in $(seq 1 120); do
    face_log | grep -qE "\( *$first\).*scan_batch photos=[1-9]" && break
    sleep 0.5
  done
  face_log | grep -E "\( *$first\).*scan_batch photos=[1-9]" ||
    { echo "::error::#43 the first worker process scanned nothing"; exit 1; }
  if face_log | grep -E "\( *$first\).*scan_rate"; then
    echo "::error::#43 the first worker run ended before the kill; not mid-scan"; exit 1
  fi
  [[ "$(app_pid)" == "$first" ]] || { echo "::error::#43 worker pid $first gone before kill"; exit 1; }
  echo "#43: SIGKILL worker process $first mid-run"
  kill_app
  second="$(wait_restore_in_new_pid "$first")" || {
    kill43_diagnostics; echo "::error::#43 no restore after the kill"; exit 1; }
  echo "#43: WorkManager restarted the scan in process $second"
  for _ in $(seq 1 120); do
    face_log | grep -qE "\( *$second\).*scan_batch photos=[1-9]" && break
    sleep 1
  done
  face_log | grep -E "\( *$second\).*scan_batch photos=[1-9]" || {
    echo "::error::#43 the restarted worker scanned nothing"; exit 1; }
  adb shell dumpsys battery unplug
  kill_app
  if timeout 30 adb logcat -d | grep -E 'START u0 .*cmp=nl[.]atlas[.]gallery/'; then
    echo "::error::#43 an Activity was started; the resume must not need one"; exit 1
  fi
  if atlas_crashed; then
    echo "::error::#43 the worker process crashed"; exit 1
  fi
  run_kill_phase verify verifyAfterKill
  adb shell dumpsys battery reset
  run_kill_phase cleanup cleanupAfterKill
  adb shell pm clear nl.atlas.gallery
  echo "PASS: #43 a face scan killed mid-run (SIGKILL) resumed in a new worker process without the Activity"
fi

# The candidate UI tests above assert three-column geometry and exercise
# Albums menus. Run only the paired theme capture here with the same synthetic
# fixture as the baseline. The dedicated proof lane owns both captures;
# legacy all mode retains its original shard assignment.
if [[ "${ATLAS_SYNTHETIC_MISMATCH:-0}" != "1" &&
  "$run_paired" == "1" ]]; then
  adb install -r "$NEW"
  adb install -r "$TEST"
  capture_albums_grid "after" "light"
  capture_albums_grid "after" "dark"
  for mode in light dark; do
    for scale in 100 200; do capture_brand_l2 after "$mode" "$scale"; done
  done
fi

evidence_pulled=1
# UI evidence (#588, #586): discovery and checks live in scripts/ci_ui_evidence.sh;
# the expected names are declared per feature in scripts/ui-evidence.d/.
# A shard pulls only its own screenshots; the aggregate emulator-ui job
# checks that the shards together saved the whole set.
if [[ "$PHASES" != "all" || "$SHARD_COUNT" -gt 1 ]]; then
  bash scripts/ci_ui_evidence.sh pull-some
else
  bash scripts/ci_ui_evidence.sh pull
  bash scripts/ci_ui_evidence.sh verify
fi
