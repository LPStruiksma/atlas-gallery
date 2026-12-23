import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, mkdtempSync, rmSync, mkdirSync, writeFileSync, readdirSync, utimesSync, truncateSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawnSync } from 'node:child_process';

// #2278: the test apps are compiled once per run; every emulator loads Gradle's cache entries.
const wf = readFileSync(new URL('../../.github/workflows/build-apk.yml', import.meta.url), 'utf8');
const script = readFileSync(new URL('../../scripts/ci_android_upgrade_emulator.sh', import.meta.url), 'utf8');
const job = name => wf.match(new RegExp(`\\n  ${name}:\\n(?:(?!  [a-z-]+:\\n).*\\n)+`))[0];
const step = (from, name) => {
  const start = from.indexOf(`      - name: ${name}\n`);
  assert.ok(start >= 0, name);
  const next = from.indexOf('\n      - ', start + 1);
  return from.slice(start, next < 0 ? from.length : next + 1);
};
const runBlock = text => text.split('run: |\n')[1].split('\n')
  .filter(line => line.startsWith('          ') || !line.trim()).map(line => line.slice(10)).join('\n');
const TASKS = ':app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --stacktrace';

test('#2278: one job compiles the apps, and no emulator starts when they do not compile', () => {
  const build = job('emulator-build');
  assert.ok(build.includes(TASKS));
  // #377: one refused download here would stop all five emulators.
  const [mirror, ...retries] = [/scripts\/ci\/central-mirror\.init\.gradle/, /-Dorg\.gradle\.internal\.network\.retry\.max\.attempts=\d+/,
    /-Dorg\.gradle\.internal\.network\.retry\.initial\.backOff=\d+/];
  assert.match(build, mirror);
  for (const retry of retries) assert.equal(build.match(retry)?.[0], script.match(retry)[0]);
  assert.match(build, /outputs\.main_merge != 'true'/);
  assert.doesNotMatch(build, /emulator-runner|: write|secrets\./);
  assert.match(job('emulator-ui-shard'), /if: .*needs\.emulator-build\.result == 'success'/);
  assert.match(job('emulator-upgrade'), /if: .*\(needs\.emulator-build\.result == 'success' \|\| needs\.emulator-build\.result == 'skipped'\)/);
  assert.match(job('emulator-ui'), /\[\[ "\$APPS_RESULT" == "success" \]\] \|\| \{ echo "::error::/);
});

test('#2278: every emulator job loads the entries after Gradle is set up, and can still compile alone', () => {
  for (const name of ['emulator-ui-shard', 'emulator-upgrade']) {
    const text = job(name);
    const load = step(text, 'Load the test apps emulator-build compiled');
    assert.match(load, /continue-on-error: true/);
    assert.match(load, /name: ATLAS-emulator-build-cache\n\s+path: ~\/\.gradle\/caches\/build-cache-1/);
    assert.ok(text.indexOf('gradle/actions/setup-gradle@v4') < text.indexOf(load));
    assert.ok(text.indexOf(load) < text.indexOf('reactivecircus/android-emulator-runner@v2'));
  }
  // The script asks Gradle for the same apps as before; Gradle decides what it can take over.
  assert.ok(script.split('\n').some(line => line.trim() === `gradle ${TASKS}`));
  assert.match(readFileSync(new URL('../../gradle.properties', import.meta.url), 'utf8'), /^org\.gradle\.caching=true$/m);
});

test('#2278: every small cache entry is handed over, also what this build took from a restored cache', () => {
  const dir = mkdtempSync(join(tmpdir(), 'atlas-2278-'));
  try {
    const cache = join(dir, 'gradle/caches/build-cache-1');
    mkdirSync(cache, { recursive: true });
    const entry = (name, size = 10) => {
      writeFileSync(join(cache, name), 'x'.repeat(10));
      truncateSync(join(cache, name), size);
    };
    entry('a'.repeat(32));
    entry('b'.repeat(32), 63 * 1024 * 1024);
    entry('c'.repeat(32), 377 * 1024 * 1024);   // the packed model files
    entry('gc.properties');
    utimesSync(join(cache, 'a'.repeat(32)), 900, 900);   // restored, not made by this build
    const run = spawnSync('bash', ['-c', runBlock(step(job('emulator-build'), 'Collect the Gradle build cache entries'))],
      { encoding: 'utf8', env: { ...process.env, RUNNER_TEMP: dir, GRADLE_USER_HOME: join(dir, 'gradle') } });
    assert.equal(run.status, 0, run.stderr);
    assert.deepEqual(readdirSync(join(dir, 'build-cache')), ['a'.repeat(32), 'b'.repeat(32)]);
    assert.match(run.stdout, /Build cache entries: 2, /);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});
