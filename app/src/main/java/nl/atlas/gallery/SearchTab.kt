package nl.atlas.gallery

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featureorganization.SelectionResultMessages
import nl.atlas.gallery.featureorganization.SelectionRotationState
import nl.atlas.gallery.featurepersistence.HiddenMedia
import nl.atlas.gallery.featuresearch.EphemeralSearchHistory
import nl.atlas.gallery.featuresearch.GrantScopedSearchSession
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.awaitLiveScope
import nl.atlas.gallery.featuresearch.currentResults
import nl.atlas.gallery.featuresearch.scene.SceneSearchEffects
import nl.atlas.gallery.featuresearch.scene.SceneSearchHost
import nl.atlas.gallery.featuresearch.scene.SceneSearchState

/*
 * KEEP-2 (#2266): the Search tab stays as it is while the library changes under it. Its words and
 * filters belong to the photo access they were typed on, not to one publication of the library, and
 * its results stay on screen, at the same place, until the changed library has been searched again.
 */

/** The Search tab's words, filters and recent searches as this frame shows them. */
internal class SearchTabSession(
    /** What Android lets ATLAS read ([GalleryMediaGrant]), or null: then nothing is shown or searched. */
    val access: String?,
    private val shown: GrantScopedSearchSession,
    private val session: MutableState<GrantScopedSearchSession>,
    /** The photo access and People list as they are when a late click or key arrives. */
    private val live: State<Pair<String?, String>>
) {
    val facets: LocalSearchFacets get() = shown.facets

    /** Names this search and with it the order chosen for it; words may not go into the sort file (#177). */
    val searchId: String get() = shown.searchId
    val recent: EphemeralSearchHistory get() = shown.recent

    /** Another number for each Search key while its words are still the typed ones, else 0. */
    val asked: Int get() = shown.asked

    fun change(incoming: LocalSearchFacets) = event { access, people ->
        changeFacets(incoming, shown.photoScopeEpoch, shown.peopleGeneration, access, people)
    }

    fun submit(term: String) = event { access, people ->
        submit(term, shown.photoScopeEpoch, shown.peopleGeneration, access, people)
    }

    fun clearRecents() = event { access, people ->
        clearRecents(shown.photoScopeEpoch, shown.peopleGeneration, access, people)
    }

    private inline fun event(change: GrantScopedSearchSession.(String?, String) -> GrantScopedSearchSession) {
        session.value = session.value.change(live.value.first, live.value.second)
    }
}

/**
 * The session for this frame's photo [access] and People list. Another or no access shows an empty
 * one in the very same frame, and says so ([RotationRoutes.searchEnded]). It lives in the ViewModel
 * ([RotationRoutes.searchSession], ROT-1 #1192), so a rotation keeps it and process death does not.
 */
@Composable
internal fun rememberSearchTabSession(
    rotation: RotationRoutes, access: String?, peopleGeneration: String
): SearchTabSession {
    val session = remember(rotation) { mutableStateOf(rotation.searchSession ?: GrantScopedSearchSession()) }
    val kept = session.value
    val now = remember(kept, access, peopleGeneration) {
        kept.enterScope(access, peopleGeneration, rotation.samePeople(kept.peopleGeneration, peopleGeneration))
    }
    SideEffect { if (rotation.searchSession !== now) rotation.searchSession = now }
    LaunchedEffect(now) {
        if (session.value !== kept || now === kept) return@LaunchedEffect
        if (kept.photoScopeEpoch != now.photoScopeEpoch && kept.facets != LocalSearchFacets()) rotation.searchEnded = true
        session.value = now
    }
    val live = rememberUpdatedState(access to peopleGeneration)
    return remember(now, access) { SearchTabSession(access, now, session, live) }
}

/** Says why a search is empty now: another photo access ends the searches of the Search tab and of the pages. */
@Composable
internal fun SearchEndedMessage(rotation: RotationRoutes, messages: SelectionResultMessages) {
    val ended = rotation.searchEnded
    LaunchedEffect(ended) {
        if (!ended) return@LaunchedEffect
        messages.show("Photo access changed, so your search was cleared.")
        rotation.searchEnded = false
    }
}

/** The scenes the Search key's words describe, and whether a tab that came back still waits for them. */
internal class SearchTabScenes(
    val results: SceneSearchState.Results?,
    private val awaited: Boolean,
    /** Where the grid stood when the tab came back: its first visible item. */
    private val place: Int,
    /** The photos that were selected here when the tab left. */
    private val chosen: Set<String> = emptySet()
) {
    /**
     * The photos the [words] find by themselves are not shown yet, however long the search for the scenes
     * takes: without any, "No results" would not be true, and a list that is too short for the grid's
     * place would lose it, and a selection would lose the photos that only the scenes have. At the top,
     * or well within the words' own photos when the scenes stand after
     * them ([scenesLast]), the scenes may just as well join later, as after the Search key.
     */
    fun awaitedBy(words: List<MediaRecord>, scenesLast: Boolean): Boolean = awaited &&
        (words.isEmpty() || place > 0 && !(scenesLast && words.size - place >= FULL_SCREEN) ||
            chosen.isNotEmpty() && words.count { it.uri in chosen } < chosen.size)
}

/** More photos than a phone shows at once, also zoomed out. */
private const val FULL_SCREEN = 500

/**
 * Looks for the scenes of the words the Search key took. A tab that comes back with those words, on a
 * phone that was turned or from another page, looks again; until they are there the words may wait for
 * them ([SearchTabScenes.awaitedBy]), and a selection among them keeps its photos.
 */
@Composable
internal fun rememberSearchTabScenes(
    host: SceneSearchHost,
    session: SearchTabSession,
    grid: LazyGridState,
    /** The Search tab is the page on screen, or the one under an open photo. */
    active: Boolean,
    /** What is searched; null while that is being read or sorted, and the scenes on screen stay. */
    library: List<MediaRecord>?,
    people: List<PersonEntry>,
    epoch: String,
    nativePersonUris: Map<String, Set<String>>?,
    /** The app's saved selection, of whatever page it is. */
    selected: SelectionRotationState?
): SearchTabScenes {
    var resuming by remember(host, active) { mutableStateOf(active) }
    val place = remember(host, active) { Snapshot.withoutReadObservation { grid.firstVisibleItemIndex } }
    // Other words or another filter are a new question, which starts at the top. A new Activity that does
    // not know the photo access yet shows no words; the kept ones are the question once it does.
    val unknown = session.access == null
    val restored = remember(host, active, unknown) { session.facets }
    val state by host.session.state.collectAsState()
    SceneSearchEffects(host, session.asked, active, session.facets, library.orEmpty(), people, epoch,
        nativePersonUris.takeIf { library != null }, waiting = library == null)
    // Every search that was asked for ends: with scenes, or with the reason why there are none.
    val awaited = resuming && session.asked > 0 && session.facets == restored &&
        (library == null || state == SceneSearchState.Idle || state is SceneSearchState.Searching)
    SideEffect { if (!unknown && !awaited) resuming = false }
    return SearchTabScenes((state as? SceneSearchState.Results)
        ?.takeIf { active && it.query == session.facets.text.trim() }, awaited, place,
        selected?.takeIf { it.albumPath == ResultsPlace.scopePath(ResultsPlace.SEARCH) }?.keys.orEmpty())
}

/** What the Search tab lists, and whether the library as it is now is still being searched. */
internal class SearchTabResults(
    val list: List<MediaRecord>,
    /** The key and shuffle that [list] is drawn in; null is Relevance. */
    val order: Any?,
    val pending: Boolean
) {
    /** The list that a tap on [record] opens; null when it has just left the [library]. */
    fun listFor(record: MediaRecord, library: List<MediaRecord>): List<MediaRecord>? =
        if (!pending) list else currentResults(list, library).takeIf { now -> now.any { it.uri == record.uri } }
}

/**
 * The results of one search, as its order line sorts them ([orderSearch]). While a changed library is
 * sorted and searched again ([ordered] is null) the last list stays, without what was hidden since;
 * the grid keeps its place by itself (GridPlaces). Another search ([asked]) starts with nothing.
 */
@Composable
internal fun rememberSearchTabResults(
    active: Boolean,
    /** The words, filters and photo access: whatever makes this another search. */
    asked: Any,
    ordered: PageOrder?,
    hidden: Set<String>?
): SearchTabResults {
    var held by remember(asked, active) { mutableStateOf<HeldResults?>(null, referentialEqualityPolicy()) }
    val last = held
    // The first answer of a search and another order are there at once: the grid goes to its top in the
    // same frame. Only following a changed library needs a worker.
    val now = if (active && ordered != null && (last == null || last.order != ordered.asked))
        remember(CatalogSourceKey(ordered.photos), ordered.asked) {
            HeldResults(ordered.photos, ordered.photos, ordered.asked, hidden)
        }.also { next -> SideEffect { held = next } }
    else last
    val settled = !active || now != null && ordered != null && now.photos === ordered.photos
    // Hidden counts at once, also in a list that waits for its library.
    val shown = remember(now?.let(::CatalogSourceKey), settled, hidden?.let(::CatalogSourceKey)) {
        when {
            now == null || hidden == null -> emptyList()
            settled || now.hidden === hidden -> now.list
            else -> HiddenMedia.visible(now.list, hidden)
        }
    }
    LaunchedEffect(active, asked, ordered?.photos?.let(::CatalogSourceKey)) {
        val before = held
        if (!active || ordered == null || before == null || before.photos === ordered.photos) return@LaunchedEffect
        val next = withContext(Dispatchers.Default) { ordered.photos.sameOr(before.list) }
        held = HeldResults(next, ordered.photos, ordered.asked, hidden)
    }
    return SearchTabResults(if (active) shown else emptyList(), now?.order, !settled)
}

/** [list] is what is on screen for [photos]: the same object as before when it holds the same records. */
private class HeldResults(
    val list: List<MediaRecord>, val photos: List<MediaRecord>, val order: Any?, val hidden: Set<String>?
)

/**
 * Waits while People, whose face discovery is on, has not followed the library to [galleryGrant] yet:
 * asked in that moment, a chosen person would have no photos at all.
 */
internal suspend fun PeopleDiscoveryHost.awaitServed(galleryGrant: String?) {
    if (galleryGrant != null) awaitLiveScope({ galleryGrant.takeIf(::serves) }, { if (discoveryOptedIn()) this else null })
}
