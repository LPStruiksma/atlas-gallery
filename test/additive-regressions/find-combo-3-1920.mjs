// FIND-COMBO-3 (#1920): source contract for the shared chips on Pictures, an album page and
// the People tab. Fails on the source before it, where those three searches took words only.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = (path) => readFileSync('app/src/main/java/nl/atlas/gallery/' + path, 'utf8');
const activity = read('MainActivity.kt');
const overview = read('OverviewSearchHost.kt');
const peopleHome = read('featurepeopleui/PeopleHomeScreen.kt');
const peopleAlbum = read('featurepeopleui/PeopleAlbumSearch.kt');
const search = read('featuresearch/AtlasSearch.kt');
const bar = read('featuresearch/AtlasBottomSearch.kt');
const panel = read('featuresearch/ScopedFacetSearch.kt');
const routes = read('RotationRoutes.kt');

test('Pictures, album and People searches use the one chip panel, never a copy', () => {
  assert.match(activity, /suggestionsTool = \{\s*OverviewFacetPanel\(overviewSearch, pageTitle, pageSearch\.base, people,/);
  assert.match(overview, /ScopedFacetPanel\(search\.facets, people, suggestions,/);
  assert.match(peopleHome, /PeopleAlbumPanel\(tabSearch, photoIndex, coverPreview\)/);
  assert.match(peopleAlbum, /ScopedFacetPanel\(chips, emptyList\(\), state\.value,/);
});

test('header and bar draw the same scope chip and the heading names the scope', () => {
  assert.match(search, /if \(scopeChip != null\) AtlasSearchScopeInk\(scopeChip, scopeModifier\)/);
  assert.match(bar, /AtlasSearchPill\([\s\S]*?scopeChip = scopeChip,/);
  assert.match(panel, /"Inside \$scopeLabel, also matching"/);
});

test('the filter only ever sees the page\'s own photos', () => {
  assert.match(overview, /scopedMediaMatches\(base, library, people, query, AtlasSearchScope\.THIS_SCREEN,/);
  assert.match(overview, /rememberScopedFacetSuggestions\(base, people,/);
});

test('matching and People reads stay off the main thread and compare big lists by identity', () => {
  assert.match(overview, /withContext\(Dispatchers\.Default\) \{\s*scopedMediaMatches\(/);
  assert.match(overview, /withContext\(Dispatchers\.IO\) \{ from\.namedPhotos\(\) \}/);
  assert.match(overview, /LaunchedEffect\(CatalogSourceKey\(base\), CatalogSourceKey\(library\), CatalogSourceKey\(people\),/);
  assert.match(peopleAlbum, /withContext\(Dispatchers\.Default\) \{ index\.present\(chips\)/);
});

test('People is narrowed on whole membership, not on the strips the rows show', () => {
  const present = peopleHome.slice(peopleHome.indexOf('val inChips ='), peopleHome.indexOf('val filteredTiles ='));
  assert.match(present, /peopleInChips\?\.named/);
  assert.doesNotMatch(present, /PhotoRows/);
});

test('each page keeps its own search in the ViewModel only; Whole library ends it', () => {
  assert.match(activity, /vm\.rotation\.searchAt\(navigation\.depth, overviewRoute, grants,/);
  assert.match(activity, /kept = overviewSearch,\s*onClosed = \{ overviewSearch\.clear\(\) \}/);
  assert.match(activity, /search = overviewSearch,\s*albumSearch = rememberPeopleAlbumSearch\(/);
  assert.doesNotMatch(routes, /import android\.os\.Bundle|rememberSaveable/);
  assert.match(search, /if \(it == AtlasSearchScope\.LIBRARY\) kept\?\.clear\(\)/);
});

test('names that cannot be read yet are a wait, never "nobody is named"', () => {
  assert.match(activity, /rememberScopedNamedPeople\(discoveryHost, searchGrant, searchPeople\.words, discoveryRosterStatus\)/);
  // PERF-APP-2: the roster's own view of the status, without scan progress, keeps the pending flag.
  assert.match(activity, /val discoveryRosterStatus by[\s\S]{0,400}peoplePending = it\.peoplePending\)/);
  assert.match(overview, /status == null \|\| status\.peoplePending -> NamedRoster\.PENDING/);
  assert.match(overview, /fun namedPhotos\(\)[^\n]*if \(named\.roster == NamedRoster\.PENDING\) null/);
  assert.match(overview, /search\.follow\(named\)/);
});

test('a suggestion is counted next to the chosen chips and says where a same-named album is', () => {
  assert.match(panel, /countInside\(left, people, planned/);
  assert.match(peopleAlbum, /chosen\.copy\(albumLocations = emptySet\(\)\)\.withSuggestion\(suggestion\.source\)/);
  assert.match(panel, /albumTwins\(facets\.albumLocations \+ facets\.excludedAlbumLocations \+ suggestions\.mapNotNull/);
});
