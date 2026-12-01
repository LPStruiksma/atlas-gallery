import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';

const root = join(dirname(fileURLToPath(import.meta.url)), '..', '..');
const read = (path) => readFileSync(join(root, path), 'utf8');
const rule = read('app/src/androidTest/java/nl/atlas/gallery/S24DisplayRule.kt');
const manifest = read('app/src/androidTest/AndroidManifest.xml');

test('S24 display rule keeps instrumented Compose activities awake through teardown', () => {
  assert.match(rule, /PowerManager\.SCREEN_BRIGHT_WAKE_LOCK/);
  assert.match(rule, /wakeLock\.acquire\(\)/);
  assert.match(rule, /wakeLock\.isHeld/);
  assert.match(rule, /wakeLock\.release\(\)/);
  assert.match(rule, /registerActivityLifecycleCallbacks/);
  for (const event of ['onActivityCreated', 'onActivityStarted', 'onActivityResumed',
    'onActivityPaused', 'onActivityStopped', 'onActivityDestroyed']) {
    assert.match(rule, new RegExp(event));
  }
  assert.match(rule, /isInteractive/);
  assert.match(rule, /hasWindowFocus\(\)/);
  assert.match(rule, /Type\.ime\(\)/);
  assert.match(rule, /currentState/);
  assert.match(rule, /catch \(failure: Throwable\)/);
  assert.match(rule, /AssertionError\([\s\S]*failure/);
  assert.match(manifest, /uses-permission android:name="android\.permission\.WAKE_LOCK"/);
});

test('both ActivityScenario teardown signatures run under the shared awake diagnostic rule', () => {
  const service = read('app/src/androidTest/java/nl/atlas/gallery/AiEditServiceJourneyTest.kt');
  const provenance = read('app/src/androidTest/java/nl/atlas/gallery/AiEditProvenanceJourneyTest.kt');
  assert.match(service, /S24DisplayRule\(\)/);
  assert.match(provenance, /S24DisplayRule\(\)/);
});
