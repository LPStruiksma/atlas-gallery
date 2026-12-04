import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import assert from 'node:assert/strict';

const read = path => readFileSync(new URL('../../' + path, import.meta.url), 'utf8');
const main = () => read('app/src/main/java/nl/atlas/gallery/MainActivity.kt');
test('historical baseline only witnesses a decoded, nonzero photo layer in the current grant epoch', () => {
  const code = main();
  assert.match(code, /LocalPerfA1PhotoDraw provides photoDraw/);
  assert.doesNotMatch(code, /Box\(Modifier\.fillMaxSize\(\)\.drawWithContent/);
  assert.match(code, /epoch == publishedGallery\.epoch[\s\S]*?publishedGallery\.showable\(grants\)[\s\S]*?perfA1Probe\.noteDraw\(publishedGallery\.fromCache\)/);
  assert.match(code, /drawContent\(\)\s+if \(size\.width > 0f && size\.height > 0f && hasPhoto\(\)\) witness\(epoch\)/);
  assert.match(code, /if \(shown != null\) \{[\s\S]*?photoDrawModifier\(photoDraw, publicationEpoch\)/);
  assert.match(code, /photoDrawModifier\(photoDraw, publicationEpoch\) \{ sharpLoaded\?\.value == true \}/);
  assert.match(code, /sharpLoaded\?\.value = state is AsyncImagePainter\.State\.Success/);
  assert.match(code, /val sharpLoaded = if \(photoDraw != null\) remember\(request\)/);
});
test('historical startup stays square and scale invocation excludes candidate-only tests', () => {
  const code = main();
  assert.match(code, /var originalProportions by rememberSaveable \{ mutableStateOf\(false\) \}/);
  assert.match(code, /var timelineEnabled by rememberSaveable \{ mutableStateOf\(true\) \}/);
  assert.doesNotMatch(code, /PicturesStartupPreferences/);
  const host = read('scripts/ci_android_upgrade_emulator.sh');
  assert.match(host, /run_perf_a1_cached_frame 150000/);
  assert.doesNotMatch(host, /PicturesScaleIndexJourneyTest|seedPicturesStartupCase/);
  assert.match(host, /surface=square stop=MEDIUM/);
  const fixture = read('app/src/androidTest/java/nl/atlas/gallery/PerfA1CachedFirstFrameBenchmarkTest.kt');
  assert.match(fixture, /setOf\(6, 150_000\)/);
  assert.match(fixture, /96 to 160, 160 to 96, 96 to 96/);
  assert.match(fixture, /densityPrefs.getInt\("photos", -1\)/);
});
