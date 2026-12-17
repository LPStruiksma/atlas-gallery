import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import assert from 'node:assert/strict';

const read = file => readFileSync(new URL(
  '../../app/src/main/java/nl/atlas/gallery/' + file + '.kt', import.meta.url), 'utf8');

test('speed test and its diagnostic captures never restore every face vector', () => {
  const sources = read('SpeedTestRunner') + read('AtlasDiagnosticsCapture');
  const expensiveReads = sources.match(/\.(?:facts|peopleNumbers|peopleReview)\(/g) ?? [];
  assert.deepEqual(expensiveReads, []);
});

test('the per-photo search badge never fetches vectors just to count them', () => {
  const body = read('PeopleDiscoveryHost').split('override fun indexedFaceCount(')[1].split('\n    }')[0];
  assert.ok(!body.includes('embeddingRecords('));
});

test('People ready checks the published review generation, even with a live catalogue', () => {
  assert.match(read('SpeedTestRunner'), /people\.publicationReadable\(galleryGrant\)/);
  assert.match(read('PeopleDiscoveryHost'), /fun publicationReadable[^{}]*store::peopleReviewGeneration/);
});

test('cluster reads seek to the next face instead of repeatedly sorting all vectors', () => {
  const store = read('featurepersistence/FaceIndexStore');
  const sql = store.split('SELECT e.face_uid,e.vector,m.anchor_uid,f.media_key,f.frame_ms')[1]?.split('"""')[0];
  assert.ok(sql && /e\.face_uid\s*>\s*\?/.test(sql) && /ORDER BY e\.face_uid LIMIT/.test(sql));
  assert.ok(/FROM embeddings e\s+LEFT JOIN cluster_members[^\n]+\s+CROSS JOIN faces/.test(sql));
});

test('staging reuses the insert for each catalogue batch', () => {
  const stage = read('featurepersistence/FaceIndexStore').split('fun stageBatch(')[1].split('fun commitSnapshot(')[0];
  assert.ok(stage.indexOf('compileStatement(') >= 0 &&
    stage.indexOf('compileStatement(') < stage.indexOf('for ((index, media)'));
});

test('growing the grouping workspace never copies the full centroid matrix', () => {
  const work = read('featurepeople/cluster/FaceClusterer').split('private class Work(')[1];
  assert.ok(!work.includes('dirs.copyOf('));
});

test('large type can wrap the full speed test instructions', () => {
  const settings = read('AtlasSettingsScreen');
  const row = settings.split('SettingsActionRow("Run speed test"')[1]?.split('if (running) {')[0];
  assert.ok(row && /valueMaxLines\s*=\s*Int.MAX_VALUE/.test(row));
});
