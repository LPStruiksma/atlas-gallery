import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

// SHARED-I: the decoder, derivatives and worker isolation, in a disposable virtual environment.
test('SHARED-I decoder suite with the pinned, hash-checked packages', { timeout: 280_000 }, () => {
  const dir = fileURLToPath(new URL('../../tools/shared_albums_provider/', import.meta.url));
  const venv = mkdtempSync(join(tmpdir(), 'shared-albums-decoder-'));
  const py = join(venv, 'bin', 'python');
  const started = Date.now();
  const run = (args, label) => {
    const result = spawnSync(args[0], args.slice(1), { cwd: dir, encoding: 'utf8', timeout: 240_000 });
    process.stdout.write(result.stdout ?? '');
    process.stderr.write(result.stderr ?? '');
    assert.ifError(result.error);
    assert.equal(result.signal, null, label + ' terminated by a signal');
    assert.equal(result.status, 0, label + ' failed:\n' + (result.stdout ?? '') + (result.stderr ?? ''));
  };
  try {
    run(['python3', '-m', 'venv', venv], 'creating the virtual environment');
    // pip prints its own reasons on failure; run() shows them and fails the test.
    run([py, '-m', 'pip', 'install', '--require-hashes', '--no-deps', '--only-binary=:all:',
      '-r', 'requirements-decoder-test.txt'], 'installing the pinned decoder requirements');
    console.log('SHARED-I install seconds:', (Date.now() - started) / 1000);
    run([py, '-B', 'test_decoder.py'], 'test_decoder.py');
    console.log('SHARED-I total seconds:', (Date.now() - started) / 1000);
  } finally {
    rmSync(venv, { recursive: true, force: true });
  }
});
