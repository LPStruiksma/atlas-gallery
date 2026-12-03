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
