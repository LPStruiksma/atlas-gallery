import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

// TIDY-1C (#944): compare and filing never decide, delete or file implicitly.
const root = 'app/src/main/java/nl/atlas/gallery/';
const screen = readFileSync(root + 'DeclutterScreen.kt', 'utf8');
const compare = readFileSync(root + 'DeclutterCompare.kt', 'utf8');
const panel = readFileSync(root + 'DeclutterFiling.kt', 'utf8');
const flow = readFileSync(root + 'DeclutterFilingFlow.kt', 'utf8');
const logic = readFileSync(root + 'featurecuration/compare/SimilarCompare.kt', 'utf8');

for (const [name, text] of [['compare UI', compare], ['filing panel', panel], ['filing flow', flow], ['compare logic', logic]]) {
  assert.doesNotMatch(text, /createTrashRequest|createDeleteRequest|\.delete\(/, `${name} never deletes`);
}
assert.match(screen, /compareDecisions\(state, keepAll\)\.forEach \{ discard -> decide\(discard\) \}/,
  'a compare choice is applied only through the deck\'s own decide(), in order');
const flowClass = flow.slice(flow.indexOf('internal class DeclutterFilingFlow('), flow.indexOf('fun rememberDeclutterFilingFlow('));
assert.ok(flowClass.length > 0);
assert.doesNotMatch(panel + flowClass, /decide\(|onKeep|keepStore/, 'filing never keeps or sets aside the card');
assert.match(flow, /createWriteRequest/, 'a Move asks Android\'s own write permission');
assert.match(panel, /enabled = canFile[\s\S]*?enabled = canFile/, 'Move and Copy need a chosen folder');
assert.match(logic, /object UncalibratedQualityAdvisor[\s\S]*?NoSuggestion/, 'no suggestion without a calibrated score');
assert.match(screen, /compareSimilar: Boolean = false/, 'compare is off unless the source is a similar-photo group');
console.log('TIDY-1C compare and filing contract ok');
