#!/usr/bin/env bash
# PRIV-3 (#1238, Strategy amendments 1 & 2): saved-task process death and true pm revoke avatar
# purge for the private-work sweep.
# Sourced by scripts/ci_android_upgrade_emulator.sh on the isolated shard-0 emulator, after the
# #620 grant-loss block. It drives the REAL routes through UIAutomator (the debug build exposes
# every Activity-window testTag as a resource id; DropdownMenu popups live in a separate popup
# window and expose their exact visible text), backgrounds the task, SIGKILLs the app process with
# `run-as kill -9` (the #43 method; not force-stop, which clears saved state), resumes the SAME
# task through the launcher intent and then checks the private cache. Also runs separate-process
# `pm revoke` phases for PeopleAvatarPurgeJourneyTest. Needs: $NEW, $TEST, $RUNNER and adb.
# Every failure prints its raw evidence (uiautomator dump, dumpsys excerpt, listings) before returning 1.

pw_pkg=nl.atlas.gallery
pw_old_ts="202001010000"

pw_ra() { adb shell run-as "$pw_pkg" "$@" | tr -d '\r'; }
pw_ra_sh() {
  local script="$1"
  local escaped="${script//\'/\'\\\'\'}"
  adb shell "run-as $pw_pkg sh -c '$escaped'"
}
pw_pid() { adb shell pidof "$pw_pkg" 2>/dev/null | tr -d '\r' || true; }
pw_dump() {
  adb shell rm -f /data/local/tmp/pw-ui.xml >/dev/null 2>&1 || true
  local out
  out="$(timeout 15 adb shell uiautomator dump /data/local/tmp/pw-ui.xml 2>&1 || true)"
  if ! adb shell test -s /data/local/tmp/pw-ui.xml >/dev/null 2>&1; then
    echo "uiautomator dump produced no XML: $out" >&2
    return 1
  fi
  adb exec-out cat /data/local/tmp/pw-ui.xml 2>/dev/null
}

# Prints "x y" for the centre of the first node whose resource-id matches regex $1,
# or (when $2 is non-empty) whose exact text matches $2 (for separate-window Compose popups).
pw_find() {
  local xml
  xml="$(pw_dump 2>/dev/null)" || return 0
  printf '%s' "$xml" | python3 -I -c '
import re, sys
rid_rx = re.compile(sys.argv[1]) if sys.argv[1] else None
want_text = sys.argv[2] if len(sys.argv) > 2 and sys.argv[2] else None
xml = sys.stdin.read()
for m in re.finditer(r"<node [^>]*>", xml):
    n = m.group(0)
    b = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", n)
    if not b:
        continue
    r = re.search(r"resource-id=\"([^\"]*)\"", n)
    t = re.search(r"text=\"([^\"]*)\"", n)
    matched = (rid_rx is not None and r and rid_rx.fullmatch(r.group(1))) or (
        want_text is not None and t and t.group(1) == want_text
    )
    if matched:
        x1, y1, x2, y2 = map(int, b.groups())
        print((x1 + x2) // 2, (y1 + y2) // 2)
        break
' "$1" "${2:-}"
}

pw_save_diag() { # tag, reason
  local tag="$1" reason="$2"
  mkdir -p ui-evidence
  local diag="ui-evidence/diag-priv3-${tag}-$(date -u +%Y%m%dT%H%M%SZ).txt"
  {
    echo "=== PRIV-3 diagnostic: $reason ==="
    echo "=== dumpsys activity activities ==="
    local rc=0
    adb shell dumpsys activity activities 2>&1 || rc=$?
    echo "[dumpsys exit=$rc]"
    echo "=== uiautomator XML ==="
    rc=0
    pw_dump 2>&1 || rc=$?
    echo ""
    echo "[pw_dump exit=$rc]"
    echo "=== run-as ls -laR cache ==="
    rc=0
    adb shell "run-as $pw_pkg ls -laR cache" 2>&1 || rc=$?
    echo "[run-as ls exit=$rc]"
    echo "=== logcat ATLAS_PRIV3 ==="
    rc=0
    timeout 30 adb logcat -d -s ATLAS_PRIV3:V 2>&1 || rc=$?
    echo "[logcat ATLAS_PRIV3 exit=$rc]"
    echo "=== logcat crash ==="
    rc=0
    timeout 30 adb logcat -d -b crash 2>&1 || rc=$?
    echo "[logcat crash exit=$rc]"
  } >"$diag"
  echo "$diag"
}

pw_wait_node() { # rid_regex, text_exact_or_empty, timeout_seconds
  local rid="$1" text="${2:-}" secs="${3:-45}" at deadline
  deadline=$((SECONDS + secs))
  while (( SECONDS <= deadline )); do
    at="$(pw_find "$rid" "$text")"
    if [[ -n "$at" ]]; then
      echo "$at"
      return 0
    fi
    sleep 1
  done
  local diag
  diag="$(pw_save_diag "wait-node" "node rid=/$rid/ text='$text' never appeared within ${secs}s")"
  echo "::error::PRIV-3 node rid=/$rid/ text='$text' never appeared within ${secs}s; full raw capture saved to $diag (excerpt below)" >&2
  pw_dump >&2 || true
  return 1
}

pw_wait_tag() { pw_wait_node "$1" "" "${2:-45}"; }
pw_tap_tag() { local at; at="$(pw_wait_node "$1" "${2:-}" "${3:-45}")" || return 1; adb shell input tap $at; }

pw_task() { # the standard task of the app, from dumpsys; raw excerpt kept on failure
  adb shell dumpsys activity activities | tr -d '\r' | grep -o "#[0-9]* type=standard A=[0-9]*:$pw_pkg" | head -1 | sed -E 's/^#([0-9]+) .*/\1/'
}

pw_fail() {
  local diag
  diag="$(pw_save_diag "route-fail" "$*")"
  echo "::error::PRIV-3 $* (full raw capture saved to $diag; marked excerpt below)"
  echo "--- excerpt from $diag (activity lines matching $pw_pkg) ---"
  grep -i -B1 -A4 "$pw_pkg" "$diag" | head -60 || true
  echo "--- excerpt from $diag (tail of ATLAS_PRIV3 logcat) ---"
  timeout 30 adb logcat -d -s ATLAS_PRIV3:I | tail -30 || true
  return 1
}

# The seeded rows belong to the app under test; `pm clear` (done by every route journey) drops that
# ownership, after which the in-app cleanup deletes nothing and returns without error. CI run
# 49048131125 left album ATLAS-PRIV3-Driver behind, and the later BRAND-L2 200% capture then had
# one more album row, pushing People under the navigation bar. The shell may delete any row.
pw_media_cleanup() {
  local rows where="relative_path='Pictures/ATLAS-PRIV3-Driver/'"
  # One string for the device shell: adb would otherwise split the quoted where clause (CI run
  # 49054278107 printed the `content` usage text instead of deleting anything).
  adb shell "content delete --uri content://media/external/images/media --where \"$where\"" 2>&1 |
    sed 's/^/PRIV-3 media cleanup: /' || true
  local q
  q="$(adb shell "content query --uri content://media/external/images/media --projection _id --where \"$where\"" 2>&1 | tr -d '\r')"
  if grep -q '^usage:' <<<"$q"; then echo "::error::PRIV-3 media query was rejected by the device shell: $q"; return 1; fi
  rows="$(grep -c '^Row:' <<<"$q" || true)"
  echo "PRIV-3 media cleanup: ${rows:-0} synthetic driver rows left"
  [[ "${rows:-0}" == 0 ]] || { echo "::error::PRIV-3 left $rows synthetic rows in Pictures/ATLAS-PRIV3-Driver"; return 1; }
}

pw_phase() { # seed | cleanup
  local out="/tmp/atlas-priv3-$1.txt"
  adb shell am instrument -w -r -e atlasPrivPhase "$1" \
    -e class "nl.atlas.gallery.PrivateWorkProcessPhasesTest#$1" "$RUNNER" >"$out" 2>&1 || true
  cat "$out"
  grep -Fq 'OK (1 test)' "$out" || { echo "::error::PRIV-3 $1 phase failed"; return 1; }
}

# pw_route <ai|swap>
pw_route() {
  local kind="$1" root session menu menu_text flow_tag draftdir owner
  if [[ "$kind" == ai ]]; then
    root=cache/atlas-ai-edit
    menu='atlas-viewer-ai-edit'
    menu_text='Edit with AI'
    flow_tag='atlas-ai-edit-screen'
  else
    root=cache/atlas-identity-kept
    menu='atlas-viewer-swap-person'
    menu_text='Swap person'
    flow_tag='swap-person-flow'
  fi
  echo "::group::PRIV-3 $kind saved-task process death"
  # Clear app state and task history before each independent route journey so `pw_route swap`
  # always launches cleanly onto the Photos timeline rather than resuming AI Edit from `pw_route ai`
  # (MediaStore synthetic fixtures seeded by `pw_phase seed` are unaffected by pm clear).
  # Inside the journey below, process death uses run-as kill -9 + same-task launcher resume only.
  adb shell pm clear "$pw_pkg" >/dev/null
  adb shell pm grant "$pw_pkg" android.permission.READ_MEDIA_IMAGES
  adb shell pm grant "$pw_pkg" android.permission.READ_MEDIA_VIDEO
  adb shell input keyevent KEYCODE_HOME
  adb shell monkey -p "$pw_pkg" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
  # Pictures opens in day rows (#1439); a dated square is as good.
  pw_tap_tag 'atlas-(ratio|timeline)-media-[0-9]+(-photo)?' "" 90 || return 1
  pw_tap_tag 'atlas-viewer-more' "" 45 || return 1
  pw_tap_tag "$menu" "$menu_text" 45 || return 1
  pw_wait_tag "$flow_tag" 60 >/dev/null || return 1
  local folder_deadline=$((SECONDS + 30))
  while (( SECONDS <= folder_deadline )); do
    session="$(pw_ra ls "$root" 2>/dev/null | grep -v '^control-\|^abandoned-\|^legacy-' | head -1)"
    [[ -n "$session" ]] && break
    sleep 1
  done
  [[ -n "$session" ]] || { pw_fail "$kind: no live work folder under $root"; return 1; }
  [[ "$(pw_ra ls "$root" | wc -l)" == 1 ]] || { pw_fail "$kind: expected exactly one folder under $root: $(pw_ra ls "$root" | tr '\n' ' ')"; return 1; }
  draftdir="$root/$session"
  if [[ "$kind" == swap ]]; then
    owner="$(pw_ra cat "$draftdir/owner-session")"
    echo "PRIV-3 swap: flow=$session owner_marker=$owner"
    [[ -n "$owner" && "$owner" != "$session" ]] || { pw_fail "swap: owner marker missing or equals flow id (flow='$session' owner='$owner')"; return 1; }
  fi
  pw_ra_sh "echo restorable-priv3-draft > '$draftdir/draft-priv3.bin'" || { pw_fail "$kind: failed to seed draft file"; return 1; }
  if [[ "$kind" == ai ]]; then
    pw_ra_sh "mkdir -p '$root/control-priv3' && echo control > '$root/control-priv3/control.bin'" || { pw_fail "$kind: failed to seed control-priv3"; return 1; }
  else
    pw_ra_sh "mkdir -p '$root/abandoned-priv3' && echo gone-session > '$root/abandoned-priv3/owner-session' && echo x > '$root/abandoned-priv3/version-0.png'" || { pw_fail "$kind: failed to seed abandoned-priv3"; return 1; }
    pw_ra_sh "mkdir -p '$root/legacy-priv3' && echo x > '$root/legacy-priv3/version-0.png'" || { pw_fail "$kind: failed to seed legacy-priv3"; return 1; }
  fi
  pw_ra_sh "find '$root' -depth -exec touch -t $pw_old_ts {} +" || { pw_fail "$kind: failed to age $root with touch -t $pw_old_ts"; return 1; }
  local pid_before task_before pid_after task_after
  pid_before="$(pw_pid)"; task_before="$(pw_task)"
  [[ -n "$pid_before" && -n "$task_before" ]] || { pw_fail "$kind: no pid/task before the kill (pid='$pid_before' task='$task_before')"; return 1; }
  adb shell input keyevent KEYCODE_HOME
  for _ in $(seq 1 20); do adb shell dumpsys activity activities | tr -d '\r' | grep -q "ResumedActivity.*$pw_pkg" || break; sleep 0.5; done
  # `mResumedActivity` is not printed on API 35 (only `ResumedActivity:`), so the old wait ended
  # at once; give onStop and onSaveInstanceState time to deliver the saved state before the kill.
  sleep 3
  echo "PRIV-3 $kind: before kill pid=$pid_before task=$task_before session=$session"
  # `am kill` is the documented way to simulate the low-memory-killer on a cached background
  # app and keeps the task record with its saved state. CI run 49046624040 showed a plain
  # run-as `kill -9` leaving no task behind (#58 gone, resume created #59 with empty state),
  # so SIGKILL is only the fallback.
  adb shell am kill "$pw_pkg" 2>&1 | sed "s/^/PRIV-3 $kind: am kill: /" || true
  for _ in $(seq 1 10); do [[ -z "$(pw_pid)" ]] && break; sleep 0.5; done
  if [[ -n "$(pw_pid)" ]]; then
    echo "PRIV-3 $kind: am kill left pid $(pw_pid) alive; falling back to kill -9"
    pw_ra kill -9 "$pid_before" || true
    for _ in $(seq 1 20); do [[ -z "$(pw_pid)" ]] && break; sleep 0.5; done
  fi
  echo "PRIV-3 $kind: app tasks right after the kill: $(adb shell dumpsys activity activities | tr -d '\r' | grep -E "Task\{.*A=[0-9]*:$pw_pkg" | tr -s ' ' | tr '\n' ';')"
  [[ -z "$(pw_pid)" ]] || { pw_fail "$kind: app process $pid_before survived SIGKILL"; return 1; }
  # Resume the saved Android task, rather than asking monkey to start a new launcher
  # task (which loses MainActivity saved state and makes the sweep delete live work).
  # The task is still recorded after a background SIGKILL; moving it to front
  # recreates its top Activity with the retained saved-instance-state Bundle.
  # `am task move-to-front` is not an am command on the API 35 emulator (CI run 49041804607),
  # `am task focus` is accepted but never restarts the dead process (49043505522), and
  # `monkey -p ... LAUNCHER` starts a fresh task whose empty state makes the sweep delete the
  # live folder (49044914886: sweep deleted=[atlas-ai-edit/<live session>]). Resume the way
  # the launcher does: start the task's own MAIN/LAUNCHER root intent (component resolved
  # from the package, flags NEW_TASK|RESET_TASK_IF_NEEDED = the launcher's 0x10200000). An
  # intent equal to the task's base intent brings that task to front and recreates its top
  # Activity from the saved-instance-state Bundle. The same-task check below decides.
  local component resume_out
  component="$(adb shell cmd package resolve-activity --brief -c android.intent.category.LAUNCHER "$pw_pkg" 2>&1 | tr -d '\r' | tail -1)"
  echo "PRIV-3 $kind: launcher component='$component'"
  [[ "$component" == */* ]] || { pw_fail "$kind: could not resolve the launcher activity of $pw_pkg ($component)"; return 1; }
  resume_out="$(adb shell am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n "$component" 2>&1)" ||
    { pw_fail "$kind: could not resume saved task $task_before ($resume_out)"; return 1; }
  echo "PRIV-3 $kind: resume start -> $resume_out"
  pw_wait_tag "$flow_tag" 90 >/dev/null || { pw_fail "$kind: saved route not restored after process death"; return 1; }
  pid_after="$(pw_pid)"; task_after="$(pw_task)"
  echo "PRIV-3 $kind: after resume pid=$pid_after task=$task_after"
  [[ "$task_after" == "$task_before" ]] || { pw_fail "$kind: not the same task ($task_before -> $task_after)"; return 1; }
  [[ -n "$pid_after" && "$pid_after" != "$pid_before" ]] || { pw_fail "$kind: pid did not change ($pid_before -> $pid_after)"; return 1; }
  local target_swept
  if [[ "$kind" == ai ]]; then target_swept="control-priv3"; else target_swept="abandoned-priv3"; fi
  local sweep_deadline=$((SECONDS + 60))
  while (( SECONDS <= sweep_deadline )); do
    [[ -z "$(pw_ra ls "$root" | grep -x "$target_swept")" ]] && break
    sleep 1
  done
  local left; left="$(pw_ra ls "$root" | tr '\n' ' ')"
  echo "PRIV-3 $kind: folders after sweep: $left"
  [[ "$left" != *"$target_swept"* ]] || { pw_fail "$kind: aged $target_swept folder was not swept ($left)"; return 1; }
  [[ "$(pw_ra cat "$draftdir/draft-priv3.bin")" == "restorable-priv3-draft" ]] || { pw_fail "$kind: restored work bytes changed or folder gone"; return 1; }
  if [[ "$kind" == swap ]]; then
    [[ "$left" == *legacy-priv3* ]] || { pw_fail "swap: ownerless legacy folder was removed"; return 1; }
    [[ "$(pw_ra cat "$draftdir/owner-session")" == "$owner" ]] || { pw_fail "swap: owner marker changed after restore"; return 1; }
  fi
  echo "PASS: PRIV-3 $kind work survived SIGKILL of pid $pid_before and resume of task $task_before in pid $pid_after; aged unowned control removed"
  echo "::endgroup::"
}

pw_avatar_phase() { # seed | verify | cleanup
  local phase="$1" method="$2"
  local out="/tmp/atlas-priv3-avatar-$phase.txt"
  adb shell am instrument -w -r -e atlasPrivAvatarPhase "$phase" \
    -e class "nl.atlas.gallery.PeopleAvatarPurgeJourneyTest#$method" "$RUNNER" >"$out" 2>&1 || true
  cat "$out"
  if ! grep -Fq 'OK (1 test)' "$out"; then
    local diag
    diag="$(pw_save_diag "avatar-$phase" "PRIV-3 avatar grant-loss $phase instrumentation failed")"
    echo "::error::PRIV-3 avatar grant-loss $phase failed (full raw capture saved to $diag)"
    return 1
  fi
}

pw_avatar_grant_loss() {
  echo "::group::PRIV-3 true pm revoke avatar purge"
  adb shell pm grant "$pw_pkg" android.permission.READ_MEDIA_IMAGES
  adb shell pm grant "$pw_pkg" android.permission.READ_MEDIA_VIDEO
  adb logcat -c || true
  local status=0
  pw_avatar_phase seed grantLossAvatarSeed || status=1
  if [[ "$status" == 0 ]]; then
    echo "PRIV-3 avatar grant-loss before revoke: $(pw_ra ls cache/atlas-identity-avatars 2>/dev/null | tr '\n' ' ')"
    adb shell dumpsys package "$pw_pkg" | tr -d '\r' | grep -E 'READ_MEDIA_(IMAGES|VIDEO):' || true
    # Real OS permission revoke (kills the app process, as on a phone).
    adb shell pm revoke "$pw_pkg" android.permission.READ_MEDIA_IMAGES
    adb shell pm revoke "$pw_pkg" android.permission.READ_MEDIA_VIDEO
    adb shell dumpsys package "$pw_pkg" | tr -d '\r' | grep -E 'READ_MEDIA_(IMAGES|VIDEO):' || true
    pw_avatar_phase verify grantLossAvatarVerify || status=1
    echo "PRIV-3 avatar grant-loss after verify: $(pw_ra ls cache/atlas-identity-avatars 2>/dev/null | tr '\n' ' ')"
  fi
  # Always re-grant and clean up synthetic fixtures even when verify fails.
  adb shell pm grant "$pw_pkg" android.permission.READ_MEDIA_IMAGES
  adb shell pm grant "$pw_pkg" android.permission.READ_MEDIA_VIDEO
  pw_avatar_phase cleanup grantLossAvatarCleanup || status=1
  timeout 30 adb logcat -d -s ATLAS_PRIV3:I || true
  adb shell pm clear "$pw_pkg"
  echo "::endgroup::"
  [[ "$status" == 0 ]] || { echo "::error::PRIV-3 avatar grant-loss phases failed"; return 1; }
  echo "PASS: PRIV-3 real pm revoke purged cached People avatars in a new process"
}

private_work_lifecycle() {
  adb install -r "$NEW"; adb install -r "$TEST"
  adb shell pm grant "$pw_pkg" android.permission.READ_MEDIA_IMAGES
  adb shell pm grant "$pw_pkg" android.permission.READ_MEDIA_VIDEO
  adb logcat -c || true
  local status=0
  pw_phase seed || status=1
  if [[ "$status" == 0 ]]; then pw_route ai || status=1; fi
  if [[ "$status" == 0 ]]; then pw_route swap || status=1; fi
  pw_phase cleanup || status=1
  pw_media_cleanup || status=1
  adb shell pm clear "$pw_pkg"
  if [[ "$status" == 0 ]]; then pw_avatar_grant_loss || status=1; fi
  pw_media_cleanup || status=1
  [[ "$status" == 0 ]] || { echo "::error::PRIV-3 saved-task process-death / grant-loss phases failed"; return 1; }
}
