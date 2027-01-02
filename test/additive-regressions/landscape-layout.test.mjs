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
  // #2722: the window decides, never the box the keyboard or a tray leaves; one rule for every square stop.
  const ratio = source("app/src/main/java/nl/atlas/gallery/featuregrid/AtlasRatioGallery.kt");
  assert.match(helper, /val wide = wideWindow\(\)/);
  assert.match(helper, /if \(wide\) landscapeGridColumns\(/);
  for (const text of [timeline, ratio]) assert.match(text, /squareStopColumns\(widthPx, heightPx, \w+\)/);
});

test("LAND-1: landscape viewer has one measured bottom control band, no elevated video row", () => {
  const viewer = source("app/src/main/java/nl/atlas/gallery/GalleryViewer.kt");
  assert.match(viewer, /atlas-viewer-bottom-chrome/);
  assert.match(viewer, /landscapeChrome/);
  assert.match(viewer, /STRIP_ITEM_WIDTH \* 3/);
  assert.match(viewer, /atlas-filmstrip-ring/);
  const actions = source("app/src/main/java/nl/atlas/gallery/ViewerActions.kt");
  assert.match(actions, /atlas-viewer-action-slab/);
  // #142: the measured band decides names, then icons, then how many; More always stays,
  // so nothing needs a second menu or a fallback in the top row.
  assert.match(viewer, /val bandWidth = \(maxWidth - 16\.dp\)/);
  assert.match(viewer, /bandWidth >= namedWidth \+ 8\.dp \+ besideMin/);
  assert.match(viewer, /viewerSlabIconWidth\(it\) <= iconRoom/);
  assert.match(viewer, /actionBar\(inSheet = false, visibleLimit = slabCount - 1\)/);
  assert.match(viewer, /if \(current\.isVideo\) VIEWER_TARGET \+ 8\.dp else 0\.dp/);
  assert.doesNotMatch(viewer, /atlas-viewer-landscape-(top-)?overflow|atlas-viewer-landscape-menu/);
  // Landscape video: play, seek and times share that band, on the same scrub bridge; the strip
  // stands above them only where it leaves the middle fifth of the picture free.
  assert.match(viewer, /if \(landscapeChrome && current\.isVideo\) ViewerTransportColumn\(stripWidth, clearOfCentre,\s+strip = filmstrip\.takeIf \{ stripFits \}/);
  assert.match(viewer, /ViewerVideoTransport\(videoScrubBridge,/);
  assert.match(viewer, /VIEWER_CENTRE_BOTTOM = \.6f/);
  const transport = source("app/src/main/java/nl/atlas/gallery/ViewerVideoTransport.kt");
  assert.match(transport, /bridge\.togglePlay\(\)/);
  assert.match(transport, /VIEWER_SEEK_BESIDE_MIN = 180\.dp/);
  assert.match(transport, /stripHeight \+ STRIP_GAP \+ controls\.height\.toDp\(\)\) <= room/);
  // The accepted seek treatment (#2148): opaque 8 dp black backing, black-rimmed thumb.
  assert.match(transport, /8\.dp\.toPx\(\), Color\.Black\)/);
  assert.match(transport, /drawCircle\(Color\.Black, 8\.dp\.toPx\(\)/);
  const scrubber = source("app/src/main/java/nl/atlas/gallery/ViewerVideoScrubber.kt");
  assert.match(scrubber, /BoxWithConstraints\(modifier\.height\(VIDEO_ROW_TARGET\)/);
  assert.doesNotMatch(scrubber, /modifier\.fillMaxWidth\(\)\.height\(VIDEO_ROW_TARGET\)/);
  assert.match(viewer, /if \(separateVideoControls\) AnimatedVisibility\(chromeVisible && playbackFailure == null && !retrying,/);
  assert.match(viewer, /val separateVideoControls = scrubBridge == null/);
  assert.doesNotMatch(viewer, /82\\.dp else 164\\.dp/);
});

test("LAND-1: approved landscape contract is documented", () => {
  assert.match(source("docs/design/QUIET_FRAME.md"), /## Landscape/);
});
