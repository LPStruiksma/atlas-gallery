import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";

// FEEL-1-PHONE (#1861): the in-app Speed test measures the five FEEL-1 journeys.
const read = (path) => readFileSync(new URL(`../../app/src/main/java/nl/atlas/gallery/${path}`, import.meta.url), "utf8");
const report = read("SpeedTestReport.kt");
const runner = read("SpeedTestRunner.kt");
const journeys = read("featureperf/FrameBudgetJourneys.kt");
const stats = read("featureperf/FrameBudgetStats.kt");

test("the report has one step per FEEL-1 journey, before the timed steps", () => {
  for (const id of ["feel_grid_fling", "feel_grid_pinch", "feel_viewer_swipe", "feel_details", "feel_filmstrip"]) {
    assert.ok(journeys.includes(`"${id}"`), `missing journey id ${id}`);
  }
  // The five stay first and in this order; the screens of later versions follow them.
  assert.match(report, /val feelSteps = listOf\(FEEL_GRID_FLING, FEEL_GRID_PINCH, FEEL_VIEWER_SWIPE, FEEL_DETAILS, FEEL_FILMSTRIP[,)]/);
  assert.match(runner, /if \(entry\.key in SpeedTestSteps\.feelSteps\) continue/);
  assert.match(runner, /feel\(steps, onProgress, results\)[\s\S]*results \+= looks\.during\(entry\.value\) \{ step\(entry\.key/);
});

test("journeys are measured with platform FrameMetrics, never while recording the screen", () => {
  assert.match(journeys, /addOnFrameMetricsAvailableListener/);
  assert.match(journeys, /FrameMetrics\.DEADLINE/);
  assert.match(journeys, /FrameMetrics\.TOTAL_DURATION/);
  // Review on 03753d4: a frame belongs to a journey by its intended vsync, after a drained callback boundary.
  assert.match(journeys, /FrameMetrics\.INTENDED_VSYNC_TIMESTAMP/);
  assert.match(journeys, /FrameSample\.window\(samples, beginNs, at\)/);
  assert.doesNotMatch(journeys, /executeShellCommand|"screenrecord|MediaProjectionManager/);
});

test("a journey that cannot run reports a typed reason, never zero frames", () => {
  assert.match(stats, /if \(totalsMs\.isEmpty\(\)\) return null/);
  assert.match(journeys, /throw Skip\("no frames drawn"\)/);
  assert.match(journeys, /too few photos \(\$have, needs \$needs\)/);
});

test("details keeps the swipe as the gesture and names any fallback on its row (Strategy option A)", () => {
  assert.match(journeys, /"atlas-viewer-details-open"/);
  assert.match(journeys, /swipe up left details shut; opened with Info/);
  assert.match(journeys, /swipe down left details open; closed with Back/);
});

test("the open photo is closed before the speed test looks for Pictures, one Back per layer (#2237)", () => {
  assert.match(journeys, /suspend fun showPictures\(act: Activity\): Node \{(?:\s*\/\/[^\n]*)*\s*closeViewer\(act\)/);
  assert.match(journeys, /back\(act\)\s*(?:\/\/[^\n]*\s*)*awaitGone\(top, CLOSE_TIMEOUT_MS\)/);
});
