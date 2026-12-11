import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";

const root = new URL("../../", import.meta.url);
const source = path => readFileSync(new URL(path, root), "utf8");

test("LAND-1: landscape square-grid columns derive from measured safe viewport", () => {
  const helper = source("app/src/main/java/nl/atlas/gallery/featuregrid/LandscapeGridColumns.kt");
  assert.match(helper, /fun landscapeGridColumns\(/);
  assert.match(helper, /portraitColumns/);
  assert.match(helper, /viewportWidthPx/);
  assert.match(helper, /viewportHeightPx/);
  assert.match(helper, /coerceAtLeast\(portraitColumns\)/);
  const feature = source("app/src/main/java/nl/atlas/gallery/featuregrid/AtlasFeatureGrid.kt");
  const timeline = source("app/src/main/java/nl/atlas/gallery/featuregrid/AtlasTimelineGallery.kt");
  assert.match(feature, /landscapeGridColumns\(/);
  assert.doesNotMatch(feature, /screenWidthDp|screenHeightDp/);
  assert.match(feature, /columnsFor\(level: GridDensity, widthPx: Int, heightPx: Int\)/);
  assert.match(timeline, /landscapeGridColumns\(/);
});

test("LAND-1: landscape viewer has one measured bottom control band, no elevated video row", () => {
  const viewer = source("app/src/main/java/nl/atlas/gallery/GalleryViewer.kt");
  assert.match(viewer, /atlas-viewer-bottom-chrome/);
  assert.match(viewer, /landscapeChrome/);
  assert.match(viewer, /STRIP_ITEM_WIDTH \* 3/);
  assert.match(viewer, /atlas-viewer-action-slab/);
  assert.match(viewer, /atlas-filmstrip-ring/);
  assert.match(viewer, /transportWidth = if/);
  assert.match(viewer, /availableBandWidth = \(maxWidth - 16\.dp\)/);
  // One measured geometry budget must govern both filmstrip and video transport.
  // A minimum 48 dp play target cannot disappear behind the slab on narrow windows.
  assert.match(viewer, /val availableBandWidth = \(maxWidth - 16\\.dp\)/);
  assert.match(viewer, /val videoMinimum = if \(landscapeChrome && current\\.isVideo\) VIEWER_TARGET/);
  assert.match(viewer, /val transportWidth = if \(landscapeChrome && current\\.isVideo\)/);
  assert.match(viewer, /useTopLandscapeOverflow = landscapeChrome && actionCount > 0 && !showBandSlab/);
  assert.match(viewer, /Modifier\\.align\\(Alignment\\.TopEnd\\)/);

  assert.match(viewer, /availableBandWidth - actualSlabWidth - actualActionGap/);
  assert.match(viewer, /val compactActions = landscapeChrome/);
  assert.match(viewer, /val videoMinimum = if \(landscapeChrome && current\.isVideo\) VIEWER_TARGET/);
  assert.match(viewer, /atlas-viewer-landscape-overflow/);
  assert.match(viewer, /showBandSlab/);
  assert.match(viewer, /val overflowOnly = landscapeChrome/);
  // In the extreme narrow-safe-width case, the action slab yields to play,
  // but the same existing overflow remains available from top chrome.
  assert.match(viewer, /useTopLandscapeOverflow = landscapeChrome && actionCount > 0 && !showBandSlab/);
  assert.match(viewer, /atlas-viewer-landscape-top-overflow/);
  assert.match(viewer, /if \(showFallbackFavourite\) DropdownMenuItem/);
  assert.match(viewer, /showFallbackTrash\) DropdownMenuItem/);
  assert.match(viewer, /bandSlabWidth = if \(overflowOnly\)/);
  assert.match(viewer, /coerceIn\(0\.dp, 156\.dp\)/);
  assert.doesNotMatch(viewer, /val transportWidth = if \(landscapeChrome && current\.isVideo\) 156\.dp/);
  const scrubber = source("app/src/main/java/nl/atlas/gallery/ViewerVideoScrubber.kt");
  assert.match(scrubber, /BoxWithConstraints\(modifier\.height\(VIDEO_ROW_TARGET\)/);
  assert.match(scrubber, /showSaveFrame = onSaveFrame != null && maxWidth >= 96\.dp/);
  assert.match(scrubber, /showTimecode = maxWidth >= 156\.dp && !showSaveFrame/);
  assert.doesNotMatch(scrubber, /modifier\.fillMaxWidth\(\)\.height\(VIDEO_ROW_TARGET\)/);
  assert.match(viewer, /onTogglePlay = \{ videoScrubBridge\.togglePlay\(\) \}/);
  assert.match(viewer, /chromeVisible && separateVideoControls/);
  assert.match(viewer, /val separateVideoControls = scrubBridge == null/);
  assert.doesNotMatch(viewer, /82\\.dp else 164\\.dp/);
});

test("LAND-1: approved landscape contract is documented", () => {
  assert.match(source("docs/design/QUIET_FRAME.md"), /## Landscape/);
});
