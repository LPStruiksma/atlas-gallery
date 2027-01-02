package nl.atlas.gallery.featuregrid

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration

/**
 * Whether [landscapeGridColumns] applies. It is the window that is wide, never the box that a tall header (#2266),
 * a tray or the keyboard (#2722) leaves of an upright one: the photos in it got five or even 35 columns, and jumped
 * whenever one of those came or left.
 */
@Composable @ReadOnlyComposable
internal fun wideWindow(): Boolean = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

/** How many photos each [GridDensity] puts side by side in this box, by ordinal: the same list for as long as it says the same. */
@Composable
internal fun squareStopColumns(widthPx: Int, heightPx: Int, gapPx: Int): List<Int> {
    val wide = wideWindow()
    val columns = GridDensity.entries.map {
        if (wide) landscapeGridColumns(widthPx, heightPx, it.columns, gapPx) else it.columns
    }
    return remember(columns) { columns }
}

/**
 * LAND-1: keep the portrait size of a square tile when the safe content window
 * gets wider. Inputs are measured content pixels, not device/display pixels.
 *
 * The shorter dimension is the portrait-width reference only in a genuinely
 * wide window. Split-screen and portrait retain the chosen user density.
 * The layout and its focal/scroll planner must both use this returned count.
 */
internal fun landscapeGridColumns(
    viewportWidthPx: Int,
    viewportHeightPx: Int,
    portraitColumns: Int,
    gapPx: Int
): Int {
    require(portraitColumns > 0 && gapPx >= 0)
    if (viewportWidthPx <= viewportHeightPx || viewportHeightPx <= 0) return portraitColumns
    val portraitContent = (viewportHeightPx - 2 * gapPx).coerceAtLeast(portraitColumns)
    val portraitSide = ((portraitContent - (portraitColumns - 1L) * gapPx)
        / portraitColumns).toInt().coerceAtLeast(1)
    val usable = (viewportWidthPx.toLong() - 2L * gapPx + gapPx).coerceAtLeast(0L)
    return (usable / (portraitSide + gapPx).coerceAtLeast(1).toLong())
        .coerceIn(portraitColumns.toLong(), 256L).toInt()
}
