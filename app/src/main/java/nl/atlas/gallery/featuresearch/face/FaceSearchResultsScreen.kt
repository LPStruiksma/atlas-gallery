package nl.atlas.gallery.featuresearch.face

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.CatalogSourceKey
import nl.atlas.gallery.KeyboardLeavesForSelection
import nl.atlas.gallery.MediaPreview
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.PageBack
import nl.atlas.gallery.PersonEntry
import nl.atlas.gallery.Quiet
import nl.atlas.gallery.ReportShownResults
import nl.atlas.gallery.ResultsSelection
import nl.atlas.gallery.TextLink
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featureface.search.FaceMatchTier
import nl.atlas.gallery.featuregrid.RATIO_GAP_DP
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featuresearch.AtlasSearch
import nl.atlas.gallery.featuresearch.AtlasSearchScope
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.ResultBadge
import nl.atlas.gallery.featuresearch.ResultTile
import nl.atlas.gallery.featuresearch.ResultsFilter
import nl.atlas.gallery.featuresearch.ResultsGrid
import nl.atlas.gallery.featuresearch.ResultsHeading
import nl.atlas.gallery.featuresearch.ResultsLoading
import nl.atlas.gallery.featuresearch.ResultsMessage
import nl.atlas.gallery.featuresearch.ResultsQuestion
import nl.atlas.gallery.featuresearch.ScopedFacetPanel
import nl.atlas.gallery.featuresearch.ScopedMediaSearchSnapshot
import nl.atlas.gallery.featuresearch.SearchResultsPage
import nl.atlas.gallery.featuresearch.currentResults
import nl.atlas.gallery.featuresearch.currentScopedMediaSearchOrNull
import nl.atlas.gallery.featuresearch.hasScopedChips
import nl.atlas.gallery.featuresearch.rememberMatchesInPlace
import nl.atlas.gallery.featuresearch.rememberScopedFacetSuggestions
import nl.atlas.gallery.featuresearch.rememberSourceLeft
import nl.atlas.gallery.featuresearch.resultCount
import nl.atlas.gallery.featuresearch.resultsLine
import nl.atlas.gallery.featuresearch.scopedMediaMatches
import nl.atlas.gallery.featuresearch.withSuggestion
import nl.atlas.gallery.featurevisual.search.formatMomentTime
import nl.atlas.gallery.order
import nl.atlas.gallery.rememberGridSort
import nl.atlas.gallery.restsWhileSelecting
import nl.atlas.gallery.resultsSort

/** SORT-1R (#177): Relevance is the session's own ranking, best match first. */
internal val faceResultsSort = resultsSort("face_results")

/** Where search by face is; the host keeps it in memory only, never in saved state. */
sealed interface FaceSearchStep {
    /** Search: choose a reference photo from the authorized gallery. */
    data object ChooseReference : FaceSearchStep

    /** Pick the face to search for on [photo]; Back returns to the chooser if [fromChooser]. */
    data class PickFace(val photo: MediaRecord, val fromChooser: Boolean) : FaceSearchStep

    /** The session's ranked results. */
    data object Results : FaceSearchStep
}

/**
 * VS-F2b (#468): the whole search-by-face flow as one route, used by
 * MainActivity and by the API35 journey test. All port calls run on IO;
 * every step re-reads the live epoch when [portVersion] changes (the host's
 * change counter), so a revoke empties the screen instead of showing old
 * faces. [photos] is the permission-gated gallery list the grid shows.
 */
@Composable
fun FaceSearchRoute(
    port: FaceSearchPort,
    portVersion: Long,
    session: FaceSearchSession,
    step: FaceSearchStep,
    photos: List<MediaRecord>,
    onStep: (FaceSearchStep) -> Unit,
    onOpen: (List<MediaRecord>, MediaRecord) -> Unit,
    onOpenAlbum: (PersonKey, String) -> Unit,
    onOpenPeople: () -> Unit,
    onClose: () -> Unit,
    facetPeople: List<PersonEntry> = emptyList(),
    onSearchWholeLibrary: (() -> Unit)? = null,
    /** Runs a search; the app gives one that outlives a rotation (#1944). */
    searchScope: CoroutineScope? = null,
    /** SELECT-2 (#1187): the app's selection on these results; null turns selecting off. */
    selection: ResultsSelection? = null
) {
    val scope = rememberCoroutineScope()
    val workScope = searchScope ?: scope
    val close by rememberUpdatedState(onClose)
    // Another photo access must drop results on the next host change.
    LaunchedEffect(session, portVersion) {
        withContext(Dispatchers.IO) { session.revalidate() }
    }
    val epoch by produceState<String?>(null, port, portVersion) {
        value = withContext(Dispatchers.IO) { port.liveEpoch() } ?: NO_EPOCH
    }
    Box(Modifier.fillMaxSize()
        .windowInsetsPadding(WindowInsets.safeDrawing)
        .testTag("atlas-face-search")) {
        when (step) {
            FaceSearchStep.ChooseReference -> {
                PageBack { close() }
                when (epoch) {
                    null -> Busy("Checking face search…", onClose)
                    NO_EPOCH -> NotIndexed(onOpenPeople, onClose)
                    else -> FaceReferenceChooser(photos,
                        onChoose = { onStep(FaceSearchStep.PickFace(it, fromChooser = true)) },
                        onBack = onClose)
                }
            }
            is FaceSearchStep.PickFace -> {
                val back = {
                    if (step.fromChooser) onStep(FaceSearchStep.ChooseReference) else onClose()
                }
                PageBack(preview = !step.fromChooser) { back() }
                val prepared by produceState<FaceReferencePreparation>(
                    FaceReferencePreparation.Loading, port, epoch, step.photo
                ) {
                    val live = epoch
                    value = when (live) {
                        null -> FaceReferencePreparation.Loading
                        NO_EPOCH -> FaceReferencePreparation.Unavailable(FaceReferenceProblem.NOT_INDEXED)
                        else -> withContext(Dispatchers.IO) { prepareFaceReference(port, live, step.photo) }
                    }
                }
                when (val ready = prepared) {
                    FaceReferencePreparation.Loading -> Busy("Preparing this photo…", back)
                    is FaceReferencePreparation.Unavailable ->
                        if (ready.problem == FaceReferenceProblem.NOT_INDEXED)
                            NotIndexed(onOpenPeople, back)
                        else ReferenceProblem(ready.problem, onOpenPeople, back)
                    is FaceReferencePreparation.Ready -> QueryFacePickerScreen(ready.source, ready.capture,
                        onFaceChosen = { face ->
                            val crop = (ready.capture.state.value as? QueryFaceCaptureState.Ready)
                                ?.faces?.firstOrNull { it.query === face }?.preview
                            onStep(FaceSearchStep.Results)
                            workScope.launch { session.search(face, asked = AskedFace(step.photo, crop)) }
                        },
                        onBack = back)
                }
            }
            FaceSearchStep.Results -> {
                PageBack { close() }
                // After the page's own Back, so it wins: a selection ends before the search does.
                BackHandler(enabled = selection?.selecting == true) { selection?.end() }
                val state by session.state.collectAsState()
                val asked = session.asked
                val sourceLeft by rememberSourceLeft(asked?.photo, photos)
                FaceSearchResultsScreen(state,
                    onOpen = { records, record ->
                        scope.launch {
                            // Re-check the grant and the library at tap time, not only the last frame.
                            if (!withContext(Dispatchers.IO) { session.revalidate() }) return@launch
                            val now = (session.state.value as? FaceSearchState.Results)?.records.orEmpty()
                            val list = currentResults(records, now)
                            list.firstOrNull { it.uri == record.uri }?.let { onOpen(list, it) }
                        }
                    },
                    onOpenAlbum = onOpenAlbum, onOpenPeople = onOpenPeople, onBack = onClose,
                    facetPeople = facetPeople, onSearchWholeLibrary = onSearchWholeLibrary,
                    gridState = session.resultsGrid, searchId = session.searchId, filter = session.filter,
                    selection = selection, asked = asked.takeUnless { sourceLeft }, reason = session.failure,
                    onChooseAnother = { onStep(FaceSearchStep.ChooseReference) })
            }
        }
    }
}

private const val NO_EPOCH = "\u0000none"

/** A page of this search without photos: the headline, and [content] under it. */
@Composable
private fun FacePage(onBack: () -> Unit, backTag: String = "atlas-face-search-back", content: @Composable (Dp) -> Unit) =
    SearchResultsPage(TITLE, backTag, onBack, rememberLazyGridState(), folds = false, content = content)

@Composable
private fun Busy(line: String, onBack: () -> Unit) =
    FacePage(onBack) { top -> ResultsLoading(top, "atlas-face-search-busy", line) }

@Composable
private fun NotIndexed(onOpenPeople: () -> Unit, onBack: () -> Unit) =
    FacePage(onBack) { top -> StateMessage(FaceSearchState.NotIndexed, top, null, onOpenPeople, onBack) }

/** A reference photo that can't be searched yet: a message, never a spinner. */
@Composable
private fun ReferenceProblem(problem: FaceReferenceProblem, onOpenPeople: () -> Unit, onBack: () -> Unit) {
    val (tag, title, body) = when (problem) {
        FaceReferenceProblem.NOT_IN_CATALOGUE -> Triple("not-in-catalogue",
            "This photo isn't in face search yet.",
            "People scans new and edited photos on this device first. Try again once it has, " +
                "or choose another photo.")
        FaceReferenceProblem.MODELS_NOT_READY -> Triple("models-not-ready",
            "Face search is still starting.",
            "The on-device face models load with the next People scan. Try again shortly.")
        FaceReferenceProblem.FAILED -> Triple("failed",
            "This photo couldn't be prepared for face search.", "No photo was changed. Try again.")
        FaceReferenceProblem.NOT_INDEXED -> Triple("not-indexed",
            "No faces are indexed yet.", "Turn on face discovery in People.")
    }
    FacePage(onBack, "atlas-face-reference-back") { top ->
        Box(Modifier.testTag("atlas-face-reference-unavailable")) {
            ResultsMessage(top, "atlas-face-reference-$tag", title, body,
                action = "Go to People".takeIf { problem != FaceReferenceProblem.FAILED }, onAction = onOpenPeople)
        }
    }
}

/**
 * Choose a reference photo from the authorized gallery (photos only, gallery
 * order). Find similar (VS-S2b) reuses it with its own [title] and [description].
 */
@Composable
fun FaceReferenceChooser(
    photos: List<MediaRecord>,
    onChoose: (MediaRecord) -> Unit,
    onBack: () -> Unit,
    title: String = "Search by face",
    description: String = "Choose a photo of the person you're looking for",
    videosToo: Boolean = false,
    /** What a tap on a photo does, for a screen reader. */
    choice: (MediaRecord) -> String = { "Use ${it.name} as reference" }
) {
    // 150k rows are filtered off main, keyed by list identity, not equals().
    val images by produceState<List<MediaRecord>?>(null, CatalogSourceKey(photos), videosToo) {
        value = if (videosToo) photos else withContext(Dispatchers.Default) { photos.filter { !it.isVideo } }
    }
    val list = images
    val grid = rememberLazyGridState()
    SearchResultsPage(title, "atlas-face-search-back", onBack, grid, Modifier.testTag("atlas-face-reference-chooser"),
        subtitle = description, folds = !list.isNullOrEmpty()) { top ->
        when {
            list == null -> ResultsLoading(top, "atlas-face-search-busy", "Loading your photos…")
            list.isEmpty() -> ResultsMessage(top, "atlas-face-reference-none", "No photos to choose from")
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(104.dp),
                state = grid,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = AtlasSpace.Gutter, end = AtlasSpace.Gutter,
                    top = top + 4.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(RATIO_GAP_DP.dp),
                verticalArrangement = Arrangement.spacedBy(RATIO_GAP_DP.dp)
            ) {
                // Positional keys: never a private content URI as a saveable key.
                itemsIndexed(list, key = { index, _ -> index }) { index, photo ->
                    ResultTile(null, photo, choice(photo),
                        Modifier.aspectRatio(1f).testTag("atlas-face-reference-$index"), { onChoose(photo) }) {
                        MediaPreview(photo, it, ContentScale.Crop, 256)
                    }
                }
            }
        }
    }
}

/**
 * Ranked results: same-person photos first, then PROBABLE ones under a
 * "Possible matches" header; a chosen sort orders each of the two groups.
 * Look-alikes are never shown. When the top
 * matches belong to a confirmed person, "Open <name>'s album" is offered.
 */
@Composable
fun FaceSearchResultsScreen(
    state: FaceSearchState,
    onOpen: (List<MediaRecord>, MediaRecord) -> Unit,
    onOpenAlbum: (PersonKey, String) -> Unit,
    onOpenPeople: () -> Unit,
    onBack: () -> Unit,
    facetPeople: List<PersonEntry> = emptyList(),
    onSearchWholeLibrary: (() -> Unit)? = null,
    gridState: LazyGridState = rememberLazyGridState(),
    /** Which search these results are of: the chosen sort counts for that search only. */
    searchId: String = "",
    filter: ResultsFilter = remember { ResultsFilter() },
    selection: ResultsSelection? = null,
    /** The face that was asked with, as long as its photo is in the library. */
    asked: AskedFace? = null,
    /** Why the search ended without results, as the session gave it. */
    reason: String? = null,
    onChooseAnother: (() -> Unit)? = null
) {
    val searchText = filter.query
    val searchFacets = filter.facets
    val facetsActive = searchFacets.hasScopedChips()
    val results = state as? FaceSearchState.Results
    val source = results?.records
    val searchSnapshot by produceState<ScopedMediaSearchSnapshot?>(
        null, results, searchText, searchFacets, facetPeople
    ) {
        value = null
        if (results != null && source != null && (searchText.isNotBlank() || facetsActive)) {
            val worker = currentCoroutineContext()
            val matches = withContext(Dispatchers.Default) {
                scopedMediaMatches(source, source, facetPeople, searchText,
                    facets = searchFacets,
                    cancellationCheckpoint = { worker.ensureActive() })
            }
            value = ScopedMediaSearchSnapshot(source, source, facetPeople, results.epoch,
                searchText, AtlasSearchScope.THIS_SCREEN, matches, searchFacets)
        }
    }
    val visibleRecords = rememberMatchesInPlace(when {
        results == null -> null
        searchText.isBlank() && !facetsActive -> source
        source == null -> null
        else -> currentScopedMediaSearchOrNull(searchSnapshot, source, source,
            facetPeople, results.epoch, searchText, AtlasSearchScope.THIS_SCREEN, searchFacets)
    }, source, searchText, searchFacets)
    val facetSuggestions by rememberScopedFacetSuggestions(
        source, facetPeople, searchFacets, searchText)
    // Another filter shows another list: from its top, not where the last one was left. One tap may
    // change the filters and then the words (a Date pick, Close), so what stays is read from [filter],
    // never from what this composition drew.
    fun narrow(query: String = filter.query, facets: LocalSearchFacets = filter.facets) {
        if (query == filter.query && facets == filter.facets) return
        filter.query = query
        filter.facets = facets
        gridState.requestScrollToItem(0)
    }
    val sort = rememberGridSort(faceResultsSort, searchId)
    val order = sort.order(results?.hits.orEmpty(), toTop = { gridState.requestScrollToItem(0) }) { it.record }
    // The worker narrowed the already ranked face results without widening the grant.
    val shown = remember(results, order?.items, visibleRecords) {
        val hits = order?.items
        if (results == null || hits == null || visibleRecords == null) null
        else ShownFaces.of(hits, visibleRecords, ranked = hits == results.hits)
    }
    // SELECT-2 (#1187): "All" and a drag follow the order on screen.
    ReportShownResults(selection, shown?.records)
    KeyboardLeavesForSelection(selection?.selecting == true)
    // Known before the order is, so the order line does not move under a finger when that is ready.
    val counted = shown?.records ?: visibleRecords
    SearchResultsPage(TITLE, "atlas-face-search-back", onBack, gridState, Modifier.testTag("atlas-face-results"),
        subtitle = resultCount(counted) { it.isVideo }, folds = shown?.records?.isNotEmpty() == true,
        waits = results != null && shown == null,
        sort = sort.takeIf { results != null }, selection = selection,
        search = if (results == null) null else {
            {
                AtlasSearch(query = searchText, onQueryChange = { narrow(query = it) },
                    onScopeChange = { next ->
                        if (next == AtlasSearchScope.LIBRARY) onSearchWholeLibrary?.invoke()
                    },
                    onClosed = { narrow(facets = LocalSearchFacets()) },
                    chipsActive = facetsActive,
                    suggestionsTool = {
                        ScopedFacetPanel(searchFacets, facetPeople, facetSuggestions,
                            onFacetsChange = { narrow(facets = it) },
                            onPick = { narrow(query = "", facets = filter.facets.withSuggestion(it)) },
                            typed = searchText, onTypedChange = { narrow(query = it) })
                    })
            }
        }) { top ->
        when {
            results == null -> StateMessage(state, top, reason, onOpenPeople, onBack, asked, onChooseAnother)
            visibleRecords == null -> ResultsLoading(top, "atlas-face-results-scoped-searching", "Searching these results…")
            // A kept order is worked out again on a page that comes back.
            shown == null -> ResultsLoading(top, "atlas-face-results-sorting", "Sorting your results…")
            shown.records.isEmpty() -> ResultsMessage(top, "atlas-face-results-none", "No results in this search")
            else -> FaceResults(top, results, shown, asked, gridState, selection, onOpen, onOpenAlbum)
        }
    }
}

/** What a search that has no results to show says about it. */
@Composable
private fun StateMessage(
    state: FaceSearchState, top: Dp, reason: String?, onOpenPeople: () -> Unit, onBack: () -> Unit,
    asked: AskedFace? = null, onChooseAnother: (() -> Unit)? = null
) {
    val another = onChooseAnother?.let { "Choose another photo" to it }
    val people = "Go to People" to onOpenPeople
    val close = "Close" to onBack
    @Composable fun Say(
        tag: String, title: String, words: String, next: Pair<String, () -> Unit>?, why: String? = reason,
        above: (@Composable () -> Unit)? = null
    ) = ResultsMessage(top, tag, title, words, why, next?.first, "atlas-face-results-action", next?.second ?: {}, above)
    when (state) {
        FaceSearchState.Idle, FaceSearchState.Searching ->
            ResultsLoading(top, "atlas-face-results-searching", "Searching your photos on this device…")
        FaceSearchState.NotIndexed -> Say("atlas-face-results-not-indexed", "No faces are indexed yet.",
            "Turn on face discovery in People. ATLAS scans your photos on this device only, then you can " +
                "search by face.", people)
        FaceSearchState.VersionMismatch -> Say("atlas-face-results-version-mismatch",
            "Your photos need to be scanned again.", "Go to People to check face discovery, then search again.", people)
        FaceSearchState.Revoked -> Say("atlas-face-results-revoked",
            "Photo access changed, so these results were cleared.",
            "Nothing was kept. Search again once photo access and face discovery are on.", close)
        FaceSearchState.Unavailable -> Say("atlas-face-results-unavailable", "Search unavailable, try again.",
            "This device ran out of memory preparing face search. No photo was changed.", another ?: close)
        FaceSearchState.Failed -> Say("atlas-face-results-failed", "Face search couldn't finish.",
            "No photo was changed. Try again.", another ?: close)
        is FaceSearchState.Empty -> Say("atlas-face-results-empty", "No matching faces found.",
            "Only photos People has scanned are searched. Look-alikes are never shown.", another, why = null,
            above = asked?.let {
                { ResultsQuestion(ASKED, AskedPicture(it), Modifier.padding(horizontal = AtlasSpace.Gutter)) { Asked() } }
            })
        is FaceSearchState.Results -> Unit
    }
}

/** What the grid shows, in its order: the two groups, and both as the one list the viewer and a selection get. */
private class ShownFaces(
    val sure: List<FaceSearchHit>, val possible: List<FaceSearchHit>, val records: List<MediaRecord>
) {
    val surePhotos = sure.map { it.record }
    val possiblePhotos = possible.map { it.record }

    companion object {
        /** [hits] that [allowed] still has; [ranked] while they stand as the session ranked them. */
        fun of(hits: List<FaceSearchHit>, allowed: List<MediaRecord>, ranked: Boolean): ShownFaces {
            val uris = allowed.mapTo(HashSet()) { it.uri }
            val (sure, possible) = hits.filter { it.record.uri in uris }
                .partition { it.tier == FaceMatchTier.SAME_PERSON }
            // Relevance keeps the session's own list.
            return ShownFaces(sure, possible, if (ranked) allowed else (sure + possible).map { it.record })
        }
    }
}

@Composable
private fun FaceResults(
    top: Dp, state: FaceSearchState.Results, shown: ShownFaces, asked: AskedFace?, gridState: LazyGridState,
    selection: ResultsSelection?, onOpen: (List<MediaRecord>, MediaRecord) -> Unit,
    onOpenAlbum: (PersonKey, String) -> Unit
) {
    val person = state.person
    val name = state.personName
    val question = asked != null || person != null && name != null
    // The photo in each slot of the grid below; null for a line between them.
    val slots = remember(question, shown) {
        buildList<MediaRecord?> {
            if (question) add(null)
            for (group in listOf(shown.surePhotos, shown.possiblePhotos)) if (group.isNotEmpty()) {
                add(null)
                addAll(group)
            }
        }
    }
    ResultsGrid(top, state = gridState, selection, slots, "atlas-face-results-grid") { tilesOf ->
        fun group(words: String, hits: List<FaceSearchHit>, photos: List<MediaRecord>, tag: String, from: Int) {
            if (hits.isEmpty()) return
            resultsLine(tag) { ResultsHeading(words, hits.size, tag) }
            // Positional keys: never a private content URI as a saveable key.
            with(tilesOf(photos)) {
                tiles({ "r${from + it}" }) { index, size ->
                    FaceTile(hits[index], size.testTag("atlas-face-result-${from + index}"), selection) {
                        onOpen(shown.records, photos[index])
                    }
                }
            }
        }
        if (question) resultsLine("question") {
            ResultsQuestion(ASKED, asked?.let { AskedPicture(it) },
                Modifier.restsWhileSelecting(selection?.selecting == true, ASKED)) {
                if (person != null && name != null)
                    TextLink("Open $name's album", "atlas-face-results-album") { onOpenAlbum(person, name) }
                else Asked()
            }
        }
        group("Same person", shown.sure, shown.surePhotos, "atlas-face-results-sure-header", 0)
        group("Possible matches", shown.possible, shown.possiblePhotos, "atlas-face-results-possible-header",
            shown.sure.size)
        if (state.truncated) resultsLine("truncated") {
            Quiet("Showing the best ${state.hits.size} photos.", Modifier.padding(vertical = 12.dp))
        }
    }
}

@Composable
private fun Asked() = Text(ASKED, style = MaterialTheme.typography.bodyLarge)

/** The face itself; its photo where there is no crop of it. */
private fun AskedPicture(asked: AskedFace): @Composable () -> Unit = {
    if (asked.crop != null) Image(remember(asked.crop) { asked.crop.asImageBitmap() }, null, Modifier.fillMaxSize(),
        contentScale = ContentScale.Crop)
    else MediaPreview(asked.photo, Modifier.fillMaxSize().clearAndSetSemantics {}, ContentScale.Crop, 256)
}

@Composable
private fun FaceTile(hit: FaceSearchHit, modifier: Modifier, selection: ResultsSelection?, onOpen: () -> Unit) {
    val moment = hit.frameMs?.let(::formatMomentTime)
    val sureness = if (hit.tier == FaceMatchTier.PROBABLE) "Possible match" else "Same person"
    ResultTile(selection, hit.record,
        "$sureness: ${hit.record.name}" + if (moment == null) "" else ", video at $moment", modifier, onOpen,
        badges = { if (moment != null) ResultBadge("▶ $moment", Modifier.align(Alignment.BottomEnd)) }) {
        MediaPreview(hit.record, it, ContentScale.Crop, 512)
    }
}

private const val TITLE = "Search by face"
private const val ASKED = "The face you chose"
