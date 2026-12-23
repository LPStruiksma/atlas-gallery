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
const BUILD = 'gradle :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --stacktrace';

test('#2278: one job compiles the apps, and no emulator starts when they do not compile', () => {
  const build = job('emulator-build');
  assert.ok(build.includes(BUILD));
  assert.match(build, /outputs\.main_merge != 'true'/);
  assert.doesNotMatch(build, /emulator-runner|: write|secrets\./);
  assert.match(job('emulator-ui-shard'), /if: .*needs\.emulator-build\.result == 'success'/);
  assert.match(job('emulator-upgrade'), /if: .*needs\.emulator-build\.result != 'failure'/);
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
  assert.ok(script.split('\n').some(line => line.trim() === BUILD));
  assert.match(readFileSync(new URL('../../gradle.properties', import.meta.url), 'utf8'), /^org\.gradle\.caching=true$/m);
});

test('#2278: only new, small cache entries are handed over', () => {
  const dir = mkdtempSync(join(tmpdir(), 'atlas-2278-'));
  try {
    const cache = join(dir, 'gradle/caches/build-cache-1');
    mkdirSync(cache, { recursive: true });
    const entry = (name, seconds, size = 10) => {
      writeFileSync(join(cache, name), 'x'.repeat(10));
      if (size > 10) truncateSync(join(cache, name), size);
      utimesSync(join(cache, name), seconds, seconds);
    };
    writeFileSync(join(dir, 'build-start'), '');
    utimesSync(join(dir, 'build-start'), 1000, 1000);
    entry('a'.repeat(32), 900);                       // came with the restored cache
    entry('b'.repeat(32), 1100);                      // made by this build
    entry('c'.repeat(32), 1100, 377 * 1024 * 1024);   // the packed model files
    entry('gc.properties', 1100);
    const run = spawnSync('bash', ['-c', runBlock(step(job('emulator-build'), 'Collect the new Gradle build cache entries'))],
      { encoding: 'utf8', env: { ...process.env, RUNNER_TEMP: dir, GRADLE_USER_HOME: join(dir, 'gradle') } });
    assert.equal(run.status, 0, run.stderr);
    assert.deepEqual(readdirSync(join(dir, 'build-cache')), ['b'.repeat(32)]);
    assert.match(run.stdout, /Build cache entries: 1, /);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});
