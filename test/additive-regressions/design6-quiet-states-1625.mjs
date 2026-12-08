import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const people = readFileSync(
  new URL('../../app/src/main/java/nl/atlas/gallery/featurepeopleui/PeopleHomeScreen.kt', import.meta.url),
  'utf8',
);
const evidence = readFileSync(
  new URL('../../app/src/androidTest/java/nl/atlas/gallery/Design6QuietStatesEvidenceTest.kt', import.meta.url),
  'utf8',
);

test('Design6 People restoration is a quiet, accessible arc row, not an empty screen or action', () => {
  assert.ok(people.includes('if (restoring && tiles.isEmpty())'));
  assert.ok(people.includes('PeopleRestorationProgress()'));
  assert.ok(people.indexOf('PeopleRestorationProgress()') < people.indexOf('PeopleScanProgress(discovery)'));
  assert.ok(people.includes('AtlasLoadingArc(null, size = 28.dp'));
  assert.ok(people.includes('Spacer(Modifier.width(10.dp))'));
  assert.ok(people.includes('"Restoring people",'));
  assert.ok(people.includes('stateDescription = "Restoring people"'));
  assert.ok(people.includes('testTag("atlas-people-restoring")'));
  assert.ok(people.includes('MaterialTheme.typography.bodySmall'));
  assert.ok(people.includes('MaterialTheme.colorScheme.onSurfaceVariant'));
  assert.ok(evidence.includes('onNodeWithText("Restoring people").assertIsDisplayed()'));
  assert.ok(evidence.includes('onNodeWithText("Discover faces").assertDoesNotExist()'));
  assert.ok(evidence.includes('people-136-restoring-$mode.png'));
});

test('Design6 Photos partial-access fixtures are five real decodable MediaStore rows with URI cleanup', () => {
  assert.ok(evidence.includes('seedDesign6PhotosFixtures(target)'));
  assert.ok(evidence.includes('MediaStore.Images.Media.EXTERNAL_CONTENT_URI'));
  assert.ok(evidence.includes('resolver.insert('));
  assert.ok(evidence.includes('MediaStore.MediaColumns.IS_PENDING'));
  assert.ok(evidence.includes('resolver.openOutputStream(uri)'));
  assert.ok(evidence.includes('BitmapFactory.decodeStream'));
  assert.ok(evidence.includes('MediaRecord('));
  assert.ok(evidence.includes('uri.toString()'));
  assert.ok(evidence.includes('ATLAS-Design6-1625'));
  assert.ok(evidence.includes('resolver.delete(uri, null, null)'));
  assert.ok(evidence.includes('assertEquals("fixture cleanup left a MediaStore row"'));
  assert.ok(evidence.includes('atlas-timeline-media-'));
  assert.ok(evidence.includes('photos-136-partial-access-$mode.png'));
});
