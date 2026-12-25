import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const read = name => readFileSync(new URL('../../app/src/main/java/nl/atlas/gallery/' + name, import.meta.url), 'utf8');
test('scroll recorder uses primitive rings and flushes at callback disposal (#1215)', () => {
  const aggregate = read('PerformanceAggregates.kt');
  assert.match(aggregate, /private val values = DoubleArray\(capacity\)/);
  const frame = aggregate.split('@Synchronized fun recordGridFrame')[1].split('private fun persist')[0];
  assert.doesNotMatch(frame, /\b(?:save|flush|toList)\(/);
  // #2158: the counter moved to GridScrollFrameCounter; disposal still stops it, then flushes.
  // #1018: every grid's observer is the one in PerformanceObservers.kt.
  assert.match(read('PerformanceObservers.kt'), /PerformanceSession\.recordGridScrollCost\(counter\.stop\(\)\)\s+Trace\.endSection\(\)\s+PerformanceSession\.scrollEnded\(\)/);
  assert.match(read('featureperf/GridScrollFrameCounter.kt'), /fun stop\(\)[\s\S]*?removeVsyncCallback\(vsync\)[\s\S]*?removeFrameCallback\(frameCallback\)/);
  assert.match(read('PerformancePrefsStore.kt'), /override fun saveBatch[\s\S]*?edit\.commit\(\)/);
});

test('optional prune failure is logged and cannot gate startup restore (#1215)', () => {
  const aggregate = read('PerformanceAggregates.kt');
  assert.match(aggregate, /fun restoreFromStore\([\s\S]*?catch \(failure: Exception\)\s*\{\s*onPruneFailure\(failure\)\s*\}\s*restore\(target\.load\(\)\)/);
  assert.match(aggregate, /fun restoreSaved\(\)[\s\S]*?aggregate\.restoreFromStore\([\s\S]*?installed\.pruneOldVersions\(keepVersions = 10\)[\s\S]*?Log\.e\("AtlasPerf", "Optional version prune failed", failure\)/);
});
