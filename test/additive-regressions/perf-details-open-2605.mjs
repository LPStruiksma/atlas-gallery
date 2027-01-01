import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const source = name => readFileSync(new URL(
  `../../app/src/main/java/nl/atlas/gallery/${name}.kt`, import.meta.url), 'utf8');

test('the Details fade modulates draw commands without a sheet-sized offscreen buffer', () => {
  assert.ok(/graphicsLayer\s*\{[^}]*CompositingStrategy\.ModulateAlpha[^}]*alpha = contentAlpha\(\)/.test(
    source('ViewerDetailsSheet')));
});

test('only landscape with room for labels measures the named slab', () => {
  assert.ok(/if \(landscapeChrome && !largeChromeText\)\s*viewerSlabNamedWidth\(fullBar\)/.test(
    source('GalleryViewer')));
});
