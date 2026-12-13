package nl.atlas.gallery.featuregrid

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.max

/** Pure geometry for the mixed-shape MEDIUM day-row to SMALL seven-column step. */
internal data class DayGridBoundaryAnchor(
    val mediaKey: String,
    val mediaIndex: Int,
    val fractionX: Float,
    val fractionY: Float,
    val focus: Offset
)

internal data class DayGridBoundaryFrame(
    val position: Float,
    val anchor: Rect,
    val dayPose: LayerPose,
    val gridPose: LayerPose,
    val dayAlpha: Float,
    val gridAlpha: Float,
    val dayHeaderAlpha: Float,
    val gridHeaderAlpha: Float
)

/** Seven-column still geometry paired with the mounted MEDIUM day rows. */
internal data class DayGridBoundaryGhost(
    val target: TimelineScrollTarget,
    val cells: List<CrossCell>,
    val anchor: Rect
)

/**
 * Produces one continuous frame from the two real rest geometries. The
 * interpolated anchor is horizontally clamped as a whole, so an edge-column
 * focus cannot leave the viewport. One photo layer is always opaque.
 */
internal fun dayGridBoundaryFrame(
    position: Float,
    dayAnchor: Rect,
    gridAnchor: Rect,
    viewportWidthPx: Float,
    eased: (Float) -> Float
): DayGridBoundaryFrame {
    val p = position.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    val raw = lerpRect(dayAnchor, gridAnchor, p)
    val width = raw.width.coerceAtMost(viewportWidthPx.coerceAtLeast(0f))
    val left = if (viewportWidthPx <= 0f) raw.left
        else raw.left.coerceIn(0f, max(0f, viewportWidthPx - width))
    val anchor = Rect(left, raw.top, left + width, raw.bottom)
    val e = eased(p).coerceIn(0f, 1f)
    val gridDominates = p >= 0.5f
    val dayAlpha = if (gridDominates) 1f - e else 1f
    val gridAlpha = if (gridDominates) 1f else e
    // The leaving heading is gone before the entering heading appears.
    val dayHeader = (1f - 2f * p).coerceIn(0f, 1f)
    val gridHeader = (2f * p - 1f).coerceIn(0f, 1f)
    return DayGridBoundaryFrame(
        position = p,
        anchor = anchor,
        dayPose = poseOnto(dayAnchor, anchor),
        gridPose = poseOnto(gridAnchor, anchor),
        dayAlpha = dayAlpha,
        gridAlpha = gridAlpha,
        dayHeaderAlpha = dayHeader / dayAlpha.coerceAtLeast(0.001f),
        gridHeaderAlpha = gridHeader / gridAlpha.coerceAtLeast(0.001f)
    )
}

/** Existing asymmetric release gates, expressed for either direction. */
internal fun dayGridBoundarySettle(position: Float, startedAtDay: Boolean): Int {
    val p = position.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: if (startedAtDay) 0f else 1f
    return if (startedAtDay) {
        if (p >= 0.8f) 1 else 0
    } else {
        if (p <= 0.2f) 0 else 1
    }
}

/**
 * Parent-owned handoff record. MainActivity is the sole writer; keeping this
 * outside either lazy list lets the destination adopt its scroll before the
 * leaving list is allowed to unmount.
 */
internal class DayGridBoundaryHost {
    var anchor: DayGridBoundaryAnchor? = null
        private set
    var position: Float = 0f
        private set
    var destinationScrollCommitted: Boolean = false
        private set

    fun begin(anchor: DayGridBoundaryAnchor, position: Float) {
        this.anchor = anchor
        this.position = position.coerceIn(0f, 1f)
        destinationScrollCommitted = false
    }

    fun update(position: Float) {
        if (anchor != null && position.isFinite()) this.position = position.coerceIn(0f, 1f)
    }

    fun commitDestinationScroll() {
        if (anchor != null) destinationScrollCommitted = true
    }

    fun canUnmountLeaving(): Boolean = anchor == null || destinationScrollCommitted

    fun clear() {
        anchor = null
        destinationScrollCommitted = false
    }
}
