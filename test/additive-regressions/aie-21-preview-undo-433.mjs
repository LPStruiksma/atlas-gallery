import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
const root = 'app/src/main/java/nl/atlas/gallery/featureaiedit/';
test('Undo retains thrown diagnostics before mapping to FAILED and records delete counts', () => {
  const saver = readFileSync(root + 'save/AiEditSaver.kt', 'utf8');
  const undo = saver.slice(saver.indexOf('suspend fun undoPublished'), saver.indexOf('fun createSanitizedUploadCopy'));
  assert.match(undo, /Log\.w\("AiEditSaver", "Undo failed", failure\)/);
  assert.match(undo, /val deleted = resolver\.delete\(saved, null, null\)/);
  assert.match(undo, /Undo delete returned \$deleted rows/);
  assert.doesNotMatch(undo, /catch \(_: SecurityException\)/);
});
test('failed region decode is not an empty settled canvas and has a retry action', () => {
  const viewer = readFileSync(root + 'ui/AiEditCompareViewer.kt', 'utf8');
  assert.match(viewer, /originalDecodeFailed = newOriginal == null/);
  assert.match(viewer, /editedDecodeFailed = newEdited == null/);
  assert.match(viewer, /state\.settled = !originalDecodeFailed && !editedDecodeFailed/);
  assert.match(viewer, /atlas-ai-edit-preview-retry/);
  assert.match(viewer, /clickable \{ retry\+\+ \}/);
});

test('split hold takes rendering precedence and restores compare without changing split', () => {
  const viewer = readFileSync(root + 'ui/AiEditCompareViewer.kt', 'utf8');
  assert.match(viewer, /val showSplitNow = hasEdited && state\.compare && !showOriginalNow/);
  assert.match(viewer, /if \(showSplitNow\) \{\s*val x = size\.width \* state\.split/);
  assert.match(viewer, /if \(showSplitNow && !previewError\)/);
});
test('confirmed deletion survives a failed refresh and history errors remain diagnostic', () => {
  const saver = readFileSync(root + 'save/AiEditSaver.kt', 'utf8');
  assert.match(saver, /Undo removed copy but refresh failed/);
  const model = readFileSync(root + 'ui/AiEditViewModel.kt', 'utf8');
  assert.match(model, /Prompt history record failed/);
  assert.match(model, /Candidate file lookup failed/);
  assert.match(model, /Undo failed before confirmation/);
  const history = readFileSync(root + 'ui/AiEditPromptHistory.kt', 'utf8');
  assert.match(history, /reportFailure\("decode line /);
  assert.match(history, /reportFailure\("read",/);
});
