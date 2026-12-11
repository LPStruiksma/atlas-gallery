import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

test('SHARED-C persistent authenticated loopback HTTP integration', () => {
  const script = fileURLToPath(new URL('../../tools/shared_albums_provider/test_provider.py', import.meta.url));
  const result = spawnSync('python3', ['-B', script], {
    stdio: 'inherit',
    timeout: 120_000,
  });
  assert.ifError(result.error);
  assert.equal(result.signal, null, 'Python suite terminated by a signal');
  assert.equal(result.status, 0, 'SHARED-C Python integration suite failed');
});
