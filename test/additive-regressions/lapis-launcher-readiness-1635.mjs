// Regression for #996: launcher icon verification must not depend on flaky
// emulator Launcher3 drawer visibility or pixel-scanning timing.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const source = readFileSync('app/src/androidTest/java/nl/atlas/gallery/LapisLauncherSplashEvidenceTest.kt', 'utf8');

test('shipped adaptive launcher icon and illustrative sheet checks remain', () => {
  assert.match(source, /class LapisLauncherResourcesTest/);
  assert.match(source, /fun launcherIconIsAdaptiveWithLapisGroundAndMonochromeLayer\(/);
  assert.match(source, /class LapisLauncherSheetEvidenceTest/);
  assert.match(source, /fun launcherSheetLight\(/);
  assert.match(source, /fun launcherSheetDark\(/);
  assert.match(source, /fun legacyStartingWindow\(/);
  assert.match(source, /class LapisLauncherResourcesTest/);
});

test('neither theme uses the nondeterministic real-launcher app drawer probe', () => {
  assert.doesNotMatch(source, /class LapisRealLauncher(Light|Dark)EvidenceTest/);
  assert.doesNotMatch(source, /abstract class LapisRealLauncherEvidence/);
  assert.doesNotMatch(source, /installedIconInEmulatorLauncherAppList/);
  assert.doesNotMatch(source, /LauncherApps/);
  assert.doesNotMatch(source, /KEYCODE_HOME/);
  assert.doesNotMatch(source, /lapis656-real-launcher-/);
});
