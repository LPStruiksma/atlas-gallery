import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';
const root = new URL('../../', import.meta.url);
const read = path => readFileSync(new URL(path, root), 'utf8');
const main = 'app/src/main/java/nl/atlas/gallery/';
const pill = read(main + 'featureorganization/SamsungSelectionChrome.kt');
const bar = read(main + 'featureorganization/AtlasBatchSelectionBar.kt');
const viewer = read(main + 'GalleryViewer.kt');
// QUICK-1 (#1799): every place that picks which media actions show goes through
// the one mediaActionSet policy; a screen-local list fails this test.
for (const [name, src] of [['selection pill', pill], ['batch bar', bar], ['viewer', viewer]]) {
  assert.match(src, /mediaActionSet\(/, `${name} must call mediaActionSet`);
}
// Selection pill: the direct slots follow the policy's foreground, not raw callbacks.
assert.match(pill, /if \(showShareDirect && onShare != null\)/);
assert.match(pill, /if \(showTrashDirect && onTrash != null\)/);
assert.doesNotMatch(pill, /if \(onShare != null\) SelectionPillAction/);
assert.doesNotMatch(pill, /if \(onTrash != null\) SelectionPillAction/);
// Batch bar renders the policy order, not plan.presentedActions directly.
assert.match(bar, /orderedActions\.forEach/);
assert.doesNotMatch(bar, /plan\.presentedActions\.forEach/);
// Viewer actions render only when the policy returned them.
for (const a of ['FAVOURITE', 'EDIT', 'SHARE', 'DELETE']) {
  assert.match(viewer, new RegExp(`MediaAction\\.${a} in viewerActions`));
}
assert.doesNotMatch(viewer, /if \(showShare\) IconButton|if \(showEdit\) IconButton|if \(showTrash\) IconButton/);
// No other main-source file draws its own selection or viewer action controls.
const own = ['atlas-selection-share', 'atlas-selection-trash', 'atlas-viewer-trash',
  'atlas-share-media', 'atlas-edit-photo'];
const walk = dir => readdirSync(dir, { withFileTypes: true }).flatMap(e =>
  e.isDirectory() ? walk(join(dir, e.name)) : e.name.endsWith('.kt') ? [join(dir, e.name)] : []);
const allowed = new Set(['SamsungSelectionChrome.kt', 'GalleryViewer.kt']);
for (const file of walk(new URL(main, root).pathname)) {
  const base = file.split('/').pop();
  if (allowed.has(base)) continue;
  const text = readFileSync(file, 'utf8');
  for (const tag of own) {
    assert.ok(!text.includes(`"${tag}"`), `${base} builds its own ${tag}; use MediaActionSet`);
  }
}
console.log('quick-1-action-set-1799 source contract OK');
