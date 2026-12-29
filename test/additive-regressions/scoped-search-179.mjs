import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

// FIND-0 fails on the pre-feature source: one shared search surface, with
// scoped default and explicit library escape, must appear on the overview routes.
const source = (p) => readFileSync(p, 'utf8');
const search = source('app/src/main/java/nl/atlas/gallery/featuresearch/AtlasSearch.kt');
const scoped = source('app/src/main/java/nl/atlas/gallery/featuresearch/ScopedSearch.kt');
const main = source('app/src/main/java/nl/atlas/gallery/MainActivity.kt');
// #1920: MainActivity's scoped matching moved here, off the AtlasApp method.
const overview = source('app/src/main/java/nl/atlas/gallery/OverviewSearchHost.kt');
const albums = source('app/src/main/java/nl/atlas/gallery/featurealbums/AtlasAlbumsScreen.kt');
const people = source('app/src/main/java/nl/atlas/gallery/featurepeopleui/PeopleHomeScreen.kt');
const stories = source('app/src/main/java/nl/atlas/gallery/featurestories/AtlasStoriesScreen.kt');
const trash = source('app/src/main/java/nl/atlas/gallery/DeclutterScreen.kt');
const nativePerson = source('app/src/main/java/nl/atlas/gallery/PersonPageRoute.kt');
const personPage = source('app/src/main/java/nl/atlas/gallery/PersonPageScreen.kt');
const hiddenAlbums = source('app/src/main/java/nl/atlas/gallery/featurealbums/HideAlbumsScreen.kt');
const faceResults = source('app/src/main/java/nl/atlas/gallery/featuresearch/face/FaceSearchResultsScreen.kt');
const visualResults = source('app/src/main/java/nl/atlas/gallery/featurevisual/search/VisualSearchResultsScreen.kt');
const findSimilar = source('app/src/main/java/nl/atlas/gallery/featuresearch/visual/FindSimilarRoute.kt');
const searchTab = source('app/src/main/java/nl/atlas/gallery/SearchTabLayout.kt');
assert.match(search, /fun AtlasSearch\(/);
assert.match(search, /AtlasSearchScope\.THIS_SCREEN/);
assert.match(search, /AtlasSearchScope\.LIBRARY/);
assert.match(search, /selectedScope: AtlasSearchScope\?/);
assert.match(search, /val scope = selectedScope \?: localScope/);
for (const tool of ['textTool', 'faceTool', 'imageTool', 'filtersTool', 'historyTool', 'suggestionsTool']) {
  assert.ok(search.includes(tool), 'extensible tool slot ' + tool);
}
assert.match(scoped, /fun scopedMediaMatches\(/);
assert.match(scoped, /searchWithFacets\(/);
assert.match(scoped, /fun scopedNameMatches\(/);
assert.match(main, /AtlasSearch\(/); // Pictures, album, person, Search destination shell
assert.match(main, /selectedScope = overviewSearch\.scope,/);
// NAV-1 (#1808): a jump pushes on the one back stack, so Back returns to the origin.
assert.match(main, /onSearchWholeLibrary = \{ vm\.jumpNav\(\); tab = 3 \}/);
// #1920: words or chips make the page's own search active.
assert.match(main, /val scopedActive = overviewSearch\.active &&\s*\(tab == 0 \|\| personFilter != null\)/);
assert.match(main, /query = overviewSearch\.query,/);
assert.match(main, /photoCount = if \(searchActive\) visible\.size else null,[\s\S]*?key\(CatalogSourceKey\(visible\)\)/);
assert.equal(searchTab.match(/if \(photoCount != null\) (?:photos\(\)|\{\s*orderLine\(panel, selection\)\s*photos\(\))/g)?.length, 2);
assert.match(albums, /AtlasSearch\(/); // Albums list
assert.match(albums, /scope == AtlasSearchScope\.LIBRARY\) onSearchWholeLibrary\?\.invoke\(\)/);
assert.match(people, /AtlasSearch\(/); // People tab
assert.match(people, /scope == AtlasSearchScope\.LIBRARY\) onSearchWholeLibrary\?\.invoke\(\)/);
assert.match(stories, /AtlasSearch\(/); // Stories collection
assert.match(trash, /AtlasSearch\(/); // Trash review
// Native person pages and secondary list routes must not bypass search.
assert.match(nativePerson, /scopedMediaMatches\(/);
assert.match(nativePerson, /facetPeople: List<PersonEntry>/);
assert.match(personPage, /searchAction: \(@Composable \(\) -> Unit\)\?/);
assert.match(personPage, /AtlasSearch\(/);
assert.match(personPage, /scopedNamedMatches\(/);
assert.match(hiddenAlbums, /AtlasSearch\(/);
assert.match(hiddenAlbums, /scopedNamedMatches\(/);
assert.match(main, /facetPeople = people/);
// Both result grids must filter their already-ranked authorized result lists.
assert.match(faceResults, /scopedMediaMatches\(/);
assert.match(faceResults, /AtlasSearch\(/);
assert.match(findSimilar, /scopedMediaMatches\(/);
assert.match(visualResults, /AtlasSearch\(/);

// Regression: folder/person scope escalation cannot leave the narrow route active.
assert.match(main, /onScopeChange = \{ requested ->[\s\S]*?requested == AtlasSearchScope\.LIBRARY[\s\S]*?personFilter = null[\s\S]*?album = null[\s\S]*?albumVolume = null[\s\S]*?tab = 3/);
// #180: the page's words, chips and described scenes come as one value.
assert.match(main, /rememberPageSearch\(overviewSearch, scopedActive, overviewBase, sorted, people,/);
assert.match(overview, /val words = rememberOverviewMatches\(search, active, base, library, people,/);
assert.match(overview, /scopedMediaMatches\(base, library, people, query, AtlasSearchScope\.THIS_SCREEN,/);
// Global Search remains inline even when expanded chrome is dismissed.
assert.match(search, /persistentInline: Boolean = false/);
assert.match(search, /if \(persistentInline\) \{\s*contents\(\)/);
// #1187: while results are being selected the search rests, readable, in the same place.
assert.match(main, /tab == 3 -> \{\s*val selection = resultsSelection\(ResultsPlace\.SEARCH\)[\s\S]{0,400}?SearchTabLayout\([\s\S]{0,300}?selection = selection,[\s\S]{0,120}?controls = \{\s*AtlasSearch\([\s\S]*?persistentInline = true,[\s\S]*?textTool = \{\s*LocalSearchControls\(/);
assert.match(searchTab, /KeyboardLeavesForSelection\(selecting\)/);
// Upright, and in a short window, where they also scroll away with the photos.
assert.match(searchTab, /Column\(Modifier\.restsWhileSelecting\(selecting\)\) \{ controls\(\) \}/);
assert.match(searchTab, /Column\(Modifier\.fillMaxWidth\(\)\.restsWhileSelecting\(selecting\)\) \{\s*controls\(\)/);

console.log('FIND-0 shared-scoped-search contract passed');
