package nl.atlas.gallery.featuresearch

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

/**
 * FIND-COMBO-3 (#1920): one page's own search: its words, scope and chips.
 *
 * The host keeps one per page on the back stack (RotationRoutes.searchAt), so
 * Back and a rotation bring the page back with the search it had. Memory only:
 * search words and people never enter saved state, a file or a log.
 *
 * A kept search is always visible: [AtlasSearch] opens its header field for an
 * active one, or the bar under the thumb comes back when it was open there
 * ([inBar]). A page is never narrowed by a search nobody can see.
 */
@Stable
open class ScopedSearchState(query: String = "", scope: AtlasSearchScope = AtlasSearchScope.THIS_SCREEN) {
    val queryState: MutableState<String> = mutableStateOf(query)
    val scopeState: MutableState<AtlasSearchScope> = mutableStateOf(scope)
    val facetsState: MutableState<LocalSearchFacets> = mutableStateOf(LocalSearchFacets())
    var query: String by queryState
    var scope: AtlasSearchScope by scopeState
    var facets: LocalSearchFacets by facetsState

    /** True while words or chips narrow the page. */
    val active: Boolean get() = query.isNotBlank() || facets.hasScopedChips()

    /** This search in a "no results" sentence: its words, or else its chips. */
    internal val described: String get() = describedSearch(query)

    /** The search was last open in the bar above the slab, not in the header. */
    internal var inBar = false

    fun clear() {
        query = ""
        facets = LocalSearchFacets()
    }
}

/** How a "no results" sentence names a search: its words, or else its chips. */
internal fun describedSearch(words: String): String = if (words.isNotBlank()) "“${words.trim()}”" else "these filters"

/**
 * Signature idea 5: the fixed chip the search field starts with. It names the
 * page the search stays in; unlike a filter chip it cannot be removed.
 */
class AtlasSearchScopeChip(
    val label: String,
    /** A small picture of the page (an album's first photo); null shows the name only. */
    val picture: (@Composable (Modifier) -> Unit)? = null
)
