package nl.atlas.gallery.featuresearch.face

import androidx.activity.compose.BackHandler
import nl.atlas.gallery.PageBack
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import nl.atlas.gallery.PersonEntry
import nl.atlas.gallery.PhotosOrderLine
import nl.atlas.gallery.ReportShownResults
import nl.atlas.gallery.ResultsSelection
import nl.atlas.gallery.SelectionBarInPlace
import nl.atlas.gallery.order
import nl.atlas.gallery.rememberGridSort
import nl.atlas.gallery.resultsSort
import nl.atlas.gallery.featuredesign.AtlasGalleryLoading
import nl.atlas.gallery.featuregrid.gridSelection
import nl.atlas.gallery.featureorganization.SelectionCheckCircle
import nl.atlas.gallery.featuresearch.currentResults
import nl.atlas.gallery.featuresearch.rememberMatchesInPlace
import nl.atlas.gallery.featuresearch.AtlasSearch
import nl.atlas.gallery.featuresearch.AtlasSearchScope
import nl.atlas.gallery.featuresearch.ResultsFilter
import nl.atlas.gallery.featuresearch.ScopedMediaSearchSnapshot
import nl.atlas.gallery.featuresearch.currentScopedMediaSearchOrNull
import nl.atlas.gallery.featuresearch.scopedMediaMatches
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.ScopedFacetPanel
import nl.atlas.gallery.featuresearch.hasScopedChips
import nl.atlas.gallery.featuresearch.rememberScopedFacetSuggestions
import nl.atlas.gallery.featuresearch.withSuggestion
import nl.atlas.gallery.restsWhileSelecting
import nl.atlas.gallery.resultTile
import nl.atlas.gallery.selectionPillRoom
import nl.atlas.gallery.featureface.search.FaceMatchTier
import nl.atlas.gallery.featurepeople.cluster.PersonKey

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
    Column(Modifier.fillMaxSize()
        .windowInsetsPadding(WindowInsets.safeDrawing)
        .testTag("atlas-face-search")) {
        when (step) {
            FaceSearchStep.ChooseReference -> {
                PageBack { close() }
                when (epoch) {
                    null -> Busy("Checking face search…")
                    NO_EPOCH -> StateScreen(FaceSearchState.NotIndexed, onOpenPeople, onClose)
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
                    FaceReferencePreparation.Loading -> Busy("Preparing this photo…")
                    is FaceReferencePreparation.Unavailable ->
                        if (ready.problem == FaceReferenceProblem.NOT_INDEXED)
                            StateScreen(FaceSearchState.NotIndexed, onOpenPeople, back)
                        else ReferenceProblem(ready.problem, onOpenPeople, back)
                    is FaceReferencePreparation.Ready -> QueryFacePickerScreen(ready.source, ready.capture,
                        onFaceChosen = { face ->
                            onStep(FaceSearchStep.Results)
                            workScope.launch { session.search(face) }
                        },
                        onBack = back)
                }
            }
            FaceSearchStep.Results -> {
                PageBack { close() }
                // After the page's own Back, so it wins: a selection ends before the search does.
                BackHandler(enabled = selection?.selecting == true) { selection?.end() }
                val state by session.state.collectAsState()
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
                    selection = selection)
            }
        }
    }
}

private const val NO_EPOCH = "\u0000none"

/** A reference photo that can't be searched yet: a message, never a spinner. */
@Composable
private fun ReferenceProblem(problem: FaceReferenceProblem, onOpenPeople: () -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(24.dp).testTag("atlas-face-reference-unavailable"),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
        Text(title, style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.testTag("atlas-face-reference-$tag"))
        Text(body)
        if (problem != FaceReferenceProblem.FAILED) OutlinedButton(onClick = onOpenPeople) {
            Text("Go to People")
        }
        TextButton(onClick = onBack, modifier = Modifier.testTag("atlas-face-reference-back")) {
            Text("Back")
        }
    }
}

@Composable
private fun Busy(text: String) {
    Column(Modifier.fillMaxWidth().padding(24.dp).testTag("atlas-face-search-busy"),
        horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator()
        Spacer(Modifier.height(12.dp))
        Text(text)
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
    description: String = "Choose a photo of the person you're looking for"
) {
    // 150k rows are filtered off main, keyed by list identity, not equals().
    val images by produceState<List<MediaRecord>?>(null, CatalogSourceKey(photos)) {
        value = withContext(Dispatchers.Default) { photos.filter { !it.isVideo } }
    }
    Column(Modifier.fillMaxSize().testTag("atlas-face-reference-chooser")) {
        Header(title, description)
        val list = images
        when {
            list == null -> Busy("Loading your photos…")
            list.isEmpty() -> Text("No photos to choose from.", Modifier.padding(20.dp))
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(104.dp),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // Positional keys: never a private content URI as a saveable key.
                itemsIndexed(list, key = { index, _ -> index }) { index, photo ->
                    Box(Modifier.aspectRatio(1f)
                        .clip(RoundedCornerShape(6.dp))
                        .testTag("atlas-face-reference-$index")
                        .semantics { contentDescription = "Use ${photo.name} as reference" }
                        .clickable { onChoose(photo) }) {
                        MediaPreview(photo, Modifier.fillMaxSize(), ContentScale.Crop, 256)
                    }
                }
            }
        }
        TextButton(onClick = onBack, modifier = Modifier.testTag("atlas-face-search-back")) {
            Text("Back")
        }
    }
}

@Composable
private fun Header(title: String, description: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Text(description, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    selection: ResultsSelection? = null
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
    val selecting = selection?.selecting == true
    // SELECT-2 (#1187): "All" and a drag follow the order on screen.
    ReportShownResults(selection, shown?.records)
    KeyboardLeavesForSelection(selecting)
    Column(Modifier.fillMaxSize().testTag("atlas-face-results")) {
        SelectionBarInPlace(selection) {
            Header("Search by face", "Matches found on this device" +
                if (sort.mediaSort == null) ", best first" else "")
        }
        // One row: the photos keep the height a second one would take from a phone on its side.
        Row(Modifier.restsWhileSelecting(selecting), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { if (results != null) PhotosOrderLine(sort) }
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
        when (state) {
            is FaceSearchState.Results -> when {
                visibleRecords == null -> Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.testTag("atlas-face-results-scoped-searching"))
                }
                // A kept order is worked out again on a page that comes back.
                shown == null -> Box(Modifier.weight(1f)) {
                    AtlasGalleryLoading("Sorting your results…", bottomInset = 0.dp)
                }
                else -> ResultsGrid(state, shown, onOpen, onOpenAlbum, gridState, selection, Modifier.weight(1f))
            }
            else -> Box(Modifier.weight(1f)) { StateScreen(state, onOpenPeople, onBack) }
        }
        // Its room stays while selecting: the action pill covers it, and Back ends the selection.
        TextButton(onClick = onBack, enabled = !selecting,
            modifier = Modifier.then(if (selecting) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier)
                .testTag("atlas-face-search-back")) {
            Text("Back")
        }
    }
}

@Composable
private fun StateScreen(state: FaceSearchState, onOpenPeople: () -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (state) {
            FaceSearchState.Idle, FaceSearchState.Searching -> {
                CircularProgressIndicator(Modifier.testTag("atlas-face-results-searching"))
                Text("Searching your photos on this device…")
            }
            FaceSearchState.NotIndexed -> {
                Text("No faces are indexed yet.", style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.testTag("atlas-face-results-not-indexed"))
                Text("Turn on face discovery in People. ATLAS scans your photos on this " +
                    "device only, then you can search by face.")
                Button(onClick = onOpenPeople, modifier = Modifier.testTag("atlas-face-results-open-people")) {
                    Text("Go to People")
                }
            }
            FaceSearchState.VersionMismatch -> {
                Text("Your photos need to be scanned again.",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.testTag("atlas-face-results-version-mismatch"))
                Text("Go to People to check face discovery, then search again.")
                Button(onClick = onOpenPeople) { Text("Go to People") }
            }
            FaceSearchState.Revoked -> {
                Text("Photo access changed, so these results were cleared.",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.testTag("atlas-face-results-revoked"))
                Text("Nothing was kept. Search again once photo access and face discovery are on.")
                OutlinedButton(onClick = onBack) { Text("Close") }
            }
            FaceSearchState.Unavailable -> {
                Text("Search unavailable, try again.",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.testTag("atlas-face-results-unavailable"))
                Text("This device ran out of memory preparing face search. No photo was changed.")
                OutlinedButton(onClick = onBack) { Text("Close") }
            }
            FaceSearchState.Failed -> {
                Text("Face search couldn't finish.", style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.testTag("atlas-face-results-failed"))
                Text("No photo was changed. Try again.")
                OutlinedButton(onClick = onBack) { Text("Close") }
            }
            is FaceSearchState.Empty -> {
                Text("No matching faces found.", style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.testTag("atlas-face-results-empty"))
                Text("Only photos People has scanned are searched. Look-alikes are never shown.")
            }
            is FaceSearchState.Results -> Unit
        }
    }
}

/** What the grid shows, in its order: the two groups, and both as the one list the viewer and a selection get. */
private class ShownFaces(
    val sure: List<FaceSearchHit>, val possible: List<FaceSearchHit>, val records: List<MediaRecord>
) {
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
private fun ResultsGrid(
    state: FaceSearchState.Results,
    shown: ShownFaces,
    onOpen: (List<MediaRecord>, MediaRecord) -> Unit,
    onOpenAlbum: (PersonKey, String) -> Unit,
    gridState: LazyGridState,
    selection: ResultsSelection?,
    modifier: Modifier
) {
    val sure = shown.sure
    val possible = shown.possible
    val person = state.person
    val name = state.personName
    // The photo in each slot of the grid below; null for a button, heading or line between them.
    val keys = remember(person, name, shown) {
        buildList<String?> {
            if (person != null && name != null) add(null)
            if (sure.isEmpty() && possible.isEmpty()) add(null)
            if (sure.isNotEmpty()) add(null)
            sure.mapTo(this) { it.record.uri }
            if (possible.isNotEmpty()) add(null)
            possible.mapTo(this) { it.record.uri }
        }
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(104.dp),
        state = gridState,
        modifier = modifier.gridSelection(gridState, selection?.uris, selection?.let { it::select }) {
            keys.getOrNull(it)
        }.testTag("atlas-face-results-grid"),
        contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp,
            bottom = 8.dp + selectionPillRoom(selection)),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (person != null && name != null) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Button(onClick = { onOpenAlbum(person, name) }, enabled = selection?.selecting != true,
                    modifier = Modifier.fillMaxWidth().testTag("atlas-face-results-album")) {
                    Text("Open $name's album")
                }
            }
        }
        if (sure.isEmpty() && possible.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            Text("No results in this search", Modifier.padding(20.dp))
        }
        if (sure.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            Text("Same person · ${sure.size}", style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(4.dp).testTag("atlas-face-results-sure-header"))
        }
        itemsIndexed(sure, key = { index, _ -> "s$index" }) { index, hit ->
            ResultTile(hit, "atlas-face-result-$index", selection) { onOpen(shown.records, hit.record) }
        }
        if (possible.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            Text("Possible matches · ${possible.size}", style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(top = 12.dp, start = 4.dp, bottom = 4.dp)
                    .testTag("atlas-face-results-possible-header"))
        }
        itemsIndexed(possible, key = { index, _ -> "p$index" }) { index, hit ->
            ResultTile(hit, "atlas-face-result-${sure.size + index}", selection) {
                onOpen(shown.records, hit.record)
            }
        }
        if (state.truncated) item(span = { GridItemSpan(maxLineSpan) }) {
            Text("Showing the best ${state.hits.size} photos.",
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
        }
    }
}

@Composable
private fun ResultTile(hit: FaceSearchHit, tag: String, selection: ResultsSelection?, onClick: () -> Unit) {
    val possible = hit.tier == FaceMatchTier.PROBABLE
    Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(6.dp))
        .then(if (possible) Modifier.border(1.dp,
            MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp)) else Modifier)
        .testTag(tag)
        .semantics {
            contentDescription = (if (possible) "Possible match: " else "Same person: ") + hit.record.name
        }
        .resultTile(selection, hit.record, onClick)) {
        MediaPreview(hit.record, Modifier.fillMaxSize(), ContentScale.Crop, 256)
        if (selection?.selecting == true) SelectionCheckCircle(hit.record.uri in selection.uris.orEmpty(),
            Modifier.align(Alignment.TopStart).padding(5.dp))
    }
}
