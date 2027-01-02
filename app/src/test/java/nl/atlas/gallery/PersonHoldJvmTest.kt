package nl.atlas.gallery

import android.os.Looper
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performTouchInput
import nl.atlas.gallery.testkit.ChangingPicture
import nl.atlas.gallery.testkit.FakePeople.FakeFace
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #2690: a photo held on a person's page that has just opened is selected, whatever arrives
 * under the finger. The page shows the photos of the person at once, and the same photos again as
 * soon as the whole review of People is read; the selection belongs to the list on screen.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class PersonHoldJvmTest : PersonYearsDriver(ona(), { listOf(FakeFace(0)) }) {

    @Test fun aPhotoIsSelectedWheneverTheReviewArrives() {
        openPeople(mapOf(PHOTOS to "Ona"))
        hold()
    }

    /** In another order the page has nothing new to show until the photos are sorted again. */
    @Test fun alsoInAnotherOrder() {
        openPeople(mapOf(PHOTOS to "Ona"))
        openPerson("Ona")
        click("atlas-photos-sort-direction")
        settle()
        leave()
        hold()
    }

    /** The review arrives at each of these moments around the one the hold begins to count. */
    private fun hold() {
        val lost = (0..MOMENTS).filter { moment ->
            val read = people.letReviewGo()
            try {
                click(person("Ona"))
                waitFor("the photos") { exists(TILE) }
                settle()
                val tile = hasTestTag(nodes(TILE).first().config[SemanticsProperties.TestTag])
                compose.onNode(tile).performTouchInput { down(center) }
                steps(BEFORE + moment)
                read()
                steps(AFTER)
                compose.onNode(hasTestTag("atlas-person-page")).performTouchInput { up() }
            } finally {
                read()
            }
            settle()
            val selected = exists(hasText("1 selected"))
            if (selected) systemBack()
            leave()
            !selected
        }
        assertEquals("moments at which the hold selected nothing", emptyList<Int>(), lost)
    }

    private fun leave() {
        systemBack()
        waitFor("People") { exists(person("Ona")) && !exists("atlas-person-page") }
        settle()
    }

    /** Frames with time for the threads between them, so the review arrives the same number of frames later each time. */
    private fun steps(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        repeat(3) {
            Thread.sleep(3)
            shadowOf(Looper.getMainLooper()).idle()
        }
        compose.waitForIdle()
    }

    private companion object {
        const val PHOTOS = 6
        /** A hold counts after 400 or 500 ms: 25 or 31 frames. */
        const val BEFORE = 22
        const val MOMENTS = 10
        const val AFTER = 30
        val TILE = SemanticsMatcher("a photo in the grid") {
            it.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-timeline-media-")
        }
        fun ona() = (1..PHOTOS).map {
            ChangingPicture(it.toLong(), "IMG_ona_$it.png", "Pictures/ATLAS-Ona/", taken(2026, 12, 29 - it))
        }
    }
}
