// AIE-4 (#189), EDIT-3C1 (#1159): preserve durable ordering and
// fail-closed recovery without treating a token filename as row identity.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const source = readFileSync(
  'app/src/main/java/nl/atlas/gallery/featureaiedit/save/AiEditSaver.kt', 'utf8');
const models = readFileSync(
  'app/src/main/java/nl/atlas/gallery/featureaiedit/save/AiEditModels.kt', 'utf8');
const store = readFileSync(
  'app/src/main/java/nl/atlas/gallery/featureaiedit/save/AiEditLineageStore.kt', 'utf8');
const android = readFileSync(
  'app/src/androidTest/java/nl/atlas/gallery/featureaiedit/save/AiEditSaverAndroidTest.kt', 'utf8');

function section(text, start, end) {
  const first = text.indexOf(start);
  assert.notEqual(first, -1, 'missing section start: ' + start);
  const last = text.indexOf(end, first + start.length);
  assert.ok(last > first, 'missing section end: ' + end);
  return text.slice(first, last);
}

function ordered(text, ...markers) {
  let previous = -1;
  for (const marker of markers) {
    const position = text.indexOf(marker);
    assert.notEqual(position, -1, 'missing durable-order marker: ' + marker);
    assert.ok(position > previous, 'out of order: ' + marker);
    previous = position;
  }
}

const save = section(source, 'private fun saveBlocking(', 'suspend fun save(');
const recovery = section(source, 'fun recoverInterruptedSaves()', 'private fun privateValues(');
const failedSave = section(save, '// Only the committed journal', 'throw AiEditSaveUncertainException(current, "SAVE_OUTCOME_UNRESOLVED", failure)');

test('unrecorded MediaStore row uses a persisted unique temporary identity', () => {
  assert.match(models, /fun pendingName\(token: String, format: AiEditImageFormat\)/);
  const entry = section(source, "suspend fun save(", "suspend fun saveForGallery(");
  ordered(entry, "val token = UUID.randomUUID().toString()", "saveBlocking(candidate, acknowledgement, token)");
  assert.match(entry, /report\("SAVE_REFUSED_OR_FAILED", token, failure,/);
  assert.match(save, /val temporaryName = AiEditNaming\.pendingName\(token, candidate\.format\)/);
  assert.match(save, /registerIntent\(token, source\.volume, source\.relativePath, temporaryName,\s*candidate\.originalUri\.toString\(\), candidate\.originalRevision, key\)/);
  assert.match(save, /pendingValues\(source, temporaryName, candidate\.format\)/);
  ordered(save, 'lineageStore.registerIntent(', 'val inserted = resolver.insert(',
    'lineageStore.recordInserted(token, inserted.toString())', 'lineageStore.put(lineage)',
    'put(MediaStore.Images.Media.DISPLAY_NAME, name)',
    'put(MediaStore.Images.Media.IS_PENDING, 0)', 'resolver.update(inserted, update',
    'lineageStore.finishIntent(token)');
});

test('recovery retains legacy and uncertain rows and validates exact durable URI', () => {
  assert.match(recovery, /if \(!pending\.bound\) return unresolved\("LEGACY_UNBOUND"\)/);
  assert.match(recovery, /pending\.insertedUri\?\.let\(Uri::parse\) \?: return unresolved\("NO_DURABLE_URI"\)/);
  assert.match(recovery, /recorded != ContentUris\.withAppendedId\(collection\(pending\.volume\), id\)/);
  assert.match(recovery, /all\.count \{ it\.insertedUri == pending\.insertedUri \} != 1/);
  assert.match(recovery, /MediaStore\.setIncludePending\(recorded\)/);
  assert.match(recovery, /MediaStore\.Images\.Media\.OWNER_PACKAGE_NAME/);
  assert.match(recovery, /if \(it\.moveToNext\(\)\) return unresolved\("PROVIDER_MULTIPLE_ROWS"\)/);
  ordered(recovery, 'if (rowId != id)', 'if (owner != context.packageName)',
    'if (path != pending.relativePath)', 'if (state != 0 && state != 1)',
    'if (state == 1)', 'lineageStore.get(recorded.toString())',
    'if (!pending.matches(lineage))', 'lineageStore.finishIntent(pending.token)');
  assert.match(store, /insertedUri == lineage\.editedUri && originalUri == lineage\.originalUri/);
  assert.match(store, /originalRevision == lineage\.originalRevision && token == lineage\.operationToken/);
  assert.match(store, /acceptanceKey == lineage\.acceptanceKey/);
  assert.match(failedSave, /val durable = rows\.singleOrNull \{ it\.token == token \}/);
  assert.match(failedSave, /recoverOne\(durable, rows\)/);
  for (const path of [recovery, failedSave]) {
    assert.doesNotMatch(path, /resolver\.(?:insert|update|delete|openOutputStream|openFileDescriptor)\s*\(/);
    assert.doesNotMatch(path, /lineageStore\.(?:remove|discardIntent|recordInserted|put)\s*\(/);
    assert.doesNotMatch(path, /AiEditNaming\.isTokenNamedPendingRow/);
  }
  assert.doesNotMatch(failedSave, /lineageStore\.finishIntent\s*\(/);
  assert.match(android, /fun interruptedSaveBeforeRecordInsertedRetainsTokenNamedRow\(/);
  assert.match(android, /fun preInsertCrashCannotDeleteLegacySameNamePendingImage\(/);
  assert.match(android, /fun legacyPublishedUriAfterRenameRetainsUnboundJournalAndLineage\(/);
  assert.match(android, /fun recoveryAfterExternalRowDeletionRetainsUnresolvedLineage\(/);
  assert.match(android, /fun failedSaveRetainsRecordedPendingRowAndJournal\(/);
});
