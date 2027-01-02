package nl.atlas.gallery.featurepeopleui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember

/**
 * PEOPLE-NAV (#1646): the scroll places of the People lists and of the person page. That page
 * replaces the list it was opened from, so the host holds these above that switch and Back finds
 * the same rows. A list anchors on the person at its top: after a rename or merge it follows that
 * person, or shows the next one when that person is gone. The search of a list is the page's own
 * (RotationRoutes.searchAt).
 */
@Stable
class PeopleListPlaces internal constructor(
    internal val home: LazyGridState,
    internal val hidden: LazyListState,
    /** The photos of the open person or group. */
    internal val person: LazyGridState,
    private val mixedUp: LazyListState,
    private val hiddenMixedUp: LazyListState,
    /** #2519: the association People shows alone. */
    internal val group: PeopleGroupChoice
) {
    /** Mixed-up groups of People, or of Hidden. */
    internal fun mixedUp(hiddenOnly: Boolean): LazyListState = if (hiddenOnly) hiddenMixedUp else mixedUp
}

@Composable
fun rememberPeopleListPlaces(): PeopleListPlaces {
    val home = rememberLazyGridState()
    val hidden = rememberLazyListState()
    val person = rememberLazyGridState()
    val mixedUp = rememberLazyListState()
    val hiddenMixedUp = rememberLazyListState()
    val group = rememberPeopleGroupChoice()
    return remember(home, hidden, person, mixedUp, hiddenMixedUp, group) {
        PeopleListPlaces(home, hidden, person, mixedUp, hiddenMixedUp, group)
    }
}
