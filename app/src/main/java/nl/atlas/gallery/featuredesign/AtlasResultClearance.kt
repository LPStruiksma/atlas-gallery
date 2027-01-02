package nl.atlas.gallery.featuredesign

import androidx.compose.animation.core.animate
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest

/** Air between the last row and the card above the bar, so the two never touch. */
val AtlasResultGap = 8.dp

/**
 * #2200: the room a list keeps free below its last row while result cards ("Copied 2 items",
 * "Folder deleted", a gesture tip) lie above the bottom bar. Without it the last row could not
 * be scrolled out from under a card for the 4 to 8 seconds the card stays.
 *
 * The app Scaffold's result slot reports the height it really takes ([reportsResultCards]), so
 * wrapped text, a 200 % font and two cards at once count as drawn. Lists add the room with
 * [aboveResultCards], on top of whatever they already keep for the bar or the system insets.
 * It is read while the list measures: a card that comes or goes recomposes no grid, resizes no
 * viewport or tile and ends no gesture. (Albums' covers do recompose for a glide: [closing].)
 *
 * The room opens at once: it lies below the last row, so nothing on screen moves. It closes over
 * [AtlasMotion.RIGID_MS]: a list scrolled into it glides back onto the bar instead of jumping, any
 * other list stays where it is. It waits while a finger is on the page ([holdsResultRoom]), so no
 * row slides away under a tap or a drag selection.
 */
@Stable
class AtlasResultClearance {
    /** Read this while measuring or drawing, never while composing. */
    var heightPx by mutableIntStateOf(0)
        private set
    private var cardsPx by mutableIntStateOf(0)
    internal var touched by mutableStateOf(false)

    /**
     * True for the glide only, from one frame before the room shrinks. For a list whose items
     * animate their own moves: a clamped list counts as an item move, so those items would
     * trail behind the rest of the page.
     */
    var closing by mutableStateOf(false)
        private set

    /** [heightPx] without subscribing the reader, for geometry a gesture fixes once. */
    fun heightPxNow(): Int = Snapshot.withoutReadObservation { heightPx }

    internal fun report(slotPx: Int, gapPx: Int) {
        val cards = if (slotPx > 0) slotPx + gapPx else 0
        cardsPx = cards
        if (cards > heightPxNow()) heightPx = cards
    }

    /** Compose skips the glide when the phone's animations are off. */
    internal suspend fun closeWhenCardsGo() {
        snapshotFlow { cardsPx to touched }.collectLatest { (cards, held) ->
            if (!held && cards < heightPx) {
                closing = true
                try {
                    // The first frame still has the full room, so readers of [closing] are ready.
                    animate(heightPx.toFloat(), cards.toFloat(), animationSpec = AtlasMotion.rigid()) { value, _ ->
                        heightPx = value.roundToInt().coerceAtLeast(cardsPx)
                    }
                } finally {
                    closing = false
                }
            }
        }
    }
}

/** The room of the Scaffold this content sits in; without one (viewer layers, tests) it stays 0. */
val LocalAtlasResultClearance = staticCompositionLocalOf { AtlasResultClearance() }

@Composable
fun rememberAtlasResultClearance(): AtlasResultClearance {
    val clearance = remember { AtlasResultClearance() }
    LaunchedEffect(clearance) { clearance.closeWhenCardsGo() }
    return clearance
}

/** On the container that holds every result card, margins included. */
fun Modifier.reportsResultCards(clearance: AtlasResultClearance): Modifier = layout { measurable, constraints ->
    val cards = measurable.measure(constraints)
    clearance.report(cards.height, AtlasResultGap.roundToPx())
    layout(cards.width, cards.height) { cards.place(0, 0) }
}

/** On the page content: only looks at touches (Initial pass), never takes one. */
fun Modifier.holdsResultRoom(clearance: AtlasResultClearance): Modifier = pointerInput(clearance) {
    try {
        awaitPointerEventScope {
            while (true) {
                clearance.touched = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }
            }
        }
    } finally {
        clearance.touched = false
    }
}

/**
 * These insets plus the room for result cards that are up now: for buttons at the foot of a page,
 * which a card would lie on. Under the keyboard nobody sees the cards: union its insets afterwards.
 */
@Composable
fun WindowInsets.aboveResultCards(): WindowInsets = add(ResultCardInsets(LocalAtlasResultClearance.current))

private data class ResultCardInsets(private val clearance: AtlasResultClearance) : WindowInsets {
    override fun getLeft(density: Density, layoutDirection: LayoutDirection) = 0
    override fun getTop(density: Density) = 0
    override fun getRight(density: Density, layoutDirection: LayoutDirection) = 0
    override fun getBottom(density: Density) = clearance.heightPx
}

/** This content padding plus the room for result cards that are up now ([AtlasResultClearance]). */
@Composable
fun PaddingValues.aboveResultCards(): PaddingValues =
    AboveResultCards(this, LocalAtlasResultClearance.current, LocalDensity.current)

/** Equal for equal inputs, so a list that recomposes for another reason keeps its measure policy. */
private data class AboveResultCards(
    val base: PaddingValues,
    val clearance: AtlasResultClearance,
    val density: Density
) : PaddingValues by base {
    override fun calculateBottomPadding(): Dp =
        base.calculateBottomPadding() + with(density) { clearance.heightPx.toDp() }
}

/**
 * True when the grid shows the end of its own rows. The room for a result card below them does
 * not count, so a fast-scroll handle resting at the bottom does not jump up when a card comes.
 */
fun LazyGridState.atOwnEnd(clearance: AtlasResultClearance): Boolean {
    if (!canScrollForward) return true
    if (clearance.heightPx == 0) return false
    val info = layoutInfo
    val last = info.visibleItemsInfo.lastOrNull() ?: return false
    return last.index == info.totalItemsCount - 1 && last.offset.y + last.size.height <=
        info.viewportEndOffset - info.afterContentPadding + clearance.heightPx + 1
}

/** [LazyGridState.atOwnEnd] for a list. */
fun LazyListState.atOwnEnd(clearance: AtlasResultClearance): Boolean {
    if (!canScrollForward) return true
    if (clearance.heightPx == 0) return false
    val info = layoutInfo
    val last = info.visibleItemsInfo.lastOrNull() ?: return false
    return last.index == info.totalItemsCount - 1 && last.offset + last.size <=
        info.viewportEndOffset - info.afterContentPadding + clearance.heightPx + 1
}
