package nl.atlas.gallery.featuresearch

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * What the user typed and picked to narrow one search's results. It lives with those results, beside
 * their scroll place: Back from a photo shows the list the photo was opened from, at that place, and
 * not another list at the same height (#177).
 */
@Stable
class ResultsFilter {
    var query by mutableStateOf("")
    var facets by mutableStateOf(LocalSearchFacets())
}
