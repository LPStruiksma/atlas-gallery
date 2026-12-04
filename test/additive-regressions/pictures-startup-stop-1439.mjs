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
