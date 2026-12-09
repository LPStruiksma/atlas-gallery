import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const source = readFileSync(new URL('../../app/src/androidTest/java/nl/atlas/gallery/featuregrid/DayRowsEvidenceTest.kt', import.meta.url), 'utf8');

test('day-row and square fling benchmark uses physical window frames, not virtual clock', () => {
  const benchmark = source.slice(source.indexOf('private class FrameRecorder'));
  assert.match(benchmark, /FrameMetrics\.TOTAL_DURATION/);
  assert.match(benchmark, /FrameMetrics\.DEADLINE/);
  assert.match(benchmark, /refreshRate/);
  assert.match(benchmark, /ActivityScenario\.launch/);
  assert.match(benchmark, /injectInputEvent/);
  assert.match(benchmark, /GridDensity\.MEDIUM/);
  assert.match(benchmark, /MIN_FRAMES\s*=\s*300/);
  assert.match(benchmark, /dropped_callbacks/);
  assert.doesNotMatch(benchmark, /performTouchInput|mainClock|16\.7/);
});
