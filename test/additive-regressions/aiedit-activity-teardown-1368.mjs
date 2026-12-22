import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';

const root = join(dirname(fileURLToPath(import.meta.url)), '..', '..');
const read = (path) => readFileSync(join(root, path), 'utf8');
const rule = read('app/src/androidTest/java/nl/atlas/gallery/S24DisplayRule.kt');
const manifest = read('app/src/androidTest/AndroidManifest.xml');

test('S24 display rule keeps instrumented Compose activities awake through teardown', () => {
  assert.match(rule, /PowerManager\.SCREEN_BRIGHT_WAKE_LOCK/);
  assert.match(rule, /wakeLock\.acquire\(\)/);
  assert.match(rule, /wakeLock\.isHeld/);
  assert.match(rule, /wakeLock\.release\(\)/);
  assert.match(rule, /registerActivityLifecycleCallbacks/);
  for (const event of ['onActivityCreated', 'onActivityStarted', 'onActivityResumed',
    'onActivityPaused', 'onActivityStopped', 'onActivityDestroyed']) {
    assert.match(rule, new RegExp(event));
  }
  assert.match(rule, /isInteractive/);
  assert.match(rule, /hasWindowFocus\(\)/);
  assert.match(rule, /Type\.ime\(\)/);
  assert.match(rule, /currentState/);
  assert.match(rule, /catch \(failure: Throwable\)/);
  assert.match(rule, /AssertionError\([\s\S]*failure/);
  assert.match(manifest, /uses-permission android:name="android\.permission\.WAKE_LOCK"/);
});

test('both ActivityScenario teardown signatures run under the shared awake diagnostic rule', () => {
  const service = read('app/src/androidTest/java/nl/atlas/gallery/AiEditServiceJourneyTest.kt');
  const provenance = read('app/src/androidTest/java/nl/atlas/gallery/AiEditProvenanceJourneyTest.kt');
  assert.match(service, /S24DisplayRule\(\)/);
  assert.match(provenance, /S24DisplayRule\(\)/);
});

test('S24 display rule rethrows JUnit AssumptionViolatedException unchanged before wrapping failures', () => {
  const assumptionCatch = rule.indexOf('catch (assumption: org.junit.internal.AssumptionViolatedException)');
  const failureCatch = rule.indexOf('catch (failure: Throwable)');
  assert.ok(assumptionCatch >= 0, 'must catch org.junit.internal.AssumptionViolatedException');
  assert.ok(failureCatch > assumptionCatch, 'AssumptionViolatedException must be caught before Throwable');
  assert.match(
    rule.slice(assumptionCatch, failureCatch),
    /throw assumption/,
    'assumption failures must be rethrown unchanged instead of wrapped as AssertionError',
  );
  const diagTest = read('app/src/androidTest/java/nl/atlas/gallery/S24DisplayRuleDiagnosticsTest.kt');
  assert.match(diagTest, /fun assumeTrueViolationsPropagateUnchanged\(\)/);
  assert.match(diagTest, /fun internalAssumptionViolationsPropagateUnchanged\(\)/);
});

test('S24 display rule retains full throwables from diagnostic snapshot failures without dropping stack traces, causes, or suppressed exceptions', () => {
  assert.doesNotMatch(
    rule,
    /ERROR:\$\{it\.javaClass\.name\}:\$\{it\.message\}/,
    'snapshot fallbacks must not drop stack traces, causes, or suppressed exceptions',
  );
  assert.match(rule, /fun readDiagnosticField\(/);
  assert.match(rule, /error\.stackTraceToString\(\)/);
  assert.match(rule, /Log\.w\(TAG,\s*"snapshot\(\$event\) failed to read \$field/);
  assert.match(rule, /wrapped\.addSuppressed\(/);
  const snapshotBody = rule.slice(
    rule.indexOf('fun snapshot('),
    rule.indexOf('fun record('),
  );
  for (const field of ['interactive', 'windowFocus', 'imeVisible', 'lifecycle', 'finishing', 'windows']) {
    assert.match(
      snapshotBody,
      new RegExp(`captureField\\(event,\\s*"${field}"\\)`),
      `snapshot must read ${field} through captureField so failures retain full throwables`,
    );
  }
  assert.match(
    snapshotBody,
    /interactiveUiAutomation\(\)\.windows/,
    'snapshot must enable FLAG_RETRIEVE_INTERACTIVE_WINDOWS via interactiveUiAutomation() before reading windows',
  );
  assert.doesNotMatch(
    snapshotBody,
    /instrumentation\.uiAutomation\.windows/,
    'bare instrumentation.uiAutomation.windows returns an empty list in a fresh process',
  );
  const diagTest = read('app/src/androidTest/java/nl/atlas/gallery/S24DisplayRuleDiagnosticsTest.kt');
  assert.match(diagTest, /fun diagnosticSnapshotFailuresRetainFullThrowableCauseAndSuppressed\(\)/);
});

test('the first detail line Gradle prints identifies the original failure before the snapshot', () => {
  const wrapper = rule.slice(rule.indexOf('internal fun wrapTeardownFailure('));
  assert.equal(wrapper.match(/append\(.*/)?.[0], 'append("Original failure: ").append(failure.toString())');
});

test('only the two AI Edit methods arm a passive sample before potentially blocking window reads', () => {
  const service = read('app/src/androidTest/java/nl/atlas/gallery/AiEditServiceJourneyTest.kt');
  const provenance = read('app/src/androidTest/java/nl/atlas/gallery/AiEditProvenanceJourneyTest.kt');
  assert.match(service, /createAndroidComposeRule<ComponentActivity>\(\)/);
  assert.match(service, /KeyboardRule\(TestKeyboard.Fixed\)/);
  assert.match(provenance, /createComposeRule\(\)/);
  assert.match(provenance, /around\(fixtures\).around\(compose\)/);
  for (const id of [
    'AiEditServiceJourneyTest#generateSaveCancelAndRestoreAgainstAFakeService',
    'AiEditProvenanceJourneyTest#originalAndTwoSavedEditsRenderSeparatelyAndOpenTheirOwnDetails',
  ]) assert.ok(rule.includes('nl.atlas.gallery.' + id), id);
  const record = rule.slice(rule.indexOf('fun record('), rule.indexOf('val callbacks'));
  assert.match(record, /observer\?\.transition[\s\S]*snapshot\(event, activity\)/);
  assert.match(rule, /finally\s*\{\s*observer\?\.close\(\)/);
  const observer = rule.slice(rule.indexOf('internal class FinishingPauseObserver'));
  assert.match(observer, /Looper\.getMainLooper\(\).thread/);
  assert.match(observer, /Thread\.currentThread\(\)/);
  assert.match(observer, /System\.currentTimeMillis\(\)/);
  assert.match(observer, /SystemClock\.elapsedRealtime\(\)/);
  assert.doesNotMatch(observer, /runOnMainSync|waitForIdleSync|Thread\.sleep|interactiveUiAutomation|executeShellCommand/);
});
