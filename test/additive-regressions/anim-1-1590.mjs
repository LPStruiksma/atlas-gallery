// ANIM-1 #1590: regression contract before implementation.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const read = p => readFileSync(new URL('../../' + p, import.meta.url), 'utf8');
const helper = 'app/src/main/java/nl/atlas/gallery/featuremedia/AnimatedImages.kt';
const viewer = 'app/src/main/java/nl/atlas/gallery/GalleryViewer.kt';
const grid = 'app/src/main/java/nl/atlas/gallery/featuregrid/';
test('type detection is header-aware and includes GIF and animated WebP', () => {
  const source = read(helper);
  assert.match(source, /GIF89a|GIF87a/);
  assert.match(source, /ANIM/);
  assert.match(source, /ImageDecoder/);
  assert.match(source, /MAX_ANIMATED_BYTES/);
});
test('viewer stops playback off-centre, in background and under remove-animations', () => {
  const source = read(viewer);
  assert.match(source, /AnimatedViewerImage\(/);
  assert.match(source, /focused && fullResolution/);
  assert.match(read(helper), /Lifecycle\.State\.RESUMED/);
  assert.match(read(helper), /areAnimatorsEnabled/);
  assert.match(read(helper), /Pause animation/);
  assert.match(read(helper), /Play animation/);
});
test('animated media is accurately announced and tiny tiles omit the visible badge', () => {
  const helperSource = read(helper);
  const viewerSource = read(viewer);
  assert.match(helperSource, /contentDescription = "Animated image"/);
  assert.match(helperSource, /availableWidthDp < 44/);
  assert.match(helperSource, /hasMultipleGifFrames/);
  assert.match(viewerSource, /animated -> "Animated image"/);
});

test('grid and filmstrip show static GIF badges without an animated decoder', () => {
  const badge = read(helper);
  assert.match(badge, /AnimatedImageBadge/);
  for (const file of ['AtlasFeatureGrid.kt', 'AtlasTimelineGallery.kt', 'AtlasRatioGallery.kt']) {
    assert.match(read(grid + file), /AnimatedImageBadge\(/);
  }
  assert.match(read(viewer), /AnimatedImageBadge\(/);
});

test('feature grid badge width never reads the scroll layout per tile', () => {
  const source = read(grid + 'AtlasFeatureGrid.kt');
  assert.doesNotMatch(source, /visibleItemsInfo\.firstOrNull \{ it\.index == index \}/);
  assert.match(source, /availableWidthDp = with\(localDensity\) \{ cellPx\.toDp\(\)/);
});
