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
assert.match(main, /rememberScopedMediaSort\(if \(albumReturnToAlbums\) "album" else "folder"\)/);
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
console.log('SORT-1 scoped detail host contract OK');
