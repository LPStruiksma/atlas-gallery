import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = (source, file) => readFileSync(
  new URL(`../../app/src/${source}/java/nl/atlas/gallery/${file}.kt`, import.meta.url), 'utf8');

test('Pictures carries the original tile heights through both plain return paths', () => {
  const main = read('main', 'MainActivity');
  assert.ok(main.includes('captureViewerReturnPlace('));
  assert.equal(main.match(/place = viewerPlaceAtOpen/g)?.length, 2);
  assert.ok(main.includes('timelineGridState.scrollToItem(slot, offset)'));
  assert.ok(main.includes('request.timelineScrollOffset(returnUri, timelineGridState.isItemOnScreen(slot))'));
});

test('both emulator journeys check vertical placement after an insert', () => {
  for (const file of ['ViewerReturnAfterLibraryChangeTest', 'AcceptanceDailyJourneyTest']) {
    assert.ok(read('androidTest', file).includes('withinOneRow('), file);
  }
});
