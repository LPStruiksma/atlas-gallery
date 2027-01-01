import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = path => readFileSync(new URL('../../app/src/' + path, import.meta.url), 'utf8');

test('PERF-8B adds only hot Atlas methods alongside the captured profiles', () => {
  const dir = 'release/generated/baselineProfiles/';
  for (const name of ['baseline-prof.txt', 'startup-prof.txt']) {
    assert.match(read(dir + name), /^SPLnl\/atlas\/gallery\//m);
  }
  assert.equal(read(dir + 'atlas-baseline-prof.txt').trim(), 'HLnl/atlas/gallery/**->**(**)**');
});

test('PERF-8B reports installed compilation status without waiting for verification', () => {
  const capture = read('main/java/nl/atlas/gallery/AtlasDiagnosticsCapture.kt');
  assert.ok(capture.includes('ProfileVerifier.getCompilationStatusAsync()'));
  assert.ok(capture.includes('.isDone'));
  assert.ok(capture.includes('.isCompiledWithProfile'));
  assert.ok(capture.includes('.profileInstallResultCode'));
  assert.ok(read('main/java/nl/atlas/gallery/AtlasDiagnosticsReport.kt').includes('line("Compiled with profile"'));
});
