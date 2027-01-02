import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { chmodSync, mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

// #2740: a crash of the emulator's launcher is not a crash of Atlas.
const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const script = readFileSync(resolve(root, 'scripts/ci_android_upgrade_emulator.sh'), 'utf8');
const helper = script.match(/\natlas_crashed\(\) \{\n[\s\S]*?\n\}\n/);
assert.ok(helper, '#2740 atlas_crashed must exist');
for (const said of ['#31 visual index relaunch emitted a process crash', '#43 the worker process crashed']) {
  assert.ok(script.includes(`  if atlas_crashed; then\n    echo "::error::${said}"; exit 1\n  fi\n`), `${said} asks whose crash it was`);
}

// The first line is of run 53294851383; Android writes the others right after it.
const crash = (pid, name, process, error) => [
  `FATAL EXCEPTION: ${name}`, `Process: ${process}, PID: ${pid}`, error, `\tat java.lang.Object.wait(Native Method)`,
].map((line) => `01-02 12:40:14.690  ${pid}  1298 E AndroidRuntime: ${line}\n`).join('');
const launcher = crash(1289, 'FinalizerWatchdogDaemon', 'com.android.launcher3',
  'java.util.concurrent.TimeoutException: android.view.SurfaceControl.finalize() timed out after 10 seconds');
const atlas = (process = 'nl.atlas.gallery') => crash(4321, 'main', process, 'java.lang.IllegalStateException: nl.atlas.gallery');

const dir = mkdtempSync(join(tmpdir(), 'atlas-2740-'));
const ask = (recorded, status = 0) => {
  writeFileSync(join(dir, 'log.txt'), recorded);
  writeFileSync(join(dir, 'adb'), `#!/bin/sh\ncat "${join(dir, 'log.txt')}"\nexit ${status}\n`);
  chmodSync(join(dir, 'adb'), 0o755);
  const run = spawnSync('bash', ['-c', `set -euo pipefail\n${helper[0]}\nif atlas_crashed; then echo CRASHED; else echo FINE; fi`],
    { encoding: 'utf8', env: { ...process.env, PATH: `${dir}:${process.env.PATH}` } });
  assert.equal(run.status, 0, run.stderr);
  assert.ok(run.stdout.includes(recorded), 'everything recorded is in the log of the job');
  return run.stdout.trim().split('\n').at(-1);
};
assert.equal(ask(''), 'FINE');
assert.equal(ask(launcher), 'FINE', 'the launcher alone');
assert.equal(ask(atlas()), 'CRASHED');
assert.equal(ask(atlas('nl.atlas.gallery.test')), 'CRASHED', 'its tests');
assert.equal(ask(launcher + atlas()), 'CRASHED', 'Atlas right after the launcher');
assert.equal(ask(atlas() + launcher.repeat(200)), 'CRASHED', 'Atlas long before the launcher');
assert.equal(ask(launcher.replaceAll('TimeoutException', 'nl.atlas.gallery.TimeoutException')), 'FINE', 'Atlas named in the crash of another app');
assert.equal(ask('', 1), 'FINE', 'a log that cannot be read is no crash');
