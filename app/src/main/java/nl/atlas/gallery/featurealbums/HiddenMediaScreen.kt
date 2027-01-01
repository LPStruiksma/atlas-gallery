package nl.atlas.gallery.featurealbums

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import nl.atlas.gallery.GridSort
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.MediaSort
import nl.atlas.gallery.PhotosOrderLine
import nl.atlas.gallery.asSelection
import nl.atlas.gallery.order
import nl.atlas.gallery.rememberGridSort
import nl.atlas.gallery.standardMediaSortOptions
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasGalleryLoading
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuredesign.atlasGroupTitleStyle
import nl.atlas.gallery.featuredesign.LocalAtlasBottomChrome
import nl.atlas.gallery.featuredesign.CollectionPageRow
import nl.atlas.gallery.featuredesign.aboveResultCards
import nl.atlas.gallery.featuredesign.atlasRuleColor
import nl.atlas.gallery.featureorganization.SelectionCheckCircle

/** SORT-1R (#177): Pictures' five keys. The host lists the newest first, which stays the default. */
internal val hiddenSort = GridSort("hidden", standardMediaSortOptions, MediaSort.default.asSelection())

/** Something else that is hidden and has a page of its own: its name, how many, and the way there. */
internal data class HiddenPlace(val name: String, val count: Int?, val tag: String, val onOpen: () -> Unit)

/**
 * HIDE-1 (#585): the Hidden collection. Entered in one tap from the Hidden row of Collections,
 * no authentication and no warning screen; a hidden item is only a stored key,
 * other apps still see the file. A long press starts selection; Unhide is direct.
 * Tapping a photo outside selection opens the viewer, where More offers Unhide.
 * [items] is the inverse of the shared Hidden filter, never an ordinary list.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HiddenMediaScreen(
    items: List<MediaRecord>?,
    onOpen: (MediaRecord) -> Unit,
    /** [onDone] gets true once the durable write committed; false keeps the selection. */
    onUnhide: (List<MediaRecord>, onDone: (Boolean) -> Unit) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /**
     * SORT-1R (#177): opens a photo in the viewer on the list as the grid shows it. The screen
     * can only be sorted when the host passes this: [onOpen] opens the host's own list, and the
     * viewer would then page in another order than the grid.
     */
    onOpenIn: ((List<MediaRecord>, MediaRecord) -> Unit)? = null,
    /** The host's, so the place outlives the viewer ([rememberHiddenGrid]). Never one that is saved. */
    gridState: LazyStaggeredGridState = remember { LazyStaggeredGridState() },
    /** #1221: who is hidden or ignored, above the photos; only what there is. */
    places: List<HiddenPlace> = emptyList(),
    /** #1227: the hidden albums, the first [HIDDEN_ALBUM_ROWS] as rows; the rest is on Hide albums. */
    albums: List<AlbumSummary> = emptyList(),
    onShowAlbum: (AlbumSummary) -> Unit = {},
    tileRenderer: (@Composable (MediaRecord, Modifier) -> Unit)? = null
) {
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var submitting by remember { mutableStateOf(false) }
    val selecting = selected.isNotEmpty()
    val sort = rememberGridSort(hiddenSort)
    val order = if (onOpenIn == null) null
        else sort.order(items.orEmpty(), toTop = gridState::showFromTop) { it }
    val shown = if (onOpenIn == null) items else order?.items
    // Back leaves selection first, then the screen.
    BackHandler { if (selecting) selected = emptySet() else onClose() }
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
        .testTag("atlas-hidden")) {
        AtlasGalleryHeader(
            title = if (selecting) "${selected.size} selected" else "Hidden",
            headline = AtlasHeadline.Sub,
            orderLine = if (onOpenIn != null && !selecting && !items.isNullOrEmpty())
                ({ PhotosOrderLine(sort) }) else null,
            onBack = { if (selecting) selected = emptySet() else onClose() })
        // Without photos the rows stand alone; with photos they are the head of the grid.
        val rows: @Composable (Modifier) -> Unit = { HiddenRows(albums, onShowAlbum, places, tileRenderer, it) }
        val hasRows = places.isNotEmpty() || albums.isNotEmpty()
        if (items.isNullOrEmpty() && hasRows) rows(Modifier.padding(horizontal = AtlasSpace.Gutter))
        when {
            items == null -> AtlasGalleryLoading("Loading hidden items…", bottomInset = 0.dp)
            items.isEmpty() -> Column(
                Modifier.fillMaxSize().padding(AtlasSpace.Gutter),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("No hidden photos or videos.", textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.testTag("atlas-hidden-empty"))
            }
            shown == null -> AtlasGalleryLoading("Loading hidden items…", bottomInset = 0.dp)
            else -> {
                // #2200: this page draws under the bar, so what ends it stays above the bar and
                // above a result card: the last row, or the Unhide row while selecting.
                val overBar = PaddingValues(bottom = 8.dp + LocalAtlasBottomChrome.current).aboveResultCards()
                // Real shapes (the approved brief): three columns, each tile at its own
                // aspect ratio, never a square crop.
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(3),
                    state = gridState,
                    contentPadding = if (selecting) PaddingValues(bottom = 8.dp) else overBar,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalItemSpacing = 2.dp,
                    modifier = Modifier.weight(1f).testTag("atlas-hidden-grid")
                ) {
                    if (hasRows && !selecting) item(key = HIDDEN_PLACES, span = StaggeredGridItemSpan.FullLine) {
                        rows(Modifier.padding(start = AtlasSpace.Gutter,
                            end = AtlasSpace.Gutter, bottom = 16.dp))
                    }
                    items(shown, key = { it.uri }) { record ->
                        val isSelected = record.uri in selected
                        Box(
                            Modifier.fillMaxWidth().aspectRatio(tileRatio(record))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .combinedClickable(
                                    onClick = {
                                        if (selecting) selected =
                                            if (isSelected) selected - record.uri else selected + record.uri
                                        else if (onOpenIn != null) onOpenIn(shown, record)
                                        else onOpen(record)
                                    },
                                    onLongClick = { selected = selected + record.uri },
                                    onClickLabel = if (selecting) "Toggle selection" else "Open",
                                    onLongClickLabel = "Select",
                                    role = Role.Button
                                )
                                .semantics {
                                    contentDescription = if (record.isVideo) "Hidden video" else "Hidden photo"
                                    if (selecting) stateDescription = if (isSelected) "Selected" else "Not selected"
                                }
                                .testTag("atlas-hidden-tile")
                        ) {
                            tileRenderer?.invoke(record, Modifier.fillMaxSize())
                            if (selecting) SelectionCheckCircle(isSelected,
                                Modifier.align(Alignment.TopStart).padding(8.dp))
                        }
                    }
                }
                if (selecting) {
                    Row(Modifier.fillMaxWidth().padding(overBar).padding(start = 12.dp, end = 12.dp, top = 6.dp),
                        horizontalArrangement = Arrangement.End) {
                        TextButton(
                            enabled = !submitting,
                            onClick = {
                                if (!submitting) {
                                    val chosen = items.filter { it.uri in selected }
                                    submitting = true
                                    // Selection is cleared only after the write committed, so a
                                    // failed Unhide keeps it for a retry and a double tap can
                                    // not submit twice.
                                    onUnhide(chosen) { ok ->
                                        submitting = false
                                        if (ok) selected = selected - chosen.map { it.uri }.toSet()
                                    }
                                }
                            },
                            modifier = Modifier.heightIn(min = 48.dp)
                                .semantics { contentDescription = "Unhide, ${selected.size} selected items" }
                                .testTag("atlas-hidden-unhide")
                        ) { Text("Unhide") }
                    }
                }
            }
        }
    }
}

private const val HIDDEN_PLACES = "hidden-places"

/** More hidden albums than this stand on Hide albums alone, so the photos stay near. */
internal const val HIDDEN_ALBUM_ROWS = 3

@Composable
private fun HiddenRows(
    albums: List<AlbumSummary>, onShowAlbum: (AlbumSummary) -> Unit, places: List<HiddenPlace>,
    cover: (@Composable (MediaRecord, Modifier) -> Unit)?, modifier: Modifier
) = Column(modifier.fillMaxWidth()) {
    val numbers = NumberFormat.getIntegerInstance()
    // The headline's own rule stands over the first row.
    albums.take(HIDDEN_ALBUM_ROWS).forEachIndexed { at, album ->
        if (at > 0) HorizontalDivider(thickness = 1.dp, color = atlasRuleColor())
        Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(vertical = 8.dp).testTag("atlas-hidden-album"),
            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp).clip(RoundedCornerShape(AtlasTokens.Radii.PhotoTile))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh).clearAndSetSemantics { }) {
                album.coverMedia?.let { cover?.invoke(it, Modifier.fillMaxSize()) }
            }
            Column(Modifier.weight(1f)) {
                Text(album.title, style = atlasGroupTitleStyle(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(numbers.format(album.mediaCount), Modifier.padding(top = 2.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { onShowAlbum(album) }, modifier = Modifier.heightIn(min = 48.dp)
                .semantics { contentDescription = "Show ${album.title} again" }.testTag("atlas-hidden-album-show")) {
                Text("Show again")
            }
        }
    }
    places.forEachIndexed { at, place ->
        CollectionPageRow(place.name, place.count?.let(numbers::format), emptyList(), place.onOpen,
            Modifier.testTag(place.tag), ruled = at > 0 || albums.isNotEmpty()) { _, _ -> }
    }
    HorizontalDivider(thickness = 1.dp, color = atlasRuleColor())
}

/**
 * The next frame starts at the first item. While that item is still partly on screen the first
 * request only corrects the scroll offset, and the grid then follows its old first item to wherever
 * the new order put it. The second request finds nothing to correct and lets go of that item.
 */
private fun LazyStaggeredGridState.showFromTop() = repeat(2) { requestScrollToItem(0) }

/** Width over height of the displayed media; square when the provider gave no size. */
private fun tileRatio(record: MediaRecord): Float {
    val w = record.widthPixels
    val h = record.heightPixels
    if (w <= 0 || h <= 0) return 1f
    val turned = record.orientationDegrees % 180 != 0
    val ratio = if (turned) h.toFloat() / w else w.toFloat() / h
    return ratio.coerceIn(0.4f, 2.5f)
}
