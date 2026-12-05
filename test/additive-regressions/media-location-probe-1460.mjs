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
// Shard 1 skips the upgrade build/install; prepare APKs before any manual install.
const probe = script.slice(script.indexOf('media_location_probe_1460() {'), script.indexOf('\nprobe_status=0'));
assert.match(probe, /if \[\[ "\$SHARD_INDEX" != "0" \]\]; then\s+gradle :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --stacktrace \|\| return 1\s+fi\s+adb install -r "\$NEW"/);
assert.match(probe, /adb install -r "\$NEW" 2>&1 \| tee "\$dir\/install-app\.txt" \|\| return 1/);
assert.match(probe, /adb install -r "\$TEST" 2>&1 \| tee "\$dir\/install-test\.txt" \|\| return 1/);
console.log('PASS: #1460 isolated permission probe wiring');
