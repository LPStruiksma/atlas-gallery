import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, mkdir, writeFile, readFile, rm, readdir } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawn, execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { setTimeout as delay } from 'node:timers/promises';
import { fileURLToPath } from 'node:url';

const exec = promisify(execFile);
const observer = fileURLToPath(new URL('../../scripts/ci_emulator_startup_observer.sh', import.meta.url));

const fake = [
  '#!/usr/bin/env bash',
  'set -u',
  '[[ $1 == -e ]] || exit 91',
  'shift',
  'printf "%s\\n" "$*" >> "$FAKE_ROOT/calls"',
  'mode=$(cat "$FAKE_ROOT/mode")',
  'case "$*" in',
  '  get-state)',
  '    if [[ $mode == offline ]]; then echo "error: no devices/emulators found" >&2; exit 19; fi',
  '    echo device ;;',
  '  "logcat -b all -v threadtime")',
  '    echo "EARLY BUFFERED boot event [unknown=opaque]"',
  '    if [[ $mode == broken ]]; then echo "transport disconnected: exact reason [42]" >&2; exit 42; fi',
  '    if [[ $mode == exit127 ]]; then echo "adb: genuine exit [127]" >&2; exit 127; fi',
  '    if [[ $mode == fast-term ]]; then',
  // Ends the instant TERM lands, racing the supervisor's own TERM trap.
  '      trap \'echo "capture interrupted fast raw" >&2; exit 73\' TERM',
  '      sleep 60 & wait $!',
  '    fi',
  '    if [[ $mode == miss-first-term ]]; then',
  // Stands for a process whose first TERM got lost (#1740).
  '      heard=0; trap \'(( heard += 1 ))\' TERM',
  '      while (( heard < 2 )); do sleep 0.1; done',
  '      echo "capture heard TERM twice" >&2; exit 75',
  '    fi',
  '    if [[ $mode == deaf ]]; then',
  '      trap "" TERM; while :; do sleep 0.1; done',
  '    fi',
  '    if [[ $mode == slow-term ]]; then',
  // Outlives the TERM: the supervisor's wait is interrupted first.
  '      trap \'sleep 0.5; echo "capture interrupted slow raw" >&2; exit 74\' TERM',
  '      sleep 60 & wait $!',
  '    fi',
  '    trap \'echo "capture interrupted raw" >&2; exit 73\' TERM',
  '    while :; do sleep 0.1; done ;;',
  '  "shell date -u +%s.%N") echo "1760000000.123456789" ;;',
  '  "shell dumpsys window") echo "focus unknown [raw]" ;;',
  '  "shell dumpsys input") echo "input opaque diagnostic" ;;',
  '  "shell dumpsys window policy") echo "keyguard raw" ;;',
  '  "shell dumpsys activity lastanr") echo "lastanr raw"; echo "unsupported service exact" >&2; exit 27 ;;',
  '  "shell ls -ld /data/anr /sys/kernel/tracing/trace /sys/kernel/debug/tracing/trace") echo "trace permission denied raw" >&2; exit 13 ;;',
  '  "shell getevent -lt") echo "getevent unsupported exact" >&2; exit 14 ;;',
  '  *) echo "unexpected adb command: $*" >&2; exit 92 ;;',
  'esac',
  '',
].join('\n');

async function eventually(fn, label, timeout = 12000) {
  const end = Date.now() + timeout;
  while (Date.now() < end) {
    if (await fn()) return;
    await delay(50);
  }
  assert.fail('timed out: ' + label);
}
async function read(path) {
  try { return await readFile(path, 'utf8'); }
  catch (e) { if (e.code === 'ENOENT') return ''; throw e; }
}
async function fixture(t) {
  const root = await mkdtemp(join(tmpdir(), 'atlas-observer-'));
  const out = join(root, 'job output');
  const adb = join(root, 'fake adb');
  await mkdir(out);
  await writeFile(adb, fake, { mode: 0o700 });
  const mode = value => writeFile(join(root, 'mode'), value);
  await mode('offline');
  const env = { ...process.env, ADB: adb, FAKE_ROOT: root, ANDROID_SERIAL: '' };
  const run = (action, more = {}) =>
    exec('bash', [observer, action, out], { env: { ...env, ...more }, timeout: 20000 });
  t.after(async () => {
    try { await run('stop'); } finally { await rm(root, { recursive: true, force: true }); }
  });
  const status = () => read(join(out, 'observer.log'));
  const raw = () => read(join(out, 'logcat.raw'));
  const errors = () => read(join(out, 'logcat.stderr'));
  const snapshots = async () => {
    const names = (await readdir(out)).filter(n => /^snapshot-.*\.log$/.test(n));
    return (await Promise.all(names.map(n => read(join(out, n))))).join('\n');
  };
  return { root, out, mode, run, status, raw, errors, snapshots };
}

test('detached observer waits for adb, keeps buffered records, reconnects and records raw command failures and clocks', { timeout: 35000 }, async t => {
  const f = await fixture(t);
  await f.run('start'); // execFile must return although the worker remains alive
  await eventually(async () => (await f.status()).includes('exit=19'), 'offline exit');
  assert.match(await read(join(f.out, 'adb-state.stderr')), /error: no devices\/emulators found/);
  await f.mode('broken');
  await eventually(async () => (await f.status()).includes('logcat exit=42'), 'disconnect status');
  assert.match(await f.raw(), /EARLY BUFFERED boot event \[unknown=opaque\]/);
  assert.match(await f.errors(), /transport disconnected: exact reason \[42\]/);
  await f.mode('online');
  await eventually(async () => (await f.raw()).split('EARLY BUFFERED').length >= 3, 'reconnected logcat');
  await eventually(async () => (await f.snapshots()).includes('exit=14'), 'complete initial snapshot');
  const snapshot = await f.snapshots();
  assert.match(snapshot, /host_before=.*\n1760000000\.123456789\n.*host_after=/s);
  for (const raw of ['focus unknown [raw]', 'input opaque diagnostic', 'keyguard raw', 'unsupported service exact', 'trace permission denied raw', 'getevent unsupported exact']) {
    assert.ok(snapshot.includes(raw), raw);
  }
  assert.match(snapshot, /exit=27/);
  assert.match(snapshot, /exit=13/);
  // A process not launched by the observer must survive its stop.
  const unrelated = spawn('sleep', ['60'], { stdio: 'ignore' });
  t.after(() => unrelated.kill());
  await f.run('stop');
  assert.equal(unrelated.exitCode, null);
  assert.equal(unrelated.signalCode, null);
  assert.match(await f.status(), /logcat exit=(73|143)/);
  assert.match(await f.status(), /worker exit=/);
  await f.run('stop');
  assert.match(await f.status(), /already stopped/);
  const calls = await read(join(f.root, 'calls'));
  assert.doesNotMatch(calls, /shell input |logcat -c|reboot|kill-server|settings put/);
});

test('no device: start and stop succeed, retain exact gap and do not claim a capture', { timeout: 20000 }, async t => {
  const f = await fixture(t);
  await f.run('start');
  await eventually(async () => (await f.status()).includes('exit=19'), 'no device');
  await f.run('stop');
  assert.equal(await f.raw(), '');
  assert.match(await f.status(), /gap: adb unavailable/);
  assert.match(await f.status(), /worker exit=/);
  await f.run('stop');
});

test('stale PID identity is never signalled; stop leaves prior shell exit intact', { timeout: 20000 }, async t => {
  const f = await fixture(t);
  const unrelated = spawn('sleep', ['60'], { stdio: 'ignore', detached: true });
  t.after(() => unrelated.kill());
  await writeFile(join(f.out, 'observer.pid'), unrelated.pid + ' 0\n');
  await assert.rejects(f.run('stop'), e => e.code === 1);
  assert.equal(unrelated.exitCode, null);
  assert.equal(unrelated.signalCode, null);
  assert.match(await f.status(), /identity mismatch/);
  await rm(join(f.out, 'observer.pid'));
  const prior = await exec('bash', ['-c', 'false; rc=$?; bash "$1" stop "$2"; exit "$rc"', 'test', observer, f.out]).catch(e => e);
  assert.equal(prior.code, 1);
});

// #1430: Bash loses a background child's status when a trapped TERM interrupts
// wait (the job stays Running and the next wait gives 127 or -1). The observer
// must still record the exact adb exit, keep each raw wait result, never invent one.
async function stopWhileCapturing(f, mode, env) {
  await f.mode(mode);
  await f.run('start', env);
  await eventually(async () => /adb logcat wrapper pid=/.test(await f.status()), 'capture running');
  await eventually(async () => (await f.raw()).includes('EARLY BUFFERED'), 'adb logcat running');
  await f.run('stop');
  return f.status();
}
function assertExactStop(log, exit) {
  const exits = log.match(/logcat exit=\S+/g) ?? [];
  assert.deepEqual(exits, ['logcat exit=' + exit], log);
  assert.match(log, /logcat wait exit=\S+ attempt=1 pid=\d+ completed=\S+ stopping=1/, log);
  assert.doesNotMatch(log, /gap: logcat exit unavailable/, log);
  // 143 = the worker's own wait was interrupted: that is not the exit of the loop it waited for.
  assert.doesNotMatch(log, /supervisors exit .*=143/, log);
  assert.match(log, /worker exit=0/, log);
}
// Runs `name` through a script of ours first, for the observer only: it acts on
// the call that has `when` in its arguments and then does the real work.
async function shim(f, name, when, lines) {
  const bin = join(f.root, 'bin');
  await mkdir(bin);
  await writeFile(join(bin, name), ['#!/usr/bin/env bash', 'if [[ "$*" == *' + when + '* ]]; then', ...lines, 'fi',
    'PATH=${PATH#*:} exec ' + name + ' "$@"', ''].join('\n'), { mode: 0o700 });
  return { PATH: bin + ':' + process.env.PATH };
}

test('child completes during stop: exact exit kept under parallel load, never 127', { timeout: 40000 }, async t => {
  const fixtures = await Promise.all(Array.from({ length: 6 }, () => fixture(t)));
  const logs = await Promise.all(fixtures.map(f => stopWhileCapturing(f, 'fast-term')));
  for (const [i, log] of logs.entries()) {
    assertExactStop(log, 73);
    assert.match(await fixtures[i].errors(), /capture interrupted fast raw/);
  }
});

test('wait interrupted before child completion: keeps waiting and records the late child exit', { timeout: 20000 }, async t => {
  const f = await fixture(t);
  const log = await stopWhileCapturing(f, 'slow-term');
  assertExactStop(log, 74);
  // The supervisor's own trap interrupted its wait before adb ended.
  assert.match(log, /logcat wait exit=1[3-9][0-9] attempt=1 pid=\d+ completed=none stopping=1/, log);
  assert.match(await f.errors(), /capture interrupted slow raw/);
});

test('child completes before stop: a genuine 127 is recorded as such, then reconnect and stop', { timeout: 20000 }, async t => {
  const f = await fixture(t);
  await f.mode('exit127');
  await f.run('start');
  await eventually(async () => (await f.status()).includes('logcat exit=127 attempt=1'), 'genuine 127');
  assert.match(await f.status(), /logcat wait exit=127 attempt=1 pid=(\d+) completed=\1 stopping=0/);
  assert.match(await f.errors(), /adb: genuine exit \[127\]/);
  await f.mode('online');
  await eventually(async () => /logcat begin attempt=[2-9]/.test(await f.status()), 'reconnect');
  await eventually(async () => /adb logcat wrapper pid=/.test((await f.status()).split(/logcat begin attempt=[2-9]/)[1] ?? ''), 'reconnected wrapper');
  await eventually(async () => (await f.raw()).split('EARLY BUFFERED').length >= 3, 'reconnected logcat');
  await f.run('stop');
  const log = await f.status();
  assert.match(log, /logcat exit=73 attempt=[2-9]/, log);
  assert.doesNotMatch(log, /gap: logcat exit unavailable/, log);
});

// #1740: under load `stop` sometimes ran into its 10 s deadline. A signal sent to a
// group reaches only the processes that exist and listen at that moment.
test('a capture that missed the first TERM gets it again and stop succeeds', { timeout: 20000 }, async t => {
  const f = await fixture(t);
  const log = await stopWhileCapturing(f, 'miss-first-term');
  assertExactStop(log, 75);
  assert.match(log, /still running after 1 s; TERM again/, log);
  assert.match(await f.errors(), /capture heard TERM twice/);
});

test('a second TERM while the exit of adb is written: the exit is kept', { timeout: 20000 }, async t => {
  const f = await fixture(t);
  // This mv puts the exit in place; it takes until the second TERM has gone out.
  const env = await shim(f, 'mv', 'logcat.exit.1', [
    '  until grep -q "TERM again" "$FAKE_ROOT/job output/observer.log"; do sleep 0.05; done',
    '  sleep 0.3',
  ]);
  assertExactStop(await stopWhileCapturing(f, 'fast-term', env), 73);
});

test('stop between the last check and the start of a capture: no capture is left behind', { timeout: 20000 }, async t => {
  const f = await fixture(t);
  // The observer runs this rm in exactly that gap. It holds the gap open until
  // the TERM of stop has gone out, then does its work.
  const env = await shim(f, 'rm', 'logcat.exit.1', [
    '  trap "" TERM',
    '  : > "$FAKE_ROOT/in-the-gap"',
    '  until grep -q "stop requested" "$FAKE_ROOT/job output/observer.log"; do sleep 0.05; done',
    '  sleep 0.3',
  ]);
  await f.mode('online');
  await f.run('start', env);
  await eventually(async () => (await readdir(f.root)).includes('in-the-gap'), 'observer in the gap');
  await f.run('stop');
  const log = await f.status();
  assert.match(log, /stop arrived before logcat attempt=1 started/, log);
  assert.match(log, /worker exit=0/, log);
  assert.equal(await f.raw(), '', 'no capture may start after the stop');
});

test('a stop that fails says why: the record and the processes that kept running', { timeout: 30000 }, async t => {
  const f = await fixture(t);
  await f.mode('deaf');
  await f.run('start');
  await eventually(async () => (await f.raw()).includes('EARLY BUFFERED'), 'adb logcat running');
  const failed = await f.run('stop').then(() => null, e => e);
  assert.equal(failed?.code, 1);
  assert.match(failed.stderr, /stop deadline exceeded/);
  assert.match(failed.stderr, /fake adb -e logcat -b all/);
  assert.doesNotMatch(failed.stderr, /start requested/);
  // Killed: nothing is left for the stop at the end of the test.
  await rm(join(f.out, 'observer.pid'));
});

// #1740: once Bash has lost a child's exit, a wait without a pid spins until stop's deadline.
// That loss cannot be forced from outside, so the script may not hold such a wait at all.
test('the observer never waits without naming the process', async () => {
  const script = await readFile(new URL('../../scripts/ci_emulator_startup_observer.sh', import.meta.url), 'utf8');
  const code = script.split('\n').filter(line => !line.trim().startsWith('#')).join('\n');
  assert.doesNotMatch(code, /(?:^|[;&|{(]|\bdo|\bthen)\s*wait\s*(?:[;&|})'\n]|$)/m);
  assert.match(code, /\bwait "\$log_pid"/);
});
