import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';

const root = join(dirname(fileURLToPath(import.meta.url)), '..', '..');
const source = readFileSync(join(root,
  'app/src/androidTest/java/nl/atlas/gallery/NavFaceResultsBackJourneyTest.kt'), 'utf8');

test('NAV-1B synthetic results span enough rows to prove a nonzero scroll offset', () => {
  const count = Number(source.match(/for \(i in 1\.\.(\d+)\)/)?.[1]);
  assert.ok(count >= 24, `only ${count} synthetic photos; the results grid may fit without scrolling`);
  assert.match(source, /val variant = \(i - 1\) % 6 \+ 1/,
    'repeat the six valid face patterns rather than extrapolating their dimensions');
  assert.match(source, /performScrollToIndex\(5\)/);
  assert.match(source, /check\(scrolled > 0\)/);
  assert.match(source, /performScrollToNode\(hasTestTag\("atlas-face-results-album"\)\)/,
    'bring the offscreen album action back into view before tapping');
  assert.match(source, /afterPerson == beforePerson/);
  assert.match(source, /performScrollToNode\(hasTestTag\("atlas-face-result-12"\)\)/,
    'move down to a visible result before the photo Back round-trip');
  assert.match(source, /check\(beforePhoto > 0\)/);
  assert.match(source, /afterPhoto == beforePhoto/);
});
