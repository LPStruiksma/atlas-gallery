package nl.atlas.gallery

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import nl.atlas.gallery.featurecollections.albumCountWords
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasLoadingArc
import nl.atlas.gallery.featuredesign.AtlasQuietAction
import nl.atlas.gallery.featuredesign.AtlasQuietState
import nl.atlas.gallery.featuredesign.AtlasScrollAwayHeader
import nl.atlas.gallery.featuredesign.atlasHeaderBar
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featuregrid.gridSelection
import nl.atlas.gallery.featureorganization.SelectionCheckCircle
import nl.atlas.gallery.featuresearch.face.FaceSearchState
import nl.atlas.gallery.featuresearch.visual.FindSimilarProblem
import nl.atlas.gallery.featuresearch.visual.FindSimilarState
import nl.atlas.gallery.featurevisual.search.VisualPoseState
import nl.atlas.gallery.featurevisual.search.formatMomentTime

/** What a results page without results offers to do. */
internal enum class SearchInsideAct(val label: String) {
    CHOOSE_FACE("Choose another face"),
    CHOOSE_PICTURE("Choose another picture"),
    AGAIN("Try again"),
    PEOPLE("Open People"),
    SETTINGS("Open settings"),
    LIBRARY("Search whole library"),
    CANCEL("Cancel"),
    BACK("Back")
}

/** A results page without results: what happened, the exact [reason] when there is one, and what to do. */
internal class SearchInsideAnswer(
    val tag: String, val title: String, val reason: String? = null, val acts: List<SearchInsideAct> = emptyList(),
    /** Still at work: the loading arc stands above the title. */
    val busy: Boolean = false,
    /** False once photo access changed: a picture from before that is not shown again. */
    val showsQuestion: Boolean = true
)

private fun finding() =
    SearchInsideAnswer("finding", "Finding matches", acts = listOf(SearchInsideAct.CANCEL), busy = true)

/** The matches are there; the chosen order is still being worked out. */
internal fun sorting() = SearchInsideAnswer("sorting", "Sorting your results", busy = true)

private fun cleared(why: String?) = SearchInsideAnswer("cleared", "These results were cleared", why,
    listOf(SearchInsideAct.AGAIN), showsQuestion = false)

internal fun noMatches(forFace: Boolean, place: SearchInsidePlace) =
    noMatches(place, if (forFace) SearchInsideAct.CHOOSE_FACE else SearchInsideAct.CHOOSE_PICTURE)

private fun noMatches(place: SearchInsidePlace, another: SearchInsideAct) = SearchInsideAnswer("no-matches",
    "No matches in ${place.phrase}", acts = listOf(another, SearchInsideAct.LIBRARY))

/** The page for a search by face that has no results to show; null when it has. [why] is the session's own reason. */
internal fun faceAnswer(state: FaceSearchState, why: String?, place: SearchInsidePlace): SearchInsideAnswer? = when (state) {
    FaceSearchState.Idle, FaceSearchState.Searching -> finding()
    FaceSearchState.NotIndexed -> SearchInsideAnswer("not-ready", "Face search isn’t ready", why,
        listOf(SearchInsideAct.PEOPLE, SearchInsideAct.AGAIN))
    FaceSearchState.VersionMismatch -> SearchInsideAnswer("scan-again", "Your photos need to be scanned again", why,
        listOf(SearchInsideAct.PEOPLE, SearchInsideAct.AGAIN))
    FaceSearchState.Revoked -> cleared(why)
    FaceSearchState.Unavailable -> SearchInsideAnswer("memory", "Not enough memory for this search", why,
        listOf(SearchInsideAct.AGAIN))
    FaceSearchState.Failed -> SearchInsideAnswer("failed", "Face search couldn’t finish", why,
        listOf(SearchInsideAct.AGAIN, SearchInsideAct.CHOOSE_FACE))
    is FaceSearchState.Empty -> noMatches(place, SearchInsideAct.CHOOSE_FACE)
    is FaceSearchState.Results -> null
}

/** The page for a search with a picture that has no results to show; null when it has. */
internal fun pictureAnswer(state: FindSimilarState, why: String?, place: SearchInsidePlace): SearchInsideAnswer? = when (state) {
    FindSimilarState.Idle, FindSimilarState.Searching -> finding()
    is FindSimilarState.NotSearchable -> when (state.problem) {
        FindSimilarProblem.INDEX_OFF -> SearchInsideAnswer("index-off", "Search with a picture is off", why,
            listOf(SearchInsideAct.SETTINGS, SearchInsideAct.AGAIN))
        FindSimilarProblem.INDEX_NOT_READY -> SearchInsideAnswer("not-ready",
            "These photos aren’t ready for this search yet", why,
            listOf(SearchInsideAct.AGAIN, SearchInsideAct.SETTINGS))
        FindSimilarProblem.REFERENCE_UNREADABLE -> SearchInsideAnswer("unreadable", "This picture can’t be read", why,
            listOf(SearchInsideAct.CHOOSE_PICTURE, SearchInsideAct.AGAIN))
    }
    FindSimilarState.VersionMismatch -> SearchInsideAnswer("scan-again", "Your photos need to be scanned again", why,
        listOf(SearchInsideAct.SETTINGS, SearchInsideAct.AGAIN))
    FindSimilarState.Revoked -> cleared(why)
    FindSimilarState.Failed -> SearchInsideAnswer("failed", "This search couldn’t finish", why,
        listOf(SearchInsideAct.AGAIN, SearchInsideAct.CHOOSE_PICTURE))
    is FindSimilarState.Results -> if (state.hits.isEmpty()) noMatches(place, SearchInsideAct.CHOOSE_PICTURE) else null
}

/** The "Emphasise pose" switch of a search with a picture. */
internal class SearchInsidePose(val on: Boolean, val state: VisualPoseState) {
    /** What the switch did, when that is not simply the new order. */
    val words: String? get() = if (!on) null else when (state) {
        VisualPoseState.OFF -> "Matching body poses"
        VisualPoseState.NO_BODY -> "No body found in this picture, so the order is unchanged."
        VisualPoseState.UNAVAILABLE -> "Pose matching is unavailable, so the order is unchanged."
        VisualPoseState.APPLIED -> null
    }
}

/** A run of results under one heading; [heading] null when the order has no such groups. */
internal class SearchInsideSection(val heading: String?, val from: Int, val tiles: List<SearchInsideTile>)

/**
 * The results in the groups the engine gives them: sure ones first, then the rest.
 * In any other order than Relevance, or where a pose order mixes both, there are no groups.
 */
internal fun SearchInsideShown.sections(forFace: Boolean): List<SearchInsideSection> {
    val sure = tiles.takeWhile { it.sure }
    val rest = tiles.subList(sure.size, tiles.size)
    if (!ranked || rest.any { it.sure }) return listOf(SearchInsideSection(null, 0, tiles))
    return listOf(
        SearchInsideSection(if (forFace) "Same person" else "Very similar", 0, sure),
        SearchInsideSection(if (forFace) "Possible matches" else "Related", sure.size, rest)
    ).filter { it.tiles.isNotEmpty() }
}

/**
 * FIND-2 (#181), frame E: the matches inside one screen, best first as the engine
 * ranks them, or the same matches in the screen's own order or by a media key (#177).
 * [answer] stands in their place while there are none.
 */
@Composable
internal fun SearchInsideResults(
    forFace: Boolean,
    place: SearchInsidePlace,
    question: SearchInsideQuestion?,
    shown: SearchInsideShown?,
    /** What the order line shows and changes; null on a page without results. */
    sort: GridSortState?,
    answer: SearchInsideAnswer?,
    grid: LazyGridState,
    pose: SearchInsidePose?,
    /** Plain lines above the results, such as copies that were left out. */
    notes: List<String>,
    /** False once the photo that was asked with has left the library: only the way to another one is left. */
    showsSource: Boolean = true,
    /** SELECT-2 (#1187): the app's selection on these results; null turns selecting off. */
    selection: ResultsSelection? = null,
    onPose: (Boolean) -> Unit = {},
    onOpen: (MediaRecord) -> Unit = {},
    onAct: (SearchInsideAct) -> Unit,
    onBack: () -> Unit,
    portrait: @Composable (NativeFaceObservationId?) -> Unit,
    preview: SearchInsidePreview = AppPreview
) {
    val change = if (forFace) SearchInsideAct.CHOOSE_FACE else SearchInsideAct.CHOOSE_PICTURE
    val selecting = selection?.selecting == true
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).testTag("atlas-search-inside-results")) {
        if (answer != null || shown == null) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            val now = answer ?: finding()
            AtlasGalleryHeader(title = if (forFace) "Search by face" else "Search with a picture",
                onBack = onBack, headline = AtlasHeadline.Sub, wrapTitle = true)
            // The place is in the sentence below when nothing was found there.
            if (now.tag != "no-matches") PlaceLine(place.phrase,
                Modifier.padding(horizontal = AtlasSpace.Gutter, vertical = 4.dp))
            if (question != null && now.showsQuestion)
                AskedWith(question, change.takeUnless { it in now.acts || now.busy }, showsSource, onAct, portrait, preview)
            Answer(now, onAct)
        } else AtlasScrollAwayHeader(grid, Modifier.fillMaxSize(), header = {
            // The selection bar lies over the header's bar: under it the page rests at the height it had,
            // so the photos do not move under the finger that started the selection.
            Box(Modifier.background(MaterialTheme.colorScheme.background)) {
                AtlasGalleryHeader(
                    title = "Matches in ${place.phrase}",
                    modifier = Modifier.restsWhileSelecting(selecting, "Matches in ${place.phrase}"),
                    subtitle = shown.records.count { it.isVideo }.let { albumCountWords(shown.records.size - it, it) },
                    onBack = onBack, headline = AtlasHeadline.Sub, wrapTitle = true,
                    orderLine = sort?.let { { PhotosOrderLine(it) } })
                if (selection != null && selecting)
                    ResultsSelectionTopBar(selection,
                        Modifier.atlasHeaderBar(overBar = true).background(MaterialTheme.colorScheme.background))
            }
        }) { top ->
            // The photo in each slot of the grid below; null for a line between them.
            val sections = remember(shown, forFace) { shown.sections(forFace) }
            val asked = question != null
            val posed = pose != null && shown.ranked
            val slots = remember(sections, asked, posed, notes.size) {
                buildList<MediaRecord?> {
                    repeat(listOf(asked, posed).count { it } + notes.size) { add(null) }
                    for (section in sections) {
                        if (section.heading != null) add(null)
                        section.tiles.mapTo(this) { it.record }
                    }
                }
            }
            // As in Find similar: with large text the tiles grow, so "Possible" stays whole beside the check
            // circle and leaves the photo visible.
            val tileMin = 104.dp * LocalDensity.current.fontScale.coerceIn(1f, MAX_TILE_TEXT_SCALE)
            LazyVerticalGrid(
                columns = GridCells.Adaptive(tileMin),
                state = grid,
                modifier = Modifier.fillMaxSize()
                    .gridSelection(grid, selection?.uris, selection?.let { it::select }, slots)
                    .testTag("atlas-search-inside-grid"),
                contentPadding = PaddingValues(start = AtlasSpace.Gutter, end = AtlasSpace.Gutter,
                    top = top + 4.dp, bottom = 16.dp + selectionPillRoom(selection)),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (question != null) wide("question") {
                    AskedWith(question, change, showsSource, onAct, portrait, preview,
                        Modifier.restsWhileSelecting(selecting, change.label))
                }
                // Likeness of the pose ranks, so it has nothing to do in another order.
                if (pose != null && shown.ranked) wide("pose") {
                    Pose(pose, onPose, Modifier.restsWhileSelecting(selecting, "Emphasise pose"))
                }
                notes.forEachIndexed { index, note ->
                    wide("note$index") {
                        Quiet(note, Modifier.padding(vertical = 4.dp).testTag("atlas-search-inside-note-$index"))
                    }
                }
                for (section in sections) {
                    section.heading?.let { words ->
                        wide(words) {
                            Text(words, Modifier.padding(top = 13.dp, bottom = 5.dp).semantics { heading() }
                                .testTag("atlas-search-inside-heading-${section.from}"),
                                style = AtlasQuietState.titleStyle())
                        }
                    }
                    // Positional keys: never a private content URI as a saveable key.
                    items(section.tiles.size, key = { "r${section.from + it}" }) { at ->
                        Tile(section.tiles[at], section.from + at, forFace,
                            unsure = section.heading == null && forFace, selection, onOpen, preview)
                    }
                }
            }
        }
    }
}

private fun LazyGridScope.wide(key: String, content: @Composable () -> Unit) =
    item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }

/** The face or picture that was asked with, and the way to another one. */
@Composable
private fun AskedWith(
    question: SearchInsideQuestion, change: SearchInsideAct?, showsSource: Boolean, onAct: (SearchInsideAct) -> Unit,
    portrait: @Composable (NativeFaceObservationId?) -> Unit, preview: SearchInsidePreview,
    modifier: Modifier = Modifier.padding(horizontal = AtlasSpace.Gutter)
) {
    Row(modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showsSource) Box(Modifier.size(72.dp).clip(RoundedCornerShape(AtlasTokens.Radii.PhotoTile))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .semantics { contentDescription = if (question is SearchInsideQuestion.Face) "The face you chose" else "The picture you chose" }
            .testTag("atlas-search-inside-question"), contentAlignment = Alignment.Center) {
            when (question) {
                is SearchInsideQuestion.Face ->
                    if (question.crop != null) Image(question.crop.asImageBitmap(), null, Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop)
                    else portrait(question.cover)
                is SearchInsideQuestion.Picture ->
                    preview(question.reference.record, Modifier.fillMaxSize(), 256)
            }
        }
        Column(Modifier.weight(1f)) {
            (question as? SearchInsideQuestion.Face)?.name?.let { Text(it, style = AtlasQuietState.titleStyle()) }
            if (change != null) TextLink(change.label, "atlas-search-inside-change") { onAct(change) }
        }
    }
}

@Composable
private fun Answer(answer: SearchInsideAnswer, onAct: (SearchInsideAct) -> Unit) {
    // An answer that is there at once does not flash a loading sphere first.
    var waited by remember(answer.busy) { mutableStateOf(!answer.busy) }
    LaunchedEffect(answer.busy) {
        delay(AtlasQuietState.LoadingQuietMillis)
        waited = true
    }
    if (!waited) return
    Column(Modifier.fillMaxWidth().padding(horizontal = AtlasQuietState.SideMargin, vertical = 40.dp)
        .testTag("atlas-search-inside-${answer.tag}"), horizontalAlignment = Alignment.CenterHorizontally) {
        if (answer.busy) {
            AtlasLoadingArc(null)
            Spacer(Modifier.height(AtlasQuietState.LoadingGap))
        }
        Text(answer.title, Modifier.semantics { heading() }.testTag("atlas-search-inside-title"),
            style = AtlasQuietState.titleStyle(), textAlign = TextAlign.Center)
        answer.reason?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, Modifier.testTag("atlas-search-inside-reason"), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        answer.acts.forEachIndexed { index, act ->
            Spacer(Modifier.height(if (index == 0) AtlasQuietState.ActionGap else 4.dp))
            val tag = "atlas-search-inside-act-${act.name.lowercase()}"
            // One lapis action per page: the first. Leaving a running search is never the thing to do.
            if (index == 0 && !answer.busy) AtlasQuietAction(act.label, { onAct(act) }, tag = tag)
            else TextButton({ onAct(act) }, Modifier.heightIn(min = AtlasSpace.MinimumTarget).testTag(tag)) {
                Text(act.label)
            }
        }
    }
}

@Composable
private fun Pose(pose: SearchInsidePose, onPose: (Boolean) -> Unit, modifier: Modifier) {
    Column(modifier) {
        Row(Modifier.fillMaxWidth().heightIn(min = AtlasSpace.MinimumTarget)
            .toggleable(pose.on, role = Role.Switch, onValueChange = onPose)
            .testTag("atlas-search-inside-pose"), verticalAlignment = Alignment.CenterVertically) {
            Text("Emphasise pose", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Switch(pose.on, onCheckedChange = null)
        }
        pose.words?.let { Quiet(it, Modifier.testTag("atlas-search-inside-pose-words")) }
    }
}

private const val MAX_TILE_TEXT_SCALE = 1.5f

@Composable
private fun Tile(
    tile: SearchInsideTile, index: Int, forFace: Boolean,
    /** Without groups a less certain face says so on its own tile. */
    unsure: Boolean, selection: ResultsSelection?, onOpen: (MediaRecord) -> Unit, preview: SearchInsidePreview
) {
    val moment = tile.frameMs?.let(::formatMomentTime)
    val sureness = when {
        forFace -> if (tile.sure) "Same person" else "Possible match"
        else -> if (tile.sure) "Very similar" else "Related"
    }
    Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(AtlasTokens.Radii.PhotoTile))
        .background(MaterialTheme.colorScheme.surfaceVariant)
        .resultTile(selection, tile.record) { onOpen(tile.record) }
        .semantics {
            contentDescription = "Result ${index + 1}, $sureness, " +
                (if (moment == null) "photo" else "video at $moment") + ", ${tile.record.name}"
        }
        .testTag("atlas-search-inside-result-$index")) {
        // The tile says it all in one go; the picture would read its file name out once more.
        preview(tile.record, Modifier.fillMaxSize().clearAndSetSemantics {}, 256)
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides
            Density(density.density, density.fontScale.coerceAtMost(MAX_TILE_TEXT_SCALE))) {
            if (moment != null) Badge("▶ $moment", Modifier.align(Alignment.BottomEnd))
            // On the right: the check circle of a selection has the left corner on every page.
            if (unsure && !tile.sure) Badge("Possible", Modifier.align(Alignment.TopEnd))
        }
        if (selection?.selecting == true) SelectionCheckCircle(tile.record.uri in selection.uris.orEmpty(),
            Modifier.align(Alignment.TopStart).padding(5.dp))
    }
}

@Composable
private fun Badge(text: String, modifier: Modifier) = Text(text, modifier.padding(4.dp)
    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.7f), RoundedCornerShape(AtlasTokens.Radii.PhotoTile))
    .padding(horizontal = 4.dp), style = MaterialTheme.typography.labelSmall, color = androidx.compose.ui.graphics.Color.White)
