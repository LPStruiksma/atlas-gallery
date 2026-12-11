import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawnSync } from 'node:child_process';

const read = path => readFileSync(new URL('../../' + path, import.meta.url), 'utf8');
test('shard 1 registers a per-test display observer and retains its stream outside logcat', () => {
  const shell = read('scripts/ci_android_upgrade_emulator.sh');
  assert.match(shell, /-Pandroid\.testInstrumentationRunnerArguments\.listener="\$LISTENER,nl\.atlas\.gallery\.ShardDisplayBoundaryListener"/);
  assert.match(shell, /SHARD_INDEX.*==.*"1".*SHARD_COUNT.*==.*"1"/);
  assert.ok(shell.indexOf('display_boundary_1354_start\ndisplay_startup_1354 before-set\ns24_display_968 set') > 0);
  assert.ok(shell.indexOf('display_boundary_1354_stop\ns24_display_968 reset') > 0);
  assert.match(shell, /ui-evidence\/diag-1354-display-shard/);
  assert.match(shell, /adb logcat -v threadtime -s ATLAS_DISPLAY_BOUNDARY:V/);
  assert.match(shell, /wait "\$display_boundary_pid".*\|\|/);
});
test('display listener records both boundaries without changing device state or swallowing read errors', () => {
  const listener = read('app/src/androidTest/java/nl/atlas/gallery/ShardDisplayBoundaryListener.kt');
  assert.match(listener, /testStarted\(description: Description\).*snapshot\("start", description\)/s);
  assert.match(listener, /testFinished\(description: Description\).*snapshot\("end", description\)/s);
  for (const field of ['rotation', 'realSize', 'displayCutout', 'currentWindowMetrics', 'boundingRects', 'userRotation', 'uptimeMillis']) {
    assert.ok(listener.includes(field), field);
  }
  assert.match(listener, /Log\.w\(TAG,.*error\)/s);
  assert.doesNotMatch(listener, /setRotation|wm size (?:reset|[0-9])|wm density (?:reset|[0-9])|Thread\.sleep|SystemClock\.sleep/);
});

test('startup diagnostics bracket the unchanged host override and preserve all read results', () => {
  const shell = read('scripts/ci_android_upgrade_emulator.sh');
  assert.ok(shell.includes('display_startup_1354 before-set\ns24_display_968 set\nwm_cutout_1635\ndisplay_startup_1354 after-set\ngradle :app:connectedDebugAndroidTest'));
  assert.match(shell, /adb shell wm size 1080x2340 && adb shell wm density 450/);
  const start = shell.indexOf('display_startup_1354() {');
  const end = shell.indexOf('\n}\n', start);
  assert.ok(start >= 0 && end > start);
  const fn = shell.slice(start, end + 2);
  const dir = mkdtempSync(join(tmpdir(), 'atlas-1354-startup-'));
  try {
    const run = spawnSync('bash', ['-euo', 'pipefail', '-c', fn + `
SHARD_INDEX=1
SHARD_COUNT=2
timeout() { shift; "$@"; }
adb() {
  printf 'stdout: %s\\n' "$*"
  if [[ "$*" == "shell dumpsys display" ]]; then
    echo 'stderr: synthetic read failure' >&2
    return 7
  fi
}
display_startup_1354 before-set
display_startup_1354 after-set
SHARD_INDEX=0
display_startup_1354 ignored-shard
`], { cwd: dir, encoding: 'utf8' });
    assert.equal(run.status, 0, run.stderr);
    const output = readFileSync(join(dir, 'ui-evidence/diag-1354-startup-shard1.txt'), 'utf8');
    for (const phase of ['before-set', 'after-set']) assert.ok(output.includes('phase=' + phase));
    for (const command of ['wm size', 'wm density', 'cmd overlay list', 'dumpsys display', 'dumpsys window displays', 'settings get system user_rotation', 'settings get system accelerometer_rotation', 'cat /proc/uptime']) {
      assert.equal(output.split('stdout: shell ' + command + '\n').length - 1 >= 2, true, command);
    }
    assert.equal(output.split('stderr: synthetic read failure\n').length - 1, 2);
    assert.equal(output.split('exit=7\n').length - 1, 2);
    assert.match(output, /host_start=/);
    assert.match(output, /host_end=/);
    assert.doesNotMatch(output, /ignored-shard/);
    assert.throws(() => readFileSync(join(dir, 'ui-evidence/diag-1354-startup-shard0.txt')));
  } finally { rmSync(dir, { recursive: true, force: true }); }
});
test('first instrumentation start captures shell sources once with raw chunk framing', () => {
  const listener = read('app/src/androidTest/java/nl/atlas/gallery/ShardDisplayBoundaryListener.kt');
  assert.match(listener, /phase == "start" && !startupCaptured/);
  assert.match(listener, /startupCaptured = true/);
  assert.match(listener, /executeShellCommandRw\("sh"\)/);
  for (const command of ['wm size', 'wm density', 'cmd overlay list', 'dumpsys display', 'dumpsys window displays', 'settings get system user_rotation', 'settings get system accelerometer_rotation', 'cat /proc/uptime']) assert.ok(listener.includes(command), command);
  assert.match(listener, /2>&1/);
  assert.match(listener, /__ATLAS_EXIT_STATUS__/);
  assert.match(listener, /Base64\.NO_WRAP/);
  assert.match(listener, /startupChunk=/);
  assert.match(listener, /startupBytes=/);
  assert.match(listener, /elapsedRealtime/);
});
