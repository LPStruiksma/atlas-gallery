package nl.atlas.gallery.featurevisual.search

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.GridSortState
import nl.atlas.gallery.KeyboardLeavesForSelection
import nl.atlas.gallery.MediaPreview
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.Quiet
import nl.atlas.gallery.ResultsSelection
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuresearch.AtlasSearch
import nl.atlas.gallery.featuresearch.AtlasSearchScope
import nl.atlas.gallery.featuresearch.ResultBadge
import nl.atlas.gallery.featuresearch.ResultTile
import nl.atlas.gallery.featuresearch.ResultsGrid
import nl.atlas.gallery.featuresearch.ResultsHeading
import nl.atlas.gallery.featuresearch.ResultsLoading
import nl.atlas.gallery.featuresearch.ResultsMessage
import nl.atlas.gallery.featuresearch.ResultsQuestion
import nl.atlas.gallery.featuresearch.SearchResultsPage
import nl.atlas.gallery.featuresearch.resultCount
import nl.atlas.gallery.featuresearch.resultsLine
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.restsWhileSelecting

private const val TITLE = "Similar photos"

/**
 * VS-S2a (#468): results of "find similar". Shows typed states for an index
 * that is not ready, a version mismatch and a revoked grant; else the photo that
 * was asked with, the "emphasise pose" switch and the hits at their real shape
 * under the name of their band (BRAND-V13 #799). A video hit (VS-V2) carries a
 * badge with its best moment's time.
 *
 * Stateless: the host runs [VisualQueryEngine] off the main thread and passes
 * the [state]. [poseEnabled] is the switch; while it is on and the shown result
 * is still the semantic one, the host is re-ranking. [thumbnail] loads a
 * grant-checked preview, or null.
 *
 * SORT-1R (#177): with a [sort] the results have the shared order line. The host orders the
 * [hits] (a [VisualHit] carries no name, date or size); null means that order isn't ready yet.
 */
@Composable
fun VisualSearchResultsScreen(
    state: VisualSearchUiState,
    poseEnabled: Boolean,
    onPoseToggle: (Boolean) -> Unit,
    onOpen: (VisualMedia) -> Unit,
    onBack: () -> Unit,
    thumbnail: suspend (VisualMedia) -> ImageBitmap?,
    modifier: Modifier = Modifier,
    searchQuery: String = "",
    onSearchQueryChange: ((String) -> Unit)? = null,
    onSearchWholeLibrary: (() -> Unit)? = null,
    visibleMedia: Set<VisualMedia>? = null,
    filtering: Boolean = false,
    /** FIND-COMBO: caller-owned album/person chips, shown inside the shared search bar. */
    searchSuggestionsTool: (@Composable () -> Unit)? = null,
    onSearchClosed: () -> Unit = {},
    facetsActive: Boolean = false,
    sort: GridSortState? = null,
    hits: List<VisualHit>? = (state as? VisualSearchUiState.Results)?.result?.hits,
    gridState: LazyGridState = rememberLazyGridState(),
    /** SELECT-2 (#1187): the app's selection on these results; null turns selecting off. */
    selection: ResultsSelection? = null,
    /** The gallery's own row of a hit, which is what a selection holds. */
    recordOf: (VisualMedia) -> MediaRecord? = { null },
    /** The photo that was asked with, as long as it is in the library. */
    asked: MediaRecord? = null,
    /** Why the search ended without results, as the session gave it. */
    reason: String? = null,
    onChooseAnother: (() -> Unit)? = null
) {
    KeyboardLeavesForSelection(selection?.selecting == true)
    val result = (state as? VisualSearchUiState.Results)?.result
    // The route has already filtered this authorized, ranked hit set.
    val shown = remember(result, hits, searchQuery.isBlank(), facetsActive, visibleMedia, filtering, recordOf) {
        if (result == null || filtering) null
        else ShownHits.of(if (searchQuery.isBlank() && !facetsActive) hits
            else hits?.filter { it.media in visibleMedia.orEmpty() }, recordOf)
    }
    // How many there are is known before their order is: without its count the header is a line shorter
    // for that moment, and a tap on the order line then ends beside it.
    val counted = shown?.hits ?: result?.hits?.takeUnless { filtering }
        ?.filter { searchQuery.isBlank() && !facetsActive || it.media in visibleMedia.orEmpty() }
    // Pose emphasis re-ranks by likeness, so it has nothing to do in another order.
    val ranked = sort?.mediaSort == null
    SearchResultsPage(TITLE, "atlas-visual-search-back", onBack, gridState, modifier.testTag("atlas-visual-search"),
        subtitle = resultCount(counted) { it.media.frameMs != null }, folds = shown?.hits?.isNotEmpty() == true,
        waits = result != null && shown == null,
        sort = sort.takeIf { result != null }, selection = selection,
        search = if (onSearchQueryChange == null || result == null) null else {
            {
                AtlasSearch(query = searchQuery, onQueryChange = onSearchQueryChange,
                    onScopeChange = { next ->
                        if (next == AtlasSearchScope.LIBRARY) onSearchWholeLibrary?.invoke()
                    },
                    onClosed = onSearchClosed,
                    chipsActive = facetsActive,
                    suggestionsTool = searchSuggestionsTool)
            }
        }) { top ->
        val pose = if (!ranked || result == null) null else PoseSwitch(poseEnabled, onPoseToggle, result.pose)
        when {
            state == VisualSearchUiState.Loading ->
                ResultsLoading(top, "atlas-visual-search-loading", "Comparing photos…")
            state == VisualSearchUiState.NotIndexed -> ResultsMessage(top, "atlas-visual-search-not-indexed",
                "Your photos are still being prepared for similar-photo search.",
                "Try again once Search by what is in a photo in Settings is up to date.", reason)
            state == VisualSearchUiState.VersionMismatch -> ResultsMessage(top, "atlas-visual-search-version-mismatch",
                "Atlas is looking at your photos again for this version.", "Try again later.", reason)
            state == VisualSearchUiState.Revoked -> ResultsMessage(top, "atlas-visual-search-revoked",
                "Photo access was withdrawn, so nothing is shown.", "Allow access again to search.", reason,
                "Close", onAction = onBack)
            result == null || filtering ->
                ResultsLoading(top, "atlas-visual-scoped-searching", "Searching these results…")
            shown == null -> ResultsLoading(top, "atlas-visual-search-sorting", "Sorting your results…")
            shown.hits.isEmpty() && hits?.isEmpty() == false ->
                ResultsMessage(top, "atlas-visual-search-none", "No results in this search")
            shown.hits.isEmpty() -> ResultsMessage(top, "atlas-visual-search-empty", "No similar photos found.",
                action = "Choose another photo".takeIf { onChooseAnother != null }, onAction = onChooseAnother ?: {},
                above = {
                    Column(Modifier.padding(horizontal = AtlasSpace.Gutter)) {
                        if (asked != null) Question(asked, null, false)
                        Copies(result.nearDuplicates)
                    }
                })
            else -> Hits(top, shown, ranked, pose, asked, result.nearDuplicates, gridState, selection, onOpen, thumbnail)
        }
    }
}

/** The hits on this page in its order, with the gallery's own row of each. */
private class ShownHits(val hits: List<VisualHit>, val photos: List<MediaRecord?>) {
    /** How many "Very similar" ones come first; -1 where a pose order mixes them with the rest. */
    val strong = hits.count { it.band == VisualMatchBand.STRONG }
        .let { all -> if (hits.take(all).all { it.band == VisualMatchBand.STRONG }) all else -1 }
    val strongPhotos = photos.take(strong.coerceAtLeast(0))
    val relatedPhotos = photos.drop(strong.coerceAtLeast(0))

    companion object {
        fun of(hits: List<VisualHit>?, recordOf: (VisualMedia) -> MediaRecord?) =
            hits?.let { all -> ShownHits(all, all.map { recordOf(it.media) }) }
    }
}

private class PoseSwitch(val on: Boolean, val onChange: (Boolean) -> Unit, private val state: VisualPoseState) {
    /** What the switch did, when that is not simply the new order: the tag of the line, and its words. */
    val says: Pair<String, String>? get() = if (!on) null else when (state) {
        VisualPoseState.OFF -> "running" to "Matching body poses…"
        VisualPoseState.NO_BODY -> "no-body" to "No body found in this photo, so the order is unchanged."
        VisualPoseState.UNAVAILABLE -> "unavailable" to "Pose matching is unavailable, so the order is unchanged."
        VisualPoseState.APPLIED -> null
    }
}

@Composable
private fun Hits(
    top: Dp, shown: ShownHits, ranked: Boolean, pose: PoseSwitch?, asked: MediaRecord?, copies: Int,
    gridState: LazyGridState, selection: ResultsSelection?, onOpen: (VisualMedia) -> Unit,
    thumbnail: suspend (VisualMedia) -> ImageBitmap?
) {
    val grouped = ranked && shown.strong >= 0
    val question = asked != null || pose != null
    // The photo in each slot of the grid below; null for a line between them.
    val slots = remember(question, copies > 0, grouped, shown) {
        buildList<MediaRecord?> {
            if (question) add(null)
            if (copies > 0) add(null)
            for (group in if (grouped) listOf(shown.strongPhotos, shown.relatedPhotos) else listOf(shown.photos))
                if (group.isNotEmpty()) {
                    if (grouped) add(null)
                    addAll(group)
                }
        }
    }
    ResultsGrid(top, gridState, selection, slots, "atlas-visual-search-grid") { tilesOf ->
        fun group(band: VisualMatchBand?, photos: List<MediaRecord?>, from: Int) {
            if (photos.isEmpty()) return
            if (band != null) "atlas-visual-search-${band.name.lowercase()}-header".let { tag ->
                resultsLine(tag) { ResultsHeading(bandLabel(band), photos.size, tag) }
            }
            with(tilesOf(photos)) {
                // Positional keys: never a private content URI as a saveable key.
                tiles({ "r${from + it}" }) { at, size ->
                    HitTile(from + at, shown.hits[from + at], size, saysStrong = band == null, onOpen, thumbnail,
                        selection, photos[at])
                }
            }
        }
        if (question) resultsLine("question") {
            Question(asked, pose, selection?.selecting == true)
        }
        if (copies > 0) resultsLine("copies") { Copies(copies) }
        if (grouped) {
            group(VisualMatchBand.STRONG, shown.strongPhotos, 0)
            group(VisualMatchBand.RELATED, shown.relatedPhotos, shown.strong)
        } else group(null, shown.photos, 0)
    }
}

/** The photo that was asked with, and beside it the switch that ranks by its pose. */
@Composable
private fun Question(asked: MediaRecord?, pose: PoseSwitch?, selecting: Boolean) =
    ResultsQuestion(ASKED, asked?.let { photo ->
        { MediaPreview(photo, Modifier.fillMaxSize().clearAndSetSemantics {}, ContentScale.Crop, 256) }
    }, Modifier.restsWhileSelecting(selecting, if (pose == null) ASKED else "Emphasise pose")) {
        if (pose == null) Text(ASKED, style = MaterialTheme.typography.bodyLarge) else {
            Row(Modifier.fillMaxWidth().heightIn(min = AtlasSpace.MinimumTarget)
                .toggleable(pose.on, role = Role.Switch, onValueChange = pose.onChange)
                .testTag("atlas-visual-search-pose-toggle"), verticalAlignment = Alignment.CenterVertically) {
                Text("Emphasise pose", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Switch(pose.on, onCheckedChange = null)
            }
            pose.says?.let { (tag, words) -> Quiet(words, Modifier.testTag("atlas-visual-search-pose-$tag")) }
        }
    }

/** Near copies of the photo itself are not results: how many there are is said once. */
@Composable
private fun Copies(count: Int) {
    if (count > 0) Quiet(if (count == 1) "1 copy of this photo is left out." else "$count copies of this photo are left out.",
        Modifier.padding(vertical = 4.dp).testTag("atlas-visual-search-duplicates"))
}

@Composable
private fun HitTile(
    index: Int,
    hit: VisualHit,
    modifier: Modifier,
    /** Without groups a very similar photo says so itself. */
    saysStrong: Boolean,
    onOpen: (VisualMedia) -> Unit,
    thumbnail: suspend (VisualMedia) -> ImageBitmap?,
    selection: ResultsSelection?,
    record: MediaRecord?
) {
    val image by produceState<ImageBitmap?>(null, hit.media) { value = thumbnail(hit.media) }
    val moment = hit.frameMs?.let(::formatMomentTime)
    ResultTile(selection, record,
        "Result ${index + 1}, ${bandLabel(hit.band)}" + if (moment == null) "" else ", video at $moment",
        modifier.testTag("atlas-visual-hit-$index"), { onOpen(hit.media) },
        badges = {
            // VS-V2: a video hit shows its best moment's time; opening passes hit.media (with
            // frame_ms) so the viewer can seek there (VS-S2b).
            if (moment != null) ResultBadge("▶ $moment" + if (hit.secondary.isEmpty()) "" else "  +${hit.secondary.size}",
                Modifier.align(Alignment.BottomEnd).testTag("atlas-visual-hit-$index-video"))
            // On the right: the check circle of a selection has the left corner on every page.
            if (saysStrong && hit.band == VisualMatchBand.STRONG) ResultBadge(bandLabel(hit.band),
                Modifier.align(Alignment.TopEnd).testTag("atlas-visual-hit-$index-strong"))
        }) { fill -> image?.let { Image(it, null, fill, contentScale = ContentScale.Crop) } }
}

private fun bandLabel(band: VisualMatchBand): String = when (band) {
    VisualMatchBand.STRONG -> "Very similar"
    VisualMatchBand.RELATED -> "Related"
}

private const val ASKED = "The photo you chose"
