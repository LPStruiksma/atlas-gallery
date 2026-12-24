package nl.atlas.gallery.featuregrid

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.Interaction
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #698: the delayed second scroll-to-top never overrides a user's scroll, nor the
 * place of a photo the user went to in the meantime.
 * Each test waits until the guard listens before it emits, so no emit is
 * lost and nothing depends on wall-clock delays.
 */
class ScrollResetGuardTest {
    private fun source() = MutableSharedFlow<Interaction>(extraBufferCapacity = 16)

    /** The user stays on the timeline: no open photo, no other layout. */
    private val stays = MutableStateFlow(false)

    private suspend fun MutableSharedFlow<*>.awaitListener() {
        subscriptionCount.first { it > 0 }
    }

    @Test fun userDragBeforeTheNewOrderCancelsTheReset() = runBlocking<Unit> {
        val grid = source()
        val orderShown = CompletableDeferred<Unit>()
        val result = async {
            awaitReadyUnlessUserDrags(listOf(grid), stays, 15_000L) { orderShown.await() }
        }
        grid.awaitListener()
        grid.emit(DragInteraction.Start())
        // The drag alone decides it: no reset, before the new order is shown.
        assertFalse(result.await())
        // The new order arriving afterwards changes nothing.
        orderShown.complete(Unit)
    }

    @Test fun theNewOrderArrivingFirstStillResets() = runBlocking<Unit> {
        val grid = source()
        val orderShown = CompletableDeferred<Unit>()
        val result = async {
            awaitReadyUnlessUserDrags(listOf(grid), stays, 15_000L) { orderShown.await() }
        }
        grid.awaitListener()
        orderShown.complete(Unit)
        assertTrue(result.await())
        // A drag after the reset decided is the user's own and changes nothing.
        grid.emit(DragInteraction.Start())
    }

    @Test fun aDragOnEitherTimelineCancels() = runBlocking<Unit> {
        val photos = source()
        val album = source()
        val result = async {
            awaitReadyUnlessUserDrags(listOf(photos, album), stays, 15_000L) {
                CompletableDeferred<Unit>().await()
            }
        }
        photos.awaitListener(); album.awaitListener()
        album.emit(DragInteraction.Start())
        assertFalse(result.await())
    }

    @Test fun aPhotoOpenedBeforeTheNewOrderCancelsTheReset() = runBlocking<Unit> {
        val timelineLeft = MutableStateFlow(false)
        val orderShown = CompletableDeferred<Unit>()
        val result = async {
            awaitReadyUnlessUserDrags(listOf(source()), timelineLeft, 15_000L) { orderShown.await() }
        }
        timelineLeft.awaitListener()
        timelineLeft.value = true
        assertFalse(result.await())
        // Back from the photo shows the new order: it is too late for the reset.
        timelineLeft.value = false
        orderShown.complete(Unit)
    }

    @Test fun aPhotoAlreadyOpenWinsTheTie() = runBlocking<Unit> {
        assertFalse(awaitReadyUnlessUserDrags(listOf(source()), MutableStateFlow(true), 15_000L) { })
    }

    @Test fun timingOutDoesNotReset() = runBlocking<Unit> {
        val grid = source()
        assertFalse(awaitReadyUnlessUserDrags(listOf(grid), stays, 50L) {
            CompletableDeferred<Unit>().await()
        })
    }
}
