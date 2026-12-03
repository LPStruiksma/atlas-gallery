import test from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const read = (rel) => readFileSync(resolve(root, rel), 'utf8');

test('PersistenceAcceptanceBenchmarkTest exists and reuses existing #31, checkpoint, perf and testkit primitives', () => {
  const path = resolve(root, 'app/src/androidTest/java/nl/atlas/gallery/PersistenceAcceptanceBenchmarkTest.kt');
  assert.ok(existsSync(path), 'PersistenceAcceptanceBenchmarkTest.kt must exist');
  const src = readFileSync(path, 'utf8');

  // Reuses existing #31 / checkpoint / perf / testkit primitives instead of duplicating them.
  assert.match(src, /PeopleForceStopRelaunchTest\./, 'must reuse PeopleForceStopRelaunchTest helpers');
  assert.match(src, /coldDeltaCheckpointUsable\(/, 'must reuse ColdStartCheckpointBenchmarkTest checkpoint check');
  assert.match(src, /\bPerformanceAggregates\b/, 'must reuse PerformanceAggregates for count/p50/p90');
  assert.match(src, /\bColdStartClock\b/, 'must reuse ColdStartClock for cold-start origin');
  assert.match(src, /Lifecycle\.State\.CREATED/, 'must reuse recents background transition');
  assert.match(src, /Lifecycle\.State\.RESUMED/, 'must reuse recents foreground transition');
  assert.match(src, /import nl\.atlas\.gallery\.testkit\.awaitThat/, 'must use testkit awaitThat');
  assert.match(src, /import nl\.atlas\.gallery\.testkit\.tap/, 'must use testkit tap');
  assert.match(src, /openPeopleSection\(/, 'must reuse openPeopleSection');

  // Five cycles for both force-stop and warm resume.
  assert.match(src, /const val CYCLES = 5\b/, 'must run 5 force-stop and 5 background/foreground cycles');

  // State assertions required by #1379.
  assert.match(src, /atlas-timeline-grid/, 'must assert readable Photos grid');
  assert.match(src, /atlas-first-scan/, 'must assert first-scan spinner is absent');
  assert.match(src, /atlas-album-card/, 'must assert readable Albums card');
  assert.match(src, /atlas-native-person-album/, 'must assert named People tile');
  assert.match(src, /atlas-settings-face-scanning/, 'must inspect Settings Face scanning row');
  assert.match(src, /FaceDiscoveryPhase\.UNAVAILABLE/, 'must assert Face scanning is never Unavailable');
  assert.match(src, /"Unavailable"/, 'must assert Settings never renders Unavailable');
  assert.match(src, /peopleNamed/, 'must assert named People group count retention');
  assert.match(src, /peopleUnnamed/, 'must assert unnamed People group count retention');
  assert.match(src, /faceProcessed/, 'must assert face scan progress retention and continuation');
  assert.match(src, /visualDone/, 'must assert visual scan progress retention and continuation');

  // Perf summary output + 1.5x baseline budget check (allowing pending until #1360).
  assert.match(src, /ATLAS_PERSIST31/, 'must emit ATLAS_PERSIST31 perf summary');
  assert.match(src, /ATLAS_SCALE/, 'must mirror aggregate summary into ATLAS_SCALE');
  assert.match(src, /p50_ms=/, 'must record median (p50)');
  assert.match(src, /p90_ms=/, 'must record p90');
  assert.match(src, /1\.5/, 'must enforce 1.5x cold-start median budget');
  assert.match(src, /baseline_pending/, 'must record numbers without timing-failing while #1360 baseline is pending');

  // Must not introduce raw flake patterns.
  assert.doesNotMatch(src, /\b(?:Thread|SystemClock)\.sleep\(/, 'must not sleep');
  assert.doesNotMatch(src, /\.performClick\(\)/, 'must use testkit tap(), not performClick()');
});

test('ci_android_upgrade_emulator.sh runs the 5x force-stop + warm acceptance check and parses BASELINE.md', () => {
  const ci = read('scripts/ci_android_upgrade_emulator.sh');
  assert.match(ci, /read_persistence_baseline_cold_p50_1379\(\)/, 'must define baseline parser');
  assert.match(ci, /run_persistence_acceptance_1379\(\)/, 'must define #1379 emulator runner');
  assert.match(ci, /PersistenceAcceptanceBenchmarkTest#\$method/, 'must invoke PersistenceAcceptanceBenchmarkTest phases');
  assert.match(ci, /for cycle in 1 2 3 4 5; do[\s\S]*adb shell am force-stop nl\.atlas\.gallery/, 'must run 5 real am force-stop cycles');
  assert.match(ci, /verifyWarmResumeCyclesAndSummary/, 'must run warm resume cycles and summary phase');
  assert.match(ci, /cleanupPersistenceAcceptance/, 'must run unconditional cleanup');
  assert.match(ci, /::group::ATLAS_PERSIST31 #31 persistence acceptance benchmark \(#1379\)/, 'must print ATLAS_PERSIST31 perf summary group');

  // Exercise the exact shell baseline parser on pending, numeric, and noisy/missing inputs.
  const fnMatch = ci.match(/read_persistence_baseline_cold_p50_1379\(\)\s*\{[\s\S]*?\n\}/);
  assert.ok(fnMatch, 'could not extract read_persistence_baseline_cold_p50_1379');
  const dir = mkdtempSync(join(tmpdir(), 'atlas-1379-'));
  try {
    const runParser = (file) => execFileSync(
      'bash',
      ['-euo', 'pipefail', '-c', `${fnMatch[0]}\nread_persistence_baseline_cold_p50_1379 "$1"`, '--', file],
      { encoding: 'utf8' }
    ).trim();

    const pendingFile = join(dir, 'pending.md');
    writeFileSync(pendingFile, 'persistence_acceptance_cold_p50_ms: pending (#1360)\n');
    assert.equal(runParser(pendingFile), 'pending');

    const numericFile = join(dir, 'numeric.md');
    writeFileSync(numericFile, 'some text\npersistence_acceptance_cold_p50_ms: 2181.5\nmore\n');
    assert.equal(runParser(numericFile), '2181.5');

    const noisyFile = join(dir, 'noisy.md');
    writeFileSync(noisyFile, 'no baseline marker here\nrandom 1234.5\n');
    assert.equal(runParser(noisyFile), 'pending');

    assert.equal(runParser(join(dir, 'missing.md')), 'pending');
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test('docs/perf/BASELINE.md documents #1379 persistence acceptance timings and budget', () => {
  const baseline = read('docs/perf/BASELINE.md');
  assert.match(baseline, /#31 persistence acceptance benchmark \(#1379\)/, 'must document #1379 section');
  assert.match(baseline, /ATLAS_PERSIST31/, 'must tell readers where to read the timings');
  assert.match(baseline, /1\.5×|1\.5x/, 'must document 1.5x cold-start median budget');
  assert.match(baseline, /persistence_acceptance_cold_p50_ms:\s*(?:pending|[0-9]+(?:\.[0-9]+)?)/, 'must expose machine-readable cold-start baseline marker');
});

test('atlas_crash_in_log_1379 fails only on nl.atlas.gallery crashes, ignoring unrelated Launcher3 crashes', () => {
  const ci = read('scripts/ci_android_upgrade_emulator.sh');
  const fnMatch = ci.match(/atlas_crash_in_log_1379\(\)\s*\{[\s\S]*?\n\}/);
  assert.ok(fnMatch, 'could not extract atlas_crash_in_log_1379');
  const checkCrash = (text) => {
    try {
      execFileSync(
        'bash',
        ['-euo', 'pipefail', '-c', `${fnMatch[0]}\natlas_crash_in_log_1379 "$1"`, '--', text],
        { encoding: 'utf8' }
      );
      return true;
    } catch {
      return false;
    }
  };

  assert.equal(
    checkCrash(
      '12-01 18:28:14.461  1222  1229 E AndroidRuntime: FATAL EXCEPTION: FinalizerWatchdogDaemon\n' +
      '12-01 18:28:14.461  1222  1229 E AndroidRuntime: Process: com.android.launcher3, PID: 1222\n'
    ),
    false,
    'unrelated Launcher3 crash must not fail #1379'
  );
  assert.equal(checkCrash(''), false, 'empty crash buffer must not fail');
  assert.equal(
    checkCrash(
      '12-01 18:28:14.461 21852 21852 E AndroidRuntime: FATAL EXCEPTION: main\n' +
      '12-01 18:28:14.461 21852 21852 E AndroidRuntime: Process: nl.atlas.gallery, PID: 21852\n'
    ),
    true,
    'nl.atlas.gallery crash must fail #1379'
  );
  assert.equal(
    checkCrash('Process nl.atlas.gallery (pid 21852) has crashed'),
    true,
    'process-crashed line for nl.atlas.gallery must fail #1379'
  );
});


test('People transition observation is armed before navigation and disarmed after the first named frame', () => {
  const src = read('app/src/androidTest/java/nl/atlas/gallery/PersistenceAcceptanceBenchmarkTest.kt');
  const body = src.slice(src.indexOf('private fun verifyPeopleSettingsAndAdvance'));
  assert.match(body, /OnPreDrawListener[\s\S]*inspectFrame\(root\.semanticsOwner\.unmergedRootSemanticsNode\)[\s\S]*addOnPreDrawListener\(listener\)[\s\S]*compose\.openPeopleSection\(\)[\s\S]*peopleFrames\.get\(\) > 0[\s\S]*finally[\s\S]*removeOnPreDrawListener\(listener\)/);
  assert.match(body, /peopleEmpty\.matches\(node\)[\s\S]*discoverFaces\.matches\(node\)/);
});

test('ignored crash preserves the complete buffer in existing uploaded test results', () => {
  const ci = read('scripts/ci_android_upgrade_emulator.sh');
  const body = ci.slice(ci.indexOf('check_atlas_crash_1379()'));
  assert.match(ci, /crash_dir="app\/build\/outputs\/androidTest-results\/accept1379"/);
  assert.match(body, /adb logcat -d -b crash > "\$capture" 2>&1/);
  assert.match(body, /non-ATLAS crash[\s\S]*Full crash buffer preserved[\s\S]*cat "\$capture"/);
  assert.doesNotMatch(body.slice(0, body.indexOf('accept1379_finish()')), /head -10|-t 500/);
});
