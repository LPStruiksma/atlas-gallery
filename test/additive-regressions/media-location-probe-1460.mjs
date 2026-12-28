import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const script = readFileSync('scripts/ci_android_upgrade_emulator.sh', 'utf8');
const manifest = readFileSync('app/src/main/AndroidManifest.xml', 'utf8');
const test = readFileSync('app/src/androidTest/java/nl/atlas/gallery/MediaLocationPermissionProbeTest.kt', 'utf8');
assert.equal((manifest.match(/android:name="android.permission.ACCESS_MEDIA_LOCATION"/g) || []).length, 1);
assert.match(script, /notAnnotation=nl\.atlas\.gallery\.MediaLocationProbeOnly/);
assert.match(script, /for mode in full partial denied/);
assert.match(script, /dumpsys package nl\.atlas\.gallery/);
assert.match(script, /-e class nl\.atlas\.gallery\.MediaLocationPermissionProbeTest/);
assert.ok(script.includes("OK (1 test)"));
assert.ok(script.indexOf('media_location_probe_1460 || probe_status=$?') >= 0 && script.indexOf('media_location_probe_1460 || probe_status=$?') < script.indexOf('gradle :app:connectedDebugAndroidTest'), 'probe precedes connected suite');
assert.match(test, /@MediaLocationProbeOnly/);
assert.match(test, /ActivityResultContracts\.RequestPermission\(\)/);
assert.match(test, /callback\.countDown\(\)/);
assert.match(test, /takeScreenshot\(\)/);
// The upgrade-only phase skips the probe: probe_status is set before the suite block.
assert.ok(script.indexOf('\nprobe_status=0\n') >= 0 && script.indexOf('\nprobe_status=0\n') < script.indexOf('if [[ "$run_suite" == "1" ]]'), 'probe_status set before the suite block');
// Shard 1 skips the upgrade build/install; prepare APKs before any manual install.
const probe = script.slice(script.indexOf('media_location_probe_1460() {'), script.indexOf('\nmedia_location_probe_1460 || probe_status=$?'));
assert.match(probe, /if \[\[ "\$SHARD_INDEX" != "0" \]\]; then\s+gradle :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --stacktrace \|\| return 1\s+fi\s+adb install -r "\$NEW"/);
assert.match(probe, /adb install -r "\$NEW" 2>&1 \| tee "\$dir\/install-app\.txt" \|\| return 1/);
assert.match(probe, /adb install -r "\$TEST" 2>&1 \| tee "\$dir\/install-test\.txt" \|\| return 1/);
const copy = readFileSync('app/src/androidTest/java/nl/atlas/gallery/AlbumCopyMetadataTest.kt', 'utf8');
assert.match(copy, /@MediaLocationProbeOnly\s+@RunWith\(AndroidJUnit4::class\)\s+class GrantedAlbumCopyMetadataTest/);
assert.match(copy, /assertEquals\("Location grant must match the isolated test premise"/);
assert.match(copy, /MediaStore\.setRequireOriginal\(sources\[0\]\)/);
assert.match(script, /-e class nl\.atlas\.gallery\.GrantedAlbumCopyMetadataTest/);
assert.ok(script.indexOf('if [[ "$mode" == "full" ]]') < script.indexOf('done\n  # Leave the ordinary suite'));
assert.match(script, /granted-copy-instrumentation\.txt/);
assert.match(script, /cat "\$dir\/\$mode-logcat\.txt"/);
// Picker scope is observed through an actual runtime selection, not shell-granted bits.
assert.match(script, /for mode in full partial denied picker/);
assert.match(test, /ActivityResultContracts\.RequestMultiplePermissions\(\)/);
assert.match(test, /permission_allow_selected_button/);
assert.match(test, /assertEquals\("Picker selection must expose exactly one synthetic fixture"/);
assert.match(test, /assertEquals\("Location request must not change picker row scope"/);
assert.match(test, /Settings\.ACTION_APPLICATION_DETAILS_SETTINGS/);
assert.match(test, /settings-app/);
assert.match(test, /settings-permissions/);
assert.match(script, /picker-choice picker-grid picker-result settings-app settings-permissions/);
// Settings can expose a clickable row while a previously captured label node is stale.
assert.match(test, /private fun clickSettingsRow\(/);
assert.match(test, /clickSettingsRow\("Permissions"\)/);
assert.match(test, /clickSettingsRow\("Photos and videos"\)/);
assert.match(test, /settings-photo-detail/);
assert.match(script, /settings-permissions settings-photo-detail/);
// System UI waits are driven by accessibility changes, not fixed sleeps.
assert.doesNotMatch(test, /(?:SystemClock|Thread)\.sleep\(/);
assert.match(test, /setOnAccessibilityEventListener\s*\{/);
assert.match(test, /setOnAccessibilityEventListener\(null\)/);
assert.match(test, /changes\.tryAcquire\(/);
console.log('PASS: #1460 isolated permission probe wiring');
// #1774: the SAME-SPOT EXIF reader is proven granted only in this isolated lane.
const sameSpot = readFileSync('app/src/androidTest/java/nl/atlas/gallery/SameSpotJourneyTest.kt', 'utf8');
assert.match(sameSpot, /@MediaLocationProbeOnly\s+@RunWith\(AndroidJUnit4::class\)\s+class GrantedSameSpotExifReaderTest/);
assert.doesNotMatch(sameSpot, /grantRuntimePermission\([^)]*ACCESS_MEDIA_LOCATION/);
assert.match(script, /-e class nl\.atlas\.gallery\.GrantedAlbumCopyMetadataTest,nl\.atlas\.gallery\.GrantedSameSpotExifReaderTest/);
assert.ok(script.includes("OK (2 tests)"));
