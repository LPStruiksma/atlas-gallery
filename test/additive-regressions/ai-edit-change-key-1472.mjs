// #1472: a saved keyed AI Edit service can change its key in place (no Remove + re-add).
// Runtime proof: ProviderKeyChangeTest (JVM, Robolectric) and AiEditSettingsEvidenceTest
// (emulator, synthetic keys, fake key check, isolated vault).
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = (p) => readFileSync(p, 'utf8');
const dir = 'app/src/main/java/nl/atlas/gallery/featureaiedit/settings/';
const panel = read(dir + 'AiEditSettingsPanel.kt');
const store = read(dir + 'ProviderSettingsStore.kt');
const evidence = read('app/src/androidTest/java/nl/atlas/gallery/AiEditSettingsEvidenceTest.kt');
const list = read('scripts/ui-evidence.d/190-ai-edit-settings.txt');
const arch = read('docs/ai-edit/ARCHITECTURE.md');

const body = (src, start) => {
  const at = src.indexOf(start);
  assert.ok(at >= 0, start);
  const next = src.indexOf('\n@Composable', at + start.length);
  return src.slice(at, next < 0 ? undefined : next);
};

test('service page offers Change key only for a keyed service, not while checking', () => {
  const page = body(panel, 'private fun ServicePage(');
  assert.match(page, /"Change key", "aie-change-key"/);
  assert.match(page, /profile\.authType != ProviderAuthType\.NONE/);
  assert.match(page, /enabled = !checking/);
  const unavailable = body(panel, 'private fun UnavailablePage(');
  assert.doesNotMatch(unavailable, /Change key/);
});

test('change form: blank secure field, candidate checked with the preset rule before any write', () => {
  const page = body(panel, 'private fun ChangeKeyPage(');
  assert.match(page, /remember \{ TextFieldState\(\) \}/);
  assert.doesNotMatch(page, /rememberSaveable \{ TextFieldState/);
  assert.match(page, /KeyField\(keyState/);
  assert.match(page, /ProviderKeyChecker\.normalizeKey/);
  const check = page.indexOf('checker.check(current, key, preset.keyCheck)');
  const write = page.indexOf('store.replaceKey(');
  assert.ok(check > 0 && write > check, 'check before replace');
  assert.match(page, /KeyCheckOutcome\.REJECTED/);
  assert.match(page, /if \(checking\) return/);
  assert.match(page, /NonCancellable/);
  assert.doesNotMatch(page, /Log\.[a-z]\([^)]*\bkey\b\)/);
});

test('store replaces only the key and never leaves the old verified status on a new key', () => {
  const fn = store.slice(store.indexOf('fun replaceKey('), store.indexOf('fun setDefault('));
  const unchecked = fn.indexOf('save(current.copy(keyStatus = KeyStatus.UNCHECKED))');
  const write = fn.indexOf('writeKey()');
  const final = fn.indexOf('save(updated)');
  assert.ok(unchecked > 0 && write > unchecked && final > write);
  assert.match(fn, /addSuppressed/);
});

test('evidence, render list and docs cover the change-key states', () => {
  for (const tag of ['change-key-form', 'change-key-ime', 'change-key-rejected',
    'change-key-checking', 'change-key-offline', 'change-key-fal']) {
    assert.ok(list.includes(`aie-1472-${tag}-light`), tag);
    assert.ok(list.includes(`aie-1472-${tag}-dark`), tag);
    assert.ok(evidence.includes(`aie-1472-${tag}-`), tag);
  }
  assert.match(arch, /Change key \(#1472\)/);
});
