#!/usr/bin/env bash
# Stage A standalone proof runner. Not wired to the emulator suite.
# Usage: bash ci_secure_review_proof.sh SUITE_COMMAND DIAGNOSTIC_COMMAND CLEANUP_COMMAND
# The suite is run once. Optional diagnostic is admitted only after it returns.
set -u

proof_dir="${PROOF_REPORT_DIR:-app/build/reports/androidTests/secure-review-proof}"
mkdir -p "$proof_dir" || exit 73
printf '%s\n' 'stage-a shell wrapper: standalone (no emulator admission)' > "$proof_dir/stage-a-mode.txt"

proof_mono_ns() {
  # Python CLOCK_MONOTONIC is the clock used for the Runner.Worker witness.
  # Tests can substitute an executable script using PROOF_CLOCK_HELPER.
  if [[ -n "${PROOF_CLOCK_HELPER:-}" ]]; then
    "$PROOF_CLOCK_HELPER"
  else
    python3 -c 'import time; print(time.clock_gettime_ns(time.CLOCK_MONOTONIC))'
  fi
}

proof_log() {
  printf '%s\n' "$*" | tee -a "$proof_dir/wrapper.log"
}

# Conservative witness: the *current* process must descend from a uniquely
# identified Runner.Worker process via procfs PPid links. CLOCK_MONOTONIC and
# /proc/<pid>/stat starttime (ticks since boot) share the same Linux boot epoch.
# This is a conservative lower-bound of elapsed job time ONLY if Runner.Worker
# starts no later than the job; failure to prove the ancestry is NO ADMISSION.
# The helper rejects missing/ambiguous ancestors, unreadable procfs, inconsistent
# clocks and an invalid process start tick.
proof_elapsed_job_upper_ns() {
  if [[ -n "${PROOF_WITNESS_HELPER:-}" ]]; then
    "$PROOF_WITNESS_HELPER"
    return
  fi
  python3 - <<'PY'
import os, pathlib, sys, time

def fail(reason):
    print('witness_unavailable: ' + reason, file=sys.stderr)
    sys.exit(71)

try:
    now = time.clock_gettime_ns(time.CLOCK_MONOTONIC)
    ticks = os.sysconf('SC_CLK_TCK')
    if ticks <= 0:
        fail('nonpositive SC_CLK_TCK')
    pid = os.getppid()  # the wrapper's shell is the Python command's parent
    visited = set()
    workers = []
    while pid > 1:
        if pid in visited:
            fail('cycle in procfs process ancestry')
        visited.add(pid)
        raw = pathlib.Path(f'/proc/{pid}/stat').read_text()
        close = raw.rfind(')')
        if close < 0:
            fail(f'pid {pid}: invalid stat comm')
        fields = raw[close + 2:].split()
        if len(fields) < 20:
            fail(f'pid {pid}: incomplete stat fields')
        parent = int(fields[1]) # stat field 4
        start_ticks = int(fields[19]) # stat field 22
        cmdline = pathlib.Path(f'/proc/{pid}/cmdline').read_bytes().replace(b'\x00', b' ').decode('utf-8', 'replace')
        # Avoid matching an unrelated test argument containing Runner.Worker.
        executable = pathlib.Path(f'/proc/{pid}/exe').resolve()
        if executable.name == 'Runner.Worker' or (executable.name == 'dotnet' and any(pathlib.Path(arg).name == 'Runner.Worker.dll' for arg in cmdline.split()[1:3])):
            workers.append((pid, start_ticks, str(executable), cmdline))
        pid = parent
    if len(workers) != 1:
        fail(f'expected exactly one Runner.Worker ancestor; found {len(workers)}')
    worker_pid, start_ticks, exe, cmd = workers[0]
    # Floor start to the start of its tick so elapsed is *overestimated* by <1 tick.
    start_floor_ns = start_ticks * 1_000_000_000 // ticks
    if start_floor_ns < 0 or start_floor_ns > now:
        fail('Runner.Worker procfs starttime outside CLOCK_MONOTONIC range')
    elapsed_upper_ns = now - start_floor_ns
    print(elapsed_upper_ns)
    print(f'witness: worker_pid={worker_pid} exe={exe} ticks={start_ticks}/{ticks} now_ns={now} elapsed_upper_ns={elapsed_upper_ns}', file=sys.stderr)
except (OSError, ValueError, RuntimeError) as exc:
    fail(f'{type(exc).__name__}: {exc}')
PY
}

run_and_record() {
  local name="$1" command="$2" result=0
  bash -c "$command" >"$proof_dir/$name.stdout" 2>"$proof_dir/$name.stderr" || result=$?
  proof_log "${name}_exit=$result"
  return "$result"
}

if (( $# != 3 )); then
  echo 'usage: ci_secure_review_proof.sh SUITE_COMMAND DIAGNOSTIC_COMMAND CLEANUP_COMMAND' >&2
  exit 64
fi

suite_exit=0
run_and_record suite "$1" || suite_exit=$?
proof_log "original_suite_exit=$suite_exit"

# Do not change original status if the supplemental path is refused or fails.
# The diagnostic and cleanup run only when an independently established fresh
# fixture state is asserted. This is not a trusted runner admission signal.
if [[ "${PROOF_ISOLATED_SYNTHETIC:-0}" != 1 ]]; then
  proof_log 'diagnostic=not_run:independent_isolation_not_established'
  exit "$suite_exit"
fi
if (( suite_exit != 0 )); then
  proof_log 'diagnostic=not_run:original_suite_failed'
  exit "$suite_exit"
fi

job_elapsed_ns=0
if job_elapsed_ns="$(proof_elapsed_job_upper_ns 2>"$proof_dir/witness.stderr")"; then
  :
else
  witness_exit=$?
  proof_log "witness_exit=$witness_exit"
  proof_log 'diagnostic=not_run:job_elapsed_witness_unavailable'
  exit "$suite_exit"
fi
if [[ ! "$job_elapsed_ns" =~ ^[0-9]+$ ]]; then
  proof_log "diagnostic=not_run:invalid_elapsed_witness:$job_elapsed_ns"
  exit "$suite_exit"
fi
# The workflow's observed shard ceiling in main must be supplied by an
# independently checked review, not assumed by this script. Reserve upload
# and runner post-job time beyond the complete 600 s diagnostic budget.
job_ceiling_s="${PROOF_JOB_CEILING_SECONDS:-}"
upload_reserve_s="${PROOF_UPLOAD_RESERVE_SECONDS:-}"
if [[ ! "$job_ceiling_s" =~ ^[1-9][0-9]*$ || ! "$upload_reserve_s" =~ ^[1-9][0-9]*$ ]]; then
  proof_log 'diagnostic=not_run:missing_or_invalid_deadline_budget'
  exit "$suite_exit"
fi
if (( job_ceiling_s > 86400 || upload_reserve_s > 86400 )); then
  proof_log 'diagnostic=not_run:unreasonable_deadline_budget'
  exit "$suite_exit"
fi
required_ns=$(( (600 + upload_reserve_s) * 1000000000 ))
job_ceiling_ns=$(( job_ceiling_s * 1000000000 ))
if (( job_elapsed_ns + required_ns > job_ceiling_ns )); then
  proof_log "diagnostic=not_run:insufficient_remaining_time:elapsed_ns=$job_elapsed_ns:required_ns=$required_ns:ceiling_ns=$job_ceiling_ns"
  exit "$suite_exit"
fi

# Bound setup, diagnostic AND cleanup together. Keep an independent cleanup
# reserve by reducing the diagnostic timeout, and run cleanup after any result.
proof_budget_s="${PROOF_DIAGNOSTIC_BUDGET_SECONDS:-600}"
cleanup_reserve_s="${PROOF_CLEANUP_RESERVE_SECONDS:-30}"
if [[ ! "$proof_budget_s" =~ ^[1-9][0-9]*$ ]] || (( proof_budget_s > 600 )); then
  proof_log 'diagnostic=not_run:invalid_diagnostic_budget'
  exit "$suite_exit"
fi
if [[ ! "$cleanup_reserve_s" =~ ^[1-9][0-9]*$ ]] || (( cleanup_reserve_s + 4 >= proof_budget_s )); then
  proof_log 'diagnostic=not_run:invalid_cleanup_reserve'
  exit "$suite_exit"
fi
start_ns="$(proof_mono_ns)" || {
  proof_log 'diagnostic=not_run:monotonic_clock_unavailable'
  exit "$suite_exit"
}
if [[ ! "$start_ns" =~ ^[0-9]+$ ]]; then
  proof_log 'diagnostic=not_run:invalid_monotonic_clock'
  exit "$suite_exit"
fi

# `timeout` exits 124 for deadline exceedance and 125+ for execution errors;
# record the status without changing the prior suite status.
diag_exit=0
timeout --signal=TERM --kill-after=2 "$((proof_budget_s - cleanup_reserve_s - 4))" bash -c "$2" >"$proof_dir/diagnostic.stdout" 2>"$proof_dir/diagnostic.stderr" || diag_exit=$?
proof_log "diagnostic_exit=$diag_exit"
end_ns="$(proof_mono_ns)" || end_ns=""
cleanup_exit=0
if [[ "$end_ns" =~ ^[0-9]+$ ]] && (( end_ns >= start_ns )); then
  remaining_ns=$(( proof_budget_s * 1000000000 - (end_ns - start_ns) - 3000000000 ))
  if (( remaining_ns > 0 )); then
    remaining_s=$(( remaining_ns / 1000000000 ))
    (( remaining_s > 0 )) || remaining_s=1
    timeout --signal=TERM --kill-after=2 "$remaining_s" bash -c "$3" >"$proof_dir/cleanup.stdout" 2>"$proof_dir/cleanup.stderr" || cleanup_exit=$?
  else
    cleanup_exit=124
    proof_log 'cleanup=not_run:diagnostic_budget_exhausted'
  fi
else
  cleanup_exit=71
  proof_log 'cleanup=not_run:monotonic_clock_unavailable'
fi
proof_log "cleanup_exit=$cleanup_exit"
proof_log "original_suite_exit=$suite_exit"
exit "$suite_exit"
