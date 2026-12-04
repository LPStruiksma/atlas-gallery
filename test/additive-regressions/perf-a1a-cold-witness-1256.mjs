import assert from 'node:assert/strict';
import { readFileSync, mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { dirname, resolve } from 'node:path';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const read = path => readFileSync(resolve(root, path), 'utf8');
const script = read('scripts/ci_android_upgrade_emulator.sh');
const harness = script.slice(script.indexOf('run_perf_a1_cached_frame() ('),
    script.indexOf('\nif [[ "$SHARD_INDEX" == "0" &&', script.indexOf('run_perf_a1_cached_frame() (')));
assert.ok(harness.startsWith('run_perf_a1_cached_frame() ('));
// Exercise the real shared terminal-path helpers added on main, not mocks
// that could make a missing diagnostic or incorrect retry appear to pass.
const helpers = ['diag_full_1110', 'perf_a1_read_fatal_events', 'perf_a1_reporter_stall'].map(name => {
    const start = script.indexOf(name + '() {');
    assert.notEqual(start, -1, 'missing helper: ' + name);
    const end = script.indexOf('\n}', start);
    assert.ok(end > start, 'unterminated helper: ' + name);
    return script.slice(start, end + 2);
}).join('\n');
assert.match(harness, /max_invalid_attempts=2/);
assert.match(harness, /while \(\( \$\{#times\[@\]\} < 5 \)\)/);
const activity = read('app/src/main/java/nl/atlas/gallery/MainActivity.kt');
assert.match(activity, /FLAG_DEBUGGABLE[\s\S]*?atlas-perf-a1-enabled[\s\S]*?PerfA1ColdWitness\.enable\(\)/);
assert.match(activity, /PerfA1ColdWitness\.current\?\.firstDraw\(publishedGallery\.fromCache\)[\s\S]*?if \(publishedGallery\.fromCache \|\| perfA1Probe\.isWarm\)/);

const stub = String.raw`
export GITHUB_ACTIONS=true
RUNNER=synthetic
stub_launch=0
stub_pending=0
stub_warm=0
git() { printf '%040d\n' 1; }
sleep() { :; }
timeout() { shift; "$@"; }
adb() {
    if [[ "$*" == "devices" ]]; then
        printf 'List of devices attached\nemulator-5554\tdevice\n'
    elif [[ "$*" == "shell getprop ro.kernel.qemu" ]]; then echo 1
    elif [[ "$*" == "shell getprop ro.product.model" ]]; then echo synthetic
    elif [[ "$*" == "shell getprop ro.build.version.sdk" ]]; then echo 35
    elif [[ "$*" == shell\ am\ instrument* ]]; then echo 'OK (1 test)'
    elif [[ "$*" == shell\ am\ force-stop* ]]; then stub_pending=1
    elif [[ "$*" == shell\ am\ start* ]]; then
        if (( stub_pending )); then
            stub_launch=$((stub_launch + 1))
            stub_pending=0
            stub_warm=0
        else
            stub_warm=1
        fi
    elif [[ "$*" == shell\ pidof* ]]; then
        if [[ "$STUB_CASE" == missing_pid ]]; then return 0; fi
        if [[ "$STUB_CASE" == reused_pid ]]; then echo 1001; else echo $((1000 + stub_launch)); fi
    elif [[ "$*" == "logcat -b events -d -v threadtime" ]]; then
        echo 'synthetic events buffer: no crash or ANR'
    elif [[ "$*" == logcat\ -d* ]]; then
        local p=$((1000 + stub_launch))
        if [[ "$STUB_CASE" == reused_pid ]]; then p=1001; fi
        echo "event=cold_witness pid=$p elapsed_ns=100 stage=read outcome=hit"
        echo "event=cold_witness pid=$p elapsed_ns=200 stage=fresh_publication outcome=published"
        echo "event=cold_witness_error pid=$p elapsed_ns=90 stage=decode outcome=decode_exception error_id=1 part=1 parts=1 trace_b64=c3ludGhldGlj"
        if [[ "$STUB_CASE" != missing_refresh ]]; then echo "event=refreshed pid=$p grant=1"; fi
        if [[ "$STUB_CASE" == terminal || ( "$STUB_CASE" == retry && "$stub_launch" == 1 ) ]]; then
            echo "event=cold_witness pid=$p elapsed_ns=300 stage=first_draw outcome=fresh"
        else
            echo "event=cold_witness pid=$p elapsed_ns=150 stage=cache_publication outcome=published"
            echo "event=cold_witness pid=$p elapsed_ns=160 stage=first_draw outcome=cache"
            echo "event=cached_draw pid=$p"
            echo "mode=cold pid=$p elapsed_ms=42.00 cached=1 draw=grid frame=completed"
            if (( stub_warm )); then echo "mode=warm pid=$p elapsed_ms=10.00 cached=1 draw=grid frame=completed"; fi
        fi
    fi
    return 0
}
`;
function run(kind) {
    const cwd = mkdtempSync(resolve(tmpdir(), 'atlas-perf-a1a-witness-'));
    try {
        const result = spawnSync('bash', ['-c', stub + '\n' + helpers + '\n' + harness + '\nrun_perf_a1_cached_frame'], {
            cwd, env: { ...process.env, STUB_CASE: kind }, encoding: 'utf8', timeout: 60000,
            maxBuffer: 8 * 1024 * 1024,
        });
        assert.ifError(result.error);
        const output = result.stdout + result.stderr;
        assert.doesNotMatch(output, /command not found/);
        const record = kind === 'terminal'
            ? readFileSync(resolve(cwd, 'ui-evidence/diag-1051-perf-a1-attempt-3-pid1003.txt'), 'utf8')
            : null;
        return { status: result.status, output, record };
    } finally {
        rmSync(cwd, { recursive: true, force: true });
    }
}
const retry = run('retry');
assert.equal(retry.status, 0, retry.output);
assert.match(retry.output, /aggregate mode=cold n=5 .*invalid_attempts=1/);
assert.equal((retry.output.match(/ATLAS_PERF_A1 cold_attempt /g) || []).length, 6);
assert.match(retry.output, /pid=1001 .*stage=first_draw outcome=fresh/);
assert.match(retry.output, /pid=1001 stage=cache_publication outcome=not_observed/);
assert.match(retry.output, /trace_b64=c3ludGhldGlj/);
assert.ok(retry.output.indexOf('cold_attempt index=1 pid=1001') <
    retry.output.indexOf('invalid_attempt index=1 pid=1001'));

const terminal = run('terminal');
assert.notEqual(terminal.status, 0);
assert.equal((terminal.output.match(/ATLAS_PERF_A1 cold_attempt /g) || []).length, 3);
assert.match(terminal.output, /cold_attempt index=1 pid=1003/);
assert.match(terminal.output, /not_retried index=1 pid=1003 reason=no_cached_draw/);
assert.match(terminal.output, /no attributable completed cached grid frame/);
assert.match(terminal.record, /event=cold_witness pid=1003 .*stage=first_draw outcome=fresh/);
assert.match(terminal.record, /synthetic events buffer: no crash or ANR/);

const missing = run('missing_pid');
assert.notEqual(missing.status, 0);
assert.match(missing.output, /cold_attempt index=1 pid=unknown/);
assert.match(missing.output, /pid=unknown stage=read outcome=not_observed/);
assert.match(missing.output, /Missing cold app PID/);

const reused = run('reused_pid');
assert.notEqual(reused.status, 0);
assert.equal((reused.output.match(/ATLAS_PERF_A1 cold_attempt /g) || []).length, 2);
assert.match(reused.output, /Reused PID/);

const refresh = run('missing_refresh');
assert.notEqual(refresh.status, 0);
assert.match(refresh.output, /cold_attempt index=1 pid=1001/);
assert.match(refresh.output, /fresh background publication did not follow cold render/);
console.log('perf-a1a-cold-witness-1256: host retry, terminal and missing evidence contracts pass');
