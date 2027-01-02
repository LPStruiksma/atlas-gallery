// The scorecard of the success criteria (docs/acceptance/SCORECARD.md): its offline tests, in the static CI.
import test from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';

test('acceptance scorecard reads journeys, phone uploads and lists without guessing', () => {
  const run = spawnSync('python3', ['-m', 'unittest', 'discover', '-s', 'scripts', '-p', 'test_acceptance_scorecard.py'],
    { encoding: 'utf8', timeout: 60000 });
  assert.equal(run.status, 0, run.stdout + '\n' + run.stderr);
});
