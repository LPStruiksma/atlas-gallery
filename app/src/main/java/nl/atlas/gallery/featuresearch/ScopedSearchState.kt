package nl.atlas.gallery.featuresearch

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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

    /** The names the people chips were picked under: a chip keeps its name while People cannot be read. */
    private var personNames: Map<String, String> by mutableStateOf(emptyMap())

    /** Takes a suggestion: its chip is added and the words that found it are used up. */
    internal fun pick(source: SearchSuggestionSource) {
        source.personKey?.let { personNames = personNames + (it to source.title) }
        facets = facets.withSuggestion(source)
        query = ""
    }

    /** The people [named] now, and the chips' last known names for whoever is not in it at the moment. */
    internal fun chipNames(named: List<SearchPerson>): List<SearchPerson> {
        val known = named.mapTo(HashSet()) { it.key }
        return named + personNames.filterKeys { it !in known }.map { (key, name) -> SearchPerson(key, name) }
    }

    /**
     * Keeps the people chips to who is still named. Somebody merged into another
     * person or forgotten has no photos and no name any more, so their chip
     * goes; a roster that cannot be read now changes nothing.
     */
    internal fun follow(people: ScopedNamedPeople) {
        if (people.roster != NamedRoster.COMPLETE || facets.nativePersonKeys.isEmpty()) return
        val now = people.named.filter { it.key in facets.nativePersonKeys }.associate { it.key to it.name }
        personNames = now
        if (now.size < facets.nativePersonKeys.size)
            facets = facets.copy(nativePersonKeys = now.keys).normalizedPeopleMode()
    }

    /** The search was last open in the bar above the slab, not in the header. */
    internal var inBar = false

    /** The words the Search key took last (FIND-1A #2098): a page that comes back finds their scenes again. */
    private var submitted: String? by mutableStateOf(null)

    /** How often the Search key was pressed on this page; 0 until its first scene search. */
    internal var submits: Int by mutableIntStateOf(0)
        private set

    /** [submits] while the words are the ones the Search key took, 0 once others are being typed. */
    internal val asked: Int get() = if (query.isNotBlank() && query.trim() == submitted) submits else 0

    /** FIND-1 (#180): scenes stand best first; false once the page's own order was chosen for them. */
    internal var bestFirst: Boolean by mutableStateOf(true)

    /** The Search key: the described scenes are looked for as well. */
    internal fun submit() {
        submitted = query.trim()
        submits++
    }

    fun clear() {
        query = ""
        submitted = null
        submits = 0
        bestFirst = true
        facets = LocalSearchFacets()
        personNames = emptyMap()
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
