import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

// TIPS-1: every gesture in the permanent reference must have eligible contextual
// copy. This guards presentation coverage, not performed-gesture recognition.
const read = (path) => readFileSync(new URL(`../../${path}`, import.meta.url), 'utf8');
const main = read('app/src/main/java/nl/atlas/gallery/MainActivity.kt');
const tips = read('app/src/main/java/nl/atlas/gallery/GestureTips.kt');
const catalog = read('app/src/main/java/nl/atlas/gallery/GestureHelpCatalog.kt');

const kinds = tips.match(/enum class Kind\s*\{([^}]+)\}/s)?.[1]
  .split(',').map(kind => kind.trim()).filter(Boolean);
assert.ok(kinds?.length, 'GestureTips.Kind must enumerate the gestures');

test('each reference gesture has eligible contextual copy', () => {
  const hints = main.slice(main.indexOf('val tipCopy = when ('), main.indexOf('CompositionLocalProvider(LocalSearchHistory'));
  const candidates = main.slice(main.indexOf('val tipCandidates:'), main.indexOf('val tipBlocked ='));
  for (const kind of kinds) {
    assert.match(hints, new RegExp(`GestureTips\\.Kind\\.${kind}\\s*->\\s*"`), `missing hint for ${kind}`);
    assert.match(candidates, new RegExp(`GestureTips\\.Kind\\.${kind}\\b`), `missing screen eligibility for ${kind}`);
  }
  assert.equal((catalog.match(/GestureHelpEntry\(/g) || []).length - 1, kinds.length);
});
