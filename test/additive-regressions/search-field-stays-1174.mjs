import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

// #1174: a filter is never applied while its search field is hidden.
const root = 'app/src/main/java/nl/atlas/gallery/';
const read = (file) => readFileSync(root + file, 'utf8');
const search = read('featuresearch/AtlasSearch.kt');
const bottom = read('featuresearch/AtlasBottomSearch.kt');
const host = read('BottomSearchHost.kt');

test('a header search that comes back with words or chips starts open, without the keyboard', () => {
  // FIND-COMBO-3 (#1920): chips filter without words, and each page has its own search.
  assert.match(search, /val filtering = query\.isNotBlank\(\) \|\| chipsActive/);
  assert.match(search, /var resumed by remember\(kept\) \{[\s\S]*?mutableStateOf\(headerSlot != null && !typing && filtering/);
  assert.match(search, /var expanded by remember\(kept\) \{ mutableStateOf\(initialExpanded \|\| typing \|\| resumed\) \}/);
  assert.match(search, /takeFocus = !resumed/);
  assert.match(search, /if \(takeFocus\) \{\s*focus\.requestFocus\(\)/);
});

test('Back belongs to an open photo, also when the filtered screen is mounted under it', () => {
  assert.match(search, /BackHandler\(enabled = expanded && !covered, onBack = onClose\)/);
  assert.match(search, /covered = bottom\?\.covered == true/);
});

test('typing survives a rebuilt header and ends with the page, the bar, Close and the keyboard', () => {
  assert.match(search, /bottom\?\.headerTyping = true\s*onQueryChange\(/);
  assert.match(search, /val close = \{\s*expanded = persistentInline\s*bottom\?\.headerTyping = false/);
  assert.match(search, /if \(wasShown && !shown\) state\.headerTyping = false/);
  assert.match(bottom, /state\.barHeightPx = 0\s*state\.headerTyping = false/);
  assert.match(host, /if \(shownPlace != place\) state\.headerTyping = false/);
});
