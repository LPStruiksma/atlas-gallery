import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, resolve } from 'node:path';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const store = readFileSync(resolve(root,
  'app/src/main/java/nl/atlas/gallery/featurepersistence/FaceIndexStore.kt'), 'utf8');

const body = (name) => {
  const start = store.indexOf(`fun ${name}(`);
  assert.ok(start >= 0, `${name} exists`);
  const next = store.indexOf('\n    private fun ', start + 5);
  return store.slice(start, next >= 0 ? next : undefined);
};

// #1576: one verified seed, reused only at the same epoch/model/revision
// and persisted generation. A fresh process must rebuild from SQLite.
assert.match(store, /private data class PublicationSeed\([\s\S]*val revision: Long,[\s\S]*val published: Int/);
assert.match(body('cachedPublicationSeed'), /it\.epoch == epoch && it\.model == version && it\.revision == revision/);
assert.match(body('cachedPublicationSeed'), /it\.published == gen\.published && it\.sqliteChanges == sqliteChanges/);
assert.match(body('publish'), /cachedPublicationSeed\(epoch, version, gen, revision, totalChanges\(db\)\)/);
assert.match(body('publish'), /cached\?\.state[\s\S]*buildClusterState\(db, version, onlyMaterialized = true\)/);
// #2349: a warm part derives the old membership from its own seed, after the grouping, and never re-reads it.
assert.match(body('publish'), /ClusterPublication\.publish\(seed, pending\)[\s\S]*cached\?\.let \{ ClusterPublication\.membership\(it\.state\) \}\s*\?: membershipRows\(db, canonical = seed\)/);

// The full persisted membership check remains on the cold path. Warm parts
// verify individual changed rows, with all checks inside the transaction.
assert.match(body('publish'), /if \(cached == null\) \{\s*check\(membershipMatches\(db, expected\)\)/);
assert.match(body('publish'), /for \(\(face, anchor\) in delta\.upsert\)[\s\S]*SELECT anchor_uid FROM cluster_members/);
assert.match(body('publish'), /for \(face in delta\.delete\)[\s\S]*SELECT 1 FROM cluster_members/);
assert.match(body('publish'), /"Cluster publication lost members"/);
// #2380: a publication of a few new faces ends with the same fence.
for (const name of ['publish', 'placeNewFaces']) assert.match(body(name), /closeGeneration\(db, more/, name);
assert.match(body('closeGeneration'), /"Cluster publication fence was not cleared"/);
assert.match(body('publishCommitted'), /val published = write \{ db -> publish\(db, epoch, force, scanFinished\) \}/);
assert.match(body('publishCommitted'), /catch \(e: Throwable\) \{\s*publicationSeed = null\s*throw e/);
// #2383: counted inside the transaction. Outside it, another connection of the pool answers 0.
assert.match(body('publish'), /PublicationSeed\(epoch, version, revision \+ 1,\s*expected\.size, totalChanges\(db\), state\)/);
assert.doesNotMatch(store, /totalChanges\(writableDatabase\)/);

// Writes outside the publication must never retain a possibly stale seed.
for (const name of ['commitSnapshot', 'invalidatePermissionScope', 'completeEmbeddings']) {
  assert.match(body(name), /invalidatePublicationSeed\(\)/, name);
}
assert.match(body('commitPeopleReview'), /invalidatePublicationSeed\(\)/);
console.log('people-scale-2: source contracts pass');
