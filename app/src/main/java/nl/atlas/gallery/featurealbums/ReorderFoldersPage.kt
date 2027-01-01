package nl.atlas.gallery.featurealbums

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import java.text.NumberFormat
import java.util.IdentityHashMap
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasMotion
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuredesign.LocalAtlasBottomChrome
import nl.atlas.gallery.featuredesign.atlasGroupTitleStyle
import nl.atlas.gallery.featuredesign.atlasRuleColor

/**
 * #1227: the folders as rows with a handle, for who does not know that a cover can be held and
 * dragged. Every row that is let go is in its place at once; Done and Back only leave. Camera and
 * Screenshots stay first, as on the page itself, and have no handle.
 */
@Composable
internal fun ReorderFoldersPage(
    albums: List<AlbumSummary>,
    onReorder: (List<AlbumSummary>) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    coverIllustration: (@Composable (AlbumSummary) -> Unit)? = null,
    coverRenderer: (@Composable (MediaRecord, Modifier) -> Unit)? = null
) {
    BackHandler(onBack = onDone)
    val listKey = AlbumPresentationListKey(albums)
    val list = rememberLazyListState()
    val drag = remember(listKey) { RowDrag(albums, list) }
    val keys = remember(listKey) {
        IdentityHashMap<AlbumSummary, Int>().apply { albums.forEachIndexed { index, album -> put(album, index) } }
    }
    val commit by rememberUpdatedState(onReorder)
    val haptics = LocalHapticFeedback.current
    // A row held at the edge of the page brings the next ones into view.
    LaunchedEffect(drag, drag.held != null) {
        while (drag.held != null) {
            withFrameNanos { }
            val step = drag.edgeStep()
            if (step != 0f) {
                val moved = list.scrollBy(step)
                if (drag.moveBy(moved)) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
            }
        }
    }
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("atlas-reorder-folders")) {
        AtlasGalleryHeader(title = "Reorder folders", headline = AtlasHeadline.Sub, onBack = onDone,
            backDescription = "Albums", actions = {
                TextButton(onClick = onDone, modifier = Modifier.heightIn(min = AtlasSpace.MinimumTarget)
                    .testTag("atlas-reorder-done")) {
                    Text("Done", style = MaterialTheme.typography.titleMedium)
                }
            })
        LazyColumn(
            state = list,
            contentPadding = PaddingValues(start = AtlasSpace.Gutter, end = AtlasSpace.Gutter,
                bottom = AtlasSpace.Section + LocalAtlasBottomChrome.current),
            modifier = Modifier.fillMaxSize().testTag("atlas-reorder-list")
        ) {
            itemsIndexed(drag.order, key = { index, album -> keys[album] ?: (-1 - index) }) { index, album ->
                val movable = albumPinRank(album.title) == UNPINNED_RANK
                val lifted = drag.held === album
                fun moveTo(to: Int): Boolean {
                    val next = moveUnpinnedAlbum(drag.order, index, to)
                    if (next === drag.order) return false
                    drag.order = next
                    commit(next)
                    return true
                }
                Column(Modifier
                    .then(if (lifted) Modifier.zIndex(1f).graphicsLayer { translationY = drag.offset }
                        else Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null,
                            placementSpec = AtlasMotion.rigid(AtlasMotion.RIGID_LARGE_MS)))
                    .background(if (lifted) MaterialTheme.colorScheme.surfaceContainerHigh
                        else MaterialTheme.colorScheme.background)
                    .testTag("atlas-reorder-row")) {
                    // The headline's own rule stands over the first row.
                    HorizontalDivider(thickness = 1.dp,
                        color = if (index > 0) atlasRuleColor() else Color.Transparent)
                    Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(56.dp).clip(RoundedCornerShape(AtlasTokens.Radii.PhotoTile))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh).clearAndSetSemantics { }) {
                            val cover = album.coverMedia
                            if (coverIllustration != null) coverIllustration(album)
                            else if (cover != null) coverRenderer?.invoke(cover, Modifier.fillMaxSize())
                        }
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                            Text(album.title, style = atlasGroupTitleStyle(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(if (movable) NumberFormat.getIntegerInstance().format(album.mediaCount) else "Always first",
                                Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (movable) Box(
                            Modifier.size(AtlasSpace.MinimumTarget)
                                .pointerInput(drag, album) {
                                    detectVerticalDragGestures(
                                        onDragStart = {
                                            drag.start(album)
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        },
                                        onDragEnd = { drag.end()?.let { commit(it) } },
                                        onDragCancel = { drag.end()?.let { commit(it) } }
                                    ) { change, by ->
                                        change.consume()
                                        if (drag.moveBy(by)) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                    }
                                }
                                .semantics {
                                    contentDescription = "Move " + album.title
                                    customActions = buildList {
                                        if (index > 0 && albumPinRank(drag.order[index - 1].title) == UNPINNED_RANK)
                                            add(CustomAccessibilityAction("Move up") { moveTo(index - 1) })
                                        if (index < drag.order.lastIndex)
                                            add(CustomAccessibilityAction("Move down") { moveTo(index + 1) })
                                    }
                                }
                                .testTag("atlas-reorder-handle"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Outlined.DragHandle, contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

/** One row under a finger: where it is, and the order the rows have meanwhile. */
private class RowDrag(private val albums: List<AlbumSummary>, private val list: LazyListState) {
    var order by mutableStateOf(albums)
    var held by mutableStateOf<AlbumSummary?>(null)
        private set
    var offset by mutableFloatStateOf(0f)
        private set
    private var before = albums

    fun start(album: AlbumSummary) {
        before = order
        offset = 0f
        held = album
    }

    /** The new order, or null when the row came back to where it was. */
    fun end(): List<AlbumSummary>? {
        held = null
        offset = 0f
        return order.takeUnless { now -> now.indices.all { now[it] === before[it] } }
    }

    /** True when the row passed another one. */
    fun moveBy(by: Float): Boolean {
        val album = held ?: return false
        offset += by
        val from = order.indexOfFirst { it === album }
        val shown = list.layoutInfo.visibleItemsInfo
        val row = shown.firstOrNull { it.index == from } ?: return false
        val middle = row.offset + offset + row.size / 2f
        val over = shown.firstOrNull { it.index != from && middle >= it.offset && middle < it.offset + it.size } ?: return false
        val next = moveUnpinnedAlbum(order, from, over.index)
        if (next === order) return false
        // The list holds on to its first row; when that one moves, the page must not go with it.
        if (from == list.firstVisibleItemIndex || over.index == list.firstVisibleItemIndex)
            list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        // Going down the row lands where the other one ends, going up where it starts.
        offset -= if (over.index > from) over.offset + over.size - row.size - row.offset else over.offset - row.offset
        order = next
        return true
    }

    /** How far the page goes in one frame: faster the further the row is past the edge. */
    fun edgeStep(): Float {
        val album = held ?: return 0f
        val info = list.layoutInfo
        val row = info.visibleItemsInfo.firstOrNull { it.index == order.indexOfFirst { kept -> kept === album } } ?: return 0f
        val top = row.offset + offset
        val end = info.viewportEndOffset - info.afterContentPadding
        val past = if (top < 0f) top else (top + row.size - end).coerceAtLeast(0f)
        return (past / 6f).coerceIn(-24f, 24f)
    }
}
