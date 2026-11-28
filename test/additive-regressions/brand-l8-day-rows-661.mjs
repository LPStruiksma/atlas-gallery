// BRAND-L8 #661: Pictures' day stops are real-shape rows, matching the approved pre-build sheet.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(fileURLToPath(new URL('.', import.meta.url)), '..', '..');
const read = (p) => readFileSync(join(root, p), 'utf8');
const grid = 'app/src/main/java/nl/atlas/gallery/featuregrid/';

test('app day-stop geometry equals the design sheet (row targets 118/86 dp, ORIGINAL cap 520 dp, 2 dp gap)', () => {
  const sheet = read('tools/design/lapis_screens.py');
  const app = read(grid + 'DayZoomRows.kt');
  const targets = sheet.match(/ROW_TARGET_DP = \{"large": (\d+), "medium": (\d+)\}/);
  assert.ok(targets, 'sheet defines ROW_TARGET_DP');
  assert.match(app, new RegExp(`DAY_LARGE_ROW_DP = ${targets[1]}f`));
  assert.match(app, new RegExp(`DAY_MEDIUM_ROW_DP = ${targets[2]}f`));
  const cap = sheet.match(/ORIGINAL_MAX_DP = (\d+)/);
  assert.match(app, new RegExp(`DAY_ORIGINAL_MAX_DP = ${cap[1]}f`));
  assert.match(read('tools/design/lapis_kit.py'), /target_h \* 1\.25/);
  assert.match(app, /DAY_PARTIAL_ROW_GROWTH = 1\.25/);
  assert.match(read(grid + 'JustifiedRows.kt'), /RATIO_GAP_DP = 2f/);
});

test('Pictures timeline routes LARGE and MEDIUM to the real-shape day rows; month and year stay squares', () => {
  const main = read('app/src/main/java/nl/atlas/gallery/MainActivity.kt');
  assert.match(main, /realShapeDayStops = true/);
  assert.match(main, /dayStop = if \(ratioReturnToTimeline\) ratioDayStop else null/);
  const timeline = read(grid + 'AtlasTimelineGallery.kt');
  assert.match(timeline, /realShapeDayStops && next\.isDayStop\(\)/);
  const zoom = read(grid + 'DayZoomRows.kt');
  assert.match(zoom, /this == GalleryZoomStop\.ORIGINAL \|\| this == GalleryZoomStop\.LARGE \|\|\s*this == GalleryZoomStop\.MEDIUM/);
  // Squares remain the 7 / 12 / 28 stops.
  assert.match(read(grid + 'GridDensityState.kt'), /SMALL\(7,[\s\S]*MONTH\(12,[\s\S]*YEAR\(28,/);
});

test('day rows keep selection, fast scroll with the held sphere, and TalkBack stop changes', () => {
  const gallery = read(grid + 'AtlasRatioGallery.kt');
  assert.match(gallery, /DayRowsFastScroll\(/);
  assert.match(gallery, /fastScrollSphereLabel\(/);
  assert.match(gallery, /LARGER_TILES_ACTION/);
  assert.match(gallery, /SMALLER_TILES_ACTION/);
  assert.match(gallery, /dayMediaRange\(rowIndex\)/, 'a day heading selects its day');
  assert.match(gallery, /heading\(\)/);
});
