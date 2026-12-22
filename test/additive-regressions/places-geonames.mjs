import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

test('PLACES-0 synthetic nearest-place and translated-label regressions', () => {
  const script = fileURLToPath(new URL('../../tools/places_geonames/test_places_geonames.py', import.meta.url));
  const result = spawnSync('python3', [script], { encoding: 'utf8' });
  assert.equal(result.status, 0, [result.error?.stack, result.signal, result.stdout, result.stderr].filter(Boolean).join('\n'));
});
