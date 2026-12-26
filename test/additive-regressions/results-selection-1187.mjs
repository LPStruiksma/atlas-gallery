// SELECT-2 (#1187): search results select with the selection of Photos, never with their own.
// Fails on the source before it, where a long press on a result did nothing.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = (path) => readFileSync('app/src/main/java/nl/atlas/gallery/' + path, 'utf8');
const activity = read('MainActivity.kt');
const shared = read('ResultsSelection.kt');
const searchTab = read('SearchTabLayout.kt');
const drag = read('featuregrid/GridDragSelect.kt');
const grid = read('featuregrid/AtlasFeatureGrid.kt');
const face = read('featuresearch/face/FaceSearchResultsScreen.kt');
const similar = read('featurevisual/search/VisualSearchResultsScreen.kt');
// The page around both, with its grid and its photo (BRAND-V13, #799).
const page = read('featuresearch/ResultsPage.kt');

test('every result page binds the one GalleryBatchSelection of the app', () => {
  assert.match(activity, /fun resultsSelection\(place: String, [\s\S]{0,120}?\) = ResultsSelection\(/);
  for (const place of ['ResultsPlace.SEARCH', 'ResultsPlace.FACE', 'ResultsPlace.SIMILAR'])
    assert.ok(activity.includes(`resultsSelection(${place})`), place);
  assert.match(activity, /selection = selectionHere\.results\?\.let \{ resultsSelection\(it\) \}/, 'imported person');
  assert.match(shared, /GalleryBatchSelection\.of\(list, epoch, uris\)/);
  assert.match(shared, /now\.isCurrentFor\(list, epoch, true\)/);
});

test('the result pages use the shared bar and the shared long press and drag', () => {
  for (const [name, results] of Object.entries({ face, similar })) {
    assert.match(results, /SearchResultsPage\([\s\S]{0,400}?selection = selection/, name);
    assert.match(results, /ResultsGrid\([^)]*\bselection\b/, name);
    assert.match(results, /ResultTile\(selection, /, name);
  }
  assert.match(page, /\.gridSelection\(state, selection\?\.uris,/);
  assert.match(page, /\.resultTile\(selection, /);
  assert.match(page, /ResultsSelectionOverHeader\(selection\)/);
  assert.match(shared, /fun ResultsSelectionOverHeader\([^)]*\) = ResultsSelectionTopBar\(selection\b/);
  for (const [name, results] of Object.entries({ face, similar, page }))
    assert.doesNotMatch(results, /DragSelectRange|SamsungSelectionTopBar\(/, name);
  // The Search tab's own grid and the results time the press in the same way (#2250).
  assert.match(grid, /dragSelect\.Bind\(if \(onSelectionChange == null\) null else gridDragSelect\(/);
  assert.match(drag, /hold\.Bind\(if \(onSelectionChange == null\) null else gridDragSelect\(/);
  assert.match(drag, /internal fun Modifier\.gridSelection\(/);
  assert.match(shared, /SamsungSelectionTopBar\(/);
});

test('a selection has one home, compared with the place on screen as one value', () => {
  // Two or three more variables captured by the app's scaffold and it cannot start: the page's
  // body may hold 255 (BootstrapMethodError: bad parameter count 256).
  assert.match(activity, /var selectionHome by remember \{ mutableStateOf\(SelectionHome\(\)\) \}/);
  assert.match(activity, /if \(selectionHome != selectionHere\)/);
  assert.doesNotMatch(activity, /selectionAlbumRoute|selectionPersonOpening|selectionResultsPlace/);
});

test('face and similar results, also inside a page (#181), take the scaffold\'s place with its pill and its one message line', () => {
  // selection-result-snackbar-365 keeps the scaffold's own host the only one in MainActivity.
  assert.match(shared, /SelectionResultSnackbarHost\(messages, onRetryLocation = onRetryLocation\)/);
  assert.equal(shared.match(/SelectionResultSnackbarHost\(/g).length, 1);
  assert.match(activity, /ResultsSelectionLayer\(selection\.selecting, selectionResults,/);
  const scaffold = activity.indexOf('\n    Scaffold(');
  const pages = [...activity.matchAll(/ResultsPage\(selection\) \{/g)].map((found) => found.index);
  assert.equal(pages.length, 3);
  assert.match(activity, /ResultsPage\(selection\) \{ SearchInsideHost\(vm, [\s\S]{0,1400}?selection = selection,/);
  for (const page of pages) {
    const end = activity.indexOf('\n        return\n    }\n', page);
    assert.ok(page < end && end < scaffold, 'the page returns before the scaffold');
  }
});

test('the search is still while selecting and the keyboard leaves', () => {
  assert.match(activity, /tab == 3 -> \{\s*val selection = resultsSelection\(ResultsPlace\.SEARCH\)[\s\S]{0,400}?SearchTabLayout\([\s\S]{0,300}?selection = selection,/);
  assert.match(searchTab, /val selecting = selection\.selecting\s*KeyboardLeavesForSelection\(selecting\)/);
  assert.match(shared, /clearAndSetSemantics \{ contentDescription = name; disabled\(\) \}/);
  assert.match(shared, /if \(selecting\) \{\s*focus\.clearFocus\(\)\s*keyboard\?\.hide\(\)/);
});
