import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const read = name => readFileSync(new URL('../../app/src/main/java/nl/atlas/gallery/' + name, import.meta.url), 'utf8');
test('scroll recorder uses primitive rings and flushes at callback disposal (#1215)', () => {
  const aggregate = read('PerformanceAggregates.kt');
  assert.match(aggregate, /private val values = DoubleArray\(capacity\)/);
  const frame = aggregate.split('@Synchronized fun recordGridFrame')[1].split('private fun persist')[0];
  assert.doesNotMatch(frame, /\b(?:save|flush|toList)\(/);
  assert.match(read('MainActivity.kt'), /choreographer\.removeFrameCallback\(callback\)\s+android\.os\.Trace\.endSection\(\)\s+PerformanceSession\.scrollEnded\(\)/);
  assert.match(read('PerformancePrefsStore.kt'), /override fun saveBatch[\s\S]*?edit\.commit\(\)/);
});
