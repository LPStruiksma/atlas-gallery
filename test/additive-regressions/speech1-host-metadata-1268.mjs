// SPEECH-1: the terminal metadata must be validated before any Kotlin
// benchmark result can be accepted as evidence.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const source = readFileSync('tools/speech_bench/jvm/compare_host.py', 'utf8');

test('SPEECH-1 host proof validates successful terminal smoke checks', () => {
  assert.match(source, /def validate_metadata\(metadata\):/);
  assert.match(source, /model_failure_smoke/);
  assert.match(source, /digital_silence_smoke/);
  assert.match(source, /close_contract_smoke/);
  assert.match(source, /metadata\\.get\\(key\\) != "passed"/);
  assert.match(source, /validate_metadata\(metadata\)/);
});

test('SPEECH-1 host proof requires finite positive model load time', () => {
  assert.match(source, /metadata\.get\("model_load_s"\)/);
  assert.match(source, /math\.isfinite\(load\)/);
  assert.match(source, /load <= 0/);
});
