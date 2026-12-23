// Shard baseline, keyboard health check and failure report (#440, goal #437 U2).
//
// Every emulator test must start from the run's baseline device state, a
// leaked state must name the test that leaked it, a dead emulator keyboard
// must be one named failure before the suite, and every failing test must
// print the device state. These checks pin the wiring; the proof that the
// listener works on a device is AtlasRunListenerSelfTest in an opt-in stress run.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(fileURLToPath(new URL('.', import.meta.url)), '..', '..');
const read = (...parts) => readFileSync(join(root, ...parts), 'utf8');
const kit = ['app', 'src', 'androidTest', 'java', 'nl', 'atlas', 'gallery', 'testkit'];
const script = read('scripts', 'ci_android_upgrade_emulator.sh');
const listener = read(...kit, 'AtlasRunListener.kt');
const health = read(...kit, 'KeyboardHealthTest.kt');
const selfTest = read(...kit, 'AtlasRunListenerSelfTest.kt');
const rules = read('docs', 'testing', 'EMULATOR_TESTS.md');

test('the listener checks before each test, reports failures and sums drift per class', () => {
  assert.match(listener, /class AtlasRunListener : RunListener\(\)/);
  for (const callback of ['testRunStarted', 'testStarted', 'testFinished', 'testFailure', 'testRunFinished']) {
    assert.match(listener, new RegExp(`override fun ${callback}\\(`), `${callback} is handled`);
  }
  assert.match(listener, /"drift \$\{.*\} " \+\s*"left by \$previousTest"/s, 'a drift line names the previous test');
  assert.match(listener, /val device = withInteractiveWindows \{ describeDevice\(\) \}/);
  assert.match(listener, /Log\.e\(DIAG_LOG_TAG, "\$\{failure\.description\.name\(\)\} \$device"\)/);
  assert.match(listener, /const val BASELINE_LOG_TAG = "ATLAS_BASELINE"/);
  assert.match(listener, /const val DIAG_LOG_TAG = "ATLAS_DIAG"/);
  for (const kind of ['Keyboard', 'Display', 'Animator', 'Night', 'TopApp']) {
    assert.match(listener, new RegExp(`DriftKind\\.${kind}\\b`), `${kind} drift is compared`);
  }
});

test('a test that leaves nothing behind costs no accessibility window reads (#870)', () => {
  assert.doesNotMatch(listener, /interactiveUiAutomation/, 'the listener never turns interactive windows on for good');
  assert.doesNotMatch(listener, /\.windows\b/, 'no accessibility window list on the check path');
  const anr = listener.slice(listener.indexOf('if (first.anrDialog)'));
  assert.match(anr.slice(0, 300), /withInteractiveWindows \{ clearSystemAnrDialogs\(/,
    'interactive windows only to answer a dialog that was found');
  assert.match(listener, /mInputShown=/, 'the bounded independent fallback flag');
  assert.match(listener, /"dumpsys window displays"/);
  const focus = listener.slice(listener.indexOf('internal data class Focus('));
  assert.doesNotMatch(focus, /Regex\(/, 'no Regex in Focus: an unescaped } failed to load on Android (run 44897203737)');
});

test('the keyboard is hidden before a display reset, and a listener never fails a test', () => {
  const restore = listener.slice(listener.indexOf('private fun restore('));
  assert.ok(restore.indexOf('DriftKind.Keyboard in kinds') < restore.indexOf('wm size reset'),
    'the keyboard goes before the display reset (#437: reset with the keyboard up can kill LatinIME)');
  assert.match(listener, /catch \(t: Throwable\)/, 'every callback is guarded');
});

test('U4 partition preserves discovery, selected suites, and both listeners', () => {
  assert.match(script, /^LISTENER=nl\.atlas\.gallery\.testkit\.AtlasRunListener$/m);
  assert.match(script, /shard_args\+=\(-Pandroid\.testInstrumentationRunnerArguments\.listener="\$LISTENER"\)/);
  assert.match(script, /\$LISTENER,nl\.atlas\.gallery\.ShardDisplayBoundaryListener/);
  const discovery = script.indexOf('-e log true -e notAnnotation nl.atlas.gallery.MediaLocationProbeOnly "$RUNNER"');
  const healthCall = script.indexOf('keyboard_health_440 || exit 1');
  const suite = script.indexOf('gradle :app:connectedDebugAndroidTest');
  const dump = script.indexOf('adb logcat -d -v brief -s ATLAS_BASELINE:V ATLAS_DIAG:V');
  assert.ok(discovery >= 0 && discovery < healthCall && healthCall < suite);
  assert.ok(dump > suite && dump < script.indexOf('::group::ATLAS_PERF10'));
  assert.match(script, /fresh_process_1040/);
  assert.match(script, /ci_suite_partition\.py select/);
  assert.match(script, /bash scripts\/ci_ui_evidence\.sh pull-some/);
});

test('one keyboard health check before each suite, not in dedicated upgrade', () => {
  assert.match(script, /if \[\[ "\$run_suite" == "1" \]\]; then[\s\S]*keyboard_health_440 \|\| exit 1/);
  assert.match(script, /-e atlas_keyboard_health true/);
  assert.match(script, /::error::IME unavailable on this emulator; status=\$status;/);
  assert.match(script, /health_out="ui-evidence\/keyboard-health-shard\$\{SHARD_INDEX\}\.txt"/);
  assert.match(health, /InstrumentationRegistry\.getArguments\(\)\.getString\(HEALTH_ARGUMENT\) == "true"/);
  assert.match(health, /const val HEALTH_ARGUMENT = "atlas_keyboard_health"/);
  assert.doesNotMatch(health, /KeyboardRule\(|withTestKeyboard\(/);
});

test('the listener self-tests run only in an opt-in proof run', () => {
  assert.match(selfTest, /getString\(SELF_TEST_ARGUMENT\) == "true"/);
  assert.match(selfTest, /const val SELF_TEST_ARGUMENT = "atlas_listener_selftest"/);
  assert.doesNotMatch(selfTest, /@Ignore/);
  const suiteCall = script.slice(script.indexOf('gradle :app:connectedDebugAndroidTest'));
  assert.doesNotMatch(suiteCall.split('\n').slice(0, 4).join('\n'), /atlas_listener_selftest/,
    'the full suite never turns the self-test on');
});

test('the rules page says how to read a red shard', () => {
  assert.match(rules, /^## Reading a red shard$/m);
  for (const word of ['ATLAS_BASELINE', 'ATLAS_DIAG', 'IME unavailable on this emulator']) {
    assert.ok(rules.includes(word), `the rules page explains ${word}`);
  }
});

test('API35 visibility is tri-state, display scoped and shares the focus snapshot', () => {
  assert.match(listener, /enum class ImeState \{ SHOWN, HIDDEN, UNKNOWN \}/);
  assert.match(listener, /Build\.VERSION\.SDK_INT == 35/);
  assert.match(listener, /parseWindowSnapshot\(/);
  assert.match(listener, /type=ime/);
  assert.match(listener, /mCurTokenDisplayId=/);
  assert.match(listener, /fallbackReads/);
  assert.match(listener, /unknownReads/);
  assert.match(listener, /keyboardState\(\) == ImeState\.HIDDEN/);
  assert.doesNotMatch(listener, /!DeviceBaseline\.keyboardShown\(\)/);
  assert.match(selfTest, /fun parserFixtures\(/);
  assert.match(selfTest, /com\.android\.settings/);
  assert.match(selfTest, /independentIme\(/);
});

test('a thrown listener callback keeps its full stack trace, and every callback is guarded', () => {
  const listener = readFileSync(new URL('../../app/src/androidTest/java/nl/atlas/gallery/testkit/AtlasRunListener.kt', import.meta.url), 'utf8');
  const guarded = listener.slice(listener.indexOf('private inline fun guarded'));
  assert.match(guarded.slice(0, guarded.indexOf('private companion')), /Log\.w\(BASELINE_LOG_TAG, "listener \$callback skipped: [^\n]*, t\)/,
    'the Throwable is passed to Log.w so the stack and causes stay readable');
  for (const cb of ['testRunStarted', 'testStarted', 'testFinished', 'testFailure', 'testRunFinished']) {
    assert.match(listener, new RegExp(`override fun ${cb}\\([^)]*\\) = guarded\\("${cb}"\\)`), `${cb} is guarded`);
  }
});

test('a crashed baseline app costs one wait, and the probe leaves the home screen (#2187)', () => {
  const check = listener.slice(listener.indexOf('private fun checkBaseline('), listener.indexOf('override fun testFinished('));
  assert.match(check, /val target = base\.withHomeIfTopAppIsGone\(drift\)/, 'home replaces a baseline app that is gone');
  assert.match(check, /baseline = target/, 'the new baseline is kept for the tests after it');
  assert.match(check, /restore\(target, drift\)/, 'other drift is still restored');
  assert.ok(check.indexOf('"drift ${') < check.indexOf('withHomeIfTopAppIsGone'), 'the drift is logged first');
  const probe = read('app', 'src', 'androidTest', 'java', 'nl', 'atlas', 'gallery', 'MediaLocationPermissionProbeTest.kt');
  const settings = probe.slice(probe.indexOf('private fun observeSettings('), probe.indexOf('@Test fun explicitRequestObservation'));
  const cleanup = settings.slice(settings.lastIndexOf('} finally {'));
  assert.match(cleanup, /shell\("am force-stop com\.android\.settings"\)[\s\S]*shell\("input keyevent KEYCODE_HOME"\)/,
    'also after a failed observation, Settings is closed before the suite records its baseline');
});
