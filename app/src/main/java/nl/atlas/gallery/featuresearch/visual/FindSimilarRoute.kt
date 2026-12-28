package nl.atlas.gallery.featuresearch.visual

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.PageBack
import nl.atlas.gallery.PersonEntry
import nl.atlas.gallery.ReportShownResults
import nl.atlas.gallery.ResultsSelection
import nl.atlas.gallery.featuresearch.AtlasSearchScope
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.ResultsMessage
import nl.atlas.gallery.featuresearch.ScopedFacetPanel
import nl.atlas.gallery.featuresearch.ScopedMediaSearchSnapshot
import nl.atlas.gallery.featuresearch.SearchResultsPage
import nl.atlas.gallery.featuresearch.currentResults
import nl.atlas.gallery.featuresearch.currentScopedMediaSearchOrNull
import nl.atlas.gallery.featuresearch.face.FaceReferenceChooser
import nl.atlas.gallery.featuresearch.hasScopedChips
import nl.atlas.gallery.featuresearch.rememberMatchesInPlace
import nl.atlas.gallery.featuresearch.rememberScopedFacetSuggestions
import nl.atlas.gallery.featuresearch.rememberSourceLeft
import nl.atlas.gallery.featuresearch.scopedMediaMatches
import nl.atlas.gallery.featuresearch.withSuggestion
import nl.atlas.gallery.featurevisual.search.VisualSearchResultsScreen
import nl.atlas.gallery.order
import nl.atlas.gallery.rememberGridSort
import nl.atlas.gallery.resultsSort
import nl.atlas.gallery.sameOr

/** SORT-1R (#177): Relevance is the ranking on screen, pose emphasis included. */
internal val similarResultsSort = resultsSort("find_similar")

/** Where Find similar is; the host keeps it in memory only, never in saved state. */
sealed interface FindSimilarStep {
    /** Search: choose a reference photo from the authorized gallery. */
    data object ChooseReference : FindSimilarStep

    /** The session's ranked results. */
    data object Results : FindSimilarStep
}

/**
 * VS-S2b (#468): the Find similar flow as one route, used by MainActivity and
 * by the API35 journey test. The results are the merged, stateless
 * VisualSearchResultsScreen (with its pose switch); a reference that can't be
 * searched yet gets its own typed message instead. [portVersion] is the host's
 * change counter: every change re-validates the shown results. [onOpen] gets
 * the viewer list, the tapped row and each video's start position (frame_ms).
 */
@Composable
fun FindSimilarRoute(
    session: FindSimilarSession,
    portVersion: Long,
    step: FindSimilarStep,
    photos: List<MediaRecord>,
    onStep: (FindSimilarStep) -> Unit,
    onOpen: (List<MediaRecord>, MediaRecord, Map<String, Long>) -> Unit,
    onOpenSettings: () -> Unit,
    onClose: () -> Unit,
    facetPeople: List<PersonEntry> = emptyList(),
    onSearchWholeLibrary: (() -> Unit)? = null,
    /** Runs a search and its pose re-rank; the app gives one that outlives a rotation (#1944). */
    searchScope: CoroutineScope? = null,
    /** SELECT-2 (#1187): the app's selection on these results; null turns selecting off. */
    selection: ResultsSelection? = null,
    thumbnail: suspend (MediaRecord) -> ImageBitmap?
) {
    val scope = rememberCoroutineScope()
    val workScope = searchScope ?: scope
    val close by rememberUpdatedState(onClose)
    LaunchedEffect(session, portVersion) {
        withContext(Dispatchers.IO) { session.revalidate() }
    }
    Box(Modifier.fillMaxSize()
        .windowInsetsPadding(WindowInsets.safeDrawing)
        .testTag("atlas-find-similar")) {
        when (step) {
            FindSimilarStep.ChooseReference -> {
                PageBack { close() }
                FaceReferenceChooser(photos,
                    onChoose = { photo ->
                        onStep(FindSimilarStep.Results)
                        workScope.launch { session.search(FindSimilarReference(photo)) }
                    },
                    onBack = onClose,
                    title = "Find similar",
                    description = "Choose a photo to find others like it")
            }
            FindSimilarStep.Results -> {
                PageBack { close() }
                // After the page's own Back, so it wins: a selection ends before the search does.
                BackHandler(enabled = selection?.selecting == true) { selection?.end() }
                val state by session.state.collectAsState()
                val filter = session.filter
                val resultQuery = filter.query
                val resultFacets = filter.facets
                val chooseAnother = { onStep(FindSimilarStep.ChooseReference) }
                val ui = state.ui()
                if (ui == null) {
                    Problem(state, session.failure, onOpenSettings, onClose, chooseAnother)
                } else {
                    val results = state as? FindSimilarState.Results
                    val source = results?.records
                    val asked = results?.reference?.record
                    val askedLeft by rememberSourceLeft(asked, photos)
                    val facetsActive = resultFacets.hasScopedChips()
                    val searchSnapshot by produceState<ScopedMediaSearchSnapshot?>(
                        null, results, resultQuery, resultFacets, facetPeople
                    ) {
                        value = null
                        if (results != null && source != null && (resultQuery.isNotBlank() || facetsActive)) {
                            val worker = currentCoroutineContext()
                            val matches = withContext(Dispatchers.Default) {
                                scopedMediaMatches(source, source, facetPeople, resultQuery,
                                    facets = resultFacets,
                                    cancellationCheckpoint = { worker.ensureActive() })
                            }
                            value = ScopedMediaSearchSnapshot(source, source, facetPeople,
                                results.scope, resultQuery, AtlasSearchScope.THIS_SCREEN, matches,
                                resultFacets)
                        }
                    }
                    val filteredRecords = rememberMatchesInPlace(when {
                        results == null -> null
                        resultQuery.isBlank() && !facetsActive -> source
                        source == null -> null
                        else -> currentScopedMediaSearchOrNull(searchSnapshot, source, source,
                            facetPeople, results.scope, resultQuery, AtlasSearchScope.THIS_SCREEN,
                            resultFacets)
                    }, source, resultQuery, resultFacets)
                    val recordOf = remember(results) {
                        results?.hits.orEmpty().associate { it.hit.media to it.record }::get
                    }
                    val facetSuggestions by rememberScopedFacetSuggestions(
                        source, facetPeople, resultFacets, resultQuery)
                    val visibleMedia = filteredRecords?.let { records ->
                        val allowed = records.mapTo(HashSet()) { it.uri }
                        results?.hits?.filter { it.record.uri in allowed }
                            ?.mapTo(HashSet()) { it.hit.media }
                    }
                    val sort = rememberGridSort(similarResultsSort, session.searchId)
                    val gridState = session.resultsGrid
                    // Another filter shows another list: from its top, not where the last one was left.
                    // One tap may change the filters and then the words (a Date pick, Close), so what
                    // stays is read from [filter], never from what this composition drew.
                    fun narrow(query: String = filter.query, facets: LocalSearchFacets = filter.facets) {
                        if (query == filter.query && facets == filter.facets) return
                        filter.query = query
                        filter.facets = facets
                        gridState.requestScrollToItem(0)
                    }
                    val order = sort.order(results?.hits.orEmpty(),
                        toTop = { gridState.requestScrollToItem(0) }) { it.record }
                    // SELECT-2 (#1187): what the grid shows, in its order, is also what a selection and the viewer get.
                    val shownRecords = remember(order?.items, filteredRecords) {
                        val allowed = filteredRecords?.mapTo(HashSet()) { it.uri }
                        order?.items?.takeIf { allowed != null }
                            ?.mapNotNull { tile -> tile.record.takeIf { it.uri in allowed.orEmpty() } }
                            ?.sameOr(source) // the session's own list as long as the grid shows just that
                    }
                    ReportShownResults(selection, shownRecords)
                    // Emphasise pose ranks anew: the best match is at the top, wherever the old one went.
                    val ranking = remember(session.searchId) { arrayOfNulls<Any>(1) }
                    SideEffect {
                        // As it was found: a changed library (#2266) only takes photos out of it.
                        val shown = results?.found?.shown
                        if (ranking[0] != null && shown != null && ranking[0] !== shown &&
                            sort.mediaSort == null) gridState.requestScrollToItem(0)
                        ranking[0] = shown
                    }
                    VisualSearchResultsScreen(
                        state = ui,
                        sort = sort,
                        hits = remember(order?.items) { order?.items?.map { it.hit } },
                        gridState = gridState,
                        poseEnabled = results?.poseEnabled == true,
                        onPoseToggle = { on -> workScope.launch { session.setPose(on) } },
                        onOpen = { media ->
                            // The viewer pages through what the grid shows, in its order.
                            val shown = shownRecords ?: return@VisualSearchResultsScreen
                            scope.launch {
                                // Re-check the grant and the library at tap time, not only the last frame.
                                if (!withContext(Dispatchers.IO) { session.revalidate() }) return@launch
                                val now = session.state.value as? FindSimilarState.Results ?: return@launch
                                val hit = now.hitFor(media) ?: return@launch
                                val list = currentResults(shown, now.records)
                                if (list.any { it.uri == hit.record.uri })
                                    onOpen(list, hit.record, now.startPositions)
                            }
                        },
                        onBack = onClose,
                        searchQuery = resultQuery,
                        onSearchQueryChange = { narrow(query = it) },
                        onSearchWholeLibrary = onSearchWholeLibrary,
                        visibleMedia = visibleMedia,
                        filtering = (resultQuery.isNotBlank() || facetsActive) && filteredRecords == null,
                        facetsActive = facetsActive,
                        onSearchClosed = { narrow(facets = LocalSearchFacets()) },
                        selection = selection,
                        recordOf = recordOf,
                        asked = asked.takeUnless { askedLeft },
                        reason = session.failure,
                        onChooseAnother = chooseAnother,
                        searchSuggestionsTool = {
                            ScopedFacetPanel(resultFacets, facetPeople, facetSuggestions,
                                onFacetsChange = { narrow(facets = it) },
                                onPick = { narrow(query = "", facets = filter.facets.withSuggestion(it)) },
                                typed = resultQuery, onTypedChange = { narrow(query = it) })
                        },
                        thumbnail = { media ->
                            (session.state.value as? FindSimilarState.Results)
                                ?.hitFor(media)?.record?.let { thumbnail(it) }
                        }
                    )
                }
            }
        }
    }
}

/** A typed "can't be searched (yet)" state: a message, its exact cause and a way on, never a spinner. */
@Composable
private fun Problem(
    state: FindSimilarState, reason: String?, onOpenSettings: () -> Unit, onBack: () -> Unit, onChooseAnother: () -> Unit
) {
    val problem = (state as? FindSimilarState.NotSearchable)?.problem
    val (tag, title, body) = when (problem) {
        FindSimilarProblem.INDEX_OFF -> Triple("index-off",
            "Similar-photo search is off.",
            "Turn on the Visual search index in Settings. ATLAS compares your photos on this device only.")
        FindSimilarProblem.INDEX_NOT_READY -> Triple("not-indexed",
            "Your photos are still being prepared for similar-photo search.",
            "Try again once the Visual search index in Settings has finished.")
        FindSimilarProblem.REFERENCE_UNREADABLE -> Triple("unreadable",
            "This photo can't be searched.",
            "ATLAS couldn't read it on this device. No photo was changed.")
        null -> Triple("failed", "Find similar couldn't finish.", "No photo was changed. Try again.")
    }
    val settings = problem == FindSimilarProblem.INDEX_OFF || problem == FindSimilarProblem.INDEX_NOT_READY
    SearchResultsPage("Similar photos", "atlas-find-similar-back", onBack, rememberLazyGridState(),
        Modifier.testTag("atlas-find-similar-problem"), folds = false) { top ->
        if (settings) ResultsMessage(top, "atlas-find-similar-$tag", title, body, reason,
            "Open settings", "atlas-find-similar-open-people", onOpenSettings)
        else ResultsMessage(top, "atlas-find-similar-$tag", title, body, reason,
            "Choose another photo", "atlas-find-similar-choose", onChooseAnother)
    }
}
