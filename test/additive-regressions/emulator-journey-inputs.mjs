import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const journey = name => readFileSync(new URL(
  '../../app/src/androidTest/java/nl/atlas/gallery/' + name + '.kt', import.meta.url), 'utf8');

test('#2062 the rename journeys do not share the fixed Holidays destination', () => {
  const source = journey('FolderRenameJourneyTest');
  assert.doesNotMatch(source, /(?:const )?val \w+\s*=\s*"ATLAS-Rename-Holidays"/);
});

test('#2058 the viewer avoids a default edge-to-edge swipe before checking Back', () => {
  const source = journey('ViewerKeepsPlaceJourneyTest');
  assert.doesNotMatch(source, /swipeLeft\(\s*\)/);
});
