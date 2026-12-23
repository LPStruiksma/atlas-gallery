// #1439 (BRAND-L8-F2): what only source can show about the saved Pictures stop.
// The stop mapping, the first screenful and the inventory epochs are proven by
// PicturesStartupStopTest, DayRowsStartupPrefixTest and GalleryPublishedInventoryTest.
import test from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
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
