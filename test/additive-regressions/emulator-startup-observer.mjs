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
  '    if [[ $mode == exit-* ]]; then',
  '      while [[ ! -e "$FAKE_ROOT/release" ]]; do sleep 0.05; done',
  '      echo "natural child exit ${mode#exit-} raw" >&2; exit "${mode#exit-}"',
  '    fi',
  '    if [[ $mode == gated ]]; then',
  '      while [[ ! -e "$FAKE_ROOT/release" ]]; do sleep 0.05; done',
  '      echo "gated child exit 73 raw" >&2; exit 73',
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
// Inject TERM at the completed-wait boundary without a production hook. The
// underlying wait is real; recording every call also detects a second reap even
// on shells that happen to retain the first status in their background cache.
const waitProbe = [
  'wait() {',
  '  if [[ ${FUNCNAME[1]:-} != capture_loop ]]; then builtin wait "$@"; return $?; fi',
  '  local probe_rc',
  '  printf "%s\\n" "$BASHPID" >> "$FAKE_ROOT/wait-calls"',
  '  builtin wait "$@"',
  '  probe_rc=$?',
  '  if [[ $WAIT_RACE == completed ]]; then kill -TERM "$BASHPID"; fi',
  '  return "$probe_rc"',
  '}',
  '',
].join('\n');

async function fixture(t, waitRace = '') {
  const root = await mkdtemp(join(tmpdir(), 'atlas-observer-'));
  const out = join(root, 'job output');
  const adb = join(root, 'fake adb');
  await mkdir(out);
  await writeFile(adb, fake, { mode: 0o700 });
  const mode = value => writeFile(join(root, 'mode'), value);
  await mode('offline');
  const env = { ...process.env, ADB: adb, FAKE_ROOT: root, ANDROID_SERIAL: '' };
  if (waitRace) {
    env.BASH_ENV = join(root, 'wait-probe');
    env.WAIT_RACE = waitRace;
    await writeFile(env.BASH_ENV, waitProbe);
  }
  const run = action => exec('bash', [observer, action, out], { env, timeout: 20000 });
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

test('TERM after completed wait preserves exact child status and never re-waits', { timeout: 35000 }, async t => {
  for (const code of [73, 143, 127]) {
    const f = await fixture(t, 'completed');
    await f.mode('exit-' + code);
    await f.run('start');
    await writeFile(join(f.root, 'release'), '');
    await eventually(async () => (await read(join(f.out, 'observer.stopped'))).trim() !== '', 'worker terminal record');
    const status = await f.status();
    const child = status.match(/adb logcat pid=(\d+)/)?.[1];
    assert.ok(child, status);
    assert.ok(status.includes('logcat wait exit=' + code + ' attempt=1 pid=' + child + ' completed=' + child), status);
    assert.ok(status.includes('logcat exit=' + code + ' attempt=1 pid=' + child), status);
    assert.equal((await read(join(f.root, 'wait-calls'))).trim().split('\n').length, 1, status);
    assert.match(await f.errors(), new RegExp('natural child exit ' + code + ' raw'));
    await f.run('stop');
  }
});

test('TERM interrupts a pending wait; retain raw wait result, then collect gated child exit', { timeout: 25000 }, async t => {
  const f = await fixture(t, 'interrupted');
  await f.mode('gated');
  await f.run('start');
  let supervisor;
  // The probe writes immediately before the builtin wait. A sleeping
  // supervisor at this boundary is waiting for the still-gated child,
  // not a timed delay chosen to guess when wait started.
  await eventually(async () => {
    supervisor = Number((await read(join(f.root, 'wait-calls'))).trim());
    if (!supervisor) return false;
    const stat = await read('/proc/' + supervisor + '/stat');
    return stat.slice(stat.lastIndexOf(') ') + 2).startsWith('S ');
  }, 'supervisor blocked in wait');
  process.kill(supervisor, 'SIGTERM');
  await eventually(async () => /logcat wait exit=143 attempt=1 pid=\d+ completed=none/.test(await f.status()), 'interrupted wait recorded before child completion');
  await writeFile(join(f.root, 'release'), '');
  await eventually(async () => (await read(join(f.out, 'observer.stopped'))).trim() !== '', 'worker terminal record');
  const status = await f.status();
  const child = status.match(/adb logcat pid=(\d+)/)?.[1];
  assert.ok(child, status);
  assert.ok(status.includes('logcat wait exit=73 attempt=1 pid=' + child + ' completed=' + child), status);
  assert.ok(status.includes('logcat exit=73 attempt=1 pid=' + child), status);
  assert.doesNotMatch(status, /logcat exit=143/);
  assert.match(await f.errors(), /gated child exit 73 raw/);
  assert.equal((await read(join(f.root, 'wait-calls'))).trim().split('\n').length, 2, status);
  await f.run('stop');
});
