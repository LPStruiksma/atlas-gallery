// #2086: the splash phase of ci_android_upgrade_emulator.sh, run here as it stands in the script
// against a stand-in `adb`. No emulator. The stand-in shows the splash for 700 ms after a launch.
import test from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { chmodSync, existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const script = readFileSync(fileURLToPath(new URL('../../scripts/ci_android_upgrade_emulator.sh', import.meta.url)), 'utf8');
const start = script.indexOf('lapis_cold_start_splash_986()');
const end = script.indexOf('\n}\n\nif [[ "${ATLAS_SYNTHETIC_MISMATCH', start) + 2;
assert.ok(start >= 0 && end > start, 'the splash phase is in the script');

const ADB = `#!/usr/bin/env python3
import os, struct, sys, time, zlib
state = os.environ['FAKE_STATE']
args = [a for a in sys.argv[1:] if a not in ('shell', 'exec-out')]
def path(name): return os.path.join(state, name)
def png(rgb, centre):
    w, h = 120, 240
    rows = b''.join(b'\\0' + b''.join(bytes(centre if abs(x - 60) < 16 and abs(y - 120) < 16 else rgb)
        for x in range(w)) for y in range(h))
    chunk = lambda k, d: struct.pack('>I', len(d)) + k + d + struct.pack('>I', zlib.crc32(k + d))
    return (b'\\x89PNG\\r\\n\\x1a\\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 2, 0, 0, 0))
        + chunk(b'IDAT', zlib.compress(rows)) + chunk(b'IEND', b''))
def since_launch():
    try: return time.time() - os.path.getmtime(path('launched'))
    except OSError: return None
left = os.path.exists(path('left'))
if args[0] == 'screencap':
    if not os.path.exists(path('warm')):
        open(path('warm'), 'w').close(); time.sleep(1.5)
    t = since_launch()
    if left or t is None or t > .7: sys.stdout.buffer.write(png((251, 251, 248), (255, 255, 255)))
    else: sys.stdout.buffer.write(png((38, 57, 201), (255, 255, 255)))
elif args[:2] == ['am', 'start']:
    if left: open(path('covered'), 'w').close()
    open(path('launched'), 'w').close(); time.sleep(.7); print('Status: ok\\nLaunchState: COLD')
elif args[:2] == ['am', 'force-stop']:
    target = path('left') if args[2] == 'nl.atlas.gallery.test' else path('launched')
    if os.path.exists(target): os.remove(target)
elif args[0] == 'dumpsys':
    if left and os.environ.get('FAKE_LEAVES_ON_ITS_OWN'):
        with open(path('left'), 'a') as f: f.write('.')
        if os.path.getsize(path('left')) > 6: os.remove(path('left'))
    if os.environ.get('FAKE_OLD_ANR'):
        print('WINDOW MANAGER LAST ANR (dumpsys window lastanr)\\n  ANR time: Dec 23, 2026 5:04:03 AM')
        print('  Window #0 Window{bb04335 u0 Splash Screen nl.atlas.gallery}:\\nLast ANR continued')
        print('WINDOW MANAGER DISPLAY CONTENTS (dumpsys window displays)')
        print('  mCurrentFocus=Window{c u0 Application Not Responding: com.android.launcher3}')
    print('WINDOW MANAGER POLICY STATE (dumpsys window policy)')
    if left: print('  mTopFullscreenOpaqueWindowState=Window{4f18a18 u0 Splash Screen nl.atlas.gallery.test}')
    print('  mCurrentFocus=Window{a u0 com.android.launcher3/.QuickstepLauncher}')
    print('  mFocusedApp=ActivityRecord{b u0 com.android.launcher3/.QuickstepLauncher t7}')
elif args[:2] == ['wm', 'density']: print('Physical density: 160')
elif args[:3] == ['cmd', 'uimode', 'night']: print('Night mode: no')
`;

function splashPhase({ left = false, slowFirst = false, env = {}, edit = (s) => s } = {}) {
  const dir = mkdtempSync(join(tmpdir(), 'atlas-splash-'));
  try {
    const [bin, state] = ['bin', 'state'].map((d) => join(dir, d));
    mkdirSync(bin); mkdirSync(state); mkdirSync(join(dir, 'tmp'));
    writeFileSync(join(bin, 'adb'), ADB); chmodSync(join(bin, 'adb'), 0o755);
    if (left) writeFileSync(join(state, 'left'), '');
    if (!slowFirst) writeFileSync(join(state, 'warm'), '');
    // One launch instead of six; the frames stay in this test's own folder.
    const phase = edit(script.slice(start, end)).replaceAll('/tmp/', `${dir}/tmp/`)
      .replace('for theme in light dark', 'for theme in light').replace('for launch in 1 2 3', 'for launch in 1');
    const r = spawnSync('bash', ['-c',
      `set -euo pipefail\nNEW=new.apk\ndiag_full_1110() { :; }\n${phase}\nlapis_cold_start_splash_986`],
      { cwd: dir, encoding: 'utf8', timeout: 60_000,
        env: { ...process.env, ...env, FAKE_STATE: state, PATH: `${bin}:${process.env.PATH}` } });
    assert.ifError(r.error);
    const diag = join(dir, 'ui-evidence/diag-997-splash-light-1.txt');
    return { status: r.status, out: r.stdout + r.stderr, covered: existsSync(join(state, 'covered')),
      diag: existsSync(diag) ? readFileSync(diag, 'utf8') : '' };
  } finally { rmSync(dir, { recursive: true, force: true }); }
}

test('a first screencap slower than the whole cold start does not miss the splash', () => {
  const r = splashPhase({ slowFirst: true });
  assert.equal(r.status, 0, r.out);
  assert.match(r.out, /PASS: U2 splash light launch 1\/3/);
  assert.match(r.diag, /captured_ms_after_launch=1:-?\d+ 2:-?\d+ 3:/);
});

test('the empty activity of the earlier instrumentation is gone before the launch', () => {
  const r = splashPhase({ left: true });
  assert.equal(r.status, 0, r.out);
  assert.equal(r.covered, false);
});

test('a starting window that is still shown is waited for', () => {
  const r = splashPhase({ left: true, env: { FAKE_LEAVES_ON_ITS_OWN: '1' },
    edit: (s) => s.replace('  adb shell am force-stop "$pkg.test"\n', '') });
  assert.equal(r.status, 0, r.out);
  assert.equal(r.covered, false);
});

test('the windows of an earlier ANR, which Android keeps for two hours, are not on the screen', () => {
  const r = splashPhase({ env: { FAKE_OLD_ANR: '1' } });
  assert.equal(r.status, 0, r.out);
});
