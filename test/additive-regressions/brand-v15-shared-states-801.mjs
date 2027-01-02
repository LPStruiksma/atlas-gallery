import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

// BRAND-V15 (#801, Quiet Frame v3 "Loading" and "Empty state"): the shared
// loading line puts the held sphere beside a truthful plain count, keeps the
// 300 ms fast-load silence and never invents progress.
const design = readFileSync(
  'app/src/main/java/nl/atlas/gallery/featuredesign/AtlasGalleryDesign.kt', 'utf8');
const loading = design.slice(design.indexOf('fun AtlasGalleryLoading('));
const count = design.slice(design.indexOf('fun atlasLoadingCount('),
  design.indexOf('fun atlasLoadingLine('));

test('loading: sphere beside the line, determinate only with a real count', () => {
  assert.match(loading, /done: Int\? = null,\s*total: Int\? = null/);
  assert.match(loading, /Row\(verticalAlignment = Alignment\.CenterVertically\)/);
  assert.match(loading, /AtlasLoadingArc\(progress = fraction\)/);
  assert.match(loading, /val fraction = if \(count != null\)/);
  assert.match(loading, /stateDescription = line/);
  assert.match(loading, /delay\(AtlasQuietState\.LoadingQuietMillis\)/);
  assert.doesNotMatch(loading, /CircularProgressIndicator|LinearProgressIndicator|%/);
});

test('count: null for unknown or impossible totals, grouped in the locale', () => {
  assert.match(count, /total == null \|\| total <= 0 \|\| done < 0 \|\| done > total\) return null/);
  assert.match(count, /NumberFormat\.getIntegerInstance\(locale\)/);
  assert.match(count, /of \$\{format\.format\(total\)\}/);
});
