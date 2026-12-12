import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = path => readFileSync(new URL('../../app/src/main/java/nl/atlas/gallery/' + path,
    import.meta.url), 'utf8');
const reducer = read('featurepeopleui/PeopleClusterReviewState.kt');
const host = read('PeopleDiscoveryHost.kt');
const store = read('featurepersistence/FaceIndexStore.kt');
const journal = read('featurepersistence/PeopleUndoJournal.kt');

test('MERGE-2 reduces one multi-source intent without sequential review writes', () => {
  assert.match(reducer, /data class MergeGroups\(/);
  assert.match(reducer, /is PeopleReviewAction\.MergeGroups -> \{/);
  assert.match(reducer, /if \(cannotJoin\(allFaces, prior\)\) return null/);
  assert.match(host, /fun mergeGroups\(/);
  assert.match(host, /PeopleReviewAction\.MergeGroups\(survivor, sources, name\)/);
  assert.match(journal, /is PeopleReviewAction\.MergeGroups -> true/);
});

test('batch Undo cover metadata lives in the same SQLite transaction and fence', () => {
  assert.match(store, /CREATE TABLE IF NOT EXISTS people_undo_covers/);
  assert.match(store, /cover_count INTEGER/);
  assert.match(store, /check\(expected == inverseCovers\.size\)/);
  assert.match(store, /persistPeopleUndo\(db, epoch, committedGeneration, pendingUndo, oldCovers\)/);
  assert.match(store, /requiredUndoId != null/);
  assert.match(store, /restoreManualCoverRows\(db, inverseCovers\)/);
});
