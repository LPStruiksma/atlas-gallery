import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const harness = readFileSync(
  new URL('../../app/src/androidTest/java/nl/atlas/gallery/UiEvidenceHarness.kt', import.meta.url),
  'utf8',
);
const capture = readFileSync(
  new URL('../../app/src/androidTest/java/nl/atlas/gallery/CompactHeaderJourneyTest.kt', import.meta.url),
  'utf8',
);
const harnessTest = readFileSync(
  new URL('../../app/src/androidTest/java/nl/atlas/gallery/UiEvidenceHarnessTest.kt', import.meta.url),
  'utf8',
);

test('BLANK-WAIT-1: UiEvidenceHarness waits for drawn frames and logs timing without changing blank thresholds', () => {
  assert.match(harness, /private const val BLANK_STRIDE = 6/);
  assert.match(harness, /private const val BLANK_RATIO = 2_000/);
  assert.match(harness, /private const val BLANK_WAIT_TIMEOUT_MS = 5_000L/);
  assert.ok(harness.includes('waitForIdle('));
  assert.ok(harness.includes('awaitDrawnFrames(frames = 2'));
  assert.ok(harness.includes('waitMs=$waitMs elapsedMs=$elapsedMs'));
  assert.ok(harness.includes('frameMs=$frameTiming'));
  assert.ok(harness.includes('first blank: $firstBlankProblem'));
});

test('BLANK-WAIT-1: saveUiEvidence uses waitForBlankRetry and preserves first blank frame numbers', () => {
  assert.ok(capture.includes('waitForBlankRetry(filename, looks, startedAtMs, problem)'));
  assert.ok(capture.includes('first blank: $firstBlankProblem'));
});

test('BLANK-WAIT-1: instrumented harness test covers delayed draw pass and never-drawing fail', () => {
  assert.ok(harnessTest.includes('viewDrawnAfterDelayPassesBlankCheck'));
  assert.ok(harnessTest.includes('viewThatNeverDrawsFailsBlankCheckWithinFiveSeconds'));
});
