package nl.atlas.gallery.featuresearch

import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

/*
 * FAV-1 (#1189): "Favourites" is a filter of its own that combines (AND) with every other one,
 * also with a shortcut such as Screenshots. A search kept from before, or a living album's rule,
 * can still say it as the quick facet; both read as the same chip and are turned off together.
 */

internal val LocalSearchFacets.favouritesOn: Boolean
    get() = favouritesOnly || quickFacet == SearchQuickFacet.FAVOURITES

internal fun LocalSearchFacets.withFavourites(on: Boolean): LocalSearchFacets = copy(
    favouritesOnly = on,
    quickFacet = quickFacet.takeUnless { it == SearchQuickFacet.FAVOURITES }
)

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
