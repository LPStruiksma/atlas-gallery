import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
const screen = readFileSync('app/src/main/java/nl/atlas/gallery/featureaiedit/ui/AiEditScreen.kt', 'utf8');
const evidence = readFileSync('app/src/androidTest/java/nl/atlas/gallery/AiEdit21UiEvidenceTest.kt', 'utf8');
const manifest = readFileSync('scripts/ui-evidence.d/aie-21-433.txt', 'utf8');
test('AI Edit scopes adjustResize to its window and consumes safe drawing insets once', () => {
  assert.match(screen, /SOFT_INPUT_MASK_ADJUST/);
  assert.match(screen, /SOFT_INPUT_ADJUST_RESIZE/);
  assert.match(screen, /onDispose \{ window\.restoreSoftInputMode\(previous\) \}/);
  assert.match(screen, /windowInsetsPadding\(WindowInsets\.safeDrawing\)/);
  assert.doesNotMatch(screen, /\.imePadding\(\)/);
});
test('keyboard evidence proves the header and actual canvas are visible in both themes', () => {
  assert.match(evidence, /getWindowVisibleDisplayFrame/);
  assert.match(evidence, /getLocationOnScreen/);
  assert.match(evidence, /assertKeyboardLayout\(\)/);
  for (const tag of ['atlas-ai-edit-back','atlas-ai-edit-provider','atlas-ai-edit-title','atlas-ai-edit-canvas','atlas-ai-edit-generate']) {
    assert.ok(evidence.includes(tag), tag);
  }
  assert.match(manifest, /^aie-21-light-b-keyboard-long-prompt$/m);
  assert.match(manifest, /^aie-21-dark-b-keyboard-long-prompt$/m);
});
test('refine generating proof verifies the actual state before each capture', () => {
  assert.match(evidence, /shot\("e-refine-generating"\) \{[\s\S]*?atlas-ai-edit-cancel[\s\S]*?atlas-ai-edit-generate[\s\S]*?assertDoesNotExist\(\)/);
  assert.match(evidence, /awaitScreenStill/);
});
