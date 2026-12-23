import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const viewer = readFileSync(new URL('../../app/src/main/java/nl/atlas/gallery/GalleryViewer.kt', import.meta.url), 'utf8');
// #131: scrim colours live in AtlasTokens (raw-colour guard); values are checked there.
const tokens = readFileSync(new URL('../../app/src/main/java/nl/atlas/gallery/featuredesign/AtlasTokens.kt', import.meta.url), 'utf8');

// #142: a structural guard supplements actual emulator image comparisons.
test('viewer chrome has independent top/bottom scrims and cutout-safe horizontal margins', () => {
  assert.match(viewer, /atlas-viewer-top-chrome/);
  assert.match(viewer, /atlas-viewer-bottom-chrome/);
  assert.match(viewer, /Brush\.verticalGradient\(listOf\(AtlasTokens\.Colors\.Viewer\.ChromeScrimTop, Color\.Transparent\)\)/);
  assert.match(viewer, /Brush\.verticalGradient\(listOf\(Color\.Transparent, AtlasTokens\.Colors\.Viewer\.ChromeScrimBottom\)\)/);
  assert.match(tokens, /val ChromeScrimTop = Color\(0xB8000000\)/);
  assert.match(tokens, /val ChromeScrimBottom = Color\(0xCC000000\)/);
  assert.match(viewer, /WindowInsets\.safeDrawing\.only\(\s*WindowInsetsSides\.Top \+ WindowInsetsSides\.Horizontal\)/);
  assert.match(viewer, /WindowInsets\.safeDrawing\.only\(\s*WindowInsetsSides\.Bottom \+ WindowInsetsSides\.Horizontal\)/);
});

test('tap-to-hide also toggles system bars, leaving video controls inside safe area', () => {
  assert.match(viewer, /ViewerSystemBars\(visible = chromeVisible\)/);
  assert.match(viewer, /if \(visible\) controller\.show\(WindowInsetsCompat\.Type\.systemBars\(\)\)/);
  assert.match(viewer, /else controller\.hide\(WindowInsetsCompat\.Type\.systemBars\(\)\)/);
  // A tap toggles the chrome in both states; the details sheet is a state of the viewer and stays.
  assert.equal((viewer.match(/onToggleChrome = \{ chromeVisible = !chromeVisible \}/g) || []).length, 2);
  assert.match(viewer, /AnimatedVisibility\(chromeVisible && playbackFailure == null && !retrying,\s*modifier = Modifier\.align\(Alignment\.BottomCenter\)\s*\.windowInsetsPadding\(WindowInsets\.safeDrawing\.only\(\s*WindowInsetsSides\.Bottom \+ WindowInsetsSides\.Horizontal\)/);
  // The compact failure/retry overlay stays inset-safe even with normal chrome hidden.
  assert.match(viewer, /if \(playbackFailure != null \|\| retrying\) \{\s*AtlasGalleryTheme\(dark = true\) \{\s*val panel = Modifier\.align\(Alignment\.BottomCenter\)\s*\.windowInsetsPadding\(WindowInsets\.safeDrawing\.only\(\s*WindowInsetsSides\.Bottom \+ WindowInsetsSides\.Horizontal\)/);
});

test('the details sheet is a state of the viewer, reachable without a gesture', () => {
  const activity = readFileSync(new URL('../../app/src/main/java/nl/atlas/gallery/MainActivity.kt', import.meta.url), 'utf8');
  const sheet = readFileSync(new URL('../../app/src/main/java/nl/atlas/gallery/ViewerDetailsSheet.kt', import.meta.url), 'utf8');
  const parts = readFileSync(new URL('../../app/src/main/java/nl/atlas/gallery/ViewerSheetParts.kt', import.meta.url), 'utf8');
  // Both library viewers open photos with it; other hosts keep full screen.
  // #2303: Back from AI Edit or Swap person shows the photo as it was left, without it when it was closed.
  assert.equal((activity.match(/ sheetFirst = true/g) || []).length, 1);
  assert.match(activity, /var viewerSheetFirst by rememberSaveable \{ mutableStateOf\(true\) \}/);
  assert.match(activity, /viewerSheetFirst = true\s/);
  assert.match(activity, / sheetFirst = viewerSheetFirst,/);
  assert.match(viewer, /sheetFirst: Boolean = false/);
  // Back never needs two presses: only the viewer's own handler exists.
  assert.equal((viewer.match(/BackHandler\(/g) || []).length, 1);
  assert.match(viewer, /if \(detailsOpen\) "Hide details" else "Show details"/);
  assert.match(parts, /contentDescription = "Hide details"/);
  // It follows the phone's theme inside the dark viewer.
  assert.match(sheet, /AtlasGalleryTheme\(dark = LocalAtlasPhoneDark\.current \?: LocalAtlasDark\.current\)/);
});

test('the current strip item has a white ring inside a black keyline and no sphere', () => {
  const strip = readFileSync(new URL('../../app/src/main/java/nl/atlas/gallery/ViewerVideoScrubber.kt', import.meta.url), 'utf8');
  assert.match(viewer, /if \(selected\) Modifier\.viewerRingKeyline\(STRIP_TILE_RADIUS\)/);
  assert.match(strip, /drawRoundRect\(Color\.Black, Offset\(-line, -line\)/);
  assert.doesNotMatch(viewer, /atlas-filmstrip-sphere/);
});
