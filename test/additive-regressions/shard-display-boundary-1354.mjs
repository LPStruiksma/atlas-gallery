import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = path => readFileSync(new URL('../../' + path, import.meta.url), 'utf8');
test('shard 1 registers a per-test display observer and retains its stream outside logcat', () => {
  const shell = read('scripts/ci_android_upgrade_emulator.sh');
  assert.match(shell, /-Pandroid\.testInstrumentationRunnerArguments\.listener=nl\.atlas\.gallery\.ShardDisplayBoundaryListener/);
  assert.match(shell, /SHARD_INDEX.*==.*"1".*SHARD_COUNT.*==.*"1"/);
  assert.ok(shell.indexOf('display_boundary_1354_start\ns24_display_968 set') > 0);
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
  assert.doesNotMatch(listener, /setRotation|wm size|wm density|Thread\.sleep|SystemClock\.sleep/);
});
