import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const root = 'app/src/main/java/nl/atlas/gallery/';
const store = readFileSync(root + 'featurepersistence/FaceIndexStore.kt', 'utf8');
const key = readFileSync(root + 'featureface/FaceMediaSourceKey.kt', 'utf8');
const publisher = readFileSync(root + 'featureface/FaceCatalogPublisher.kt', 'utf8');
const delta = readFileSync(root + 'featureface/FaceInventoryDelta.kt', 'utf8');

test('PEOPLE-FAV: the photo revision stays generation-sensitive, the signature is not', () => {
  assert.match(key, /fun photoContentSignature\(/);
  const sig = key.split('fun photoContentSignature(')[1].split('private fun rotationStamp')[0];
  assert.doesNotMatch(sig.split('return digest(')[1], /generation/i);
  assert.match(key, /digest\(if \(fullyValid\) REV_VERSION else WEAK_REV_VERSION,\s*version, generation/);
});

test('PEOPLE-FAV: commitSnapshot carries a changed revision before pruning, in one transaction', () => {
  const commit = store.split('fun commitSnapshot(')[1];
  assert.ok(commit.indexOf('carryMetadataOnlyRevisions(db)') < commit.indexOf('val beforePrune'));
  const carry = store.split('private fun carryMetadataOnlyRevisions')[1].split('fun recoverInterrupted')[0];
  for (const t of ['UPDATE embeddings SET source_revision',
    // #2343: one rule for a confirmed face of an earlier model and for an ignored one.
    'for (table in listOf("people_model_carry", "people_ignored_face")) db.execSQL("""UPDATE $table SET revision',
    'UPDATE people_cover_override SET source_revision', 'UPDATE catalog SET revision']) {
    assert.ok(carry.includes(t), t);
  }
  assert.match(carry, /c\.content_sig=s\.content_sig/);
});

test('PEOPLE-FAV: publisher stages a signature for photos only', () => {
  // #1211: one row rule for a full publication and for one of the changed rows only.
  const row = delta.split('fun FaceVisibleMedia.toIndexedMedia(')[1];
  assert.match(row, /if \(isVideo\) null else FaceMediaSourceKey\.photoContentSignature/);
  assert.match(publisher, /batch\.add\(row\.toIndexedMedia\(key\)\)/);
  assert.match(delta, /changedMedia = rows\.map \{ after\[added\[it\]\]\.toIndexedMedia\(/);
});
