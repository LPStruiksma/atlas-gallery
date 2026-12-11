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
assert.match(screen, /PhotosSortAction\(sort = sort, onSort = onSort, onShuffle = onShuffle\)/);
assert.match(screen, /sort = sort\.timelineSort\(\),\s*mediaSort = sort,/);
// The choice is kept per person, in the same file as Pictures' sort.
assert.match(sort, /internal const val MEDIA_SORT_PREFS = "atlas_media_sort"/);
assert.match(sort, /"person:" \+ target\.person\.value/);
assert.match(route, /sortPrefs\.writeMediaSort\(sortPrefix, chosen\)/);
assert.match(route, /readMediaSort\(sortPrefix\)/);
// The viewer pages through the photos in the order shown.
assert.match(route, /orderedMedia\?\.takeIf \{ shown -> shown\.any \{ it\.uri == record\.uri \} \}/);
console.log('sort-1p-person-page-1796 source contract OK');
