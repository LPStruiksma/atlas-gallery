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
const host = read('app/src/main/java/nl/atlas/gallery/BottomSearchHost.kt');
const overSlab = read('app/src/main/java/nl/atlas/gallery/featuredesign/AtlasSearchBarOverSlab.kt');
const declared = read('scripts/ui-evidence.d/660-search-under-thumb.txt');

test('the sphere opens the current screen\'s own AtlasSearch, else the Search tab', () => {
  assert.match(activity, /destination == AtlasDestination\.SEARCH && bottomSearch\.requestOpen\(\)/);
  assert.match(bottom, /val entry = entries\.lastOrNull\(\) \?: return false/);
  // Only anchored searches register; the inline global Search never does.
  assert.match(search, /LocalAtlasBottomSearch\.current\.takeIf \{ !persistentInline && !initialExpanded \}/);
});

test('the bar sits right above the slab, which rides on the keyboard; the sphere leaves the slab', () => {
  assert.match(activity, /AtlasGalleryNavigation\([\s\S]{0,120}searchOpen = bottomSearch\.open,\s*searchBar = \{ AtlasBottomSearchPanel\(bottomSearch\) \}/);
  assert.match(design, /AtlasSearchBarOverSlab\(searchOpen, searchBar\)/);
  // The keyboard moves the pair while placing; it never resizes the screen per frame.
  assert.match(overSlab, /val y = -lift\(\)[\s\S]*?barPlaceables\.forEach \{ it\.place\(0, y\) \}/);
  assert.match(overSlab, /layout\(width, barHeight \+ slabHeight\)/);
  assert.match(design, /if \(!searchOpen\) AtlasSearchSphere\(/);
  // The system must not push the window up for the same keyboard.
  assert.match(overSlab, /AtlasWindowStaysPut\(searchOpen \|\| riding\)/);
});

test('opens focused with the keyboard and grows from the sphere in 200 ms', () => {
  assert.match(bottom, /if \(state\.takeFocusRequest\(\)\) \{\s*focus\.requestFocus\(\)\s*keyboard\?\.show\(\)/);
  assert.match(bottom, /const val ATLAS_BOTTOM_SEARCH_GROW_MS = AtlasMotion\.RIGID_MS/);
  assert.match(read('app/src/main/java/nl/atlas/gallery/featuredesign/AtlasMotion.kt'), /const val RIGID_MS = 200/);
  assert.match(bottom, /expandHorizontally\(AtlasMotion\.rigid\(ATLAS_BOTTOM_SEARCH_GROW_MS\), expandFrom = Alignment\.End\)/);
});

test('Back after the keyboard closes the bar as FIND-5 does; route changes close it', () => {
  // An open photo keeps Back: the filtered screen is mounted under it before it closes.
  assert.match(bottom, /BackHandler\(enabled = state\.open && !state\.covered\) \{ state\.dismiss\(\) \}/);
  assert.match(bottom, /BackHandler\(enabled = state\.isActive\(entry\) && !state\.covered\) \{ state\.dismiss\(\) \}/);
  assert.match(host, /state\.covered = photoOpen/);
  assert.match(bottom, /entry\?\.onDismiss\?\.invoke\(\)/);
  assert.match(bottom, /entry\.onDismiss = onClose/);
  assert.match(search, /AtlasBottomSearchRegistration\([\s\S]*?onClose = close,/);
  // Another page or another photo grant resets the query too; the selection bar only hides the bar.
  assert.match(host, /val place = page to grants[\s\S]*?LaunchedEffect\(place\)[\s\S]*?state\.dismissForRoute\(\)/);
  assert.match(activity, /rememberBottomSearch\(vm\.rotation,\s*"\$overviewRoute:\$\{navigation\.depth\}:\$\{navigation\.current\.page\}:\$trashOpen:\$\{storyPlayback\.route\?\.storyKey\}",\s*grants, photoOpen = viewerUri != null\)/);
  // A rotation keeps the text (ROT-1), so it keeps the bar that shows it.
  assert.match(host, /AtlasBottomSearchState\(reopen = rotation\.bottomSearchOpen\)/);
});

test('Whole library keeps main\'s handoff and the no-results state offers it', () => {
  // The header handoff is unchanged: clear person/album/query, open tab 3.
  assert.match(activity, /requested == AtlasSearchScope\.LIBRARY[\s\S]*?overviewSearch\.query = ""[\s\S]*?tab = 3/);
  // #180: the page's search says it (OverviewSearchHost), also for a described scene.
  assert.match(activity, /barNoMatchText = pageSearch\.barNoMatchText\(\)/);
  assert.match(read('app/src/main/java/nl/atlas/gallery/OverviewSearchHost.kt'),
    /fun barNoMatchText\(\)[\s\S]{0,200}steadyNoMatchText\([\s\S]{0,200}"No pictures match \$\{search\.described\}"/);
  assert.match(bottom, /onClick = \{ onScope\(AtlasSearchScope\.LIBRARY\) \}/);
});

test('every brief state is declared as S24+ evidence', () => {
  for (const mode of ['light', 'dark']) {
    for (const state of ['collapsed', 'keyboard', 'results', 'after-photo', 'selection', 'back1', 'back2', 'history',
      'no-results', 'whole-library', 'collections', 'album', 'keyboard-font200', 'no-results-font200']) {
      assert.match(declared, new RegExp(`^l7-660-${state}-${mode}$`, 'm'));
    }
  }
  assert.match(declared, /^l7-660-reduced-motion$/m);
});

test('outside query changes reach the open bar; every scope feeds no-results; the suite entries exist', () => {
  assert.match(bottom, /LaunchedEffect\(query\) \{[\s\S]{0,120}bottomSearchAcknowledge\(state\.sent, query, shown\.text\)/);
  // Face results own the whole screen (no slab, so no bar).
  for (const file of ['featurealbums/AtlasAlbumsScreen.kt', 'featurepeopleui/PeopleHomeScreen.kt', 'PersonPageRoute.kt',
    'PersonPageScreen.kt', 'featurestories/AtlasStoriesScreen.kt', 'featurealbums/HideAlbumsScreen.kt']) {
    assert.match(read(`app/src/main/java/nl/atlas/gallery/${file}`), /barNoMatchText = (?:steadyNoMatchText\(\s*)?if /, file);
  }
  for (const tag of ['faces', 'picture', 'details']) assert.match(host, new RegExp(`"atlas-bottom-search-${tag}"`));
  assert.match(activity, /BottomSearchEntryActions\(bottomSearch,\s*onFaces = /);
});

test('every screen whose search can open in the bar hands Whole library to the host', () => {
  for (const file of ['featurealbums/AtlasAlbumsScreen.kt', 'featurepeopleui/PeopleHomeScreen.kt', 'PersonPageRoute.kt',
    'PersonPageScreen.kt', 'featurestories/AtlasStoriesScreen.kt', 'featurealbums/HideAlbumsScreen.kt',
    'featuresearch/face/FaceSearchResultsScreen.kt']) {
    assert.match(read(`app/src/main/java/nl/atlas/gallery/${file}`), /onScopeChange = \{/, file);
  }
  const stories = read('app/src/main/java/nl/atlas/gallery/featurestories/AtlasStoriesScreen.kt');
  assert.match(stories, /scope == AtlasSearchScope\.LIBRARY && onSearchWholeLibrary != null\) \{\s*searchText = ""/);
  assert.match(activity, /onSearchWholeLibrary = \{\s*vm\.jumpNav\(\)\s*storiesOpen = false\s*overviewSearch\.query = ""/);
});

test('Details opens the Search tab\'s filters; the bar reads field, scopes, Close, list', () => {
  assert.match(activity, /searchFiltersRequested = true/);
  assert.match(activity, /openFiltersRequested = searchFiltersRequested/);
  assert.match(bottom, /semantics \{ traversalIndex = -3f \}\.testTag\("atlas-scoped-search-field"\)/);
  assert.match(bottom, /semantics \{ isTraversalGroup = true; traversalIndex = -1f \}/);
  assert.match(bottom, /closeModifier = Modifier\.size\(AtlasTokens\.Spacing\.MinimumTarget\)\s*\.semantics \{ traversalIndex = -0\.5f \}/);
  assert.match(search, /onClick = onClose, modifier = closeModifier\.testTag\("atlas-search-close"\)/);
});

test('one search look: the bar and the header share the pill, never both open', () => {
  assert.equal((search.match(/AtlasSearchPill\(/g) ?? []).length, 2, 'the pill and its use in the header');
  assert.match(bottom, /AtlasSearchPill\(/);
  assert.match(search, /onOpened = \{ expanded = false \}/);
  assert.match(search, /if \(bottom\?\.focusIfActive\(bottomEntry\) != true\) expanded = true/);
});

test('the recovery matrix captures are declared', () => {
  for (const state of ['stories-no-results', 'stories-whole-library', 'suite-faces', 'suite-picture', 'suite-details',
    'album-selection', 'recovery-loading', 'recovery-error', 'recovery-permission', 'recovery-granted',
    'expanding', 'expanded']) {
    assert.match(declared, new RegExp(`^l7-660-${state}-light$`, 'm'));
  }
});
