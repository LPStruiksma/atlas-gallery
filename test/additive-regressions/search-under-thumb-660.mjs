// BRAND-L7 (#660, Quiet Frame v3 Structure 4): source contract for the search
// bar under the thumb. Fails on main, where the sphere only opens the Search tab.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = (path) => readFileSync(path, 'utf8');
const bottom = read('app/src/main/java/nl/atlas/gallery/featuresearch/AtlasBottomSearch.kt');
const search = read('app/src/main/java/nl/atlas/gallery/featuresearch/AtlasSearch.kt');
const design = read('app/src/main/java/nl/atlas/gallery/featuredesign/AtlasGalleryDesign.kt');
const activity = read('app/src/main/java/nl/atlas/gallery/MainActivity.kt');
const declared = read('scripts/ui-evidence.d/660-search-under-thumb.txt');

test('the sphere opens the current screen\'s own AtlasSearch, else the Search tab', () => {
  assert.match(activity, /destination == AtlasDestination\.SEARCH && bottomSearch\.requestOpen\(\)/);
  assert.match(bottom, /val entry = entries\.lastOrNull\(\) \?: return false/);
  // Only anchored searches register; the inline global Search never does.
  assert.match(search, /LocalAtlasBottomSearch\.current\.takeIf \{ !persistentInline && !initialExpanded \}/);
});

test('the bar sits right above the slab, which rides on the keyboard; the sphere leaves the slab', () => {
  assert.match(activity, /Column\(if \(bottomSearch\.open\) Modifier\.imePadding\(\) else Modifier\) \{\s*\/\/[^\n]*\n\s*AtlasBottomSearchPanel\(bottomSearch/);
  assert.match(activity, /searchOpen = bottomSearch\.open/);
  assert.match(design, /if \(!searchOpen\) AtlasSearchSphere\(/);
});

test('opens focused with the keyboard and grows from the sphere in 200 ms', () => {
  assert.match(search, /focus\.requestFocus\(\)/);
  assert.match(search, /keyboard\?\.show\(\)/);
  assert.match(bottom, /const val ATLAS_BOTTOM_SEARCH_GROW_MS = 200/);
  assert.match(bottom, /expandHorizontally\(tween\(ATLAS_BOTTOM_SEARCH_GROW_MS\), expandFrom = Alignment\.End\)/);
});

test('Back after the keyboard closes the bar as FIND-5 does; route changes close it', () => {
  assert.match(bottom, /BackHandler\(enabled = state\.open\) \{ state\.dismiss\(\) \}/);
  assert.match(bottom, /entry\?\.onDismiss\?\.invoke\(\)/);
  assert.match(search, /bottomEntry\.onDismiss = close/);
  assert.match(activity, /LaunchedEffect\(bottomSearchRoute\) \{ bottomSearch\.dismissForRoute\(\) \}/);
  // A grant change resets the query too; the selection bar only hides the bar.
  assert.match(activity, /val bottomSearchRoute = "\$overviewRoute:\$searchGrant:/);
  assert.doesNotMatch(activity, /bottomSearchRoute[^\n]*batchSelection/);
});

test('Whole library keeps main\'s handoff and the no-results state offers it', () => {
  // The header handoff is unchanged: clear person/album/query, open tab 3.
  assert.match(activity, /requested == AtlasSearchScope\.LIBRARY[\s\S]*?overviewQuery = ""[\s\S]*?tab = 3/);
  assert.match(activity, /noResults = scopedActive && !scopedPending && visible\.isEmpty\(\)/);
  assert.match(search, /No \$noResultsNoun match/);
  assert.match(search, /noResultsNoun: String = "pictures"/);
  assert.match(search, /onClick = \{ onScope\(AtlasSearchScope\.LIBRARY\) \}/);
});

test('every brief state is declared as S24+ evidence', () => {
  for (const mode of ['light', 'dark']) {
    for (const state of ['collapsed', 'keyboard', 'results', 'selection', 'back1', 'back2', 'history',
      'no-results', 'whole-library', 'collections', 'album', 'keyboard-font200', 'no-results-font200']) {
      assert.match(declared, new RegExp(`^l7-660-${state}-${mode}$`, 'm'));
    }
  }
  assert.match(declared, /^l7-660-reduced-motion$/m);
});

test('outside query changes reach the open bar; every scope feeds no-results; the suite entries exist', () => {
  assert.match(search, /LaunchedEffect\(query\) \{\s*when \(val acked = bottomSearchAcknowledge\(sent, query, field\.text\)\)/);
  for (const file of ['featurealbums/AtlasAlbumsScreen.kt', 'featurepeopleui/PeopleHomeScreen.kt', 'PersonPageRoute.kt',
    'PersonPageScreen.kt', 'featurestories/AtlasStoriesScreen.kt', 'featurealbums/HideAlbumsScreen.kt',
    'featuresearch/face/FaceSearchResultsScreen.kt']) {
    assert.match(read(`app/src/main/java/nl/atlas/gallery/${file}`), /noResults = /, file);
  }
  for (const tag of ['faces', 'picture', 'details']) assert.match(activity, new RegExp(`"atlas-bottom-search-${tag}"`));
  assert.match(activity, /entryActions = if \(declutterFolder != null\) emptyList\(\)/);
});

test('every screen whose search can open in the bar hands Whole library to the host', () => {
  for (const file of ['featurealbums/AtlasAlbumsScreen.kt', 'featurepeopleui/PeopleHomeScreen.kt', 'PersonPageRoute.kt',
    'PersonPageScreen.kt', 'featurestories/AtlasStoriesScreen.kt', 'featurealbums/HideAlbumsScreen.kt',
    'featuresearch/face/FaceSearchResultsScreen.kt']) {
    assert.match(read(`app/src/main/java/nl/atlas/gallery/${file}`), /onScopeChange = \{/, file);
  }
  const stories = read('app/src/main/java/nl/atlas/gallery/featurestories/AtlasStoriesScreen.kt');
  assert.match(stories, /scope == AtlasSearchScope\.LIBRARY && onSearchWholeLibrary != null\) \{\s*searchText = ""/);
  assert.match(activity, /onSearchWholeLibrary = \{\s*storiesOpen = false\s*overviewQuery = ""/);
});

test('Details opens the Search tab\'s filters; the bar reads field, scopes, Close, list', () => {
  assert.match(activity, /searchFiltersRequested = true/);
  assert.match(activity, /openFiltersRequested = searchFiltersRequested/);
  assert.match(search, /semantics \{ traversalIndex = -3f \}\.testTag\("atlas-scoped-search-field"\)/);
  assert.match(search, /semantics \{ isTraversalGroup = true; traversalIndex = -1f \}/);
  assert.match(search, /semantics \{ traversalIndex = -0\.5f \}\.testTag\("atlas-search-close"\)/);
});

test('the recovery matrix captures are declared', () => {
  for (const state of ['stories-no-results', 'stories-whole-library', 'suite-faces', 'suite-picture', 'suite-details',
    'album-selection', 'recovery-loading', 'recovery-error', 'recovery-permission', 'recovery-granted',
    'expanding', 'expanded']) {
    assert.match(declared, new RegExp(`^l7-660-${state}-light$`, 'm'));
  }
});
