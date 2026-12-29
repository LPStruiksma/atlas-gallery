import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

// EDIT-4 (#634): the pencil opens Atlas Editor; Samsung's editor moves to More; the shell keeps
// EDIT-3's snapshot contract (docs/editor/SAVE.md "Input").
const root = 'app/src/main/java/nl/atlas/gallery/';
const viewer = readFileSync(root + 'GalleryViewer.kt', 'utf8');
const host = readFileSync(root + 'featureeditor/ui/AtlasEditorHost.kt', 'utf8');
const loader = readFileSync(root + 'featureeditor/ui/EditorPhotoLoader.kt', 'utf8');

test('the one named Edit opens Atlas Editor, More keeps the Samsung handoff', () => {
  // #142: sheet, slab and landscape draw the same action, so it is wired once.
  assert.equal((viewer.match(/"atlas-edit-photo"/g) || []).length, 1);
  const pencil = viewer.slice(viewer.indexOf('"atlas-edit-photo"'), viewer.indexOf('"atlas-edit-photo"') + 200);
  assert.match(pencil, /atlasEditorUri = current\.uri/);
  assert.doesNotMatch(pencil, /onEdit/);
  assert.match(viewer, /ViewerMoreRow\("atlas-viewer-samsung-editor", "Open in Samsung editor"[,)]/);
  assert.match(viewer, /AtlasEditorHost\(/);
});

test('editor renders the openSource snapshot and saves against that same snapshot', () => {
  assert.match(loader, /saver\.openSource\(uri\)/);
  assert.match(loader, /renderBytes\(\)/);
  assert.doesNotMatch(loader, /createSource\(context\.contentResolver/);
  assert.match(host, /saver\.save\(\s*p\.source,/);
});

test('SourceChanged reopens, unresolved copies and outside-changed Revert ask the user', () => {
  assert.match(host, /is EditorSaveResult\.SourceChanged -> \{[\s\S]{0,400}openEpoch\+\+/);
  assert.match(host, /is EditorSaveResult\.CopyUnresolved ->/);
  assert.match(host, /abandonUnresolvedCopy\(/);
  assert.match(host, /is RevertResult\.ChangedOutside ->[\s\S]{0,300}askRevertChangedOutside/);
  assert.match(host, /confirmation = token/);
});
