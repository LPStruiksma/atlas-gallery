import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

// #365 DESIGN-10c: selection batch results are one honest snackbar above the
// visible pill (selection pill or nav pill), never a Toast and never an Undo.
const read = (path) => readFileSync(new URL(`../../${path}`, import.meta.url), 'utf8');
const main = read('app/src/main/java/nl/atlas/gallery/MainActivity.kt');
const host = read('app/src/main/java/nl/atlas/gallery/featureorganization/SelectionResultSnackbar.kt');
// LIMIT-1 (#1196): Trash, Favourite, Copy and Move of a selection run in rounds. The four
// launchers left MainActivity; every one of their results is shown by showBatchResult.
const batch = read('app/src/main/java/nl/atlas/gallery/featureorganization/MediaStoreBatchRounds.kt');
const rounds = read('app/src/main/java/nl/atlas/gallery/featureorganization/BatchRoundCoordinator.kt');
const journey = read('app/src/androidTest/java/nl/atlas/gallery/SelectionResultSnackbarJourneyTest.kt');
const evidence = read('scripts/ui-evidence.d/365-selection-result.txt');

/** Body of the first `fun name(` or `val name = ...` block, by brace matching. */
function block(source, header) {
  const start = source.indexOf(header);
  assert.notEqual(start, -1, `missing ${header}`);
  const open = source.indexOf('{', start);
  let depth = 0;
  for (let i = open; i < source.length; i++) {
    if (source[i] === '{') depth++;
    else if (source[i] === '}' && --depth === 0) return source.slice(start, i + 1);
  }
  throw new Error(`unbalanced ${header}`);
}

const flows = [
  'fun finishAlbumTransfer(',
  'fun shareBatch(',
  'fun transferBatch(',
];

test('selection batch flows report through the snackbar, not Toasts', () => {
  for (const header of flows) {
    const body = block(main, header);
    assert.doesNotMatch(body, /Toast\./, `${header} still shows a Toast`);
    // ALBUM-M1e (#1966): `results` is the viewer's own line for the item open there, else selectionResults.
    assert.match(body, /\b(selectionResults|results(\(\))?)\.show\(/, `${header} does not use the snackbar`);
  }
  // Trash and Favourite hand over to the round runner and say nothing themselves.
  for (const [header, action] of [['fun trashBatch(', 'TRASH'], ['fun favouriteBatch(', 'FAVOURITE']]) {
    const body = block(main, header);
    assert.doesNotMatch(body, /Toast\./, `${header} still shows a Toast`);
    assert.match(body, new RegExp(`batchOps\\.start\\(BatchRoundAction\\.${action}, selection, grants\\)`));
  }
  assert.doesNotMatch(batch, /Toast/);
  const result = block(batch, 'fun showBatchResult(');
  assert.match(result, /val results = if \(done\.plan\?\.fromViewer == true\) screen\.viewerResults\(\) else screen\.results/);
  assert.match(result, /\bresults\.show\(text, duration/);
  assert.match(result, /screen\.onTransferred\(plan, result/);
  assert.match(main, /BatchOperationHost\(batchOps, BatchScreen\(\s*results = selectionResults,/);
  assert.match(main, /onTransferred = ::finishAlbumTransfer/);
});

test('the honest result copy is kept word for word', () => {
  for (const [source, copy] of [
    // #1196: the finished text now counts what MediaStore confirmed.
    [rounds, '"moved to Trash"'],
    [rounds, 'Trash canceled · your photos are unchanged'],
    [rounds, 'Move canceled · your photos are unchanged'],
    [main, 'albumTransferMessage(plan.mode, plan.target.title, result)'],
    [rounds, 'Selected files changed or became inaccessible. Select again; '],
    [rounds, 'nothing was trashed.'],
  ]) {
    assert.ok(source.includes(copy), `missing copy: ${copy}`);
  }
});

test('one host lives in the Scaffold snackbar slot, above whichever bar is shown', () => {
  // HIDE-1 (#585) adds the one Undo-carrying result beside it, in a Column; TIPS-1 (#1650)
  // puts the once-only gesture tip into the same single selection-result slot.
  assert.match(main, /snackbarHost = \{\s*Column\(Modifier\.reportsResultCards\(resultClearance\)\) \{\s*GestureTipHost\([\s\S]*?messages = selectionResults, onRetryLocation = \{ retryLocationChoice = true \}[\s\S]*?HiddenUndoSnackbarHost\(hiddenResults\)\s*\}\s*\}/);
  assert.match(host, /SelectionResultSnackbarHost\(messages, modifier, onRetryLocation\)/);
  assert.equal(main.match(/messages = selectionResults, onRetryLocation/g).length, 1);
  assert.equal(main.match(/SelectionResultSnackbarHost\(selectionResults/g), null);
  // PERSON-FEEDBACK (#1649) and ORG-2 (#1568): the two other hosts are drawn over the viewer,
  // each with its own message state, so no result ever shows in two places.
  assert.equal(main.match(/SelectionResultSnackbarHost\(/g).length, 2);
  assert.match(main, /SelectionResultSnackbarHost\(detailsPersonResults,/);
  assert.match(main, /SelectionResultSnackbarHost\(viewerAlbumResults,/);
  assert.equal(main.match(/rememberSaveable\(saver = SelectionResultMessages\.Saver\) \{ SelectionResultMessages\(\) \}/g).length, 1);
});

test('the host replaces instead of stacking, auto-dismisses and offers Undo only for album lists', () => {
  assert.match(host, /generation/);
  assert.match(host, /calculateRecommendedTimeoutMillis/);
  assert.match(host, /LiveRegionMode\.Polite/);
  // BRAND-V10 (#794): Quiet Frame v3 mist message, 22 dp, ink text; no off-palette inverse surface.
  assert.match(host, /colorScheme\.surfaceContainerHigh/);
  assert.match(host, /SelectionResultCornerRadius = 22\.dp/);
  assert.doesNotMatch(host, /inverseSurface|inversePrimary/);
  assert.doesNotMatch(host, /\bSnackbarHostState\b|\bactionLabel\b|onAction/);
  // ORG-2 (#1568): a button is drawn only from a message's own action, and the
  // only actions are the exact Undo of album list changes (no file is touched).
  // Copy, Move, Share and Favourite still offer none. TRASH-1 (#1188, spec rev 3
  // with design PASS) adds the one exception: Undo of a move to Trash, which
  // restores only provider-confirmed trashed survivors through Android's own
  // createTrashRequest(false) consent; Atlas still touches no file itself.
  assert.match(host, /message\.action\?\.let/);
  const mainActions = main.match(/SelectionResultAction\([^)]*\)/g) ?? [];
  // #1227: hiding a folder is Atlas's own list too, and its Undo takes the folder off it again.
  assert.deepEqual(mainActions, ['SelectionResultAction("Undo", "atlas-trash-undo")',
    'SelectionResultAction("Undo", "atlas-folder-hide-undo")']);
  assert.match(main, /"atlas-folder-hide-undo"\) \{ toggleHiddenAlbum\(folder, hide = false\) \}/);
  assert.match(main, /repo\.request\(TrashOp\.RESTORE, valid\)/);
  for (const header of flows) assert.doesNotMatch(block(main, header), /action\s*=/, `${header} offers an action`);
  // #1196: only a move to Trash offers a way on: the same Undo, or Open Trash past one restore request.
  assert.deepEqual(batch.match(/SelectionResultAction\([^)]*\)/g), [
    'SelectionResultAction("Undo", "atlas-trash-undo")',
    'SelectionResultAction("Open Trash", "atlas-batch-open-trash")',
  ]);
  assert.match(batch, /done\.action != BatchRoundAction\.TRASH \|\| outcome\.confirmed\.isEmpty\(\) -> null/);
  const albums = read('app/src/main/java/nl/atlas/gallery/featurecollections/AlbumActions.kt');
  assert.match(albums, /SelectionResultAction\("Undo", "atlas-album-undo"\)/);
  // #1460: a location warning offers only the future-copy consent retry.
  assert.match(host, /if \(messages\.takeLocationRetry\(message\.generation\)\) onRetryLocation\(\)/);
});

test('Trash stays Android consent only, with its prompt captured before and after', () => {
  assert.match(batch, /BatchRoundAction\.TRASH -> MediaStore\.createTrashRequest\(resolver, uris, true\)/);
  assert.doesNotMatch(batch + rounds, /IS_TRASHED,\s*1|put\(MediaStore\.MediaColumns\.IS_TRASHED|resolver\.delete\(/);
  assert.match(journey, /com\.android\.providers\.media/);
  assert.match(journey, /takeScreenshot|saveUiEvidence/);
  for (const theme of ['light', 'dark']) {
    for (const shot of ['trash-prompt', 'trash-canceled-selection-pill', 'trash-done-nav-pill']) {
      assert.match(evidence, new RegExp(`selection-result-365-${theme}-${shot}`));
    }
  }
  assert.doesNotMatch(journey, /Assume\.assume|assumeNoException|@Ignore/);
});
