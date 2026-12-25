package nl.atlas.gallery

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.media3.common.PlaybackException
import java.io.IOException
import nl.atlas.gallery.featureorganization.SelectionResultMessages
import nl.atlas.gallery.featureorganization.SelectionResultSnackbarHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** #2303: a message over a video that can't be played leaves its "Try again" free. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = S24_PORTRAIT)
internal class ViewerVideoErrorMessageJvmTest : ViewerVideoStage() {
    private val messages = SelectionResultMessages()
    private val retry = hasText("Try again") and hasClickAction()

    private fun messageKeepsClear(name: String) {
        show(playing = false) { area ->
            SelectionResultSnackbarHost(messages, Modifier.align(Alignment.BottomCenter).padding(area))
        }
        rule.runOnIdle { messages.show("Added 1 to Honeymoon") }
        after(300)
        val playing = bounds(MESSAGE)
        // The viewer tries twice more by itself before it says so.
        repeat(3) {
            rule.runOnIdle { fake.fail(PlaybackException.ERROR_CODE_DECODING_FAILED, IOException("synthetic")) }
        }
        for (scale in listOf(1f, 2f)) {
            fontScale = scale
            after(300)
            shot("11-video-error-$name-font${(scale * 100).toInt()}", unit = "polish-2303")
            val button = rule.onNode(retry).fetchSemanticsNode().boundsInRoot
            assertFalse("$name $scale: ${bounds(MESSAGE)} over $button", bounds(MESSAGE).overlaps(button))
            assertFalse("$name $scale: ${bounds(MESSAGE)} over the panel ${bounds(PANEL)}",
                bounds(MESSAGE).overlaps(bounds(PANEL)))
            assertTrue("$name $scale: ${bounds(MESSAGE)} on screen", bounds(MESSAGE).top >= 0f)
        }
        fontScale = 1f
        after(300)
        rule.onNode(retry).performClick()
        rule.runOnIdle { fake.running() }
        after(300)
        assertFalse("the video plays again: ${fake.log}", there(PANEL))
        assertEquals("the message is back at its place", playing, bounds(MESSAGE))
    }

    @Test fun upright() = messageKeepsClear("portrait")

    @Test @Config(qualifiers = S24_LANDSCAPE) fun sideways() = messageKeepsClear("landscape")

    private companion object {
        const val MESSAGE = "atlas-selection-result"
        const val PANEL = "atlas-video-error-panel"
    }
}
