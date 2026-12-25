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
class OpenHeaderHeight internal constructor(
    initialPx: Int, initialBarPx: Int, private val onChange: (px: Int, barPx: Int) -> Unit
) {
    private var current by mutableIntStateOf(initialPx)
    private var bar by mutableIntStateOf(initialBarPx)
    var px: Int
        get() = current
        set(value) {
            current = value
            onChange(value, bar)
        }

    /** #2353: the lower edge of the bar that stays while the rest of the header leaves; 0 until measured. */
    var barPx: Int
        get() = bar
        set(value) {
            if (value == bar) return
            bar = value
            onChange(current, value)
        }
}

/** Main thread only, like the grid state it is keyed by. */
internal object OpenHeaderHeights {
    private class Known(val window: String, val px: Int, val barPx: Int)

    private val byGrid = WeakHashMap<Any, Known>()

    // An activity recreated under an open photo restores the grid's position in
    // a new state object: fall back to this screen's last open height.
    private val byScreen = HashMap<String, Known>()

    private fun last(grid: Any, screen: String, window: String): Known? =
        byGrid[grid]?.takeIf { it.window == window } ?: byScreen["$screen|$window"]

    fun open(grid: Any, screen: String, window: String): OpenHeaderHeight {
        val last = last(grid, screen, window)
        return OpenHeaderHeight(last?.px ?: 0, last?.barPx ?: 0) { px, barPx ->
            val known = Known(window, px, barPx)
            byGrid[grid] = known
            byScreen["$screen|$window"] = known
        }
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
    return remember(gridState, screen, window) { OpenHeaderHeights.open(gridState, screen, window) }
}
