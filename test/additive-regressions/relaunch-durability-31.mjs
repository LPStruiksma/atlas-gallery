import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, resolve } from 'node:path';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const read = (path) => readFileSync(resolve(root, path), 'utf8');
const host = read('app/src/main/java/nl/atlas/gallery/PeopleDiscoveryHost.kt');
const micro = read('app/src/main/java/nl/atlas/gallery/featuremedia/MicroThumbnails.kt');

// A cold-start permission observation must not erase previously chosen
// face/visual discovery, and genuinely revoked scopes must stay hidden.
// A fresh process has no scope after a real OS revoke as well as a pending refresh.
// The actual Android grant loss must clear the saved opt-in unconditionally.
assert.match(host, /if \(!photoGrantCurrent\(\)\) \{\s*Log\.i\("ATLAS_FACE", "publication_revoke cause=android_grant_lost"\)\s*revoke\(\)/);
assert.doesNotMatch(host, /if \(synchronized\(lock\) \{ scope == null \}\)/);
assert.match(host, /visualOptedIn = optedIn && optInMemory\.loadVisual\(\)/);
assert.match(host, /optInMemory\.saveVisual\(true\)/);
assert.match(host, /optInMemory\.saveVisual\(false\)/);
assert.match(host, /fun scopeCurrent\(epoch: String\): Boolean =\s*liveEpoch == epoch && synchronized\(lock\) \{ optedIn \} && photoGrantCurrent\(\)/);

const copy = read('app/src/main/java/nl/atlas/gallery/PeopleStatusCopy.kt');
const activity = read('app/src/main/java/nl/atlas/gallery/MainActivity.kt');

// While asynchronous publication is restoring the real host, Settings must
// say so rather than showing the terminal "Unavailable" status.
assert.match(activity, /scanLoading = access && discovery\.status == null/);
assert.match(copy, /if \(loading\) return RESTORING/);
assert.match(copy, /RESTORING = "Restoring…"/);

// Not cacheDir: Android is allowed to purge cacheDir under storage pressure,
// which makes every gallery relaunch regenerate all micro thumbnails.
assert.match(micro, /MicroThumbnailStore\(\s*File\(context\.noBackupFilesDir, "atlas-micro-v1"\)/);
assert.match(micro, /budgetPending = true/);
assert.match(micro, /store = microStore[\s\S]*?CoroutineScope\(SupervisorJob\(\) \+ Dispatchers\.IO\)\.launch[\s\S]*?StatFs\(context\.filesDir\.absolutePath\)/);
assert.match(micro, /microStore\.updateBudget\(microThumbnailDiskBudgetBytes\(total\)\)/);
// Nothing is written before the budget is known; what is browsed may go a bounded bit past it (#2323).
assert.match(micro, /if \(store\.budgetReady && store\.keepsBrowsed\(\)\)/);
const warmer = read('app/src/main/java/nl/atlas/gallery/featuremedia/MicroThumbnailWarmer.kt');
assert.equal((warmer.match(/store\.awaitBudget\(\)/g) || []).length, 2);
// A relaunch with the access of before keeps the copies; narrower access empties them, also when it
// narrowed while Atlas was not running. SharpThumbnailStoreTest runs KeptCopiesAccess itself (#1229).
// What charging made is forgotten before the access is noted as handled, so it is made again (#2630).
assert.match(micro, /val lost = access\?\.observe\(kinds\) \?: 0/);
assert.match(micro, /if \(lost != 0\) Thread\(\{\s*for \(kept in stores\) kept\.clear\(\)\s*SharpThumbnails\.filled\?\.forget\(\)\s*access\?\.emptied\(lost\)/);
// connectedDebugAndroidTest can uninstall/reinstall both test and target APKs;
// the separate-process phase must reinstall them before granting photo access.
const ciScript = read('scripts/ci_android_upgrade_emulator.sh');
// A connected-suite failure must not suppress the independent PRIV-3 lifecycle
// phases, but it remains a blocking status after those phases have run.
const connectedExit = ciScript.indexOf(
  'if [[ "$connected_status" != "0" ]]; then exit "$connected_status"; fi'
);
const connectedRun = ciScript.indexOf('gradle :app:connectedDebugAndroidTest');
const appInstall = ciScript.indexOf('adb install -r "$NEW"', connectedRun);
const testInstall = ciScript.indexOf('adb install -r "$TEST"', appInstall);
const mediaGrant = ciScript.indexOf('adb shell pm grant nl.atlas.gallery android.permission.READ_MEDIA_IMAGES', testInstall);
const privateLifecycle = ciScript.indexOf('private_work_lifecycle || private_work_status=$?', mediaGrant);
const combinedGate = ciScript.indexOf(
  'if [[ "$connected_status" != "0" || "$private_work_status" != "0" ]]',
  privateLifecycle
);
assert.ok(connectedRun >= 0 && appInstall > connectedRun && testInstall > appInstall &&
  mediaGrant > testInstall && privateLifecycle > mediaGrant && combinedGate > privateLifecycle,
  'run independent lifecycle evidence after the connected suite, and gate on both statuses afterward');
assert.ok(connectedExit > combinedGate &&
  ciScript.indexOf('if [[ "$connected_status" != "0" ]]; then exit "$connected_status"; fi', 0) === connectedExit,
  'the connected-test exit must occur only inside the post-lifecycle combined gate');
assert.match(ciScript, /Emulator acceptance failed \(connectedDebugAndroidTest=\$connected_status, PRIV-3=\$private_work_status\)/);
assert.match(ciScript, /if \[\[ "\$connected_status" != "0" \]\]; then exit "\$connected_status"; fi/);
assert.match(ciScript, /exit "\$private_work_status"/);

console.log('relaunch-durability-31: source contracts pass');
