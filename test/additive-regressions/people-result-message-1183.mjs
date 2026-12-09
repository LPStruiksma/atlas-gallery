import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const source = readFileSync(new URL('../../app/src/main/java/nl/atlas/gallery/MainActivity.kt', import.meta.url), 'utf8');
test('MSG-1: every People document result uses the single expiring host', () => {
  const block = source.slice(source.indexOf('val exportNamesLauncher ='), source.indexOf('val lifecycle = LocalLifecycleOwner.current', source.indexOf('val exportNamesLauncher =')));
  assert.equal((block.match(/selectionResults\.show\(/g) || []).length, 5);
  assert.doesNotMatch(block, /\bnotification\b|Toast\.|javaClass\.simpleName/);
  assert.doesNotMatch(source, /var notification by remember|Text\(notification!!/);
  assert.ok(source.indexOf('val selectionResults = rememberSaveable') < source.indexOf('val exportNamesLauncher ='));
  assert.match(block, /vm\.linkV4LiveCsv\(selectedUri\) \{ selectionResults\.show\(it\) \}/);
  assert.match(block, /vm\.importV4Csv\(selectedUri\) \{ selectionResults\.show\(it\) \}/);
  assert.match(block, /Exported \$\{it\.names\} People names and \$\{it\.reviewDecisions\} reviews/);
  assert.match(block, /Names import: \$\{it\.applied\} applied, \$\{it\.skipped\} skipped/);
  for (const copy of ['Couldn’t export People names', 'That file is not a People names backup', 'Couldn’t open the People names backup', 'Couldn’t import People names']) assert.ok(block.includes(copy), copy);
  assert.match(source, /GestureTipInSelectionSlot\(/);
  assert.match(readFileSync(new URL("../../app/src/main/java/nl/atlas/gallery/featureorganization/SelectionResultSnackbar.kt", import.meta.url), "utf8"), /SelectionResultSnackbarHost\(messages, modifier\)/);
});
