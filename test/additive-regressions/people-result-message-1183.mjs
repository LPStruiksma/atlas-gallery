import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const source = readFileSync(new URL('../../app/src/main/java/nl/atlas/gallery/MainActivity.kt', import.meta.url), 'utf8');
test('MSG-1: every People document result uses the single expiring host', () => {
  const block = source.slice(source.indexOf('val exportNamesLauncher ='), source.indexOf('val lifecycle = LocalLifecycleOwner.current', source.indexOf('val exportNamesLauncher =')));
  assert.equal((block.match(/selectionResults\.show\(/g) || []).length, 3);
  assert.doesNotMatch(block, /\bnotification\b|Toast\.|javaClass\.simpleName/);
  assert.doesNotMatch(source, /var notification by remember|Text\(notification!!/);
  assert.ok(source.indexOf('val selectionResults = rememberSaveable') < source.indexOf('val exportNamesLauncher ='));
  assert.match(block, /Saved \$\{PeopleSafBackupIO\.namesAndAnswers\(it\.names, it\.reviewDecisions\)\}/);
  assert.match(block, /\$\{it\.applied\} restored, \$\{it\.skipped\} left out/);
  for (const copy of ['Couldn’t save the names', 'That file isn’t a backup of names', 'Couldn’t open that file', 'Couldn’t restore the names']) assert.ok(block.includes(copy), copy);
  assert.match(source, /GestureTipHost\([\s\S]*?messages = selectionResults, onRetryLocation\s*=\s*\{\s*retryLocationChoice\s*=\s*true\s*\}/);
  assert.equal((source.match(/SelectionResultSnackbarHost\(/g) || []).length, 2); // the two viewer-side hosts only
});
