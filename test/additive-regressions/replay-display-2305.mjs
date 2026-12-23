import test from 'node:test';
import assert from 'node:assert/strict';
import { copyFileSync, readFileSync, mkdtempSync, rmSync, mkdirSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawnSync } from 'node:child_process';

// #2305: the second run of a failed test must see the display the suite had. On the emulator's
// own 1080x2400 every test that photographs without S24DisplayRule failed again.
const shell = readFileSync(new URL('../../scripts/ci_android_upgrade_emulator.sh', import.meta.url), 'utf8');
const part = (from, to) => {
  const start = shell.indexOf(from), end = shell.indexOf(to, start);
  assert.ok(start >= 0 && end > start, from);
  return shell.slice(start, end + to.length);
};
const display = part('s24_display_968() {', '\n}\n');
const cutout = part('wm_cutout_1635() {', '\n}\n');
const listener = part('LISTENER=', '\n');
const replay = part('retry_summary="ui-evidence/retry-summary.txt"', "# Defer the connected-test failure");

// As `am instrument -r` prints it over adb, with adb's line ends: a.B#c passes, a.D#e fails again.
const status = (cls, name, code) => `INSTRUMENTATION_STATUS: class=${cls}\r
INSTRUMENTATION_STATUS: stream=\r
${cls}:\r
INSTRUMENTATION_STATUS: test=${name}\r
INSTRUMENTATION_STATUS_CODE: ${code}\r
`;
const REPLAY = status('a.B', 'c', 1) + status('a.B', 'c', 0) + status('a.D', 'e', 1) + status('a.D', 'e', -2) +
  'INSTRUMENTATION_RESULT: stream=\r\nFAILURES!!!\r\nTests run: 2,  Failures: 1\r\nINSTRUMENTATION_CODE: -1\r\n';

function run(installStatus) {
  const dir = mkdtempSync(join(tmpdir(), 'atlas-2305-'));
  try {
    mkdirSync(join(dir, 'scripts'));
    writeFileSync(join(dir, 'scripts/ci_android_retry_methods.py'), 'print("a.B#c\\na.D#e")\n');
    copyFileSync(new URL('../../scripts/ci_android_replay_verdicts.py', import.meta.url), join(dir, 'scripts/ci_android_replay_verdicts.py'));
    writeFileSync(join(dir, 'replay.txt'), REPLAY);
    const out = spawnSync('bash', ['-euo', 'pipefail', '-c', display + cutout + listener + `
size=1080x2400
connected_status=1 SHARD_INDEX=1 NEW=new.apk TEST=test.apk RUNNER=r RUNNER_TEMP=.
timeout() { shift; "$@"; }
adb() {
  case "$*" in
    "shell wm size 1080x2340") echo 1080x2340 > size ;;
    "shell wm size reset") echo 1080x2400 > size ;;
    "shell dumpsys window displays") echo "mDisplayCutout=DisplayCutout{insets=Rect(0, 64 - 0, 0)" ;;
    install*) echo "at $(cat size): $*" >> calls; return ${installStatus} ;;
    "shell am instrument"*" -e listener nl.atlas.gallery.testkit.AtlasRunListener "*) echo "at $(cat size): instrument" >> calls; cat replay.txt ;;
  esac
}
echo "$size" > size
: > calls
` + replay + '\necho "end: $(cat size)" >> calls\n'], { cwd: dir, encoding: 'utf8' });
    assert.equal(out.status, 0, out.stdout + out.stderr);
    return {
      calls: readFileSync(join(dir, 'calls'), 'utf8').trim().split('\n'),
      summary: readFileSync(join(dir, 'ui-evidence/retry-summary.txt'), 'utf8'),
    };
  } finally { rmSync(dir, { recursive: true, force: true }); }
}

test('#2305: the second run of a failed test has the display of the suite, and gives it back', () => {
  const { calls, summary } = run(0);
  assert.deepEqual(calls, [
    'at 1080x2340: install -r -g new.apk',
    'at 1080x2340: install -r -g test.apk',
    'at 1080x2340: instrument',
    'end: 1080x2400',
  ]);
  assert.match(summary, /method=a\.B#c replay=pass\n/);
  // Until now one test that failed again made every test of the second try "fail".
  assert.match(summary, /method=a\.D#e replay=fail \(failure\)\n/);
});

test('which tests get a second try, and what it proved: the host tests of both scripts', () => {
  const out = spawnSync('python3', ['-m', 'unittest', 'discover', '-s', 'scripts', '-p', 'test_ci_android_re*.py'],
    { cwd: new URL('../..', import.meta.url), encoding: 'utf8' });
  assert.equal(out.status, 0, out.stdout + out.stderr);
  assert.match(out.stderr, /Ran \d+ tests/);
});

test('#2305: the display is also given back when the apps cannot be installed again', () => {
  const { calls, summary } = run(1);
  assert.deepEqual(calls, ['at 1080x2340: install -r -g new.apk', 'end: 1080x2400']);
  assert.match(summary, /reinstall failed \(exit 1\)/);
  assert.match(summary, /method=a\.B#c replay=fail \(did not start\)\n/);
});
