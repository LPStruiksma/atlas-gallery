// BRAND-L8-F2: versioned Pictures zoom takes precedence over obsolete integer writes.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
const root = join(fileURLToPath(new URL('.', import.meta.url)), '..', '..');
const source = () => readFileSync(join(root, 'app/src/main/java/nl/atlas/gallery/featuregrid/PicturesStartupStop.kt'), 'utf8');

test('Pictures persists all six stops by name using a separate versioned key', () => {
  const code = source();
  assert.match(code, /PICTURES_ZOOM_KEY = "photos\.zoom\.v1"/);
  assert.match(code, /putString\(PICTURES_ZOOM_KEY, stop\.name\)/);
  assert.match(code, /containsKey\(PICTURES_ZOOM_KEY\)/);
  assert.match(code, /values\["photos"\]/);
  assert.doesNotMatch(code, /putInt\("photos"/);
});

const main = () => readFileSync(join(root, 'app/src/main/java/nl/atlas/gallery/MainActivity.kt'), 'utf8');
const timeline = () => readFileSync(join(root, 'app/src/main/java/nl/atlas/gallery/featuregrid/AtlasTimelineGallery.kt'), 'utf8');
test('startup chooses the Pictures surface synchronously and isolates album state', () => {
  const code = main();
  assert.match(code, /picturesStartupPrefs\.migrate\(\)/);
  assert.match(code, /picturesStartupStop\.isDayStop\(\)/);
  assert.match(code, /if \(albumRoute == null\) picturesOriginalState else albumOriginalState/);
  assert.match(code, /if \(albumRoute == null\) picturesTimelineDensity else/);
});
test('only accepted explicit Pictures zoom commits write the versioned stop', () => {
  const code = main();
  assert.match(code, /onExplicitDensityChange = if \(albumRoute == null\)/);
  assert.match(code, /picturesStartupPrefs\.save\(dayStop\)/);
  assert.match(code, /picturesStartupPrefs\.save\(next\)/);
  const grid = timeline();
  assert.match(grid, /if \(onExplicitDensityChange == null\) prefs\.edit\(\)\.putInt/);
  assert.match(grid, /density = level\s+explicitDensityCurrent\?\.invoke\(level\)/);
  assert.match(grid, /density = next\s+explicitDensityCurrent\?\.invoke\(next\)/);
});
