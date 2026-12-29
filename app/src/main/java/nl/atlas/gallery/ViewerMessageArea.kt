package nl.atlas.gallery

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * DESIGN-8 (#142): the part of the screen where the host may show a message ("Moved to
 * Trash", Undo) over the viewer without covering its actions. The host only pads with it; the
 * viewer on top says how far. Read while laying out, so a moving sheet recomposes nothing.
 */
@Stable
internal class ViewerMessageArea : PaddingValues {
    /** One place per open viewer, in the order they opened: one opened from Details is last. */
    private val places = mutableStateListOf<MutableState<(() -> PaddingValues)?>>()
    private val padding: PaddingValues get() = places.lastOrNull()?.value?.invoke() ?: BEFORE_LAYOUT

    /** The calling viewer's own place, kept while it swaps its list and gone when it closes. */
    @Composable
    fun place(): MutableState<(() -> PaddingValues)?> {
        val own = remember(this) { mutableStateOf<(() -> PaddingValues)?>(null) }
        DisposableEffect(this) {
            places += own
            onDispose { places -= own }
        }
        return own
    }

    override fun calculateLeftPadding(layoutDirection: LayoutDirection) = padding.calculateLeftPadding(layoutDirection)
    override fun calculateTopPadding() = padding.calculateTopPadding()
    override fun calculateRightPadding(layoutDirection: LayoutDirection) = padding.calculateRightPadding(layoutDirection)
    override fun calculateBottomPadding() = padding.calculateBottomPadding()

    private companion object {
        /** Clear of the portrait strip and slab at normal text. */
        val BEFORE_LAYOUT = PaddingValues(bottom = 188.dp)
    }
}
