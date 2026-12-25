package nl.atlas.gallery.featuresearch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.IdentityHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.atlas.gallery.CatalogSourceKey
import nl.atlas.gallery.GridSortState
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.PhotosOrderLine
import nl.atlas.gallery.ResultsSelection
import nl.atlas.gallery.ResultsSelectionTopBar
import nl.atlas.gallery.featurecollections.albumCountWords
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasGalleryLoading
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasQuietAction
import nl.atlas.gallery.featuredesign.AtlasQuietState
import nl.atlas.gallery.featuredesign.AtlasScrollAwayHeader
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuregrid.DAY_LARGE_ROW_DP
import nl.atlas.gallery.featuregrid.RATIO_GAP_DP
import nl.atlas.gallery.featuregrid.RatioLayoutOptions
import nl.atlas.gallery.featuregrid.RatioMedia
import nl.atlas.gallery.featuregrid.gridSelection
import nl.atlas.gallery.featuregrid.planRatioRows
import nl.atlas.gallery.displayAspectRatioOrNull
import nl.atlas.gallery.featureorganization.SelectionCheckCircle
import nl.atlas.gallery.restsWhileSelecting
import nl.atlas.gallery.resultTile
import nl.atlas.gallery.selectionPillRoom

/**
 * BRAND-V13 (#799): the page of Search by face and Similar photos, in the look of the matches inside
 * one page (#181): the headline with the count and the order line, which fold away over the photos.
 */
@Composable
internal fun SearchResultsPage(
    title: String,
    backTag: String,
    onBack: () -> Unit,
    grid: LazyGridState,
    modifier: Modifier = Modifier,
    /** The quiet line under the title: how many photos and videos there are ([resultCount]). */
    subtitle: String? = null,
    /** False while the page shows something else than its photos: the headline is open then. */
    folds: Boolean = true,
    /** True while the photos are sorted or searched again: the page keeps the height it had, and so their place. */
    waits: Boolean = false,
    sort: GridSortState? = null,
    selection: ResultsSelection? = null,
    search: (@Composable () -> Unit)? = null,
    content: @Composable (top: Dp) -> Unit
) {
    val selecting = selection?.selecting == true
    val order: (@Composable () -> Unit)? = sort?.let { { PhotosOrderLine(it) } }
    // Without its photos the page may still have a [grid] that was left scrolled: nothing folds then.
    val still = remember { LazyGridState() }
    AtlasScrollAwayHeader(if (folds || waits) grid else still, modifier.fillMaxSize(), pinned = waits, header = {
        // The selection bar lies over the header's bar: under it the page rests at the height it had,
        // so the photos do not move under the finger that started the selection.
        Box(Modifier.background(MaterialTheme.colorScheme.background)) {
            AtlasGalleryHeader(title, Modifier.restsWhileSelecting(selecting, title),
                subtitle = subtitle,
                onBack = onBack, backTag = backTag, headline = AtlasHeadline.Sub, wrapTitle = true,
                orderLine = order, searchOrderLine = order) { search?.invoke() }
            if (selection != null && selecting)
                ResultsSelectionTopBar(selection, Modifier.background(MaterialTheme.colorScheme.background))
        }
    }, content = content)
}

/** "12 photos, 2 videos"; null when there is nothing to count. */
internal fun <T> resultCount(results: List<T>?, isVideo: (T) -> Boolean): String? =
    results?.takeIf { it.isNotEmpty() }?.let { all -> all.count(isVideo).let { albumCountWords(all.size - it, it) } }

/** What a results page says when it has no photos to show, and the one thing to do about it. */
@Composable
internal fun ResultsMessage(
    top: Dp, tag: String, title: String, words: String? = null,
    /** The exact cause as the search itself gave it. */
    reason: String? = null,
    action: String? = null, actionTag: String = "$tag-action", onAction: () -> Unit = {},
    above: (@Composable () -> Unit)? = null
) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val quiet = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center)
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(top = top + 4.dp)) {
        above?.invoke()
        Column(Modifier.fillMaxWidth().weight(1f, fill = false)
            .padding(horizontal = AtlasQuietState.SideMargin, vertical = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, Modifier.semantics { heading() }.testTag(tag), textAlign = TextAlign.Center,
                style = AtlasQuietState.titleStyle())
            for ((line, lineTag) in listOf(words to "$tag-words", reason to "$tag-reason")) if (line != null) {
                Spacer(Modifier.height(6.dp))
                Text(line, Modifier.testTag(lineTag), style = quiet)
            }
            if (action != null) {
                Spacer(Modifier.height(AtlasQuietState.ActionGap))
                AtlasQuietAction(action, onAction, tag = actionTag)
            }
        }
    }
}

/** A search at work, under the page's headline. */
@Composable
internal fun ResultsLoading(top: Dp, tag: String, line: String) =
    Box(Modifier.fillMaxSize().padding(top = top).testTag(tag)) { AtlasGalleryLoading(line, bottomInset = 0.dp) }

/** The photo or face that was asked with, and what belongs [beside] it. */
@Composable
internal fun ResultsQuestion(
    description: String, picture: (@Composable () -> Unit)?, modifier: Modifier = Modifier,
    beside: @Composable ColumnScope.() -> Unit
) = Row(modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    if (picture != null) Box(Modifier.size(72.dp).clip(ResultCorner)
        .background(MaterialTheme.colorScheme.surfaceVariant)
        .semantics { contentDescription = description }.testTag("atlas-results-question")) { picture() }
    Column(Modifier.weight(1f), content = beside)
}

/** A group of results: its name, and how many there are on the same line. */
@Composable
internal fun ResultsHeading(words: String, count: Int, tag: String) {
    val quiet = SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Normal)
    Text(buildAnnotatedString {
        append(words)
        withStyle(quiet) { append("  %,d".format(count)) }
    }, Modifier.padding(top = 13.dp, bottom = 5.dp)
        .semantics { heading(); contentDescription = "$words, ${if (count == 1) "1 result" else "%,d results".format(count)}" }
        .testTag(tag), style = AtlasQuietState.titleStyle())
}

/**
 * Words on a photo: white on a dark ground in both themes, and at most half as large again as normal.
 * On a narrow photo two words stand on two lines.
 */
@Composable
internal fun ResultBadge(words: String, modifier: Modifier) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides
        Density(density.density, density.fontScale.coerceAtMost(MAX_TILE_TEXT_SCALE))) {
        Text(words, modifier.padding(4.dp)
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.7f), ResultCorner)
            .padding(horizontal = 4.dp), color = Color.White, maxLines = 2, textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelSmall)
    }
}

/**
 * One result: a tap opens it, or chooses it while selecting. [description] says all there is to it, so
 * [picture] itself stays silent.
 */
@Composable
internal fun ResultTile(
    selection: ResultsSelection?, record: MediaRecord?, description: String, modifier: Modifier, onOpen: () -> Unit,
    badges: @Composable BoxScope.() -> Unit = {}, picture: @Composable (Modifier) -> Unit
) = Box(modifier.clip(ResultCorner).background(MaterialTheme.colorScheme.surfaceVariant)
    .resultTile(selection, record, onOpen).semantics { contentDescription = description }) {
    picture(Modifier.fillMaxSize().clearAndSetSemantics {})
    badges()
    if (selection?.selecting == true) SelectionCheckCircle(record?.uri in selection.uris.orEmpty(),
        Modifier.align(Alignment.TopStart).padding(5.dp))
}

internal val ResultCorner = RoundedCornerShape(AtlasTokens.Radii.PhotoTile)

/** A line in the grid of results that holds no photo. */
internal fun LazyGridScope.resultsLine(key: String, content: @Composable () -> Unit) =
    item(key = key, span = { GridItemSpan(maxLineSpan) }, contentType = "line") { content() }

/** [resultsLine]s and [ResultTiles] in the results' own grid; [slots] has the photo in each, null for a line. */
@Composable
internal fun ResultsGrid(
    top: Dp, state: LazyGridState, selection: ResultsSelection?, slots: List<MediaRecord?>, tag: String,
    content: LazyGridScope.(tilesOf: (List<MediaRecord?>) -> ResultTiles) -> Unit
) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val density = LocalDensity.current
    val room = constraints.maxWidth - 2 * with(density) { AtlasSpace.Gutter.roundToPx() }
    val gap = with(density) { RATIO_GAP_DP.dp.roundToPx() }
    val row = with(density) { (DAY_LARGE_ROW_DP * fontScale.coerceIn(1f, MAX_TILE_TEXT_SCALE)).dp.roundToPx() }
    // By list, not by what is in it: a list of results can be thousands of photos long.
    val planned = remember(room, gap, row, slots) { IdentityHashMap<List<MediaRecord?>, ResultTiles>() }
    LazyVerticalGrid(
        columns = EachPixel,
        state = state,
        modifier = Modifier.fillMaxSize()
            .gridSelection(state, selection?.uris, selection?.let { it::select }, slots).testTag(tag),
        contentPadding = PaddingValues(start = AtlasSpace.Gutter, end = AtlasSpace.Gutter,
            top = top + 4.dp, bottom = 16.dp + selectionPillRoom(selection)),
        verticalArrangement = Arrangement.spacedBy(RATIO_GAP_DP.dp)
    ) { content { photos -> planned.getOrPut(photos) { ResultTiles.of(photos, room, gap, row) } } }
}

/**
 * Results at their real shape, in rows as high as the large day rows of Pictures; the last row is not
 * stretched. In a grid with a column for [EachPixel] a photo spans as many columns as it is wide.
 */
internal class ResultTiles private constructor(private val spans: IntArray, private val sizes: IntArray) {
    /** The tiles, each at its place in the row: [tile] gets the modifier that gives it its size. */
    fun LazyGridScope.tiles(key: (Int) -> Any, tile: @Composable (index: Int, size: Modifier) -> Unit) =
        items(spans.size, key, span = { GridItemSpan(spans[it].coerceIn(1, maxLineSpan)) }, contentType = { "photo" }) {
            tile(it, Modifier.layout { photo, room ->
                val drawn = photo.measure(Constraints.fixed(sizes[2 * it], sizes[2 * it + 1]))
                layout(room.maxWidth, drawn.height) { drawn.placeRelative(0, 0) }
            })
        }

    companion object {
        /** A narrower or wider photo loses a little at its sides: a finger and the check circle still fit on it. */
        private val SHAPES = .5f..4f

        fun of(photos: List<MediaRecord?>, room: Int, gap: Int, row: Int): ResultTiles {
            val spans = IntArray(photos.size)
            val sizes = IntArray(2 * photos.size)
            val plan = planRatioRows(photos.mapIndexed { index, photo ->
                RatioMedia("$index", photo?.displayAspectRatioOrNull()?.coerceIn(SHAPES))
            }, RatioLayoutOptions(viewportWidthPx = room, viewportHeightPx = room, horizontalInsetPx = 0,
                gapPx = gap, targetRowHeightPx = row, maxRowHeightPx = row * 8 / 5))
            for (line in plan.rows) for (at in 0 until line.mediaCount) {
                val index = line.firstMediaIndex + at
                val width = line.cellWidthsPx[at]
                spans[index] = if (at == line.mediaCount - 1) width else width + gap
                sizes[2 * index] = width
                sizes[2 * index + 1] = line.heightPx
            }
            return ResultTiles(spans, sizes)
        }
    }
}

private object EachPixel : GridCells {
    override fun Density.calculateCrossAxisCellSizes(availableSize: Int, spacing: Int) = List(availableSize) { 1 }
}

/** The words on a photo grow with the text size up to here, and the photos with them. */
private const val MAX_TILE_TEXT_SCALE = 1.5f

/** True once [source], the photo that was asked with, is no longer in [library]: it is not shown again then. */
@Composable
internal fun rememberSourceLeft(source: MediaRecord?, library: List<MediaRecord>): State<Boolean> =
    produceState(false, source, CatalogSourceKey(library)) {
        value = source != null && library.isNotEmpty() &&
            withContext(Dispatchers.Default) { library.none { it.hasSameUri(source) } }
    }
