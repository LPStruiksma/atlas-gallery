// ROT-1b (#1944): a rotated Activity must not cancel an in-flight search,
// detach its retained session, or use quadratic origin reconciliation.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = name => readFileSync(new URL('../../app/src/main/java/nl/atlas/gallery/' + name, import.meta.url), 'utf8');
const main = read('MainActivity.kt');
const rotation = read('RotationRoutes.kt');
const retention = read('SearchRetention.kt');
const face = read('featuresearch/face/FaceSearchResultsScreen.kt');
const similar = read('featuresearch/visual/FindSimilarRoute.kt');

test('ROT-1b searches run in the ViewModel scope, not the departing Activity', () => {
  assert.match(main, /vm\.viewModelScope\.launch\s*\{\s*similarSession\.search\(/,
    'viewer-initiated similar search must survive Activity recreation');
  assert.equal(main.match(/searchScope\s*=\s*vm\.viewModelScope/g)?.length, 2,
    'both Compose routes must use the Activity-retained ViewModel job owner');
  for (const route of [face, similar]) {
    assert.match(route, /searchScope:\s*CoroutineScope\?\s*=\s*null/);
    assert.match(route, /workScope\.launch\s*\{\s*session\.search\(/);
  }
});

test('ROT-1b sessions are owned by the ViewModel and hold no Activity', () => {
  assert.match(main, /remember\(vm, discoveryHost\) \{ vm\.retainedSearch\(discoveryHost\) \}/);
  assert.doesNotMatch(main, /\b(?:FaceSearchSession|FindSimilarSession)\(/,
    'a session built in AtlasApp would be lost, or would keep the old Activity');
  assert.match(retention, /val app = getApplication<Application>\(\)/);
  assert.doesNotMatch(retention, /LocalContext|rememberSaveable|SavedStateHandle|android\.os\.Bundle/);
  assert.doesNotMatch(rotation, /^\s*results\s*=\s*null/m,
    'clearing results must keep the sessions AtlasApp remembers');
});

test('ROT-1b the new Activity judges the live grant and publication before it draws', () => {
  const adopt = read('GalleryRepository.kt').match(/fun adoptNavHost\(host: Any\) \{[\s\S]*?\n    \}/)?.[0];
  assert.ok(adopt, 'missing adoptNavHost');
  assert.match(adopt, /readGalleryMediaGrant\(getApplication<Application>\(\)\)/);
  assert.match(adopt, /rotation\.resultGateHolds\(grant, published\.epoch, published\.showable\(grant\)\)/);
  assert.match(adopt, /else rotation\.clearResults\(\)/);
});

test('ROT-1b Back goes by photo, off the main thread, on the current source only', () => {
  assert.match(main, /SearchOriginReturn\(it, visible, ::currentCoverSourceOrNull, hiddenKeys,/);
  assert.match(main, /if \(browsingPending\) searchReturn = faceOrigin/);
  assert.match(retention, /withContext\(Dispatchers\.Default\) \{\s*resolveSearchOriginReturn\(pending, source, hidden\)/);
  assert.match(retention, /currentLibrary\(\) === source\) open\(/);
});
