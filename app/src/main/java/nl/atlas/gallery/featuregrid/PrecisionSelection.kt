package nl.atlas.gallery.featuregrid

import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.OnBackPressedCallback
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.WeakHashMap
import nl.atlas.gallery.LocalPageCovered
import nl.atlas.gallery.featuredesign.AtlasMotion
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.findActivity

/*
 * #1441 (BRAND-L8): selecting exact photos from the month and year overviews.
 *
 * Their tiles are 30 and 12 dp, too small to hit one by one. "Select precisely" goes to the seven
 * columns, where a tile is 53 dp, at the photo in the middle of the screen, and selects nothing by
 * itself; there a tap selects. Back, or the same button ("12 columns"), returns to the overview at the
 * place it was left, with what is selected by then. The size a visit shows is never kept as the page's size.
 */

internal const val SELECT_PRECISELY = "Select precisely"
internal const val PRECISION_PILL_TAG = "atlas-select-precisely"
internal const val PRECISION_FOCUS_TAG = "atlas-precision-focus"

/** What the grid keeps free at its end for the button: its height with 8 dp above and below. */
internal fun Density.precisionPillRoom(): Dp =
    maxOf(AtlasTokens.Spacing.MinimumTarget, AtlasTokens.Type.NavigationLineHeight.toDp() + 16.dp) + 16.dp

/** The size a visit selects at. */
internal val PRECISION_LEVEL = GridDensity.SMALL

/** The overviews whose tiles are too small for a finger. */
internal fun GridDensity.isOverview(): Boolean = this == GridDensity.MONTH || this == GridDensity.YEAR

/** The way back names the overview it goes to. */
internal fun returnLabel(columns: Int): String = "$columns columns"

/** A photo from [y] on that is at least partly between [top], the header's edge, and [bottom], the bar's. */
internal fun inPrecisionView(y: Int, height: Int, top: Int, bottom: Int): Boolean = y < bottom && y + height > top

/**
 * The photo a visit opens on. [explicit], the photo last pressed or read out by TalkBack, when it is
 * still in view between [top] and [bottom]; otherwise the one whose centre is nearest to the middle of
 * that view. At equal distances the earlier photo of the library wins. Null when no photo is in view.
 * [cells] hold photos only, in the same coordinates as [top] and [bottom].
 */
internal fun precisionFocus(
    cells: List<GridVisibleCell>, width: Int, top: Int, bottom: Int, explicit: String? = null
): GridVisibleCell? {
    var best: GridVisibleCell? = null
    var bestDistance = Long.MAX_VALUE
    for (cell in cells) {
        if (cell.width <= 0 || cell.height <= 0 || cell.itemIndex < 0) continue
        if (!inPrecisionView(cell.y, cell.height, top, bottom)) continue
        if (explicit != null && cell.mediaKey == explicit) return cell
        // Twice the distance, so halves stay whole numbers and a tie is exactly a tie.
        val dx = (2L * cell.x + cell.width) - width
        val dy = (2L * cell.y + cell.height) - (top.toLong() + bottom)
        val distance = dx * dx + dy * dy
        val current = best
        if (distance < bestDistance ||
            distance == bestDistance && current != null && cell.itemIndex < current.itemIndex) {
            best = cell
            bestDistance = distance
        }
    }
    return best
}

/** An overview as it was left: the list, window and scroll to go back to. */
internal class PrecisionVisit(
    val level: GridDensity,
    val columns: Int,
    val firstIndex: Int,
    val firstOffsetPx: Int,
    /** The photos on screen, for when the library or the window is another one by then. */
    val marks: List<PlaceMark>,
    val focusUri: String,
    /** Where the middle of that photo was on the screen. */
    val focusY: Float,
    private val publication: GridCatalogIdentity,
    private val bounds: GridViewportGeometry
) {
    /** The scroll itself is only good for the very same rows. */
    fun isExactFor(publication: GridCatalogIdentity, bounds: GridViewportGeometry, columns: Int): Boolean =
        this.publication == publication && this.bounds == bounds && this.columns == columns
}

/** What one grid knows of precise selection. Main thread only. */
@Stable
internal class PrecisionSelection {
    /** The overview to go back to while the seven columns are visited; null otherwise. */
    var visit by mutableStateOf<PrecisionVisit?>(null)

    /** Counts the times the host chose a size itself: that ends a visit where it is. */
    var ended by mutableIntStateOf(0)

    /** The photo of the last long press, while its selection lasts. */
    var pressed: String? = null

    /** The photo TalkBack last read out. */
    var spoken: String? = null

    /** Set by the grid on screen; null while it cannot. */
    var enter: (() -> Unit)? = null
    var leave: (() -> Unit)? = null

    /** Whether there are photos on screen for [enter]; none while a new list is laid out. */
    var canEnter by mutableStateOf(false)
}

/** One [PrecisionSelection] per grid, and the visit of a page that the system is building again (a rotation). */
internal object PrecisionSelections {
    private val grids = WeakHashMap<Any, PrecisionSelection>()
    private var rebuilt: Pair<Any, PrecisionVisit>? = null

    fun of(grid: Any): PrecisionSelection = grids.getOrPut(grid) { PrecisionSelection() }

    /** The host shows [grid] at a size of its own choice. */
    fun end(grid: Any) { grids[grid]?.let { it.ended++ } }

    /** The size [grid] shows while that is not the page's own; null otherwise. */
    fun shown(grid: Any): GridDensity? = grids[grid]?.visit?.let { PRECISION_LEVEL }

    fun keep(scope: Any, visit: PrecisionVisit) { rebuilt = scope to visit }

    fun take(scope: Any): PrecisionVisit? = rebuilt.also { rebuilt = null }?.takeIf { it.first == scope }?.second
}

/** [scope]: the page and the access and order its photos are shown under. */
@Composable
internal fun rememberPrecisionSelection(grid: LazyGridState, scope: Any): PrecisionSelection {
    val activity = LocalContext.current.findActivity()
    val scopeNow by rememberUpdatedState(scope)
    val precision = remember(grid) {
        PrecisionSelections.of(grid).also { it.visit = PrecisionSelections.take(scope) ?: it.visit }
    }
    DisposableEffect(precision) {
        onDispose {
            precision.enter = null
            precision.canEnter = false
            precision.leave = null
            val visit = precision.visit ?: return@onDispose
            if (activity?.isChangingConfigurations == true) PrecisionSelections.keep(scopeNow, visit)
            else {
                // The page was left for another one: it opens again on the overview, where that was.
                precision.visit = null
                grid.requestScrollToItem(visit.firstIndex, visit.firstOffsetPx)
            }
        }
    }
    return precision
}

/**
 * The cross of a selection bar leaves the selection, also during a visit: unlike Android's Back it does
 * not go to the overview first.
 */
internal object SelectionCross {
    var pressed = false
        private set

    fun press(back: OnBackPressedDispatcher) {
        pressed = true
        try { back.onBackPressed() } finally { pressed = false }
    }
}

/** Back of a visit; the page's own Back gets what is not for it. */
@Composable
internal fun PrecisionBackHandler(enabled: Boolean, onBack: () -> Unit) {
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher ?: return
    val owner = LocalLifecycleOwner.current
    val back by rememberUpdatedState(onBack)
    val wanted = enabled && !LocalPageCovered.current
    val callback = remember(dispatcher) {
        object : OnBackPressedCallback(wanted) {
            override fun handleOnBackPressed() {
                if (!SelectionCross.pressed) { back(); return }
                isEnabled = false
                try { dispatcher.onBackPressed() } finally { isEnabled = true }
            }
        }
    }
    SideEffect { callback.isEnabled = wanted }
    DisposableEffect(owner, dispatcher) {
        dispatcher.addCallback(owner, callback)
        onDispose { callback.remove() }
    }
}

/**
 * Tells what a double tap does to the thing that TalkBack has just read out, and about where it is, from the
 * top left of the window's content. Compose tells no one; its events for screen readers do pass the view around
 * it. About: small tiles are given a larger area, which runs over their neighbours to the left and above.
 */
@Composable
internal fun SpokenFocus(enabled: Boolean, onFocus: (action: String, place: Rect) -> Unit) {
    val view = LocalView.current
    val focus by rememberUpdatedState(onFocus)
    if (enabled) DisposableEffect(view) {
        val parent = view.parent as? ViewGroup
        parent?.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onRequestSendAccessibilityEvent(
                host: ViewGroup, child: View, event: AccessibilityEvent
            ): Boolean {
                if (child === view && event.eventType == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED) {
                    val node = view.accessibilityNodeProvider?.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
                    val action = node?.actionList?.firstOrNull { it.id == AccessibilityNodeInfo.ACTION_CLICK }?.label
                    if (node != null && action != null) {
                        val place = android.graphics.Rect().also(node::getBoundsInScreen)
                        val at = IntArray(2).also(view::getLocationOnScreen)
                        place.offset(-at[0], -at[1])
                        focus(action.toString(), place.toComposeRect())
                    }
                }
                return super.onRequestSendAccessibilityEvent(host, child, event)
            }
        }
        onDispose { parent?.accessibilityDelegate = null }
    }
}

/**
 * The one button of this pathway, at the same place in the overview and in the seven columns. It stands at
 * the foot of the page, for under the header it lay on the first photos, which no scrolling could free.
 */
@Composable
internal fun PrecisionPill(
    visible: Boolean, returnColumns: Int?, modifier: Modifier = Modifier, onClick: () -> Unit
) {
    AnimatedVisibility(visible, modifier,
        enter = fadeIn(AtlasMotion.rigid(200)), exit = fadeOut(AtlasMotion.rigid(200))) {
        val label = returnColumns?.let(::returnLabel) ?: SELECT_PRECISELY
        val ink = MaterialTheme.colorScheme.onPrimaryContainer
        Row(
            Modifier.padding(start = 16.dp, top = 8.dp, end = 64.dp, bottom = 8.dp)
                .heightIn(min = AtlasTokens.Spacing.MinimumTarget)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer)
                .clickable(enabled = visible, role = Role.Button, onClick = onClick)
                .semantics {
                    if (returnColumns != null) contentDescription = "Back to $label"
                    traversalIndex = -1f
                }
                .testTag(PRECISION_PILL_TAG)
                .padding(start = if (returnColumns == null) 20.dp else 10.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (returnColumns != null)
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, tint = ink,
                    modifier = Modifier.size(24.dp))
            Text(label, color = ink, maxLines = 1, softWrap = false, fontWeight = FontWeight.SemiBold,
                fontSize = AtlasTokens.Type.NavigationLabel, lineHeight = AtlasTokens.Type.NavigationLineHeight)
        }
    }
}

/** The photo a visit opened on: a lapis edge with a white line inside it. It is not the mark of a chosen photo. */
@Composable
internal fun Modifier.precisionFocusEdge(): Modifier {
    val shape = RoundedCornerShape(3.dp)
    return testTag(PRECISION_FOCUS_TAG)
        .border(3.dp, MaterialTheme.colorScheme.primaryContainer, shape)
        .padding(3.dp)
        .border(1.5.dp, Color.White, RoundedCornerShape(1.dp))
}
