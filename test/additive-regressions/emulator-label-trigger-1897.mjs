import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const source = readFileSync(new URL('../../.github/workflows/review-emulator-trigger.yml', import.meta.url), 'utf8');
const build = readFileSync(new URL('../../.github/workflows/build-apk.yml', import.meta.url), 'utf8');

test('1897: labeled PR events reach the dispatch job independently of changed paths', () => {
  const trigger = source.split(/^permissions:\\s*$/m)[0];
  assert.match(trigger, /^on:\\s*\\n  pull_request:\\s*\\n    types: \\[labeled\\]/m);
  assert.doesNotMatch(trigger, /^    paths(?:-ignore)?:/m);
  assert.match(source, /github\\.event\\.label\\.name == 'emulator:run'/);
  assert.match(source, /github\\.event\\.pull_request\\.head\\.repo\\.full_name == github\\.repository/);
});

test('1897: one-shot label requests fail closed on draft or moved heads', () => {
  assert.match(source, /if \\[\\[ "\\$IS_DRAFT" == "true" \\]\\]/);
  assert.match(source, /tip=\\$\\(gh api "repos\\/\\$GH_REPO\\/pulls\\/\\$PR_NUMBER" --jq \\.head\\.sha\\)/);
  assert.match(source, /if \\[\\[ "\\$tip" != "\\$HEAD_SHA" \\]\\]/);
  assert.match(source, /trap 'gh api -X DELETE/);
  assert.match(source, /gh workflow run build-apk\\.yml --ref "\\$HEAD_REF" -f run_ui_tests=true -f api_level=35/);
  assert.match(build, /^  workflow_dispatch:\\s*$/m);
});
