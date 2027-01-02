package nl.atlas.gallery.featuregrid

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featureorganization.SelectionCheckCircle
import nl.atlas.gallery.featureorganization.groupFullySelected
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * FLOW-1 (#711): one grid level drawn as a still picture for the two-layer
 * pinch (Samsung GRID:G6, "fake view holders" for the layout being entered).
 *
 * It draws exactly what the LazyGrid of that level would draw at rest for the
 * given visible [cells]: rounded tiles on the surface colour, the photo
 * centre-cropped from whatever size the memory cache already holds, the
 * video mark, and date headers. It never requests a decode (GRID:G7). The
 * caller scales, moves and fades it with a graphicsLayer, so a gesture frame
 * redraws nothing here: the drawing is recorded once per set of cells.
 *
 * While selecting, the check circles are the picture of the [SelectionCheckCircle]
 * composable the grid uses, so a selection restyle reaches both layers.
 */
@Composable
internal fun PinchCrossLayer(
    cells: List<CrossCell>,
    /** The photo a cell's slot shows (null for a header or an out-of-range slot). */
    mediaAt: (slotIndex: Int) -> MediaRecord?,
    /** The date header a cell's slot shows, if any (plain grids have none). */
    headerAt: (slotIndex: Int) -> CrossHeader?,
    candidatePixels: IntArray,
    selectedMediaUris: Set<String>?,
    selecting: Boolean,
    modifier: Modifier = Modifier,
    /** The numbers of an ordered choice; null shows a tick. */
    pickNumbers: Map<String, Int>? = null,
    /** The pinch/settle position; read only while a photo cell still lacks its bitmap (#1442). */
    motion: () -> Float = { 0f },
    /** URI of catalogue item i, for a header's "whole group selected" circle. */
    mediaUriAt: ((mediaIndex: Int) -> String?)? = null,
    /** #2028: the page's margin, for the ledes of day rows ([CrossHeader.lede]). */
    ledeInsetPx: Int = 0,
    /** Corner of a photo: the day rows' are a little rounder. */
    cornerDp: Float = 3f,
    /** #2028: the height on a photo (0..1) its crop keeps in the middle; null crops the centre. */
    focusOf: (MediaRecord) -> Float? = { null },
    /**
     * #1912: photos and date headings are layers of their own, so headings can
     * fade by themselves (never twice on screen) while the photos' picture is
     * drawn once and only moved after that.
     */
    photoLayer: Modifier = Modifier,
    headingLayer: Modifier = Modifier
) {
    val context = LocalContext.current
    val epoch = LocalGalleryPublicationEpoch.current
    val density = LocalDensity.current
    val surface = MaterialTheme.colorScheme.surfaceVariant
    val headerStyle = MaterialTheme.typography.titleSmall.merge(color = LocalContentColor.current)
    val detailStyle = MaterialTheme.typography.bodySmall.merge(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val measurer = rememberTextMeasurer(cacheSize = 32)
    val lookup = remember(mediaAt, epoch, candidatePixels) { { cell: CrossCell ->
        if (cell.header) null
        else mediaAt(cell.slotIndex)
            ?.let { cachedGridTileBitmap(context, it, epoch, candidatePixels)?.asImageBitmap() }
    } }
    var bitmaps: List<ImageBitmap?> by remember(cells, lookup) {
        mutableStateOf(PinchCrossTiming.measure("bitmaps") { cells.map(lookup) })
    }
    // #1442: the grid underneath decodes its new level while the settle runs.
    // A tile that reaches the memory cache after the lookup above must reach
    // this layer too, or the layer draws an empty tile on its last frame and
    // the real grid opens with the photo (a blink). While a photo cell is
    // missing, every pinch or settle step ([motion]) re-checks only those
    // cells, memory cache only. It adds no frames of its own: a held pinch
    // does no work, and the layer stays idle for Compose tests.
    val wanted = remember(cells, mediaAt) { { i: Int -> !cells[i].header && mediaAt(cells[i].slotIndex) != null } }
    val missing = remember(bitmaps, wanted) { missingTileIndices(bitmaps, wanted).isNotEmpty() }
    if (missing) {
        motion()
        SideEffect {
            PinchCrossTiming.measure("bitmaps") {
                fillMissingTiles(bitmaps, wanted) { lookup(cells[it]) }
            }?.let { bitmaps = it }
        }
    }
    val cornerPx = with(density) { cornerDp.dp.toPx() }
    val headerStartPx = with(density) { (if (selecting) 36.dp else 8.dp).toPx() }
    Box(modifier.testTag("atlas-pinch-cross-layer")) {
        Box(Modifier.fillMaxSize().then(photoLayer)) {
            Canvas(Modifier.fillMaxSize()) { PinchCrossTiming.measure("draw") {
                val path = Path()
                cells.forEachIndexed { i, cell ->
                    if (cell.header) return@forEachIndexed
                    val topLeft = Offset(cell.left.toFloat(), cell.top.toFloat())
                    val size = Size(cell.width.toFloat(), cell.height.toFloat())
                    val corner = CornerRadius(cornerPx, cornerPx)
                    if (cornerPx > 0f) drawRoundRect(surface, topLeft, size, corner)
                    else drawRect(surface, topLeft, size)
                    val image = bitmaps.getOrNull(i)
                    if (image != null && image.width > 0 && image.height > 0) {
                        // ContentScale.Crop: fill the cell, crop the centre.
                        val scale = max(size.width / image.width, size.height / image.height)
                        val srcW = (size.width / scale).roundToInt().coerceIn(1, image.width)
                        val srcH = (size.height / scale).roundToInt().coerceIn(1, image.height)
                        val focusY = mediaAt(cell.slotIndex)?.let(focusOf)
                        val srcTop = if (focusY == null) (image.height - srcH) / 2 else heroCropTop(image.height, srcH, focusY)
                        fun photo() = drawImage(image,
                            srcOffset = IntOffset((image.width - srcW) / 2, srcTop),
                            srcSize = IntSize(srcW, srcH),
                            dstOffset = IntOffset(cell.left, cell.top),
                            dstSize = IntSize(cell.width, cell.height))
                        if (cornerPx > 0f) {
                            path.reset()
                            path.addRoundRect(RoundRect(topLeft.x, topLeft.y, topLeft.x + size.width,
                                topLeft.y + size.height, corner))
                            clipPath(path) { photo() }
                        } else photo()
                    }
                    val media = mediaAt(cell.slotIndex)
                    if (media?.isVideo == true && videoMarkFits(size.width, size.height)) {
                        drawVideoMark(tileRight = (cell.left + cell.width).toFloat(),
                            tileBottom = (cell.top + cell.height).toFloat())
                    }
                }
            } }
            if (selecting) PhotoCheckCircles(cells, mediaAt, selectedMediaUris.orEmpty(), pickNumbers)
        }
        val headings = remember(cells) { cells.filter { it.header } }
        if (headings.isNotEmpty()) Box(Modifier.fillMaxSize().then(headingLayer)) {
            Canvas(Modifier.fillMaxSize()) { PinchCrossTiming.measure("draw") {
                for (cell in headings) {
                    val header = headerAt(cell.slotIndex)?.takeIf { it.lede == null } ?: continue
                    val detail = header.detail?.let { measurer.measure(it, detailStyle, maxLines = 1) }
                    // As the grid has them: a long name ends in dots before the number.
                    val gaps = if (detail == null) 0f else 24.dp.toPx() + detail.size.width
                    val layout = if (detail == null) measurer.measure(header.label, headerStyle, maxLines = 1)
                        else measurer.measure(header.label, headerStyle, TextOverflow.Ellipsis, maxLines = 1, constraints =
                            Constraints(maxWidth = (cell.width - headerStartPx - gaps).toInt().coerceAtLeast(0)))
                    fun middle(text: TextLayoutResult) = cell.top + (cell.height - text.size.height) / 2f
                    drawText(layout, topLeft = Offset(cell.left + headerStartPx, middle(layout)))
                    if (detail != null) drawText(detail, topLeft =
                        Offset(cell.left + headerStartPx + layout.size.width + 8.dp.toPx(), middle(detail)))
                }
            } }
            for (cell in headings) key(cell.slotIndex) {
                val header = headerAt(cell.slotIndex)
                header?.lede?.let { lede ->
                    // The rows' own lede, so nothing jumps when the rows take over from this picture.
                    DayLede(lede, with(density) { cell.height.toDp() }, with(density) { ledeInsetPx.toDp() },
                        selected = if (!selecting) null else groupFullySelected(header.firstMediaIndex,
                            header.mediaCount, selectedMediaUris.orEmpty()) { mediaUriAt?.invoke(it) },
                        Modifier.offset { IntOffset(cell.left, cell.top) }.clearAndSetSemantics { })
                }
            }
            if (selecting) {
                val selected = selectedMediaUris.orEmpty()
                val headerCirclePx = with(density) { 8.dp.roundToPx() }
                headings.forEach { cell ->
                    val header = headerAt(cell.slotIndex)?.takeIf { it.lede == null } ?: return@forEach
                    val checked = groupFullySelected(header.firstMediaIndex, header.mediaCount,
                        selected) { mediaUriAt?.invoke(it) }
                    Box(Modifier.offset { IntOffset(cell.left + headerCirclePx, cell.top) }
                        .padding(top = with(density) { ((cell.height - 20.dp.roundToPx()) / 2)
                            .coerceAtLeast(0).toDp() })) {
                        SelectionCheckCircle(checked, size = 20, onPage = true)
                    }
                }
            }
        }
    }
}

/**
 * The grid's own check circle on every photo of a layer. The year shows about 1,700 photos, and a
 * circle composed for each made the pinch's first frame wait: one empty and one checked circle are
 * composed, and their picture is drawn at every photo. An ordered choice has one more per number.
 */
@Composable
private fun PhotoCheckCircles(cells: List<CrossCell>, mediaAt: (slotIndex: Int) -> MediaRecord?, selected: Set<String>,
                              numbers: Map<String, Int>?) {
    val checked = remember(cells, mediaAt, selected) {
        cells.map { cell -> if (cell.header) null else mediaAt(cell.slotIndex)?.let { it.uri in selected } }
    }
    val numberAt = remember(cells, mediaAt, selected, numbers) {
        if (numbers.isNullOrEmpty()) emptyMap() else buildMap {
            cells.forEachIndexed { i, _ -> if (checked[i] == true)
                mediaAt(cells[i].slotIndex)?.let { numbers[it.uri] }?.let { put(i, it) } }
        }
    }
    val numbered = HashMap<Int, GraphicsLayer>()
    for (number in numberAt.values.toSortedSet()) key(number) {
        val layer = rememberGraphicsLayer()
        SelectionCheckCircle(true, Modifier.drawnInto(layer), order = number)
        numbered[number] = layer
    }
    val empty = rememberGraphicsLayer()
    val full = rememberGraphicsLayer()
    if (false in checked) SelectionCheckCircle(false, Modifier.drawnInto(empty))
    if (true in checked) SelectionCheckCircle(true, Modifier.drawnInto(full))
    Canvas(Modifier.fillMaxSize()) { PinchCrossTiming.measure("draw") {
        val inset = 5.dp.toPx()
        cells.forEachIndexed { i, cell ->
            val circle = when (checked[i]) { null -> return@forEachIndexed; true -> numbered[numberAt[i]] ?: full; false -> empty }
            translate(cell.left + inset, cell.top + inset) { drawLayer(circle) }
        }
    } }
}

/** Draws only into [layer], not on the screen. */
private fun Modifier.drawnInto(layer: GraphicsLayer) = drawWithContent {
    layer.record { this@drawWithContent.drawContent() }
}

/** #1912: what a pinch layer needs of a date heading, from the square timeline or the day rows. */
internal data class CrossHeader(
    val label: String, val firstMediaIndex: Int, val mediaCount: Int, val detail: String? = null,
    /** #2028: a day row's heading is a lede; the squares' is [label] in one line. */
    val lede: DayLedeText? = null
)

internal fun TimelineSlot.Header.toCrossHeader(): CrossHeader = CrossHeader(label, firstMediaIndex, mediaCount, detail)

/** #1442: indices of [current] that [wanted] says should show a photo and have none yet. */
internal fun <T : Any> missingTileIndices(current: List<T?>, wanted: (Int) -> Boolean): List<Int> =
    current.indices.filter { current[it] == null && wanted(it) }

/**
 * #1442: [current] with every missing wanted tile that [lookup] now finds
 * filled in, or null when none was found (nothing to redraw).
 */
internal fun <T : Any> fillMissingTiles(
    current: List<T?>, wanted: (Int) -> Boolean, lookup: (Int) -> T?
): List<T?>? {
    var next: MutableList<T?>? = null
    for (i in missingTileIndices(current, wanted)) {
        val found = lookup(i) ?: continue
        (next ?: current.toMutableList().also { next = it })[i] = found
    }
    return next
}
