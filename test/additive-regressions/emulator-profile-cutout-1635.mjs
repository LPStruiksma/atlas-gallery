import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, mkdtempSync, rmSync, existsSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawnSync } from 'node:child_process';

// #1635 entries 12-15: the pixel_6 profile overlay (and with it the display
// cutout) must be on before the connected suite starts on every shard.
const shell = readFileSync(new URL('../../scripts/ci_android_upgrade_emulator.sh', import.meta.url), 'utf8');
const start = shell.indexOf('emulator_profile_1635() {');
const end = shell.indexOf('\n}\n', start);
const fn = shell.slice(start, end + 2);

function run(adbBody, env = '') {
  const dir = mkdtempSync(join(tmpdir(), 'atlas-1635-'));
  const r = spawnSync('bash', ['-euo', 'pipefail', '-c', fn + `
SHARD_INDEX=1
${env}
timeout() { shift; "$@"; }
sleep() { :; }
calls=calls.txt
adb() { echo "$*" >> "$calls"; ${adbBody} }
emulator_profile_1635
echo "status=$?"
`], { cwd: dir, encoding: 'utf8' });
  const calls = existsSync(join(dir, 'calls.txt')) ? readFileSync(join(dir, 'calls.txt'), 'utf8') : '';
  const raw = join(dir, 'ui-evidence/diag-1635-profile-shard1.txt');
  const rawText = existsSync(raw) ? readFileSync(raw, 'utf8') : null;
  rmSync(dir, { recursive: true, force: true });
  return { ...r, calls, rawText };
}

const CUT = 'cutout DisplayCutout{insets=Rect(0, 128 - 0, 0) waterfall=x cutoutSpec={M 507,64 a 33,33 Z @left}';

test('runs before the display override and the suite, on every shard', () => {
  assert.ok(start > 0 && end > start);
  assert.ok(shell.includes('emulator_profile_1635\ndisplay_boundary_1354_start\ndisplay_startup_1354 before-set\ns24_display_968 set'));
  assert.doesNotMatch(fn, /SHARD_INDEX" *!= *"1"/, 'must not be limited to shard 1');
  assert.match(fn, /ATLAS_EMULATOR_PROFILE:-pixel_6/);
});

test('enables both profile overlays when the emulator has not yet, then waits for the cutout', () => {
  const r = run(`
    case "$*" in
      "shell cmd overlay list") printf '[ ] com.android.internal.emulation.pixel_6\\n[ ] com.android.systemui.emulation.pixel_6\\n' ;;
      "shell cmd overlay enable"*) : ;;
      "shell dumpsys display") if grep -q 'enable --user 0 com.android.systemui' "$calls"; then echo '${CUT}'; else echo 'cutout DisplayCutout{insets=Rect(0, 0 - 0, 0) cutoutSpec={}'; fi ;;
    esac`);
  assert.equal(r.status, 0, r.stderr);
  assert.match(r.calls, /shell cmd overlay enable --user 0 com\.android\.internal\.emulation\.pixel_6/);
  assert.match(r.calls, /shell cmd overlay enable --user 0 com\.android\.systemui\.emulation\.pixel_6/);
  assert.match(r.stdout, /not enabled .*\[ \] com\.android\.internal\.emulation\.pixel_6/);
  assert.match(r.stdout, /display cutout present .*insets=Rect\(0, 128 - 0, 0\)/);
  assert.equal(r.rawText, null);
});

test('leaves an already enabled profile alone', () => {
  const r = run(`
    case "$*" in
      "shell cmd overlay list") printf '[x] com.android.internal.emulation.pixel_6\\n[x] com.android.systemui.emulation.pixel_6\\n' ;;
      "shell dumpsys display") echo '${CUT}' ;;
    esac`);
  assert.equal(r.status, 0, r.stderr);
  assert.doesNotMatch(r.calls, /overlay enable/);
  assert.match(r.stdout, /already enabled/);
});

test('a cutout that never arrives warns, keeps the full raw state and does not stop the shard', () => {
  const r = run(`
    case "$*" in
      "shell cmd overlay list") echo 'synthetic overlay list without profile' ;;
      "shell cmd overlay enable"*) echo 'Error: Unknown package' >&2; return 3 ;;
      "shell dumpsys display") echo 'synthetic display without cutout spec'; return 5 ;;
    esac`, 'ATLAS_PROFILE_WAIT_S=0');
  assert.equal(r.status, 0, r.stderr);
  assert.match(r.stdout, /status=0/);
  assert.match(r.stdout, /enable --user 0 com\.android\.internal\.emulation\.pixel_6: exit=3 output: Error: Unknown package/);
  assert.match(r.stdout, /::warning::#1635 no display cutout .*exit=5.*diag-1635-profile-shard1\.txt/);
  assert.match(r.rawText, /dumpsys display exit=5[\s\S]*synthetic display without cutout spec[\s\S]*synthetic overlay list without profile/);
});

// Run 48227386441: DisplayManager had the cutout, WindowManager kept an empty
// one through the size override, and every app window saw none.
const wmStart = shell.indexOf('wm_cutout_1635() {');
const wmFn = shell.slice(wmStart, shell.indexOf('\n}\n', wmStart) + 2);

function runWm(adbBody, env = '') {
  const dir = mkdtempSync(join(tmpdir(), 'atlas-1635-wm-'));
  const r = spawnSync('bash', ['-euo', 'pipefail', '-c', wmFn + `
SHARD_INDEX=1
${env}
timeout() { shift; "$@"; }
sleep() { :; }
calls=calls.txt
adb() { echo "$*" >> "$calls"; ${adbBody} }
wm_cutout_1635
echo "status=$?"
`], { cwd: dir, encoding: 'utf8' });
  const calls = existsSync(join(dir, 'calls.txt')) ? readFileSync(join(dir, 'calls.txt'), 'utf8') : '';
  const raw = join(dir, 'ui-evidence/diag-1635-window-shard1.txt');
  const rawText = existsSync(raw) ? readFileSync(raw, 'utf8') : null;
  rmSync(dir, { recursive: true, force: true });
  return { ...r, calls, rawText };
}

test('the suite display override then checks the WindowManager cutout', () => {
  assert.ok(wmStart > 0);
  assert.ok(shell.includes('s24_display_968 set\nwm_cutout_1635\ndisplay_startup_1354 after-set\ngradle :app:connectedDebugAndroidTest'));
});

test('an empty WindowManager cutout is refreshed by cycling the size override', () => {
  const r = runWm(`
    case "$*" in
      "shell dumpsys window displays")
        if grep -q 'wm size 1080x2340' "$calls"; then echo '  mDisplayCutout=DisplayCutout{insets=Rect(0, 125 - 0, 0) waterfall=x}';
        else echo '  mDisplayCutout=DisplayCutout{insets=Rect(0, 0 - 0, 0) waterfall=x}'; fi ;;
    esac`);
  assert.equal(r.status, 0, r.stderr);
  assert.match(r.stdout, /window cutout empty \(read 1, dumpsys window displays exit=0\): mDisplayCutout=DisplayCutout\{insets=Rect\(0, 0 - 0, 0\)/);
  assert.match(r.calls, /shell wm size reset\nshell wm size 1080x2340/);
  assert.match(r.stdout, /window cutout present \(read 2\): .*Rect\(0, 125 - 0, 0\)/);
  assert.equal(r.rawText, null);
});

test('a present WindowManager cutout changes nothing', () => {
  const r = runWm(`
    case "$*" in
      "shell dumpsys window displays") echo '  mDisplayCutout=DisplayCutout{insets=Rect(0, 125 - 0, 0)}' ;;
    esac`);
  assert.equal(r.status, 0, r.stderr);
  assert.doesNotMatch(r.calls, /wm size/);
});

test('a WindowManager cutout that never arrives warns with full dumps and continues', () => {
  const r = runWm(`
    case "$*" in
      "shell dumpsys window displays") echo 'synthetic windows without cutout'; return 4 ;;
      "shell wm size reset") echo 'synthetic wm failure' >&2; return 2 ;;
      "shell dumpsys display") echo 'synthetic display dump' ;;
      "shell cmd overlay list") echo 'synthetic overlay list' ;;
    esac`, 'ATLAS_WM_CUTOUT_ATTEMPTS=2');
  assert.equal(r.status, 0, r.stderr);
  assert.match(r.stdout, /status=0/);
  assert.match(r.stdout, /<no mDisplayCutout line>/);
  assert.match(r.stdout, /wm size reset \+ 1080x2340: exit=2 output: synthetic wm failure/);
  assert.match(r.stdout, /::warning::#1635 WindowManager still has no display cutout after 2 size cycles.*diag-1635-window-shard1\.txt/);
  assert.match(r.rawText, /dumpsys window displays exit=4[\s\S]*synthetic windows without cutout[\s\S]*synthetic display dump[\s\S]*synthetic overlay list/);
});
