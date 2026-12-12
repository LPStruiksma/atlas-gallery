import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = path => readFileSync(new URL('../../app/src/main/java/nl/atlas/gallery/' + path,
    import.meta.url), 'utf8');
const host = read('PeopleDiscoveryHost.kt');
const store = read('featurepersistence/FaceIndexStore.kt');
const journal = read('featurepersistence/PeopleUndoJournal.kt');

test('People review refusals keep original throwable and expose typed outcomes', () => {
  assert.match(host, /sealed interface PeopleReviewOutcome/);
  assert.match(host, /data class Refused\([\s\S]*?val error: Throwable\?/);
  assert.match(host, /fun reviewWithResult\(/);
  assert.match(host, /Log\.e\("PeopleDiscoveryHost", "People review commit failed", error\)/);
  assert.match(host, /"COMMIT_EXCEPTION", error\.toString\(\), error/);
  assert.doesNotMatch(host.slice(host.indexOf('fun reviewWithResult('),
    host.indexOf('fun availableReviewUndo(')), /catch \(_:\s*(?:SQLException|IllegalArgumentException)\)/);
});

test('one durable inverse is fenced inside the same People write transaction', () => {
  assert.match(store, /CREATE TABLE IF NOT EXISTS people_undo_journal/);
  assert.match(store, /WHERE singleton=1 AND epoch=\? AND generation=\? AND operation_id=\?/);
  assert.match(store, /persistPeopleUndo\(db, epoch, committedGeneration, pendingUndo, oldCovers\)/);
  assert.match(store, /val committedGeneration = PeopleReviewRecords\.generation\(revision \+ 1\)/);
  assert.match(host, /PeopleUndoToken\(epoch, generation, it\.id\)/);
  assert.match(host, /requiredUndoId = token\.id/);
  assert.match(host, /PeopleReviewOutcome\.Accepted\(generation, undo = null\)/);
});

test('only proven inverses are advertised, metadata not vectors persisted', () => {
  assert.match(journal, /fun supported\(action: PeopleReviewAction\)/);
  for (const action of ['SplitPerson', 'UnassignFace', 'SetPersonHidden',
    'NameCluster', 'RenamePerson']) assert.match(journal, new RegExp('is PeopleReviewAction\\.' + action));
  assert.match(journal, /else -> false \/\/ No misleading Undo/);
  const fields = journal.slice(journal.indexOf('data class PeopleUndoDelta('),
    journal.indexOf('object PeopleUndoJournal'));
  assert.doesNotMatch(fields, /\b(?:mediaKey|bitmap|embedding|vector|image|uri|path)\b/i);
  assert.match(journal, /fun decode\(encoded: ByteArray\)/);
  assert.match(journal, /fun restore\(current: PeopleClusterReviewState, delta: PeopleUndoDelta\)/);
});