// KEEP-2 (#2266): a search belongs to the photo access it was typed on. A newer library alone never
// clears it, another photo access always does, and nothing about a search is written to disk.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = name => readFileSync(new URL('../../app/src/main/java/nl/atlas/gallery/' + name, import.meta.url), 'utf8');
const main = read('MainActivity.kt');
const tab = read('SearchTab.kt');
const follow = read('featuresearch/ResultsAfterLibraryChange.kt');
const rotation = read('RotationRoutes.kt');
const retention = read('SearchRetention.kt');
const face = read('featuresearch/face/FaceSearchSession.kt');
const similar = read('featuresearch/visual/FindSimilarSession.kt');
const scene = read('featuresearch/scene/SceneSearchSession.kt');

test('KEEP-2 the Search tab is scoped to the photo access, not to one library', () => {
  assert.match(main, /rememberSearchTabSession\(vm\.rotation, selectionGrantBits\.takeIf \{ access \}, peopleGeneration\)/);
  assert.doesNotMatch(main, /GrantScopedSearchSession\(/, 'a session in AtlasApp would be cleared by its own rules');
  assert.match(main, /rememberSearchTabResults\(searchActive, searchFacets to searchTab\.access,/);
  assert.match(main, /\.orderSearch\([\s\S]{0,400}?library = sorted\)/, 'scenes are the rows of the library as it is now');
});

test('KEEP-2 a search on a page keeps its place too', () => {
  assert.match(main, /val keepPlaceFor = pageSearch\.placeIn\(grants, openOrder/);
  assert.match(read('OverviewSearchHost.kt'), /if \(active \|\| visit\) listOf\(grants, sort, seed, search,/);
});

test('KEEP-2 results end with their photo access and with nothing else', () => {
  for (const [name, session] of Object.entries({ face, similar, scene })) {
    assert.match(session, /port\.access\(\) [!=]= (?:current\.)?access/, `${name} compares the photo access`);
    assert.match(session, /fun access\(\): Any\? = live(?:Epoch|Scope)\(\)/,
      `${name}: a port that does not know its photo access ends its results with every library`);
  }
  assert.match(rotation, /!grants\.hasAny \|\| !showable \|\| gate\.grants != grants -> ResultsFence\.CLOSE/);
  const close = retention.match(/ResultsFence\.CLOSE -> \{[\s\S]*?\n            \}/)?.[0];
  assert.ok(close, 'missing the fence that closes results');
  assert.match(close, /closeRetainedSearch\(\)[\s\S]*searchEnded = true/, 'an ended search says why');
});

test('KEEP-2 both person pages keep their search in the ViewModel', () => {
  assert.equal(main.match(/search = vm\.rotation\.rememberPersonSearch\(/g)?.length, 2);
  assert.match(rotation, /personSearches\.filterValues \{ it\.grants != grants \}\.forEach \{ \(of, search\) ->\s*personSearches\.remove\(of\)/);
});

test('KEEP-2 nothing about a search is saved', () => {
  for (const source of [tab, follow, rotation, retention, face, similar, scene]) {
    assert.doesNotMatch(source,
      /rememberSaveable|SavedStateHandle|SharedPreferences|android\.os\.Bundle|java\.io\.File|SQLite/);
  }
});
