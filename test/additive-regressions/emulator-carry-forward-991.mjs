import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { spawnSync } from 'node:child_process';

const read = path => readFileSync(new URL('../../' + path, import.meta.url), 'utf8');

test('U6 #991 / U6b #2166: every emulator run plans a carry itself, one-shard matrix, full suite otherwise', () => {
  const wf = read('.github/workflows/build-apk.yml');
  assert.match(wf, /carry_from_run:\n(?:.*\n)*?\s+type: string/);
  // U6b: the carry job runs wherever the emulator suite runs, not only on an explicit dispatch input.
  const carryIf = wf.match(/emulator-carry:\n(?:.*\n)*?\s+if: (.*)\n/)[1];
  const shardIf = wf.match(/emulator-ui-shard:\n(?:.*\n)*?\s+if: (.*)\n/)[1];
  // U6c (#2271): the shards alone are also skipped for a clean merge of main into a tested, reviewed head.
  const mainMerge = " && needs.emulator-scope.outputs.main_merge != 'true'";
  // #2278: they also wait for the test apps, which are compiled once.
  const apps = " && needs.emulator-build.result == 'success'";
  assert.ok(shardIf.includes(mainMerge));
  assert.ok(shardIf.includes(apps));
  assert.equal(carryIf, shardIf.replace(mainMerge, '').replace(apps, ''));
  assert.match(wf, /emulator-carry:\n(?:.*\n)*?\s+run: bash scripts\/ci_emulator_carry_plan\.sh\n/);
  assert.match(wf, /PRIOR_RUN: \$\{\{ needs\.emulator-carry\.outputs\.prior_run \}\}/);
  assert.match(wf, /FULL_SUITE: \$\{\{ contains\(github\.event\.pull_request\.labels\.\*\.name, 'emulator:full-suite'\) \}\}/);
  assert.match(wf, /shards: \$\{\{ steps\.plan\.outputs\.carry == 'true' && '\[0\]' \|\| '\[0,1,2,3,4\]' \}\}/);
  assert.match(wf, /shard: \$\{\{ fromJSON\(needs\.emulator-carry\.outputs\.shards \|\| '\[0,1,2,3,4\]'\) \}\}/);
  assert.match(wf, /ci_emulator_carry_forward\.py verify prior shards\/ATLAS-android-UI-evidence-shard-0 carry-plan/);
  assert.match(wf, /ci_ui_evidence\.sh merge --declared-only prior\/\*\/ui-evidence\n\s+bash scripts\/ci_ui_evidence\.sh merge shards\/\*\/ui-evidence/);
  assert.match(wf, /CARRIED from run \$PRIOR_RUN head \$PRIOR_HEAD/);
  // Refusals never fail the run: they print the reason and fall through to the full suite.
  const plan = read('scripts/ci_emulator_carry_plan.sh');
  assert.match(plan, /refuse\(\) \{\n\s+echo "carry=false" >> "\$out"/);
  assert.doesNotMatch(plan, /exit [1-9]/);
});

test('U6c #2271: a clean main merge skips only the suite and its aggregate, never build or the upgrade run', () => {
  const wf = read('.github/workflows/build-apk.yml');
  const job = name => wf.match(new RegExp(`\\n  ${name}:\\n(?:(?!  [a-z-]+:\\n).*\\n)+`))[0];
  for (const name of ['emulator-ui-shard', 'emulator-ui']) assert.match(job(name), /outputs\.main_merge != 'true'/);
  for (const name of ['build', 'emulator-upgrade', 'emulator-carry']) assert.doesNotMatch(job(name), /main_merge(?!\.py)/);
  const scope = job('emulator-scope');
  assert.match(scope, /main_merge: \$\{\{ steps\.main_merge\.outputs\.main_merge \}\}/);
  assert.match(scope, /!contains\(github\.event\.pull_request\.labels\.\*\.name, 'emulator:full-suite'\)/);
  // Read-only: the token may look at checks and comments, never write.
  assert.doesNotMatch(scope, /: write/);
});

test('U6 #991: the carry shard never runs Gradle with an empty class filter', () => {
  const shell = read('scripts/ci_android_upgrade_emulator.sh');
  assert.match(shell, /if \[\[ -z "\$selector" \]\]; then\n\s+# An empty class filter would run every test(?:.*\n){2}\s+gradle\(\) \{\n\s+if \[\[ "\$\{1:-\}" == ":app:connectedDebugAndroidTest" \]\]; then\n\s+unset -f gradle/);
  assert.match(shell, /ci_emulator_carry_forward\.py rerun ui-evidence\/suite-discovery\.txt "\$ATLAS_CARRY_PLAN" > ui-evidence\/carry-selector\.txt/);
});

for (const file of ['test_ci_emulator_carry_forward.py', 'test_ci_emulator_carry_plan.py', 'test_ci_emulator_main_merge.py']) {
  test(`U6 / U9 #2279: host tests ${file} pass`, () => {
    const run = spawnSync('python3', ['-m', 'unittest', 'discover', '-s', 'scripts', '-p', file],
      { cwd: new URL('../../', import.meta.url), encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] });
    assert.ifError(run.error);
    assert.equal(run.status, 0, run.stderr);
  });
}
