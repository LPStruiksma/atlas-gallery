#!/usr/bin/env bash
# PRIV-3 (#1238, Strategy amendment 2): saved-task process death for the private-work sweep.
# Sourced by scripts/ci_android_upgrade_emulator.sh on the isolated shard-0 emulator, after the
# #620 grant-loss block. It drives the REAL routes through UIAutomator (the debug build exposes every
# testTag as a resource id), backgrounds the task, SIGKILLs the app process with `run-as kill -9`
# (the #43 method; not force-stop, which clears saved state), resumes the SAME task through the
# launcher intent and then reads the private cache. Needs: $NEW, $TEST, $RUNNER and adb.
# Every failure prints its raw evidence (uiautomator dump, dumpsys excerpt, listings) before it returns 1.

pw_pkg=nl.atlas.gallery
pw_old="2020-01-01 00:00:00"

pw_ra() { adb shell run-as "$pw_pkg" "$@" | tr -d '\r'; }
pw_pid() { adb shell pidof "$pw_pkg" 2>/dev/null | tr -d '\r' || true; }
pw_dump() { adb shell uiautomator dump /data/local/tmp/pw-ui.xml >/dev/null 2>&1; adb exec-out cat /data/local/tmp/pw-ui.xml 2>/dev/null; }

# Prints "x y" for the centre of the first node whose resource-id matches the regex $1.
pw_find() {
  pw_dump | python3 -I -c '
import re,sys
rx=re.compile(sys.argv[1]); xml=sys.stdin.read()
for m in re.finditer(r"<node [^>]*>", xml):
    n=m.group(0); r=re.search(r"resource-id=\"([^\"]*)\"", n); b=re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", n)
    if r and b and rx.fullmatch(r.group(1)):
        x1,y1,x2,y2=map(int,b.groups()); print((x1+x2)//2,(y1+y2)//2); break
' "$1"
}
pw_wait_tag() { # regex, seconds
  local at
  for _ in $(seq 1 "${2:-40}"); do
    at="$(pw_find "$1")"; [[ -n "$at" ]] && { echo "$at"; return 0; }; sleep 1
  done
  echo "::error::PRIV-3 tag /$1/ never appeared; raw UI dump follows" >&2; pw_dump >&2 || true
  return 1
}
pw_tap_tag() { local at; at="$(pw_wait_tag "$1" "${2:-40}")" || return 1; adb shell input tap $at; }
pw_task() { # the standard task of the app, from dumpsys; raw excerpt kept on failure
  adb shell dumpsys activity activities | tr -d '\r' | grep -o "#[0-9]* type=standard A=[0-9]*:$pw_pkg" | head -1 | sed -E 's/^#([0-9]+) .*/\1/'
}
pw_fail() { echo "::error::PRIV-3 $*"; adb shell dumpsys activity activities | tr -d '\r' | grep -i -B1 -A4 "$pw_pkg" | head -60; timeout 30 adb logcat -d -s ATLAS_PRIV3:I | tail -30 || true; return 1; }

pw_phase() { # seed | cleanup
  local out=/tmp/atlas-priv3-$1.txt
  adb shell am instrument -w -r -e atlasPrivPhase "$1" \
    -e class "nl.atlas.gallery.PrivateWorkProcessPhasesTest#$1" "$RUNNER" >"$out" 2>&1 || true
  cat "$out"; grep -Fq 'OK (1 test)' "$out" || { echo "::error::PRIV-3 $1 phase failed"; return 1; }
}

# pw_route <ai|swap>
pw_route() {
  local kind="$1" root session menu flow_tag first cp draftdir
  if [[ "$kind" == ai ]]; then root=cache/atlas-ai-edit; menu='atlas-viewer-ai-edit'; flow_tag='atlas-ai-edit-screen'
  else root=cache/atlas-identity-kept; menu='atlas-viewer-swap-person'; flow_tag='swap-person-flow'; fi
  echo "::group::PRIV-3 $kind saved-task process death"
  pw_ra rm -rf cache/atlas-ai-edit cache/atlas-identity-kept cache/atlas-identity-entry || true
  adb shell input keyevent KEYCODE_HOME
  adb shell monkey -p "$pw_pkg" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
  pw_tap_tag 'atlas-timeline-media-[0-9]+' 90 || return 1
  pw_tap_tag 'atlas-viewer-more' || return 1
  pw_tap_tag "$menu" || return 1
  pw_wait_tag "$flow_tag" 60 >/dev/null || return 1
  for _ in $(seq 1 30); do
    session="$(pw_ra ls "$root" 2>/dev/null | grep -v '^control-\|^abandoned-\|^legacy-' | head -1)"; [[ -n "$session" ]] && break; sleep 1
  done
  [[ -n "$session" ]] || { pw_fail "$kind: no live work folder under $root"; return 1; }
  [[ "$(pw_ra ls "$root" | wc -l)" == 1 ]] || { pw_fail "$kind: expected exactly one folder under $root: $(pw_ra ls "$root" | tr '\n' ' ')"; return 1; }
  draftdir="$root/$session"; [[ "$kind" == swap ]] && echo "owner marker: $(pw_ra cat "$draftdir/owner-session")"
  pw_ra sh -c "echo restorable-priv3-draft > $draftdir/draft-priv3.bin"
  pw_ra sh -c "mkdir -p $root/control-priv3 && echo control > $root/control-priv3/control.bin"
  if [[ "$kind" == swap ]]; then
    pw_ra sh -c "mkdir -p $root/abandoned-priv3 && echo gone-session > $root/abandoned-priv3/owner-session && echo x > $root/abandoned-priv3/version-0.png"
    pw_ra sh -c "mkdir -p $root/legacy-priv3 && echo x > $root/legacy-priv3/version-0.png"
  fi
  pw_ra sh -c "find $root -exec touch -d '$pw_old' {} +"
  local pid_before task_before pid_after task_after
  pid_before="$(pw_pid)"; task_before="$(pw_task)"
  [[ -n "$pid_before" && -n "$task_before" ]] || { pw_fail "$kind: no pid/task before the kill (pid='$pid_before' task='$task_before')"; return 1; }
  adb shell input keyevent KEYCODE_HOME
  for _ in $(seq 1 20); do adb shell dumpsys activity activities | tr -d '\r' | grep -q "mResumedActivity.*$pw_pkg" || break; sleep 0.5; done
  echo "PRIV-3 $kind: before kill pid=$pid_before task=$task_before session=$session"
  pw_ra kill -9 "$pid_before" || true
  for _ in $(seq 1 20); do [[ -z "$(pw_pid)" ]] && break; sleep 0.5; done
  [[ -z "$(pw_pid)" ]] || { pw_fail "$kind: app process $pid_before survived SIGKILL"; return 1; }
  adb shell monkey -p "$pw_pkg" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
  pw_wait_tag "$flow_tag" 90 >/dev/null || { pw_fail "$kind: saved route not restored after process death"; return 1; }
  pid_after="$(pw_pid)"; task_after="$(pw_task)"
  echo "PRIV-3 $kind: after resume pid=$pid_after task=$task_after"
  [[ "$task_after" == "$task_before" ]] || { pw_fail "$kind: not the same task ($task_before -> $task_after)"; return 1; }
  [[ -n "$pid_after" && "$pid_after" != "$pid_before" ]] || { pw_fail "$kind: pid did not change ($pid_before -> $pid_after)"; return 1; }
  for _ in $(seq 1 60); do [[ -z "$(pw_ra ls "$root" | grep -x 'control-priv3\|abandoned-priv3')" ]] && break; sleep 1; done
  local left; left="$(pw_ra ls "$root" | tr '\n' ' ')"
  echo "PRIV-3 $kind: folders after sweep: $left"
  [[ "$left" != *control-priv3* && "$left" != *abandoned-priv3* ]] || { pw_fail "$kind: aged unowned/abandoned folder was not swept ($left)"; return 1; }
  [[ "$(pw_ra cat "$draftdir/draft-priv3.bin")" == "restorable-priv3-draft" ]] || { pw_fail "$kind: restored work bytes changed or folder gone"; return 1; }
  if [[ "$kind" == swap ]]; then [[ "$left" == *legacy-priv3* ]] || { pw_fail "swap: ownerless legacy folder was removed"; return 1; }; fi
  echo "PASS: PRIV-3 $kind work survived SIGKILL of pid $pid_before and resume of task $task_before in pid $pid_after; aged unowned control removed"
  echo "::endgroup::"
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
  adb shell pm clear "$pw_pkg"
  [[ "$status" == 0 ]] || { echo "::error::PRIV-3 saved-task process-death phases failed"; return 1; }
}
