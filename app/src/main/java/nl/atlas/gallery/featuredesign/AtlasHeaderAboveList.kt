package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection

/**
 * A page of one list under an [AtlasGalleryHeader] that folds without moving a row. The headline
 * folds while the list is scrolled, as on the other pages. The list then starts higher and gets
 * the folded height back as room above its first item, in the same layout pass, so what the person
 * sees stays under their finger and only the room above it is new.
 *
 * Give [header] `foldsForKeyboard = false`: at the top of the list the headline then stays while
 * the keyboard opens. [list] uses the padding it gets as its content padding.
 */
@Composable
fun AtlasHeaderAboveList(
    listState: LazyListState,
    contentPadding: PaddingValues,
    header: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    list: @Composable (PaddingValues) -> Unit
) {
    val folded by remember(listState) { derivedStateOf { listState.scrolledFromTop() } }
    val density = LocalDensity.current
    // Another window or text size makes another headline: measure it again.
    val padding = remember(LocalConfiguration.current, density, contentPadding) {
        FoldedRoomPadding(contentPadding, density)
    }
    Layout(contents = listOf(
        { CompositionLocalProvider(LocalAtlasHeaderCollapsed provides folded, content = header) },
        { list(padding) }
    ), modifier = modifier) { (headers, lists), constraints ->
        val top = headers.map { it.measure(constraints.copy(minHeight = 0)) }
        val height = top.maxOfOrNull { it.height } ?: 0
        // The list below reads these when it is measured, so both change in one frame.
        if (!folded || height > padding.openPx) padding.openPx = height
        padding.nowPx = height
        val rows = lists.map {
            it.measure(Constraints.fixed(constraints.maxWidth, (constraints.maxHeight - height).coerceAtLeast(0)))
        }
        layout(constraints.maxWidth, constraints.maxHeight) {
            rows.forEach { it.place(0, height) }
            top.forEach { it.place(0, 0) }
        }
    }
}

/** [base], with the headline's height above the first item while the headline is folded. */
@Stable
private class FoldedRoomPadding(private val base: PaddingValues, private val density: Density) : PaddingValues {
    var openPx by mutableIntStateOf(0)
    var nowPx by mutableIntStateOf(0)
    override fun calculateTopPadding(): Dp =
        base.calculateTopPadding() + with(density) { (openPx - nowPx).coerceAtLeast(0).toDp() }
    override fun calculateBottomPadding(): Dp = base.calculateBottomPadding()
    override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp = base.calculateLeftPadding(layoutDirection)
    override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp = base.calculateRightPadding(layoutDirection)
}

/**
 * Scrolls on past the room a folded headline left, when a scroll that the page itself made ended
 * inside it: the page would rest with an empty band under its bar.
 */
suspend fun LazyListState.scrollPastFoldedRoom() {
    val room = layoutInfo.beforeContentPadding
    if (firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset in 1 until room) {
        animateScrollBy((room - firstVisibleItemScrollOffset).toFloat())
    }
}
