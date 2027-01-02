import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";

const read = (path) => readFileSync(new URL(`../../app/src/main/java/nl/atlas/gallery/${path}`, import.meta.url), "utf8");
const viewer = read("GalleryViewer.kt");
const main = read("MainActivity.kt");
const external = read("featureintents/ExternalViewerHost.kt");
const settings = read("AtlasSettingsScreen.kt");
const rows = read("AtlasSettingsRows.kt");
const auto = read("ViewerVideoAutoplay.kt");
const rotation = read("RotationRoutes.kt");
const page = viewer.slice(viewer.indexOf("internal fun VideoPage("), viewer.indexOf("internal fun PlaybackKeepScreenOn("));

test("VIDEO-AUTO #1652: a new settled page is one activation, armed once and disarmed when its player loads", () => {
  assert.match(viewer, /snapshotFlow \{ pagerState\.settledPage \}\.collect \{ page ->/);
  assert.match(viewer, /videoAutoplayPage = viewerVideoAutoplayArm\(previousSettled, page, videoAutoplayPage,/);
  assert.match(viewer, /autoPlayOnLoad = rotationPlayback\?\.autoPlayUri == media\.uri \|\|\s*videoAutoplayPage == page,/);
  assert.match(viewer, /if \(videoAutoplayPage == page\) videoAutoplayPage = VIEWER_NO_AUTOPLAY_PAGE/);
  // The start is consumed even when an exclusion stops it, so it never fires later.
  assert.match(page, /onAutoPlayConsumed\(\)\s*if \(autoPlayMayStart\(\)\) result\.player\.play\(\)/);
});

test("VIDEO-AUTO #1652: never while scrubbing, zoomed, in Details, or in the lock-screen camera review", () => {
  assert.match(viewer, /viewerVideoAutoplayMayStart\(\s*scrubbing = videoScrubBridge\.scrubbing,\s*zoomed = currentZoom\.floatValue > 1\.01f,\s*detailsOpen = detailsOpen\)/);
  assert.match(auto, /!enabled \|\| access == ViewerAccess\.SECURE -> VIEWER_NO_AUTOPLAY_PAGE/);
  assert.match(auto, /settledPage == previousSettledPage -> armedPage/);
});

test("VIDEO-AUTO #1652: a rotation restore leaves its entry page to ROT-1", () => {
  assert.match(rotation, /restoredEntry = true/);
  assert.match(viewer, /val rotationRestored = rotationPlayback\?\.takeRestoredEntry\(\) == true/);
  // Every host (main, Details-layer, external): the last settled page is saved state, an index only.
  assert.match(viewer, /val autoplayActivatedPage = rememberSaveable \{ mutableIntStateOf\(VIEWER_NO_AUTOPLAY_PAGE\) \}/);
  assert.match(viewer, /val restoredEntry = rotationRestored \|\|\s*autoplayActivatedPage\.intValue != VIEWER_NO_AUTOPLAY_PAGE/);
  assert.match(viewer, /autoplayActivatedPage\.intValue = page/);
});

test("VIDEO-AUTO #1652: the gallery's viewers read the Settings switch; ON by default", () => {
  assert.match(auto, /const val DEFAULT = true/);
  assert.match(main, /val viewerVideoAutoplay = remember\(context\) \{ ViewerVideoAutoplay\.fromPrefs\(context\) \}/);
  assert.equal((main.match(/videoAutoplay = viewerVideoAutoplay,/g) ?? []).length, 2);
  assert.match(external, /videoAutoplay = LocalContext\.current\.let/);
  assert.match(settings, /SettingsSwitchRow\("Play videos automatically"/);
  assert.match(rows, /toggleable\(value = checked,[\s\S]{0,40}role = Role\.Switch/);
  assert.match(settings, /VideoAutoplayRow\(\)/);
});
