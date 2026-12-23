package nl.atlas.gallery.featurepeopleui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember

/**
 * PEOPLE-NAV (#1646): the words typed in the search of People and of Hidden. The
 * app keeps one in its ViewModel, so a page opened over the list and a rotation
 * find them again. Memory only: a searched name never enters saved state, a file
 * or a log, like every other search text of the app (#1192).
 */
@Stable
class PeopleListWords {
    val home: MutableState<String> = mutableStateOf("")
    val hidden: MutableState<String> = mutableStateOf("")
}

/**
 * PEOPLE-NAV (#1646): the scroll place and search words of the People lists. A person page
 * replaces the list it was opened from, so the host holds these above that switch and Back
 * finds the same rows. A list anchors on the person at its top: after a rename or merge it
 * follows that person, or shows the next one when that person is gone.
 */
@Stable
class PeopleListPlaces internal constructor(
    internal val words: PeopleListWords,
    internal val home: LazyGridState,
    internal val hidden: LazyListState,
    private val mixedUp: LazyListState,
    private val hiddenMixedUp: LazyListState
) {
    /** Mixed-up groups of People, or of Hidden. */
    internal fun mixedUp(hiddenOnly: Boolean): LazyListState = if (hiddenOnly) hiddenMixedUp else mixedUp
}

/** Without [words] (a screen on its own) they live as long as the caller. */
@Composable
fun rememberPeopleListPlaces(words: PeopleListWords? = null): PeopleListPlaces {
    val kept = words ?: remember { PeopleListWords() }
    val home = rememberLazyGridState()
    val hidden = rememberLazyListState()
    val mixedUp = rememberLazyListState()
    val hiddenMixedUp = rememberLazyListState()
    return remember(kept, home, hidden, mixedUp, hiddenMixedUp) {
        PeopleListPlaces(kept, home, hidden, mixedUp, hiddenMixedUp)
    }
}
