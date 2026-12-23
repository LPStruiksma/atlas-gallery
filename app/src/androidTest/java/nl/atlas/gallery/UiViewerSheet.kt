package nl.atlas.gallery

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import nl.atlas.gallery.testkit.assertFullyVisible
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap

private val sheet = hasTestTag("atlas-viewer-details")
private val detailsButton = hasTestTag("atlas-viewer-details-open")

/**
 * DESIGN-8 (#142): in portrait a library photo opens with its details sheet under
 * it; a video, landscape and every other host open full screen, where the Details
 * button brings the sheet. These two steps bring either start to the state a test needs.
 */
fun ComposeTestRule.openViewerDetails(timeoutMillis: Long = 60_000L) {
    awaitThat("the viewer with its sheet or Details button", timeoutMillis) {
        exists(sheet) || exists(detailsButton)
    }
    if (!exists(sheet)) tap(detailsButton, timeoutMs = timeoutMillis) { exists(sheet) }
}

/** Hides the sheet, so the photo has the whole screen with the strip and slab over it. */
fun ComposeTestRule.showViewerFullScreen(timeoutMillis: Long = 60_000L) {
    awaitThat("the viewer with its sheet or Details button", timeoutMillis) {
        exists(sheet) || exists(detailsButton)
    }
    if (!exists(sheet)) return
    // Not tap(): with animations off the sheet is gone in the frame the finger lifts,
    // and tap() reads that as a handle that moved away under the finger.
    onNodeWithTag("atlas-viewer-sheet-handle").assertFullyVisible().performClick()
    awaitThat("the sheet to close after its handle was tapped", timeoutMillis) {
        !exists(sheet) && !exists(hasTestTag("atlas-details-drag-preview"))
    }
}

/** A page swipe on the photo itself: with the sheet open, the middle of the screen belongs to the sheet. */
fun ComposeTestRule.swipeViewerPhoto(toNext: Boolean = true) {
    onNodeWithTag("atlas-viewer").performTouchInput {
        val y = height * .25f
        val from = width * if (toNext) .9f else .1f
        swipe(Offset(from, y), Offset(width - from, y), durationMillis = 200)
    }
    waitForIdle()
}
