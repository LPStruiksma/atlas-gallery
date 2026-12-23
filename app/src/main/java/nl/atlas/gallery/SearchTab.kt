package nl.atlas.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featureorganization.SelectionResultMessages
import nl.atlas.gallery.featurepersistence.HiddenMedia
import nl.atlas.gallery.featuresearch.EphemeralSearchHistory
import nl.atlas.gallery.featuresearch.GrantScopedSearchSession
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.awaitLiveScope
import nl.atlas.gallery.featuresearch.currentResults
import nl.atlas.gallery.featuresearch.scene.SceneTile
import nl.atlas.gallery.featuresearch.scene.currentScenes
import nl.atlas.gallery.featuresearch.scene.mergeSceneResults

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
    val recent: EphemeralSearchHistory get() = shown.recent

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

/** Says why a search is empty now: another photo access ends the Search tab's, face and Find similar searches. */
@Composable
internal fun SearchEndedMessage(rotation: RotationRoutes, messages: SelectionResultMessages) {
    val ended = rotation.searchEnded
    LaunchedEffect(ended) {
        if (!ended) return@LaunchedEffect
        messages.show("Photo access changed, so your search was cleared.")
        rotation.searchEnded = false
    }
}

/** What the Search tab lists, and whether the library as it is now is still being searched. */
internal class SearchTabResults(
    val list: List<MediaRecord>,
    /** The words or filters themselves found something, apart from scenes. */
    val found: Boolean,
    val pending: Boolean
) {
    /** The list that a tap on [record] opens; null when it has just left the [library]. */
    fun listFor(record: MediaRecord, library: List<MediaRecord>): List<MediaRecord>? =
        if (!pending) list else currentResults(list, library).takeIf { now -> now.any { it.uri == record.uri } }
}

/**
 * The results of one search: what the words [found], then the scenes. While a changed library is
 * sorted and searched again ([found] is null) the last list stays, without what was hidden since;
 * the grid keeps its place by itself (GridPlaces). Another search ([asked]) starts with nothing.
 */
@Composable
internal fun rememberSearchTabResults(
    active: Boolean,
    /** The words, filters and photo access: whatever makes this another search. */
    asked: Any,
    /** The current library, which [found] was found in. */
    library: List<MediaRecord>,
    found: List<MediaRecord>?,
    scenes: List<SceneTile>,
    hidden: Set<String>?
): SearchTabResults {
    var held by remember(asked, active) { mutableStateOf<HeldResults?>(null, referentialEqualityPolicy()) }
    val last = held
    // The first answer of a search is there at once; only following a change needs a worker.
    val first = if (active && last == null && found != null && scenes.isEmpty())
        remember(CatalogSourceKey(found), CatalogSourceKey(scenes)) { HeldResults(found, found, scenes, hidden) } else null
    if (first != null) SideEffect { if (held == null) held = first }
    val now = first ?: last
    val settled = !active || now != null && now.found === found && now.scenes === scenes
    // Hidden counts at once, also in a list that waits for its library.
    val shown = remember(now?.let(::CatalogSourceKey), settled, hidden?.let(::CatalogSourceKey)) {
        when {
            now == null || hidden == null -> emptyList()
            settled || now.hidden === hidden -> now.list
            else -> HiddenMedia.visible(now.list, hidden)
        }
    }
    LaunchedEffect(active, asked, found?.let(::CatalogSourceKey), CatalogSourceKey(scenes)) {
        if (!active || found == null) return@LaunchedEffect
        val before = held
        if (before != null && before.found === found && before.scenes === scenes) return@LaunchedEffect
        val next = withContext(Dispatchers.Default) {
            mergeSceneResults(found, currentScenes(scenes, library) { ensureActive() }).sameOr(before?.list)
        }
        held = HeldResults(next, found, scenes, hidden)
    }
    return SearchTabResults(if (active) shown else emptyList(), now?.found?.isNotEmpty() == true, !settled)
}

private class HeldResults(
    val list: List<MediaRecord>, val found: List<MediaRecord>, val scenes: List<SceneTile>, val hidden: Set<String>?
)

/**
 * Waits while People, whose face discovery is on, has not followed the library to [galleryGrant] yet:
 * asked in that moment, a chosen person would have no photos at all.
 */
internal suspend fun PeopleDiscoveryHost.awaitServed(galleryGrant: String?) {
    if (galleryGrant != null) awaitLiveScope({ galleryGrant.takeIf(::serves) }, { if (discoveryOptedIn()) this else null })
}
