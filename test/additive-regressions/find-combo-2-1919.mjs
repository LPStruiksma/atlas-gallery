import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

// FIND-COMBO-2 (#1919) fails on the pre-feature source: one date parser and one
// Together/Either mode, shared by the global Search tab and every scoped bar.
const source = (p) => readFileSync(p, 'utf8');
const dir = 'app/src/main/java/nl/atlas/gallery/';
const phrase = source(dir + 'featuresearch/SearchDatePhrase.kt');
const engine = source(dir + 'featuresearch/LocalFacetedSearch.kt');
const scoped = source(dir + 'featuresearch/ScopedFacetSearch.kt');
const global = source(dir + 'featuresearch/LocalSearchControls.kt');
assert.match(phrase, /fun parseSearchDatePhrase\(/);
assert.match(phrase, /fun describeSearchDateWindow\(/);
assert.match(engine, /enum class SearchPeopleMode \{ TOGETHER, EITHER \}/);
// The engine reads the mode in one place, before any people maths.
assert.match(engine, /val filters = filters\.resolvedPeopleMode\(\)/);
assert.match(scoped, /fun scopedDateSuggestion\(/);
assert.match(scoped, /fun SearchPeopleModeSwitch\(/);
assert.match(scoped, /dateWindow != null/); // a date chip is a scoped chip
assert.match(global, /scopedDateSuggestion\(filters, filters\.text, dateNowMillis\)/);
assert.match(global, /SearchPeopleModeSwitch\(/);
// Every scoped bar wires the typed words so a Date pick keeps the leftover words.
for (const f of ['PersonPageRoute.kt', 'featuresearch/face/FaceSearchResultsScreen.kt',
  'featuresearch/visual/FindSimilarRoute.kt']) {
  const text = source(dir + f);
  const [, words, narrowed] = text.match(/typed = (\w+), onTypedChange = \{ (?:\1 = it|(narrow\(query = it\))) \}/) ?? [];
  assert.ok(words, f);
  // #177: results narrow through one function, which also goes to the top of the shorter list.
  if (narrowed) assert.match(text, new RegExp(`fun narrow\\(query: String = ${words},[^)]*\\) \\{[^}]*\\b(?:${words}|filter\\.query) = query\\n`), f);
  // The words may live with the search instead of in the screen; then the screen reads them from there.
  if (narrowed && text.includes("filter.query = query")) assert.match(text, new RegExp(`val ${words} = filter\\.query\\n`), f);
}
