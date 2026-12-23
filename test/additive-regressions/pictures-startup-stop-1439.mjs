// #1439 (BRAND-L8-F2): what only source can show about the saved Pictures stop.
// The stop mapping, the first screenful and the inventory epochs are proven by
// PicturesStartupStopTest, DayRowsStartupPrefixTest and GalleryPublishedInventoryTest.
import test from 'node:test';
import assert from 'node:assert/strict';
import { chmodSync, existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(fileURLToPath(new URL('.', import.meta.url)), '..', '..');
const read = path => readFileSync(join(root, path), 'utf8');
const app = name => read('app/src/main/java/nl/atlas/gallery/' + name + '.kt');
const device = name => read('app/src/androidTest/java/nl/atlas/gallery/' + name + '.kt');
const between = (code, from, to) => {
  const start = code.indexOf(from);
  assert.ok(start >= 0, 'missing: ' + from);
  const end = code.indexOf(to, start);
  assert.ok(end > start, 'missing after it: ' + to);
  return code.slice(start, end);
};

test('Pictures and albums keep their own surface and stop', () => {
  const code = app('MainActivity');
  assert.match(code, /if \(albumRoute == null\) picturesOriginalState else albumOriginalState/);
  assert.match(code, /if \(albumRoute == null\) picturesTimelineDensity else/);
  // Every write of the saved stop is a Pictures one: no album pinch may change it.
  const writes = code.split('\n').filter(line => line.includes('picturesStartupPrefs.save('));
  assert.ok(writes.length >= 4, 'pinch, day stop and View sheet all save the stop');
  assert.match(app('featuregrid/AtlasTimelineGallery'),
    /if \(onExplicitDensityChange == null\) prefs\.edit\(\)\.putInt/);
});

test('the first screenful is not mistaken for the whole library', () => {
  const rows = app('featuregrid/AtlasRatioGallery');
  assert.match(rows, /val completePlan = ready\.mediaCount == items\.size/);
  assert.match(rows, /if \(dayMode && completePlan && /);
  assert.match(app('MainActivity'), /if \(ready\.mediaCount != pictures\.items\.size\) return@LaunchedEffect/);
});

test('zoom requests carry the epoch the host checks them against', () => {
  // The rows are planned per catalogueEpoch (kept across an unchanged scan) but
  // the host fences requests with the publication the rows show (#1681);
  // sending the former dropped every "Square grid" request after a rescan (#1641).
  const call = between(app('MainActivity'),
    'catalogueEpoch = if (albumRoute == null) pictures.catalogueEpoch',
    'onCompactGridRequested = { request ->');
  assert.match(call, /publicationEpoch = pictures\.publicationEpoch,/);
  assert.match(app('MainActivity'), /request\.isCurrentFor\(pictures\.publicationEpoch,/);
  const rows = app('featuregrid/AtlasRatioGallery');
  assert.match(rows, /ZoomEntryHandoff\.offer\(false, publicationEpoch,/);
  assert.match(rows, /rememberZoomEntry\(true, publicationEpoch,/);
});

test('an unchanged rescan re-stamps the rows instead of clearing them', () => {
  // ui-choice MEDIUM -> SMALL timed out on cdee71a7 (run 48301407228 attempt 2).
  const effect = between(app('MainActivity'),
    'LaunchedEffect(CatalogSourceKey(pictures.items), pictures.publicationEpoch) {',
    'val albumCards = rememberAsyncAlbumCards(');
  assert.match(effect, /ratioCatalogueEpoch == pictures\.catalogueEpoch\)\s*\{[\s\S]*?ratioEpoch = pictures\.publicationEpoch\s*\} else if/);
});

test('the per-photo draw witness exists only under the synthetic CI switch', () => {
  // #1045 measures every build, but a witness on each tile is a cost only CI pays.
  assert.match(app('MainActivity'), /perfA1Probe(\?)?\.debugWitness[\s\S]{0,400}?PicturesPhotoWitness\(/);
  const witness = app('featureperf/PicturesPhotoWitness');
  assert.match(witness, /if \(witness == null\) this else drawWithContent/);
  // No grant binder call once the probe has reported.
  assert.ok(witness.indexOf('if (!probe.wantsDraws) return@photoDraw') <
    witness.indexOf('readGalleryMediaGrant(context)'));
});

test('the failing-scan seam does nothing in a release build', () => {
  assert.match(app('GalleryRepository'), /picturesScanTestBoundary\(ticket\)/);
  assert.doesNotMatch(read('app/src/release/java/nl/atlas/gallery/PicturesScanTestSeam.kt'),
    /hook|throw|Mutable/);
});

test('device tests start on one known stop, also in single-class and retry runs', () => {
  // The shard script starts classes with its own arguments, so the listener
  // lives in the test manifest and not in a command line.
  const manifest = read('app/src/androidTest/AndroidManifest.xml');
  assert.match(manifest, /android:name="listener"\s+android:value="nl\.atlas\.gallery\.testkit\.PicturesStopListener"/);
  const listener = device('testkit/PicturesStopListener');
  assert.match(listener, /override fun testStarted/);
  // The host-driven phases seed and check this preference between two processes.
  assert.match(listener, /if \(args\.containsKey\("atlasPerfA1Phase"\)\) return/);
  assert.match(device('GalleryColdStartCacheTest'), /PicturesTestStopRule\(null\)/);
});

test('every phase the emulator script starts exists as a device test', () => {
  // A typo here otherwise shows only as "OK (0 tests)" after half an hour of CI.
  const host = read('scripts/ci_android_upgrade_emulator.sh');
  const fixture = device('PerfA1CachedFirstFrameBenchmarkTest');
  const calls = [...host.matchAll(/a1_phase ("?\$?[\w-]+"?) (\w+)(?: "?\$?[\w-]+"?)?(?: (Pictures\w+))?/g)];
  assert.ok(calls.length >= 12, 'found ' + calls.length + ' phases');
  for (const [text, phase, method, owner] of calls) {
    assert.ok(fixture.includes('@Test fun ' + method + '()'), text);
    if (!phase.includes('$')) assert.ok(fixture.includes('"' + phase + '"'), text);
    if (owner) assert.ok(fixture.includes('class ' + owner + ' '), text);
  }
  for (const tag of ['ATLAS_PICTURES_PLAN', 'ATLAS_PICTURES_FRAME', 'ATLAS_PICTURES_STARTUP']) {
    assert.ok(host.includes(tag + ':I'), tag);
    assert.ok(['MainActivity', 'featuregrid/AtlasRatioGallery', 'featureperf/PicturesPhotoWitness']
      .some(file => app(file).includes('"' + tag + '"')), tag + ' is logged by the app');
  }
  assert.ok(existsSync(join(root, 'scripts/ui-evidence.d/1439-pictures-startup.txt')));
});

test('the 150,000-photo run comes before the upgrade suite and only on an emulator', () => {
  const host = read('scripts/ci_android_upgrade_emulator.sh');
  const entry = between(host, 'if [[ "${ATLAS_PERF_A1_SCALE:-0}" == "1" ]]; then',
    'gradle -p upgrade-baseline :app:assembleDebug');
  assert.match(entry, /GITHUB_ACTIONS/);
  assert.match(entry, /ro\.kernel\.qemu/);
  assert.match(entry, /run_perf_a1_cached_frame 150000/);
  assert.match(entry, /exit 0/);
});

// The cold-start arm itself, run with an `adb` that answers like a phone: every start is a new
// process that logs a cached page, a completed frame, the refresh, the stop and the warm return.
const coldStarts = (rows, ticket, phase = 'INSTRUMENTATION_STATUS_CODE: 1\\nINSTRUMENTATION_STATUS_CODE: 0\\n\\nOK (1 test)') => {
  const host = read('scripts/ci_android_upgrade_emulator.sh');
  const from = host.indexOf('perf_a1_read_fatal_events() {');
  const arm = host.slice(from, host.indexOf('\n)\n', host.indexOf('run_perf_a1_cached_frame() (', from)) + 3);
  const dir = mkdtempSync(join(tmpdir(), 'atlas-1439-'));
  try {
    writeFileSync(join(dir, 'pid'), '1000');
    writeFileSync(join(dir, 'adb'), `#!/usr/bin/env bash
echo "$*" >> "${dir}/calls"
pid="$(cat "${dir}/pid")"
case "$*" in
  devices) printf 'List of devices attached\\nemulator-5554\\tdevice\\n' ;;
  *ro.kernel.qemu*) echo 1 ;;
  *ro.product.model*) echo synthetic ;;
  *ro.build.version.sdk*) echo 35 ;;
  *"am instrument"*) printf '${phase}\\n' ;;
  *"am force-stop"*) echo $((pid + 1)) > "${dir}/pid" ;;
  *"shell pidof"*) echo "$pid" ;;
  *"logcat -d"*ATLAS_PERF_A1:I*) printf '%s\\n' "event=cached_draw pid=$pid confirmed_by_ticket=${ticket}" "event=vsync_match pid=$pid" \\
      "mode=cold pid=$pid elapsed_ms=900.000 cached=1 draw=grid frame=completed" "event=refreshed pid=$pid grant=1" \\
      "event=stopped pid=$pid" "mode=warm pid=$pid elapsed_ms=100.000 cached=0 draw=grid frame=completed" ;;
  *"logcat -d"*ATLAS_PICTURES_STARTUP:I*) echo "pid=$pid surface=day stop=MEDIUM" ;;
esac
`);
    chmodSync(join(dir, 'adb'), 0o755);
    spawnSync('git', ['init', '-q', dir]);
    spawnSync('git', ['-C', dir, '-c', 'user.name=x', '-c', 'user.email=x', 'commit', '-q', '--allow-empty', '-m', 'x']);
    const run = spawnSync('bash', ['-c', arm + '\nRUNNER=runner\nrun_perf_a1_cached_frame ' + rows], {
      cwd: dir, encoding: 'utf8', timeout: 120_000,
      env: { ...process.env, GITHUB_ACTIONS: 'true', PATH: dir + ':' + process.env.PATH } });
    const lines = (run.stdout + run.stderr).split('\n');
    return { status: run.status, lines, calls: readFileSync(join(dir, 'calls'), 'utf8').split('\n'),
      count: text => lines.filter(line => line.includes(text)).length };
  } finally { rmSync(dir, { recursive: true, force: true }); }
};

test('150,000 photos: the first page comes from the cache, five times', () => {
  const run = coldStarts(150000, 'none');
  assert.equal(run.status, 0, run.lines.join('\n'));
  assert.equal(run.count('sample mode=cold'), 5);
  assert.equal(run.count('first_draw=cache'), 5);
  assert.equal(run.count('invalid_attempts=0'), 1);
});

test('150,000 photos: a first page that waited for the scan is no sample, and three of them fail', () => {
  const run = coldStarts(150000, '7');
  assert.equal(run.status, 1);
  assert.equal(run.count('sample mode=cold'), 0);
  assert.equal(run.count('reason=first_draw_waited_for_scan first_draw=scan_ticket_7'), 2);
  assert.equal(run.count('::error::PERF-A1A the first Pictures page waited for the scan: pid=1003'), 1);
  assert.equal(run.calls.filter(call => call.includes('atlasPerfA1Phase seed ')).length, 3,
    'each new attempt starts from the seeded cache, not from the one the app saved');
});

test('six photos: the scan is over before any page, so that is only counted', () => {
  // The start-up cases that follow want other stops than this phone has; the timed part is done.
  const run = coldStarts(6, '1');
  assert.equal(run.count('sample mode=cold'), 5);
  assert.equal(run.count('first_draw=scan_ticket_1'), 5);
  assert.equal(run.count('after_scan=5'), 1);
});

test('a phase whose test was skipped does not pass', () => {
  // What the runner prints for assumeTrue(false): the start, status -4, and still "OK (1 test)".
  const run = coldStarts(6, 'none', 'INSTRUMENTATION_STATUS_CODE: 1\\nINSTRUMENTATION_STATUS_CODE: -4\\n\\nOK (1 test)');
  assert.equal(run.status, 1);
  assert.equal(run.count('::error::PERF-A1A seed instrumentation did not pass, or its test was skipped'), 1);
  assert.equal(run.count('sample mode=cold'), 0);
});
