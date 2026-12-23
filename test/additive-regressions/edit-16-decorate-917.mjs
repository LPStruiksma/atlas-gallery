import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

// EDIT-16 (#917): the Decorate tab opens the Decorate panel through the shell's one tool slot and
// one history; a multi-operation action (Forward/Back) is one Undo step.
const ui = 'app/src/main/java/nl/atlas/gallery/featureeditor/ui/';
const host = readFileSync(ui + 'AtlasEditorHost.kt', 'utf8');
const screen = readFileSync(ui + 'AtlasEditorScreen.kt', 'utf8');
const shell = readFileSync(ui + 'EditorShellState.kt', 'utf8');
const panel = readFileSync(ui + 'panels/DecoratePanel.kt', 'utf8');

test('Decorate is available and owns the stage', () => {
  assert.match(shell, /DECORATE\("Decorate", "decorate", available = true, ownsStage = true\)/);
  assert.match(screen, /toolPanel\(stageTool\)/);
  assert.match(host, /EditorTool\.DECORATE -> if \(h != null\) DecoratePanel\(/);
  assert.match(host, /onEdit = \{ ops -> state = state\.editAll\(ops\) \}/);
});

test('the panel never saves and keeps raw failure records', () => {
  assert.doesNotMatch(panel, /EditorSaver|MediaStore|\.save\(/);
  assert.match(panel, /Log\.w\(DECORATE_LOG_TAG, what, e\)/);
});
