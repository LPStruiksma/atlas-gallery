package nl.atlas.gallery.featuresearch

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import java.util.UUID
import nl.atlas.gallery.GridSortState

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

    /**
     * PEOPLE-FILTER-1 (#2528): the faces and the kind chosen on the page itself. They stand beside the
     * search: they show on the page, never open the field, and stay when the search is closed.
     */
    var filter: PageFilter by mutableStateOf(PageFilter())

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
     * goes; a roster that cannot be read now changes nothing. With People off nobody can be chosen, but who is
     * left out (#578) stays left out: without their chip their photos would be back unasked.
     */
    internal fun follow(people: ScopedNamedPeople) {
        val chosen = facets.nativePersonKeys + facets.excludedNativePersonKeys
        val off = people.roster == NamedRoster.OFF
        if (people.roster != NamedRoster.COMPLETE && !off || chosen.isEmpty()) return
        val now = people.named.filter { it.key in chosen }.associate { it.key to it.name } +
            if (off) facets.excludedNativePersonKeys.associateWith { personNames[it] ?: "Person" } else emptyMap()
        personNames = now
        if (now.size < chosen.size) facets = facets.copy(nativePersonKeys = facets.nativePersonKeys intersect now.keys,
            excludedNativePersonKeys = facets.excludedNativePersonKeys intersect now.keys).normalizedPeopleMode()
    }

    /** The search was last open in the bar above the slab, not in the header. */
    internal var inBar = false

    /**
     * #181: the bar was open here when a search by face or with a picture went on
     * inside this page. Back shows it again, also without words.
     */
    internal var heldOpen = false

    /**
     * FIND-1A (#2098): what the Search key last asked for here. While those words are still typed,
     * a page that comes back asks for the same scenes again (#2266), in the order they stood in (#177).
     */
    internal var submitted: SubmittedSearch? by mutableStateOf(null)
        private set

    /** How often the Search key was pressed on this page; 0 until its first scene search. */
    internal var submits: Int by mutableIntStateOf(0)
        private set

    /** [submits] while the words are the ones the Search key took, 0 once others are being typed. */
    internal val asked: Int get() = if (query.isNotBlank() && query.trim() == submitted?.words) submits else 0

    /** The Search key: the described scenes are looked for as well. The same words again are the same search. */
    internal fun submit(people: SearchPeople = SearchPeople.None) {
        // #2519: "my family at the beach" is the family's chip and the beach.
        // A page has no chip for videos alone, so words that ask for them stay as they are.
        people.read(query, facets.nativePersonKeys + facets.groupIds)?.takeIf { !it.videos }?.let { read ->
            read.people.forEach { key -> people.named.firstOrNull { it.key == key }?.let { personNames = personNames + (key to it.name) } }
            facets = facets.withPeople(read).copy(text = "")
            query = read.text
        }
        val words = query.trim()
        if (submitted?.words != words) submitted = SubmittedSearch(words)
        submits++
    }

    /** "Not now" to the language file of the scene search, for as long as this search. */
    internal val sceneFileDeclined: MutableState<Boolean> = mutableStateOf(false)

    /** Other words are typed: the earlier ones, typed once more, are only words until the Search key takes them. */
    internal fun forgetOtherWords() {
        if (submitted != null && submitted?.words != query.trim()) submitted = null
    }

    fun clear() {
        query = ""
        submitted = null
        submits = 0
        sceneFileDeclined.value = false
        facets = LocalSearchFacets()
        personNames = emptyMap()
    }
}

/** One committed search. Its [id] names it where its words may not go: the sort file. */
internal class SubmittedSearch(val words: String) {
    val id: String = UUID.randomUUID().toString()

    /** The order chosen for its results (#177). It lives as long as the search, also behind another page's. */
    var order: GridSortState? = null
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
