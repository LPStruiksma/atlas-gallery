import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const source = readFileSync(
  'app/src/main/java/nl/atlas/gallery/featureface/FaceMediaSourceKey.kt', 'utf8');
const store = readFileSync(
  'app/src/main/java/nl/atlas/gallery/featurepersistence/FaceIndexStore.kt', 'utf8');
const regression = readFileSync(
  'app/src/test/java/nl/atlas/gallery/featureface/PeopleFavouriteRevisionTest.kt', 'utf8');

test('PEOPLE-FAV: photo revision excludes metadata-only MediaStore generation', () => {
  assert.match(source, /CONTENT_REV_VERSION/);
  const photo = source.split('private fun photoKey(')[1].split('private fun rotationStamp')[0];
  const digest = photo.split('val revision = if (fullyValid) digest(')[1].split('return FaceMediaKey')[0];
  assert.match(digest, /else digest\(WEAK_REV_VERSION, version, generation/);
  assert.doesNotMatch(digest.split('else digest(')[0], /generationModified|\bgeneration\b/);
  assert.match(digest, /size, modified/);
  assert.match(digest, /rotation, editor/);
});

test('PEOPLE-FAV: store continues guarding face rows by exact current revision', () => {
  assert.match(store, /c\.revision=e\.source_revision/);
  assert.match(store, /DELETE FROM faces WHERE media_key IN/);
  assert.match(regression, /favouriteAndUnfavouriteGenerationOnlyKeepFaceRevision/);
  assert.match(regression, /pixelEditsStillInvalidateSourceRevision/);
});
