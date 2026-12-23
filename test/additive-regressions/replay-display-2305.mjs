import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, mkdtempSync, rmSync, mkdirSync, writeFileSync } from 'node:fs';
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

function run(installStatus) {
  const dir = mkdtempSync(join(tmpdir(), 'atlas-2305-'));
  try {
    mkdirSync(join(dir, 'scripts'));
    writeFileSync(join(dir, 'scripts/ci_android_retry_methods.py'), 'print("a.B#c")\n');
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
    "shell am instrument"*" -e listener nl.atlas.gallery.testkit.AtlasRunListener "*) echo "at $(cat size): instrument" >> calls; echo "OK (1 test)" ;;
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
  assert.match(summary, /method=a\.B#c replay=pass/);
});

test('#2305: the display is also given back when the apps cannot be installed again', () => {
  const { calls, summary } = run(1);
  assert.deepEqual(calls, ['at 1080x2340: install -r -g new.apk', 'end: 1080x2400']);
  assert.match(summary, /reinstall failed \(exit 1\)/);
  assert.match(summary, /replay=fail/);
});
