import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

// EDIT-15 (#916): the Filters panel goes through the shell's one history and one Save, and its
// looks render on the stage and in the export (the loader gets the verified filter assets).
const ui = 'app/src/main/java/nl/atlas/gallery/featureeditor/ui/';
const host = readFileSync(ui + 'AtlasEditorHost.kt', 'utf8');
const screen = readFileSync(ui + 'AtlasEditorScreen.kt', 'utf8');
const shell = readFileSync(ui + 'EditorShellState.kt', 'utf8');
const panel = readFileSync(ui + 'FiltersPanel.kt', 'utf8');

test('the loader renders and exports with the verified Atlas and user looks', () => {
  assert.match(host, /FilterEditorAssets\(\{ appContext\.assets\.open\(it\) \}, CustomFilterStore\(FiltersEnvironment\.filtersDirectory\(appContext\)\)\)/);
  assert.match(host, /EditorPhotoLoader\(appContext, saver, filterAssets\)/);
});

test('Filters is an available tool; unbuilt tools stay disabled; the slot is generic', () => {
  assert.match(shell, /FILTERS\("Filters", "filters", available = true\)/);
  // EDIT-16 (#917) made Decorate available too (edit-16-decorate-917.mjs).
  for (const t of ['TRANSFORM\\("Transform", "transform"\\)', 'ADJUST\\("Adjust", "adjust"\\)', 'AI\\("AI", "ai"\\)']) {
    assert.match(shell, new RegExp(t + ','));
  }
  assert.match(screen, /toolPanel: @Composable \(EditorTool\) -> Unit = \{\}/);
  assert.match(host, /EditorTool\.FILTERS -> if \(h != null\) FiltersPanelHost\(/);
});

test('the panel never writes the photo and asks no media permission', () => {
  assert.doesNotMatch(panel, /EditorSaver|\.save\(p|MediaStore|READ_MEDIA_IMAGES|READ_EXTERNAL_STORAGE/);
  assert.match(panel, /ActivityResultContracts\.PickVisualMedia\(\)/);
  assert.match(host, /commit = \{ op -> state = state\.edit\(op\) \}/);
});

test('paste ids come from the current history; the picker lives in the host and survives recreation', () => {
  assert.match(panel, /commit\(outcome\.op\.copy\(id = latestHistory\.nextId\("filter"\)\)\)/);
  assert.match(panel, /Log\.w\(TAG, "paste refused: \$\{outcome\.detail\}", outcome\.cause\)/);
  assert.match(panel, /var delivered by rememberSaveable/);
  assert.match(host, /val referencePicker = rememberSystemReferencePicker\(\)/);
  assert.match(host, /var savedTool by rememberSaveable/);
});
