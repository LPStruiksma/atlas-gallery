import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

// #2200: the JVM test mounts the real pages in its own Scaffold; this pins that MainActivity
// wires the same three ends, and that every scrolling page over the bar asks for the room.
const read = (path) => readFileSync(new URL(`../../${path}`, import.meta.url), 'utf8');
const app = 'app/src/main/java/nl/atlas/gallery/';
const main = read(`${app}MainActivity.kt`);

test('MainActivity reports its result cards, hands the room to its pages and holds it under a finger', () => {
  assert.match(main, /val resultClearance = rememberAtlasResultClearance\(\)/);
  assert.match(main, /snackbarHost = \{\s*Column\(Modifier\.reportsResultCards\(resultClearance\)\) \{/);
  assert.match(main, /LocalAtlasResultClearance provides resultClearance\) \{/);
  assert.match(main, /val contentModifier = [^\n]*\.holdsResultRoom\(resultClearance\)/);
});

test('Collections, Albums, People and the three Pictures grids keep the room below their last row', () => {
  for (const page of [
    'featuredesign/CollectionsLanding.kt', 'featurealbums/AtlasAlbumsScreen.kt',
    'featurepeopleui/PeopleHomeScreen.kt', 'featuregrid/AtlasTimelineGallery.kt',
    'featuregrid/AtlasRatioGallery.kt', 'featuregrid/AtlasFeatureGrid.kt',
  ]) {
    assert.match(read(app + page), /contentPadding = [\s\S]{0,320}?\)\s*\.aboveResultCards\(\)/, page);
  }
});

test('Hidden keeps its last photos and its Unhide row above the bar and a card', () => {
  const hidden = read(`${app}featurealbums/HiddenMediaScreen.kt`);
  assert.match(hidden, /val overBar = PaddingValues\(bottom = 8\.dp \+ LocalAtlasBottomChrome\.current\)\.aboveResultCards\(\)/);
  assert.match(hidden, /contentPadding = if \(selecting\) PaddingValues\(bottom = 8\.dp\) else overBar/);
  assert.match(hidden, /Row\(Modifier\.fillMaxWidth\(\)\.padding\(overBar\)/);
});

test('the emulator journey saves exactly the pictures its manifest declares', () => {
  const journey = read('app/src/androidTest/java/nl/atlas/gallery/ResultCardClearanceJourneyTest.kt');
  const declared = read('scripts/ui-evidence.d/2200-result-card-clearance.txt')
    .split('\n').filter((line) => line && !line.startsWith('#')).sort();
  const looks = ['light', 'dark200'];
  const pages = ['albums', 'collections', 'pictures', 'people'];
  for (const page of pages) assert.match(journey, new RegExp(`"result-card-2200-\\$[^\\n]*-${page}\\.png"`));
  assert.equal(journey.match(/"result-card-2200-/g).length, pages.length);
  assert.deepEqual(declared, looks.flatMap((look) => pages.map((page) => `result-card-2200-${look}-${page}`)).sort());
});
