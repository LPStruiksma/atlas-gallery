package nl.atlas.gallery.featuresearch

import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.CatalogSourceKey
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurealbums.isKnownFavourite

/*
 * FAV-1 (#1189): "Favourites" is a filter of its own that combines (AND) with every other one,
 * also with a shortcut such as Screenshots. A search kept from before, or a living album's rule,
 * can still say it as the quick facet; both read as the same chip and are turned off together.
 *
 * With the filter on, Search finds the same favourites as the Collections row and its page, so
 * hidden albums stay out. Every other search still covers hidden albums.
 */

internal val LocalSearchFacets.favouritesOn: Boolean
    get() = favouritesOnly || quickFacet == SearchQuickFacet.FAVOURITES

internal fun LocalSearchFacets.withFavourites(on: Boolean): LocalSearchFacets = copy(
    favouritesOnly = on,
    quickFacet = quickFacet.takeUnless { it == SearchQuickFacet.FAVOURITES }
)

/**
 * What this search reads: [picturesShown] (null while its hidden albums are applied, and the search
 * waits) with the Favourites filter, else the whole [library]. Both are in the chosen order.
 */
internal fun LocalSearchFacets.searchedLibrary(
    library: List<MediaRecord>, picturesShown: List<MediaRecord>?
): List<MediaRecord>? = if (favouritesOn) picturesShown else library

/** Whether [picturesShown] holds a favourite; false until that is known. Read off the main thread. */
@Composable
internal fun rememberFavouriteShown(picturesShown: List<MediaRecord>?): Boolean {
    var foundIn by remember { mutableStateOf<CatalogSourceKey?>(null) }
    val key = picturesShown?.let { CatalogSourceKey(it) }
    LaunchedEffect(key) {
        foundIn = null
        if (picturesShown == null) return@LaunchedEffect
        val job = currentCoroutineContext()
        val found = withContext(Dispatchers.Default) {
            var index = 0
            picturesShown.any { if ((index++ and 511) == 0) job.ensureActive(); it.isKnownFavourite() }
        }
        if (found) foundIn = key
    }
    return key != null && foundIn == key
}

/** The Favourites chip and shortcut go when the only favourites are in hidden albums. */
internal fun SearchStartSummary.withFavouriteShown(shown: Boolean): SearchStartSummary =
    if (shown || SearchStartChoice.FAVOURITES !in available) this
    else copy(available = available - SearchStartChoice.FAVOURITES)

/** Show the chip when there is a favourite to find, or while it is on so it can be turned off. */
internal fun LocalSearchFacets.offersFavourites(quickMedia: Set<SearchStartChoice>): Boolean =
    favouritesOn || SearchStartChoice.FAVOURITES in quickMedia

/** First in the row of All, Photos and Videos, in the same chip style. */
@Composable
internal fun FavouritesFilterChip(filters: LocalSearchFacets, onFiltersChange: (LocalSearchFacets) -> Unit) {
    FilterChip(
        selected = filters.favouritesOn,
        onClick = { onFiltersChange(filters.withFavourites(!filters.favouritesOn)) },
        label = { Text("Favourites") },
        shape = SearchChipShape,
        modifier = Modifier.testTag("atlas-search-favourites")
    )
}
