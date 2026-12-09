// Regression for atlas-gallery #1635: the launcher can rebuild its app drawer after
// changing display/night mode. Never substitute repeated blind swipes for readiness.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const source = readFileSync('app/src/androidTest/java/nl/atlas/gallery/LapisLauncherSplashEvidenceTest.kt', 'utf8');
const section = source.slice(source.indexOf('abstract class LapisRealLauncherEvidence'), source.indexOf('@RunWith(AndroidJUnit4::class)\nclass LapisRealLauncherLightEvidenceTest'));

test('real launcher evidence checks installed ATLAS entry and visible drawer before screenshot', () => {
  assert.match(section, /LauncherApps/);
  assert.match(section, /getActivityList\(/);
  assert.match(section, /launcherEntryVisible\(/);
  assert.match(section, /window\.isActive/);
  assert.match(section, /lastSwipeAt/);
  assert.match(section, /val box = lapisIcon\(frame\)/);
  assert.match(section, /if \(box != null && previous != null && near\(box, previous\)\)/);
  assert.match(section, /awaitStableIcon\(/);
  assert.match(section, /saveBitmapEvidence\("lapis656-real-launcher-/);
  assert.match(section, /lapisIcon\(frame\)/);
  assert.doesNotMatch(section, /while \(frame == null && tries < 4\)/, 'no blind four-shot launcher restart');
  assert.doesNotMatch(section, /KEYCODE_ALL_APPS/, 'no alternating undiscoverable launcher command');
});

test('both themes keep the same real screenshot and icon check', () => {
  assert.match(source, /class LapisRealLauncherLightEvidenceTest : LapisRealLauncherEvidence\(dark = false\)/);
  assert.match(source, /class LapisRealLauncherDarkEvidenceTest : LapisRealLauncherEvidence\(dark = true\)/);
  assert.match(section, /uiEvidenceProblem\(shot\)/);
  assert.match(section, /lastScan/);
  assert.match(section, /white > 20/);
});
