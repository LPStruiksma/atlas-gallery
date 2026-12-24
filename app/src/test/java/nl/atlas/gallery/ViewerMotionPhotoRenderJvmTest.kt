package nl.atlas.gallery

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.media3.common.PlaybackException
import java.io.IOException
import nl.atlas.gallery.featuremedia.MotionPhotoDetectionResult
import nl.atlas.gallery.featuremedia.MotionVideoRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * MOTION-1 (#583): the button of a motion photo in every place it can stand, at the
 * three sizes of the design brief, 100 % and 200 % text, light and dark, in
 * app/build/outputs/roborazzi/motion-583-*.png. A JVM has no decoder, so while the
 * clip plays the still is what shows.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = S24_PORTRAIT)
internal class ViewerMotionPhotoRenderJvmTest : ViewerVideoStage() {
    private fun inside(tag: String) = bounds(tag).let { box ->
        val screen = bounds("atlas-viewer")
        assertTrue("$tag $box in $screen", box.left >= screen.left && box.right <= screen.right &&
            box.top >= screen.top && box.bottom <= screen.bottom)
        box
    }
    private fun apart(a: Rect, b: Rect, what: String) = assertFalse("$what: $a and $b", a.overlaps(b))
    private fun pic(name: String) = shot(name, "motion-583")

    private fun states(name: String) {
        clips = { MotionPhotoDetectionResult.Found(MotionVideoRange(20_000L, 4_000L)) }
        show(4, sheetFirst = false)
        rule.waitUntil(5_000) { there(BUTTON) }; after(600)
        for (scale in listOf(1f, 2f)) {
            fontScale = scale; after(300)
            val f = "font${(scale * 100).toInt()}"
            for (dark in listOf(false, true)) {
                phoneDark = dark; after(100)
                val theme = "$f-${if (dark) "dark" else "light"}"
                val button = inside(BUTTON)
                val controls = bounds("atlas-viewer-bottom-chrome")
                assertEquals("48 dp to touch, at any text size", 48 * dp, button.width, 1f)
                assertEquals(48 * dp, button.height, 1f)
                assertEquals("12 dp above the strip and the slab: $button, $controls", 12 * dp, controls.top - button.bottom, 1.5f)
                pic("$name-still-$theme")

                rule.onNodeWithTag(BUTTON).performClick(); after(50)
                rule.runOnIdle { fake.picture(1_440, 1_080) }; after(400)
                assertEquals("it does not move", button, bounds(BUTTON))
                pic("$name-playing-$theme")

                rule.runOnIdle { fake.fail(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED, IOException("made up")) }
                after(400)
                val words = inside(FAILURE)
                apart(words, button, "$name words and button")
                apart(words, controls, "$name words and controls")
                for (tag in listOf("atlas-back", "atlas-viewer-details-open")) apart(words, bounds(tag), "$name words and $tag")
                pic("$name-failed-$theme")
                after(7_000)

                details("Show")
                val sheet = bounds("atlas-viewer-details")
                val corner = inside(BUTTON)
                apart(corner, sheet, "$name button and details")
                pic("$name-details-$theme")
                rule.onNodeWithTag(BUTTON).performClick(); after(50)
                rule.runOnIdle { fake.fail(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED, IOException("made up")) }
                after(400)
                apart(inside(FAILURE), bounds("atlas-back"), "$name words over the details and Back")
                pic("$name-details-failed-$theme")
                after(7_000)
                details("Hide")
                assertEquals("back in its place", button, bounds(BUTTON))
            }
        }
        phoneDark = false; fontScale = 1f; after(200)
        touch { down(Offset(width * .5f, height * .4f)); advanceEventTime(40); up() }; after(doubleTapMs + 400)
        assertFalse(there(BUTTON))
        hold()
        pic("$name-held-without-controls")
        touch { up() }; after(500)
    }
    private fun details(what: String) {
        val action = rule.onAllNodesWithTag("atlas-photo-surface").fetchSemanticsNodes()
            .flatMap { it.config.getOrNull(SemanticsActions.CustomActions).orEmpty() }.first { it.label == "$what details" }
        rule.runOnIdle { action.action() }
        after(900)
    }

    @Test fun portrait() = states("portrait")
    @Test @Config(qualifiers = S24_LANDSCAPE) fun landscape() = states("landscape")
    @Test @Config(qualifiers = NARROW_LANDSCAPE) fun narrow() = states("narrow")

    private companion object {
        const val BUTTON = "atlas-motion-button"
        const val FAILURE = "atlas-motion-failure"
    }
}
