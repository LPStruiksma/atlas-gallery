import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const base = 'app/src/main/java/nl/atlas/gallery/';
const read = (path) => readFileSync(base + path, 'utf8');
const albums = read('featurealbums/AlbumCatalog.kt');
const collection = read('featurealbums/FavouritesCollection.kt');
const types = read('featurealbums/MediaTypeCollections.kt');
const search = read('featuresearch/LocalFacetedSearch.kt');
const main = read('MainActivity.kt');
const overview = read('OverviewSearchHost.kt');
const searchTab = read('SearchTab.kt');

// A typed route no MediaStore path can equal, so a folder called "Favourites" stays its own album.
assert.match(albums, /object FavouritesRoute \{\n    const val PATH = "\\u0000favourites"\n    const val VOLUME = "\\u0000favourites"/);
// The row is one projection of the publication shown now, off the main thread.
assert.match(albums, /fun buildFavouritesProjection/);
assert.match(albums, /it\.source === source && it\.accessEpoch == accessEpoch/);
assert.match(collection, /withContext\(Dispatchers\.Default\)/);
assert.match(collection, /LaunchedEffect\(key, accessEpoch, retryEpoch, enabled\)/);
// Row and page both read what Pictures shows, so hidden albums follow one rule.
// #576: the types share the row's host, page and rules; one object holds both (FilledCollections).
assert.match(main, /val filled = rememberFilledCollections\(curationSource\.takeIf \{ \(hiddenKeys \?: prefetchedHidden\) != null \},\s+publishedGallery\.epoch,/);
assert.match(types, /favourites = rememberFavouritesCollection\(source, accessEpoch, retryEpoch, enabled, scope\)/);
assert.match(main, /val filled = filledPageTitle\(openRoute\) != null\s+val source = if \(filled\) picturesShown\.orEmpty\(\) else library/);
assert.match(types, /if \(route == FavouritesRoute\.album\) "Favourites" else mediaTypeOf\(route\)\?\.label/);
assert.match(main, /if \(route\.volumeName == FavouritesRoute\.VOLUME\) return record\.isKnownFavourite\(\)/);
// The last row stays while the next library is counted only under the same grant and hidden sets,
// and goes with the access.
assert.match(main, /enabled = collectionProjectionActive, typesEnabled = collectionProjectionActive \|\|\s+mediaTypeOf\(albumRoute\) != null && collectionsGrant != null,\s+scope = favouritesScope\(grants, hiddenKeys, hiddenAlbums\),/);
assert.match(main, /settled = media\.isNotEmpty\(\) \|\| !busy, filled\.scope\)/);
assert.match(collection, /scope != null && counted\.scope == scope/);
assert.match(collection, /if \(!enabled\) completed = null/);
// The page stays mounted and keeps its place when photos leave it, except in Shuffle.
// A folder's timeline stays the same one through a search in it (#1920) and an import (#2303).
assert.match(main, /key\(if \(filledPage != null\) grants else albumRoute \?: "photos-timeline"\)/);
assert.match(main, /preserveScrollOnIncremental = if \(albumRoute != null\)\s+pageSorts\.album\(albumRoute\)\?\.shuffled\?\.not\(\) \?: \(sort\.key != MediaSortKey\.RANDOM\)\s+else publishedGallery\.incremental && albumRoute == null,/);
// In every layout, within one visit, one search and one order of its own (#177), as every page's search (#2266) and every other album (#576).
assert.match(main, /val keepPlaceFor = pageSearch\.placeIn\(grants, openOrder\?\.sourceSort \?: sort,\s+openOrder\?\.seed \?: pageSorts\.seed, visit = albumRoute != null\)/);
assert.match(overview, /if \(active \|\| visit\) listOf\(grants, sort, seed, search, search\.query, search\.facets, scenes\?\.sorting, album\?\.shown\)\s+else Triple\(grants, sort, seed\)/);
// The three layouts of Pictures' own page; an imported person's page hands its own key on (#2266).
assert.equal(main.split(`\n${' '.repeat(36)}keepPlaceFor = keepPlaceFor,`).length - 1, 3);
// An opened album starts at its top: a scroll of a grid that was never shown would wait forever before that.
assert.match(main, /LaunchedEffect\(albumRoute, sort, albumOrder\?\.seed, pageSorts\.pictures, pageSorts\.seed, albumWaits\) \{/);
assert.match(main, /if \(orderChanged \|\| pageChanged\) photosGridState\.requestScrollToItem\(0\)/);
assert.doesNotMatch(main, /photosGridState\.scrollToItem\(0\)/);
assert.match(main, /if \(albumOpened\) ratioListState\.requestScrollToItem\(0\)/);
assert.match(main, /reset\.forEach \{ it\.requestScrollToItem\(0\) \}/);
// The row opens the page only while the grant and hidden albums it was drawn for still hold.
assert.match(main, /fun openFilled\(page: AlbumRoute\) \{\s+if \(actionCurrent\(\)\) \{/);
assert.match(main, /favouritesLandingMember\(filled\.favourites\.projection, ::dateLabel\) \{\s+openFilled\(FavouritesRoute\.album\)/);
// One Favourites entry: only the landing draws it, never the Albums grid too.
assert.equal(main.split('favouritesLandingMember(').length - 1, 1);
// Search: a filter of its own that combines with the others and makes a search active by itself.
assert.match(search, /val favouritesOnly: Boolean = false/);
assert.match(search, /filters\.favouritesOnly && !item\.isKnownFavourite\(\)/);
assert.match(main, /searchFacets\.hasActiveFilterFacets\(\)/);
assert.match(search, /quickFacet != null \|\| favouritesOnly/);
// With the filter on, words and scenes search what Pictures shows, and wait for it; the chip and the
// shortcut are offered from that list too.
assert.match(main, /val searchSource = searchFacets\.searchedLibrary\(sorted, photosShown\)/);
assert.match(main, /rememberAsyncFacetedSearch\(searchSource\.orEmpty\(\), people, searchFacets,/);
assert.match(main, /active = searchActive && searchSource != null,/);
assert.match(main, /rememberSearchTabScenes\([^)]*\bsearchSource\b/);
assert.match(searchTab, /library\.orEmpty\(\), people, epoch,\s*nativePersonUris\.takeIf \{ library != null \}, waiting = library == null\)/);
assert.match(main, /rememberSearchStartSummary\(\s+media, curationSource,/);
console.log('FAV-1 favourites contract passed');
