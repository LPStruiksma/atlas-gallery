// LIFE-2 (#1794): user-started Scan now and Run speed test run as expedited foreground
// WorkManager work with native Stop notifications, survive ON_PAUSE/ON_STOP, keep the
// charging-only periodic scan untouched, persist the completed speed-test report across
// restart, and wait for foreground return before running the five FEEL-1 smoothness steps.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const read = (path) => readFileSync(path, 'utf8');
const host = read('app/src/main/java/nl/atlas/gallery/PeopleDiscoveryHost.kt');
const manualWorker = read('app/src/main/java/nl/atlas/gallery/featureface/work/ManualPeopleScanWorker.kt');
const bgScheduler = read('app/src/main/java/nl/atlas/gallery/featureface/work/PeopleScanWorkScheduler.kt');
const speedWorker = read('app/src/main/java/nl/atlas/gallery/SpeedTestWorker.kt');
const speedSession = read('app/src/main/java/nl/atlas/gallery/SpeedTestSession.kt');
const reportStore = read('app/src/main/java/nl/atlas/gallery/SpeedTestReportStore.kt');
const app = read('app/src/main/java/nl/atlas/gallery/AtlasApplication.kt');
const journeys = read('app/src/main/java/nl/atlas/gallery/featureperf/FrameBudgetJourneys.kt');
const support = read('app/src/main/java/nl/atlas/gallery/ForegroundWorkSupport.kt');
const evidence = read('scripts/ui-evidence.d/1794-life2-foreground.txt');

test('charging-only background PeopleScanWorkScheduler remains untouched', () => {
  assert.match(bgScheduler, /\.setRequiresCharging\(true\)/);
  assert.match(bgScheduler, /\.setRequiresBatteryNotLow\(true\)/);
  assert.match(bgScheduler, /\.setRequiresStorageNotLow\(true\)/);
});

test('manual Scan now runs as expedited foreground work and survives ON_PAUSE/ON_STOP', () => {
  assert.match(manualWorker, /setExpedited\(OutOfQuotaPolicy\.RUN_AS_NON_EXPEDITED_WORK_REQUEST\)/);
  assert.match(manualWorker, /createCancelPendingIntent\(id\)/);
  assert.match(manualWorker, /setContentTitle\("Finding faces"\)/);
  assert.match(manualWorker, /addAction\(Notification\.Action\.Builder\(null, "Stop", cancel\)\.build\(\)\)/);
  assert.doesNotMatch(host, /if \(!visible\) stopManualForeground/);
  assert.match(host, /fun startManualForegroundScan/);
  assert.match(host, /fun requestStopManualScan/);
});

test('Run speed test runs as expedited foreground work and persists completed reports atomically', () => {
  assert.match(speedWorker, /setExpedited\(OutOfQuotaPolicy\.RUN_AS_NON_EXPEDITED_WORK_REQUEST\)/);
  assert.match(speedWorker, /createCancelPendingIntent\(id\)/);
  assert.match(speedWorker, /addAction\(Notification\.Action\.Builder\(null, "Stop", cancel\)\.build\(\)\)/);
  assert.match(speedSession, /SpeedTestWorkScheduler\.enqueue/);
  assert.match(reportStore, /temp\.renameTo\(target\)/);
  assert.match(app, /SpeedTestSession\.install\(this\)/);
  assert.match(support, /FOREGROUND_SERVICE_TYPE_DATA_SYNC/);
});

test('FEEL-1 smoothness steps wait for Atlas to return to foreground instead of skipping immediately', () => {
  assert.match(journeys, /suspend fun awaitForegroundReturn/);
  assert.match(journeys, /val initial = awaitForegroundReturn\(/);
});

test('LIFE-2 declares S24+ light/dark, 200% font, and native notification shade evidence', () => {
  for (const name of [
    'life2-1794-people-scan-light',
    'life2-1794-people-scan-dark',
    'life2-1794-people-scan-font200-light',
    'life2-1794-settings-active-light',
    'life2-1794-settings-active-dark',
    'life2-1794-settings-active-font200-dark',
    'life2-1794-shade-scan-light',
    'life2-1794-shade-speed-dark',
  ]) {
    assert.ok(evidence.includes(name), `missing evidence entry ${name}`);
  }
});
