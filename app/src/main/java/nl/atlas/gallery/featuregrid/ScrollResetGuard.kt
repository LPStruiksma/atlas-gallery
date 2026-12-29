package nl.atlas.gallery.featuregrid

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.Interaction
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/**
 * #698: waits for [awaitReady] (a new order's timeline is displayed), but
 * gives up as soon as the user starts dragging any of the grids whose
 * [interactions] are given, as soon as [timelineLeft] is true (a photo is
 * open, or another layout shows the photos), or after [timeoutMs]. Returns true
 * only when the new order arrived first, so a delayed "back to the top" never
 * pulls back a user who has already started scrolling, nor one who comes back
 * from a photo or another layout: that timeline opens at the photo.
 *
 * Both watches start when this is called: call it right after the first
 * reset, while the grid is at the top. The given flows never complete.
 */
internal suspend fun awaitReadyUnlessUserDrags(
    interactions: List<Flow<Interaction>>,
    timelineLeft: Flow<Boolean>,
    timeoutMs: Long,
    awaitReady: suspend () -> Unit
): Boolean = withTimeoutOrNull(timeoutMs) {
    coroutineScope {
        val dragged = async {
            if (interactions.isEmpty()) kotlinx.coroutines.awaitCancellation()
            interactions.merge().first { it is DragInteraction.Start }
            false
        }
        val left = async { timelineLeft.first { it }; false }
        val ready = async { awaitReady(); true }
        // The user wins a tie: both watches run first, and select prefers its first clauses.
        val outcome = select {
            dragged.onAwait { it }
            left.onAwait { it }
            ready.onAwait { it }
        }
        coroutineContext.cancelChildren()
        outcome
    }
} ?: false
