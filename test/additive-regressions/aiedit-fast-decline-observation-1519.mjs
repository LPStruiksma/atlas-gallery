import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';

const root = join(dirname(fileURLToPath(import.meta.url)), '..', '..');
const serviceTest = readFileSync(
  join(root, 'app/src/androidTest/java/nl/atlas/gallery/AiEditServiceJourneyTest.kt'),
  'utf8',
);

test('confirmGates narrowly accepts an explicit expectedTerminalTag without blanket terminal acceptance', () => {
  assert.match(
    serviceTest,
    /internal fun gateObservationSatisfied\([\s\S]*expectedTerminalTag:\s*String\?\s*=\s*null/,
  );
  assert.match(
    serviceTest,
    /private fun confirmGates\(expectedTerminalTag:\s*String\?\s*=\s*null\)/,
  );
  assert.match(
    serviceTest,
    /\(expectedTerminalTag != null && present\(expectedTerminalTag\)\)/,
  );
  assert.doesNotMatch(
    serviceTest,
    /atlas-ai-edit-issue-"\s*\)/,
    'must not blanket-accept arbitrary issue tags',
  );
});

test('step 9 decline journey passes expected DECLINED_MAY_HAVE_CHARGED tag and verifies single submit', () => {
  assert.match(
    serviceTest,
    /confirmGates\(expectedTerminalTag\s*=\s*"atlas-ai-edit-issue-DECLINED_MAY_HAVE_CHARGED"\)/,
  );
  assert.match(
    serviceTest,
    /assertEquals\("decline journey sent exactly one request",\s*postsBeforeDecline \+ 1,\s*fake\.posts\(\)\)/,
  );
});

test('AiEditServiceJourneyTest includes deterministic fast-decline observation regression', () => {
  assert.match(
    serviceTest,
    /@Test fun confirmGatesAcceptsExpectedFastDeclineAndRejectsUnexpectedTerminal\(\)/,
  );
  const regressionStart = serviceTest.indexOf(
    '@Test fun confirmGatesAcceptsExpectedFastDeclineAndRejectsUnexpectedTerminal()',
  );
  assert.ok(regressionStart >= 0);
  const regressionBody = serviceTest.slice(regressionStart, regressionStart + 2500);
  assert.doesNotMatch(regressionBody, /Thread\.sleep|delay\(/);
});
