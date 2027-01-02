import assert from 'node:assert/strict';
import { existsSync, readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';
const root = new URL('../../', import.meta.url);
const read = path => readFileSync(new URL(path, root), 'utf8');
const main = 'app/src/main/java/nl/atlas/gallery/';
const pill = read(main + 'featureorganization/SamsungSelectionChrome.kt');
const viewer = read(main + 'GalleryViewer.kt');
// QUICK-1 (#1799): every place that picks which media actions show goes through
// the one mediaActionSet policy; a screen-local list fails this test.
for (const [name, src] of [['selection bar', pill], ['viewer', viewer]]) {
  assert.match(src, /mediaActionSet\(/, `${name} must call mediaActionSet`);
}
// Selection bar: the actions are drawn from the policy's foreground in its order, not from raw callbacks.
assert.match(pill, /for \(action in direct\) when \(action\)/);
assert.match(pill, /actionsThatFit\(foreground,/);
assert.doesNotMatch(pill, /if \(on(Share|Trash|Favourite) != null\) Selection/);
// ONE-9 (#1226): there is one selection bar.
assert.ok(!existsSync(new URL(main + 'featureorganization/AtlasBatchSelectionBar.kt', root)), 'a second selection bar');
// Viewer actions exist only as rows of what the policy returned, in its order (#142):
// the sheet and the slab draw the visible ones, More the rest.
for (const a of ['SHARE', 'EDIT', 'SAVE_FRAME', 'ADD_TO_ALBUM', 'DELETE', 'FAVOURITE', 'FIND_SIMILAR', 'DETAILS']) {
  assert.match(viewer, new RegExp(`add\\(MediaAction\\.${a}\\)`));
  assert.match(viewer, new RegExp(`MediaAction\\.${a} -> ViewerMoreRow\\(`));
}
assert.match(viewer, /actionSet\.visible\.mapNotNull\(::actionRow\)/);
assert.match(viewer, /actionSet\.more\.mapNotNull\(::actionRow\)/);
// No other main-source file draws its own selection or viewer action controls.
const own = ['atlas-selection-share', 'atlas-selection-trash', 'atlas-viewer-trash',
  'atlas-share-media', 'atlas-edit-photo'];
const walk = dir => readdirSync(dir, { withFileTypes: true }).flatMap(e =>
  e.isDirectory() ? walk(join(dir, e.name)) : e.name.endsWith('.kt') ? [join(dir, e.name)] : []);
// The speed test draws nothing: it looks for the viewer's own Edit, to open the editor as a finger would (#2689).
const allowed = new Set(['SamsungSelectionChrome.kt', 'GalleryViewer.kt', 'FrameBudgetJourneys.kt']);
for (const file of walk(new URL(main, root).pathname)) {
  const base = file.split('/').pop();
  if (allowed.has(base)) continue;
  const text = readFileSync(file, 'utf8');
  for (const tag of own) {
    assert.ok(!text.includes(`"${tag}"`), `${base} builds its own ${tag}; use MediaActionSet`);
  }
}
console.log('quick-1-action-set-1799 source contract OK');
