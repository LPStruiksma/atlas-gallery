import test from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

// #1290 / PR #1366: LIMIT-1A probe must preserve every per-item failure and full stack trace in
// raw artifacts (Copy/Move/Share, with bounded Intent summaries pointing to the complete record),
// and uniquely correlate Share/Consent launch callbacks to attempts so retired/late callbacks
// never contaminate subsequent measurements.
const root = fileURLToPath(new URL('../../', import.meta.url));
const probeDir = join(root, 'scripts/media-probe-ci');
const probeJava = join(probeDir, 'producer/Limit1AProbe.java');
const hostJava = join(probeDir, 'producer/Limit1AHostActivity.java');
const receiverJava = join(probeDir, 'receiver/Limit1AReceiverActivity.java');
const runSh = join(probeDir, 'run.sh');
const buildSh = join(probeDir, 'build.sh');

test('LIMIT-1A probe retains every per-item failure instead of first-error-only guards', () => {
  const probeSrc = readFileSync(probeJava, 'utf8');
  const receiverSrc = readFileSync(receiverJava, 'utf8');
  const runSrc = readFileSync(runSh, 'utf8');

  assert.doesNotMatch(probeSrc, /if\s*\(\s*firstError\s*==\s*null\s*\)/);
  assert.doesNotMatch(receiverSrc, /if\s*\(\s*firstReadError\s*==\s*null\s*\)/);
  assert.doesNotMatch(receiverSrc, /if\s*\(\s*firstError\s*==\s*null\s*\)/);

  assert.match(probeSrc, /Limit1AFailureLog/);
  assert.match(receiverSrc, /Limit1AFailureLog/);
  assert.match(receiverSrc, /failureRecordArtifact/);
  assert.match(receiverSrc, /failureRecordPath/);
  assert.match(receiverSrc, /failureRecordCount/);

  assert.match(runSrc, /limit1a-producer-failures\.log/);
  assert.match(runSrc, /limit1a-receiver-failures\.log/);
});

test('LIMIT-1A host correlates callbacks by unique attempt identity and retires timed-out attempts', () => {
  const hostSrc = readFileSync(hostJava, 'utf8');
  const probeSrc = readFileSync(probeJava, 'utf8');
  const receiverSrc = readFileSync(receiverJava, 'utf8');

  assert.doesNotMatch(hostSrc, /REQ_LIMIT1A\s*=\s*1291/);
  assert.match(hostSrc, /Limit1AAttemptTracker/);
  assert.match(hostSrc, /retireTimedOutAttempt/);
  assert.match(hostSrc, /putExtra\("attemptId"/);
  assert.match(receiverSrc, /putExtra\("attemptId"/);
  assert.match(probeSrc, /retireTimedOutAttempt/);
});

test('LIMIT-1A pure-Java regression suite executes multi-failure and late-callback isolation proofs', () => {
  const commonFailureLog = join(probeDir, 'common/Limit1AFailureLog.java');
  const commonTracker = join(probeDir, 'common/Limit1AAttemptTracker.java');
  const testJava = join(probeDir, 'test/Limit1ARegressionTest.java');

  assert.equal(existsSync(commonFailureLog), true, 'Missing common/Limit1AFailureLog.java');
  assert.equal(existsSync(commonTracker), true, 'Missing common/Limit1AAttemptTracker.java');
  assert.equal(existsSync(testJava), true, 'Missing test/Limit1ARegressionTest.java');

  const buildSrc = readFileSync(buildSh, 'utf8');
  assert.match(buildSrc, /Limit1ARegressionTest/);

  const tmp = mkdtempSync(join(tmpdir(), 'limit1a-reg-'));
  try {
    execFileSync(
      'javac',
      ['-source', '8', '-target', '8', '-d', tmp, commonFailureLog, commonTracker, testJava],
      { encoding: 'utf8', stdio: 'pipe' }
    );
    const out = execFileSync(
      'java',
      ['-cp', tmp, 'nl.atlas.mediaprobe.test.Limit1ARegressionTest'],
      { encoding: 'utf8', stdio: 'pipe' }
    );
    assert.match(out, /LIMIT1A_REGRESSION_TESTS_PASS/);
  } finally {
    rmSync(tmp, { recursive: true, force: true });
  }
});
