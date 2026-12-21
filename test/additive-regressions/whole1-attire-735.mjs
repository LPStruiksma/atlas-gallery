import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const root = new URL('../../', import.meta.url);
const read = (path) => readFileSync(new URL(path, root), 'utf8');

test('WHOLE-1 (#735): attire package exists, stays dormant, and appends aggregate whole1: diagnostics line', () => {
  const source = read('app/src/main/java/nl/atlas/gallery/featurepeople/attire/AttireEvidenceSource.kt');
  const gate = read('app/src/main/java/nl/atlas/gallery/featurepeople/attire/AttireSessionGate.kt');
  const crop = read('app/src/main/java/nl/atlas/gallery/featurepeople/attire/TorsoCropGeometry.kt');
  const metrics = read('app/src/main/java/nl/atlas/gallery/featurepeople/attire/Whole1Metrics.kt');
  const runner = read('app/src/main/java/nl/atlas/gallery/featurepeople/attire/AttireAndroidRunner.kt');
  const capture = read('app/src/main/java/nl/atlas/gallery/AtlasDiagnosticsCapture.kt');
  const queueScreen = read('app/src/main/java/nl/atlas/gallery/SamePersonQueueScreen.kt');
  const peopleHost = read('app/src/main/java/nl/atlas/gallery/PeopleDiscoveryHost.kt');
  const wholeDoc = read('docs/people/WHOLE_PERSON_L1.md');
  const visionDoc = read('docs/product/ATLAS_VISION.md');

  // AttireEvidenceSource implements EvidenceSource for EvidenceLayer.ATTIRE only, and stays dormant.
  assert.match(source, /class AttireEvidenceSource[\s\S]*:\s*EvidenceSource/);
  assert.match(source, /EvidenceLayer\.ATTIRE/);
  assert.doesNotMatch(queueScreen, /AttireEvidenceSource/,
    'WHOLE-1 attire evidence must remain dormant and not wired into SamePersonQueueScreen');
  assert.doesNotMatch(peopleHost, /AttireEvidenceSource/,
    'WHOLE-1 attire evidence must remain dormant and not wired into PeopleDiscoveryHost');

  // Session gate enforces same local day, <= 3 h, different photo (same photo = veto).
  assert.match(gate, /MAX_SESSION_GAP_MS/);
  assert.match(gate, /SAME_PHOTO_VETO/);

  // Torso crop records both crop (a) geometric and crop (b) MediaPipe/BlazePose methods.
  assert.match(crop, /GEOMETRIC_A/);
  assert.match(crop, /BLAZEPOSE_LANDMARKS_B/);

  // Aggregate-only line format matches WHOLE-1 contract.
  assert.match(metrics, /whole1: v=1 pos=/);
  assert.match(metrics, /at neg-1%:/);
  assert.match(metrics, /crop_b_found=/);
  assert.match(metrics, /ms p50\/p95 S1 /);
  assert.match(metrics, /stop=/);

  // Runner queries confirmed faces only (never auto-added people_matched) and enforces 3,000-pair / 5-min caps.
  assert.match(runner, /FROM people_confirmed\b/);
  assert.doesNotMatch(runner, /(?:FROM|JOIN)\s+people_matched\b/i,
    'WHOLE-1 measurement must use confirmed faces only, never auto-added people_matched');
  assert.match(runner, /DEFAULT_MAX_PAIRS\s*=\s*(?:3_000|Whole1PairSampler\.DEFAULT_MAX_PAIRS)/);
  assert.match(runner, /DEFAULT_TIME_BUDGET_MS\s*=\s*5L \* 60L \* 1000L/);

  // Export diagnostics appends the whole1: line.
  assert.match(capture, /Whole1DiagnosticsRunner/);
  assert.match(capture, /Whole1Metrics\.formatLine/);

  // Docs carry the bundled-model route and go/no-go thresholds.
  assert.match(wholeDoc, /0\.80/);
  assert.match(wholeDoc, /15%/);
  assert.match(wholeDoc, /150 ms/);
  assert.match(wholeDoc, /whole1:/);
  assert.match(visionDoc, /Whole-person identity \(body, attire, context\).*#735/);

  // Raw diagnostics preservation, partial decode failure reporting, and sampling budget/cancellation.
  const sampler = read('app/src/main/java/nl/atlas/gallery/featurepeople/attire/Whole1PairSampler.kt');
  assert.match(metrics, /class Whole1DiagnosticStore\b/);
  assert.doesNotMatch(metrics, /0x20\.\.0x7E/,
    'Whole1Metrics must not strip non-ASCII Unicode details from diagnostic reasons');
  assert.match(metrics, /\[truncated \$\{cleaned\.length\}c; full=\$ref\]/);
  assert.match(runner, /partial_decode_failures\(/);
  assert.match(runner, /sampling_budget_exceeded\(/);
  assert.match(sampler, /fun sampleWithBudget\b/);
  assert.match(sampler, /isDeadlineExceeded/);
  assert.match(sampler, /checkCancelled/);
});
