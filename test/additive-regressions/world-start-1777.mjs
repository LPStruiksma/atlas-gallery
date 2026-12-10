// WORLD-START #1777: first launch is one-shot and browsing never gates the scanner.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const read = p => readFileSync(new URL('../../' + p, import.meta.url), 'utf8');
const root = read('app/src/main/java/nl/atlas/gallery/MainActivity.kt');
const screen = read('app/src/main/java/nl/atlas/gallery/featuredesign/AtlasWorldStart.kt');

test('first launch retains one-shot preference without storing media identities', () => {
  assert.match(root, /getSharedPreferences\("atlas_world_start"/);
  assert.match(root, /getBoolean\("seen", false\)/);
  assert.match(root, /putBoolean\("seen", true\)\.apply\(\)/);
  assert.match(root, /rememberSaveable \{ mutableStateOf\(false\) \}/);
});
test('Start browsing and Back both dismiss the screen without cancelling or restarting scan', () => {
  assert.match(root, /BackHandler\(enabled = worldStartVisible\) \{ dismissWorldStart\(\) \}/);
  assert.match(root, /AtlasWorldStart\([\s\S]*?onBrowse = ::dismissWorldStart/);
  assert.match(screen, /Button\([\s\S]*?onClick = onBrowse/);
  assert.match(screen, /"Start browsing"/);
  assert.doesNotMatch(screen, /refresh\(|cancelScan|requestPermissions|MediaStore/);
});
test('offline first-scan state makes unknown counts and GPS uncertainty explicit', () => {
  assert.match(screen, /"Reading your photos on this phone"/);
  assert.match(screen, /"Places appear when photos with locations are found"/);
  assert.match(screen, /"People discovery is not ready yet"/);
  assert.match(screen, /WindowInsets\.safeDrawing/);
  assert.match(screen, /heightIn\(min = 56\.dp\)/);
});
