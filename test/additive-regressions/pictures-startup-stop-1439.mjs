// BRAND-L8-F2: versioned Pictures zoom takes precedence over obsolete integer writes.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
const root = join(fileURLToPath(new URL('.', import.meta.url)), '..', '..');
const source = () => readFileSync(join(root, 'app/src/main/java/nl/atlas/gallery/featuregrid/PicturesStartupStop.kt'), 'utf8');

test('Pictures persists all six stops by name using a separate versioned key', () => {
  const code = source();
  assert.match(code, /PICTURES_ZOOM_KEY = "photos\.zoom\.v1"/);
  assert.match(code, /putString\(PICTURES_ZOOM_KEY, stop\.name\)/);
  assert.match(code, /containsKey\(PICTURES_ZOOM_KEY\)/);
  assert.match(code, /values\["photos"\]/);
  assert.doesNotMatch(code, /putInt\("photos"/);
});

const main = () => readFileSync(join(root, 'app/src/main/java/nl/atlas/gallery/MainActivity.kt'), 'utf8');
const timeline = () => readFileSync(join(root, 'app/src/main/java/nl/atlas/gallery/featuregrid/AtlasTimelineGallery.kt'), 'utf8');
test('startup chooses the Pictures surface synchronously and isolates album state', () => {
  const code = main();
  assert.match(code, /picturesStartupPrefs\.migrate\(\)/);
  assert.match(code, /picturesStartupStop\.isDayStop\(\)/);
  assert.match(code, /if \(albumRoute == null\) picturesOriginalState else albumOriginalState/);
  assert.match(code, /if \(albumRoute == null\) picturesTimelineDensity else/);
});
test('only accepted explicit Pictures zoom commits write the versioned stop', () => {
  const code = main();
  assert.match(code, /onExplicitDensityChange = if \(albumRoute == null\)/);
  assert.match(code, /picturesStartupPrefs\.save\(dayStop\)/);
  assert.match(code, /picturesStartupPrefs\.save\(next\)/);
  const grid = timeline();
  assert.match(grid, /if \(onExplicitDensityChange == null\) prefs\.edit\(\)\.putInt/);
  assert.match(grid, /density = level\s+explicitDensityCurrent\?\.invoke\(level\)/);
  assert.match(grid, /density = next\s+explicitDensityCurrent\?\.invoke\(next\)/);
});

const ratio = () => readFileSync(join(root, 'app/src/main/java/nl/atlas/gallery/featuregrid/AtlasRatioGallery.kt'), 'utf8');
test('Pictures day startup publishes a lazy exact viewport before full background planning', () => {
  const code = ratio();
  assert.match(code, /allowFirstViewportPrefix && dayOptions != null && plan == null/);
  assert.match(code, /object : AbstractList<DayMedia>\(\)/);
  assert.match(code, /planDayRowsFirstViewport\(projection, dayOptions\)/);
  assert.match(code, /plan = prefix\s+currentLayoutReady\(prefix\)/);
  assert.match(code, /val computed = withContext\(Dispatchers.Default\)/);
  assert.match(main(), /allowFirstViewportPrefix = albumRoute == null/);
});
test('incomplete viewport is not a full day selection or fast-scroll index', () => {
  const code = ratio();
  assert.match(code, /val completePlan = ready.mediaCount == items.size/);
  assert.match(code, /selecting = completePlan && selectedMediaUris != null/);
  assert.match(code, /if \(completePlan && sink != null && now != null\)/);
  assert.match(code, /if \(dayMode && completePlan && ready.rows.size > 1\)/);
  assert.match(main(), /if \(ready.mediaCount != visible.size\) return@LaunchedEffect/);
});

test('PERF-A1A counts drawn photo layers, not a nonempty catalogue or arranging wrapper', () => {
  const code = main();
  assert.match(code, /LocalPerfA1PhotoDraw provides photoDraw/);
  assert.doesNotMatch(code, /Box\(Modifier\.fillMaxSize\(\)\.drawWithContent/);
  assert.match(code, /epoch == publishedGallery\.epoch/);
  assert.match(code, /perfA1Probe\.noteDraw\(cached,\s*if \(cached && !publishedGallery\.fromCache\)[\s\S]*?publishedGallery\.epoch else null\)/);
  assert.match(code, /val photoDraw = LocalPerfA1PhotoDraw\.current/);
  assert.match(code, /if \(shown != null\) \{[\s\S]*?photoDrawModifier\(photoDraw, publicationEpoch\)/);
  assert.match(code, /sharpLoaded\?\.value = state is AsyncImagePainter\.State\.Success/);
  assert.match(code, /photoDrawModifier\(photoDraw, publicationEpoch\) \{ sharpLoaded\?\.value == true \}/);
  assert.match(code, /drawContent\(\)\s+if \(size\.width > 0f && size\.height > 0f && hasPhoto\(\)\) witness\(epoch\)/);
});

test('cold PERF-A1A fixture has real-shape inputs and verifies first-start migration after a host launch', () => {
  const fixture = readFileSync(join(root, 'app/src/androidTest/java/nl/atlas/gallery/PerfA1CachedFirstFrameBenchmarkTest.kt'), 'utf8');
  assert.match(fixture, /fixtureShapes = listOf\(96 to 160, 160 to 96, 96 to 96/);
  assert.match(fixture, /Bitmap\.createBitmap\(width, height,/);
  assert.match(fixture, /assertEquals\("Fixture dimensions changed", expected, actual\)/);
  assert.match(fixture, /assertTrue\("First-start benchmark must not inherit a Pictures zoom",/);
  assert.match(fixture, /phase\("verify"\)[\s\S]*?assertEquals\("Cold Pictures must persist MEDIUM"/);
});

test('host exercises legacy and versioned startup cases across real process boundaries', () => {
  const fixture = readFileSync(join(root, 'app/src/androidTest/java/nl/atlas/gallery/PerfA1CachedFirstFrameBenchmarkTest.kt'), 'utf8');
  const host = readFileSync(join(root, 'scripts/ci_android_upgrade_emulator.sh'), 'utf8');
  assert.match(fixture, /phase\("matrix-seed"\)/);
  assert.match(fixture, /phase\("matrix-verify"\)/);
  assert.match(fixture, /assertEquals\("Pictures legacy density must remain untouched"/);
  assert.match(host, /legacy-missing legacy-3 legacy-4 legacy-7 legacy-12 legacy-28 legacy-invalid/);
  assert.match(host, /ORIGINAL LARGE MEDIUM SMALL MONTH YEAR invalid-versioned/);
  assert.match(host, /a1_phase matrix-seed seedPicturesStartupCase/);
  assert.match(host, /a1_phase matrix-verify verifyPicturesStartupCase/);
  assert.match(host, /ATLAS_PICTURES_STARTUP/);
  assert.match(main(), /ATLAS_PICTURES_STARTUP/);
});

test('host proves UI-selected stops survive a separate cold process', () => {
  const fixture = readFileSync(join(root, 'app/src/androidTest/java/nl/atlas/gallery/PerfA1CachedFirstFrameBenchmarkTest.kt'), 'utf8');
  const host = readFileSync(join(root, 'scripts/ci_android_upgrade_emulator.sh'), 'utf8');
  assert.match(fixture, /class PicturesStartupChoiceJourneyTest/);
  assert.match(fixture, /SemanticsActions\.CustomActions/);
  assert.match(fixture, /assertTrue\("Gallery action rejected", action\.action\(\)\)/);
  assert.match(fixture, /ActivityScenario\.launch\(MainActivity::class\.java\)/);
  assert.match(host, /a1_phase matrix-seed seedPicturesStartupCase "\$initial"/);
  assert.match(host, /a1_phase ui-choice chooseStopThroughGallery "\$expected" PicturesStartupChoiceJourneyTest/);
  assert.match(host, /a1_phase matrix-verify verifyPicturesStartupCase "\$expected"/);
  assert.match(host, /pictures-startup-choice-\$\{expected\}\.png/);
});

test('legacy pinch evidence starts at real Pictures stops and verifies touch-selected persistence', () => {
  const android = 'app/src/androidTest/java/nl/atlas/gallery/';
  const pinch = readFileSync(join(root, android, 'featuregrid/PinchRealRatioJourneyTest.kt'), 'utf8');
  const remaining = readFileSync(join(root, android, 'ParityRemainingSurfaceJourneyTest.kt'), 'utf8');
  const additional = readFileSync(join(root, android, 'ParityAdditionalThemeJourneyTest.kt'), 'utf8');
  assert.match(pinch, /putString\("photos\.zoom\.v1", "SMALL"\)/);
  assert.doesNotMatch(pinch, /"4 columns"/);
  assert.match(pinch, /assertPicturesStop\("ORIGINAL"\)/);
  assert.match(pinch, /assertPicturesStop\("SMALL"\)/);
  for (const code of [remaining, additional]) {
    assert.match(code, /putString\("photos\.zoom\.v1", "MEDIUM"\)/);
    assert.doesNotMatch(code, /"4 columns"/);
    assert.match(code, /"Medium rows, real shape"/);
  }
  assert.match(remaining, /assertPicturesStop\("LARGE"\)/);
  assert.match(remaining, /assertPicturesStop\("ORIGINAL"\)/);
  assert.match(additional, /assertPicturesStop\("SMALL"\)/);
});

test('selection journeys seed a real square stop and keep six-item cross-row drag and exact share coverage', () => {
  const code = readFileSync(join(root, 'app/src/androidTest/java/nl/atlas/gallery/SelectionModeJourneyTest.kt'), 'utf8');
  const evidence = readFileSync(join(root, 'scripts/ui-evidence.d/select-every-mode.txt'), 'utf8');
  assert.match(code, /putString\("photos\.zoom\.v1", "SMALL"\)/);
  assert.match(code, /repeat\(16\)/);
  assert.match(code, /val day = i \/ 8/);
  assert.match(code, /val from = centre\(ids\[2\]\)/);
  assert.match(code, /val to = centre\(ids\[7\]\)/);
  assert.match(code, /assertTrue\("Drag must cross a row", to\.y > from\.y\)/);
  assert.match(code, /\(2\.\.7\)\.map \{ ids\[it\] \}\.toSet\(\)/);
  assert.match(code, /listOf\("timeline-7", "timeline-12", "timeline-28"\)/);
  assert.doesNotMatch(evidence, /selection-modes-timeline-4/);
  for (const mode of ['day-medium','day-large','plain-3','plain-4','plain-7']) {
    assert.ok(evidence.includes('selection-modes-' + mode));
  }
});

test('PERF-A2A measures genuine Pictures MEDIUM and SMALL surfaces, not obsolete timeline four columns', () => {
  const code = readFileSync(join(root, 'app/src/androidTest/java/nl/atlas/gallery/PerfA2GridFlingFramesBenchmarkTest.kt'), 'utf8');
  assert.match(code, /MEDIUM\("atlas-ratio-gallery", "atlas-ratio-media-", "Medium rows, real shape", null\)/);
  assert.match(code, /SMALL\("atlas-timeline-grid", "atlas-timeline-media-", "7 columns", 7\)/);
  assert.match(code, /putString\("photos\.zoom\.v1", mode\.name\)/);
  assert.match(code, /mediumRowsFling\(\) = measure\(Mode\.MEDIUM\)/);
  assert.match(code, /sevenColumnFling\(\) = measure\(Mode\.SMALL\)/);
  assert.match(code, /mode\.mediaId\(tag\) in ids/);
  assert.match(code, /mode\.stateDescription/);
  assert.match(code, /\.put\("zoom_stop", mode\.name\)/);
  assert.match(code, /\.put\("columns", mode\.columns \?: JSONObject\.NULL\)/);
  assert.match(code, /\.put\("scroll_delta_semantics",/);
  assert.match(code, /abs\(after\.scroll - before\.scroll\) > 1f/);
  assert.match(code, /assertEquals\(5, rounds\.length\(\)\)/);
  assert.doesNotMatch(code, /fourColumnFling/);
});

test('remaining MainActivity journeys distinguish default day rows from explicit square workloads', () => {
  const android = 'app/src/androidTest/java/nl/atlas/gallery/';
  const read = name => readFileSync(join(root, android, name + '.kt'), 'utf8');
  const rule = read('PicturesTestStopRule');
  assert.match(rule, /if \(stop == null\) edit\.remove\("photos.zoom.v1"\)\.remove\("photos"\)/);
  assert.match(rule, /finally/);
  assert.match(rule, /previousZoom/);
  assert.match(rule, /previousLegacy/);
  for (const name of ['GalleryMediaStoreObserverJourneyTest', 'SelectionMoreJourneyTest', 'LapisSlabJourneyTest', 'SystemThemeJourneyTest']) {
    assert.ok(read(name).includes('PicturesTestStopRule("SMALL")'), name);
  }
  const cold = read('GalleryColdStartCacheTest');
  assert.match(cold, /PicturesTestStopRule\(null\)/);
  assert.match(cold, /hasTestTag\("atlas-ratio-gallery"\)/);
  assert.match(cold, /onNodeWithTag\("atlas-timeline-grid"\)\.assertDoesNotExist\(\)/);
  for (const name of ['FloatingTabBarJourneyTest', 'HeaderScrollAwayJourneyTest']) {
    assert.ok(read(name).includes('PicturesTestStopRule("MEDIUM")'), name);
    assert.ok(read(name).includes('atlas-ratio-gallery'), name);
  }
  const face = read('benchmark/FaceScanThroughputBenchmarkTest');
  assert.match(face, /PicturesTestStopRule\("SMALL"\)/);
  assert.match(face, /SemanticsProperties\.StateDescription\) == "7 columns"/);
  assert.match(face, /\.put\("foreground_zoom_stop", "SMALL"\)/);
});

test('host proves touchscreen-selected day and square stops survive a separate cold process', () => {
  const fixture = readFileSync(join(root, 'app/src/androidTest/java/nl/atlas/gallery/PerfA1CachedFirstFrameBenchmarkTest.kt'), 'utf8');
  const host = readFileSync(join(root, 'scripts/ci_android_upgrade_emulator.sh'), 'utf8');
  assert.match(fixture, /phase == "touch-choice"/);
  assert.match(fixture, /compose\.onRoot\(\)\.performTouchInput/);
  assert.match(fixture, /pinch\(/);
  assert.match(fixture, /prefs\.getString\(key, null\) == expected/);
  assert.match(host, /a1_verify_choice touch-choice MEDIUM LARGE/);
  assert.match(host, /a1_verify_choice touch-choice MEDIUM SMALL/);
  assert.match(host, /a1_phase "\$choice_phase" chooseStopThroughGallery/);
  assert.match(host, /a1_phase matrix-verify verifyPicturesStartupCase "\$expected"/);
  assert.match(host, /pictures-startup-\$\{case\}-\$\{restart\}\.png/);
});

test('PERF-A1A scale arm materializes 150k distinct provider rows and reports its measured size', () => {
  const fixture = readFileSync(join(root, 'app/src/androidTest/java/nl/atlas/gallery/PerfA1CachedFirstFrameBenchmarkTest.kt'), 'utf8');
  const host = readFileSync(join(root, 'scripts/ci_android_upgrade_emulator.sh'), 'utf8');
  assert.match(fixture, /atlasPerfA1FixtureCount/);
  assert.match(fixture, /setOf\(6, 150_000\)/);
  assert.match(fixture, /for \(index in 1\.\.fixtureCount\)/);
  assert.match(fixture, /target\.contentResolver\.insert\(/);
  assert.match(fixture, /openOutputStream\(uri\)/);
  assert.match(fixture, /assertEquals\(fixtureCount, fixtures\.map \{ it\.id \}\.distinct\(\)\.size\)/);
  assert.match(fixture, /fixtures\.associateBy \{ it\.id \}/);
  assert.match(fixture, /assertEquals\(fixtureCount, all\.size\)/);
  assert.match(host, /-e atlasPerfA1FixtureCount "\$fixture_count"/);
  assert.match(host, /fixture_rows=\$fixture_count/);
  assert.match(host, /run_perf_a1_cached_frame 150000/);
  assert.match(host, /scale_first_draw.*!= "pid=\$pid surface=day stop=MEDIUM"/);
  assert.match(fixture, /if \(fixtureCount == 150_000\) \{\s+File\(target.noBackupFilesDir, "atlas-pictures-startup-matrix"\)/);
  assert.match(host, /if \[\[ "\$fixture_count" == "150000" \]\]; then/);
});

test('dedicated scale-only hosted entry runs before the upgrade suite and preserves phase diagnostics', () => {
  const host = readFileSync(join(root, 'scripts/ci_android_upgrade_emulator.sh'), 'utf8');
  const fixture = readFileSync(join(root, 'app/src/androidTest/java/nl/atlas/gallery/PerfA1CachedFirstFrameBenchmarkTest.kt'), 'utf8');
  const mode = host.indexOf('if [[ "${ATLAS_PERF_A1_SCALE:-0}" == "1" ]]; then');
  const upgrade = host.indexOf('gradle -p upgrade-baseline :app:assembleDebug');
  assert.ok(mode >= 0 && mode < upgrade);
  const entry = host.slice(mode, upgrade);
  assert.match(entry, /GITHUB_ACTIONS/);
  assert.match(entry, /ro\.kernel\.qemu/);
  assert.match(entry, /run_perf_a1_cached_frame 150000/);
  assert.match(entry, /exit 0/);
  assert.match(host, /phase_record="ui-evidence\/perf-a1-\$\{fixture_count\}-\$\{phase_seq\}-\$\{phase\}\.txt"/);
  assert.match(host, /phase=\$phase.*event=begin/);
  assert.match(host, /phase=\$phase.*event=end.*exit=\$instrument_status/);
  assert.match(fixture, /ATLAS_PERF_A1_FIXTURE/);
  assert.match(fixture, /index % 5_000 == 0/);
  assert.match(fixture, /\(index \+ 1\) % 5_000 == 0/);
});

test('150k candidate separately exercises the complete day index, deep recreation and exact day selection', () => {
  const fixture = readFileSync(join(root, 'app/src/androidTest/java/nl/atlas/gallery/PerfA1CachedFirstFrameBenchmarkTest.kt'), 'utf8');
  const host = readFileSync(join(root, 'scripts/ci_android_upgrade_emulator.sh'), 'utf8');
  assert.match(fixture, /class PicturesScaleIndexJourneyTest/);
  assert.match(fixture, /atlasPerfA1Phase.*"scale-index"/);
  assert.match(fixture, /SemanticsActions\.SetProgress\) \{ it\(1f\) \}/);
  assert.match(fixture, /scenario\.recreate\(\)/);
  assert.match(fixture, /tailIds\.all/);
  assert.match(fixture, /assertEquals\(tailIds, selectedIds\)/);
  assert.ok(host.indexOf('a1_phase scale-index exerciseFullIndexAfterColdSamples') > host.indexOf('aggregate mode=cold n='));
});


test('scale evidence observes the actual decoded tile on the prefix and full plan, not planner publication', () => {
  const code = ratio();
  const host = readFileSync(join(root, 'scripts/ci_android_upgrade_emulator.sh'), 'utf8');
  assert.match(main(), /internal val LocalPerfA1PhotoDraw/);
  assert.match(code, /val parentPhotoDraw = LocalPerfA1PhotoDraw.current/);
  assert.match(code, /planPhotoDraw[\s\S]*?parentPhotoDraw\(epoch\)[\s\S]*?ATLAS_PICTURES_PLAN/);
  assert.match(code, /CompositionLocalProvider\(LocalPerfA1PhotoDraw provides planPhotoDraw\)/);
  assert.match(code, /stage=\$stage.*epoch=\$epoch/);
  assert.match(code, /media=\$\{ready.mediaCount\} total=\$\{items.size\}/);
  assert.match(code, /anchor=\$anchorIndex offset=\$\{state.firstVisibleItemScrollOffset\}/);
  assert.match(host, /ATLAS_PICTURES_PLAN:I/);
  assert.match(host, /pictures-startup-150k-plan-\$\{i\}.txt/);
  assert.match(host, /prefix_full_same_epoch_anchor=/);
});

test('Pictures startup captures actual S24 theme and font variants outside timed measurements', () => {
  const host = readFileSync(join(root, 'scripts/ci_android_upgrade_emulator.sh'), 'utf8');
  const start = host.indexOf('a1_capture_startup_variants() (');
  const end = host.indexOf('  a1_capture_startup_variants\n', start);
  assert.ok(start > host.indexOf('aggregate mode=cold n=') && end > start);
  const variant = host.slice(start, end);
  for (const expected of [
    'adb shell wm size 1080x2340', 'adb shell wm density 450',
    'for theme in light dark', 'for font in 1.0 2.0',
    'a1_phase matrix-seed seedPicturesStartupCase legacy-missing',
    'pid=$variant_pid surface=day stop=MEDIUM',
    'adb exec-out screencap -p',
    'a1_phase matrix-verify verifyPicturesStartupCase legacy-missing',
    'trap restore_startup_display EXIT',
    'adb shell wm size "$old_size"', 'adb shell wm density "$old_density"'
  ]) assert.ok(variant.includes(expected), expected);
});


test('default Pictures day rows retain quiet empty state and real hosted empty and denied evidence', () => {
  assert.match(main(), /if \(albumRoute == null && originalProportions && visible\.isEmpty\(\)\) \{\s*if \(!busy && !sortPending && !albumSelectionPending && !scopedPending\) \{\s*AtlasEmptyState\(title = "No photos yet",\s*titleTag = "atlas-pictures-empty"\)/);
  const fixture = readFileSync(join(root, 'app/src/androidTest/java/nl/atlas/gallery/PerfA1CachedFirstFrameBenchmarkTest.kt'), 'utf8');
  const host = readFileSync(join(root, 'scripts/ci_android_upgrade_emulator.sh'), 'utf8');
  assert.match(fixture, /class PicturesStartupQuietStateJourneyTest/);
  assert.match(fixture, /assertTrue\("Empty evidence requires an empty provider", GalleryRepository\(target\)\.load\(\)\.isEmpty\(\)\)/);
  assert.match(fixture, /hasTestTag\("atlas-pictures-empty"\)/);
  assert.match(fixture, /hasTestTag\("atlas-photos-permission"\)/);
  assert.match(fixture, /assertTrue\("Denied evidence requires no real media grant", !readGalleryMediaGrant\(target\)\.hasAny\)/);
  assert.match(fixture, /uiAutomation\.takeScreenshot\(\)/);
  assert.match(host, /a1_phase quiet-denied permissionDenied none PicturesStartupQuietStateJourneyTest/);
  assert.match(host, /a1_phase quiet-empty emptyPictures none PicturesStartupQuietStateJourneyTest/);
  assert.match(host, /a1_phase cleanup cleanupOnlyPerfA1Fixture\s+seeded=0/);
  assert.match(host, /run-as "\$pkg" cat files\/pictures-startup-quiet-\$state\.png/);
});

test('fresh Pictures loading, failed provider ticket and actual Retry use a debug-only scan seam', () => {
  const read = path => readFileSync(join(root, path), 'utf8');
  const repo = read('app/src/main/java/nl/atlas/gallery/GalleryRepository.kt');
  const debug = read('app/src/debug/java/nl/atlas/gallery/PicturesScanTestSeam.kt');
  const release = read('app/src/release/java/nl/atlas/gallery/PicturesScanTestSeam.kt');
  const fixture = read('app/src/androidTest/java/nl/atlas/gallery/PerfA1CachedFirstFrameBenchmarkTest.kt');
  const host = read('scripts/ci_android_upgrade_emulator.sh');
  assert.match(repo, /withContext\(Dispatchers.IO\) \{\s*val scanContext = currentCoroutineContext\(\)\s*picturesScanTestBoundary\(ticket\)/);
  assert.match(debug, /@Volatile.*hook/s);
  assert.doesNotMatch(release, /hook|throw|Mutable/);
  assert.match(fixture, /CompletableDeferred<Long>/);
  assert.match(fixture, /releaseFailure\.await\(\)/);
  assert.match(fixture, /failedInventoryEpoch\.value == failedTicket/);
  assert.match(fixture, /hasText\("Retry"\)\)\.performClick\(\)/);
  assert.match(fixture, /publishedInventory\.value\.epoch > failedTicket/);
  assert.match(fixture, /PicturesScanTestSeam\.hook = null/);
  assert.match(host, /a1_phase quiet-failure loadingFailureAndRetry none PicturesStartupQuietStateJourneyTest/);
});

test('matrix logs decoded-photo vsync and exact FrameMetrics correlation separately from sampled pixels', () => {
  const code = main();
  const host = readFileSync(join(root, 'scripts/ci_android_upgrade_emulator.sh'), 'utf8');
  assert.match(code, /fun noteMatrixPhotoDraw\(/);
  assert.match(code, /actualVsyncNs == matrixPhotoVsyncNs/);
  assert.match(code, /perfA1Probe\.noteMatrixPhotoDraw\(surface, stop.name\)/);
  assert.match(host, /ATLAS_PICTURES_FRAME:I/);
  assert.match(host, /pixel_alignment=unproven/);
});

test('square-specific selection, viewer and person-swap journeys explicitly choose an available square stop', () => {
  for (const file of ['GalleryViewerSharedTransitionJourneyTest', 'SelectionMoveRepublicationJourneyTest',
    'SelectionPillJourneyTest', 'SelectionResultSnackbarJourneyTest', 'featureidentity/ui/SwapPersonEntryEvidenceTest']) {
    const code = readFileSync(join(root, 'app/src/androidTest/java/nl/atlas/gallery', file + '.kt'), 'utf8');
    assert.match(code, /\.around\(PicturesTestStopRule\("SMALL"\)\)/, file);
  }
});

test('surface-independent Pictures journeys accept the new real-shape surface without dropping checks', () => {
  for (const file of ['FindSimilarAppJourneyTest', 'StrictModeBaselineTest', 'PeopleForceStopRelaunchTest',
    'PeopleVisualResumeRetentionTest', 'PeoplePrototypeJourneyTest']) {
    const code = readFileSync(join(root, 'app/src/androidTest/java/nl/atlas/gallery', file + '.kt'), 'utf8');
    assert.match(code, /atlas-ratio-(gallery|media-)/, file);
  }
});

test('Pictures day rows share the pinned collapsing header and keep the photo coordinates below it', () => {
  const host = main();
  const rows = ratio();
  assert.match(host, /val ratioHeaderScrollsWithGrid = photosControls && originalProportions &&/);
  assert.match(host, /header = if \(ratioHeaderScrollsWithGrid\) scrollingPhotosHeader else null/);
  assert.match(host, /header = if \(headerScrollsWithGrid\) scrollingPhotosHeader else null/);
  assert.match(rows, /LocalAtlasHeaderCollapsed provides \(headerCollapsed && !pinHeader\)/);
  assert.match(rows, /testTag\("atlas-scrolling-header"\)/);
  assert.match(rows, /top = with\(density\) \{ shellHeaderPx.toDp\(\) \}/);
  assert.match(rows, /focusY \+ state.layoutInfo.viewportStartOffset/);
  assert.match(rows, /visibleTop = \{ shellHeaderPx.toFloat\(\) \}/);
});

test('PERF-A2A preserves all five real throws when a previous fling reaches a scroll boundary', () => {
  const code = readFileSync(join(root, 'app/src/androidTest/java/nl/atlas/gallery/PerfA2GridFlingFramesBenchmarkTest.kt'), 'utf8');
  assert.match(code, /val maxScroll: Float/);
  assert.match(code, /if \(down\) before\.scroll >= before\.maxScroll else before\.scroll <= 1f/);
  assert.match(code, /listOf\(true, true, false, false, true\)/);
  const loop = code.slice(code.indexOf('for ((index, down)'), code.indexOf('val display = context.resources.displayMetrics'));
  assert.ok(loop.indexOf('SemanticsActions.ScrollToIndex') >= 0);
  assert.ok(loop.indexOf('SemanticsActions.ScrollToIndex') < loop.indexOf('sampler.start()'));
  assert.match(loop, /before = readGrid\(vm, mode\)/);
  assert.match(loop, /boundary_reposition_before_capture/);
  assert.match(loop, /abs\(after\.scroll - before\.scroll\) > 1f/);
  assert.match(loop, /sample\.frames >= 4/);
});

test('header menu journey deliberately opens the square surface, not migrated MEDIUM', () => {
  const code = readFileSync(join(root, 'app/src/androidTest/java/nl/atlas/gallery/CompactHeaderJourneyTest.kt'), 'utf8');
  assert.match(code, /\.around\(PicturesTestStopRule\("SMALL"\)\)/);
  assert.match(code, /atlas-timeline-toggle"\)\.assertIsSelected\(\)/);
  assert.match(code, /atlas-timeline-toggle"\)\.assertIsNotSelected\(\)/);
});

test('selection exercises SMALL cross-row sharing separately from actual MEDIUM day headings', () => {
  const code = readFileSync(join(root, 'app/src/androidTest/java/nl/atlas/gallery/SelectionModeJourneyTest.kt'), 'utf8');
  assert.match(code, /assertEquals\(\(2\.\.7\)\.map \{ ids\[it\] \}\.toSet\(\),/);
  assert.match(code, /fun dayRowsSelectExactDayGroups\(/);
  assert.match(code, /hasTestTag\("atlas-day-heading"\) and hasText\(label\)/);
  assert.match(code, /"Medium rows, real shape"/);
  assert.match(code, /assertDaySelection\(\(0\.\.15\)\.toSet\(\)\)/);
  assert.match(code, /assertDaySelection\(\(0\.\.7\)\.toSet\(\)\)/);
  assert.doesNotMatch(code, /atlas-timeline-header-header:DAY:/);
});

test('incremental timeline anchor uses measured vertical content padding without changing other target callers', () => {
  const geometry = readFileSync(join(root, 'app/src/main/java/nl/atlas/gallery/featuregrid/TimelineGridGeometry.kt'), 'utf8');
  const gallery = readFileSync(join(root, 'app/src/main/java/nl/atlas/gallery/featuregrid/AtlasTimelineGallery.kt'), 'utf8');
  assert.match(geometry, /verticalContentPaddingPx: Int = 0/);
  assert.match(geometry, /heightPx \+ verticalContentPaddingPx - viewport\.heightPx/);
  assert.match(gallery, /layout\.beforeContentPadding \+ layout\.afterContentPadding/);
  assert.match(gallery, /verticalContentPaddingPx = focus\.verticalContentPaddingPx/);
});

test('cold day diagnostics distinguish committed projection, planner readiness and cancellation from decoded draw', () => {
  const host = main();
  const rows = ratio();
  // #1045 installs the probe in every build: phase logs follow the debug witness only.
  assert.match(host, /if \(perfA1Probe\?\.debugWitness == true && tab == 0 && albumRoute == null && originalProportions\)/);
  assert.match(host, /ATLAS_PICTURES_PHASE[\s\S]*phase=projection[\s\S]*cached=\$\{publishedGallery.fromCache\}[\s\S]*sort_pending=\$sortPending[\s\S]*visible=\$\{visible.size\}/);
  assert.match(rows, /val traceStartupPlan = allowFirstViewportPrefix && dayMode && LocalPerfA1DebugWitness.current/);
  assert.match(rows, /tracePlan\("start"\)[\s\S]*planDayRowsFirstViewport/);
  assert.match(rows, /currentLayoutReady\(prefix\)\s+tracePlan\("prefix_ready", prefix.mediaCount\)/);
  assert.match(rows, /currentLayoutReady\(computed\)\s+tracePlan\("full_ready", computed.mediaCount\)/);
  assert.match(rows, /catch \(cancelled: kotlinx.coroutines.CancellationException\)\s*\{\s*tracePlan\("cancelled"\)\s*throw cancelled/);
  assert.match(rows, /parentPhotoDraw\(epoch\)/);
  assert.match(host, /perfA1Probe\.noteDraw\(cached,[\s\S]*?publishedGallery\.epoch else null\)/);
});


test('cached sort stages trace enqueue, worker start and completion without changing ordering', () => {
  const code = main();
  const producer = code.slice(code.indexOf('internal fun rememberAsyncSortedCatalog(',
    code.indexOf('/** The common sort pipeline')));
  assert.match(producer, /phase=sort_enqueue[\s\S]*phase=sort_start[\s\S]*phase=sort_end/);
  assert.match(producer, /withContext\(Dispatchers\.Default\)[\s\S]*sortMedia\(media, sort, seed/);
  assert.match(producer, /phase=sort_failed[\s\S]*throw failure/);
});

test('scale witness retains timestamped phase and draw logs before any retry or failure', () => {
  const host = readFileSync(join(root, 'scripts/ci_android_upgrade_emulator.sh'), 'utf8');
  const start = host.indexOf('pids+=("$pid")');
  const capture = host.indexOf('ATLAS_PICTURES_PHASE:I', start);
  const failure = host.indexOf('fresh background publication did not follow cold render', start);
  assert.ok(start >= 0 && capture > start && capture < failure);
  assert.match(host.slice(start, failure), /adb logcat -d -v threadtime -s ATLAS_PICTURES_PHASE:I ATLAS_PICTURES_PLAN:I ATLAS_PERF_A1:I ATLAS_SCAN:I/);
  assert.match(host, /pictures-startup-phase-\$\{#pids\[@\]\}-pid\$\{pid\}\.txt/);
  assert.match(host, /logcat exit=\$phase_status/);
});

test('scale cleanup waits on the typed provider race and retains its exact exception', () => {
  const fixture = readFileSync(join(root, 'app/src/androidTest/java/nl/atlas/gallery/PerfA1CachedFirstFrameBenchmarkTest.kt'), 'utf8');
  assert.match(fixture, /settledLoad\(settleTimeoutMs: Long = 0L\)/);
  assert.match(fixture, /catch \(e: GalleryProviderSnapshotChanged\)/);
  assert.match(fixture, /Log\.w\("ATLAS_PERF_A1_FIXTURE", .*?, e\)/);
  assert.match(fixture, /throw e/);
  assert.match(fixture, /assertEquals\(0, rows\(settleTimeoutMs = 120_000L\)\.size\)/);
  assert.match(fixture, /target\.contentResolver\.unregisterContentObserver\(observer\)/);
});

test('scale index distinguishes initial scrub from recreation and keeps the raw failed tree', () => {
  const fixture = readFileSync(join(root, 'app/src/androidTest/java/nl/atlas/gallery/PerfA1CachedFirstFrameBenchmarkTest.kt'), 'utf8');
  assert.match(fixture, /waitForTail\("after_scrub"\)/);
  assert.match(fixture, /waitForTail\("after_recreate"\)/);
  assert.match(fixture, /onRoot\(useUnmergedTree = true\)\.printToString\(\)/);
  assert.match(fixture, /Log\.e\("ATLAS_PERF_A1_FIXTURE", .*?, failure\)/);
  assert.match(fixture, /throw failure/);
});

test('cold PERF-A1A accepts a validated sorted projection of the cached catalogue without requiring list object identity', () => {
  const host = main();
  const witness = host.slice(host.indexOf('val stableCachedPlan = epoch == publishedGallery.epoch'),
    host.indexOf('CompositionLocalProvider(LocalPerfA1PhotoDraw provides photoDraw)'));
  assert.match(witness, /matchingSort === photosShown/);
  assert.match(witness, /albumRoute == null && !scopedActive && hiddenAlbums\.isEmpty\(\)/);
  assert.match(witness, /publishedGallery\.items === media/);
  assert.match(witness, /readGalleryMediaGrant\(context\) == grants/);
  assert.doesNotMatch(witness, /visible === publishedGallery\.items/);
  assert.match(witness, /publishedGallery\.fromCache \|\|\s*publishedGallery\.catalogueEpoch != publishedGallery\.epoch/);
  assert.match(witness, /perfA1Probe\.noteDraw\(cached/);
  // Tiles report the publication epoch; an unchanged scan keeps catalogueEpoch,
  // so comparing a tile draw with catalogueEpoch can never attribute it (#1641).
  assert.ok(host.indexOf('val stableCachedPlan = epoch == publishedGallery.epoch') >= 0);
  assert.match(host, /LocalGalleryPublicationEpoch provides inventory\.epoch/);
});

test('day-row zoom requests carry the publication epoch the host checks them against', () => {
  // The Pictures ratio plan is keyed on catalogueEpoch (kept across an unchanged
  // scan), but the host fences "Square grid" / pinch requests with
  // publishedGallery.epoch. Sending catalogueEpoch silently dropped every
  // request after a rescan (PERF-A1A ui-choice SMALL, #1641).
  const ratio = readFileSync(join(root, 'app/src/main/java/nl/atlas/gallery/featuregrid/AtlasRatioGallery.kt'), 'utf8');
  assert.match(ratio, /publicationEpoch: Long = catalogueEpoch/);
  assert.match(ratio, /anchor, focusY, publicationEpoch, destination = destination/);
  assert.match(ratio, /ZoomEntryHandoff\.offer\(false, publicationEpoch,/);
  assert.match(ratio, /rememberZoomEntry\(true, publicationEpoch,/);
  const host = main();
  const call = host.slice(host.indexOf('catalogueEpoch = if (albumRoute == null) publishedGallery.catalogueEpoch'),
    host.indexOf('onCompactGridRequested = { request ->'));
  assert.match(call, /publicationEpoch = publishedGallery\.epoch,/);
  assert.match(host, /request\.isCurrentFor\(publishedGallery\.epoch,/);
});

test('always-on #1045 probe keeps tile draws cheap and startup logs debug-only', () => {
  const host = main();
  const rows = ratio();
  assert.match(host, /val wantsDraws: Boolean get\(\) = !reported && !stopped && !closed && photosActive/);
  const witness = host.slice(host.indexOf('val photoDraw: (Long) -> Unit = photoDraw@'),
    host.indexOf('CompositionLocalProvider(LocalPerfA1PhotoDraw provides photoDraw'));
  // A warm return bumps drawGeneration; reading it in each tile's draw scope redraws them.
  assert.match(witness, /perfA1Probe\.drawGeneration < 0/);
  // No grant binder calls once the probe has reported.
  assert.ok(witness.indexOf('if (!perfA1Probe.wantsDraws) return@photoDraw') <
    witness.indexOf('readGalleryMediaGrant(context)'));
  assert.match(host, /perfA1Probe\.debugWitness && java\.io\.File\(context\.noBackupFilesDir,/);
  assert.match(host, /if \(debugWitness\) Log\.i\("ATLAS_PICTURES_PHASE",/);
  assert.match(host, /if \(debugWitness\) Log\.i\("ATLAS_PERF_A1",\s*"event=cached_draw pid=\$\{android\.os\.Process\.myPid\(\)\} confirmed_by_ticket=/);
  assert.match(rows, /if \(epoch == publicationEpoch && planDrawLogged\.compareAndSet/);
});

test('an unchanged rescan re-stamps the Pictures ratio plan instead of clearing it', () => {
  // ui-choice MEDIUM -> SMALL timed out on cdee71a7 (run 48301407228 attempt 2):
  // the plan is keyed on catalogueEpoch, so after an unchanged scan nothing
  // called onLayoutReady and ratioEpoch stayed -1, refusing the Square grid request.
  const host = main();
  const effect = host.slice(host.indexOf('LaunchedEffect(CatalogSourceKey(visible), publishedGallery.epoch) {'),
    host.indexOf('val albumCards = rememberAsyncAlbumCards('));
  assert.match(effect, /albumRoute == null && ratioLayout != null && ratioCatalog === visible &&/);
  assert.match(effect, /ratioCatalogueEpoch == publishedGallery\.catalogueEpoch\)\s*\{[\s\S]*?ratioEpoch = publishedGallery\.epoch\s*\} else if/);
  assert.match(effect, /ratioCatalogueEpoch = -1L/);
  assert.match(host, /ratioEpoch = publishedGallery\.epoch\s+ratioCatalogueEpoch = publishedGallery\.catalogueEpoch/);
});
