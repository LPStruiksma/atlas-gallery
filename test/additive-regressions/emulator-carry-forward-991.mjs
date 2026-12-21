import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { spawnSync } from 'node:child_process';

const read = path => readFileSync(new URL('../../' + path, import.meta.url), 'utf8');

test('U6 #991: dispatch input, carry job and one-shard matrix are wired, full suite otherwise', () => {
  const wf = read('.github/workflows/build-apk.yml');
  assert.match(wf, /carry_from_run:\n(?:.*\n)*?\s+type: string/);
  assert.match(wf, /emulator-carry:\n(?:.*\n)*?\s+if: \$\{\{ github\.event_name == 'workflow_dispatch' && inputs\.run_ui_tests && inputs\.carry_from_run != '' \}\}/);
  assert.match(wf, /shards: \$\{\{ steps\.plan\.outputs\.carry == 'true' && '\[0\]' \|\| '\[0,1,2,3\]' \}\}/);
  assert.match(wf, /shard: \$\{\{ fromJSON\(needs\.emulator-carry\.outputs\.shards \|\| '\[0,1,2,3\]'\) \}\}/);
  assert.match(wf, /ci_emulator_carry_forward\.py verify prior shards\/ATLAS-android-UI-evidence-shard-0 carry-plan/);
  assert.match(wf, /ci_ui_evidence\.sh merge --declared-only prior\/\*\/ui-evidence\n\s+bash scripts\/ci_ui_evidence\.sh merge shards\/\*\/ui-evidence/);
  assert.match(wf, /CARRIED from run \$PRIOR_RUN head \$PRIOR_HEAD/);
  // Refusals never fail the run: they print the reason and fall through to the full suite.
  assert.match(wf, /refuse\(\) \{\n\s+echo "carry=false" >> "\$GITHUB_OUTPUT"/);
});

test('U6 #991: the carry shard never runs Gradle with an empty class filter', () => {
  const shell = read('scripts/ci_android_upgrade_emulator.sh');
  assert.match(shell, /if \[\[ -z "\$selector" \]\]; then\n\s+# An empty class filter would run every test(?:.*\n){2}\s+gradle\(\) \{\n\s+if \[\[ "\$\{1:-\}" == ":app:connectedDebugAndroidTest" \]\]; then\n\s+unset -f gradle/);
  assert.match(shell, /ci_emulator_carry_forward\.py rerun ui-evidence\/suite-discovery\.txt "\$ATLAS_CARRY_PLAN" > ui-evidence\/carry-selector\.txt/);
});

test('U6 #991: host tests of the carry helper pass', () => {
  const run = spawnSync('python3', ['-m', 'unittest', 'discover', '-s', 'scripts', '-p', 'test_ci_emulator_carry_forward.py'],
    { cwd: new URL('../../', import.meta.url), encoding: 'utf8' });
  assert.equal(run.status, 0, run.stderr);
});
