// Runs the existing Python mirror comparison (single source of truth, including the
// atlas-craft exception) with stdlib unittest from the repository root.
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../../', import.meta.url));

test('Atlas skill mirrors match via AgentSkillsMirrorTest.test_skill_mirrors', () => {
  const result = spawnSync('python3', [
    '-B', '-m', 'unittest', '-v',
    'tests.test_agent_skills_mirror.AgentSkillsMirrorTest.test_skill_mirrors',
  ], { cwd: root, encoding: 'utf8', timeout: 45_000 });
  const output = (result.stdout || '') + '\n' + (result.stderr || '');
  assert.equal(result.error, undefined, String(result.error));
  assert.equal(result.status, 0, output);
  assert.match(output, /test_skill_mirrors \(tests\.test_agent_skills_mirror\.AgentSkillsMirrorTest[^)]*\)/, output);
  assert.match(output, /Ran 1 test\b/, output);
  assert.doesNotMatch(output, /skipped|NO TESTS RAN/i, output);
});
