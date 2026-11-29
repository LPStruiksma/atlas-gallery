import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const source = name => readFileSync(new URL('../../app/src/main/java/nl/atlas/gallery/' + name, import.meta.url), 'utf8');
const main = source('MainActivity.kt');
const personRoute = source('PersonPageRoute.kt');
const person = source('PersonPageScreen.kt');
const sheet = source('PhotosHeader.kt');
const scoped = source('ScopedMediaSort.kt');
// First SORT-1 slice: all existing album/folder and person detail hosts,
// including the older reviewed-person route, must own a scoped sort entry.
// Results and Stories/Trash are deliberately left to the next ordered slices.
assert.match(main, /val folderDetailSort = rememberScopedMediaSort\("folder"\)/);
assert.match(main, /val normalAlbumSort = rememberScopedMediaSort\("album"\)/);
assert.match(main, /albumVolume == INSIGHTS_ROUTE_VOLUME -> transientInsightsSort/);
assert.match(main, /rememberTransientInsightsSort\(album, albumVolume\)/);
assert.match(main, /folderOpensLargestFirst = folderDetailSort\.sort == insightsInitialSort/);
const insightsOpen = main.slice(main.indexOf("fun openInsightsRow("), main.indexOf("// This later, general BackHandler"));
assert.doesNotMatch(insightsOpen, /insightsSortBefore|\bsort\s*=|updatePicturesSort/);
assert.match(scoped, /if \(scope == "folder"\) insightsInitialSort else MediaSort.default/);
assert.match(scoped, /ScopedMediaSortState\("insights", null, insightsInitialSort\)/);
assert.match(source("featureinsights/LibraryInsightsScreen.kt"), /Open with saved sort/);
assert.match(main, /rememberAsyncRoutedAlbumSelection\(media, albumRoute\)/);
assert.match(main, /rememberScopedSortedMedia\(albumSelection\?\.selected, albumDetailSort\)/);
assert.match(main, /ScopedMediaSortAction\(albumDetailSort\)/);
assert.match(main, /ScopedMediaSortAction\(reviewedPersonSort\)/);
assert.match(main, /mediaSort = activeTimelineSort/);
assert.match(personRoute, /rememberScopedMediaSort\("person"\)/);
assert.match(personRoute, /rememberScopedSortedMedia\(unsortedVisibleMedia, detailSort\)/);
assert.match(personRoute, /sortAction = \{ ScopedMediaSortAction\(detailSort\) \}/);
assert.match(person, /sort = mediaSort\.toTimelineSort\(\)/);
assert.match(person, /mediaSort = mediaSort/);
assert.match(scoped, /currentSortedCatalogOrNull\(snapshot, source, state\.sort, state\.seed\)/);
assert.match(sheet, /verticalScroll\(rememberScrollState\(\)\)/);
// Visit-local Insights order must survive recreation of the same visit (saved state, no preferences).
assert.match(scoped, /rememberSaveable\(album, volume, saver = transientInsightsSortSaver\)/);
assert.match(scoped, /listSaver<ScopedMediaSortState, Any>/);
assert.doesNotMatch(scoped.slice(scoped.indexOf('transientInsightsSortSaver'), scoped.indexOf('internal fun rememberScopedMediaSort')), /getSharedPreferences/);
// The native-person route gets the authorized source, not Pictures' sorted snapshot.
assert.match(main, /sorted = media,\n\s+gridState = nativePersonGridState/);
console.log('SORT-1 scoped detail host contract OK');
