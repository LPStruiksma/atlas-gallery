// ROT-1b (#1944): a rotated Activity must not cancel an in-flight search,
// detach its retained session, or use quadratic origin reconciliation.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = path => readFileSync(path, 'utf8');
const main = read('app/src/main/java/nl/atlas/gallery/MainActivity.kt');
const rotation = read('app/src/main/java/nl/atlas/gallery/RotationRoutes.kt');
const face = read('app/src/main/java/nl/atlas/gallery/featuresearch/face/FaceSearchResultsScreen.kt');
const similar = read('app/src/main/java/nl/atlas/gallery/featuresearch/visual/FindSimilarRoute.kt');

assert.match(main, /vm\.viewModelScope\.launch\s*\{\s*similarSession\.search\(/,
  'viewer-initiated similar search must survive Activity recreation');
assert.match(main, /searchScope\s*=\s*vm\.viewModelScope/g,
  'both Compose routes must use the Activity-retained ViewModel job owner');
assert.match(face, /searchScope:\s*CoroutineScope\?\s*=\s*null/);
assert.match(face, /workScope\.launch\s*\{\s*session\.search\(/);
assert.match(similar, /searchScope:\s*CoroutineScope\?\s*=\s*null/);
assert.match(similar, /workScope\.launch\s*\{\s*session\.search\(/);

assert.doesNotMatch(rotation, /faceSession\s*=\s*null/);
assert.doesNotMatch(rotation, /similarSession\s*=\s*null/);
assert.match(main, /rotationOriginStillAuthorized\(/g);
assert.doesNotMatch(main, /media\.any\s*\{\s*it\.uri\s*==\s*source\.uri\s*\}/,
  'origin membership must use indexed lookup, not nested scans');
console.log('ROT-1b retained search job, session and origin guards are installed');
