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
console.log('PASS: #1460 isolated permission probe wiring');
