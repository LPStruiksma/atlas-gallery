import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

for (const [name, path] of [
  ['PLACES-0 synthetic nearest-place and translated-label regressions', 'places_geonames/test_places_geonames.py'],
  ['PLACES-1 synthetic hole, exclave and border containment regressions', 'places_boundaries/test_places_boundaries.py'],
]) {
  test(name, () => {
    const script = fileURLToPath(new URL(`../../tools/${path}`, import.meta.url));
    const result = spawnSync('python3', [script], { encoding: 'utf8' });
    assert.equal(result.status, 0, [result.error?.stack, result.signal, result.stdout, result.stderr].filter(Boolean).join('\n'));
  });
}
