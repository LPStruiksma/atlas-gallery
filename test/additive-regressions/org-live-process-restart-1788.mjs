// #1788 review (PR 2118): living albums must survive a REAL process restart, not
// only ActivityScenario.recreate(): seed and verify are separate instrumentation
// runs with a host force-stop between them, and verify proves a new OS process.
// Also: at 200% text the Search actions wrap instead of squeezing to letters.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const read = path => readFileSync(new URL('../../' + path, import.meta.url), 'utf8');
const test = read('app/src/androidTest/java/nl/atlas/gallery/featurecollections/LivingAlbumsProcessRelaunchTest.kt');
const script = read('scripts/ci_android_upgrade_emulator.sh');
const controls = read('app/src/main/java/nl/atlas/gallery/featuresearch/LocalSearchControls.kt');
assert.match(test, /Process\.getStartElapsedRealtime\(\) > previousStart/);
assert.match(test, /ActivityScenario\.launch\(MainActivity::class\.java\)/);
for (const album of ['CATEGORY_ALBUM', 'SEARCH_ALBUM', 'FOLDER_ALBUM'])
  assert.match(test, new RegExp('assertAlbum\\(' + album));
assert.doesNotMatch(test, /recreate\(\)/);
assert.match(script, /run_living_relaunch_phase seed seedBeforeForceStop[^\n]*\n[\s\S]{0,120}adb shell am force-stop nl\.atlas\.gallery\s+run_living_relaunch_phase verify verifyAfterForceStop/);
assert.match(script, /run_living_relaunch_phase cleanup cleanupAfterForceStop/);
assert.match(script, /PASS: #1788 living albums survive a separate-process restart/);
// The Save / Clear filters actions share a FlowRow, never a plain Row.
assert.match(controls, /FlowRow\([\s\S]{0,200}horizontalArrangement = Arrangement\.End[\s\S]{0,300}SaveAsLivingAlbumButton/);
assert.match(controls, /Text\(if \(filters\.excludedAlbumLocations\.isEmpty\(\)\) "Selected albums, any of them" else "Albums",[^)]*\n?[^)]*modifier = Modifier\.weight\(1f\)\)/);
console.log('org-live process restart and large-text guards OK');
