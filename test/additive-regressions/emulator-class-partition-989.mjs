import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';

const result = spawnSync('python3', ['-m', 'unittest', 'discover', '-s', 'scripts', '-p', 'test_ci_suite_partition.py', '-v'], { encoding: 'utf8' });
assert.equal(result.status, 0, result.stdout + result.stderr);
assert.match(result.stderr, /Ran [1-9][0-9]* tests?/);
const script = readFileSync('scripts/ci_android_upgrade_emulator.sh', 'utf8');
const workflow = readFileSync('.github/workflows/build-apk.yml', 'utf8');
assert.match(script, /am instrument -w -r -e log true/);
assert.match(script, /ci_suite_partition\.py select/);
assert.match(script, /android\.testInstrumentationRunnerArguments\.class=/);
assert.match(workflow, /ci_suite_partition\.py verify shards/);
assert.match(workflow, /ci_ui_evidence\.sh verify/);
// A suite shard passes `-e class A,B,C`: an opt-in test must not treat "my class is in
// the list" as being targeted (PerfHash ran 572 s inside shard 1, run 48242557025).
const walk = (dir) => readdirSync(dir, { withFileTypes: true }).flatMap((e) =>
  e.isDirectory() ? walk(join(dir, e.name)) : e.name.endsWith('.kt') ? [join(dir, e.name)] : []);
for (const file of walk('app/src/androidTest')) {
  const text = readFileSync(file, 'utf8');
  assert.doesNotMatch(text, /getString\("class"\)[^\n]*\.contains\(/, `${file}: class-list opt-in must match every entry`);
}
console.log('PASS: whole-class partition and independent suite identity gate');
