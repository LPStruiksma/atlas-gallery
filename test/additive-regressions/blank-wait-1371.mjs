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
const emulatorScript = readFileSync(
  new URL('../../scripts/ci_android_upgrade_emulator.sh', import.meta.url),
  'utf8',
);

test('BLANK-WAIT-1: UiEvidenceHarness waits for drawn frames with synchronized cancellation and logs full diagnostics without changing blank thresholds', () => {
  assert.match(harness, /private const val BLANK_STRIDE = 6/);
  assert.match(harness, /private const val BLANK_RATIO = 2_000/);
  assert.match(harness, /internal const val BLANK_WAIT_TIMEOUT_MS = 5_000L/);
  assert.ok(harness.includes('removeFrameCallback(callback)'));
  assert.ok(harness.includes('intervalsMs.toList()'));
  assert.ok(!harness.includes('runCatching { instrumentation.uiAutomation.waitForIdle'));
  assert.ok(harness.includes('logWarn('));
  assert.ok(harness.includes('deadlineMs - retryStartMs'));
  assert.ok(harness.includes('deadlineMs - clockMs()'));
  assert.ok(harness.includes('waitMs=$waitMs elapsedMs=$elapsedMs'));
  assert.ok(harness.includes('frameMs=$frameTiming'));
  assert.ok(harness.includes('idle=$idleStatus'));
  assert.ok(harness.includes('first blank: $firstBlankProblem'));
});

test('BLANK-WAIT-1: saveUiEvidence delegates to shared 5 s captureNonBlankUiEvidence preserving beforeLook and redraw', () => {
  assert.ok(capture.includes('captureNonBlankUiEvidence('));
  assert.ok(capture.includes('beforeLook = beforeLook'));
  assert.ok(capture.includes('onRetry = { redrawResumedWindows() }'));
  assert.ok(!capture.includes('uptimeMillis() + 10_000L'));
});

test('BLANK-WAIT-1: emulator CI prints ATLAS_EVIDENCE retry log lines', () => {
  assert.ok(emulatorScript.includes('ATLAS_EVIDENCE:I'));
});

test('BLANK-WAIT-1: instrumented harness test covers delayed draw retry pass, 5 s fail, timeout cancellation, and idle error logging', () => {
  assert.ok(harnessTest.includes('viewDrawnAfterDelayPassesBlankCheck'));
  assert.ok(harnessTest.includes('viewThatNeverDrawsFailsBlankCheckWithinFiveSeconds'));
  assert.ok(harnessTest.includes('awaitDrawnFramesTimeoutCancelsAndReturnsImmutableSnapshot'));
  assert.ok(harnessTest.includes('waitForBlankRetryLogsFullIdleExceptionAndBoundsWaitToDeadline'));
});

test('BLANK-WAIT-1: terminal rejection retains original frames outside parity evidence and preserves the failure', () => {
  assert.ok(harness.includes('retainRejectedFrame'));
  assert.ok(harness.includes('captureStartedMs'));
  assert.ok(harness.includes('captureEndedMs'));
  assert.ok(harness.includes('sha256='));
  assert.ok(harness.includes('failure.addSuppressed'));
  assert.ok(harness.includes('firstRejected?.bitmap?.recycle()'));
  assert.ok(harnessTest.includes('terminalFailureRetainsOriginalFirstAndLastRejectedPixels'));
  assert.ok(harnessTest.includes('successfulCaptureDoesNotRetainDiagnosticsOrTakeExtraScreenshots'));
});
