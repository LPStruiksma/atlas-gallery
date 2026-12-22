#!/usr/bin/env bash
# PRIV-4 #1239: does an Android-to-Android transfer carry ATLAS's app data?
#
# Called once per workflow run from the upgrade phase of
# scripts/ci_android_upgrade_emulator.sh, on the one disposable hosted
# emulator, BEFORE the People upgrade proof installs anything. It leaves the
# emulator as it found it: ATLAS uninstalled, transport data for ATLAS wiped,
# and the backup transport and settings put back.
#
# Method (https://developer.android.com/identity/data/testingbackup#test-d2d-transfer):
# for the baseline APK and the candidate APK, each from a fresh install,
# seed invented non-empty sentinels in all nine backup domains, run the
# documented D2D simulation (D2D test mode + D2dTransport, backupnow,
# uninstall, reinstall) and read every sentinel back.
#
# Outcomes are kept apart and never merged into one label:
#   transport-unavailable  the image has no D2dTransport (no Play services).
#                          No proof either way; the full record is kept.
#   baseline-not-reproduced  the transport ran but the baseline moved nothing.
#   candidate-excluded     the baseline moved sentinels, the candidate moved none.
#   candidate-transferred  the candidate moved sentinels: this FAILS the run,
#                          the only positive evidence of the harm PRIV-4 names.
# A backupnow "Success" with no sentinel read back is not proof of anything.
#
# A second, clearly separate pass uses AOSP's LocalTransport with its
# device-transfer test flag. It is NOT the documented D2D procedure and never
# counts as D2D proof; it is recorded because the default emulator image has
# no Play services. A candidate sentinel moved by it also fails the run.
#
# Synthetic only: no accounts, no network uploads, no real device or records.
set -uo pipefail

BASE_APK="${1:?baseline APK}"
CAND_APK="${2:?candidate APK}"
PKG=nl.atlas.gallery
D2D=com.google.android.gms/.backup.migrate.service.D2dTransport
GMS_CLOUD=com.google.android.gms/.backup.BackupTransportService
LOCAL=com.android.localtransport/.LocalTransport
# The app's external folder on the disposable emulator; synthetic sentinels only.
EXT_APP="/sdcard/Android/data/$PKG"  # guard: allow-public
mkdir -p ui-evidence
LOG=ui-evidence/d2d-1239-probe.txt
SUMMARY=ui-evidence/d2d-1239-summary.txt
: > "$LOG"; : > "$SUMMARY"

# Progress goes to the log and stderr; stdout carries only function results.
log() { echo "$*" >> "$LOG"; echo "$*" >&2; }
# Run an adb command, keep its full output, stderr and exit status in the log.
run() {
  local out status
  out="$(timeout 180 "$@" 2>&1)"; status=$?
  { echo "\$ $*"; echo "$out"; echo "[exit $status]"; } >> "$LOG"
  printf '%s' "$out"
  return $status
}
sh_() { run adb shell "$@"; }

echo "::group::PRIV-4 #1239 D2D transfer probe (synthetic, disposable emulator)"

# Guards: exactly one disposable emulator, nothing of ATLAS installed yet.
if [[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" != "1" ]]; then
  log "SKIP: not an emulator (ro.kernel.qemu != 1); probe never runs on a device"; echo "::endgroup::"; exit 0
fi
if [[ "$(adb devices | awk '$2 == "device" {n++} END {print n+0}')" != "1" ]]; then
  log "SKIP: expected exactly one emulator"; echo "::endgroup::"; exit 0
fi
if [[ -n "$(adb shell pm path "$PKG" 2>/dev/null | tr -d '\r')" ]]; then
  log "SKIP: $PKG already installed; the probe only runs from a fresh emulator"; echo "::endgroup::"; exit 0
fi

# Record the device and the backup state before touching it.
log "== device"
for p in ro.build.version.sdk ro.build.version.release ro.build.fingerprint ro.product.model ro.product.cpu.abi; do
  log "$p=$(adb shell getprop "$p" | tr -d '\r')"
done
sh_ pm list packages com.google.android.gms >/dev/null
orig_enabled="$(sh_ bmgr enabled | tr -d '\r')"
orig_transports="$(sh_ bmgr list transports | tr -d '\r')"
orig_transport="$(printf '%s\n' "$orig_transports" | awk '$1 == "*" {print $2; exit}')"
get_setting() { sh_ settings get secure "$1" | tr -d '\r'; }
orig_d2d_mode="$(get_setting backup_enable_d2d_test_mode)"
orig_local_params="$(get_setting backup_local_transport_parameters)"
orig_auto_restore="$(get_setting backup_auto_restore)"
log "bmgr enabled: $orig_enabled"
log "transports before:"; log "$orig_transports"
log "selected transport before: ${orig_transport:-<none>}"
log "backup_enable_d2d_test_mode=$orig_d2d_mode backup_local_transport_parameters=$orig_local_params backup_auto_restore=$orig_auto_restore"

put_setting() {  # name value-or-null
  if [[ "$2" == "null" || -z "$2" ]]; then sh_ settings delete secure "$1" >/dev/null
  else sh_ settings put secure "$1" "$2" >/dev/null; fi
}
restore_settings() {
  log "== restore prior backup state"
  adb uninstall "$PKG" >> "$LOG" 2>&1 || true
  adb shell rm -rf "$EXT_APP" >> "$LOG" 2>&1 || true
  for t in "$LOCAL" "$D2D"; do
    if printf '%s\n' "$orig_transports" | grep -Fq "$t"; then sh_ bmgr wipe "$t" "$PKG" >/dev/null; fi
  done
  put_setting backup_enable_d2d_test_mode "$orig_d2d_mode"
  put_setting backup_local_transport_parameters "$orig_local_params"
  put_setting backup_auto_restore "$orig_auto_restore"
  [[ -n "$orig_transport" ]] && sh_ bmgr transport "$orig_transport" >/dev/null
  if printf '%s' "$orig_enabled" | grep -qi disabled; then sh_ bmgr enable false >/dev/null; fi
  log "transports after:"; log "$(sh_ bmgr list transports | tr -d '\r')"
  log "bmgr enabled after: $(sh_ bmgr enabled | tr -d '\r')"
}
trap restore_settings EXIT

DATA=/data/user/0/$PKG
DE=/data/user_de/0/$PKG
EXT="$EXT_APP/files"
DOMAINS=(root file database sharedpref external device_root device_file device_database device_sharedpref)
path_of() {
  case "$1" in
    root) echo "$DATA/atlas-d2d-1239-root.txt" ;;
    file) echo "$DATA/files/atlas-d2d-1239-file.txt" ;;
    database) echo "$DATA/databases/atlas-d2d-1239-database.txt" ;;
    sharedpref) echo "$DATA/shared_prefs/atlas_d2d_1239.xml" ;;
    external) echo "$EXT/atlas-d2d-1239-external.txt" ;;
    device_root) echo "$DE/atlas-d2d-1239-device-root.txt" ;;
    device_file) echo "$DE/files/atlas-d2d-1239-device-file.txt" ;;
    device_database) echo "$DE/databases/atlas-d2d-1239-device-database.txt" ;;
    device_sharedpref) echo "$DE/shared_prefs/atlas_d2d_1239_device.xml" ;;
  esac
}
# Invented values only. A shared_prefs file must parse as prefs XML.
content_of() {  # domain label nonce
  local v="ATLAS-D2D-1239-$1-$2-$3"
  case "$1" in
    sharedpref|device_sharedpref) printf '<?xml version="1.0" encoding="utf-8"?><map><string name="sentinel">%s</string></map>' "$v" ;;
    *) printf '%s' "$v" ;;
  esac
}
# Read one sentinel back. Prints present, missing or unreadable; the read's
# full output, stderr and exit status always go to the log, so an adb, run-as
# or permission failure is never reported as an absent sentinel.
read_back() {  # domain expected-marker
  local p out status; p="$(path_of "$1")"
  if [[ "$1" == external ]]; then out="$(timeout 60 adb shell cat "$p" 2>&1)"; status=$?
  else out="$(timeout 60 adb shell run-as "$PKG" cat "$p" 2>&1)"; status=$?; fi
  out="$(printf '%s' "$out" | tr -d '\r')"
  { echo "\$ read $1 $p"; echo "$out"; echo "[exit $status]"; } >> "$LOG"
  if [[ $status == 0 ]] && printf '%s' "$out" | grep -Fq "$2"; then echo present
  elif printf '%s' "$out" | grep -q 'No such file or directory'; then echo missing
  else echo unreadable; fi
}
seed() {  # label nonce -> number of sentinels verified present
  local label="$1" nonce="$2" d p c n=0
  for d in "${DOMAINS[@]}"; do
    p="$(path_of "$d")"; c="$(content_of "$d" "$label" "$nonce")"
    # The value travels on stdin, so no quoting of its content is needed.
    if [[ "$d" == external ]]; then
      printf '%s' "$c" | timeout 60 adb shell "mkdir -p $(dirname "$p") && cat > $p" >> "$LOG" 2>&1
    else
      printf '%s' "$c" | timeout 60 adb shell "run-as $PKG sh -c 'mkdir -p $(dirname "$p") && cat > $p'" >> "$LOG" 2>&1
    fi
    echo "[seed $d exit $?]" >> "$LOG"
    if [[ "$(read_back "$d" "ATLAS-D2D-1239-$d-$label-$nonce")" == present ]]; then n=$((n + 1)); log "seeded $d"
    else log "SEED MISSING $d ($p)"; fi
  done
  echo "$n"
}
count_restored() {  # label nonce -> "<restored> <unreadable>"
  local label="$1" nonce="$2" d n=0 u=0 state
  for d in "${DOMAINS[@]}"; do
    state="$(read_back "$d" "ATLAS-D2D-1239-$d-$label-$nonce")"
    case "$state" in
      present) n=$((n + 1)); log "RESTORED $d" ;;
      missing) log "absent $d" ;;
      *) u=$((u + 1)); log "UNREADABLE $d (full read record in $LOG)" ;;
    esac
  done
  echo "$n $u"
}
fresh_install() {  # apk
  adb uninstall "$PKG" >> "$LOG" 2>&1 || true
  adb shell rm -rf "$EXT_APP" >> "$LOG" 2>&1 || true
  run adb install -r -t "$1" >/dev/null
}
# A never-started package is "stopped" and ineligible for backup: start it
# once, then leave it in the background without force-stop.
start_once() {
  sh_ monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null
  sleep 8
  sh_ input keyevent KEYCODE_HOME >/dev/null
  sleep 2
}

# One transfer: fresh install, start, seed, backup, uninstall, reinstall,
# read back. Prints "<seeded> <backup-result> <restored>".
transfer_case() {  # mode label apk transport
  local mode="$1" label="$2" apk="$3" transport="$4" nonce seeded result restored token
  nonce="$(od -An -N4 -tx4 /dev/urandom | tr -d ' ')"
  log "== $mode / $label (nonce $nonce)"
  fresh_install "$apk"
  start_once
  seeded="$(seed "$label" "$nonce")"
  log "seeded $seeded of ${#DOMAINS[@]}"
  local bout; bout="$(sh_ bmgr backupnow "$PKG" | tr -d '\r')"
  log "$bout"
  result="$(printf '%s\n' "$bout" | sed -n "s/.*Package $PKG with result: \([^,]*\).*/\1/p" | head -1 | sed 's/ *$//' | tr ' ' '_')"
  [[ -n "$result" ]] || result="no-result-line"
  log "backupnow result: $result"
  sh_ pm uninstall --user 0 "$PKG" >/dev/null
  adb shell rm -rf "$EXT_APP" >> "$LOG" 2>&1 || true
  # The documented D2D script switches back to the GMS cloud transport before
  # reinstalling; the local pass restores from the transport it backed up to.
  [[ "$mode" == d2d ]] && sh_ bmgr transport "$GMS_CLOUD" >/dev/null
  adb logcat -c || true
  run adb install -r -t "$apk" >/dev/null
  sleep 10
  read -r restored unreadable <<< "$(count_restored "$label" "$nonce")"
  if [[ "$restored" == 0 && "$result" == Success ]]; then
    # An install-time restore may not run; try one explicit restore.
    sh_ bmgr list sets >/dev/null
    token="$(adb shell bmgr list sets 2>/dev/null | tr -d '\r' | awk '/^ *[0-9a-f]+ *: /{print $1; exit}')"
    [[ "$mode" == d2d ]] && sh_ bmgr transport "$D2D" >/dev/null
    if [[ -n "$token" ]]; then sh_ bmgr restore "$token" "$PKG" >/dev/null; sleep 5
      read -r restored unreadable <<< "$(count_restored "$label" "$nonce")"; fi
  fi
  timeout 30 adb logcat -d -t 400 2>/dev/null |
    grep -E 'BackupManagerService|PerformUnifiedRestoreTask|FullRestoreEngine|BackupEligibility|BackupXmlParserLogging|D2d|LocalTransport|FullBackup' |
    tail -120 >> "$LOG" || true
  log "restored $restored of ${#DOMAINS[@]}, unreadable $unreadable"
  [[ "$mode" == d2d ]] && sh_ bmgr init "$D2D" >/dev/null
  [[ "$mode" == local ]] && sh_ bmgr wipe "$LOCAL" "$PKG" >/dev/null
  adb uninstall "$PKG" >> "$LOG" 2>&1 || true
  echo "$seeded $result $restored $unreadable"
}

classify() {  # mode "baseline-triple" "candidate-triple"
  local mode="$1" bs br brs bu cs cr crs cu
  read -r bs br brs bu <<< "$2"; read -r cs cr crs cu <<< "$3"
  local line="$mode: baseline seeded=$bs backup=$br restored=$brs unreadable=$bu; candidate seeded=$cs backup=$cr restored=$crs unreadable=$cu"
  local verdict
  # A restored candidate sentinel is a leak however incomplete the rest was.
  if (( crs > 0 )); then verdict="candidate-transferred"
  elif [[ "$cs" != "${#DOMAINS[@]}" ]]; then verdict="seed-incomplete (no proof; candidate seeded $cs of ${#DOMAINS[@]})"
  elif (( cu > 0 )); then verdict="candidate-unreadable (no proof; $cu candidate domains could not be read back, see $LOG)"
  elif (( brs > 0 )); then verdict="candidate-excluded (baseline reproduced: $brs domains moved)"
  else verdict="baseline-not-reproduced (transport moved no baseline sentinel; no proof either way)"; fi
  echo "$line => $verdict" | tee -a "$SUMMARY" >> "$LOG"
  echo "$verdict"
}

sh_ setprop log.tag.BackupXmlParserLogging VERBOSE >/dev/null
sh_ bmgr enable true >/dev/null
put_setting backup_auto_restore 1
failed=0

# Pass 1: the documented D2D procedure.
if printf '%s\n' "$orig_transports" | grep -Fq "$D2D"; then
  put_setting backup_enable_d2d_test_mode 1
  sel="$(sh_ bmgr transport "$D2D" | tr -d '\r')"; log "$sel"
  sh_ bmgr init "$D2D" >/dev/null
  if sh_ bmgr list transports | tr -d '\r' | grep -q -F "  * $D2D"; then
    b="$(transfer_case d2d baseline "$BASE_APK" "$D2D")"
    sh_ bmgr transport "$D2D" >/dev/null; sh_ bmgr init "$D2D" >/dev/null
    c="$(transfer_case d2d candidate "$CAND_APK" "$D2D")"
    v="$(classify "d2d (documented D2dTransport)" "$b" "$c")"
    [[ "$v" == candidate-transferred ]] && failed=1
  else
    echo "d2d: transport-unavailable (D2dTransport listed but not selected after init; full record in $LOG)" | tee -a "$SUMMARY" >> "$LOG"
  fi
  put_setting backup_enable_d2d_test_mode 0
else
  echo "d2d: transport-unavailable (no $D2D on this image: no Play services; no D2D proof either way)" | tee -a "$SUMMARY" >> "$LOG"
fi

# Pass 2: supplementary AOSP LocalTransport with its device-transfer flag.
if printf '%s\n' "$orig_transports" | grep -Fq "$LOCAL"; then
  put_setting backup_local_transport_parameters "is_encrypted=true,is_device_transfer=true"
  sh_ bmgr transport "$LOCAL" >/dev/null
  if sh_ bmgr list transports | tr -d '\r' | grep -q -F "  * $LOCAL"; then
    b="$(transfer_case local baseline "$BASE_APK" "$LOCAL")"
    c="$(transfer_case local candidate "$CAND_APK" "$LOCAL")"
    v="$(classify "local-device-transfer-flag (supplementary, not D2D proof)" "$b" "$c")"
    [[ "$v" == candidate-transferred ]] && failed=1
  else
    echo "local-device-transfer-flag: transport-unavailable (LocalTransport not selectable)" | tee -a "$SUMMARY" >> "$LOG"
  fi
else
  echo "local-device-transfer-flag: transport-unavailable (no $LOCAL on this image)" | tee -a "$SUMMARY" >> "$LOG"
fi

log "== summary (API $(adb shell getprop ro.build.version.sdk | tr -d '\r'))"
cat "$SUMMARY"
echo "::endgroup::"
if [[ "$failed" == 1 ]]; then
  echo "::error::PRIV-4 #1239: the candidate APK's synthetic sentinels moved in a transfer; see $SUMMARY and $LOG"
  exit 1
fi
echo "PRIV-4 #1239 probe finished; see $SUMMARY (no OEM claim from an emulator)"
exit 0
