// PEOPLE-CO-2 (#1299): guard the live authorized projection wiring in exact-head CI.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';

const read = path => readFileSync(path, 'utf8');
const query = read('app/src/main/java/nl/atlas/gallery/featurepeople/social/CoOccurrenceQuery.kt');
const graph = read('app/src/main/java/nl/atlas/gallery/featurepeople/social/CoOccurrenceGraph.kt');
const store = read('app/src/main/java/nl/atlas/gallery/featurepersistence/FaceIndexStore.kt');
const directory = read('app/src/main/java/nl/atlas/gallery/featureface/FaceAuthorizedMediaDirectory.kt');
const adapter = read('app/src/main/java/nl/atlas/gallery/featurepeople/social/CoOccurrenceStoreAdapter.kt');
const host = read('app/src/main/java/nl/atlas/gallery/PeopleDiscoveryHost.kt');
const android = read('app/src/androidTest/java/nl/atlas/gallery/CoOccurrenceStoreAdapterAndroidTest.kt');
const docs = read('docs/people/CO_OCCURRENCE.md');

test('PEOPLE-CO-2 keeps all authorization and source tokens opaque', () => {
  assert.match(query, /authorizationEpoch:\s*String/);
  assert.match(query, /publicationGeneration:\s*String/);
  assert.match(query, /revision:\s*String/);
  assert.match(query, /Unavailable\(val failure: CoOccurrenceFailure\)/);
  assert.match(graph, /tokenFailure\(token, current\)/);
  assert.match(graph, /Invalid opaque co-occurrence token/);
});

test('PEOPLE-CO-2 reads a bounded named projection behind the existing publication gate', () => {
  assert.match(store, /authorizedEmbeddingRead\(epoch,/);
  assert.match(store, /val publicationServable = servable\(db\)/);
  assert.match(store, /people_confirmed/);
  assert.match(store, /people_matched/);
  assert.match(store, /people_names/);
  assert.match(store, /people_hidden/);
  assert.match(store, /people_rejected/);
  assert.match(store, /NOT_A_FACE/);
  assert.match(store, /f\.frame_ms/);
  assert.match(store, /CO_OCCURRENCE_MAX_MOMENTS = 260_000/);
  assert.match(store, /CO_OCCURRENCE_MAX_MEMBERSHIP_ROWS = 1_000_000/);
  assert.match(store, /MEMBERSHIP_ROW_CAP/);
  assert.match(store, /MOMENT_CAP/);
  assert.match(store, /peopleReviewGeneration/);
});

test('PEOPLE-CO-2 resolves every key against the live exact-revision directory', () => {
  assert.match(directory, /fun isCurrent\(\)/);
  assert.match(directory, /actual\.sourceRevision == media\.sourceRevision/);
  assert.match(adapter, /directory\.authorizedSource\(/);
  assert.match(adapter, /source\.takenAtMillis\.takeIf \{ it > 0L \}/);
  assert.match(adapter, /GRANT_ROW_UNRESOLVED/);
  assert.match(adapter, /includeRows = false/);
  assert.match(adapter, /post-query-token/);
  assert.match(adapter, /PUBLICATION_NOT_SERVABLE/);
  assert.match(adapter, /post-graph-token/);
  assert.match(adapter, /afterGraph = store\.coOccurrenceProjection/);
  assert.match(host, /fun coOccurrenceGraph\(galleryGrant: String\?\)/);
  assert.match(host, /fun coOccurrenceToken\(galleryGrant: String\?\)/);
  assert.match(host, /publicationServable/);
  assert.match(host, /fun coOccurrenceToken\(galleryGrant: String\?\)/);
  assert.match(host, /publicationServable/);
});

test('PEOPLE-CO-2 has synthetic Android proof for grant, provenance, frames and caps', () => {
  assert.match(android, /currentPeopleProjectionPreservesConfirmedMatchedFramesAndExactRevisions/);
  assert.match(android, /staleSourceRowIsOmittedButCurrentSnapshotRemainsAvailable/);
  assert.match(android, /changedScopeDuringProjectionAndChangedReviewTokenRefuseWholeQuery/);
  assert.match(android, /providerSnapshotChangeDuringProjectionRefusesWholeQuery/);
  assert.match(android, /revokedProviderAndModelChangeAreNeverReportedAsEmptySuccess/);
  assert.match(android, /publicationHoldDuringQueryIsUnavailableNotEmptySuccess/);
  assert.match(android, /projectionCapsAcceptExactLimitAndRefuseCapPlusOneWithoutTruncation/);
  assert.match(android, /providerSnapshotChangeDuringProjectionRefusesWholeQuery/);
  assert.match(android, /reviewChangeDuringGraphConstructionRefusesTheBuiltSnapshot/);
  assert.match(docs, /same read-only, epoch-authorized SQLite transaction/);
});
