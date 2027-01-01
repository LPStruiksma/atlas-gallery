import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const read = (rel) =>
  readFileSync(new URL("../../" + rel, import.meta.url), "utf8");

const timeline = read("app/src/main/java/nl/atlas/gallery/featuregrid/AtlasTimelineGallery.kt");
const featureGrid = read("app/src/main/java/nl/atlas/gallery/featuregrid/AtlasFeatureGrid.kt");
const ratioGrid = read("app/src/main/java/nl/atlas/gallery/featuregrid/AtlasRatioGallery.kt");
const mainActivity = read("app/src/main/java/nl/atlas/gallery/MainActivity.kt");

function sliceBetween(source, startMarker, endMarker) {
  const start = source.indexOf(startMarker);
  assert.notEqual(start, -1, `Missing marker: ${startMarker}`);
  const end = source.indexOf(endMarker, start + startMarker.length);
  assert.notEqual(end, -1, `Missing end marker: ${endMarker}`);
  return source.slice(start, end);
}

test("grid tiles capture coordinates via onPlaced and compute boundsInWindow only in click handler (#1216)", () => {
  for (const [name, source] of [
    ["AtlasTimelineGallery.kt", timeline],
    ["AtlasFeatureGrid.kt", featureGrid],
  ]) {
    assert.doesNotMatch(source, /\bonGloballyPositioned\b/, `${name} still calls onGloballyPositioned`);
    assert.match(source, /\.onPlaced\s*\{/, `${name} must retain LayoutCoordinates via onPlaced`);
    assert.match(source, /isAttached[\s\S]*?boundsInWindow\(\)/, `${name} must guard isAttached before boundsInWindow()`);
  }
});

test("timeline LazyVerticalGrid separates header and media reuse pools via contentType (#1216)", () => {
  const itemsBlock = sliceBetween(
    timeline,
    "items(timeline.slotCount,",
    ") { index ->"
  );
  assert.match(itemsBlock, /contentType\s*=\s*\{\s*if \(timeline\.isHeader\(it\)\) TIMELINE_HEADER_CONTENT_TYPE\s*else TIMELINE_MEDIA_CONTENT_TYPE/, "timeline items must pass contentType distinguishing headers from media tiles");
});

test("grid tiles build Open/Select accessibility labels lazily inside semantics, not eagerly in clickable (#1216)", () => {
  const timelineMedia = sliceBetween(timeline, "is TimelineSlot.Media -> nl.atlas.gallery.featureperf.GridFramePath.measureComposition(", "// Current authorized timeline's remembered-item scope.");
  const featureMedia = sliceBetween(featureGrid, "itemsIndexed(items, key = { index, _ -> gridLazySaveablePositionKey(index) })", "// End source/grant/layout keyed Compose subtree.");
  const ratioMedia = sliceBetween(ratioGrid, "for (inRow in 0 until row.mediaCount) ", "// Scoped to this authorized ratio layout.");

  for (const [name, block] of [
    ["AtlasTimelineGallery media tile", timelineMedia],
    ["AtlasFeatureGrid media tile", featureMedia],
    ["AtlasRatioGallery media tile", ratioMedia],
  ]) {
    assert.doesNotMatch(block, /onClickLabel\s*=/, `${name} still builds eager onClickLabel in composition`);
    assert.match(block, /\.semantics\s*\{[\s\S]*?onClick\(\s*label\s*=/, `${name} must set click label inside semantics block`);
  }
});

test("grid tiles read media.uri at most once per tile composition (#1216)", () => {
  const timelineMedia = sliceBetween(timeline, "is TimelineSlot.Media -> nl.atlas.gallery.featureperf.GridFramePath.measureComposition(", "// Current authorized timeline's remembered-item scope.");
  const featureMedia = sliceBetween(featureGrid, "itemsIndexed(items, key = { index, _ -> gridLazySaveablePositionKey(index) })", "// End source/grant/layout keyed Compose subtree.");
  const ratioMedia = sliceBetween(ratioGrid, "for (inRow in 0 until row.mediaCount) ", "// Scoped to this authorized ratio layout.");

  for (const [name, block] of [
    ["AtlasTimelineGallery media tile", timelineMedia],
    ["AtlasFeatureGrid media tile", featureMedia],
    ["AtlasRatioGallery media tile", ratioMedia],
  ]) {
    const uriReads = (block.match(/\bmedia\.uri\b/g) || []).length;
    assert.equal(uriReads, 1, `${name} should read media.uri once per tile composition, found ${uriReads}`);
  }
});

test("GridTilePreview does not unconditionally subscribe every tile to ThumbnailPipeline.fastScroll (#1216)", () => {
  const gridTileFn = sliceBetween(mainActivity, "private fun GridTilePreview(", "internal fun mediaPreviewRequest(");
  assert.doesNotMatch(
    gridTileFn,
    /val\s+fastScroll\s*=\s*ThumbnailPipeline\.fastScroll\.value/,
    "GridTilePreview must not read ThumbnailPipeline.fastScroll.value unconditionally in composition"
  );
  assert.match(
    gridTileFn,
    /withoutReadObservation\s*\{\s*ThumbnailPipeline\.fastScroll\.value\s*\}/,
    "GridTilePreview must check initial fastScroll state without subscribing already-sharp tiles"
  );
  assert.match(
    gridTileFn,
    /FastScrollSharpWaiter\s*[({]/,
    "GridTilePreview must isolate fastScroll observation to waiting tiles only"
  );
});

test("cold grid requests and timeline fallback share one URI-derived presentation prefix (#1216)", () => {
  const metadata = read("app/src/main/java/nl/atlas/gallery/featuremedia/MediaMetadata.kt");
  const fallback = read("app/src/main/java/nl/atlas/gallery/featuregrid/GridTileFallback.kt");
  const preview = sliceBetween(mainActivity, "fun MediaPreview(", "internal class GridTileRecompositionProbe(");
  const tile = sliceBetween(mainActivity, "private fun GridTilePreview(", "internal fun mediaPreviewRequest(");
  const request = sliceBetween(mainActivity, "internal fun mediaPreviewRequest(", "private fun ActivityScreen(");
  assert.match(preview, /presentationCacheKeyPrefixOrNull\(publicationEpoch, imageRevision, resolvedUri\)/);
  assert.match(preview, /cacheKeyPrefix = cacheKeyPrefix/);
  assert.match(request, /data\(mediaUri\)/);
  assert.match(request, /cacheKeyPrefix\?\.let \{ it \+ pixels \}/);
  assert.match(tile, /cachedSharpTileBitmap\(context, cacheKeyPrefix,/);
  assert.match(tile, /gridTileMicroMemoryKey\(cacheKeyPrefix\)/);
  assert.doesNotMatch(tile, /presentationCacheKeyPrefixOrNull\(|microThumbnailMemoryKey\(media/);
  assert.match(metadata, /listOf\(mediaUri, volumeName,/);
  const prefixFallback = fallback.slice(fallback.indexOf("internal fun cachedGridTileBitmap(", fallback.indexOf("internal fun cachedGridTileBitmap(") + 1));
  assert.match(prefixFallback, /cacheKeyPrefix: String\?/);
  assert.doesNotMatch(prefixFallback, /media\.uri|presentationCacheKeyPrefixOrNull|microThumbnailMemoryKey\(media/);
});
