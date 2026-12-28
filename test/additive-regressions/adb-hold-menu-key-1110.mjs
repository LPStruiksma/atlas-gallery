import test from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const menu = ['-s', 'emulator-5556', 'shell', 'input', 'keyevent', '82'];
const probe = '-s emulator-5556 shell dumpsys window';
const ready = '  mCurrentFocus=Window{abc u0 com.android.launcher3/.QuickstepLauncher}';

function setup(t, cached = true, blocked = false) {
  const home = mkdtempSync(join(tmpdir(), 'menu-1110-'));
  t.after(() => rmSync(home, { recursive: true, force: true }));
  const bin = join(home, 'cmdline-tools/latest/bin');
  const wrapper = join(bin, 'adb');
  const platform = join(home, 'platform-tools');
  const image = join(home, 'system-images/android-35/default/x86_64');
  const env = { ...process.env, ANDROID_HOME: home, PATH: `${bin}:${platform}:${process.env.PATH}` };
  mkdirSync(bin, { recursive: true });
  mkdirSync(platform);
  if (blocked) mkdirSync(wrapper);
  const install = `mkdir -p "${image}"
touch "${image}/package.xml"
echo img > "${image}/system.img"`;
  writeFileSync(join(bin, 'sdkmanager'), '#!/bin/bash\n' + install, { mode: 0o755 });
  if (cached) spawnSync('bash', ['-c', install]);
  writeFileSync(join(platform, 'adb'), `#!/bin/bash
cd "$ANDROID_HOME"
echo "$*" >> calls
if [[ "$*" == "${probe}" ]]; then
  n=$(wc -l < calls)
  # Run an observer call while the first probe is still in flight.
  if [[ $n == 1 && -f observe ]]; then
    printf payload | adb -e get-state > observer.out 2> observer.err
    echo "$?" > observer.status
  fi
  if [[ -f fail-$n ]]; then
    echo 'partial dump'
    echo 'adb: device offline' >&2
    exit 17
  fi
  if [[ -f state-$n ]]; then cat "state-$n"
  elif [[ -f stalled ]]; then cat stalled
  else echo '${ready}'; fi
  exit 0
fi
printf '<%s>' "$@"
head -c 7
echo diagnostic >&2
exit 23
`, { mode: 0o755 });
  const result = spawnSync('bash', ['scripts/ci_install_emulator_image.sh'], { env, encoding: 'utf8' });
  assert.equal(result.status, 0, result.stderr);
  assert.match(result.stdout, cached ? /already installed/ : /installed \(attempt 1/);
  if (!blocked) assert.ok(existsSync(wrapper), 'installed adb wrapper');
  const run = (args = menu) => spawnSync('adb', args, { env, input: 'payload', encoding: 'utf8', timeout: 6000 });
  const calls = () => readFileSync(join(home, 'calls'), 'utf8').trimEnd().split('\n');
  return { home, wrapper, run, calls, result };
}

function checkKey(result) {
  assert.equal(result.status, 23, result.stderr);
  assert.equal(result.stdout, '<-s><emulator-5556><shell><input><keyevent><82>payload');
  assert.match(result.stderr, /MENU.*waited \d+s/);
  assert.match(result.stderr, /diagnostic/);
}

test('fresh install, launcher already focused, forward MENU once and remove wrapper', t => {
  const { run, calls, wrapper } = setup(t, false);
  checkKey(run());
  assert.deepEqual(calls(), [probe, menu.join(' ')]);
  assert.ok(!existsSync(wrapper));
});

test('cached image, wait for actual launcher focus while observer runs independently', t => {
  const { home, run, calls } = setup(t);
  writeFileSync(join(home, 'observe'), '');
  writeFileSync(join(home, 'state-1'), 'mCurrentFocus=null\nmFocusedApp=com.android.launcher3/.Launcher');
  writeFileSync(join(home, 'state-3'), 'mCurrentFocus=Window{a u0 Application Not Responding: com.android.launcher3}');
  checkKey(run());
  assert.equal(readFileSync(join(home, 'observer.status'), 'utf8'), '23\n');
  assert.equal(readFileSync(join(home, 'observer.out'), 'utf8'), '<-e><get-state>payload');
  assert.equal(readFileSync(join(home, 'observer.err'), 'utf8'), 'diagnostic\n');
  assert.deepEqual(calls(), [probe, '-e get-state', probe, probe, menu.join(' ')]);
});

test('failed read preserves both streams and status, then retries', t => {
  const { home, run, calls } = setup(t);
  writeFileSync(join(home, 'fail-1'), '');
  const result = run();
  checkKey(result);
  assert.match(result.stderr, /partial dump/);
  assert.match(result.stderr, /adb: device offline/);
  assert.match(result.stderr, /exit=17/);
  assert.deepEqual(calls(), [probe, probe, menu.join(' ')]);
});

test('deadline forwards MENU with the last focus state', t => {
  const { home, run, wrapper, calls } = setup(t);
  const script = readFileSync(wrapper, 'utf8');
  assert.match(script, /limit=90\b/);
  writeFileSync(wrapper, script.replace('limit=90', 'limit=1'));
  const focus = 'mCurrentFocus=Window{a u0 com.android.settings/.FallbackHome}';
  writeFileSync(join(home, 'stalled'), focus);
  const result = run();
  checkKey(result);
  assert.ok(result.stderr.includes(focus), result.stderr);
  assert.equal(calls().at(-1), menu.join(' '));
  assert.ok(!existsSync(wrapper));
});

test('other calls preserve argument boundaries, streams, status and wrapper', t => {
  const { run, wrapper } = setup(t);
  for (const args of [[], [...menu, ''], [...menu.slice(0, -1), '83'],
    ['-s', 'emulator-x', ...menu.slice(2)], ['-s', menu[1], 'shell', 'input keyevent 82']]) {
    const result = run(args);
    assert.equal(result.status, 23);
    assert.equal(result.stdout, '<' + args.join('><') + '>payload');
    assert.equal(result.stderr, 'diagnostic\n');
    assert.ok(existsSync(wrapper));
  }
});

test('install failure warns with the original error and leaves image setup successful', t => {
  const { result } = setup(t, true, true);
  assert.match(result.stderr, /::warning::.*adb.*directory/i);
});
