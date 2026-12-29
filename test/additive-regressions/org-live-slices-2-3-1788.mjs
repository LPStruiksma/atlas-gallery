// #1788 ORG-LIVE slices 2-3 contract: living rules use the ONE search engine for
// folder, category and media-kind chips (no copy of its matching), stay rule v1,
// and a search with chips offers "Save as living album" through the same rule sheet.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const root = new URL('../../', import.meta.url);
const read = (p) => readFileSync(new URL(p, root), 'utf8');
const rule = read('app/src/main/java/nl/atlas/gallery/featurecollections/LivingRule.kt');
const albums = read('app/src/main/java/nl/atlas/gallery/featurecollections/LivingAlbums.kt');
const controls = read('app/src/main/java/nl/atlas/gallery/featuresearch/LocalSearchControls.kt');
const scoped = read('app/src/main/java/nl/atlas/gallery/featuresearch/ScopedFacetSearch.kt');
const main = read('app/src/main/java/nl/atlas/gallery/MainActivity.kt');
const jvm = read('app/src/test/java/nl/atlas/gallery/featurecollections/LivingAlbumsTest.kt');
const journey = read('app/src/androidTest/java/nl/atlas/gallery/featurecollections/LivingAlbumsJourneyTest.kt');
// Rule chips land in the very fields a Search chip uses.
for (const field of [/albumLocations = folders/, /albumPaths = folders/, /quickFacet = category/, /kind = mediaKind/])
  assert.match(rule, field);
assert.match(rule, /const val VERSION = 1/);
assert.match(rule, /fun livingRuleFromSearch\(/);
// Evaluation stays the search engine, with Search start's Largest-files floor.
assert.match(albums, /searchWithFacets\(/);
assert.match(albums, /planSearchStart\(catalogue/);
assert.doesNotMatch(albums, /isScreenshotLocation|favoriteKnown/, 'no second copy of category matching');
// Save as living album in Search and in the scoped bar, into the one rule sheet host.
assert.match(controls, /onSaveAsLivingAlbum: \(\(\) -> Unit\)\? = null/);
assert.match(controls, /"Save as living album"/);
assert.match(scoped, /SaveAsLivingAlbumButton\(onSaveAsLivingAlbum\)/);
assert.match(main, /LIVING_FROM_SEARCH/);
assert.match(main, /onSaveAsLivingAlbum = livingSaveAction\(searchFacets\)/);
for (const name of ['aRuleAndASearchWithTheSameChipsReturnTheSameSet', 'slice2RulesStayWithinTheSearchTimeAt150k',
  'aSearchBecomesARuleOnlyWhenTheRuleCanMeanExactlyIt', 'slice2RuleRoundTripsAndOldRulesStillDecode'])
  assert.ok(jvm.includes(name), name);
assert.ok(journey.includes('categoryRuleAndSavedSearchFillThemselvesWithoutTouchingAFile'));
console.log('org-live-slices-2-3-1788 source contract OK');
