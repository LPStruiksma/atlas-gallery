import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const root = new URL('../../', import.meta.url);
const read = path => readFileSync(new URL(path, root), 'utf8');
const screen = read('app/src/main/java/nl/atlas/gallery/PersonPageScreen.kt');
const route = read('app/src/main/java/nl/atlas/gallery/PersonPageRoute.kt');
const sort = read('app/src/main/java/nl/atlas/gallery/PersonPageSort.kt');
// SORT-1P (#1796): the person page uses the shared Pictures sort control and
// its grid follows the chosen sort instead of a hard-coded Newest.
assert.doesNotMatch(screen, /sort = TimelineSort\.NEWEST/);
assert.match(screen, /PhotosOrderLine\(sort = sort, onSort = \{[\s\S]{0,600}?onSort\(it\)\s*\}, onShuffle = onShuffle, options = personSortOptions\)/);
// FIND-1A (#2098): only a list with scene matches, which are best first, has no date order.
// PERSON-KEEP (#2729): the photos on screen keep their own order until the newer ones are laid out.
assert.match(screen, /keeper\.show\(newest, [^)]*order = if \(ranked\) null else sort\)/);
// PERSON-HEADER (#2749): the same grid is there before the first photos are, then in the sort that is chosen.
assert.match(screen, /val photos = drawn\?\.items\.orEmpty\(\)/);
assert.match(screen, /val order = if \(drawn != null\) drawn\.order else sort\.takeUnless \{ ranked \}/);
assert.match(screen, /items = photos,[\s\S]{0,240}?sort = order\?\.timelineSort\(\) \?: TimelineSort\.RANDOM,\s*mediaSort = order,/);
assert.match(screen, /val ranked = scene\?\.ranked == true/);
// The choice is kept per person, in the same file as Pictures' sort.
assert.match(sort, /internal const val MEDIA_SORT_PREFS = "atlas_media_sort"/);
assert.match(sort, /"person:" \+ target\.person\.value/);
assert.match(route, /sortPrefs\.writeMediaSort\(sortPrefix, chosen\)/);
assert.match(route, /readMediaSort\(sortPrefix\)/);
// The viewer pages through the photos in the order shown, also while newer ones are put in it (#2729).
assert.match(route, /\(orderedMedia \?: onScreen\?\.photos\?\.takeIf \{ sorted\.any \{ it\.uri == record\.uri \} \}\)\s*\?\.takeIf \{ shown -> shown\.any \{ it\.uri == record\.uri \} \}/);
console.log('sort-1p-person-page-1796 source contract OK');
