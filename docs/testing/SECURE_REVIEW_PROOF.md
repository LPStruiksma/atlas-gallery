# PRIV-2P isolated synthetic Stage A execution record

Evidence-only draft carrier for [#1281](https://github.com/LPStruiksma/atlas-gallery/issues/1281), dependency of [#1237](https://github.com/LPStruiksma/atlas-gallery/issues/1237). **NEVER MERGE; no product acceptance**. This standalone Stage A script is not wired into the shared upgrade/emulator suite, production code, GitHub workflow, or phone. The results below are actual local shell and Python subprocess execution, **not hosted exact-head CI**, Runner.Worker ancestry proof, emulator execution, or real keyguard/caller evidence. The test clock and worker witness are synthetic and are identified explicitly in the code and logs.

## Exact standalone wrapper source

```bash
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
```

## Procedure and scope

- Exact source under test: `scripts/ci_secure_review_proof.sh` on this disposable branch; companion driver appears below but does not touch shared test namespaces.
- Environment: Linux, Bash 5.2, Python 3.13; no Android SDK, KVM, or physical device needed.
- Run sequence: original suite command once, record exact exit; only after success and independent isolated-synthetic flag is present may the diagnostic be considered; require an authenticated monotonic process ancestor witness and conservative full-job remaining-time check; run diagnostic and cleanup separately under one bounded budget; finally return original suite status even if diagnostic or cleanup fails.
- Full default supplemental budget: 600 s including setup, diagnostic and cleanup. The synthetic timeout case reduces the budget to 9 s to prove the *real* GNU `timeout` path; remaining-time admission still reserves the full 600 s. There is an additional independently supplied post-job/artifact reserve and mandatory cleanup reserve; if unknown, no diagnostic runs.
- The current `build-apk.yml` shard ceiling is actually 70 min at the checked live main, rather than the older 50-min figure in the unit spec; no new workflow or change to this limit is proposed. Future hosted admission must independently verify the live ceiling and upload reserve, rather than copy a test default.
- The procfs witness reads each parent's `stat` start tick and command executable up to a single actual `Runner.Worker` ancestor, comparing its start tick to `CLOCK_MONOTONIC` at sample time. The worker starts no later than its job, so elapsed from that ancestor's floored tick is an upper bound on the job's elapsed time. The worker must be in the actual process ancestry; a missing/ambiguous worker, changed procfs state, incompatible epoch or invalid time never admits execution. Tests inject a fake witness strictly for arithmetic control; they do not prove availability on Actions.
- No completion claim can be made from these tests alone: independent source/admission and actual-run observations are still owed. The carrier remains draft even after review.

## Actual executed commands

```bash
bash -n scripts/ci_secure_review_proof.sh
# Stage A test driver, copied from the fenced Python block below into /tmp/test_stage_a.py.
# Place it next to scripts/ci_secure_review_proof.sh, or set SCRIPT to that absolute path.
python3 test_stage_a.py > stage-a-test-output.txt 2>&1
printf 'python test_stage_a.py exit=%d\n' "$?"
```

## Executable synthetic Python test driver

The driver creates ephemeral harmless commands and report directories and prints **every captured output file untruncated**, including stderr. Recreate it as `test_stage_a.py` beside the script (or change the `SCRIPT` constant to the repository path) and run the commands above. The driver is deliberately shown in documentation rather than added to the existing test suite.

```python
"""Executable, harmless synthetic Stage A contract checks."""
import os
import pathlib
import subprocess
import tempfile
import unittest

SCRIPT = pathlib.Path(__file__).with_name('ci_secure_review_proof.sh')

class StageA(unittest.TestCase):
    def run_case(self, name, suite='exit 0', diag='printf diagnostic', cleanup='printf cleanup', witness='0', **env_override):
        with tempfile.TemporaryDirectory(prefix='priv2p-stage-a-') as td:
            root = pathlib.Path(td)
            clock = root/'clock.sh'
            clock.write_text('#!/bin/sh\necho 1000000000\n')
            clock.chmod(0o755)
            w = root/'witness.sh'
            w.write_text('#!/bin/sh\n' + (f'echo {witness}\n' if witness is not None else 'echo "no Runner.Worker ancestor" >&2\nexit 71\n'))
            w.chmod(0o755)
            report=root/'reports'
            env = dict(os.environ, PROOF_CLOCK_HELPER=str(clock), PROOF_WITNESS_HELPER=str(w),
                       PROOF_REPORT_DIR=str(report), PROOF_ISOLATED_SYNTHETIC='1',
                       PROOF_JOB_CEILING_SECONDS='4200', PROOF_UPLOAD_RESERVE_SECONDS='120',
                       PROOF_CLEANUP_RESERVE_SECONDS='30')
            env.update(env_override)
            proc=subprocess.run(['bash', str(SCRIPT), suite, diag, cleanup], env=env, text=True, capture_output=True)
            files={p.name:p.read_text(errors='replace') for p in report.glob('*') if p.is_file()}
            print('===',name,'exit',proc.returncode,'===')
            print('stdout:',repr(proc.stdout)); print('stderr:',repr(proc.stderr))
            for k,v in sorted(files.items()): print(k,repr(v))
            return proc, files

    def test_suite_success(self):
        p,f=self.run_case('success')
        self.assertEqual(p.returncode,0)
        self.assertIn('diagnostic_exit=0',f['wrapper.log']); self.assertIn('cleanup_exit=0',f['wrapper.log'])
    def test_suite_nonzero(self):
        p,f=self.run_case('suite-exit-17',suite='echo failed >&2; exit 17')
        self.assertEqual(p.returncode,17); self.assertIn('original_suite_failed',f['wrapper.log'])
        self.assertNotIn('diagnostic.stdout',f)
    def test_diagnostic_nonzero(self):
        p,f=self.run_case('diagnostic-exit-23',diag='echo diag-failed >&2; exit 23')
        self.assertEqual(p.returncode,0); self.assertIn('diagnostic_exit=23',f['wrapper.log']); self.assertIn('cleanup_exit=0',f['wrapper.log'])
    def test_diagnostic_timeout(self):
        p,f=self.run_case('real-timeout-124',diag='sleep 30',
                          PROOF_DIAGNOSTIC_BUDGET_SECONDS='9',
                          PROOF_CLEANUP_RESERVE_SECONDS='3',
                          PROOF_CLOCK_HELPER='')
        self.assertEqual(p.returncode,0)
        self.assertIn('diagnostic_exit=124',f['wrapper.log'])
        self.assertIn('cleanup_exit=0',f['wrapper.log'])
        self.assertEqual(f['cleanup.stdout'],'cleanup')
    def test_missing_deadline_witness(self):
        p,f=self.run_case('missing-witness',witness=None)
        self.assertEqual(p.returncode,0); self.assertIn('witness_exit=71',f['wrapper.log']); self.assertIn('job_elapsed_witness_unavailable',f['wrapper.log'])
        self.assertIn('no Runner.Worker ancestor',f['witness.stderr'])
    def test_insufficient_job_time(self):
        p,f=self.run_case('insufficient',witness='3500000000000')
        self.assertEqual(p.returncode,0); self.assertIn('insufficient_remaining_time',f['wrapper.log']); self.assertNotIn('diagnostic.stdout',f)
    def test_missing_deadline_budget(self):
        p,f=self.run_case('missing-budget',PROOF_JOB_CEILING_SECONDS='')
        self.assertEqual(p.returncode,0); self.assertIn('missing_or_invalid_deadline_budget',f['wrapper.log'])
    def test_suite_started_late(self):
        # Elapsed witness precedes script start; script clock is only 1 second.
        p,f=self.run_case('pre-script-elapsed',witness='3550000000000')
        self.assertEqual(p.returncode,0); self.assertIn('insufficient_remaining_time',f['wrapper.log'])
    def test_no_isolation(self):
        p,f=self.run_case('no-isolation',PROOF_ISOLATED_SYNTHETIC='0')
        self.assertEqual(p.returncode,0); self.assertIn('independent_isolation_not_established',f['wrapper.log'])

if __name__ == '__main__':
    unittest.main(verbosity=2)

```

## Complete captured test output

`python test_stage_a.py exit=0`, nine executable unittest cases passed. The full raw standard output/stderr follows; output includes per-case stdout, stderr, status, witness diagnostics and captured report files. The temporary sandbox reports are not Android artifacts and are recreated by rerunning the driver.

```text
test_diagnostic_nonzero (__main__.StageA.test_diagnostic_nonzero) ... ok
test_diagnostic_timeout (__main__.StageA.test_diagnostic_timeout) ... ok
test_insufficient_job_time (__main__.StageA.test_insufficient_job_time) ... ok
test_missing_deadline_budget (__main__.StageA.test_missing_deadline_budget) ... ok
test_missing_deadline_witness (__main__.StageA.test_missing_deadline_witness) ... ok
test_no_isolation (__main__.StageA.test_no_isolation) ... ok
test_suite_nonzero (__main__.StageA.test_suite_nonzero) ... ok
test_suite_started_late (__main__.StageA.test_suite_started_late) ... ok
test_suite_success (__main__.StageA.test_suite_success) ... ok

----------------------------------------------------------------------
Ran 9 tests in 3.840s

OK
=== diagnostic-exit-23 exit 0 ===
stdout: 'suite_exit=0\noriginal_suite_exit=0\ndiagnostic_exit=23\ncleanup_exit=0\noriginal_suite_exit=0\n'
stderr: ''
cleanup.stderr ''
cleanup.stdout 'cleanup'
diagnostic.stderr 'diag-failed\n'
diagnostic.stdout ''
stage-a-mode.txt 'stage-a shell wrapper: standalone (no emulator admission)\n'
suite.stderr ''
suite.stdout ''
witness.stderr ''
wrapper.log 'suite_exit=0\noriginal_suite_exit=0\ndiagnostic_exit=23\ncleanup_exit=0\noriginal_suite_exit=0\n'
=== real-timeout-124 exit 0 ===
stdout: 'suite_exit=0\noriginal_suite_exit=0\ndiagnostic_exit=124\ncleanup_exit=0\noriginal_suite_exit=0\n'
stderr: ''
cleanup.stderr ''
cleanup.stdout 'cleanup'
diagnostic.stderr ''
diagnostic.stdout ''
stage-a-mode.txt 'stage-a shell wrapper: standalone (no emulator admission)\n'
suite.stderr ''
suite.stdout ''
witness.stderr ''
wrapper.log 'suite_exit=0\noriginal_suite_exit=0\ndiagnostic_exit=124\ncleanup_exit=0\noriginal_suite_exit=0\n'
=== insufficient exit 0 ===
stdout: 'suite_exit=0\noriginal_suite_exit=0\ndiagnostic=not_run:insufficient_remaining_time:elapsed_ns=3500000000000:required_ns=720000000000:ceiling_ns=4200000000000\n'
stderr: ''
stage-a-mode.txt 'stage-a shell wrapper: standalone (no emulator admission)\n'
suite.stderr ''
suite.stdout ''
witness.stderr ''
wrapper.log 'suite_exit=0\noriginal_suite_exit=0\ndiagnostic=not_run:insufficient_remaining_time:elapsed_ns=3500000000000:required_ns=720000000000:ceiling_ns=4200000000000\n'
=== missing-budget exit 0 ===
stdout: 'suite_exit=0\noriginal_suite_exit=0\ndiagnostic=not_run:missing_or_invalid_deadline_budget\n'
stderr: ''
stage-a-mode.txt 'stage-a shell wrapper: standalone (no emulator admission)\n'
suite.stderr ''
suite.stdout ''
witness.stderr ''
wrapper.log 'suite_exit=0\noriginal_suite_exit=0\ndiagnostic=not_run:missing_or_invalid_deadline_budget\n'
=== missing-witness exit 0 ===
stdout: 'suite_exit=0\noriginal_suite_exit=0\nwitness_exit=71\ndiagnostic=not_run:job_elapsed_witness_unavailable\n'
stderr: ''
stage-a-mode.txt 'stage-a shell wrapper: standalone (no emulator admission)\n'
suite.stderr ''
suite.stdout ''
witness.stderr 'no Runner.Worker ancestor\n'
wrapper.log 'suite_exit=0\noriginal_suite_exit=0\nwitness_exit=71\ndiagnostic=not_run:job_elapsed_witness_unavailable\n'
=== no-isolation exit 0 ===
stdout: 'suite_exit=0\noriginal_suite_exit=0\ndiagnostic=not_run:independent_isolation_not_established\n'
stderr: ''
stage-a-mode.txt 'stage-a shell wrapper: standalone (no emulator admission)\n'
suite.stderr ''
suite.stdout ''
wrapper.log 'suite_exit=0\noriginal_suite_exit=0\ndiagnostic=not_run:independent_isolation_not_established\n'
=== suite-exit-17 exit 17 ===
stdout: 'suite_exit=17\noriginal_suite_exit=17\ndiagnostic=not_run:original_suite_failed\n'
stderr: ''
stage-a-mode.txt 'stage-a shell wrapper: standalone (no emulator admission)\n'
suite.stderr 'failed\n'
suite.stdout ''
wrapper.log 'suite_exit=17\noriginal_suite_exit=17\ndiagnostic=not_run:original_suite_failed\n'
=== pre-script-elapsed exit 0 ===
stdout: 'suite_exit=0\noriginal_suite_exit=0\ndiagnostic=not_run:insufficient_remaining_time:elapsed_ns=3550000000000:required_ns=720000000000:ceiling_ns=4200000000000\n'
stderr: ''
stage-a-mode.txt 'stage-a shell wrapper: standalone (no emulator admission)\n'
suite.stderr ''
suite.stdout ''
witness.stderr ''
wrapper.log 'suite_exit=0\noriginal_suite_exit=0\ndiagnostic=not_run:insufficient_remaining_time:elapsed_ns=3550000000000:required_ns=720000000000:ceiling_ns=4200000000000\n'
=== success exit 0 ===
stdout: 'suite_exit=0\noriginal_suite_exit=0\ndiagnostic_exit=0\ncleanup_exit=0\noriginal_suite_exit=0\n'
stderr: ''
cleanup.stderr ''
cleanup.stdout 'cleanup'
diagnostic.stderr ''
diagnostic.stdout 'diagnostic'
stage-a-mode.txt 'stage-a shell wrapper: standalone (no emulator admission)\n'
suite.stderr ''
suite.stdout ''
witness.stderr ''
wrapper.log 'suite_exit=0\noriginal_suite_exit=0\ndiagnostic_exit=0\ncleanup_exit=0\noriginal_suite_exit=0\n'

```

## Known limitations and next gate

1. No real Runner.Worker was found in the local container (the injected witness is not production evidence). Actual hosted runner must exercise a real, independently verified procfs ancestry sample and corroborate that Runner.Worker covers the job; otherwise record witness unavailable and skip diagnostic.
2. The original suite EXIT/signal/trap interactions, artifact upload and keyguard isolation have not been integrated or tested. No edits to `scripts/ci_android_upgrade_emulator.sh` or any `.github/**` file are authorized at Stage A.
3. The default 600-second budget is only checked in the local wrapper; host job and upload time remain unknown until exact-head independent source review. No hosted dispatch, app fixture, synthetic photos, media rows or hardware was used.
4. Cleanup errors are deliberately recorded in `cleanup_exit` while preserving original suite status. A failed cleanup makes emulator evidence inadmissible and requires discarding the isolated emulator; the Stage A test does not establish such an emulator exists.