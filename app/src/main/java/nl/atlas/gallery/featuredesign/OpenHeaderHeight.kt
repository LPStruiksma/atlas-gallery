package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import java.util.WeakHashMap

/**
 * VIEW-R2 (#2241): the height a page header has while it is open, kept with the
 * grid it is drawn over.
 *
 * A grid's saved position counts from its top padding, and that padding is the
 * open header's height. The grid leaves the screen while a photo is open (and on
 * a tab switch) and mounts again scrolled, so with the header already folded:
 * measuring then only gives the slim bar, the padding shrinks and every row
 * lands higher than the user left it. So the open height outlives the grid.
 */
@Stable
class OpenHeaderHeight internal constructor(initialPx: Int, private val onChange: (Int) -> Unit) {
    private var current by mutableIntStateOf(initialPx)
    var px: Int
        get() = current
        set(value) {
            current = value
            onChange(value)
        }
}

/** Main thread only, like the grid state it is keyed by. */
internal object OpenHeaderHeights {
    private class Known(val window: String, val px: Int)

    private val byGrid = WeakHashMap<Any, Known>()

    // An activity recreated under an open photo restores the grid's position in
    // a new state object: fall back to this screen's last open height.
    private val byScreen = HashMap<String, Int>()

    fun last(grid: Any, screen: String, window: String): Int =
        byGrid[grid]?.takeIf { it.window == window }?.px ?: byScreen["$screen|$window"] ?: 0

    fun record(grid: Any, screen: String, window: String, px: Int) {
        byGrid[grid] = Known(window, px)
        byScreen["$screen|$window"] = px
    }
}

/**
 * The open header height for [gridState], 0 until it was ever measured. Another
 * window size, display size or font scale measures again. [screen] names the
 * page, for a grid restored by a recreated activity.
 */
@Composable
fun rememberOpenHeaderHeight(gridState: LazyGridState, screen: String): OpenHeaderHeight {
    val config = LocalConfiguration.current
    val window = "${config.screenWidthDp}x${config.screenHeightDp}|${config.densityDpi}|${config.fontScale}"
    return remember(gridState, screen, window) {
        OpenHeaderHeight(OpenHeaderHeights.last(gridState, screen, window)) {
            OpenHeaderHeights.record(gridState, screen, window, it)
        }
    }
}
