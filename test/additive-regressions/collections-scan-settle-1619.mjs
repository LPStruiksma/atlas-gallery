import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const source = readFileSync(new URL('../../app/src/androidTest/java/nl/atlas/gallery/featurecollections/CollectionsRuntimeJourneyTest.kt', import.meta.url), 'utf8');
const settledStart = source.indexOf('private suspend fun settledLoad(');
const settledEnd = source.indexOf('private fun evidence(', settledStart);
assert.ok(settledStart >= 0, 'test-only suspending settledLoad function must exist');
assert.ok(settledEnd > settledStart, 'settledLoad must precede evidence function');
const settled = source.slice(settledStart, settledEnd);

test('#1619: all three stages use the same test-only settled snapshot load', () => {
  assert.equal((source.match(/= settledLoad\(repository\)/g) || []).length, 3);
  assert.match(settled, /catch \(changed: GalleryProviderSnapshotChanged\)/);
  assert.match(settled, /Log\.i\("ATLAS_COLLECTIONS", "scan refused attempt=\$\{attempt \+ 1\}: \$changed", changed\)/);
});

test('#1619: retries allow MediaProvider writes to settle, are bounded, and do not weaken the product guard', () => {
  assert.match(settled, /repeat\(SCAN_RETRIES\) \{ attempt ->/);
  assert.match(settled, /if \(attempt < SCAN_RETRIES - 1\) delay\(SCAN_RETRY_DELAY_MS\)/);
  assert.match(source, /const val SCAN_RETRIES = 8/);
  assert.match(source, /const val SCAN_RETRY_DELAY_MS = 150L/);
  assert.match(settled, /return repository\.load\(\)/);
  assert.doesNotMatch(settled, /allowTrailingChanges|catch \(.*Exception\)/);
});
