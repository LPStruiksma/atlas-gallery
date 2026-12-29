package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** How long a closing bar may still ride on a keyboard that is sliding away. */
private const val KEYBOARD_LEAVE_MS = 600L

/**
 * BRAND-L7 (#660): the search [bar] right above the [slab], and both on top of
 * the keyboard while the bar is open.
 *
 * The keyboard only moves the pair ([atlasSearchBarLift], read while placing);
 * the reported height stays bar plus slab. So the screen behind it is laid out
 * once when the bar opens, not on every frame of the keyboard's animation.
 *
 * A short window (a landscape phone) has no room for both above a keyboard:
 * there the bar alone sits on it and the slab waits behind.
 */
@Composable
internal fun AtlasSearchBarOverSlab(
    searchOpen: Boolean,
    bar: @Composable () -> Unit,
    slab: @Composable () -> Unit
) {
    val ime = WindowInsets.ime
    val navigation = WindowInsets.navigationBars
    val status = WindowInsets.statusBars
    val density = LocalDensity.current
    // A closing bar goes down with its keyboard instead of dropping behind it.
    var riding by remember { mutableStateOf(searchOpen) }
    LaunchedEffect(searchOpen) {
        if (searchOpen) {
            riding = true
        } else if (riding) {
            withTimeoutOrNull(KEYBOARD_LEAVE_MS) {
                snapshotFlow { ime.getBottom(density) }.first { it <= navigation.getBottom(density) }
            }
            riding = false
        }
    }
    // The pair rides on the keyboard by itself; the system must not lift the window under it too.
    AtlasWindowStaysPut(searchOpen || riding)
    Layout(contents = listOf(bar, slab)) { (bars, slabs), constraints ->
        val loose = constraints.copy(minHeight = 0)
        val slabPlaceables = slabs.map { it.measure(loose) }
        val slabHeight = slabPlaceables.maxOfOrNull { it.height } ?: 0
        val navigationHeight = navigation.getBottom(this)
        val slabRides = constraints.maxHeight >= AtlasHeadlineMinWindowHeightDp.dp.roundToPx()
        fun lift() = if (!searchOpen && !riding) 0
            else atlasSearchBarLift(ime.getBottom(this), navigationHeight, slabHeight, slabRides)
        val barConstraints = if (!constraints.hasBoundedHeight) loose else loose.copy(
            maxHeight = (constraints.maxHeight - status.getTop(this) - slabHeight - lift()).coerceAtLeast(0))
        val barPlaceables = bars.map { it.measure(barConstraints) }
        val barHeight = barPlaceables.maxOfOrNull { it.height } ?: 0
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth
            else (barPlaceables + slabPlaceables).maxOfOrNull { it.width } ?: 0
        layout(width, barHeight + slabHeight) {
            val y = -lift()
            slabPlaceables.forEach { it.place(0, y + barHeight) }
            barPlaceables.forEach { it.place(0, y) }
        }
    }
}

/**
 * How far the bar and slab move up for a keyboard of [imeHeight] px (measured
 * from the window's bottom). [slabHeight] includes the [navigationHeight] under
 * the slab, which the keyboard already covers. When the slab [slabRides], its
 * bottom margin ends at the keyboard; otherwise the bar's own bottom does.
 */
internal fun atlasSearchBarLift(
    imeHeight: Int, navigationHeight: Int, slabHeight: Int, slabRides: Boolean
): Int = (imeHeight - if (slabRides) navigationHeight else slabHeight).coerceAtLeast(0)
