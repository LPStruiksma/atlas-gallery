import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const base = 'app/src/main/java/nl/atlas/gallery/';
const read = (path) => readFileSync(base + path, 'utf8');
const albums = read('featurealbums/AlbumCatalog.kt');
const collection = read('featurealbums/FavouritesCollection.kt');
const search = read('featuresearch/LocalFacetedSearch.kt');
const main = read('MainActivity.kt');

// A typed route no MediaStore path can equal, so a folder called "Favourites" stays its own album.
assert.match(albums, /object FavouritesRoute \{\n    const val PATH = "\\u0000favourites"\n    const val VOLUME = "\\u0000favourites"/);
// The row is one projection of the publication shown now, off the main thread.
assert.match(albums, /fun buildFavouritesProjection/);
assert.match(albums, /it\.source === source && it\.accessEpoch == accessEpoch/);
assert.match(collection, /withContext\(Dispatchers\.Default\)/);
assert.match(collection, /LaunchedEffect\(key, accessEpoch, retryEpoch, enabled\)/);
// Row and page both read what Pictures shows, so hidden albums follow one rule.
assert.match(main, /rememberFavouritesCollection\(curationSource, publishedGallery\.epoch,/);
assert.match(main, /val source = if \(favourites\) picturesShown\.orEmpty\(\) else library/);
assert.match(main, /if \(route\.volumeName == FavouritesRoute\.VOLUME\) return record\.isKnownFavourite\(\)/);
// The row opens the page only while the grant and hidden albums it was drawn for still hold.
assert.match(main, /favouritesLandingMember\(favourites\.projection, ::dateLabel\) \{\s+if \(actionCurrent\(\)\) \{/);
// One Favourites entry: only the landing draws it, never the Albums grid too.
assert.equal(main.split('favouritesLandingMember(').length - 1, 1);
// Search: a filter of its own that combines with the others and makes a search active by itself.
assert.match(search, /val favouritesOnly: Boolean = false/);
assert.match(search, /filters\.favouritesOnly && !item\.isKnownFavourite\(\)/);
assert.match(main, /searchFacets\.quickFacet != null \|\| searchFacets\.favouritesOnly/);
console.log('FAV-1 favourites contract passed');
